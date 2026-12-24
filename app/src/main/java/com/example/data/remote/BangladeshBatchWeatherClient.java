package com.example.data.remote;

import android.os.Handler;
import android.os.Looper;

import androidx.annotation.Nullable;

import com.example.data.model.BangladeshDirectory;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * Hybrid high-accuracy Bangladesh weather batch engine combining:
 * 1. Expanded 95-endpoint station network (55 domestic synoptic stations + 8 Bangladesh live
 *    airport sensors + 32 transboundary regional calibration stations)
 * 2. High-resolution 64-district gridded live conditions & rolling 24-hour fallback
 *
 * Guarantees meteorologist-grade National Highest & Lowest Temperature cards strictly from
 * inside-Bangladesh stations while giving border districts accurate spatial calibration.
 */
public final class BangladeshBatchWeatherClient {

    public static class DistrictWeatherData {
        public final BangladeshDirectory.Place place;
        public final double currentTempC;
        public final double maxTempC; // Official recorded 12h max (or rolling fallback)
        public final double minTempC; // Official recorded 12h min (or rolling fallback)
        public final int weatherCode;
        public final int humidity;
        public final double windSpeedKmh;
        public final int rainProbMax;
        public final double precipitationSumMm;
        public final int cloudCover;
        public final boolean fromRecordedStation;
        public final long recordedAtUtcMillis;
        public final long recordedMaxUtcMillis;
        public final long recordedMinUtcMillis;

        public DistrictWeatherData(BangladeshDirectory.Place place, double currentTempC,
                                   double maxTempC, double minTempC, int weatherCode,
                                   int humidity, double windSpeedKmh, int rainProbMax,
                                   double precipitationSumMm, int cloudCover) {
            this(place, currentTempC, maxTempC, minTempC, weatherCode, humidity,
                    windSpeedKmh, rainProbMax, precipitationSumMm, cloudCover, false, 0L, 0L, 0L);
        }

        public DistrictWeatherData(BangladeshDirectory.Place place, double currentTempC,
                                   double maxTempC, double minTempC, int weatherCode,
                                   int humidity, double windSpeedKmh, int rainProbMax,
                                   double precipitationSumMm, int cloudCover,
                                   boolean fromRecordedStation, long recordedAtUtcMillis) {
            this(place, currentTempC, maxTempC, minTempC, weatherCode, humidity,
                    windSpeedKmh, rainProbMax, precipitationSumMm, cloudCover,
                    fromRecordedStation, recordedAtUtcMillis, 0L, 0L);
        }

        public DistrictWeatherData(BangladeshDirectory.Place place, double currentTempC,
                                   double maxTempC, double minTempC, int weatherCode,
                                   int humidity, double windSpeedKmh, int rainProbMax,
                                   double precipitationSumMm, int cloudCover,
                                   boolean fromRecordedStation, long recordedAtUtcMillis,
                                   long recordedMaxUtcMillis, long recordedMinUtcMillis) {
            this.place = place;
            this.currentTempC = currentTempC;
            this.maxTempC = maxTempC;
            this.minTempC = minTempC;
            this.weatherCode = weatherCode;
            this.humidity = humidity;
            this.windSpeedKmh = windSpeedKmh;
            this.rainProbMax = rainProbMax;
            this.precipitationSumMm = precipitationSumMm;
            this.cloudCover = cloudCover;
            this.fromRecordedStation = fromRecordedStation;
            this.recordedAtUtcMillis = recordedAtUtcMillis;
            this.recordedMaxUtcMillis = recordedMaxUtcMillis;
            this.recordedMinUtcMillis = recordedMinUtcMillis;
        }
    }

    public static class NationalExtremes {
        public final List<DistrictWeatherData> allDistricts;
        public final DistrictWeatherData highestDistrict;     // Official 24h Recorded Highest
        public final DistrictWeatherData lowestDistrict;      // Official 24h Recorded Lowest
        public final DistrictWeatherData highestLiveDistrict; // Live Current Highest
        public final DistrictWeatherData lowestLiveDistrict;  // Live Current Lowest
        public final long fetchedAtMillis;

        public NationalExtremes(List<DistrictWeatherData> allDistricts,
                                DistrictWeatherData highest24h,
                                DistrictWeatherData lowest24h,
                                DistrictWeatherData highestLive,
                                DistrictWeatherData lowestLive,
                                long fetchedAtMillis) {
            this.allDistricts = allDistricts;
            this.highestDistrict = highest24h;
            this.lowestDistrict = lowest24h;
            this.highestLiveDistrict = highestLive;
            this.lowestLiveDistrict = lowestLive;
            this.fetchedAtMillis = fetchedAtMillis;
        }
    }

