package com.example.data.remote;

import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.example.BuildConfig;
import com.example.data.ai.CloudflareProxyAiClient;
import com.example.data.model.BangladeshStationRegistry;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * Multi-source meteorological station observation engine fusing 95 verified endpoints in parallel:
 *  1. Official Bangladesh synoptic bulletins (55 stations — exact 0300Z recorded min & 1200Z max)
 *  2. Real-time aviation airport METAR JSON (8 Bangladesh + 8 bordering regional airports, 30-60 min updates)
 *  3. Bordering regional synoptic stations (24 transboundary stations for border-district calibration)
 *
 * Strictly isolates Bangladesh National Highest/Lowest extremes to inBangladesh == true stations,
 * while seamlessly fusing fresher airport readings with official 24h synoptic extremes.
 */
public final class SynopObservationClient {

    private static final String TAG = "SynopObservationClient";
    private static final String DIRECT_BD_SYNOP_BASE = "https://www.ogimet.com/cgi-bin/getsynop?state=Ban&begin=";
    private static final String DIRECT_BORDER_SYNOP_BASE = "https://www.ogimet.com/cgi-bin/getsynop?block=42&begin=";
    private static final String METAR_API_BASE = "https://aviationweather.gov/api/data/metar?hours=24&format=json&ids=";
    private static final long CACHE_TTL_MS = 12 * 60 * 1000L; // 12 minutes
    private static final double DOMESTIC_PRIORITY_RADIUS_KM = 35.0;

    private static final OkHttpClient HTTP = new OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build();

    private static final ExecutorService FETCH_POOL = Executors.newFixedThreadPool(3, r -> {
        Thread t = new Thread(r, "kaktarua-station-net");
        t.setDaemon(true);
        return t;
    });

    private static final Object LOCK = new Object();
    private static volatile StationDataset cachedDataset;

    public static final class StationObservation {
        public final BangladeshStationRegistry.StationInfo station;
        @Nullable public final Double latestTempC;
        public final long latestObsUtcMillis;
        @Nullable public final Double recordedMaxC;
        public final long recordedMaxUtcMillis;
        @Nullable public final Double recordedMinC;
        public final long recordedMinUtcMillis;
        @Nullable public final Double dewPointC;
        @Nullable public final Integer humidityPct;
        @Nullable public final Double pressureHpa;
        @Nullable public final Double windSpeedKmh;
        @Nullable public final Integer windDirectionDeg;
        @Nullable public final Integer cloudCoverPct;
        @Nullable public final Double visibilityKm;
        @Nullable public final Double rainfall24hMm;
        @Nullable public final Integer weatherCode;

        public StationObservation(BangladeshStationRegistry.StationInfo station,
                                  @Nullable Double latestTempC, long latestObsUtcMillis,
                                  @Nullable Double recordedMaxC, long recordedMaxUtcMillis,
                                  @Nullable Double recordedMinC, long recordedMinUtcMillis,
                                  @Nullable Double dewPointC, @Nullable Integer humidityPct,
                                  @Nullable Double pressureHpa, @Nullable Double windSpeedKmh,
                                  @Nullable Integer windDirectionDeg, @Nullable Integer cloudCoverPct,
                                  @Nullable Double visibilityKm, @Nullable Double rainfall24hMm,
                                  @Nullable Integer weatherCode) {
            this.station = station;
            this.latestTempC = latestTempC;
            this.latestObsUtcMillis = latestObsUtcMillis;
            this.recordedMaxC = recordedMaxC;
            this.recordedMaxUtcMillis = recordedMaxUtcMillis;
            this.recordedMinC = recordedMinC;
            this.recordedMinUtcMillis = recordedMinUtcMillis;
            this.dewPointC = dewPointC;
            this.humidityPct = humidityPct;
            this.pressureHpa = pressureHpa;
            this.windSpeedKmh = windSpeedKmh;
            this.windDirectionDeg = windDirectionDeg;
            this.cloudCoverPct = cloudCoverPct;
            this.visibilityKm = visibilityKm;
            this.rainfall24hMm = rainfall24hMm;
            this.weatherCode = weatherCode;
        }
    }

    public static final class MatchedStation {
        public final StationObservation observation;
        public final double distanceKm;

        public MatchedStation(StationObservation observation, double distanceKm) {
            this.observation = observation;
            this.distanceKm = distanceKm;
        }
    }

    /**
     * Spatial regional fog & sky-obscuration summary aggregated from all fresh nearby
     * synoptic and airport METAR stations within a given radius (~85-95 km).
     */
    public static final class RegionalFogObservation {
        public final int stationsEvaluated;
        public final int stationsReportingFog;
        public final int stationsReportingMist;
        public final boolean strongRegionalFog;
        public final boolean denseRegionalFog;
        public final boolean moderateMistDetected;
        @Nullable public final Double effectiveVisibilityKm;
        @Nullable public final Integer effectiveCloudCoverPct;
        public final double nearestStationDistanceKm;
        @Nullable public final Integer nearestStationCloudCoverPct;
        @NonNull public final String summaryText;

        public RegionalFogObservation(int stationsEvaluated,
                                      int stationsReportingFog,
                                      int stationsReportingMist,
                                      boolean strongRegionalFog,
                                      boolean denseRegionalFog,
                                      boolean moderateMistDetected,
                                      @Nullable Double effectiveVisibilityKm,
                                      @Nullable Integer effectiveCloudCoverPct,
                                      double nearestStationDistanceKm,
                                      @Nullable Integer nearestStationCloudCoverPct,
                                      @NonNull String summaryText) {
            this.stationsEvaluated = stationsEvaluated;
            this.stationsReportingFog = stationsReportingFog;
            this.stationsReportingMist = stationsReportingMist;
            this.strongRegionalFog = strongRegionalFog;
            this.denseRegionalFog = denseRegionalFog;
            this.moderateMistDetected = moderateMistDetected;
            this.effectiveVisibilityKm = effectiveVisibilityKm;
            this.effectiveCloudCoverPct = effectiveCloudCoverPct;
            this.nearestStationDistanceKm = nearestStationDistanceKm;
            this.nearestStationCloudCoverPct = nearestStationCloudCoverPct;
            this.summaryText = summaryText;
        }
    }

    public static final class StationDataset {
        public final Map<String, StationObservation> byStationId;
        public final List<StationObservation> allObservations;
        @Nullable public final StationObservation nationalHighest;
        @Nullable public final StationObservation nationalLowest;
        public final long fetchedAtMillis;

        public StationDataset(Map<String, StationObservation> byStationId,
                              List<StationObservation> allObservations,
                              @Nullable StationObservation nationalHighest,
                              @Nullable StationObservation nationalLowest,
                              long fetchedAtMillis) {
            this.byStationId = Collections.unmodifiableMap(byStationId);
            this.allObservations = Collections.unmodifiableList(allObservations);
            this.nationalHighest = nationalHighest;
            this.nationalLowest = nationalLowest;
            this.fetchedAtMillis = fetchedAtMillis;
        }

