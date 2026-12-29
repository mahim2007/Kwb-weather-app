package com.example.data.remote;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/**
 * 100% Free, No-API-Key live weather map data repository:
 * 1. RainViewer Public API (https://api.rainviewer.com/public/weather-maps.json)
 *    - Parses host + radar.past frames (last 2 hours in 10-min intervals)
 *    - Tile URL format: {host}{path}/256/{z}/{x}/{y}/2/1_0.png (Color Scheme 2, max zoom 7)
 *    - Caches JSON metadata locally for 5 minutes to strictly respect RainViewer rate limits
 * 2. NASA GIBS WMTS (EPSG:3857 VIIRS_SNPP_CorrectedReflectance_TrueColor)
 *    - Tile URL format: .../default/{YYYY-MM-DD}/GoogleMapsCompatible_Level9/{z}/{y}/{x}.jpg (max zoom 9)
 *    - Probes today's UTC date first and automatically falls back to yesterday's UTC date on 404/empty
 */
public final class RadarSatelliteRepository {

    public static final String RAINVIEWER_METADATA_URL = "https://api.rainviewer.com/public/weather-maps.json";
    public static final String HIMAWARI_TARGET_TIMES_URL = "https://www.jma.go.jp/bosai/himawari/data/satimg/targetTimes_fd.json";
    public static final int RAINVIEWER_MAX_ZOOM = 7;
    public static final int NASA_GIBS_MAX_ZOOM = 9;
    public static final int HIMAWARI_MAX_ZOOM = 5;

    private static final String PREF_NAME = "kaktarua_radar_cache";
    private static final String KEY_RV_JSON = "rainviewer_json";
    private static final String KEY_RV_TS = "rainviewer_ts";
    private static final String KEY_GIBS_DATE = "gibs_valid_date";
    private static final String KEY_GIBS_TS = "gibs_valid_ts";
    private static final String KEY_HIMAWARI_JSON = "himawari_json";
    private static final String KEY_HIMAWARI_TS = "himawari_ts";

    private static final long RAINVIEWER_CACHE_TTL_MS = 5 * 60 * 1000L; // 5 min cache
    private static final long GIBS_DATE_CACHE_TTL_MS = 30 * 60 * 1000L; // 30 min cache
    private static final long HIMAWARI_CACHE_TTL_MS = 5 * 60 * 1000L; // 5 min cache

    private static final ExecutorService IO_EXECUTOR = Executors.newFixedThreadPool(2);
    private static final Handler MAIN_HANDLER = new Handler(Looper.getMainLooper());

    private static final OkHttpClient HTTP = new OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .build();

    private RadarSatelliteRepository() {}

    public static final class RadarFrame {
        public final long timeEpochSec;
        public final String path;
        public final String tileUrlTemplate;

        public RadarFrame(long timeEpochSec, String path, String tileUrlTemplate) {
            this.timeEpochSec = timeEpochSec;
            this.path = path;
            this.tileUrlTemplate = tileUrlTemplate;
        }

        public String formatDhakaTime() {
            return formatDhakaTime(false);
        }

        public String formatDhakaTime(boolean use24h) {
            SimpleDateFormat sdf = new SimpleDateFormat(use24h ? "HH:mm" : "hh:mm a", Locale.US);
            sdf.setTimeZone(TimeZone.getTimeZone("Asia/Dhaka"));
            return sdf.format(new Date(timeEpochSec * 1000L));
        }
    }

    public static final class RainViewerData {
        public final String host;
        public final List<RadarFrame> pastFrames;
        public final boolean fromCache;

        public RainViewerData(String host, List<RadarFrame> pastFrames, boolean fromCache) {
            this.host = host;
            this.pastFrames = pastFrames;
            this.fromCache = fromCache;
        }
    }

    public static final class HimawariFrame {
        public final String basetime;
        public final String validtime;
        public final String tileUrlTemplate;

