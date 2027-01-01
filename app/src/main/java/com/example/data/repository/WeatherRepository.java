package com.example.data.repository;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import androidx.lifecycle.LiveData;

import com.example.data.firebase.FirestoreRepository;
import com.example.data.local.AgricultureProfileEntity;
import com.example.data.local.AlertHistoryEntity;
import com.example.data.local.KaktaruaDao;
import com.example.data.local.KaktaruaDatabase;
import com.example.data.local.SavedLocationEntity;
import com.example.data.local.WeatherCacheEntity;
import com.example.data.model.BangladeshStationRegistry;
import com.example.data.model.CloudModels;
import com.example.data.model.WeatherApiModels;
import com.example.data.model.WeatherSnapshot;
import com.example.data.remote.OpenMeteoProvider;
import com.example.data.remote.SynopObservationClient;
import com.example.data.remote.WeatherProvider;
import com.google.gson.Gson;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Central Repository coordinating WeatherProvider, Bangladesh recorded station calibration,
 * Room offline cache, and Cloud Firestore sync. Never silently shows stale cached data as real-time.
 */
public class WeatherRepository {

    public interface ResultCallback<T> {
        void onSuccess(T data);
        void onError(String message);
    }

    public interface CacheFirstWeatherCallback {
        void onCacheHit(WeatherSnapshot cached, boolean willRefreshInBackground);
        void onFreshSuccess(WeatherSnapshot fresh);
        void onError(String message);
    }

    private static volatile WeatherRepository INSTANCE;
    private static final long STALE_THRESHOLD_MS = 45 * 60 * 1000L; // 45 minutes
    private static final long FRESH_CACHE_SKIP_MS = 5 * 60 * 1000L; // 5 minutes: instant open without redundant fetch
    private static final long FRESH_OBS_CALIBRATION_WINDOW_MS = 150 * 60 * 1000L; // 2.5 hours

    private final WeatherProvider provider;
    private final KaktaruaDao dao;
    private final FirestoreRepository firestoreRepository;
    private final Gson gson = new Gson();
    private final ExecutorService ioExecutor = Executors.newFixedThreadPool(4);
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private WeatherRepository(Context context) {
        this.provider = new OpenMeteoProvider();
        this.dao = KaktaruaDatabase.getInstance(context).dao();
        this.firestoreRepository = new FirestoreRepository(context);
    }

    public static WeatherRepository getInstance(Context context) {
        if (INSTANCE == null) {
            synchronized (WeatherRepository.class) {
                if (INSTANCE == null) {
                    INSTANCE = new WeatherRepository(context.getApplicationContext());
                }
            }
        }
        return INSTANCE;
    }

    public WeatherProvider getProvider() {
        return provider;
    }

    public FirestoreRepository getFirestore() {
        return firestoreRepository;
    }

    public LiveData<List<SavedLocationEntity>> observeSavedLocations() {
        return dao.observeSavedLocations();
    }

    public LiveData<List<AlertHistoryEntity>> observeAlertHistory() {
        return dao.observeAlertHistory();
    }

    public LiveData<List<AgricultureProfileEntity>> observeAgricultureProfiles() {
        return dao.observeAgricultureProfiles();
    }

    public void loadWeather(String locationName, String adminArea, String country,
                            double lat, double lon, ResultCallback<WeatherSnapshot> callback) {
        loadWeatherCacheFirst(locationName, adminArea, country, lat, lon, true, new CacheFirstWeatherCallback() {
            @Override
            public void onCacheHit(WeatherSnapshot cached, boolean willRefreshInBackground) {
                if (!willRefreshInBackground) {
                    callback.onSuccess(cached);
                }
            }

            @Override
            public void onFreshSuccess(WeatherSnapshot fresh) {
                callback.onSuccess(fresh);
            }

            @Override
            public void onError(String message) {
                callback.onError(message);
            }
        });
    }