        public boolean isFresh() {
            return (System.currentTimeMillis() - fetchedAtMillis) < CACHE_TTL_MS;
        }

        /**
         * Finds the closest reporting station within maxKm of the given coordinate.
         * When preferDomestic is true, strictly searches inBangladesh stations first.
         */
        @Nullable
        public MatchedStation findNearest(double lat, double lon, double maxKm) {
            return findNearestInternal(lat, lon, maxKm, false);
        }

        @Nullable
        private MatchedStation findNearestInternal(double lat, double lon, double maxKm, boolean domesticOnly) {
            StationObservation bestSynop = null;
            double bestSynopDist = Double.MAX_VALUE;
            StationObservation bestMetar = null;
            double bestMetarDist = Double.MAX_VALUE;

            for (StationObservation obs : allObservations) {
                if (domesticOnly && !obs.station.inBangladesh) continue;
                if (obs.latestTempC == null && obs.recordedMinC == null && obs.recordedMaxC == null) {
                    continue;
                }
                double d = BangladeshStationRegistry.distanceKm(lat, lon, obs.station.lat, obs.station.lon);
                if (d > maxKm) continue;

                if (obs.station.isMetar) {
                    if (d < bestMetarDist) {
                        bestMetarDist = d;
                        bestMetar = obs;
                    }
                } else {
                    if (d < bestSynopDist) {
                        bestSynopDist = d;
                        bestSynop = obs;
                    }
                }
            }

            if (bestSynop != null && bestMetar != null) {
                // Fuse official SYNOP extremes with fresher live METAR reading when nearby
                if (bestMetarDist <= Math.min(25.0, bestSynopDist + 15.0)
                        && bestMetar.latestObsUtcMillis > bestSynop.latestObsUtcMillis) {
                    StationObservation fused = fuseSynopWithFresherMetar(bestSynop, bestMetar);
                    return new MatchedStation(fused, Math.min(bestSynopDist, bestMetarDist));
                }
                return bestSynopDist <= bestMetarDist + 10.0
                        ? new MatchedStation(bestSynop, bestSynopDist)
                        : new MatchedStation(bestMetar, bestMetarDist);
            }
            if (bestSynop != null) return new MatchedStation(bestSynop, bestSynopDist);
            if (bestMetar != null) return new MatchedStation(bestMetar, bestMetarDist);
            return null;
        }

        /**
         * Finds the best reporting station for a named Bangladesh district:
         * 1. Exact district match among domestic Bangladesh stations (fusing official SYNOP extremes
         *    with fresher 30-60 min Bangladesh airport METAR when both exist in the district).
         * 2. Nearest domestic Bangladesh station within 35 km.
         * 3. Secondary spatial calibration fallback to nearest regional station (including border
         *    stations) within maxFallbackKm only when no Bangladesh station lies within 35 km.
         */
        @Nullable
        public MatchedStation findBestForDistrict(@Nullable String districtNameEn,
                                                  double lat, double lon,
                                                  double maxFallbackKm) {
            StationObservation bestDistrictSynop = null;
            double bestDistrictSynopDist = Double.MAX_VALUE;
            StationObservation bestDistrictMetar = null;
            double bestDistrictMetarDist = Double.MAX_VALUE;

            if (districtNameEn != null && !districtNameEn.trim().isEmpty()) {
                for (StationObservation obs : allObservations) {
                    if (!obs.station.inBangladesh) continue;
                    if (obs.recordedMinC == null && obs.recordedMaxC == null && obs.latestTempC == null) {
                        continue;
                    }
                    if (BangladeshStationRegistry.matchesDistrict(obs.station, districtNameEn)) {
                        double d = BangladeshStationRegistry.distanceKm(lat, lon, obs.station.lat, obs.station.lon);
                        if (obs.station.isMetar) {
                            if (d < bestDistrictMetarDist) {
                                bestDistrictMetarDist = d;
                                bestDistrictMetar = obs;
                            }
                        } else {
                            if (d < bestDistrictSynopDist) {
                                bestDistrictSynopDist = d;
                                bestDistrictSynop = obs;
                            }
                        }
                    }
                }
            }

            if (bestDistrictSynop != null && bestDistrictMetar != null) {
                StationObservation fused = fuseSynopWithFresherMetar(bestDistrictSynop, bestDistrictMetar);
                return new MatchedStation(fused, Math.min(bestDistrictSynopDist, bestDistrictMetarDist));
            }
            if (bestDistrictSynop != null) {
                return new MatchedStation(bestDistrictSynop, bestDistrictSynopDist);
            }
            if (bestDistrictMetar != null) {
                return new MatchedStation(bestDistrictMetar, bestDistrictMetarDist);
            }

            // 2. Prefer any domestic Bangladesh station within 35 km
            MatchedStation domesticNear = findNearestInternal(
                    lat, lon, Math.min(DOMESTIC_PRIORITY_RADIUS_KM, maxFallbackKm), true);
            if (domesticNear != null) {
                return domesticNear;
            }

            // 3. Border district spatial calibration fallback (may include nearby border stations)
            return findNearestInternal(lat, lon, maxFallbackKm, false);
        }