    public interface Callback<T> {
        void onSuccess(T data);
        void onError(String message);
    }

    private static final ExecutorService EXECUTOR = Executors.newFixedThreadPool(4);
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final OkHttpClient CLIENT = new OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .build();

    private BangladeshBatchWeatherClient() {}

    public static void fetchAllBangladeshDistricts(Callback<NationalExtremes> callback) {
        fetchAllBangladeshDistricts(false, callback);
    }

    /**
     * Fetches calibrated 24-hour recorded & live weather across all 64 Bangladesh districts and
     * 47 official synoptic stations in parallel.
     */
    public static void fetchAllBangladeshDistricts(boolean forceRefresh, Callback<NationalExtremes> callback) {
        EXECUTOR.execute(() -> {
            try {
                List<BangladeshDirectory.Place> all64 = BangladeshDirectory.getAllDistricts();
                int mid = Math.min(32, all64.size());
                List<BangladeshDirectory.Place> batch1 = all64.subList(0, mid);
                List<BangladeshDirectory.Place> batch2 = mid < all64.size()
                        ? all64.subList(mid, all64.size()) : new ArrayList<>();

                // Run official 47-station recorded feed + both 32-district batches in parallel
                Future<SynopObservationClient.StationDataset> synopFuture =
                        EXECUTOR.submit(() -> SynopObservationClient.fetchLatestBlocking(forceRefresh));
                Future<List<DistrictWeatherData>> f1 = EXECUTOR.submit(() -> fetchBatchBlocking(batch1));
                Future<List<DistrictWeatherData>> f2 = batch2.isEmpty()
                        ? null
                        : EXECUTOR.submit(() -> fetchBatchBlocking(batch2));

                List<DistrictWeatherData> rawCombined = new ArrayList<>(all64.size());
                rawCombined.addAll(f1.get());
                if (f2 != null) {
                    rawCombined.addAll(f2.get());
                }

                SynopObservationClient.StationDataset synopDataset = null;
                try {
                    synopDataset = synopFuture.get(16, TimeUnit.SECONDS);
                } catch (Exception ignored) {
                    // Proceed gracefully with gridded model data if station feed times out
                }

                if (rawCombined.isEmpty()) {
                    MAIN.post(() -> callback.onError("Unable to load Bangladesh weather data right now."));
                    return;
                }

                // Calibrate every district with its official synoptic station observations
                List<DistrictWeatherData> combined = fuseDistrictsWithStations(rawCombined, synopDataset);

                DistrictWeatherData hottest24h = combined.get(0);
                DistrictWeatherData coldest24h = combined.get(0);
                DistrictWeatherData hottestLive = combined.get(0);
                DistrictWeatherData coldestLive = combined.get(0);

                for (DistrictWeatherData d : combined) {
                    if (d.maxTempC > hottest24h.maxTempC) hottest24h = d;
                    if (d.minTempC < coldest24h.minTempC) coldest24h = d;
                    if (d.currentTempC > hottestLive.currentTempC) hottestLive = d;
                    if (d.currentTempC < coldestLive.currentTempC) coldestLive = d;
                }

                // Prefer official synoptic national extremes strictly across inside-Bangladesh stations
                // (Tetulia, Sreemangal, Teknaf, Kutubdia, Badalgachhi, Ishwardi, Dimla, Rajarhat, etc.)
                if (synopDataset != null) {
                    if (synopDataset.nationalHighest != null
                            && synopDataset.nationalHighest.station.inBangladesh
                            && synopDataset.nationalHighest.recordedMaxC != null) {
                        hottest24h = buildStationExtremeData(synopDataset.nationalHighest, combined, true);
                    }
                    if (synopDataset.nationalLowest != null
                            && synopDataset.nationalLowest.station.inBangladesh
                            && synopDataset.nationalLowest.recordedMinC != null) {
                        coldest24h = buildStationExtremeData(synopDataset.nationalLowest, combined, false);
                    }
                }

                NationalExtremes result = new NationalExtremes(
                        combined, hottest24h, coldest24h, hottestLive, coldestLive, System.currentTimeMillis());
                MAIN.post(() -> callback.onSuccess(result));
            } catch (Exception e) {
                String msg = e.getLocalizedMessage() != null ? e.getLocalizedMessage() : "Unable to load Bangladesh district data.";
                MAIN.post(() -> callback.onError(msg));
            }
        });
    }