        public HimawariFrame(String basetime, String validtime, String tileUrlTemplate) {
            this.basetime = basetime;
            this.validtime = validtime;
            this.tileUrlTemplate = tileUrlTemplate;
        }

        public String formatDhakaTime(boolean use24h) {
            try {
                SimpleDateFormat parser = new SimpleDateFormat("yyyyMMddHHmmss", Locale.US);
                parser.setTimeZone(TimeZone.getTimeZone("UTC"));
                Date d = parser.parse(validtime);
                if (d != null) {
                    SimpleDateFormat out = new SimpleDateFormat(use24h ? "dd MMM • HH:mm" : "dd MMM • hh:mm a", Locale.US);
                    out.setTimeZone(TimeZone.getTimeZone("Asia/Dhaka"));
                    return out.format(d);
                }
            } catch (Exception ignored) {}
            return validtime;
        }
    }

    public interface RainViewerCallback {
        void onSuccess(@NonNull RainViewerData data);
        void onError(@NonNull String message);
    }

    public interface GibsDateCallback {
        void onResolved(@NonNull String utcDateYyyyMmDd, @NonNull String tileUrlTemplate);
    }

    public interface HimawariCallback {
        void onSuccess(@NonNull HimawariFrame frame);
        void onError(@NonNull String message);
    }

    public static void fetchRainViewerFrames(@NonNull Context context,
                                             boolean forceRefresh,
                                             @NonNull RainViewerCallback callback) {
        Context appCtx = context.getApplicationContext();
        IO_EXECUTOR.execute(() -> {
            SharedPreferences sp = appCtx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
            long now = System.currentTimeMillis();
            String cachedJson = sp.getString(KEY_RV_JSON, null);
            long cachedTs = sp.getLong(KEY_RV_TS, 0L);

            if (!forceRefresh && cachedJson != null && (now - cachedTs) < RAINVIEWER_CACHE_TTL_MS) {
                RainViewerData parsed = parseRainViewerJson(cachedJson, true);
                if (parsed != null && !parsed.pastFrames.isEmpty()) {
                    MAIN_HANDLER.post(() -> callback.onSuccess(parsed));
                    return;
                }
            }

            try {
                Request req = new Request.Builder()
                        .url(RAINVIEWER_METADATA_URL)
                        .header("User-Agent", appCtx.getPackageName())
                        .build();
                try (Response resp = HTTP.newCall(req).execute()) {
                    if (!resp.isSuccessful() || resp.body() == null) {
                        throw new IllegalStateException("HTTP " + resp.code());
                    }
                    String body = resp.body().string();
                    RainViewerData parsed = parseRainViewerJson(body, false);
                    if (parsed == null || parsed.pastFrames.isEmpty()) {
                        throw new IllegalStateException("No radar frames returned");
                    }
                    sp.edit().putString(KEY_RV_JSON, body).putLong(KEY_RV_TS, now).apply();
                    MAIN_HANDLER.post(() -> callback.onSuccess(parsed));
                }
            } catch (Exception e) {
                // Graceful fallback to last cached JSON on network hiccup
                if (cachedJson != null) {
                    RainViewerData fallback = parseRainViewerJson(cachedJson, true);
                    if (fallback != null && !fallback.pastFrames.isEmpty()) {
                        MAIN_HANDLER.post(() -> callback.onSuccess(fallback));
                        return;
                    }
                }
                String err = e.getMessage() != null ? e.getMessage() : "Unable to load RainViewer radar";
                MAIN_HANDLER.post(() -> callback.onError(err));
            }
        });
    }

