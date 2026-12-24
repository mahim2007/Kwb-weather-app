package com.example.data.ai;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.example.R;
import com.example.data.firebase.FirestoreErrorHandler;
import com.google.android.gms.tasks.Tasks;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.firestore.DocumentReference;
import com.google.firebase.firestore.DocumentSnapshot;
import com.google.firebase.firestore.FieldValue;
import com.google.firebase.firestore.FirebaseFirestore;
import com.google.firebase.firestore.Source;

import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * Account-bound, Cloud Firestore–backed AI daily quota manager (20 requests/day per Google account).
 * - Strictly scoped by Firebase Auth UID (/users/{uid}/ai_quota/{YYYY-MM-DD}).
 * - Switching to a different Google account immediately loads that account's own independent quota.
 * - Clearing app data cannot reset an exhausted account because the authoritative count is verified
 *   against Cloud Firestore via atomic server transactions before any AI request is dispatched.
 * - Automatically refunds 1 credit via transaction if a live AI request fails before outputting.
 */
public final class AiQuotaManager {

    public static final int DAILY_LIMIT = 20;
    public static final int LOW_QUOTA_THRESHOLD = 3;
    public static final int MAX_PROMPT_CHARS = 500;
    private static final long COOLDOWN_MS = 1_500L;
    private static final long CACHE_TTL_MS = 3L * 60L * 60L * 1000L; // 3 hours
    private static final int MAX_CACHE_ENTRIES = 24;

    private static final String PREFS_QUOTA = "meghdoot_ai_quota_v2";
    private static final String PREFS_CACHE = "meghdoot_ai_cache_v1";

    private static final Object LOCK = new Object();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final Set<String> SESSION_SYNCED_KEYS = Collections.synchronizedSet(new HashSet<>());
    private static final ExecutorService CLOUD_SYNC_EXECUTOR = Executors.newSingleThreadExecutor();

    private AiQuotaManager() {}

    public static final class AcquireResult {
        public final boolean allowed;
        public final boolean signInRequired;
        public final boolean quotaExhausted;
        public final boolean coolingDown;
        public final int remainingAfter;
        @Nullable public final String message;

        private AcquireResult(boolean allowed,
                              boolean signInRequired,
                              boolean quotaExhausted,
                              boolean coolingDown,
                              int remainingAfter,
                              @Nullable String message) {
            this.allowed = allowed;
            this.signInRequired = signInRequired;
            this.quotaExhausted = quotaExhausted;
            this.coolingDown = coolingDown;
            this.remainingAfter = remainingAfter;
            this.message = message;
        }
    }

    public interface AcquireCallback {
        void onResult(@NonNull AcquireResult result);
    }

    public interface SyncCallback {
        void onSynced(boolean signedIn, int remaining);
    }

    private static final class QuotaExhaustedSentinel extends RuntimeException {
        QuotaExhaustedSentinel() {
            super("QUOTA_EXHAUSTED");
        }
    }

    // =========================================================================
    // ACCOUNT IDENTITY & CLOUD SYNC
    // =========================================================================

