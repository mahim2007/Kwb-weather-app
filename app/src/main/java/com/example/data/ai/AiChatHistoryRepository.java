package com.example.data.ai;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.example.R;
import com.example.data.firebase.FirestoreErrorHandler;
import com.example.data.local.AiChatMessageEntity;
import com.example.data.local.AiChatSessionEntity;
import com.example.data.local.MeghdootDao;
import com.example.data.local.MeghdootDatabase;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.firestore.CollectionReference;
import com.google.firebase.firestore.DocumentReference;
import com.google.firebase.firestore.DocumentSnapshot;
import com.google.firebase.firestore.FieldValue;
import com.google.firebase.firestore.FirebaseFirestore;
import com.google.firebase.firestore.Query;
import com.google.firebase.firestore.QuerySnapshot;
import com.google.firebase.firestore.WriteBatch;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Offline-first Room + Cloud Firestore repository for Kaktarua AI chat history.
 * - Instant local reads/writes via Room (with Sky Scan thumbnails stored on device).
 * - Automatic per-account cloud backup & restore under /users/{uid}/ai_chats/{sessionId}
 *   using FirebaseFirestore.getInstance(R.string.firestore_database_id), so signed-in users
 *   keep their chat history even after uninstalling the app or logging out and back in.
 */
public class AiChatHistoryRepository {

    private static final String SYNC_PREFS = "kaktarua_ai_chat_sync_prefs";
    private static final String KEY_LAST_UID = "last_synced_uid";
    private static final int CLOUD_SYNC_LIMIT = 30;
    private static final int MAX_CLOUD_MESSAGES = 80;
    private static final int MAX_CLOUD_JSON_CHARS = 115_000;

    public interface Callback<T> {
        void onResult(T result);
    }

    public static class LoadedMessage {
        public final boolean fromUser;
        public final String text;
        @Nullable public final Bitmap image;
        public final long timestampMillis;

        public LoadedMessage(boolean fromUser, String text, @Nullable Bitmap image, long timestampMillis) {
            this.fromUser = fromUser;
            this.text = text;
            this.image = image;
            this.timestampMillis = timestampMillis;
        }
    }

    public static class LoadedSession {
        @Nullable public final AiChatSessionEntity session;
        public final List<LoadedMessage> messages;

        public LoadedSession(@Nullable AiChatSessionEntity session, List<LoadedMessage> messages) {
            this.session = session;
            this.messages = messages;
        }
    }

    private final Context appContext;
    private final MeghdootDao dao;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    public AiChatHistoryRepository(@NonNull Context context) {
        this.appContext = context.getApplicationContext();
        this.dao = MeghdootDatabase.getInstance(appContext).dao();
    }