    @Nullable
    private static RainViewerData parseRainViewerJson(@NonNull String rawJson, boolean fromCache) {
        try {
            JSONObject root = new JSONObject(rawJson);
            String host = root.optString("host", "https://tilecache.rainviewer.com");
            JSONObject radar = root.optJSONObject("radar");
            if (radar == null) return null;
            JSONArray past = radar.optJSONArray("past");
            if (past == null || past.length() == 0) return null;

            List<RadarFrame> frames = new ArrayList<>();
            for (int i = 0; i < past.length(); i++) {
                JSONObject item = past.optJSONObject(i);
                if (item == null) continue;
                long time = item.optLong("time", 0L);
                String path = item.optString("path", "");
                if (time <= 0L || path.isEmpty()) continue;
                // Exact RainViewer XYZ endpoint: {host}{path}/256/{z}/{x}/{y}/2/1_0.png
                String template = host + path + "/256/{z}/{x}/{y}/2/1_0.png";
                frames.add(new RadarFrame(time, path, template));
            }
            return new RainViewerData(host, frames, fromCache);
        } catch (Exception ignored) {
            return null;
        }
    }

    /**
     * Resolves the latest available NASA GIBS VIIRS_SNPP_CorrectedReflectance_TrueColor UTC date
     * by probing a representative Bangladesh tile (z=5, y=13, x=24). Falls back cleanly from
     * today UTC -> yesterday UTC -> 2 days ago UTC if today's imagery is not published yet (404/empty).
     */
    public static void resolveLatestNasaGibsDate(@NonNull Context context,
                                                 boolean forceRefresh,
                                                 @NonNull GibsDateCallback callback) {
        Context appCtx = context.getApplicationContext();
        IO_EXECUTOR.execute(() -> {
            SharedPreferences sp = appCtx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
            long now = System.currentTimeMillis();
            String cachedDate = sp.getString(KEY_GIBS_DATE, null);
            long cachedTs = sp.getLong(KEY_GIBS_TS, 0L);

            if (!forceRefresh && cachedDate != null && (now - cachedTs) < GIBS_DATE_CACHE_TTL_MS) {
                String template = buildNasaGibsTemplate(cachedDate);
                MAIN_HANDLER.post(() -> callback.onResolved(cachedDate, template));
                return;
            }

            String[] candidates = new String[]{
                    utcDateWithOffset(0),
                    utcDateWithOffset(-1),
                    utcDateWithOffset(-2)
            };

            String resolved = candidates[1]; // Safe fallback to yesterday UTC
            for (String candidateDate : candidates) {
                if (probeGibsTileAvailable(candidateDate)) {
                    resolved = candidateDate;
                    break;
                }
            }

            sp.edit().putString(KEY_GIBS_DATE, resolved).putLong(KEY_GIBS_TS, now).apply();
            String finalDate = resolved;
            String template = buildNasaGibsTemplate(finalDate);
            MAIN_HANDLER.post(() -> callback.onResolved(finalDate, template));
        });
    }

    public static String buildNasaGibsTemplate(@NonNull String yyyyMmDd) {
        // Note exact WMTS tile order: {z}/{y}/{x}.jpg
        return "https://gibs.earthdata.nasa.gov/wmts/epsg3857/best/"
                + "VIIRS_SNPP_CorrectedReflectance_TrueColor/default/"
                + yyyyMmDd
                + "/GoogleMapsCompatible_Level9/{z}/{y}/{x}.jpg";
    }

    private static boolean probeGibsTileAvailable(@NonNull String yyyyMmDd) {
        // Bangladesh falls inside EPSG:3857 tile z=5, y=13, x=24
        String probeUrl = buildNasaGibsTemplate(yyyyMmDd)
                .replace("{z}", "5")
                .replace("{y}", "13")
                .replace("{x}", "24");
        try {
            Request req = new Request.Builder().url(probeUrl).get().build();
            try (Response resp = HTTP.newCall(req).execute()) {
                if (!resp.isSuccessful() || resp.body() == null) return false;
                byte[] bytes = resp.body().bytes();
                // NASA GIBS returns ~600B-1.5KB solid black JPEG when swath hasn't passed yet;
                // real daytime TrueColor tiles over Bangladesh are typically > 4KB
                return bytes.length > 3500;
            }
        } catch (Exception ignored) {
            return false;
        }
    }

