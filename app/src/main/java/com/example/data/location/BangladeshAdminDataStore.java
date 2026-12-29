package com.example.data.location;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.example.R;
import com.example.data.model.BangladeshDirectory;
import com.google.android.gms.tasks.Tasks;
import com.google.firebase.firestore.DocumentSnapshot;
import com.google.firebase.firestore.FirebaseFirestore;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/**
 * Self-updating, versioned Bangladesh administrative dataset store.
 *
 * Loads the late-2026 seed dataset from assets/bd_admin_data_seed.json on first run,
 * checks /app_config/bd_admin_data in Firestore silently in the background when online,
 * and caches newer versions locally in filesDir + SharedPreferences for instant offline access.
 */
public final class BangladeshAdminDataStore {

    private static final String TAG = "BdAdminDataStore";
    private static final String SEED_ASSET_NAME = "bd_admin_data_seed.json";
    private static final String CACHE_FILE_NAME = "bd_admin_data_cache.json";
    private static final String PREFS_NAME = "kaktarua_bd_admin_meta";
    private static final String KEY_CACHED_VERSION = "bd_admin_data_version";
    private static final String KEY_LAST_CHECK_MS = "bd_admin_last_check_ms";
    private static final long MIN_STARTUP_CHECK_INTERVAL_MS = 6 * 60 * 60 * 1000L; // 6 hours
    private static final int MAX_REMOTE_JSON_BYTES = 1_500_000; // 1.5 MB safety cap

    public static final class HomonymCandidate {
        @NonNull public final String districtEn;
        public final double lat;
        public final double lon;

        public HomonymCandidate(@NonNull String districtEn, double lat, double lon) {
            this.districtEn = districtEn;
            this.lat = lat;
            this.lon = lon;
        }
    }

    public static final class Snapshot {
        public final long dataVersion;
        @NonNull public final List<BangladeshDirectory.DivisionInfo> divisions;
        @NonNull public final List<BangladeshDirectory.Place> allPlaces;
        @NonNull public final List<BangladeshDirectory.Place> districts;
        @NonNull public final List<BangladeshDirectory.Place> railwayStations;
        @NonNull public final Map<String, BangladeshDirectory.Place> canonicalDistrictByLowerEn;
        @NonNull public final Map<String, String> districtAliasToEn;
        @NonNull public final Map<String, String> divisionAliasToEn;
        @NonNull public final Set<String> divisionNormalizedKeys;
        @NonNull public final Map<String, String> uniqueUpazilaToDistrict;
        @NonNull public final Map<String, List<HomonymCandidate>> homonymToCandidates;

        Snapshot(long dataVersion,
                 List<BangladeshDirectory.DivisionInfo> divisions,
                 List<BangladeshDirectory.Place> allPlaces,
                 List<BangladeshDirectory.Place> districts,
                 List<BangladeshDirectory.Place> railwayStations,
                 Map<String, BangladeshDirectory.Place> canonicalDistrictByLowerEn,
                 Map<String, String> districtAliasToEn,
                 Map<String, String> divisionAliasToEn,
                 Set<String> divisionNormalizedKeys,
                 Map<String, String> uniqueUpazilaToDistrict,
                 Map<String, List<HomonymCandidate>> homonymToCandidates) {
            this.dataVersion = dataVersion;
            this.divisions = Collections.unmodifiableList(divisions);
            this.allPlaces = Collections.unmodifiableList(allPlaces);
            this.districts = Collections.unmodifiableList(districts);
            this.railwayStations = Collections.unmodifiableList(railwayStations);
            this.canonicalDistrictByLowerEn = Collections.unmodifiableMap(canonicalDistrictByLowerEn);
            this.districtAliasToEn = Collections.unmodifiableMap(districtAliasToEn);
            this.divisionAliasToEn = Collections.unmodifiableMap(divisionAliasToEn);
            this.divisionNormalizedKeys = Collections.unmodifiableSet(divisionNormalizedKeys);
            this.uniqueUpazilaToDistrict = Collections.unmodifiableMap(uniqueUpazilaToDistrict);
            this.homonymToCandidates = Collections.unmodifiableMap(homonymToCandidates);
        }
    }

    private static volatile Snapshot currentSnapshot;
    private static volatile Context appContext;
    private static final ExecutorService SYNC_EXECUTOR = Executors.newSingleThreadExecutor();
    private static final OkHttpClient HTTP_CLIENT = new OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .build();

    private BangladeshAdminDataStore() {}

