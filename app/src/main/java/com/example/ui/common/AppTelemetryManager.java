package com.example.ui.common;

import android.content.Context;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.lifecycle.DefaultLifecycleObserver;
import androidx.lifecycle.LifecycleOwner;
import androidx.lifecycle.ProcessLifecycleOwner;

import com.example.BuildConfig;
import com.example.R;
import com.example.data.firebase.FirestoreErrorHandler;
import com.example.data.prefs.PreferencesManager;
import com.google.firebase.Timestamp;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.firestore.DocumentReference;
import com.google.firebase.firestore.DocumentSnapshot;
import com.google.firebase.firestore.FieldValue;
import com.google.firebase.firestore.FirebaseFirestore;
import com.google.firebase.firestore.FirebaseFirestoreException;
import com.google.firebase.firestore.ListenerRegistration;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Real-time Device Install & Live Presence Telemetry Manager backed by Cloud Firestore
 * (/app_devices/{deviceId}) using non-PII install UUIDs.
 * Feeds the Live App Statistics dashboard for SUPER_ADMIN, ADMIN, and granted roles.
 */
public final class AppTelemetryManager {

    private static final String COLLECTION_DEVICES = "app_devices";
    private static final long HEARTBEAT_INTERVAL_MS = 90_000L; // 90s while foregrounded
    private static final long LIVE_WINDOW_MS = 3 * 60_000L;     // 3 min online liveness cutoff
    private static final long DAY_MS = 24L * 60L * 60L * 1000L;

    private static final Handler mainHandler = new Handler(Looper.getMainLooper());
    private static Runnable periodicHeartbeat;
    private static boolean foregroundActive = false;
    private static boolean processLifecycleAttached = false;

    public static class VersionStat {
        public final String version;
        public final int count;

        public VersionStat(String version, int count) {
            this.version = version;
            this.count = count;
        }
    }

    public static class LiveStatsSnapshot {
        public int totalDownloads;
        public int activeInstalls30d;
        public int liveNow;
        public int activeToday;
        public int inactive3Days;
        public int inactive7Days;
        public int inactive15Days;
        public int inactive30Days;
        public int signedInDevices;
        public int guestDevices;
        public long computedAtMillis;
        public final List<VersionStat> topVersions = new ArrayList<>();
    }

    public interface StatsListener {
        void onStatsUpdated(@NonNull LiveStatsSnapshot stats);
        void onError(@NonNull String message);
    }

    private AppTelemetryManager() {}

    /**
     * Attaches an app-wide {@link ProcessLifecycleOwner} observer so global device presence
     * stays online across ALL Activities (Home, Live Community Chat, Kaktarua AI, Alerts,
     * Admin Panel, Settings, etc.) and only marks the device offline when the entire app
     * actually goes to the background.
     */
    public static void attachProcessLifecycleObserver(@NonNull Context context) {
        if (processLifecycleAttached) return;
        processLifecycleAttached = true;
        Context appCtx = context.getApplicationContext();
        try {
            ProcessLifecycleOwner.get().getLifecycle().addObserver(new DefaultLifecycleObserver() {
                @Override
                public void onStart(@NonNull LifecycleOwner owner) {
                    startForegroundPresence(appCtx);
                }

                @Override
                public void onStop(@NonNull LifecycleOwner owner) {
                    stopForegroundPresence(appCtx);
                }
            });
        } catch (Throwable ignored) {
            processLifecycleAttached = false;
        }
    }

    public static void startForegroundPresence(@NonNull Context context) {
        Context appCtx = context.getApplicationContext();
        foregroundActive = true;
        sendHeartbeat(appCtx, true);

        if (periodicHeartbeat != null) {
            mainHandler.removeCallbacks(periodicHeartbeat);
        }
        periodicHeartbeat = new Runnable() {
            @Override
            public void run() {
                if (!foregroundActive) return;
                sendHeartbeat(appCtx, true);
                mainHandler.postDelayed(this, HEARTBEAT_INTERVAL_MS);
            }
        };
        mainHandler.postDelayed(periodicHeartbeat, HEARTBEAT_INTERVAL_MS);
    }

    public static void stopForegroundPresence(@NonNull Context context) {
        foregroundActive = false;
        if (periodicHeartbeat != null) {
            mainHandler.removeCallbacks(periodicHeartbeat);
            periodicHeartbeat = null;
        }
        sendHeartbeat(context.getApplicationContext(), false);
    }

    public static void sendImmediateHeartbeat(@NonNull Context context) {
        sendHeartbeat(context.getApplicationContext(), true);
    }