    private static String utcDateWithOffset(int dayOffset) {
        Calendar cal = Calendar.getInstance(TimeZone.getTimeZone("UTC"));
        cal.add(Calendar.DAY_OF_YEAR, dayOffset);
        SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
        sdf.setTimeZone(TimeZone.getTimeZone("UTC"));
        return sdf.format(cal.getTime());
    }

    /**
     * Fetches the latest JMA Himawari-9 Full Disk IR (Band 13) satellite frame metadata
     * from zero-key JMA Bosai JSON and constructs the WMTS XYZ tile template.
     */
    public static void fetchLatestHimawari9Frame(@NonNull Context context,
                                                 boolean forceRefresh,
                                                 @NonNull HimawariCallback callback) {
        Context appCtx = context.getApplicationContext();
        IO_EXECUTOR.execute(() -> {
            SharedPreferences sp = appCtx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
            long now = System.currentTimeMillis();
            String cachedJson = sp.getString(KEY_HIMAWARI_JSON, null);
            long cachedTs = sp.getLong(KEY_HIMAWARI_TS, 0L);

            if (!forceRefresh && cachedJson != null && (now - cachedTs) < HIMAWARI_CACHE_TTL_MS) {
                HimawariFrame parsed = parseLatestHimawariJson(cachedJson);
                if (parsed != null) {
                    MAIN_HANDLER.post(() -> callback.onSuccess(parsed));
                    return;
                }
            }

            try {
                Request req = new Request.Builder()
                        .url(HIMAWARI_TARGET_TIMES_URL)
                        .header("User-Agent", "KaktaruaWeatherBird/2.1 (Android; kaktarua.org)")
                        .get()
                        .build();
                try (Response resp = HTTP.newCall(req).execute()) {
                    if (!resp.isSuccessful() || resp.body() == null) {
                        throw new Exception("HTTP " + resp.code());
                    }
                    String body = resp.body().string();
                    HimawariFrame parsed = parseLatestHimawariJson(body);
                    if (parsed == null) {
                        throw new Exception("No valid Himawari-9 frames");
                    }
                    sp.edit().putString(KEY_HIMAWARI_JSON, body).putLong(KEY_HIMAWARI_TS, now).apply();
                    MAIN_HANDLER.post(() -> callback.onSuccess(parsed));
                }
            } catch (Exception e) {
                if (cachedJson != null) {
                    HimawariFrame fallback = parseLatestHimawariJson(cachedJson);
                    if (fallback != null) {
                        MAIN_HANDLER.post(() -> callback.onSuccess(fallback));
                        return;
                    }
                }
                String msg = e.getMessage() != null ? e.getMessage() : "Himawari-9 unavailable";
                MAIN_HANDLER.post(() -> callback.onError(msg));
            }
        });
    }

    public static String buildHimawari9TileTemplate(@NonNull String basetime, @NonNull String validtime) {
        return "https://www.jma.go.jp/bosai/himawari/data/satimg/"
                + basetime + "/fd/" + validtime + "/B13/TBB/{z}/{x}/{y}.jpg";
    }

    private static HimawariFrame parseLatestHimawariJson(@NonNull String rawJson) {
        try {
            JSONArray arr = new JSONArray(rawJson);
            String bestBase = null;
            String bestValid = null;
            for (int i = 0; i < arr.length(); i++) {
                JSONObject obj = arr.optJSONObject(i);
                if (obj == null) continue;
                String base = obj.optString("basetime", "");
                String valid = obj.optString("validtime", "");
                if (base.isEmpty() || valid.isEmpty()) continue;
                if (bestValid == null || valid.compareTo(bestValid) > 0) {
                    bestBase = base;
                    bestValid = valid;
                }
            }
            if (bestBase == null || bestValid == null) return null;
            return new HimawariFrame(bestBase, bestValid, buildHimawari9TileTemplate(bestBase, bestValid));
        } catch (Exception ignored) {
            return null;
        }
    }
}