    /**
     * Initializes the in-memory snapshot from the newest valid local source
     * (either the cached cloud-synced JSON or the bundled late-2026 seed JSON).
     */
    public static void initialize(@NonNull Context context) {
        Context ctx = context.getApplicationContext();
        appContext = ctx;
        if (currentSnapshot != null) return;

        synchronized (BangladeshAdminDataStore.class) {
            if (currentSnapshot != null) return;

            Snapshot seedSnap = loadBundledSeed(ctx);
            Snapshot cachedSnap = loadCachedFile(ctx);

            if (cachedSnap != null && (seedSnap == null || cachedSnap.dataVersion >= seedSnap.dataVersion)) {
                currentSnapshot = cachedSnap;
            } else if (seedSnap != null) {
                currentSnapshot = seedSnap;
                persistVersionMeta(ctx, seedSnap.dataVersion);
            } else {
                currentSnapshot = buildMinimalEmergencySnapshot();
            }
        }
    }

    @NonNull
    public static Snapshot getSnapshot() {
        Snapshot snap = currentSnapshot;
        if (snap != null) return snap;
        Context ctx = appContext;
        if (ctx != null) {
            initialize(ctx);
            if (currentSnapshot != null) return currentSnapshot;
        }
        return buildMinimalEmergencySnapshot();
    }

    public static long getCurrentVersion(@NonNull Context context) {
        initialize(context);
        SharedPreferences sp = context.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        long stored = sp.getLong(KEY_CACHED_VERSION, 0L);
        long loaded = getSnapshot().dataVersion;
        return Math.max(stored, loaded);
    }

    /**
     * Lightweight, silent app-startup check (throttled to once every 6 hours).
     * Completely invisible to the user; never throws or blocks UI.
     */
    public static void triggerSilentStartupSyncIfDue(@NonNull Context context) {
        Context ctx = context.getApplicationContext();
        initialize(ctx);
        SharedPreferences sp = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        long lastCheck = sp.getLong(KEY_LAST_CHECK_MS, 0L);
        if (System.currentTimeMillis() - lastCheck < MIN_STARTUP_CHECK_INTERVAL_MS) {
            return;
        }
        SYNC_EXECUTOR.execute(() -> syncFromCloudBlocking(ctx));
    }

    /**
     * Synchronously checks /app_config/bd_admin_data in Firestore for a newer data_version.
     * If a newer version exists, downloads/validates/caches it atomically and hot-reloads in memory.
     *
     * @return true if check completed cleanly (up to date or updated), false on transient network error.
     */
    public static boolean syncFromCloudBlocking(@NonNull Context context) {
        Context ctx = context.getApplicationContext();
        initialize(ctx);
        SharedPreferences sp = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        sp.edit().putLong(KEY_LAST_CHECK_MS, System.currentTimeMillis()).apply();

        try {
            String dbId = ctx.getString(R.string.firestore_database_id);
            FirebaseFirestore db = FirebaseFirestore.getInstance(dbId);
            DocumentSnapshot doc = Tasks.await(
                    db.collection("app_config").document("bd_admin_data").get(),
                    10, TimeUnit.SECONDS
            );
            if (doc == null || !doc.exists()) {
                return true; // No remote override published yet; bundled seed remains authoritative
            }

            Long remoteVersionObj = doc.getLong("data_version");
            long remoteVersion = remoteVersionObj != null ? remoteVersionObj : 0L;
            long localVersion = getCurrentVersion(ctx);
            if (remoteVersion <= localVersion) {
                return true; // Local cache already up to date
            }

            String rawJson = doc.getString("datasetJson");
            if (rawJson == null || rawJson.trim().isEmpty()) {
                String datasetUrl = doc.getString("datasetUrl");
                if (datasetUrl != null && datasetUrl.trim().startsWith("https://")) {
                    rawJson = downloadHttpsJson(datasetUrl.trim());
                }
            }

            if (rawJson == null || rawJson.trim().isEmpty()) {
                return true;
            }

            Snapshot parsed = parseJson(rawJson);
            if (parsed == null || parsed.divisions.size() < 8 || parsed.districts.size() < 64) {
                Log.w(TAG, "Rejected incomplete remote Bangladesh admin dataset");
                return true;
            }

            long effectiveVersion = Math.max(remoteVersion, parsed.dataVersion);
            if (writeCacheAtomically(ctx, rawJson)) {
                persistVersionMeta(ctx, effectiveVersion);
                currentSnapshot = parsed;
                Log.i(TAG, "Updated local Bangladesh admin dataset to version " + effectiveVersion);
            }
            return true;
        } catch (Exception e) {
            Log.d(TAG, "Silent Bangladesh admin sync deferred: " + e.getMessage());
            return false;
        }
    }