    /**
     * Fetches calibrated 24-hour recorded & live weather for all districts of a Bangladesh division.
     */
    public static void fetchDivisionDistricts(String divisionEn, Callback<List<DistrictWeatherData>> callback) {
        EXECUTOR.execute(() -> {
            try {
                List<BangladeshDirectory.Place> places = BangladeshDirectory.getDistrictsByDivision(divisionEn);
                Future<SynopObservationClient.StationDataset> synopFuture =
                        EXECUTOR.submit(() -> SynopObservationClient.fetchLatestBlocking(false));
                List<DistrictWeatherData> rawList = fetchBatchBlocking(places);
                SynopObservationClient.StationDataset synopDataset = null;
                try {
                    synopDataset = synopFuture.get(12, TimeUnit.SECONDS);
                } catch (Exception ignored) {}

                List<DistrictWeatherData> list = fuseDistrictsWithStations(rawList, synopDataset);
                if (list.isEmpty()) {
                    MAIN.post(() -> callback.onError("Unable to load weather for " + divisionEn + " Division."));
                } else {
                    MAIN.post(() -> callback.onSuccess(list));
                }
            } catch (Exception e) {
                String msg = e.getLocalizedMessage() != null ? e.getLocalizedMessage() : "Unable to load division weather.";
                MAIN.post(() -> callback.onError(msg));
            }
        });
    }

    private static List<DistrictWeatherData> fuseDistrictsWithStations(
            List<DistrictWeatherData> rawDistricts,
            @Nullable SynopObservationClient.StationDataset synopDataset) {
        if (synopDataset == null || synopDataset.allObservations.isEmpty()) {
            return rawDistricts;
        }
        List<DistrictWeatherData> fused = new ArrayList<>(rawDistricts.size());
        long nowMs = System.currentTimeMillis();
        for (DistrictWeatherData d : rawDistricts) {
            SynopObservationClient.MatchedStation match = synopDataset.findBestForDistrict(
                    d.place.nameEn, d.place.lat, d.place.lon, 48.0);
            if (match == null) {
                fused.add(d);
                continue;
            }
            SynopObservationClient.StationObservation obs = match.observation;
            double maxC = obs.recordedMaxC != null ? obs.recordedMaxC : d.maxTempC;
            double minC = obs.recordedMinC != null ? obs.recordedMinC : d.minTempC;
            long maxTs = obs.recordedMaxC != null ? obs.recordedMaxUtcMillis : 0L;
            long minTs = obs.recordedMinC != null ? obs.recordedMinUtcMillis : 0L;
            double liveC = d.currentTempC;
            long obsAge = nowMs - obs.latestObsUtcMillis;
            if (match.distanceKm <= 28.0 && obs.latestTempC != null
                    && obs.latestObsUtcMillis > 0L && obsAge >= 0L && obsAge <= 150 * 60 * 1000L) {
                double obsWeight = (obsAge <= 75 * 60 * 1000L) ? 0.75 : 0.70;
                liveC = Math.round(((obs.latestTempC * obsWeight) + (d.currentTempC * (1.0 - obsWeight))) * 10.0) / 10.0;
            }
            if (maxC < minC) {
                double tmp = maxC;
                maxC = minC;
                minC = tmp;
                long tmpTs = maxTs;
                maxTs = minTs;
                minTs = tmpTs;
            }
            int hum = (obs.humidityPct != null && match.distanceKm <= 28.0) ? obs.humidityPct : d.humidity;
            double wind = (obs.windSpeedKmh != null && match.distanceKm <= 28.0) ? obs.windSpeedKmh : d.windSpeedKmh;
            double precip = obs.rainfall24hMm != null ? Math.max(obs.rainfall24hMm, d.precipitationSumMm) : d.precipitationSumMm;
            long ts = obs.latestObsUtcMillis > 0L ? obs.latestObsUtcMillis : (minTs > 0L ? minTs : maxTs);

            fused.add(new DistrictWeatherData(
                    d.place, liveC, maxC, minC, d.weatherCode, hum, wind,
                    d.rainProbMax, precip, d.cloudCover, true, ts, maxTs, minTs
            ));
        }
        return fused;
    }