    @Nullable
    private static String getSignedInUid() {
        try {
            FirebaseUser user = FirebaseAuth.getInstance().getCurrentUser();
            if (user != null && user.getUid() != null && !user.getUid().trim().isEmpty()) {
                return user.getUid().trim();
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    @Nullable
    private CollectionReference getUserChatsCollection(@NonNull String uid) {
        try {
            String dbId = appContext.getString(R.string.firestore_database_id);
            FirebaseFirestore db = FirebaseFirestore.getInstance(dbId);
            return db.collection("users").document(uid).collection("ai_chats");
        } catch (Exception ignored) {
            return null;
        }
    }

    @NonNull
    private static String buildCloudDocId(long createdAtMillis) {
        long safe = createdAtMillis > 0L ? createdAtMillis : System.currentTimeMillis();
        return "chat_" + safe;
    }

    public void saveExchange(long currentSessionId,
                             @Nullable String locationName,
                             @NonNull String userPrompt,
                             @Nullable Bitmap userImage,
                             @NonNull String aiResponse,
                             @Nullable Callback<Long> onSessionSaved) {
        MeghdootDatabase.DB_EXECUTOR.execute(() -> {
            long now = System.currentTimeMillis();
            long sessionId = currentSessionId;
            AiChatSessionEntity session = sessionId > 0 ? dao.getChatSessionByIdSync(sessionId) : null;

            String cleanPreview = makeSnippet(aiResponse, 96);
            String loc = (locationName != null && !locationName.trim().isEmpty()) ? locationName.trim() : "";

            if (session == null) {
                session = new AiChatSessionEntity();
                session.title = makeSnippet(userPrompt, 58);
                session.preview = cleanPreview;
                session.locationName = loc;
                session.messageCount = 2;
                session.createdAtMillis = now;
                session.updatedAtMillis = now;
                sessionId = dao.insertChatSession(session);
                session.id = sessionId;
            } else {
                session.preview = cleanPreview;
                if (!loc.isEmpty()) {
                    session.locationName = loc;
                }
                session.messageCount = session.messageCount + 2;
                session.updatedAtMillis = now;
                dao.updateChatSession(session);
            }

            String savedImagePath = userImage != null ? persistImageThumbnail(userImage, now) : null;

            AiChatMessageEntity userEntity = new AiChatMessageEntity();
            userEntity.sessionId = sessionId;
            userEntity.fromUser = true;
            userEntity.text = userPrompt;
            userEntity.imagePath = savedImagePath;
            userEntity.timestampMillis = now;
            dao.insertChatMessage(userEntity);

            AiChatMessageEntity aiEntity = new AiChatMessageEntity();
            aiEntity.sessionId = sessionId;
            aiEntity.fromUser = false;
            aiEntity.text = aiResponse;
            aiEntity.imagePath = null;
            aiEntity.timestampMillis = now + 1;
            dao.insertChatMessage(aiEntity);

            // Mirror session to Cloud Firestore for the currently signed-in account
            List<AiChatMessageEntity> allMsgs = dao.getMessagesForSessionSync(sessionId);
            uploadSessionToCloud(session, allMsgs);

            final long finalSessionId = sessionId;
            if (onSessionSaved != null) {
                mainHandler.post(() -> onSessionSaved.onResult(finalSessionId));
            }
        });
    }

    /**
     * Pulls the signed-in user's saved AI conversations from Cloud Firestore and merges them into
     * local Room storage (and uploads any older unsynced local chats from the same account).
     * Callback receives true if local sessions were updated or restored from cloud.
     */
    public void syncFromCloudAsync(@Nullable Callback<Boolean> onComplete) {
        String uid = getSignedInUid();
        if (uid == null) {
            if (onComplete != null) mainHandler.post(() -> onComplete.onResult(false));
            return;
        }
        CollectionReference col = getUserChatsCollection(uid);
        if (col == null) {
            if (onComplete != null) mainHandler.post(() -> onComplete.onResult(false));
            return;
        }

        SharedPreferences syncPrefs = appContext.getSharedPreferences(SYNC_PREFS, Context.MODE_PRIVATE);
        String previousUid = syncPrefs.getString(KEY_LAST_UID, "");
        boolean accountSwitched = !previousUid.isEmpty() && !previousUid.equals(uid);

        String path = "users/" + uid + "/ai_chats";
        col.orderBy("updatedAtMillis", Query.Direction.DESCENDING)
                .limit(CLOUD_SYNC_LIMIT)
                .get()
                .addOnSuccessListener(snapshot -> MeghdootDatabase.DB_EXECUTOR.execute(() -> {
                    boolean changed = mergeCloudSnapshotBlocking(uid, accountSwitched, snapshot);
                    syncPrefs.edit().putString(KEY_LAST_UID, uid).apply();
                    if (onComplete != null) {
                        mainHandler.post(() -> onComplete.onResult(changed));
                    }
                }))
                .addOnFailureListener(err -> {
                    FirestoreErrorHandler.handleFirestoreError(err, FirestoreErrorHandler.OperationType.LIST, path);
                    if (onComplete != null) {
                        mainHandler.post(() -> onComplete.onResult(false));
                    }
                });
    }

    /**
     * Clears ONLY the device-local Room chat cache (used when signing out so another Google account
     * never sees the previous user's local conversations). Cloud Firestore history remains intact!
     */
    public static void clearLocalCacheOnSignOut(@NonNull Context context) {
        Context appCtx = context.getApplicationContext();
        MeghdootDatabase.DB_EXECUTOR.execute(() -> {
            try {
                MeghdootDao localDao = MeghdootDatabase.getInstance(appCtx).dao();
                List<String> paths = localDao.getAllChatImagePathsSync();
                if (paths != null) {
                    for (String p : paths) {
                        if (p == null || p.isEmpty()) continue;
                        try {
                            File f = new File(p);
                            if (f.exists()) {
                                //noinspection ResultOfMethodCallIgnored
                                f.delete();
                            }
                        } catch (Exception ignored) {
                        }
                    }
                }
                localDao.deleteAllChatSessions();
                appCtx.getSharedPreferences(SYNC_PREFS, Context.MODE_PRIVATE)
                        .edit()
                        .remove(KEY_LAST_UID)
                        .apply();
            } catch (Exception ignored) {
            }
        });
    }

    public void loadAllSessions(@NonNull Callback<List<AiChatSessionEntity>> callback) {
        MeghdootDatabase.DB_EXECUTOR.execute(() -> {
            List<AiChatSessionEntity> sessions = dao.getAllChatSessionsSync();
            mainHandler.post(() -> callback.onResult(sessions != null ? sessions : new ArrayList<>()));
        });
    }

    public void loadLatestSession(@NonNull Callback<LoadedSession> callback) {
        MeghdootDatabase.DB_EXECUTOR.execute(() -> {
            AiChatSessionEntity latest = dao.getLatestChatSessionSync();
            if (latest == null) {
                mainHandler.post(() -> callback.onResult(new LoadedSession(null, new ArrayList<>())));
                return;
            }
            List<LoadedMessage> loaded = loadMessagesForSessionBlocking(latest.id);
            mainHandler.post(() -> callback.onResult(new LoadedSession(latest, loaded)));
        });
    }

    public void loadSessionById(long sessionId, @NonNull Callback<LoadedSession> callback) {
        MeghdootDatabase.DB_EXECUTOR.execute(() -> {
            AiChatSessionEntity session = dao.getChatSessionByIdSync(sessionId);
            if (session == null) {
                mainHandler.post(() -> callback.onResult(new LoadedSession(null, new ArrayList<>())));
                return;
            }
            List<LoadedMessage> loaded = loadMessagesForSessionBlocking(sessionId);
            mainHandler.post(() -> callback.onResult(new LoadedSession(session, loaded)));
        });
    }

    public void deleteSession(long sessionId, @Nullable Runnable onDone) {
        MeghdootDatabase.DB_EXECUTOR.execute(() -> {
            AiChatSessionEntity existing = dao.getChatSessionByIdSync(sessionId);
            List<String> paths = dao.getImagePathsForSessionSync(sessionId);
            deleteFilesQuietly(paths);
            dao.deleteChatSessionById(sessionId);

            if (existing != null && existing.createdAtMillis > 0L) {
                deleteCloudSession(existing.createdAtMillis);
            }

            if (onDone != null) {
                mainHandler.post(onDone);
            }
        });
    }

    public void clearAllSessions(@Nullable Runnable onDone) {
        MeghdootDatabase.DB_EXECUTOR.execute(() -> {
            List<String> paths = dao.getAllChatImagePathsSync();
            deleteFilesQuietly(paths);
            dao.deleteAllChatSessions();
            deleteAllCloudSessions();
            if (onDone != null) {
                mainHandler.post(onDone);
            }
        });
    }

    // =========================================================================
    // CLOUD FIRESTORE SYNC HELPERS
    // =========================================================================

    private boolean mergeCloudSnapshotBlocking(@NonNull String uid,
                                               boolean accountSwitched,
                                               @Nullable QuerySnapshot snapshot) {
        boolean changed = false;
        if (accountSwitched) {
            List<String> oldPaths = dao.getAllChatImagePathsSync();
            deleteFilesQuietly(oldPaths);
            dao.deleteAllChatSessions();
            changed = true;
        }

        Set<Long> cloudCreatedKeys = new HashSet<>();
        if (snapshot != null && !snapshot.isEmpty()) {
            for (DocumentSnapshot doc : snapshot.getDocuments()) {
                Long createdMsObj = doc.getLong("createdAtMillis");
                Long updatedMsObj = doc.getLong("updatedAtMillis");
                String messagesJson = doc.getString("messagesJson");
                if (createdMsObj == null || createdMsObj <= 0L || messagesJson == null || messagesJson.isEmpty()) {
                    continue;
                }
                long createdMs = createdMsObj;
                long updatedMs = (updatedMsObj != null && updatedMsObj > 0L) ? updatedMsObj : createdMs;
                cloudCreatedKeys.add(createdMs);

                List<AiChatMessageEntity> parsedMsgs = deserializeMessages(messagesJson);
                if (parsedMsgs.isEmpty()) continue;

                String title = safeString(doc.getString("title"), 160);
                String preview = safeString(doc.getString("preview"), 240);
                String loc = safeString(doc.getString("locationName"), 120);
                Long countObj = doc.getLong("messageCount");
                int msgCount = countObj != null && countObj > 0 ? countObj.intValue() : parsedMsgs.size();

                AiChatSessionEntity local = dao.getChatSessionByCreatedAtSync(createdMs);
                if (local == null) {
                    AiChatSessionEntity inserted = new AiChatSessionEntity();
                    inserted.title = title;
                    inserted.preview = preview;
                    inserted.locationName = loc;
                    inserted.messageCount = msgCount;
                    inserted.createdAtMillis = createdMs;
                    inserted.updatedAtMillis = updatedMs;
                    long newId = dao.insertChatSession(inserted);
                    for (AiChatMessageEntity m : parsedMsgs) {
                        m.sessionId = newId;
                        dao.insertChatMessage(m);
                    }
                    changed = true;
                } else {
                    List<AiChatMessageEntity> localMsgs = dao.getMessagesForSessionSync(local.id);
                    int localCount = localMsgs != null ? localMsgs.size() : 0;
                    if (updatedMs > local.updatedAtMillis || parsedMsgs.size() > localCount) {
                        // Preserve any local Sky Scan image thumbnails matched by timestamp
                        Map<Long, String> existingThumbMap = new HashMap<>();
                        if (localMsgs != null) {
                            for (AiChatMessageEntity lm : localMsgs) {
                                if (lm.imagePath != null && !lm.imagePath.isEmpty()) {
                                    existingThumbMap.put(lm.timestampMillis, lm.imagePath);
                                }
                            }
                        }
                        local.title = title;
                        local.preview = preview;
                        local.locationName = loc;
                        local.messageCount = msgCount;
                        local.updatedAtMillis = updatedMs;
                        dao.updateChatSession(local);
                        dao.deleteMessagesForSession(local.id);
                        for (AiChatMessageEntity m : parsedMsgs) {
                            m.sessionId = local.id;
                            m.imagePath = existingThumbMap.get(m.timestampMillis);
                            dao.insertChatMessage(m);
                        }
                        changed = true;
                    }
                }
            }
        }

        // Backfill any existing local-only sessions (e.g., created offline or before cloud sync update)
        if (!accountSwitched) {
            List<AiChatSessionEntity> localAll = dao.getAllChatSessionsSync();
            if (localAll != null) {
                int pushed = 0;
                for (AiChatSessionEntity local : localAll) {
                    if (pushed >= CLOUD_SYNC_LIMIT) break;
                    if (local.createdAtMillis > 0L && !cloudCreatedKeys.contains(local.createdAtMillis)) {
                        List<AiChatMessageEntity> msgs = dao.getMessagesForSessionSync(local.id);
                        if (msgs != null && !msgs.isEmpty()) {
                            uploadSessionToCloud(local, msgs);
                            pushed++;
                        }
                    }
                }
            }
        }

        return changed;
    }

    private void uploadSessionToCloud(@NonNull AiChatSessionEntity session,
                                      @Nullable List<AiChatMessageEntity> messages) {
        String uid = getSignedInUid();
        if (uid == null || messages == null || messages.isEmpty()) return;
        CollectionReference col = getUserChatsCollection(uid);
        if (col == null) return;

        long createdMs = session.createdAtMillis > 0L ? session.createdAtMillis : System.currentTimeMillis();
        long updatedMs = session.updatedAtMillis > 0L ? session.updatedAtMillis : createdMs;
        String docId = buildCloudDocId(createdMs);
        String path = "users/" + uid + "/ai_chats/" + docId;
        String messagesJson = serializeMessages(messages);
        int safeCount = Math.max(0, Math.min(200, Math.max(session.messageCount, messages.size())));

        String safeTitle = safeString(session.title, 150);
        String safePreview = safeString(session.preview, 220);
        String safeLoc = safeString(session.locationName, 110);

        DocumentReference docRef = col.document(docId);
        docRef.get().addOnSuccessListener(snap -> {
            if (snap != null && snap.exists()) {
                Map<String, Object> updateData = new HashMap<>();
                updateData.put("title", safeTitle);
                updateData.put("preview", safePreview);
                updateData.put("locationName", safeLoc);
                updateData.put("messageCount", safeCount);
                updateData.put("messagesJson", messagesJson);
                updateData.put("updatedAtMillis", updatedMs);
                updateData.put("updatedAt", FieldValue.serverTimestamp());
                docRef.update(updateData).addOnFailureListener(e ->
                        FirestoreErrorHandler.handleFirestoreError(e, FirestoreErrorHandler.OperationType.UPDATE, path));
            } else {
                Map<String, Object> createData = new HashMap<>();
                createData.put("userId", uid);
                createData.put("title", safeTitle);
                createData.put("preview", safePreview);
                createData.put("locationName", safeLoc);
                createData.put("messageCount", safeCount);
                createData.put("messagesJson", messagesJson);
                createData.put("createdAtMillis", createdMs);
                createData.put("updatedAtMillis", updatedMs);
                createData.put("createdAt", FieldValue.serverTimestamp());
                createData.put("updatedAt", FieldValue.serverTimestamp());
                docRef.set(createData).addOnFailureListener(e ->
                        FirestoreErrorHandler.handleFirestoreError(e, FirestoreErrorHandler.OperationType.CREATE, path));
            }
        }).addOnFailureListener(e ->
                FirestoreErrorHandler.handleFirestoreError(e, FirestoreErrorHandler.OperationType.GET, path));
    }

    private void deleteCloudSession(long createdAtMillis) {
        String uid = getSignedInUid();
        if (uid == null) return;
        CollectionReference col = getUserChatsCollection(uid);
        if (col == null) return;
        String docId = buildCloudDocId(createdAtMillis);
        String path = "users/" + uid + "/ai_chats/" + docId;
        col.document(docId).delete().addOnFailureListener(e ->
                FirestoreErrorHandler.handleFirestoreError(e, FirestoreErrorHandler.OperationType.DELETE, path));
    }

    private void deleteAllCloudSessions() {
        String uid = getSignedInUid();
        if (uid == null) return;
        CollectionReference col = getUserChatsCollection(uid);
        if (col == null) return;
        String path = "users/" + uid + "/ai_chats";
        col.limit(100).get().addOnSuccessListener(snapshot -> {
            if (snapshot == null || snapshot.isEmpty()) return;
            try {
                String dbId = appContext.getString(R.string.firestore_database_id);
                FirebaseFirestore db = FirebaseFirestore.getInstance(dbId);
                WriteBatch batch = db.batch();
                for (DocumentSnapshot doc : snapshot.getDocuments()) {
                    batch.delete(doc.getReference());
                }
                batch.commit().addOnFailureListener(e ->
                        FirestoreErrorHandler.handleFirestoreError(e, FirestoreErrorHandler.OperationType.DELETE, path));
            } catch (Exception ignored) {
            }
        }).addOnFailureListener(e ->
                FirestoreErrorHandler.handleFirestoreError(e, FirestoreErrorHandler.OperationType.LIST, path));
    }

    @NonNull
    private static String serializeMessages(@NonNull List<AiChatMessageEntity> messages) {
        int start = Math.max(0, messages.size() - MAX_CLOUD_MESSAGES);
        JSONArray arr = new JSONArray();
        int runningChars = 2;
        for (int i = start; i < messages.size(); i++) {
            AiChatMessageEntity m = messages.get(i);
            String txt = m.text != null ? m.text : "";
            if (txt.length() > 4000) {
                txt = txt.substring(0, 4000);
            }
            if (runningChars + txt.length() + 48 > MAX_CLOUD_JSON_CHARS) {
                break;
            }
            try {
                JSONObject obj = new JSONObject();
                obj.put("u", m.fromUser);
                obj.put("t", txt);
                obj.put("ts", m.timestampMillis > 0L ? m.timestampMillis : System.currentTimeMillis());
                arr.put(obj);
                runningChars += txt.length() + 48;
            } catch (Exception ignored) {
            }
        }
        return arr.toString();
    }

    @NonNull
    private static List<AiChatMessageEntity> deserializeMessages(@NonNull String json) {
        List<AiChatMessageEntity> list = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(json);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject obj = arr.optJSONObject(i);
                if (obj == null) continue;
                AiChatMessageEntity m = new AiChatMessageEntity();
                m.fromUser = obj.optBoolean("u", false);
                m.text = obj.optString("t", "");
                m.timestampMillis = obj.optLong("ts", System.currentTimeMillis());
                m.imagePath = null;
                list.add(m);
            }
        } catch (Exception ignored) {
        }
        return list;
    }

    // =========================================================================
    // LOCAL HELPERS
    // =========================================================================

    private List<LoadedMessage> loadMessagesForSessionBlocking(long sessionId) {
        List<AiChatMessageEntity> entities = dao.getMessagesForSessionSync(sessionId);
        List<LoadedMessage> out = new ArrayList<>();
        if (entities == null) return out;
        for (AiChatMessageEntity e : entities) {
            Bitmap bmp = null;
            if (e.imagePath != null && !e.imagePath.isEmpty()) {
                File f = new File(e.imagePath);
                if (f.exists()) {
                    bmp = BitmapFactory.decodeFile(f.getAbsolutePath());
                }
            }
            out.add(new LoadedMessage(e.fromUser, e.text != null ? e.text : "", bmp, e.timestampMillis));
        }
        return out;
    }

    @Nullable
    private String persistImageThumbnail(@NonNull Bitmap src, long stamp) {
        try {
            File dir = new File(appContext.getFilesDir(), "ai_chat_images");
            if (!dir.exists() && !dir.mkdirs()) {
                return null;
            }
            int w = src.getWidth();
            int h = src.getHeight();
            Bitmap toSave = src;
            if (w > 640 || h > 640) {
                float scale = 640f / Math.max(w, h);
                toSave = Bitmap.createScaledBitmap(src,
                        Math.max(1, Math.round(w * scale)),
                        Math.max(1, Math.round(h * scale)), true);
            }
            File outFile = new File(dir, "sky_" + stamp + ".jpg");
            try (FileOutputStream fos = new FileOutputStream(outFile)) {
                toSave.compress(Bitmap.CompressFormat.JPEG, 78, fos);
            }
            return outFile.getAbsolutePath();
        } catch (Exception ignored) {
            return null;
        }
    }

    private void deleteFilesQuietly(@Nullable List<String> paths) {
        if (paths == null) return;
        for (String p : paths) {
            if (p == null || p.isEmpty()) continue;
            try {
                File f = new File(p);
                if (f.exists()) {
                    //noinspection ResultOfMethodCallIgnored
                    f.delete();
                }
            } catch (Exception ignored) {
            }
        }
    }

    @NonNull
    private static String safeString(@Nullable String raw, int maxLen) {
        if (raw == null) return "";
        String t = raw.trim();
        if (t.length() <= maxLen) return t;
        return t.substring(0, maxLen).trim();
    }

    private static String makeSnippet(@Nullable String raw, int maxChars) {
        if (raw == null) return "";
        String cleaned = raw
                .replace("**", "")
                .replace("__", "")
                .replace("###", "")
                .replace("##", "")
                .replace("#", "")
                .replace("*", "")
                .replace("`", "")
                .replaceAll("\\s+", " ")
                .trim();
        if (cleaned.length() <= maxChars) return cleaned;
        return cleaned.substring(0, maxChars - 1).trim() + "…";
    }
}