    /**
     * Fast live-first weather loader:
     * - When forceNetwork == true (manual pull-to-refresh, retry, location change): NEVER emits cached
     *   data or cancels the refresh indicator — goes straight to live network in parallel and returns
     *   fresh real-time data with an updated timestamp.
     * - When forceNetwork == false (cold startup): displays cached snapshot immediately for instant UI,
     *   then ALWAYS fetches fresh live data in parallel in the background so current weather is always live.
     */
    public void loadWeatherCacheFirst(String locationName, String adminArea, String country,
                                      double lat, double lon, boolean forceNetwork,
                                      CacheFirstWeatherCallback callback) {
        ioExecutor.execute(() -> {
            String key = buildLocationKey(lat, lon);
            WeatherSnapshot cachedSnap = null;
            if (!forceNetwork) {
                try {
                    WeatherCacheEntity cached = dao.getWeatherCacheByKey(key);
                    if (cached != null && cached.snapshotJson != null) {
                        WeatherSnapshot parsed = gson.fromJson(cached.snapshotJson, WeatherSnapshot.class);
                        if (parsed != null) {
                            long cacheAgeMs = Math.max(0L, System.currentTimeMillis() - cached.updatedAtMillis);
                            parsed.fromCache = true;
                            parsed.stale = cacheAgeMs > STALE_THRESHOLD_MS;
                            parsed.fetchedAtMillis = cached.updatedAtMillis;
                            cachedSnap = parsed;
                        }
                    }
                } catch (Exception ignored) {}

                if (cachedSnap != null) {
                    final WeatherSnapshot immediate = cachedSnap;
                    mainHandler.post(() -> callback.onCacheHit(immediate, true));
                }
            }

            try {
                // Start station dataset fetch in parallel with primary forecast for Bangladesh locations
                java.util.concurrent.Future<SynopObservationClient.StationDataset> stationFuture = null;
                if (BangladeshStationRegistry.isWithinBangladeshBounds(lat, lon)) {
                    stationFuture = ioExecutor.submit(() -> SynopObservationClient.fetchLatestBlocking(false));
                }

                WeatherSnapshot fresh = provider.fetchForecast(locationName, adminArea, country, lat, lon);

                SynopObservationClient.StationDataset preloadedStations = null;
                if (stationFuture != null) {
                    try {
                        // Allow enough time for parallel 95-station SYNOP + METAR fog/temp calibration
                        preloadedStations = stationFuture.get(2400L, java.util.concurrent.TimeUnit.MILLISECONDS);
                    } catch (Exception ignored) {
                        stationFuture.cancel(true);
                    }
                }
                if (preloadedStations != null) {
                    calibrateWithRecordedStation(fresh, preloadedStations);
                }

                fresh.fromCache = false;
                fresh.stale = false;
                fresh.fetchedAtMillis = System.currentTimeMillis();

                dao.upsertWeatherCache(new WeatherCacheEntity(
                        key, locationName, lat, lon, gson.toJson(fresh),
                        fresh.providerName, fresh.fetchedAtMillis
                ));
                mainHandler.post(() -> callback.onFreshSuccess(fresh));
            } catch (Exception netErr) {
                if (!forceNetwork && cachedSnap != null) {
                    final WeatherSnapshot fallback = cachedSnap;
                    mainHandler.post(() -> callback.onFreshSuccess(fallback));
                    return;
                }
                String msg = sanitizeUserError(netErr.getMessage(), "Unable to load live weather. Please check your internet connection.");
                mainHandler.post(() -> callback.onError(msg));
            }
        });
    }

    private String sanitizeUserError(String raw, String fallback) {
        if (raw == null || raw.trim().isEmpty()) return fallback;
        String lower = raw.toLowerCase(Locale.ROOT);
        if (lower.contains("open-meteo") || lower.contains("rainviewer")
                || lower.contains("ogimet") || lower.contains("aviationweather")
                || lower.contains("meteologix") || lower.contains("unable to resolve host")
                || lower.contains("failed to connect") || lower.contains("timeout")) {
            return fallback;
        }
        return raw;
    }

    public WeatherSnapshot loadWeatherBlocking(String locationName, String adminArea, String country,
                                               double lat, double lon) throws Exception {
        String key = buildLocationKey(lat, lon);
        WeatherSnapshot fresh = provider.fetchForecast(locationName, adminArea, country, lat, lon);
        calibrateWithRecordedStation(fresh, null);
        dao.upsertWeatherCache(new WeatherCacheEntity(
                key, locationName, lat, lon, gson.toJson(fresh),
                fresh.providerName, fresh.fetchedAtMillis
        ));
        return fresh;
    }