    private static DistrictWeatherData buildStationExtremeData(
            SynopObservationClient.StationObservation obs,
            List<DistrictWeatherData> allDistricts,
            boolean isHighest) {
        // Borrow local weatherCode / rainProb / fallback metrics from the station's parent district
        DistrictWeatherData parent = null;
        for (DistrictWeatherData d : allDistricts) {
            if (d.place.nameEn.equalsIgnoreCase(obs.station.districtEn)) {
                parent = d;
                break;
            }
        }
        if (parent == null && !allDistricts.isEmpty()) {
            parent = allDistricts.get(0);
        }

        double maxC = obs.recordedMaxC != null ? obs.recordedMaxC : (parent != null ? parent.maxTempC : 25.0);
        double minC = obs.recordedMinC != null ? obs.recordedMinC : (parent != null ? parent.minTempC : 15.0);
        double curC = obs.latestTempC != null ? obs.latestTempC : (parent != null ? parent.currentTempC : (maxC + minC) / 2.0);
        int wCode = obs.weatherCode != null ? obs.weatherCode : (parent != null ? parent.weatherCode : 0);
        int hum = obs.humidityPct != null ? obs.humidityPct : (parent != null ? parent.humidity : 65);
        double wind = obs.windSpeedKmh != null ? obs.windSpeedKmh : (parent != null ? parent.windSpeedKmh : 6.0);
        int rainProb = parent != null ? parent.rainProbMax : 0;
        double rainMm = obs.rainfall24hMm != null ? obs.rainfall24hMm : (parent != null ? parent.precipitationSumMm : 0.0);
        int cloud = obs.cloudCoverPct != null ? obs.cloudCoverPct : (parent != null ? parent.cloudCover : 10);
        long obsTs = isHighest
                ? (obs.recordedMaxUtcMillis > 0L ? obs.recordedMaxUtcMillis : obs.latestObsUtcMillis)
                : (obs.recordedMinUtcMillis > 0L ? obs.recordedMinUtcMillis : obs.latestObsUtcMillis);

        return new DistrictWeatherData(
                obs.station.toPlace(), curC, maxC, minC, wCode, hum, wind,
                rainProb, rainMm, cloud, true, obsTs,
                obs.recordedMaxUtcMillis, obs.recordedMinUtcMillis
        );
    }

    private static List<DistrictWeatherData> fetchBatchBlocking(List<BangladeshDirectory.Place> places) throws IOException {
        List<DistrictWeatherData> results = new ArrayList<>();
        if (places == null || places.isEmpty()) return results;

        StringBuilder lats = new StringBuilder();
        StringBuilder lons = new StringBuilder();
        for (int i = 0; i < places.size(); i++) {
            if (i > 0) {
                lats.append(",");
                lons.append(",");
            }
            lats.append(String.format(Locale.US, "%.4f", places.get(i).lat));
            lons.append(String.format(Locale.US, "%.4f", places.get(i).lon));
        }

        // Include past_days=1 + hourly=temperature_2m so we compute rolling 24-hour extremes as fallback
        String url = "https://api.open-meteo.com/v1/forecast"
                + "?latitude=" + lats
                + "&longitude=" + lons
                + "&current=temperature_2m,relative_humidity_2m,weather_code,cloud_cover,wind_speed_10m"
                + "&hourly=temperature_2m"
                + "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_sum,precipitation_probability_max"
                + "&timezone=Asia%2FDhaka"
                + "&past_days=1"
                + "&forecast_days=1";

        Request request = new Request.Builder()
                .url(url)
                .header("Cache-Control", "no-cache")
                .build();
        try (Response response = CLIENT.newCall(request).execute()) {
            if (!response.isSuccessful()) {
                throw new IOException("Weather server HTTP " + response.code());
            }
            ResponseBody body = response.body();
            if (body == null) throw new IOException("Empty weather server response");
            String json = body.string();

            JsonElement root = JsonParser.parseString(json);
            if (root.isJsonArray()) {
                JsonArray arr = root.getAsJsonArray();
                int count = Math.min(arr.size(), places.size());
                for (int i = 0; i < count; i++) {
                    results.add(parseEntry(places.get(i), arr.get(i).getAsJsonObject()));
                }
            } else if (root.isJsonObject() && !places.isEmpty()) {
                results.add(parseEntry(places.get(0), root.getAsJsonObject()));
            }
        }
        return results;
    }