        /**
         * Aggregates real-time ground-truth fog, visibility, and low-sky obscuration reports across
         * all fresh nearby stations (SYNOP + airport METAR) around a coordinate.
         * Radiation/advection fog decks over the Indo-Gangetic / Bangladesh plains span 60-200 km,
         * so fusing surrounding stations catches widespread fog even for upazilas 35-85 km from
         * the nearest synoptic/airport site.
         */
        @Nullable
        public RegionalFogObservation assessRegionalFog(double lat, double lon,
                                                        double radiusKm, long maxAgeMs) {
            long now = System.currentTimeMillis();
            int evaluated = 0;
            int fogCount = 0;
            int denseCount = 0;
            int mistCount = 0;
            double nearestDist = Double.MAX_VALUE;
            Integer nearestCloud = null;
            boolean nearestReportedFog = false;
            boolean nearestReportedDense = false;

            double visWeightSum = 0.0;
            double visWeightedVal = 0.0;
            double cloudWeightSum = 0.0;
            double cloudWeightedVal = 0.0;
            double minFogVis = Double.MAX_VALUE;
            StringBuilder evidence = new StringBuilder();
            int evidenceEntries = 0;

            for (StationObservation obs : allObservations) {
                if (obs.latestObsUtcMillis <= 0L) continue;
                long age = now - obs.latestObsUtcMillis;
                if (age < -15 * 60 * 1000L || age > maxAgeMs) continue;

                double d = BangladeshStationRegistry.distanceKm(lat, lon, obs.station.lat, obs.station.lon);
                if (d > radiusKm) continue;

                boolean hasSkyOrVis = obs.visibilityKm != null || obs.weatherCode != null || obs.cloudCoverPct != null;
                if (!hasSkyOrVis) continue;

                evaluated++;
                double weight = 1.0 / Math.max(8.0, d);
                if (obs.station.isMetar) weight *= 1.35; // 30-60 min fresher airport reading

                boolean isDense = (obs.weatherCode != null && obs.weatherCode == 48)
                        || (obs.visibilityKm != null && obs.visibilityKm <= 1.0);
                boolean isFog = isDense
                        || (obs.weatherCode != null && obs.weatherCode == 45)
                        || (obs.visibilityKm != null && obs.visibilityKm <= 2.2);
                boolean isMist = !isFog && obs.visibilityKm != null && obs.visibilityKm <= 4.2;

                if (d < nearestDist) {
                    nearestDist = d;
                    nearestCloud = obs.cloudCoverPct;
                    nearestReportedFog = isFog;
                    nearestReportedDense = isDense;
                }

                if (isFog) {
                    fogCount++;
                    if (isDense) denseCount++;
                    if (obs.visibilityKm != null && obs.visibilityKm > 0.0 && obs.visibilityKm < minFogVis) {
                        minFogVis = obs.visibilityKm;
                    }
                    if (evidenceEntries < 3) {
                        if (evidenceEntries > 0) evidence.append("; ");
                        String label = obs.station.inBangladesh ? obs.station.nameEn : "Regional station";
                        evidence.append(label);
                        if (obs.visibilityKm != null) {
                            evidence.append(String.format(Locale.US, " vis %.1fkm", obs.visibilityKm));
                        }
                        evidence.append(isDense ? " dense fog" : " fog");
                        evidenceEntries++;
                    }
                } else if (isMist) {
                    mistCount++;
                }

                if (obs.visibilityKm != null && obs.visibilityKm > 0.0) {
                    visWeightSum += weight;
                    visWeightedVal += obs.visibilityKm * weight;
                }
                if (obs.cloudCoverPct != null) {
                    cloudWeightSum += weight;
                    cloudWeightedVal += obs.cloudCoverPct * weight;
                }
            }

            if (evaluated == 0) return null;

            Double effVis = visWeightSum > 0.0
                    ? Math.round((visWeightedVal / visWeightSum) * 10.0) / 10.0
                    : null;
            if (minFogVis < Double.MAX_VALUE && (effVis == null || minFogVis < effVis)) {
                // Blend minimum regional fog visibility with distance-weighted mean so one clear distant
                // station does not erase active dense fog right over the user's area.
                effVis = effVis != null
                        ? Math.round(((minFogVis * 0.65) + (effVis * 0.35)) * 10.0) / 10.0
                        : minFogVis;
            }
            Integer effCloud = cloudWeightSum > 0.0
                    ? (int) Math.round(cloudWeightedVal / cloudWeightSum)
                    : null;

            boolean strongFog = (nearestReportedFog && nearestDist <= 65.0)
                    || fogCount >= 2
                    || (fogCount == 1 && evaluated == 1 && nearestDist <= 90.0);
            boolean denseFog = (nearestReportedDense && nearestDist <= 65.0)
                    || denseCount >= 2
                    || (strongFog && effVis != null && effVis <= 1.1);
            boolean modMist = !strongFog && ((mistCount >= 1 && nearestDist <= 60.0) || mistCount >= 2);

            return new RegionalFogObservation(
                    evaluated,
                    fogCount,
                    mistCount,
                    strongFog,
                    denseFog,
                    modMist,
                    effVis,
                    effCloud,
                    nearestDist,
                    nearestCloud,
                    evidence.toString()
            );
        }
    }

    /**
     * Combines official 24-hour SYNOP recorded min/max & rainfall with fresher 30-60 min airport
     * METAR live air temperature, dew point, humidity, pressure, wind, and visibility.
     */
    @NonNull
    private static StationObservation fuseSynopWithFresherMetar(@NonNull StationObservation synop,
                                                                @NonNull StationObservation metar) {
        boolean metarIsNewer = metar.latestObsUtcMillis > synop.latestObsUtcMillis;
        Double latestTemp = (metarIsNewer && metar.latestTempC != null) ? metar.latestTempC : synop.latestTempC;
        long latestTs = (metarIsNewer && metar.latestTempC != null) ? metar.latestObsUtcMillis : synop.latestObsUtcMillis;

        Double recMax = synop.recordedMaxC != null ? synop.recordedMaxC : metar.recordedMaxC;
        long recMaxTs = synop.recordedMaxC != null ? synop.recordedMaxUtcMillis : metar.recordedMaxUtcMillis;
        if (recMax != null && latestTemp != null && latestTemp > recMax) {
            recMax = latestTemp;
            recMaxTs = latestTs;
        }

        Double recMin = synop.recordedMinC != null ? synop.recordedMinC : metar.recordedMinC;
        long recMinTs = synop.recordedMinC != null ? synop.recordedMinUtcMillis : metar.recordedMinUtcMillis;
        if (recMin != null && latestTemp != null && latestTemp < recMin) {
            recMin = latestTemp;
            recMinTs = latestTs;
        }

        Double dew = (metarIsNewer && metar.dewPointC != null) ? metar.dewPointC : synop.dewPointC;
        Integer hum = (metarIsNewer && metar.humidityPct != null) ? metar.humidityPct : synop.humidityPct;
        Double press = (metarIsNewer && metar.pressureHpa != null) ? metar.pressureHpa : synop.pressureHpa;
        Double wind = (metarIsNewer && metar.windSpeedKmh != null) ? metar.windSpeedKmh : synop.windSpeedKmh;
        Integer windDir = (metarIsNewer && metar.windDirectionDeg != null) ? metar.windDirectionDeg : synop.windDirectionDeg;
        Integer cloud = (metarIsNewer && metar.cloudCoverPct != null) ? metar.cloudCoverPct : synop.cloudCoverPct;
        Double vis = (metarIsNewer && metar.visibilityKm != null) ? metar.visibilityKm : synop.visibilityKm;
        Double rain = synop.rainfall24hMm != null ? synop.rainfall24hMm : metar.rainfall24hMm;
        Integer wxCode = (metarIsNewer && metar.weatherCode != null) ? metar.weatherCode : synop.weatherCode;

        return new StationObservation(
                synop.station,
                latestTemp, latestTs,
                recMax, recMaxTs,
                recMin, recMinTs,
                dew, hum, press, wind, windDir, cloud, vis, rain, wxCode
        );
    }

    private SynopObservationClient() {}