    @Nullable
    private static String downloadHttpsJson(@NonNull String url) {
        try {
            Request req = new Request.Builder()
                    .url(url)
                    .header("Accept", "application/json")
                    .header("User-Agent", "KaktaruaWeatherBird/1.0")
                    .build();
            try (Response resp = HTTP_CLIENT.newCall(req).execute()) {
                if (!resp.isSuccessful() || resp.body() == null) return null;
                byte[] bytes = resp.body().bytes();
                if (bytes.length == 0 || bytes.length > MAX_REMOTE_JSON_BYTES) return null;
                return new String(bytes, StandardCharsets.UTF_8);
            }
        } catch (Exception e) {
            return null;
        }
    }

    @Nullable
    private static Snapshot loadBundledSeed(@NonNull Context ctx) {
        try (InputStream is = ctx.getAssets().open(SEED_ASSET_NAME)) {
            String json = readStreamToString(is);
            return parseJson(json);
        } catch (Exception e) {
            Log.e(TAG, "Failed to load bundled seed asset", e);
            return null;
        }
    }

    @Nullable
    private static Snapshot loadCachedFile(@NonNull Context ctx) {
        File cacheFile = new File(ctx.getFilesDir(), CACHE_FILE_NAME);
        if (!cacheFile.exists() || cacheFile.length() <= 0 || cacheFile.length() > MAX_REMOTE_JSON_BYTES) {
            return null;
        }
        try (InputStream is = new FileInputStream(cacheFile)) {
            String json = readStreamToString(is);
            Snapshot parsed = parseJson(json);
            if (parsed != null && parsed.divisions.size() >= 8 && parsed.districts.size() >= 64) {
                return parsed;
            }
            return null;
        } catch (Exception e) {
            return null;
        }
    }

    private static boolean writeCacheAtomically(@NonNull Context ctx, @NonNull String json) {
        File dir = ctx.getFilesDir();
        File tmp = new File(dir, CACHE_FILE_NAME + ".tmp");
        File target = new File(dir, CACHE_FILE_NAME);
        try (FileOutputStream fos = new FileOutputStream(tmp)) {
            fos.write(json.getBytes(StandardCharsets.UTF_8));
            fos.getFD().sync();
        } catch (Exception e) {
            try { tmp.delete(); } catch (Exception ignored) {}
            return false;
        }
        if (target.exists() && !target.delete()) {
            // Overwrite fallback
            try (FileOutputStream fos = new FileOutputStream(target)) {
                fos.write(json.getBytes(StandardCharsets.UTF_8));
                tmp.delete();
                return true;
            } catch (Exception e) {
                return false;
            }
        }
        return tmp.renameTo(target);
    }

    private static void persistVersionMeta(@NonNull Context ctx, long version) {
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putLong(KEY_CACHED_VERSION, version)
                .apply();
    }