    /**
     * Enriches and calibrates Bangladesh weather snapshots using our fused 95-endpoint station
     * network (domestic synoptic + live 30-60 min airport observations + border spatial fallback)
     * while preserving hourly curves, 14-day forecasts, AQI, and UV.
     */
    private void calibrateWithRecordedStation(WeatherSnapshot s, SynopObservationClient.StationDataset preloaded) {
        if (s == null || !BangladeshStationRegistry.isWithinBangladeshBounds(s.latitude, s.longitude)) {
            return;
        }
        try {
            SynopObservationClient.StationDataset dataset = preloaded != null
                    ? preloaded
                    : SynopObservationClient.fetchLatestBlocking(false);
            if (dataset == null || dataset.allObservations.isEmpty()) return;

            SynopObservationClient.MatchedStation match = dataset.findBestForDistrict(
                    s.locationName, s.latitude, s.longitude, 55.0);
            if (match == null) return;

            SynopObservationClient.StationObservation obs = match.observation;
            s.hasRecordedStationData = true;
            // Never expose a transboundary foreign station name on a Bangladesh location card
            if (obs.station.inBangladesh) {
                s.recordedStationNameEn = obs.station.getCardTitle(false);
                s.recordedStationNameBn = obs.station.getCardTitle(true);
            } else {
                s.recordedStationNameEn = s.locationName;
                s.recordedStationNameBn = s.locationName;
            }
            s.recordedStationDistanceKm = match.distanceKm;
            s.recordedLatestTempC = obs.latestTempC;
            s.recordedMaxTempC = obs.recordedMaxC;
            s.recordedMinTempC = obs.recordedMinC;
            s.recordedRainfall24hMm = obs.rainfall24hMm;
            s.recordedVisibilityKm = obs.visibilityKm;
            s.recordedWeatherCode = obs.weatherCode;
            s.recordedCloudCoverPct = obs.cloudCoverPct;
            s.recordedObsAtMillis = obs.latestObsUtcMillis;
            s.recordedMaxAtMillis = obs.recordedMaxUtcMillis;
            s.recordedMinAtMillis = obs.recordedMinUtcMillis;

            // Calibrate today's recorded High / Low for nearby stations (<= 48 km)
            if (match.distanceKm <= 48.0) {
                if (obs.recordedMinC != null) {
                    s.todayMinC = obs.recordedMinC;
                    if (s.daily != null && !s.daily.isEmpty()) {
                        s.daily.get(0).minTempC = obs.recordedMinC;
                    }
                }
                if (obs.recordedMaxC != null) {
                    s.todayMaxC = Math.max(obs.recordedMaxC, s.temperatureC);
                    if (s.daily != null && !s.daily.isEmpty()) {
                        s.daily.get(0).maxTempC = s.todayMaxC;
                    }
                }
            }

            // Calibrate live metrics when station is nearby and reading is fresh
            long obsAgeMs = System.currentTimeMillis() - obs.latestObsUtcMillis;
            boolean freshReading = obs.latestObsUtcMillis > 0L
                    && obsAgeMs >= -15 * 60 * 1000L
                    && obsAgeMs <= FRESH_OBS_CALIBRATION_WINDOW_MS;
            if (match.distanceKm <= 30.0 && freshReading) {
                if (obs.latestTempC != null) {
                    // Use 75% station weight for ultra-fresh (<75 min, e.g. live airport readings),
                    // 70% weight for standard 3-hourly readings to preserve smooth diurnal progression
                    double obsWeight = (obsAgeMs <= 75 * 60 * 1000L) ? 0.75 : 0.70;
                    double deltaFeels = s.feelsLikeC - s.temperatureC;
                    double calibrated = (obs.latestTempC * obsWeight) + (s.temperatureC * (1.0 - obsWeight));
                    s.temperatureC = Math.round(calibrated * 10.0) / 10.0;
                    s.feelsLikeC = Math.round((s.temperatureC + deltaFeels) * 10.0) / 10.0;
                }
                if (obs.pressureHpa != null) {
                    s.pressureHpa = obs.pressureHpa;
                }
                if (obs.dewPointC != null) {
                    s.dewPointC = obs.dewPointC;
                }
                if (obs.humidityPct != null) {
                    s.humidity = obs.humidityPct;
                }
            }

            // Direct live sky & present-weather calibration from nearby stations (all weather types, not just fog)
            if (match.distanceKm <= 55.0 && freshReading) {
                if (obs.visibilityKm != null && obs.visibilityKm > 0.0
                        && (s.visibilityKm <= 0.0 || obs.visibilityKm < s.visibilityKm)) {
                    s.visibilityKm = obs.visibilityKm;
                }
                if (obs.cloudCoverPct != null && match.distanceKm <= 35.0) {
                    s.cloudCover = obs.cloudCoverPct;
                } else if (obs.cloudCoverPct != null && obs.cloudCoverPct > s.cloudCover) {
                    s.cloudCover = obs.cloudCoverPct;
                }
                if (obs.weatherCode != null) {
                    boolean ultraFreshNearby = match.distanceKm <= 35.0 && obsAgeMs <= 90 * 60 * 1000L;
                    if (obs.weatherCode >= 51 && ultraFreshNearby) {
                        // Live nearby station reports active rain, showers, or thunderstorm right now
                        s.weatherCode = obs.weatherCode;
                    } else if ((obs.weatherCode == 45 || obs.weatherCode == 48) && s.weatherCode < 51) {
                        // Live nearby station reports active fog right now
                        s.weatherCode = obs.weatherCode;
                    } else if (obs.weatherCode <= 3 && s.weatherCode <= 3 && ultraFreshNearby) {
                        // Live nearby station confirms clear / partly cloudy / overcast sky right now
                        s.weatherCode = obs.weatherCode;
                    }
                }
            }

            // Fuse regional multi-station fog, visibility & sunshine analysis (90 km radius, 3.5h window)
            SynopObservationClient.RegionalFogObservation regionalFog =
                    dataset.assessRegionalFog(s.latitude, s.longitude, 90.0, 210 * 60 * 1000L);
            com.example.domain.FogAndSunshineAnalyzer.analyzeAndRefine(s, regionalFog);

            // Guarantee min <= current <= max consistency
            if (s.todayMaxC < s.temperatureC) s.todayMaxC = s.temperatureC;
            if (s.todayMinC > s.temperatureC) s.todayMinC = s.temperatureC;
        } catch (Exception ignored) {
            // Never fail primary weather display if station calibration is temporarily unavailable
        }
    }