    private static void sendHeartbeat(@NonNull Context appCtx, boolean online) {
        try {
            PreferencesManager prefs = new PreferencesManager(appCtx);
            String deviceId = prefs.getOrCreateInstallId();
            long firstInstallMillis = prefs.getOrCreateFirstInstallMillis();
            long nowMillis = System.currentTimeMillis();

            FirebaseUser user = FirebaseAuth.getInstance().getCurrentUser();
            boolean signedIn = user != null && user.getUid() != null && !user.getUid().trim().isEmpty();

            String appVersion = BuildConfig.VERSION_NAME != null ? BuildConfig.VERSION_NAME : "1.0";
            if (appVersion.length() > 32) appVersion = appVersion.substring(0, 32);

            String rawModel = ((Build.MANUFACTURER != null ? Build.MANUFACTURER : "") + " "
                    + (Build.MODEL != null ? Build.MODEL : "")).trim();
            if (rawModel.isEmpty()) rawModel = "Android Device";
            if (rawModel.length() > 80) rawModel = rawModel.substring(0, 80);

            String dbId = appCtx.getString(R.string.firestore_database_id);
            FirebaseFirestore db = FirebaseFirestore.getInstance(dbId);
            DocumentReference ref = db.collection(COLLECTION_DEVICES).document(deviceId);

            Map<String, Object> updateMap = new HashMap<>();
            updateMap.put("online", online);
            updateMap.put("signedIn", signedIn);
            updateMap.put("appVersion", appVersion);
            updateMap.put("deviceModel", rawModel);
            updateMap.put("lastActiveMillis", nowMillis);
            updateMap.put("lastSeenAt", FieldValue.serverTimestamp());

            Map<String, Object> createMap = new HashMap<>();
            createMap.put("deviceId", deviceId);
            createMap.put("online", online);
            createMap.put("signedIn", signedIn);
            createMap.put("appVersion", appVersion);
            createMap.put("deviceModel", rawModel);
            createMap.put("firstInstallMillis", firstInstallMillis);
            createMap.put("lastActiveMillis", nowMillis);
            createMap.put("firstSeenAt", FieldValue.serverTimestamp());
            createMap.put("lastSeenAt", FieldValue.serverTimestamp());

            // CRITICAL: Firestore security rules evaluate `allow update` (which inspects existing().deviceId)
            // BEFORE checking document existence, returning PERMISSION_DENIED (not NOT_FOUND) on missing docs.
            // Therefore brand-new installs MUST call set(createMap) first, with symmetric fallback to update().
            if (!prefs.isDeviceTelemetryRegistered()) {
                ref.set(createMap)
                        .addOnSuccessListener(unused -> prefs.setDeviceTelemetryRegistered(true))
                        .addOnFailureListener(createErr -> ref.update(updateMap)
                                .addOnSuccessListener(unused -> prefs.setDeviceTelemetryRegistered(true))
                                .addOnFailureListener(updateErr -> FirestoreErrorHandler.handleFirestoreError(
                                        createErr, FirestoreErrorHandler.OperationType.CREATE,
                                        COLLECTION_DEVICES + "/" + deviceId)));
            } else {
                ref.update(updateMap)
                        .addOnFailureListener(updateErr -> ref.set(createMap)
                                .addOnSuccessListener(unused -> prefs.setDeviceTelemetryRegistered(true))
                                .addOnFailureListener(createErr -> FirestoreErrorHandler.handleFirestoreError(
                                        updateErr, FirestoreErrorHandler.OperationType.UPDATE,
                                        COLLECTION_DEVICES + "/" + deviceId)));
            }
        } catch (Exception ignored) {
            // Never disrupt user UX for background telemetry
        }
    }

    public static void fetchLiveStatsFromServer(@NonNull Context context,
                                                @NonNull StatsListener listener) {
        FirebaseUser u = FirebaseAuth.getInstance().getCurrentUser();
        if (u == null || u.getUid() == null || u.getUid().trim().isEmpty()) {
            listener.onError("Sign in required.");
            return;
        }
        String dbId = context.getApplicationContext().getString(R.string.firestore_database_id);
        FirebaseFirestore db = FirebaseFirestore.getInstance(dbId);
        db.collection(COLLECTION_DEVICES)
                .limit(5000)
                .get(com.google.firebase.firestore.Source.SERVER)
                .addOnSuccessListener(snapshots -> {
                    if (snapshots != null) {
                        listener.onStatsUpdated(computeStats(snapshots.getDocuments()));
                    }
                })
                .addOnFailureListener(serverErr -> db.collection(COLLECTION_DEVICES)
                        .limit(5000)
                        .get()
                        .addOnSuccessListener(snapshots -> {
                            if (snapshots != null) {
                                listener.onStatsUpdated(computeStats(snapshots.getDocuments()));
                            }
                        })
                        .addOnFailureListener(err -> {
                            FirestoreErrorHandler.handleFirestoreError(
                                    err, FirestoreErrorHandler.OperationType.LIST, COLLECTION_DEVICES);
                            listener.onError("Unable to load live statistics.");
                        }));
    }