    @NonNull
    private static String readStreamToString(@NonNull InputStream is) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = is.read(buf)) != -1) {
            out.write(buf, 0, n);
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    @Nullable
    public static Snapshot parseJson(@Nullable String rawJson) {
        if (rawJson == null || rawJson.trim().isEmpty()) return null;
        try {
            JSONObject root = new JSONObject(rawJson);
            long version = root.optLong("data_version", 1L);

            List<BangladeshDirectory.DivisionInfo> divisions = new ArrayList<>();
            Map<String, String> divisionAliasToEn = new HashMap<>();
            Set<String> divisionKeys = new HashSet<>();

            JSONArray divArr = root.optJSONArray("divisions");
            if (divArr != null) {
                for (int i = 0; i < divArr.length(); i++) {
                    JSONObject d = divArr.optJSONObject(i);
                    if (d == null) continue;
                    String en = d.optString("en", "").trim();
                    String bn = d.optString("bn", "").trim();
                    if (en.isEmpty()) continue;
                    divisions.add(new BangladeshDirectory.DivisionInfo(en, bn.isEmpty() ? en : bn));
                    addDivisionKey(divisionAliasToEn, divisionKeys, en, en);
                    if (!bn.isEmpty()) addDivisionKey(divisionAliasToEn, divisionKeys, bn, en);
                    JSONArray aliases = d.optJSONArray("aliases");
                    if (aliases != null) {
                        for (int j = 0; j < aliases.length(); j++) {
                            addDivisionKey(divisionAliasToEn, divisionKeys, aliases.optString(j, ""), en);
                        }
                    }
                }
            }

            List<BangladeshDirectory.Place> allPlaces = new ArrayList<>();
            List<BangladeshDirectory.Place> districts = new ArrayList<>();
            Map<String, BangladeshDirectory.Place> canonicalByLowerEn = new HashMap<>();
            Map<String, String> districtAliasToEn = new HashMap<>();

            JSONArray distArr = root.optJSONArray("districts");
            if (distArr != null) {
                for (int i = 0; i < distArr.length(); i++) {
                    JSONObject d = distArr.optJSONObject(i);
                    if (d == null) continue;
                    String en = d.optString("en", "").trim();
                    String bn = d.optString("bn", "").trim();
                    String div = d.optString("division", "").trim();
                    double lat = d.optDouble("lat", 0.0);
                    double lon = d.optDouble("lon", 0.0);
                    if (en.isEmpty()) continue;
                    BangladeshDirectory.Place place = new BangladeshDirectory.Place(
                            en, bn.isEmpty() ? en : bn, div, "DISTRICT", lat, lon);
                    districts.add(place);
                    allPlaces.add(place);
                    canonicalByLowerEn.put(en.toLowerCase(Locale.ROOT), place);
                    districtAliasToEn.put(normalizeKey(en), en);
                    if (!bn.isEmpty()) districtAliasToEn.put(normalizeKey(bn), en);
                    JSONArray aliases = d.optJSONArray("aliases");
                    if (aliases != null) {
                        for (int j = 0; j < aliases.length(); j++) {
                            String a = normalizeKey(aliases.optString(j, ""));
                            if (!a.isEmpty()) districtAliasToEn.put(a, en);
                        }
                    }
                }
            }

            JSONArray featArr = root.optJSONArray("featured_upazilas");
            if (featArr != null) {
                for (int i = 0; i < featArr.length(); i++) {
                    JSONObject u = featArr.optJSONObject(i);
                    if (u == null) continue;
                    String en = u.optString("en", "").trim();
                    String bn = u.optString("bn", "").trim();
                    String dist = u.optString("district", "").trim();
                    String div = u.optString("division", "").trim();
                    double lat = u.optDouble("lat", 0.0);
                    double lon = u.optDouble("lon", 0.0);
                    if (!en.isEmpty()) {
                        allPlaces.add(new BangladeshDirectory.Place(
                                en, bn.isEmpty() ? en : bn, div, "UPAZILA", lat, lon, dist));
                    }
                }
            }

            // Explicit homonyms with precise upazila coordinates
            Map<String, List<HomonymCandidate>> homonyms = new HashMap<>();
            JSONObject homObj = root.optJSONObject("homonyms");
            if (homObj != null) {
                Iterator<String> keys = homObj.keys();
                while (keys.hasNext()) {
                    String k = keys.next();
                    String nk = normalizeKey(k);
                    JSONArray arr = homObj.optJSONArray(k);
                    if (nk.isEmpty() || arr == null) continue;
                    List<HomonymCandidate> cands = new ArrayList<>();
                    for (int i = 0; i < arr.length(); i++) {
                        JSONObject c = arr.optJSONObject(i);
                        if (c == null) continue;
                        String dist = c.optString("district", "").trim();
                        if (!dist.isEmpty()) {
                            cands.add(new HomonymCandidate(dist, c.optDouble("lat", 0.0), c.optDouble("lon", 0.0)));
                        }
                    }
                    if (!cands.isEmpty()) {
                        homonyms.put(nk, Collections.unmodifiableList(cands));
                    }
                }
            }

            // Nationwide upazila -> district mapping (auto-detects any shared/homonymous names across districts!)
            Map<String, Set<String>> upazilaToDistrictSet = new HashMap<>();
            JSONObject upazObj = root.optJSONObject("upazilas_by_district");
            if (upazObj != null) {
                Iterator<String> distKeys = upazObj.keys();
                while (distKeys.hasNext()) {
                    String distName = distKeys.next();
                    JSONArray arr = upazObj.optJSONArray(distName);
                    if (arr == null) continue;
                    for (int i = 0; i < arr.length(); i++) {
                        String upa = arr.optString(i, "").trim();
                        String nk = normalizeKey(upa);
                        if (nk.isEmpty()) continue;
                        Set<String> set = upazilaToDistrictSet.get(nk);
                        if (set == null) {
                            set = new HashSet<>();
                            upazilaToDistrictSet.put(nk, set);
                        }
                        set.add(distName);
                    }
                }
            }

            Map<String, String> uniqueUpazilaToDistrict = new HashMap<>();
            for (Map.Entry<String, Set<String>> entry : upazilaToDistrictSet.entrySet()) {
                String nk = entry.getKey();
                Set<String> distSet = entry.getValue();
                if (homonyms.containsKey(nk)) {
                    continue; // Already explicitly handled as homonym with coordinates
                }
                if (distSet.size() == 1) {
                    uniqueUpazilaToDistrict.put(nk, distSet.iterator().next());
                } else if (distSet.size() > 1) {
                    // Auto-promote to homonym using parent district coordinates
                    List<HomonymCandidate> autoCands = new ArrayList<>();
                    for (String dName : distSet) {
                        BangladeshDirectory.Place p = canonicalByLowerEn.get(dName.toLowerCase(Locale.ROOT));
                        if (p != null) {
                            autoCands.add(new HomonymCandidate(p.nameEn, p.lat, p.lon));
                        }
                    }
                    if (!autoCands.isEmpty()) {
                        homonyms.put(nk, Collections.unmodifiableList(autoCands));
                    }
                }
            }

            List<BangladeshDirectory.Place> railways = new ArrayList<>();
            JSONArray railArr = root.optJSONArray("railway_stations");
            if (railArr != null) {
                for (int i = 0; i < railArr.length(); i++) {
                    JSONObject r = railArr.optJSONObject(i);
                    if (r == null) continue;
                    String en = r.optString("en", "").trim();
                    String bn = r.optString("bn", "").trim();
                    String div = r.optString("division", "").trim();
                    if (!en.isEmpty()) {
                        railways.add(new BangladeshDirectory.Place(
                                en, bn.isEmpty() ? en : bn, div, "RAILWAY",
                                r.optDouble("lat", 0.0), r.optDouble("lon", 0.0)));
                    }
                }
            }

            return new Snapshot(
                    version,
                    divisions,
                    allPlaces,
                    districts,
                    railways,
                    canonicalByLowerEn,
                    districtAliasToEn,
                    divisionAliasToEn,
                    divisionKeys,
                    uniqueUpazilaToDistrict,
                    homonyms
            );
        } catch (Exception e) {
            Log.e(TAG, "Failed to parse Bangladesh admin JSON", e);
            return null;
        }
    }

    private static void addDivisionKey(Map<String, String> aliasMap, Set<String> keys, String raw, String canonicalEn) {
        String nk = normalizeKey(raw);
        if (!nk.isEmpty()) {
            aliasMap.put(nk, canonicalEn);
            keys.add(nk);
        }
    }

    public static String normalizeKey(@Nullable String raw) {
        if (raw == null) return "";
        return raw.trim()
                .toLowerCase(Locale.ROOT)
                .replace("'", "")
                .replace("’", "")
                .replace(".", "")
                .replaceAll("\\s+", " ");
    }

    private static Snapshot buildMinimalEmergencySnapshot() {
        List<BangladeshDirectory.DivisionInfo> divs = new ArrayList<>();
        divs.add(new BangladeshDirectory.DivisionInfo("Dhaka", "ঢাকা"));
        divs.add(new BangladeshDirectory.DivisionInfo("Chattogram", "চট্টগ্রাম"));
        divs.add(new BangladeshDirectory.DivisionInfo("Rajshahi", "রাজশাহী"));
        divs.add(new BangladeshDirectory.DivisionInfo("Khulna", "খুলনা"));
        divs.add(new BangladeshDirectory.DivisionInfo("Barishal", "বরিশাল"));
        divs.add(new BangladeshDirectory.DivisionInfo("Sylhet", "সিলেট"));
        divs.add(new BangladeshDirectory.DivisionInfo("Rangpur", "রংপুর"));
        divs.add(new BangladeshDirectory.DivisionInfo("Mymensingh", "ময়মনসিংহ"));

        Map<String, String> divAlias = new HashMap<>();
        Set<String> divKeys = new HashSet<>();
        for (BangladeshDirectory.DivisionInfo d : divs) {
            addDivisionKey(divAlias, divKeys, d.nameEn, d.nameEn);
            addDivisionKey(divAlias, divKeys, d.nameBn, d.nameEn);
        }

        BangladeshDirectory.Place dhaka = new BangladeshDirectory.Place("Dhaka", "ঢাকা", "Dhaka", "DISTRICT", 23.8103, 90.4125);
        List<BangladeshDirectory.Place> list = Collections.singletonList(dhaka);
        Map<String, BangladeshDirectory.Place> byEn = Collections.singletonMap("dhaka", dhaka);
        Map<String, String> distAlias = new HashMap<>();
        distAlias.put("dhaka", "Dhaka");
        distAlias.put("ঢাকা", "Dhaka");

        return new Snapshot(
                1L, divs, list, list, Collections.emptyList(),
                byEn, distAlias, divAlias, divKeys,
                Collections.emptyMap(), Collections.emptyMap()
        );
    }
}