    public WeatherSnapshot getCachedWeatherBlocking(double lat, double lon) {
        try {
            String key = buildLocationKey(lat, lon);
            WeatherCacheEntity cached = dao.getWeatherCacheByKey(key);
            if (cached != null && cached.snapshotJson != null) {
                WeatherSnapshot snap = gson.fromJson(cached.snapshotJson, WeatherSnapshot.class);
                if (snap != null) {
                    snap.fromCache = true;
                    snap.stale = (System.currentTimeMillis() - cached.updatedAtMillis) > STALE_THRESHOLD_MS;
                    snap.fetchedAtMillis = cached.updatedAtMillis;
                    return snap;
                }
            }
        } catch (Exception ignored) {}
        return null;
    }

    public void searchRemoteLocations(String query, String lang, ResultCallback<List<WeatherApiModels.GeocodingResult>> callback) {
        ioExecutor.execute(() -> {
            try {
                List<WeatherApiModels.GeocodingResult> results = provider.searchLocations(query, lang);
                mainHandler.post(() -> callback.onSuccess(results));
            } catch (Exception e) {
                String msg = sanitizeUserError(e.getMessage(), "Search unavailable");
                mainHandler.post(() -> callback.onError(msg));
            }
        });
    }

    public void fetchHistorical(double lat, double lon, String startDate, String endDate,
                                ResultCallback<WeatherApiModels.HistoricalArchiveResponse> callback) {
        ioExecutor.execute(() -> {
            try {
                WeatherApiModels.HistoricalArchiveResponse resp = provider.fetchHistoricalWeather(lat, lon, startDate, endDate);
                mainHandler.post(() -> callback.onSuccess(resp));
            } catch (Exception e) {
                String msg = sanitizeUserError(e.getMessage(), "Historical archive unavailable");
                mainHandler.post(() -> callback.onError(msg));
            }
        });
    }