    @Nullable
    public static ListenerRegistration observeLiveStats(@NonNull Context context,
                                                        @NonNull StatsListener listener) {
        FirebaseUser u = FirebaseAuth.getInstance().getCurrentUser();
        if (u == null || u.getUid() == null || u.getUid().trim().isEmpty()) {
            listener.onError("Sign in required.");
            return null;
        }
        String dbId = context.getApplicationContext().getString(R.string.firestore_database_id);
        FirebaseFirestore db = FirebaseFirestore.getInstance(dbId);
        return db.collection(COLLECTION_DEVICES)
                .limit(5000)
                .addSnapshotListener((snapshots, error) -> {
                    if (error != null) {
                        FirestoreErrorHandler.handleFirestoreError(
                                error, FirestoreErrorHandler.OperationType.LIST, COLLECTION_DEVICES);
                        listener.onError("Unable to load live statistics.");
                        return;
                    }
                    if (snapshots == null) return;
                    listener.onStatsUpdated(computeStats(snapshots.getDocuments()));
                });
    }

    @NonNull
    public static LiveStatsSnapshot computeStats(@NonNull List<DocumentSnapshot> docs) {
        LiveStatsSnapshot stats = new LiveStatsSnapshot();
        long now = System.currentTimeMillis();
        stats.computedAtMillis = now;

        Calendar cal = Calendar.getInstance();
        cal.set(Calendar.HOUR_OF_DAY, 0);
        cal.set(Calendar.MINUTE, 0);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        long startOfToday = cal.getTimeInMillis();

        Map<String, Integer> versionCounts = new HashMap<>();

        for (DocumentSnapshot doc : docs) {
            if (doc == null || !doc.exists()) continue;
            stats.totalDownloads++;

            Boolean onlineObj = doc.getBoolean("online");
            boolean isOnlineFlag = Boolean.TRUE.equals(onlineObj);

            Boolean signedInObj = doc.getBoolean("signedIn");
            if (Boolean.TRUE.equals(signedInObj)) {
                stats.signedInDevices++;
            } else {
                stats.guestDevices++;
            }

            long lastSeenMillis = resolveLastSeenMillis(doc);
            long ageMs = Math.max(0L, now - lastSeenMillis);

            if (isOnlineFlag && ageMs <= LIVE_WINDOW_MS) {
                stats.liveNow++;
            }
            if (lastSeenMillis >= startOfToday) {
                stats.activeToday++;
            }
            if (ageMs < 30L * DAY_MS) {
                stats.activeInstalls30d++;
            }
            if (ageMs >= 3L * DAY_MS) {
                stats.inactive3Days++;
            }
            if (ageMs >= 7L * DAY_MS) {
                stats.inactive7Days++;
            }
            if (ageMs >= 15L * DAY_MS) {
                stats.inactive15Days++;
            }
            if (ageMs >= 30L * DAY_MS) {
                stats.inactive30Days++;
            }

            String ver = doc.getString("appVersion");
            if (ver == null || ver.trim().isEmpty()) ver = "Unknown";
            Integer existing = versionCounts.get(ver);
            versionCounts.put(ver, existing != null ? existing + 1 : 1);
        }

        List<VersionStat> versions = new ArrayList<>();
        for (Map.Entry<String, Integer> e : versionCounts.entrySet()) {
            versions.add(new VersionStat(e.getKey(), e.getValue()));
        }
        Collections.sort(versions, (a, b) -> Integer.compare(b.count, a.count));
        for (int i = 0; i < Math.min(4, versions.size()); i++) {
            stats.topVersions.add(versions.get(i));
        }

        return stats;
    }

    private static long resolveLastSeenMillis(@NonNull DocumentSnapshot doc) {
        Timestamp serverTs = doc.getTimestamp("lastSeenAt", DocumentSnapshot.ServerTimestampBehavior.ESTIMATE);
        if (serverTs != null) {
            return serverTs.toDate().getTime();
        }
        Long clientMs = doc.getLong("lastActiveMillis");
        if (clientMs != null && clientMs > 0L) {
            return clientMs;
        }
        Timestamp firstTs = doc.getTimestamp("firstSeenAt", DocumentSnapshot.ServerTimestampBehavior.ESTIMATE);
        if (firstTs != null) {
            return firstTs.toDate().getTime();
        }
        return 0L;
    }
}