    /**
     * Returns the latest cached or freshly fused 95-endpoint station observation dataset.
     * Fetches Bangladesh SYNOP, 16-airport live METAR JSON, and border SYNOP concurrently.
     * Never throws; returns null (or stale cache) if offline so primary forecast flows stay fast.
     */
    @Nullable
    public static StationDataset fetchLatestBlocking(boolean forceRefresh) {
        StationDataset existing = cachedDataset;
        if (!forceRefresh && existing != null && existing.isFresh() && !existing.allObservations.isEmpty()) {
            return existing;
        }
        synchronized (LOCK) {
            existing = cachedDataset;
            if (!forceRefresh && existing != null && existing.isFresh() && !existing.allObservations.isEmpty()) {
                return existing;
            }
            try {
                // Launch primary SYNOP + 16-airport live METAR JSON in parallel
                Future<PrimarySynopResult> synopFuture = FETCH_POOL.submit(SynopObservationClient::downloadPrimarySynop);
                Future<String> metarFuture = FETCH_POOL.submit(SynopObservationClient::downloadMetarJson);

                PrimarySynopResult primaryResult = null;
                try {
                    primaryResult = synopFuture.get(16, TimeUnit.SECONDS);
                } catch (Exception e) {
                    Log.w(TAG, "Primary SYNOP fetch timed out/failed: " + e.getMessage());
                }

                // If primary feed did not already include border stations (e.g., direct fallback or v2 worker),
                // fetch compact filtered border SYNOP stream concurrently while waiting for METAR
                Future<String> borderFuture = null;
                if (primaryResult == null || !primaryResult.includesBorderStations) {
                    borderFuture = FETCH_POOL.submit(SynopObservationClient::downloadFilteredBorderSynop);
                }

                String metarJson = null;
                try {
                    metarJson = metarFuture.get(12, TimeUnit.SECONDS);
                } catch (Exception e) {
                    Log.w(TAG, "Live METAR fetch skipped: " + e.getMessage());
                }

                String borderSynopText = null;
                if (borderFuture != null) {
                    try {
                        borderSynopText = borderFuture.get(10, TimeUnit.SECONDS);
                    } catch (Exception ignored) {
                        // Optional border spatial calibration — never block primary data
                    }
                }

                Map<String, MutableStationAcc> accMap = new HashMap<>();
                if (primaryResult != null && primaryResult.rawText != null && !primaryResult.rawText.trim().isEmpty()) {
                    parseSynopIntoAcc(primaryResult.rawText, accMap);
                }
                if (borderSynopText != null && !borderSynopText.trim().isEmpty()) {
                    parseSynopIntoAcc(borderSynopText, accMap);
                }
                if (metarJson != null && !metarJson.trim().isEmpty()) {
                    parseMetarJsonIntoAcc(metarJson, accMap);
                }

                StationDataset dataset = buildDataset(accMap);
                if (!dataset.allObservations.isEmpty()) {
                    cachedDataset = dataset;
                    return dataset;
                }
            } catch (Exception e) {
                Log.w(TAG, "Station observation sync skipped: " + e.getMessage());
            }
            return existing;
        }
    }

    private static final class PrimarySynopResult {
        final String rawText;
        final boolean includesBorderStations;

        PrimarySynopResult(String rawText, boolean includesBorderStations) {
            this.rawText = rawText;
            this.includesBorderStations = includesBorderStations;
        }
    }