    private static DistrictWeatherData parseEntry(BangladeshDirectory.Place place, JsonObject obj) {
        JsonObject cur = obj.has("current") && obj.get("current").isJsonObject() ? obj.getAsJsonObject("current") : null;
        JsonObject hourly = obj.has("hourly") && obj.get("hourly").isJsonObject() ? obj.getAsJsonObject("hourly") : null;
        JsonObject daily = obj.has("daily") && obj.get("daily").isJsonObject() ? obj.getAsJsonObject("daily") : null;

        double currentTemp = optDouble(cur, "temperature_2m", 0.0);
        String currentTime = optString(cur, "time", "");
        int hum = (int) Math.round(optDouble(cur, "relative_humidity_2m", 0.0));
        int wCode = (int) Math.round(optDouble(cur, "weather_code", 0.0));
        int cloud = (int) Math.round(optDouble(cur, "cloud_cover", 0.0));
        double wind = optDouble(cur, "wind_speed_10m", 0.0);

        double[] extremes24h = computeRolling24hExtremes(hourly, currentTime, currentTemp);
        double max24h;
        double min24h;
        if (extremes24h != null) {
            max24h = extremes24h[0];
            min24h = extremes24h[1];
        } else {
            int todayIdx = 1;
            double fallbackMax = optArrayDouble(daily, "temperature_2m_max", todayIdx,
                    optArrayDouble(daily, "temperature_2m_max", 0, currentTemp));
            double fallbackMin = optArrayDouble(daily, "temperature_2m_min", todayIdx,
                    optArrayDouble(daily, "temperature_2m_min", 0, currentTemp));
            max24h = Math.max(fallbackMax, currentTemp);
            min24h = Math.min(fallbackMin, currentTemp);
        }

        int rainProb = (int) Math.round(optArrayDouble(daily, "precipitation_probability_max", 1,
                optArrayDouble(daily, "precipitation_probability_max", 0, 0.0)));
        double precipSum = optArrayDouble(daily, "precipitation_sum", 1,
                optArrayDouble(daily, "precipitation_sum", 0, 0.0));

        return new DistrictWeatherData(place, currentTemp, max24h, min24h, wCode, hum, wind, rainProb, precipSum, cloud);
    }

    private static double[] computeRolling24hExtremes(JsonObject hourly, String currentTimeIso, double currentTemp) {
        if (hourly == null || !hourly.has("time") || !hourly.has("temperature_2m")) return null;
        if (!hourly.get("time").isJsonArray() || !hourly.get("temperature_2m").isJsonArray()) return null;

        JsonArray times = hourly.getAsJsonArray("time");
        JsonArray temps = hourly.getAsJsonArray("temperature_2m");
        int n = Math.min(times.size(), temps.size());
        if (n == 0) return null;

        int endIdx = n - 1;
        if (currentTimeIso != null && currentTimeIso.length() >= 13) {
            String curPrefix = currentTimeIso.substring(0, 16);
            int matched = -1;
            for (int i = 0; i < n; i++) {
                JsonElement te = times.get(i);
                if (te == null || te.isJsonNull()) continue;
                String t = te.getAsString();
                if (t.compareTo(curPrefix) <= 0) {
                    matched = i;
                } else {
                    break;
                }
            }
            if (matched >= 0) {
                endIdx = matched;
            }
        }

        int startIdx = Math.max(0, endIdx - 23);
        double maxV = currentTemp;
        double minV = currentTemp;
        int validCount = 0;
        for (int i = startIdx; i <= endIdx; i++) {
            JsonElement ve = temps.get(i);
            if (ve == null || ve.isJsonNull()) continue;
            try {
                double val = ve.getAsDouble();
                if (val > maxV) maxV = val;
                if (val < minV) minV = val;
                validCount++;
            } catch (Exception ignored) {}
        }

        if (validCount == 0) return null;
        return new double[]{maxV, minV};
    }

    private static double optDouble(JsonObject obj, String key, double fallback) {
        if (obj == null || !obj.has(key) || obj.get(key).isJsonNull()) return fallback;
        try { return obj.get(key).getAsDouble(); } catch (Exception e) { return fallback; }
    }

    private static String optString(JsonObject obj, String key, String fallback) {
        if (obj == null || !obj.has(key) || obj.get(key).isJsonNull()) return fallback;
        try { return obj.get(key).getAsString(); } catch (Exception e) { return fallback; }
    }

    private static double optArrayDouble(JsonObject obj, String key, int index, double fallback) {
        if (obj == null || !obj.has(key) || !obj.get(key).isJsonArray()) return fallback;
        JsonArray arr = obj.getAsJsonArray(key);
        if (index < 0 || index >= arr.size() || arr.get(index).isJsonNull()) return fallback;
        try { return arr.get(index).getAsDouble(); } catch (Exception e) { return fallback; }
    }
}