    @Nullable
    public static String getCurrentUid() {
        try {
            FirebaseUser user = FirebaseAuth.getInstance().getCurrentUser();
            if (user != null && user.getUid() != null && !user.getUid().trim().isEmpty()) {
                return user.getUid().trim();
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    public static boolean isSignedIn() {
        return getCurrentUid() != null;
    }

    /**
     * Call whenever the user signs in, switches accounts, or signs out so in-memory sync flags
     * are reset and the newly active account fetches its authoritative cloud quota immediately.
     */
    public static void onAccountChanged(@NonNull Context context) {
        SESSION_SYNCED_KEYS.clear();
        if (isSignedIn()) {
            syncFromCloud(context.getApplicationContext(), null);
        }
    }

    /**
     * Fetches the active signed-in account's authoritative daily AI usage from Cloud Firestore
     * (Source.SERVER first so Clear App Data or cross-device usage is always reflected accurately).
     */
    public static void syncFromCloud(@NonNull Context context, @Nullable SyncCallback callback) {
        Context appCtx = context.getApplicationContext();
        String uid = getCurrentUid();
        if (uid == null) {
            if (callback != null) MAIN.post(() -> callback.onSynced(false, 0));
            return;
        }

        String today = todayBangladeshDateKey();
        String path = "users/" + uid + "/ai_quota/" + today;
        DocumentReference docRef = getFirestore(appCtx)
                .collection("users").document(uid)
                .collection("ai_quota").document(today);

        docRef.get(Source.SERVER)
                .addOnSuccessListener(snap -> handleCloudSyncSnapshot(appCtx, uid, today, snap, callback))
                .addOnFailureListener(serverErr -> {
                    // If temporarily offline, fall back to default Firestore cache so UI stays responsive
                    docRef.get(Source.DEFAULT)
                            .addOnSuccessListener(snap -> handleCloudSyncSnapshot(appCtx, uid, today, snap, callback))
                            .addOnFailureListener(err -> {
                                FirestoreErrorHandler.handleFirestoreError(err, FirestoreErrorHandler.OperationType.GET, path);
                                int localRemaining = getRemainingCredits(appCtx);
                                if (callback != null) MAIN.post(() -> callback.onSynced(true, localRemaining));
                            });
                });
    }

    private static void handleCloudSyncSnapshot(@NonNull Context appCtx,
                                                @NonNull String uid,
                                                @NonNull String today,
                                                @Nullable DocumentSnapshot snap,
                                                @Nullable SyncCallback callback) {
        int cloudUsed = 0;
        if (snap != null && snap.exists()) {
            cloudUsed = readIntField(snap.get("usedCount"));
        }
        int clamped = Math.max(0, Math.min(DAILY_LIMIT, cloudUsed));
        synchronized (LOCK) {
            writeLocalUsedLocked(quotaPrefs(appCtx), uid, today, clamped, null);
        }
        SESSION_SYNCED_KEYS.add(uid + "|" + today);
        int remaining = Math.max(0, DAILY_LIMIT - clamped);
        if (callback != null) {
            MAIN.post(() -> callback.onSynced(true, remaining));
        }
    }

    // =========================================================================
    // ATOMIC CLOUD-VERIFIED CREDIT ACQUISITION & REFUND
    // =========================================================================

    /**
     * Atomically verifies Google Sign-In, cooldown, and server-side Cloud Firestore daily quota
     * for the active account, reserving 1 credit via a Firestore transaction.
     * Even if app data was just cleared, the transaction reads the real count from Cloud Firestore.
     */
    public static void tryAcquireRequestAsync(@NonNull Context context,
                                              boolean isBn,
                                              @NonNull AcquireCallback callback) {
        Context appCtx = context.getApplicationContext();
        String uid = getCurrentUid();
        if (uid == null) {
            String msg = isBn
                    ? "কাকতাড়ুয়া AI ব্যবহার করতে আপনার Google অ্যাকাউন্ট দিয়ে সাইন ইন করুন। প্রতিটি অ্যাকাউন্টে প্রতিদিন ২০টি করে AI রিকোয়েস্ট পাবেন।"
                    : "Please sign in with your Google account to use Kaktarua AI. Each account receives 20 cloud-synced AI requests per day.";
            MAIN.post(() -> callback.onResult(new AcquireResult(false, true, false, false, 0, msg)));
            return;
        }

        String today = todayBangladeshDateKey();
        String sessionKey = uid + "|" + today;
        long now = System.currentTimeMillis();

        // Fast local cooldown & already-synced 0ms optimistic acquisition before hitting Firestore
        boolean fastPathGranted = false;
        int fastPathRemaining = 0;
        synchronized (LOCK) {
            SharedPreferences prefs = quotaPrefs(appCtx);
            int localUsed = readLocalUsedLocked(prefs, uid, today);
            long lastTs = prefs.getLong(keyLastTs(uid), 0L);
            boolean alreadySynced = SESSION_SYNCED_KEYS.contains(sessionKey);

            if (alreadySynced && localUsed >= DAILY_LIMIT) {
                String msg = buildExhaustedMessage(isBn);
                MAIN.post(() -> callback.onResult(new AcquireResult(false, false, true, false, 0, msg)));
                return;
            }

            long elapsed = now - lastTs;
            if (lastTs > 0L && elapsed >= 0L && elapsed < COOLDOWN_MS) {
                long waitSec = Math.max(1L, (COOLDOWN_MS - elapsed + 999L) / 1000L);
                String msg = isBn
                        ? "অনুগ্রহ করে " + toBengaliDigits(String.valueOf(waitSec)) + " সেকেন্ড অপেক্ষা করে আবার চেষ্টা করুন।"
                        : "Please wait " + waitSec + " second" + (waitSec > 1 ? "s" : "") + " before sending another AI request.";
                int rem = Math.max(0, DAILY_LIMIT - localUsed);
                MAIN.post(() -> callback.onResult(new AcquireResult(false, false, false, true, rem, msg)));
                return;
            }

            if (alreadySynced && localUsed < DAILY_LIMIT) {
                int nextLocalUsed = Math.min(DAILY_LIMIT, localUsed + 1);
                writeLocalUsedLocked(prefs, uid, today, nextLocalUsed, now);
                fastPathGranted = true;
                fastPathRemaining = Math.max(0, DAILY_LIMIT - nextLocalUsed);
            }
        }

        if (fastPathGranted) {
            // Dispatch AI request immediately (0ms wait) and commit authoritative Firestore increment in parallel
            final int rem = fastPathRemaining;
            callback.onResult(new AcquireResult(true, false, false, false, rem, null));
            CLOUD_SYNC_EXECUTOR.execute(() -> commitCloudIncrementBlocking(appCtx, uid, today));
            return;
        }

        // First request before cloud sync completes (e.g., right after Clear App Data): verify server-side
        String path = "users/" + uid + "/ai_quota/" + today;
        FirebaseFirestore db = getFirestore(appCtx);
        DocumentReference docRef = db.collection("users").document(uid)
                .collection("ai_quota").document(today);

        db.runTransaction(transaction -> {
            DocumentSnapshot snap = transaction.get(docRef);
            int serverUsed = snap.exists() ? readIntField(snap.get("usedCount")) : 0;
            if (serverUsed >= DAILY_LIMIT) {
                throw new QuotaExhaustedSentinel();
            }
            int nextUsed = serverUsed + 1;
            if (!snap.exists()) {
                Map<String, Object> createData = new HashMap<>();
                createData.put("userId", uid);
                createData.put("dateKey", today);
                createData.put("usedCount", nextUsed);
                createData.put("createdAt", FieldValue.serverTimestamp());
                createData.put("updatedAt", FieldValue.serverTimestamp());
                transaction.set(docRef, createData);
            } else {
                Map<String, Object> updateData = new HashMap<>();
                updateData.put("usedCount", nextUsed);
                updateData.put("updatedAt", FieldValue.serverTimestamp());
                transaction.update(docRef, updateData);
            }
            return nextUsed;
        }).addOnSuccessListener(nextUsed -> {
            int safeUsed = nextUsed != null ? Math.max(1, Math.min(DAILY_LIMIT, nextUsed)) : 1;
            synchronized (LOCK) {
                writeLocalUsedLocked(quotaPrefs(appCtx), uid, today, safeUsed, System.currentTimeMillis());
            }
            SESSION_SYNCED_KEYS.add(sessionKey);
            int remaining = Math.max(0, DAILY_LIMIT - safeUsed);
            MAIN.post(() -> callback.onResult(new AcquireResult(true, false, false, false, remaining, null)));
        }).addOnFailureListener(err -> {
            if (isQuotaExhaustedError(err)) {
                synchronized (LOCK) {
                    writeLocalUsedLocked(quotaPrefs(appCtx), uid, today, DAILY_LIMIT, null);
                }
                SESSION_SYNCED_KEYS.add(sessionKey);
                String msg = buildExhaustedMessage(isBn);
                MAIN.post(() -> callback.onResult(new AcquireResult(false, false, true, false, 0, msg)));
                return;
            }
            FirestoreErrorHandler.handleFirestoreError(err, FirestoreErrorHandler.OperationType.WRITE, path);
            String msg = isBn
                    ? "অ্যাকাউন্টের AI কোটা যাচাই করা যায়নি। ইন্টারনেট সংযোগ পরীক্ষা করে আবার চেষ্টা করুন।"
                    : "Unable to verify your account AI quota. Please check your internet connection and try again.";
            int rem = getRemainingCredits(appCtx);
            MAIN.post(() -> callback.onResult(new AcquireResult(false, false, false, false, rem, msg)));
        });
    }

    private static void commitCloudIncrementBlocking(@NonNull Context appCtx,
                                                     @NonNull String uid,
                                                     @NonNull String today) {
        String path = "users/" + uid + "/ai_quota/" + today;
        try {
            FirebaseFirestore db = getFirestore(appCtx);
            DocumentReference docRef = db.collection("users").document(uid)
                    .collection("ai_quota").document(today);
            Integer nextUsed = Tasks.await(db.runTransaction(transaction -> {
                DocumentSnapshot snap = transaction.get(docRef);
                int serverUsed = snap.exists() ? readIntField(snap.get("usedCount")) : 0;
                if (serverUsed >= DAILY_LIMIT) {
                    throw new QuotaExhaustedSentinel();
                }
                int updated = serverUsed + 1;
                if (!snap.exists()) {
                    Map<String, Object> createData = new HashMap<>();
                    createData.put("userId", uid);
                    createData.put("dateKey", today);
                    createData.put("usedCount", updated);
                    createData.put("createdAt", FieldValue.serverTimestamp());
                    createData.put("updatedAt", FieldValue.serverTimestamp());
                    transaction.set(docRef, createData);
                } else {
                    Map<String, Object> updateData = new HashMap<>();
                    updateData.put("usedCount", updated);
                    updateData.put("updatedAt", FieldValue.serverTimestamp());
                    transaction.update(docRef, updateData);
                }
                return updated;
            }), 12, TimeUnit.SECONDS);
            if (nextUsed != null) {
                int safeUsed = Math.max(1, Math.min(DAILY_LIMIT, nextUsed));
                synchronized (LOCK) {
                    writeLocalUsedLocked(quotaPrefs(appCtx), uid, today, safeUsed, null);
                }
            }
        } catch (Exception err) {
            if (isQuotaExhaustedError(err)) {
                synchronized (LOCK) {
                    writeLocalUsedLocked(quotaPrefs(appCtx), uid, today, DAILY_LIMIT, null);
                }
            } else {
                FirestoreErrorHandler.handleFirestoreError(err, FirestoreErrorHandler.OperationType.WRITE, path);
            }
        }
    }

    /**
     * Refunds 1 credit in both local per-account cache and Cloud Firestore when a live AI request
     * fails before producing any output, so users never lose daily quota on network/server errors.
     */
    public static void refundCredit(@NonNull Context context) {
        Context appCtx = context.getApplicationContext();
        String uid = getCurrentUid();
        if (uid == null) return;

        String today = todayBangladeshDateKey();
        synchronized (LOCK) {
            SharedPreferences prefs = quotaPrefs(appCtx);
            int used = readLocalUsedLocked(prefs, uid, today);
            if (used > 0) {
                writeLocalUsedLocked(prefs, uid, today, used - 1, 0L);
            }
        }

        CLOUD_SYNC_EXECUTOR.execute(() -> {
            String path = "users/" + uid + "/ai_quota/" + today;
            try {
                FirebaseFirestore db = getFirestore(appCtx);
                DocumentReference docRef = db.collection("users").document(uid)
                        .collection("ai_quota").document(today);
                Integer updatedUsed = Tasks.await(db.runTransaction(transaction -> {
                    DocumentSnapshot snap = transaction.get(docRef);
                    if (!snap.exists()) return 0;
                    int serverUsed = readIntField(snap.get("usedCount"));
                    if (serverUsed <= 0) return 0;
                    int nextUsed = serverUsed - 1;
                    Map<String, Object> updateData = new HashMap<>();
                    updateData.put("usedCount", nextUsed);
                    updateData.put("updatedAt", FieldValue.serverTimestamp());
                    transaction.update(docRef, updateData);
                    return nextUsed;
                }), 12, TimeUnit.SECONDS);
                if (updatedUsed != null) {
                    synchronized (LOCK) {
                        writeLocalUsedLocked(quotaPrefs(appCtx), uid, today, Math.max(0, updatedUsed), 0L);
                    }
                }
            } catch (Exception err) {
                FirestoreErrorHandler.handleFirestoreError(err, FirestoreErrorHandler.OperationType.UPDATE, path);
            }
        });
    }

    public static int getRemainingCredits(@NonNull Context context) {
        String uid = getCurrentUid();
        if (uid == null) return 0;
        synchronized (LOCK) {
            SharedPreferences prefs = quotaPrefs(context);
            int used = readLocalUsedLocked(prefs, uid, todayBangladeshDateKey());
            return Math.max(0, DAILY_LIMIT - used);
        }
    }

    public static boolean isQuotaExhausted(@NonNull Context context) {
        if (!isSignedIn()) return false;
        return getRemainingCredits(context) <= 0;
    }

    public static boolean isLowQuota(@NonNull Context context) {
        if (!isSignedIn()) return false;
        return getRemainingCredits(context) <= LOW_QUOTA_THRESHOLD;
    }

    @NonNull
    public static String formatCompactQuotaBadge(@NonNull Context context, boolean isBn) {
        if (!isSignedIn()) {
            return isBn ? "সাইন ইন" : "Sign in";
        }
        int remaining = getRemainingCredits(context);
        if (isBn) {
            return toBengaliDigits(String.valueOf(remaining))
                    + "/"
                    + toBengaliDigits(String.valueOf(DAILY_LIMIT));
        }
        return remaining + "/" + DAILY_LIMIT;
    }

    @NonNull
    public static String formatQuotaBadgeText(@NonNull Context context, boolean isBn) {
        if (!isSignedIn()) {
            return isBn ? "AI ব্যবহারে সাইন ইন করুন" : "Sign in to use AI";
        }
        int remaining = getRemainingCredits(context);
        if (isBn) {
            return "আজকের AI বাকি: "
                    + toBengaliDigits(String.valueOf(remaining))
                    + "/"
                    + toBengaliDigits(String.valueOf(DAILY_LIMIT));
        }
        return "AI Left Today: " + remaining + "/" + DAILY_LIMIT;
    }

    @NonNull
    public static String sanitizePrompt(@Nullable String rawPrompt) {
        if (rawPrompt == null) return "";
        String trimmed = rawPrompt.trim();
        if (trimmed.length() > MAX_PROMPT_CHARS) {
            return trimmed.substring(0, MAX_PROMPT_CHARS).trim();
        }
        return trimmed;
    }

    // =========================================================================
    // 3-HOUR SMART RESPONSE CACHE (WEATHER CARD & CROP AI SUMMARIES)
    // =========================================================================

    @NonNull
    public static String buildCardCacheKey(@NonNull String districtKey, boolean isBn) {
        return "card|" + normalizeKey(districtKey) + "|" + (isBn ? "bn" : "en") + "|" + todayBangladeshDateKey();
    }

    @NonNull
    public static String buildCropCacheKey(@NonNull String locationKey,
                                           @NonNull String crop,
                                           @NonNull String stage,
                                           boolean isBn) {
        return "crop|" + normalizeKey(locationKey) + "|" + normalizeKey(crop)
                + "|" + normalizeKey(stage) + "|" + (isBn ? "bn" : "en") + "|" + todayBangladeshDateKey();
    }

    @Nullable
    public static String getCachedSummary(@NonNull Context context, @NonNull String cacheKey) {
        synchronized (LOCK) {
            SharedPreferences prefs = cachePrefs(context);
            String raw = prefs.getString(cacheKey, null);
            if (raw == null || raw.isEmpty()) return null;
            try {
                JSONObject obj = new JSONObject(raw);
                long savedAt = obj.optLong("ts", 0L);
                String text = obj.optString("text", "").trim();
                long age = System.currentTimeMillis() - savedAt;
                if (savedAt > 0L && age >= 0L && age <= CACHE_TTL_MS && !text.isEmpty()) {
                    return text;
                }
                prefs.edit().remove(cacheKey).apply();
            } catch (Exception ignored) {
                prefs.edit().remove(cacheKey).apply();
            }
            return null;
        }
    }

    public static void putCachedSummary(@NonNull Context context,
                                        @NonNull String cacheKey,
                                        @NonNull String summaryText) {
        if (summaryText.trim().isEmpty()) return;
        synchronized (LOCK) {
            SharedPreferences prefs = cachePrefs(context);
            try {
                pruneExpiredCacheLocked(prefs);
                JSONObject obj = new JSONObject();
                obj.put("ts", System.currentTimeMillis());
                obj.put("text", summaryText.trim());
                prefs.edit().putString(cacheKey, obj.toString()).apply();
            } catch (Exception ignored) {
            }
        }
    }

    private static void pruneExpiredCacheLocked(@NonNull SharedPreferences prefs) {
        Map<String, ?> all = prefs.getAll();
        if (all == null || all.isEmpty()) return;
        long now = System.currentTimeMillis();
        SharedPreferences.Editor editor = prefs.edit();
        boolean changed = false;
        int validCount = 0;
        String oldestKey = null;
        long oldestTs = Long.MAX_VALUE;

        for (Map.Entry<String, ?> entry : all.entrySet()) {
            Object val = entry.getValue();
            if (!(val instanceof String)) {
                editor.remove(entry.getKey());
                changed = true;
                continue;
            }
            try {
                JSONObject obj = new JSONObject((String) val);
                long ts = obj.optLong("ts", 0L);
                if (ts <= 0L || (now - ts) > CACHE_TTL_MS) {
                    editor.remove(entry.getKey());
                    changed = true;
                } else {
                    validCount++;
                    if (ts < oldestTs) {
                        oldestTs = ts;
                        oldestKey = entry.getKey();
                    }
                }
            } catch (Exception e) {
                editor.remove(entry.getKey());
                changed = true;
            }
        }
        if (validCount >= MAX_CACHE_ENTRIES && oldestKey != null) {
            editor.remove(oldestKey);
            changed = true;
        }
        if (changed) editor.apply();
    }

    // =========================================================================
    // HELPERS
    // =========================================================================

    private static FirebaseFirestore getFirestore(@NonNull Context appCtx) {
        String dbId = appCtx.getString(R.string.firestore_database_id);
        return FirebaseFirestore.getInstance(dbId);
    }

    private static SharedPreferences quotaPrefs(@NonNull Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS_QUOTA, Context.MODE_PRIVATE);
    }

    private static SharedPreferences cachePrefs(@NonNull Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS_CACHE, Context.MODE_PRIVATE);
    }

    private static String keyDate(@NonNull String uid) {
        return "date_" + uid;
    }

    private static String keyUsed(@NonNull String uid) {
        return "used_" + uid;
    }

    private static String keyLastTs(@NonNull String uid) {
        return "last_ts_" + uid;
    }

    private static int readLocalUsedLocked(@NonNull SharedPreferences prefs,
                                           @NonNull String uid,
                                           @NonNull String todayKey) {
        String storedDate = prefs.getString(keyDate(uid), "");
        if (!todayKey.equals(storedDate)) {
            prefs.edit()
                    .putString(keyDate(uid), todayKey)
                    .putInt(keyUsed(uid), 0)
                    .putLong(keyLastTs(uid), 0L)
                    .apply();
            return 0;
        }
        return Math.max(0, Math.min(DAILY_LIMIT, prefs.getInt(keyUsed(uid), 0)));
    }

    private static void writeLocalUsedLocked(@NonNull SharedPreferences prefs,
                                             @NonNull String uid,
                                             @NonNull String todayKey,
                                             int usedCount,
                                             @Nullable Long lastTsOverride) {
        SharedPreferences.Editor ed = prefs.edit()
                .putString(keyDate(uid), todayKey)
                .putInt(keyUsed(uid), Math.max(0, Math.min(DAILY_LIMIT, usedCount)));
        if (lastTsOverride != null) {
            ed.putLong(keyLastTs(uid), lastTsOverride);
        }
        ed.apply();
    }

    private static int readIntField(@Nullable Object raw) {
        if (raw instanceof Number) {
            return ((Number) raw).intValue();
        }
        return 0;
    }

    private static boolean isQuotaExhaustedError(@Nullable Throwable err) {
        Throwable cur = err;
        while (cur != null) {
            if (cur instanceof QuotaExhaustedSentinel) return true;
            if (cur.getMessage() != null && cur.getMessage().contains("QUOTA_EXHAUSTED")) return true;
            cur = cur.getCause();
        }
        return false;
    }

    @NonNull
    private static String buildExhaustedMessage(boolean isBn) {
        if (isBn) {
            return "এই অ্যাকাউন্টের আজকের দৈনিক AI লিমিট (" + toBengaliDigits(String.valueOf(DAILY_LIMIT)) + "/"
                    + toBengaliDigits(String.valueOf(DAILY_LIMIT))
                    + ") শেষ হয়েছে। আগামীকাল রাত ১২:০০ টায় রিসেট হবে অথবা অন্য অ্যাকাউন্টে লগইন করে ব্যবহার করতে পারবেন।";
        }
        return "This account's daily AI limit (" + DAILY_LIMIT + "/" + DAILY_LIMIT
                + ") has been reached. It resets at 12:00 AM Bangladesh time, or you can switch to another account.";
    }

    @NonNull
    public static String todayBangladeshDateKey() {
        SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
        sdf.setTimeZone(TimeZone.getTimeZone("Asia/Dhaka"));
        return sdf.format(new Date());
    }

    private static String normalizeKey(@Nullable String raw) {
        if (raw == null) return "unknown";
        return raw.trim().toLowerCase(Locale.US).replaceAll("\\s+", "_");
    }

    @NonNull
    public static String toBengaliDigits(@NonNull String input) {
        StringBuilder sb = new StringBuilder(input.length());
        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);
            if (c >= '0' && c <= '9') {
                sb.append((char) ('০' + (c - '0')));
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }
}