    @Nullable
    private static PrimarySynopResult downloadPrimarySynop() throws IOException {
        // 1. Prefer Cloudflare Worker edge-cached /v1/synop (v3 returns BD + filtered 24 border stations)
        String edgeUrl = CloudflareProxyAiClient.getSynopEdgeEndpointIfSupported();
        if (edgeUrl != null) {
            try {
                Request.Builder rb = new Request.Builder()
                        .url(edgeUrl)
                        .header("X-Meghdoot-App", BuildConfig.APPLICATION_ID)
                        .header("User-Agent", "KaktaruaWeatherBird/2.0");
                String token = CloudflareProxyAiClient.getProxyTokenForEdge();
                if (!token.isEmpty()) {
                    rb.header("X-Meghdoot-Token", token);
                }
                try (Response resp = HTTP.newCall(rb.build()).execute()) {
                    if (resp.isSuccessful() && resp.body() != null) {
                        String body = resp.body().string();
                        if (body.contains("AAXX")) {
                            boolean hasBorder = body.contains("\n42") || body.startsWith("42");
                            return new PrimarySynopResult(body, hasBorder);
                        }
                    }
                }
            } catch (Exception ignored) {
                // Fall through transparently to direct feed
            }
        }

        // 2. Direct 26-hour UTC synoptic window for Bangladesh (captures latest 0300Z Min & 1200Z Max)
        String beginParam = buildUtcBeginParam(26);
        Request req = new Request.Builder()
                .url(DIRECT_BD_SYNOP_BASE + beginParam)
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) KaktaruaWeatherBird/2.0")
                .build();
        try (Response resp = HTTP.newCall(req).execute()) {
            if (!resp.isSuccessful()) {
                throw new IOException("HTTP " + resp.code());
            }
            ResponseBody body = resp.body();
            return body != null ? new PrimarySynopResult(body.string(), false) : null;
        }
    }

    /**
     * Streams regional block-42 synoptic bulletins line-by-line and keeps strictly the 24 bordering
     * stations surrounding Bangladesh so memory and bandwidth remain minimal.
     */
    @Nullable
    private static String downloadFilteredBorderSynop() {
        String beginParam = buildUtcBeginParam(14);
        Request req = new Request.Builder()
                .url(DIRECT_BORDER_SYNOP_BASE + beginParam)
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) KaktaruaWeatherBird/2.0")
                .build();
        try (Response resp = HTTP.newCall(req).execute()) {
            if (!resp.isSuccessful() || resp.body() == null) return null;
            StringBuilder filtered = new StringBuilder(16384);
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(resp.body().byteStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    if (line.length() < 6 || line.charAt(0) != '4' || line.charAt(1) != '2') continue;
                    int comma = line.indexOf(',');
                    if (comma == 5) {
                        String id = line.substring(0, 5);
                        if (BangladeshStationRegistry.isBorderSynopId(id)) {
                            filtered.append(line).append('\n');
                        }
                    }
                }
            }
            return filtered.toString();
        } catch (Exception e) {
            return null;
        }
    }

    @Nullable
    private static String downloadMetarJson() {
        String csv = BangladeshStationRegistry.getAllMetarIcaoCsv();
        if (csv.isEmpty()) return null;
        Request req = new Request.Builder()
                .url(METAR_API_BASE + csv)
                .header("Accept", "application/json")
                .header("User-Agent", "KaktaruaWeatherBird/2.0")
                .build();
        try (Response resp = HTTP.newCall(req).execute()) {
            if (!resp.isSuccessful() || resp.body() == null) return null;
            return resp.body().string();
        } catch (Exception e) {
            return null;
        }
    }

    @NonNull
    private static String buildUtcBeginParam(int hoursAgo) {
        SimpleDateFormat fmt = new SimpleDateFormat("yyyyMMddHH", Locale.US);
        fmt.setTimeZone(TimeZone.getTimeZone("UTC"));
        Calendar cal = Calendar.getInstance(TimeZone.getTimeZone("UTC"));
        cal.add(Calendar.HOUR_OF_DAY, -hoursAgo);
        return fmt.format(cal.getTime()) + "00";
    }

    // =========================================================================
    // ACCUMULATOR & DATASET BUILDER
    // =========================================================================

    private static final class MutableStationAcc {
        final BangladeshStationRegistry.StationInfo station;
        Double latestTempC;
        long latestObsUtcMillis = 0L;
        Double recordedMaxC;
        long recordedMaxUtcMillis = 0L;
        Double recordedMinC;
        long recordedMinUtcMillis = 0L;
        Double fallbackMaxFrom1sTTT;
        long fallbackMaxUtc = 0L;
        Double fallbackMinFrom1sTTT;
        long fallbackMinUtc = 0L;
        Double dewPointC;
        Integer humidityPct;
        Double pressureHpa;
        Double windSpeedKmh;
        Integer windDirectionDeg;
        Integer cloudCoverPct;
        Double visibilityKm;
        Double rainfall24hMm;
        Integer weatherCode;

        MutableStationAcc(BangladeshStationRegistry.StationInfo station) {
            this.station = station;
        }
    }

    @NonNull
    static StationDataset parseSynopFeed(@NonNull String rawText) {
        Map<String, MutableStationAcc> accMap = new HashMap<>();
        parseSynopIntoAcc(rawText, accMap);
        return buildDataset(accMap);
    }

    // =========================================================================
    // WMO FM-12 SYNOP DECODER
    // =========================================================================

    private static void parseSynopIntoAcc(@NonNull String rawText,
                                          @NonNull Map<String, MutableStationAcc> accMap) {
        String[] lines = rawText.split("\\r?\\n");
        Calendar utcCal = Calendar.getInstance(TimeZone.getTimeZone("UTC"));

        for (String rawLine : lines) {
            String line = rawLine.trim();
            if (line.isEmpty() || line.startsWith("#")) continue;

            // CSV: stationId,YYYY,MM,DD,HH,mm,AAXX ...
            String[] cols = line.split(",", 7);
            if (cols.length < 7) continue;

            String stationId = cols[0].trim();
            BangladeshStationRegistry.StationInfo station = BangladeshStationRegistry.findById(stationId);
            if (station == null) continue;

            long obsMillis = parseUtcMillis(utcCal, cols[1], cols[2], cols[3], cols[4], cols[5]);
            if (obsMillis <= 0L) continue;

            String msg = cols[6].replace("=", "").trim();
            String[] tokens = msg.split("\\s+");
            if (tokens.length < 5 || !"AAXX".equals(tokens[0])) continue;

            // Wind speed unit indicator iW is the 5th char of YYGGiW (tokens[1]):
            // 0 or 1 = m/s, 3 or 4 = knots
            boolean windInKnots = false;
            if (tokens[1].length() == 5) {
                char iw = tokens[1].charAt(4);
                windInKnots = (iw == '3' || iw == '4');
            }

            MutableStationAcc acc = accMap.get(stationId);
            if (acc == null) {
                acc = new MutableStationAcc(station);
                accMap.put(stationId, acc);
            }

            boolean isNewerObs = obsMillis >= acc.latestObsUtcMillis;

            // tokens[3] = iRiXhVV (visibility in last 2 chars)
            Double parsedVisKm = parseVisibilityKm(tokens[3]);

            // tokens[4] = Nddff (cloud octas, wind dir tens of deg, wind speed)
            Integer parsedCloudPct = null;
            Integer parsedWindDir = null;
            Double parsedWindKmh = null;
            if (tokens[4].length() == 5) {
                char nChar = tokens[4].charAt(0);
                if (nChar >= '0' && nChar <= '8') {
                    parsedCloudPct = Math.round((nChar - '0') * 100f / 8f);
                } else if (nChar == '9') {
                    parsedCloudPct = 100;
                }
                String ddStr = tokens[4].substring(1, 3);
                String ffStr = tokens[4].substring(3, 5);
                if (isDigits(ddStr)) {
                    int dd = Integer.parseInt(ddStr);
                    if (dd >= 0 && dd <= 36) {
                        parsedWindDir = dd * 10;
                    }
                }
                if (isDigits(ffStr)) {
                    int ff = Integer.parseInt(ffStr);
                    if (ff < 99) {
                        parsedWindKmh = windInKnots ? (ff * 1.852) : (ff * 3.6);
                    }
                }
            }

            boolean inSec3 = false;
            boolean inSec5 = false;
            Double sec1Temp = null;
            Double sec1Dew = null;
            Double sec1Pressure = null;
            Integer sec1WeatherCode = null;
            boolean sec1HasTemp = false;
            boolean sec1HasDew = false;

            for (int i = 5; i < tokens.length; i++) {
                String t = tokens[i];
                if ("333".equals(t)) {
                    inSec3 = true;
                    continue;
                }
                if ("444".equals(t) || "555".equals(t)) {
                    inSec5 = true;
                    continue;
                }
                if (inSec5 || t.length() != 5) continue;

                char lead = t.charAt(0);
                if (!inSec3) {
                    if (lead == '1' && !sec1HasTemp) {
                        sec1Temp = parseSignedTemp(t);
                        sec1HasTemp = true;
                    } else if (lead == '2' && !sec1HasDew) {
                        sec1Dew = parseSignedTemp(t);
                        sec1HasDew = true;
                    } else if (lead == '4' && sec1Pressure == null) {
                        sec1Pressure = parseSeaLevelPressure(t);
                    } else if (lead == '7' && sec1WeatherCode == null) {
                        sec1WeatherCode = parsePresentWeatherToWmo(t);
                    }
                } else {
                    if (lead == '1') {
                        // Official recorded maximum temperature (1200Z)
                        Double maxVal = parseSignedTemp(t);
                        if (maxVal != null && isReasonableRegionalTemp(maxVal)
                                && obsMillis >= acc.recordedMaxUtcMillis) {
                            acc.recordedMaxC = maxVal;
                            acc.recordedMaxUtcMillis = obsMillis;
                        }
                    } else if (lead == '2') {
                        // Official recorded minimum temperature (0300Z)
                        Double minVal = parseSignedTemp(t);
                        if (minVal != null && isReasonableRegionalTemp(minVal)
                                && obsMillis >= acc.recordedMinUtcMillis) {
                            acc.recordedMinC = minVal;
                            acc.recordedMinUtcMillis = obsMillis;
                        }
                    } else if (lead == '7' && isDigits(t.substring(1))) {
                        int rrrr = Integer.parseInt(t.substring(1));
                        double mm = (rrrr == 9999) ? 0.1 : (rrrr / 10.0);
                        if (mm >= 0.0 && mm <= 600.0 && (acc.rainfall24hMm == null || isNewerObs)) {
                            acc.rainfall24hMm = mm;
                        }
                    }
                }
            }

            if (sec1Temp != null && isReasonableRegionalTemp(sec1Temp)) {
                if (acc.fallbackMaxFrom1sTTT == null || sec1Temp > acc.fallbackMaxFrom1sTTT) {
                    acc.fallbackMaxFrom1sTTT = sec1Temp;
                    acc.fallbackMaxUtc = obsMillis;
                }
                if (acc.fallbackMinFrom1sTTT == null || sec1Temp < acc.fallbackMinFrom1sTTT) {
                    acc.fallbackMinFrom1sTTT = sec1Temp;
                    acc.fallbackMinUtc = obsMillis;
                }
            }

            if (isNewerObs) {
                acc.latestObsUtcMillis = obsMillis;
                if (sec1Temp != null && isReasonableRegionalTemp(sec1Temp)) {
                    acc.latestTempC = sec1Temp;
                }
                if (sec1Dew != null && isReasonableRegionalTemp(sec1Dew)) {
                    acc.dewPointC = sec1Dew;
                }
                if (acc.latestTempC != null && acc.dewPointC != null) {
                    acc.humidityPct = computeRelativeHumidity(acc.latestTempC, acc.dewPointC);
                }
                if (sec1Pressure != null) acc.pressureHpa = sec1Pressure;
                if (parsedWindKmh != null) acc.windSpeedKmh = parsedWindKmh;
                if (parsedWindDir != null) acc.windDirectionDeg = parsedWindDir;
                if (parsedCloudPct != null) acc.cloudCoverPct = parsedCloudPct;
                if (parsedVisKm != null) acc.visibilityKm = parsedVisKm;
                if (sec1WeatherCode != null) acc.weatherCode = sec1WeatherCode;
            }
        }
    }

    // =========================================================================
    // LIVE AVIATION METAR JSON DECODER (30-60 MIN AIRPORT OBSERVATIONS)
    // =========================================================================

    private static void parseMetarJsonIntoAcc(@NonNull String json,
                                              @NonNull Map<String, MutableStationAcc> accMap) {
        try {
            JsonElement root = JsonParser.parseString(json);
            if (!root.isJsonArray()) return;
            JsonArray arr = root.getAsJsonArray();
            for (int i = 0; i < arr.size(); i++) {
                JsonElement el = arr.get(i);
                if (el == null || !el.isJsonObject()) continue;
                JsonObject obj = el.getAsJsonObject();

                String icao = optJsonString(obj, "icaoId");
                if (icao == null || icao.isEmpty()) continue;
                BangladeshStationRegistry.StationInfo station = BangladeshStationRegistry.findById(icao);
                if (station == null) continue;

                long obsMillis = parseMetarObsMillis(obj);
                if (obsMillis <= 0L) continue;

                Double tempC = optJsonDouble(obj, "temp");
                Double dewC = optJsonDouble(obj, "dewp");
                if (tempC != null && !isReasonableRegionalTemp(tempC)) tempC = null;
                if (dewC != null && !isReasonableRegionalTemp(dewC)) dewC = null;

                MutableStationAcc acc = accMap.get(station.stationId);
                if (acc == null) {
                    acc = new MutableStationAcc(station);
                    accMap.put(station.stationId, acc);
                }

                if (tempC != null) {
                    if (acc.fallbackMaxFrom1sTTT == null || tempC > acc.fallbackMaxFrom1sTTT) {
                        acc.fallbackMaxFrom1sTTT = tempC;
                        acc.fallbackMaxUtc = obsMillis;
                    }
                    if (acc.fallbackMinFrom1sTTT == null || tempC < acc.fallbackMinFrom1sTTT) {
                        acc.fallbackMinFrom1sTTT = tempC;
                        acc.fallbackMinUtc = obsMillis;
                    }
                }

                boolean isNewer = obsMillis >= acc.latestObsUtcMillis;
                if (isNewer) {
                    acc.latestObsUtcMillis = obsMillis;
                    if (tempC != null) acc.latestTempC = tempC;
                    if (dewC != null) acc.dewPointC = dewC;
                    if (acc.latestTempC != null && acc.dewPointC != null) {
                        acc.humidityPct = computeRelativeHumidity(acc.latestTempC, acc.dewPointC);
                    }

                    Double slp = optJsonDouble(obj, "slp");
                    if (slp == null) slp = optJsonDouble(obj, "altim");
                    if (slp != null) {
                        double hpa = (slp < 50.0) ? (slp * 33.8639) : slp;
                        if (hpa >= 920.0 && hpa <= 1055.0) {
                            acc.pressureHpa = Math.round(hpa * 10.0) / 10.0;
                        }
                    }

                    Double wspdKt = optJsonDouble(obj, "wspd");
                    if (wspdKt != null && wspdKt >= 0.0 && wspdKt <= 200.0) {
                        acc.windSpeedKmh = Math.round(wspdKt * 1.852 * 10.0) / 10.0;
                    }

                    Double wdir = optJsonDouble(obj, "wdir");
                    if (wdir != null && wdir >= 0.0 && wdir <= 360.0) {
                        acc.windDirectionDeg = (int) Math.round(wdir);
                    }

                    Double visKm = parseMetarVisibilityKm(obj);
                    if (visKm != null) acc.visibilityKm = visKm;

                    Integer cloudPct = parseMetarCloudCoverPct(obj);
                    if (cloudPct != null) acc.cloudCoverPct = cloudPct;

                    String wxStr = optJsonString(obj, "wxString");
                    Integer wmo = mapMetarWxToWmo(wxStr, cloudPct, visKm);
                    if (wmo != null) acc.weatherCode = wmo;
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "METAR parse error: " + e.getMessage());
        }
    }

    private static long parseMetarObsMillis(@NonNull JsonObject obj) {
        Double epochSec = optJsonDouble(obj, "obsTime");
        if (epochSec != null && epochSec > 1_500_000_000.0) {
            return (long) (epochSec * 1000.0);
        }
        String iso = optJsonString(obj, "reportTime");
        if (iso != null && iso.length() >= 19) {
            try {
                SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US);
                fmt.setTimeZone(TimeZone.getTimeZone("UTC"));
                Date d = fmt.parse(iso.substring(0, 19));
                if (d != null) return d.getTime();
            } catch (Exception ignored) {}
        }
        return 0L;
    }

    /**
     * Parses METAR visibility from aviationweather.gov JSON into km.
     * Supports integers ("6", "10+"), decimals ("0.5", "1.5"), fractions ("1/4", "1/2", "3/4"),
     * mixed fractions ("1 1/2"), and meter values (>100).
     */
    @Nullable
    public static Double parseMetarVisibilityValueKm(@Nullable String rawInput) {
        if (rawInput == null) return null;
        String raw = rawInput.trim().replace("+", "").replace("SM", "").trim();
        if (raw.isEmpty()) return null;
        try {
            double value;
            if (raw.contains("/")) {
                String[] parts = raw.split("\\s+");
                if (parts.length == 2 && parts[1].contains("/")) {
                    double whole = Double.parseDouble(parts[0]);
                    double frac = parseSimpleFraction(parts[1]);
                    if (frac < 0.0) return null;
                    value = whole + frac;
                } else {
                    value = parseSimpleFraction(raw);
                    if (value < 0.0) return null;
                }
            } else {
                value = Double.parseDouble(raw);
            }
            if (value < 0.0) return null;
            if (value > 100.0) {
                // Value reported in meters (e.g. 400m -> 0.4 km)
                if (value > 50000.0) return null;
                return Math.round((value / 1000.0) * 10.0) / 10.0;
            }
            return Math.round(value * 1.60934 * 10.0) / 10.0;
        } catch (Exception e) {
            return null;
        }
    }

    private static double parseSimpleFraction(@NonNull String frac) {
        String[] ab = frac.split("/");
        if (ab.length != 2) return -1.0;
        double num = Double.parseDouble(ab[0].trim());
        double den = Double.parseDouble(ab[1].trim());
        if (den <= 0.0) return -1.0;
        return num / den;
    }

    @Nullable
    private static Double parseMetarVisibilityKm(@NonNull JsonObject obj) {
        if (!obj.has("visib") || obj.get("visib").isJsonNull()) return null;
        try {
            return parseMetarVisibilityValueKm(obj.get("visib").getAsString());
        } catch (Exception e) {
            return null;
        }
    }

    @Nullable
    private static Integer parseMetarCloudCoverPct(@NonNull JsonObject obj) {
        if (!obj.has("clouds") || !obj.get("clouds").isJsonArray()) return null;
        JsonArray clouds = obj.getAsJsonArray("clouds");
        int maxPct = -1;
        for (int i = 0; i < clouds.size(); i++) {
            JsonElement ce = clouds.get(i);
            if (ce == null || !ce.isJsonObject()) continue;
            String cover = optJsonString(ce.getAsJsonObject(), "cover");
            if (cover == null) continue;
            String c = cover.trim().toUpperCase(Locale.US);
            int pct;
            switch (c) {
                case "SKC":
                case "CLR":
                case "CAVOK":
                case "NSC":
                    pct = 0;
                    break;
                case "FEW":
                    pct = 25;
                    break;
                case "SCT":
                    pct = 50;
                    break;
                case "BKN":
                    pct = 80;
                    break;
                case "OVC":
                case "VV":
                case "OVX":
                    pct = 100;
                    break;
                default:
                    pct = -1;
            }
            if (pct > maxPct) maxPct = pct;
        }
        return maxPct >= 0 ? maxPct : null;
    }

    @Nullable
    private static Integer mapMetarWxToWmo(@Nullable String wxString,
                                           @Nullable Integer cloudPct,
                                           @Nullable Double visKm) {
        if (wxString != null && !wxString.trim().isEmpty()) {
            String wx = wxString.toUpperCase(Locale.US);
            if (wx.contains("TS")) return 95;
            if (wx.contains("+RA")) return 65;
            if (wx.contains("-RA")) return 61;
            if (wx.contains("SHRA")) return 80;
            if (wx.contains("RA")) return 63;
            if (wx.contains("DZ")) return 51;
            if (wx.contains("FG")) return (visKm != null && visKm <= 0.8) ? 48 : 45;
            if (wx.contains("BR")) return (visKm != null && visKm <= 1.0) ? 48 : 45;
            if (wx.contains("HZ") || wx.contains("FU")) {
                if (visKm != null && visKm <= 2.5) return 45;
                return 2;
            }
        }
        if (visKm != null && visKm > 0.0 && visKm <= 1.2) {
            return visKm <= 0.7 ? 48 : 45;
        }
        if (cloudPct != null) {
            if (cloudPct >= 85) return 3;
            if (cloudPct >= 45) return 2;
            if (cloudPct >= 15) return 1;
            return 0;
        }
        return null;
    }

    @Nullable
    private static String optJsonString(@NonNull JsonObject obj, @NonNull String key) {
        if (!obj.has(key) || obj.get(key).isJsonNull()) return null;
        try {
            return obj.get(key).getAsString();
        } catch (Exception e) {
            return null;
        }
    }

    @Nullable
    private static Double optJsonDouble(@NonNull JsonObject obj, @NonNull String key) {
        if (!obj.has(key) || obj.get(key).isJsonNull()) return null;
        try {
            return obj.get(key).getAsDouble();
        } catch (Exception e) {
            return null;
        }
    }

    // =========================================================================
    // FINAL DATASET ASSEMBLY (STRICT IN-BANGLADESH NATIONAL EXTREMES)
    // =========================================================================

    @NonNull
    private static StationDataset buildDataset(@NonNull Map<String, MutableStationAcc> accMap) {
        Map<String, StationObservation> finalMap = new HashMap<>();
        List<StationObservation> finalList = new ArrayList<>();
        StationObservation nationalHigh = null;
        StationObservation nationalLow = null;

        for (MutableStationAcc acc : accMap.values()) {
            Double effMax = acc.recordedMaxC != null ? acc.recordedMaxC : acc.fallbackMaxFrom1sTTT;
            long effMaxTs = acc.recordedMaxC != null ? acc.recordedMaxUtcMillis : acc.fallbackMaxUtc;
            Double effMin = acc.recordedMinC != null ? acc.recordedMinC : acc.fallbackMinFrom1sTTT;
            long effMinTs = acc.recordedMinC != null ? acc.recordedMinUtcMillis : acc.fallbackMinUtc;

            if (effMax != null && effMin != null && effMin > effMax) {
                double swap = effMax;
                effMax = effMin;
                effMin = swap;
            }

            StationObservation obs = new StationObservation(
                    acc.station,
                    acc.latestTempC,
                    acc.latestObsUtcMillis,
                    effMax,
                    effMaxTs,
                    effMin,
                    effMinTs,
                    acc.dewPointC,
                    acc.humidityPct,
                    acc.pressureHpa,
                    acc.windSpeedKmh,
                    acc.windDirectionDeg,
                    acc.cloudCoverPct,
                    acc.visibilityKm,
                    acc.rainfall24hMm,
                    acc.weatherCode
            );
            finalMap.put(acc.station.stationId, obs);
            finalList.add(obs);

            // STRICT RULE: National extremes MUST only come from inside-Bangladesh stations.
            // Prefer official synoptic stations with explicit Section 3 1200Z max / 0300Z min.
            if (acc.station.inBangladesh && !acc.station.isMetar) {
                if (acc.recordedMaxC != null) {
                    if (nationalHigh == null || nationalHigh.recordedMaxC == null
                            || obs.recordedMaxC > nationalHigh.recordedMaxC) {
                        nationalHigh = obs;
                    }
                }
                if (acc.recordedMinC != null) {
                    if (nationalLow == null || nationalLow.recordedMinC == null
                            || obs.recordedMinC < nationalLow.recordedMinC) {
                        nationalLow = obs;
                    }
                }
            }
        }

        // Fallback if no domestic SYNOP station reported Section 3 extremes yet (still strictly inBangladesh)
        if (nationalHigh == null || nationalLow == null) {
            for (StationObservation obs : finalList) {
                if (!obs.station.inBangladesh) continue;
                if (obs.recordedMaxC != null && (nationalHigh == null || obs.recordedMaxC > nationalHigh.recordedMaxC)) {
                    nationalHigh = obs;
                }
                if (obs.recordedMinC != null && (nationalLow == null || obs.recordedMinC < nationalLow.recordedMinC)) {
                    nationalLow = obs;
                }
            }
        }

        return new StationDataset(finalMap, finalList, nationalHigh, nationalLow, System.currentTimeMillis());
    }

    // =========================================================================
    // HELPER PARSERS
    // =========================================================================

    private static long parseUtcMillis(Calendar cal, String y, String mo, String d, String h, String mi) {
        try {
            cal.clear();
            cal.set(Integer.parseInt(y.trim()),
                    Integer.parseInt(mo.trim()) - 1,
                    Integer.parseInt(d.trim()),
                    Integer.parseInt(h.trim()),
                    Integer.parseInt(mi.trim()),
                    0);
            return cal.getTimeInMillis();
        } catch (Exception e) {
            return 0L;
        }
    }

    @Nullable
    private static Double parseSignedTemp(@NonNull String group) {
        if (group.length() != 5) return null;
        char sign = group.charAt(1);
        if (sign != '0' && sign != '1') return null;
        String digits = group.substring(2, 5);
        if (!isDigits(digits)) return null;
        double val = Integer.parseInt(digits) / 10.0;
        return sign == '1' ? -val : val;
    }

    @Nullable
    private static Double parseSeaLevelPressure(@NonNull String group) {
        if (group.length() != 5) return null;
        String digits = group.substring(1, 5);
        if (!isDigits(digits)) return null;
        int raw = Integer.parseInt(digits);
        double hpa = (raw >= 5000 ? 900.0 : 1000.0) + (raw / 10.0);
        return (hpa >= 920.0 && hpa <= 1055.0) ? hpa : null;
    }

    @Nullable
    private static Double parseVisibilityKm(@NonNull String iRiXhVV) {
        if (iRiXhVV.length() != 5) return null;
        String vvStr = iRiXhVV.substring(3, 5);
        if (!isDigits(vvStr)) return null;
        int vv = Integer.parseInt(vvStr);
        if (vv <= 50) return vv * 0.1;
        if (vv >= 56 && vv <= 80) return (double) (vv - 50);
        if (vv >= 81 && vv <= 88) return 30.0 + (vv - 80) * 5.0;
        if (vv == 89) return 70.0;
        if (vv == 90) return 0.05;
        if (vv == 91) return 0.05;
        if (vv == 92) return 0.2;
        if (vv == 93) return 0.5;
        if (vv == 94) return 1.0;
        if (vv == 95) return 2.0;
        if (vv == 96) return 4.0;
        if (vv == 97) return 10.0;
        if (vv == 98) return 20.0;
        if (vv == 99) return 50.0;
        return null;
    }

    @Nullable
    private static Integer parsePresentWeatherToWmo(@NonNull String group) {
        if (group.length() != 5) return null;
        String wwStr = group.substring(1, 3);
        if (!isDigits(wwStr)) return null;
        int ww = Integer.parseInt(wwStr);
        if (ww >= 95 && ww <= 99) return 95; // Thunderstorm
        if (ww >= 80 && ww <= 82) return 80; // Rain showers
        if (ww >= 64 && ww <= 65) return 65; // Heavy rain
        if (ww >= 62 && ww <= 63) return 63; // Moderate rain
        if (ww >= 60 && ww <= 61) return 61; // Light rain
        if (ww >= 50 && ww <= 59) return 51; // Drizzle
        if (ww == 48 || ww == 49) return 48; // Dense fog
        if ((ww >= 40 && ww <= 47) || ww == 10 || ww == 11 || ww == 12 || ww == 28) return 45; // Fog / Mist
        if (ww == 5) return 2; // Haze -> partly cloudy
        if (ww <= 3) return ww;
        return null;
    }

    private static int computeRelativeHumidity(double tempC, double dewC) {
        double es = Math.exp((17.625 * tempC) / (243.04 + tempC));
        double e = Math.exp((17.625 * dewC) / (243.04 + dewC));
        int rh = (int) Math.round(100.0 * (e / es));
        return Math.max(5, Math.min(100, rh));
    }

    private static boolean isReasonableRegionalTemp(double t) {
        return t >= -5.0 && t <= 50.0;
    }

    private static boolean isDigits(@NonNull String s) {
        if (s.isEmpty()) return false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < '0' || c > '9') return false;
        }
        return true;
    }

    /**
     * Formats an observation UTC timestamp into local Bangladesh Standard Time (Asia/Dhaka)
     * e.g. "09:00 AM" / "সকাল ০৯:০০".
     */
    @NonNull
    public static String formatObsBstTime(long utcMillis, boolean isBn) {
        if (utcMillis <= 0L) return "";
        SimpleDateFormat fmt = new SimpleDateFormat("hh:mm a", Locale.US);
        fmt.setTimeZone(TimeZone.getTimeZone("Asia/Dhaka"));
        String en = fmt.format(new Date(utcMillis));
        if (!isBn) return en;

        Calendar cal = Calendar.getInstance(TimeZone.getTimeZone("Asia/Dhaka"));
        cal.setTimeInMillis(utcMillis);
        int hour24 = cal.get(Calendar.HOUR_OF_DAY);
        int hour12 = cal.get(Calendar.HOUR);
        if (hour12 == 0) hour12 = 12;
        int min = cal.get(Calendar.MINUTE);
        String period;
        if (hour24 >= 5 && hour24 < 12) period = "সকাল";
        else if (hour24 >= 12 && hour24 < 15) period = "দুপুর";
        else if (hour24 >= 15 && hour24 < 18) period = "বিকেল";
        else if (hour24 >= 18 && hour24 < 20) period = "সন্ধ্যা";
        else period = "রাত";
        String digits = String.format(Locale.US, "%02d:%02d", hour12, min);
        return period + " " + toBanglaDigits(digits);
    }

    @NonNull
    private static String toBanglaDigits(@NonNull String s) {
        char[] bn = {'০', '১', '২', '৩', '৪', '৫', '৬', '৭', '৮', '৯'};
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= '0' && c <= '9') sb.append(bn[c - '0']);
            else sb.append(c);
        }
        return sb.toString();
    }
}
