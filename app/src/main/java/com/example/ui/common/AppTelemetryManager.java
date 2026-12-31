package com.example.ui.common;

import android.content.Context;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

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
import com.google.firebase.firestore.ListenerRegistration;
import com.google.firebase.firestore.Source;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TimeZone;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Permanent, Clock-Skew-Immune Device Install & Live Presence Telemetry Engine
 * backed by Cloud Firestore (/app_devices/{deviceId}) using non-PII install UUIDs.
 *
 * Key architectural guarantees:
 * 1. Zero main-thread blocking: all heartbeat assembly and multi-thousand-doc stats aggregation
 *    run on dedicated background executors.
 * 2. True Firestore Server Clock Synchronization: synchronizes our own confirmed server timestamp
 *    against monotonic {@link SystemClock#elapsedRealtime()} so neither phone clock skew nor stale
 *    force-closed devices can ever corrupt Live Active counts or DAU ("Active Today").
 * 3. Self-healing heartbeats: 45s foreground interval + 1-shot fast retry on cold network wakeup +
 *    immediate offline signal on {@code ProcessLifecycleOwner.onStop()} + 150s liveness cutoff
 *    (fully backward-compatible with older v1.0 APKs).
 * 4. Single-stream live observation with burst coalescing (zero double-reads or stale cache flashes).
 */
public final class AppTelemetryManager {

    private static final String COLLECTION_DEVICES = "app_devices";
    private static final long HEARTBEAT_INTERVAL_MS = 45_000L;     // 45s while app is foregrounded
    private static final long RETRY_HEARTBEAT_DELAY_MS = 5_000L;   // 5s fast 1-shot retry on transient failure
    private static final long LIVE_WINDOW_MS = 150_000L;           // 2.5 min cutoff (compatible with 60s/90s older APKs)
    private static final long CLOCK_RESYNC_INTERVAL_MS = 5 * 60_000L;
    private static final long SNAPSHOT_DEBOUNCE_MS = 200L;
    private static final long DAY_MS = 24L * 60L * 60L * 1000L;

    private static final ExecutorService TELEMETRY_IO_EXECUTOR = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "kaktarua-telemetry-io");
        t.setPriority(Thread.NORM_PRIORITY - 1);
        return t;
    });
    private static final ExecutorService STATS_COMPUTE_EXECUTOR = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "kaktarua-stats-compute");
        t.setPriority(Thread.NORM_PRIORITY - 1);
        return t;
    });

    private static Handler mainHandler;
    private static Runnable periodicHeartbeat;
    private static Runnable pendingRetryHeartbeat;
    private static volatile boolean foregroundActive = false;
    private static volatile boolean processLifecycleAttached = false;

    // Server-clock anchor: exact Firestore server time paired with monotonic elapsedRealtime()
    private static volatile long anchoredServerTimeMs = 0L;
    private static volatile long anchoredElapsedRealtimeMs = 0L;

    // Latest observed snapshot buffer for zero-read monotonic liveness sweeps
    private static volatile List<DocumentSnapshot> lastObservedDocs = Collections.emptyList();
    private static volatile long lastDocsSnapshotElapsedMs = 0L;
    private static volatile boolean lastDocsFromCache = false;
    private static final AtomicLong computeGeneration = new AtomicLong(0L);

    private static Handler getMainHandler() {
        if (mainHandler == null) {
            mainHandler = new Handler(Looper.getMainLooper());
        }
        return mainHandler;
    }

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
        public boolean fromCache;
        public boolean serverClockSynced;
        public final List<VersionStat> topVersions = new ArrayList<>();
    }

    public interface StatsListener {
        void onStatsUpdated(@NonNull LiveStatsSnapshot stats);
        void onError(@NonNull String message);
    }

    private AppTelemetryManager() {}

    /**
     * Attaches an app-wide {@link ProcessLifecycleOwner} observer so global device presence
     * stays online across ALL Activities and marks the device offline only when the entire app
     * moves to the background.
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
        cancelRetryHeartbeat();
        sendHeartbeatAsync(appCtx, true, false, true, null);

        if (periodicHeartbeat != null) {
            getMainHandler().removeCallbacks(periodicHeartbeat);
        }
        periodicHeartbeat = new Runnable() {
            @Override
            public void run() {
                if (!foregroundActive) return;
                sendHeartbeatAsync(appCtx, true, false, false, null);
                getMainHandler().postDelayed(this, HEARTBEAT_INTERVAL_MS);
            }
        };
        getMainHandler().postDelayed(periodicHeartbeat, HEARTBEAT_INTERVAL_MS);
    }

    public static void stopForegroundPresence(@NonNull Context context) {
        foregroundActive = false;
        cancelRetryHeartbeat();
        if (periodicHeartbeat != null) {
            getMainHandler().removeCallbacks(periodicHeartbeat);
            periodicHeartbeat = null;
        }
        sendHeartbeatAsync(context.getApplicationContext(), false, false, false, null);
    }

    public static void sendImmediateHeartbeat(@NonNull Context context) {
        sendHeartbeatAsync(context.getApplicationContext(), true, false, true, null);
    }

    /**
     * Forces an immediate foreground heartbeat AND locks the true Firestore server clock
     * from this device's confirmed serverTimestamp before invoking {@code onComplete}.
     */
    public static void syncServerClockAndHeartbeat(@NonNull Context context, @Nullable Runnable onComplete) {
        sendHeartbeatAsync(context.getApplicationContext(), true, true, false, onComplete);
    }

    private static void cancelRetryHeartbeat() {
        if (pendingRetryHeartbeat != null) {
            getMainHandler().removeCallbacks(pendingRetryHeartbeat);
            pendingRetryHeartbeat = null;
        }
    }

    private static void scheduleFastRetryIfForeground(@NonNull Context appCtx) {
        if (!foregroundActive) return;
        cancelRetryHeartbeat();
        pendingRetryHeartbeat = () -> {
            pendingRetryHeartbeat = null;
            if (foregroundActive) {
                sendHeartbeatAsync(appCtx, true, false, false, null);
            }
        };
        getMainHandler().postDelayed(pendingRetryHeartbeat, RETRY_HEARTBEAT_DELAY_MS);
    }

    private static void sendHeartbeatAsync(@NonNull Context appCtx,
                                           boolean online,
                                           boolean forceServerClockSync,
                                           boolean allowFastRetry,
                                           @Nullable Runnable onComplete) {
        TELEMETRY_IO_EXECUTOR.execute(() -> sendHeartbeatInternal(
                appCtx, online, forceServerClockSync, allowFastRetry, onComplete));
    }

    private static void sendHeartbeatInternal(@NonNull Context appCtx,
                                              boolean online,
                                              boolean forceServerClockSync,
                                              boolean allowFastRetry,
                                              @Nullable Runnable onComplete) {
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

            Runnable afterWriteSuccess = () -> {
                prefs.setDeviceTelemetryRegistered(true);
                boolean needsClockSync = online && (forceServerClockSync || isServerClockStale());
                if (needsClockSync) {
                    readConfirmedServerClock(ref, onComplete);
                } else {
                    notifyCompleteOnMain(onComplete);
                }
            };

            Runnable afterWriteFailure = () -> {
                if (online && allowFastRetry) {
                    scheduleFastRetryIfForeground(appCtx);
                }
                notifyCompleteOnMain(onComplete);
            };

            // Symmetric create/update handling: Firestore rules inspect existing().deviceId on update
            // before existence, so unregistered devices call set(createMap) first with update() fallback,
            // and registered devices call update() first with set(createMap) fallback.
            if (!prefs.isDeviceTelemetryRegistered()) {
                ref.set(createMap)
                        .addOnSuccessListener(unused -> afterWriteSuccess.run())
                        .addOnFailureListener(createErr -> ref.update(updateMap)
                                .addOnSuccessListener(unused -> afterWriteSuccess.run())
                                .addOnFailureListener(updateErr -> {
                                    FirestoreErrorHandler.handleFirestoreError(
                                            createErr, FirestoreErrorHandler.OperationType.CREATE,
                                            COLLECTION_DEVICES + "/" + deviceId);
                                    afterWriteFailure.run();
                                }));
            } else {
                ref.update(updateMap)
                        .addOnSuccessListener(unused -> afterWriteSuccess.run())
                        .addOnFailureListener(updateErr -> ref.set(createMap)
                                .addOnSuccessListener(unused -> afterWriteSuccess.run())
                                .addOnFailureListener(createErr -> {
                                    FirestoreErrorHandler.handleFirestoreError(
                                            updateErr, FirestoreErrorHandler.OperationType.UPDATE,
                                            COLLECTION_DEVICES + "/" + deviceId);
                                    afterWriteFailure.run();
                                }));
            }
        } catch (Throwable ignored) {
            notifyCompleteOnMain(onComplete);
        }
    }

    private static boolean isServerClockStale() {
        if (anchoredServerTimeMs <= 0L || anchoredElapsedRealtimeMs <= 0L) return true;
        return (SystemClock.elapsedRealtime() - anchoredElapsedRealtimeMs) > CLOCK_RESYNC_INTERVAL_MS;
    }

    private static void readConfirmedServerClock(@NonNull DocumentReference selfRef,
                                                 @Nullable Runnable onComplete) {
        selfRef.get(Source.SERVER)
                .addOnSuccessListener(snap -> {
                    if (snap != null && snap.exists() && !snap.getMetadata().hasPendingWrites()) {
                        Timestamp ts = snap.getTimestamp("lastSeenAt");
                        if (ts != null) {
                            anchoredServerTimeMs = ts.toDate().getTime();
                            anchoredElapsedRealtimeMs = SystemClock.elapsedRealtime();
                        }
                    }
                    notifyCompleteOnMain(onComplete);
                })
                .addOnFailureListener(e -> notifyCompleteOnMain(onComplete));
    }

    private static void notifyCompleteOnMain(@Nullable Runnable onComplete) {
        if (onComplete != null) {
            getMainHandler().post(onComplete);
        }
    }

    /**
     * Explicit server refresh triggered by pull-to-refresh or the Refresh button.
     * Locks the true server clock first, then fetches /app_devices directly from Source.SERVER
     * (falling back cleanly to default cache when offline).
     */
    public static void fetchLiveStatsFromServer(@NonNull Context context,
                                                @NonNull StatsListener listener) {
        FirebaseUser u = FirebaseAuth.getInstance().getCurrentUser();
        if (u == null || u.getUid() == null || u.getUid().trim().isEmpty()) {
            listener.onError("Sign in required.");
            return;
        }
        final Context appCtx = context.getApplicationContext();
        syncServerClockAndHeartbeat(appCtx, () -> {
            String dbId = appCtx.getString(R.string.firestore_database_id);
            FirebaseFirestore db = FirebaseFirestore.getInstance(dbId);
            db.collection(COLLECTION_DEVICES)
                    .limit(5000)
                    .get(Source.SERVER)
                    .addOnSuccessListener(snapshots -> {
                        if (snapshots != null) {
                            List<DocumentSnapshot> docs = new ArrayList<>(snapshots.getDocuments());
                            cacheObservedDocs(docs, false);
                            dispatchComputedStatsAsync(docs, 0L, false, listener);
                        }
                    })
                    .addOnFailureListener(serverErr -> db.collection(COLLECTION_DEVICES)
                            .limit(5000)
                            .get()
                            .addOnSuccessListener(snapshots -> {
                                if (snapshots != null) {
                                    List<DocumentSnapshot> docs = new ArrayList<>(snapshots.getDocuments());
                                    boolean fromCache = snapshots.getMetadata().isFromCache();
                                    cacheObservedDocs(docs, fromCache);
                                    dispatchComputedStatsAsync(docs, 0L, fromCache, listener);
                                }
                            })
                            .addOnFailureListener(err -> {
                                FirestoreErrorHandler.handleFirestoreError(
                                        err, FirestoreErrorHandler.OperationType.LIST, COLLECTION_DEVICES);
                                listener.onError("Unable to load live statistics.");
                            }));
        });
    }

    /**
     * Single real-time Firestore stream with burst coalescing and off-main-thread aggregation.
     * Automatically skips empty initial cache frames so the loading spinner stays active until
     * server data arrives, and locks the true server clock in parallel.
     */
    @Nullable
    public static ListenerRegistration observeLiveStats(@NonNull Context context,
                                                        @NonNull StatsListener listener) {
        FirebaseUser u = FirebaseAuth.getInstance().getCurrentUser();
        if (u == null || u.getUid() == null || u.getUid().trim().isEmpty()) {
            listener.onError("Sign in required.");
            return null;
        }
        final Context appCtx = context.getApplicationContext();
        final String myDeviceId = new PreferencesManager(appCtx).getOrCreateInstallId();
        final Runnable[] pendingBurst = new Runnable[1];

        // Lock true server clock in parallel with opening the live stream
        syncServerClockAndHeartbeat(appCtx, () -> {
            // Re-evaluate already-arrived docs immediately once server clock anchor is locked
            recomputeCachedStatsAsync(listener);
        });

        String dbId = appCtx.getString(R.string.firestore_database_id);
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

                    boolean fromCache = snapshots.getMetadata().isFromCache();
                    List<DocumentSnapshot> docs = new ArrayList<>(snapshots.getDocuments());

                    // Avoid flashing all-zero UI from an empty cold cache before the server responds
                    if (fromCache && docs.isEmpty()) {
                        return;
                    }

                    // If our own device doc is confirmed by server inside this snapshot, refresh clock anchor for free!
                    if (!fromCache) {
                        for (DocumentSnapshot d : docs) {
                            if (d != null && myDeviceId.equals(d.getId()) && !d.getMetadata().hasPendingWrites()) {
                                Timestamp ts = d.getTimestamp("lastSeenAt");
                                if (ts != null) {
                                    long ms = ts.toDate().getTime();
                                    if (ms > anchoredServerTimeMs) {
                                        anchoredServerTimeMs = ms;
                                        anchoredElapsedRealtimeMs = SystemClock.elapsedRealtime();
                                    }
                                }
                                break;
                            }
                        }
                    }

                    cacheObservedDocs(docs, fromCache);

                    if (pendingBurst[0] != null) {
                        getMainHandler().removeCallbacks(pendingBurst[0]);
                    }
                    pendingBurst[0] = () -> {
                        pendingBurst[0] = null;
                        dispatchComputedStatsAsync(docs, 0L, fromCache, listener);
                    };
                    getMainHandler().postDelayed(pendingBurst[0], SNAPSHOT_DEBOUNCE_MS);
                });
    }

    private static void cacheObservedDocs(@NonNull List<DocumentSnapshot> docs, boolean fromCache) {
        lastObservedDocs = docs;
        if (!fromCache || lastDocsSnapshotElapsedMs == 0L) {
            lastDocsSnapshotElapsedMs = SystemClock.elapsedRealtime();
        }
        lastDocsFromCache = fromCache;
    }

    /**
     * Re-evaluates cached device snapshots off the main thread as monotonic wall time advances
     * so force-closed or disconnected devices automatically drop off the live counter with zero reads.
     */
    public static void recomputeCachedStatsAsync(@NonNull StatsListener listener) {
        final List<DocumentSnapshot> docs = lastObservedDocs;
        if (docs == null || docs.isEmpty()) return;
        final long elapsed = Math.max(0L, SystemClock.elapsedRealtime() - lastDocsSnapshotElapsedMs);
        final boolean fromCache = lastDocsFromCache;
        dispatchComputedStatsAsync(docs, elapsed, fromCache, listener);
    }

    private static void dispatchComputedStatsAsync(@NonNull List<DocumentSnapshot> docs,
                                                   long elapsedSinceSnapshotMs,
                                                   boolean fromCache,
                                                   @NonNull StatsListener listener) {
        final long gen = computeGeneration.incrementAndGet();
        STATS_COMPUTE_EXECUTOR.execute(() -> {
            LiveStatsSnapshot computed = computeStats(docs, elapsedSinceSnapshotMs, fromCache);
            if (gen != computeGeneration.get()) return; // Superseded by a newer snapshot
            getMainHandler().post(() -> listener.onStatsUpdated(computed));
        });
    }

    @Nullable
    public static LiveStatsSnapshot recomputeCachedStats() {
        List<DocumentSnapshot> docs = lastObservedDocs;
        if (docs == null || docs.isEmpty()) return null;
        long elapsed = Math.max(0L, SystemClock.elapsedRealtime() - lastDocsSnapshotElapsedMs);
        return computeStats(docs, elapsed, lastDocsFromCache);
    }

    @NonNull
    public static LiveStatsSnapshot computeStats(@NonNull List<DocumentSnapshot> docs) {
        return computeStats(docs, 0L, false);
    }

    @NonNull
    public static LiveStatsSnapshot computeStats(@NonNull List<DocumentSnapshot> docs, long elapsedSinceSnapshotMs) {
        return computeStats(docs, elapsedSinceSnapshotMs, false);
    }

    @NonNull
    public static LiveStatsSnapshot computeStats(@NonNull List<DocumentSnapshot> docs,
                                                 long elapsedSinceSnapshotMs,
                                                 boolean fromCache) {
        LiveStatsSnapshot stats = new LiveStatsSnapshot();
        long localNow = System.currentTimeMillis();
        long currentElapsed = SystemClock.elapsedRealtime();

        // Find newest confirmed server timestamp across docs as a secondary floor
        long maxConfirmedServerMs = 0L;
        for (DocumentSnapshot doc : docs) {
            if (doc == null || !doc.exists()) continue;
            if (doc.getMetadata().hasPendingWrites()) continue;
            Timestamp confirmedTs = doc.getTimestamp("lastSeenAt");
            if (confirmedTs != null) {
                long tsMs = confirmedTs.toDate().getTime();
                if (tsMs > maxConfirmedServerMs) {
                    maxConfirmedServerMs = tsMs;
                }
            }
        }

        long serverReferenceNow = resolveAuthoritativeServerNowMs(
                anchoredServerTimeMs,
                anchoredElapsedRealtimeMs,
                currentElapsed,
                maxConfirmedServerMs,
                elapsedSinceSnapshotMs,
                localNow
        );

        stats.computedAtMillis = serverReferenceNow > 0L ? serverReferenceNow : localNow;
        stats.fromCache = fromCache;
        stats.serverClockSynced = anchoredServerTimeMs > 0L;

        // Anchor "Active Today" midnight boundary to Bangladesh Standard Time (Asia/Dhaka)
        // using the authoritative server reference clock so phone date/time skew never breaks DAU.
        long startOfToday = computeStartOfDayMillis(serverReferenceNow, TimeZone.getTimeZone("Asia/Dhaka"));

        Map<String, Integer> versionCounts = new HashMap<>();

        for (DocumentSnapshot doc : docs) {
            if (doc == null || !doc.exists()) continue;
            stats.totalDownloads++;

            Boolean onlineObj = doc.getBoolean("online");
            boolean isOnlineFlag = Boolean.TRUE.equals(onlineObj);
            boolean hasPending = doc.getMetadata().hasPendingWrites();

            Boolean signedInObj = doc.getBoolean("signedIn");
            if (Boolean.TRUE.equals(signedInObj)) {
                stats.signedInDevices++;
            } else {
                stats.guestDevices++;
            }

            Timestamp confirmedServerTs = hasPending ? null : doc.getTimestamp("lastSeenAt");
            long confirmedServerLastSeenMs = confirmedServerTs != null ? confirmedServerTs.toDate().getTime() : 0L;

            if (isDeviceLiveNow(isOnlineFlag, hasPending, confirmedServerLastSeenMs, serverReferenceNow, LIVE_WINDOW_MS)) {
                stats.liveNow++;
            }

            long lastSeenMillis = resolveLastSeenMillis(doc);
            long ageMs = lastSeenMillis > 0L ? Math.max(0L, serverReferenceNow - lastSeenMillis) : Long.MAX_VALUE;

            if (lastSeenMillis >= startOfToday && lastSeenMillis > 0L) {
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

    /**
     * Resolves the authoritative current server epoch millisecond:
     * 1. When our own device has a confirmed Firestore server clock anchor, advances it using
     *    monotonic {@code elapsedRealtime} — 100% immune to phone clock skew AND stale devices.
     * 2. Before the first clock sync finishes (or offline), uses {@code max(snapshotClock, localWallClock)}
     *    so stale hours-old documents can never masquerade as "now".
     */
    public static long resolveAuthoritativeServerNowMs(long anchoredServerMs,
                                                       long anchoredElapsedMs,
                                                       long currentElapsedMs,
                                                       long maxConfirmedServerDocMs,
                                                       long elapsedSinceSnapshotMs,
                                                       long localWallClockMs) {
        if (anchoredServerMs > 0L && anchoredElapsedMs > 0L) {
            long delta = Math.max(0L, currentElapsedMs - anchoredElapsedMs);
            return anchoredServerMs + delta;
        }
        long snapshotClock = maxConfirmedServerDocMs > 0L
                ? (maxConfirmedServerDocMs + Math.max(0L, elapsedSinceSnapshotMs))
                : 0L;
        return Math.max(snapshotClock, localWallClockMs);
    }

    public static long computeStartOfDayMillis(long referenceNowMs, @NonNull TimeZone tz) {
        Calendar cal = Calendar.getInstance(tz);
        cal.setTimeInMillis(referenceNowMs);
        cal.set(Calendar.HOUR_OF_DAY, 0);
        cal.set(Calendar.MINUTE, 0);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        return cal.getTimeInMillis();
    }

    /**
     * Pure liveness predicate used by {@link #computeStats}:
     * - Requires {@code online == true}.
     * - Pending local writes from this active device are immediately live.
     * - Confirmed docs must have a valid server {@code lastSeenAt} within {@code liveWindowMs}
     *   of the authoritative server reference clock.
     */
    public static boolean isDeviceLiveNow(boolean isOnlineFlag,
                                          boolean hasPendingWrites,
                                          long confirmedServerLastSeenMs,
                                          long serverReferenceNowMs,
                                          long liveWindowMs) {
        if (!isOnlineFlag) return false;
        if (hasPendingWrites) return true;
        if (confirmedServerLastSeenMs <= 0L || serverReferenceNowMs <= 0L) return false;
        long ageMs = serverReferenceNowMs - confirmedServerLastSeenMs;
        return ageMs >= -30_000L && ageMs <= liveWindowMs;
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