    public void fetchRainViewerTileUrl(ResultCallback<String> callback) {
        ioExecutor.execute(() -> {
            try {
                String url = provider.fetchLatestRainViewerTileTemplate();
                mainHandler.post(() -> callback.onSuccess(url));
            } catch (Exception e) {
                String msg = sanitizeUserError(e.getMessage(), "Radar unavailable");
                mainHandler.post(() -> callback.onError(msg));
            }
        });
    }

    public void saveLocation(String name, String adminArea, String country, double lat, double lon, boolean makePrimary) {
        KaktaruaDatabase.DB_EXECUTOR.execute(() -> {
            if (makePrimary) dao.clearPrimaryLocations();
            if (dao.countLocationNear(lat, lon) == 0) {
                String cloudId = "loc_" + Math.abs((name + lat + lon).hashCode());
                SavedLocationEntity entity = new SavedLocationEntity(
                        cloudId, name, "", adminArea != null ? adminArea : "",
                        country != null ? country : "Bangladesh",
                        lat, lon, true, makePrimary, System.currentTimeMillis()
                );
                dao.insertSavedLocation(entity);
                if (firestoreRepository.isSignedIn()) {
                    firestoreRepository.saveCloudLocation(cloudId, name, "", adminArea, country, lat, lon, true, makePrimary);
                }
            }
        });
    }

    public void renameLocation(SavedLocationEntity entity, String newLabel) {
        KaktaruaDatabase.DB_EXECUTOR.execute(() -> {
            entity.customLabel = newLabel;
            entity.updatedAtMillis = System.currentTimeMillis();
            dao.updateSavedLocation(entity);
            if (firestoreRepository.isSignedIn()) {
                firestoreRepository.saveCloudLocation(entity.cloudDocId, entity.name, newLabel,
                        entity.adminArea, entity.country, entity.latitude, entity.longitude,
                        entity.alertsEnabled, entity.primaryLocation);
            }
        });
    }

    public void toggleLocationAlerts(SavedLocationEntity entity, boolean enabled) {
        KaktaruaDatabase.DB_EXECUTOR.execute(() -> {
            entity.alertsEnabled = enabled;
            entity.updatedAtMillis = System.currentTimeMillis();
            dao.updateSavedLocation(entity);
        });
    }

    public void deleteLocation(SavedLocationEntity entity) {
        KaktaruaDatabase.DB_EXECUTOR.execute(() -> dao.deleteSavedLocation(entity));
    }

    public void cacheAlerts(List<CloudModels.WeatherAlertItem> items) {
        if (items == null || items.isEmpty()) return;
        KaktaruaDatabase.DB_EXECUTOR.execute(() -> {
            List<AlertHistoryEntity> entities = new ArrayList<>();
            long now = System.currentTimeMillis();
            for (CloudModels.WeatherAlertItem a : items) {
                String id = (a.id != null && !a.id.isEmpty()) ? a.id : ("alert_" + Math.abs((a.title + a.location).hashCode()));
                entities.add(new AlertHistoryEntity(
                        id, a.title, a.alertType, a.severity, a.location, a.description,
                        a.expectedImpact, a.recommendedActions, a.source, a.publishedBy,
                        a.expiresAtText, a.automated, now
                ));
            }
            dao.upsertAlerts(entities);
        });
    }

    public void saveAgricultureProfile(String cropType, String plantingDate, String growthStage,
                                       String locationName, double lat, double lon, String notes) {
        KaktaruaDatabase.DB_EXECUTOR.execute(() -> {
            AgricultureProfileEntity entity = new AgricultureProfileEntity(
                    "", cropType, plantingDate, growthStage, locationName, lat, lon, notes, System.currentTimeMillis()
            );
            dao.insertAgricultureProfile(entity);
            if (firestoreRepository.isSignedIn()) {
                firestoreRepository.saveCloudAgricultureProfile(cropType, plantingDate, growthStage, locationName, lat, lon, notes);
            }
        });
    }

    public void deleteAgricultureProfile(AgricultureProfileEntity entity) {
        KaktaruaDatabase.DB_EXECUTOR.execute(() -> dao.deleteAgricultureProfile(entity));
    }

    private String buildLocationKey(double lat, double lon) {
        return String.format(Locale.US, "%.2f_%.2f", lat, lon);
    }
}
