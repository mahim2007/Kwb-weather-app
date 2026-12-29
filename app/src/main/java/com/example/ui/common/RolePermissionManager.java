package com.example.ui.common;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.example.R;
import com.example.data.firebase.FirestoreErrorHandler;
import com.example.data.firebase.FirestoreRepository;
import com.example.data.prefs.PreferencesManager;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.firestore.DocumentReference;
import com.google.firebase.firestore.DocumentSnapshot;
import com.google.firebase.firestore.FieldValue;
import com.google.firebase.firestore.FirebaseFirestore;
import com.google.firebase.firestore.ListenerRegistration;

import org.json.JSONObject;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArraySet;

/**
 * Dynamic Role Capability Matrix controlled exclusively by SUPER_ADMIN via Firestore
 * (/app_config/role_permissions).
 * Controls switchable permissions for ADMIN, METEOROLOGIST, WEATHER_OBSERVER, and USER.
 * SUPER_ADMIN unconditionally retains every permission.
 */
public final class RolePermissionManager {

    public static final String ROLE_SUPER_ADMIN = "SUPER_ADMIN";
    public static final String ROLE_ADMIN = "ADMIN";
    public static final String ROLE_METEOROLOGIST = "METEOROLOGIST";
    public static final String ROLE_OBSERVER = "WEATHER_OBSERVER";
    public static final String ROLE_USER = "USER";

    public static final String[] CONFIGURABLE_ROLES = {
            ROLE_ADMIN,
            ROLE_METEOROLOGIST,
            ROLE_OBSERVER,
            ROLE_USER
    };

    // Granular Switchable Permission Keys (1:1 parity with firestore.rules)
    public static final String PERM_ACCESS_ADMIN_PANEL = "accessAdminPanel";
    public static final String PERM_VIEW_LIVE_STATS = "viewLiveStats";
    public static final String PERM_MANAGE_LIVE_CONTROL = "manageLiveControl";
    public static final String PERM_MANAGE_APP_UPDATES = "manageAppUpdates";
    public static final String PERM_MANAGE_FORECASTS = "manageForecasts";
    public static final String PERM_MANAGE_ALERTS = "manageAlerts";
    public static final String PERM_MODERATE_COMMUNITY = "moderateCommunity";
    public static final String PERM_VIEW_AUDIT_LOGS = "viewAuditLogs";
    public static final String PERM_MANAGE_API_CONFIG = "manageApiConfig";
    public static final String PERM_SUBMIT_COMMUNITY = "submitCommunityReport";
    public static final String PERM_USE_AI_ASSISTANT = "useAiAssistant";

    public static final String[] ALL_PERMISSIONS = {
            PERM_ACCESS_ADMIN_PANEL,
            PERM_VIEW_LIVE_STATS,
            PERM_MANAGE_LIVE_CONTROL,
            PERM_MANAGE_APP_UPDATES,
            PERM_MANAGE_FORECASTS,
            PERM_MANAGE_ALERTS,
            PERM_MODERATE_COMMUNITY,
            PERM_VIEW_AUDIT_LOGS,
            PERM_MANAGE_API_CONFIG,
            PERM_SUBMIT_COMMUNITY,
            PERM_USE_AI_ASSISTANT
    };

    public interface Listener {
        void onPermissionsUpdated();
    }

    private static final String DOC_PATH = "app_config/role_permissions";
    private static final Set<Listener> listeners = new CopyOnWriteArraySet<>();
    private static volatile Map<String, Map<String, Boolean>> cachedMatrix = null;
    private static volatile Map<String, Boolean> cachedUserCustomPerms = null;
    private static volatile String observedUserKey = "";
    private static ListenerRegistration activeRegistration;
    private static ListenerRegistration activeUserRoleRegistration;

    private RolePermissionManager() {}

    public static void addListener(@NonNull Listener listener) {
        listeners.add(listener);
    }

    public static void removeListener(@NonNull Listener listener) {
        listeners.remove(listener);
    }

    public static void startObserving(@NonNull Context context) {
        Context appCtx = context.getApplicationContext();
        ensureLoadedFromPrefs(appCtx);

        FirebaseUser user = FirebaseAuth.getInstance().getCurrentUser();
        if (user == null || user.getUid() == null || user.getUid().trim().isEmpty()) {
            return;
        }
        String dbId = appCtx.getString(R.string.firestore_database_id);
        FirebaseFirestore db = FirebaseFirestore.getInstance(dbId);

        if (activeRegistration == null) {
            activeRegistration = db.collection("app_config").document("role_permissions")
                    .addSnapshotListener((snap, err) -> {
                        if (err != null) {
                            FirestoreErrorHandler.handleFirestoreError(
                                    err, FirestoreErrorHandler.OperationType.GET, DOC_PATH);
                            return;
                        }
                        if (snap != null && snap.exists()) {
                            Map<String, Map<String, Boolean>> parsed = parseFromSnapshot(snap);
                            cachedMatrix = parsed;
                            saveCacheToPrefs(appCtx, parsed);
                            notifyListeners();
                        }
                    });
        }

        // Also observe the signed-in user's own /admin_roles/{verifiedEmail} doc for Facebook-style per-user overrides
        String userKey = resolveSelfRoleDocKey(user);
        if (!userKey.isEmpty() && (!userKey.equals(observedUserKey) || activeUserRoleRegistration == null)) {
            if (activeUserRoleRegistration != null) {
                activeUserRoleRegistration.remove();
                activeUserRoleRegistration = null;
            }
            observedUserKey = userKey;
            cachedUserCustomPerms = null;
            final String selfPath = "admin_roles/" + userKey;
            activeUserRoleRegistration = db.collection("admin_roles").document(userKey)
                    .addSnapshotListener((snap, err) -> {
                        if (err != null) {
                            FirestoreErrorHandler.handleFirestoreError(
                                    err, FirestoreErrorHandler.OperationType.GET, selfPath);
                            return;
                        }
                        Map<String, Boolean> parsedCustom = null;
                        if (snap != null && snap.exists()) {
                            Object rawObj = snap.get("customPermissions");
                            if (rawObj instanceof Map) {
                                Map<?, ?> rawMap = (Map<?, ?>) rawObj;
                                Map<String, Boolean> map = new LinkedHashMap<>();
                                for (String perm : ALL_PERMISSIONS) {
                                    Object v = rawMap.get(perm);
                                    if (v instanceof Boolean) {
                                        map.put(perm, (Boolean) v);
                                    }
                                }
                                if (!map.isEmpty()) {
                                    parsedCustom = map;
                                }
                            }
                        }
                        cachedUserCustomPerms = parsedCustom;
                        notifyListeners();
                    });
        }
    }

    private static String resolveSelfRoleDocKey(@NonNull FirebaseUser user) {
        if (user.getEmail() != null && !user.getEmail().trim().isEmpty() && user.isEmailVerified()) {
            return user.getEmail().trim().toLowerCase(java.util.Locale.ROOT);
        }
        return user.getUid() != null ? user.getUid().trim() : "";
    }

    public static void stopObserving() {
        if (activeRegistration != null) {
            activeRegistration.remove();
            activeRegistration = null;
        }
        if (activeUserRoleRegistration != null) {
            activeUserRoleRegistration.remove();
            activeUserRoleRegistration = null;
        }
        observedUserKey = "";
        cachedUserCustomPerms = null;
    }

    public static boolean hasPermission(@NonNull Context context,
                                        @Nullable String role,
                                        @NonNull String permissionKey) {
        if (ROLE_SUPER_ADMIN.equals(role)) {
            return true;
        }
        Map<String, Boolean> userOverride = cachedUserCustomPerms;
        if (userOverride != null && userOverride.containsKey(permissionKey)) {
            return Boolean.TRUE.equals(userOverride.get(permissionKey));
        }
        String normalizedRole = normalizeConfigurableRole(role);
        Map<String, Map<String, Boolean>> matrix = getCurrentMatrix(context);
        Map<String, Boolean> roleMap = matrix.get(normalizedRole);
        if (roleMap != null && roleMap.containsKey(permissionKey)) {
            Boolean val = roleMap.get(permissionKey);
            return Boolean.TRUE.equals(val);
        }
        return defaultPermission(normalizedRole, permissionKey);
    }

    @NonNull
    public static Map<String, Boolean> sanitizeSingleUserPerms(@Nullable Map<String, Boolean> input,
                                                               @NonNull String role) {
        String normalizedRole = normalizeConfigurableRole(role);
        Map<String, Boolean> clean = new LinkedHashMap<>();
        for (String perm : ALL_PERMISSIONS) {
            Boolean v = input != null ? input.get(perm) : null;
            clean.put(perm, v != null ? v : defaultPermission(normalizedRole, perm));
        }
        return clean;
    }

    public static boolean canAccessAdminPanel(@NonNull Context context, @Nullable String role) {
        return hasPermission(context, role, PERM_ACCESS_ADMIN_PANEL);
    }

    @NonNull
    public static Map<String, Map<String, Boolean>> getCurrentMatrix(@NonNull Context context) {
        ensureLoadedFromPrefs(context.getApplicationContext());
        return deepCopy(cachedMatrix != null ? cachedMatrix : buildDefaultMatrix());
    }

    @NonNull
    public static Map<String, Map<String, Boolean>> buildDefaultMatrix() {
        Map<String, Map<String, Boolean>> root = new LinkedHashMap<>();
        for (String role : CONFIGURABLE_ROLES) {
            Map<String, Boolean> perms = new LinkedHashMap<>();
            for (String perm : ALL_PERMISSIONS) {
                perms.put(perm, defaultPermission(role, perm));
            }
            root.put(role, perms);
        }
        return root;
    }

    public static boolean defaultPermission(@NonNull String role, @NonNull String perm) {
        if (ROLE_SUPER_ADMIN.equals(role) || ROLE_ADMIN.equals(role)) {
            return true;
        }
        if (ROLE_METEOROLOGIST.equals(role)) {
            return PERM_ACCESS_ADMIN_PANEL.equals(perm)
                    || PERM_MANAGE_FORECASTS.equals(perm)
                    || PERM_MANAGE_ALERTS.equals(perm)
                    || PERM_MODERATE_COMMUNITY.equals(perm)
                    || PERM_VIEW_AUDIT_LOGS.equals(perm)
                    || PERM_SUBMIT_COMMUNITY.equals(perm)
                    || PERM_USE_AI_ASSISTANT.equals(perm);
        }
        if (ROLE_OBSERVER.equals(role)) {
            return PERM_SUBMIT_COMMUNITY.equals(perm)
                    || PERM_USE_AI_ASSISTANT.equals(perm);
        }
        // Standard USER defaults
        return PERM_SUBMIT_COMMUNITY.equals(perm)
                || PERM_USE_AI_ASSISTANT.equals(perm);
    }

    public static void saveMatrix(@NonNull Context context,
                                  @NonNull Map<String, Map<String, Boolean>> matrix,
                                  @NonNull FirestoreRepository.Callback<Void> callback) {
        Context appCtx = context.getApplicationContext();
        FirebaseUser u = FirebaseAuth.getInstance().getCurrentUser();
        if (u == null || u.getUid() == null || u.getUid().trim().isEmpty()) {
            callback.onError("Sign in required.");
            return;
        }

        String dbId = appCtx.getString(R.string.firestore_database_id);
        FirebaseFirestore db = FirebaseFirestore.getInstance(dbId);
        DocumentReference ref = db.collection("app_config").document("role_permissions");

        Map<String, Map<String, Boolean>> sanitized = sanitizeMatrix(matrix);
        Map<String, Object> payload = new HashMap<>();
        payload.put("admin", sanitized.get(ROLE_ADMIN));
        payload.put("meteorologist", sanitized.get(ROLE_METEOROLOGIST));
        payload.put("weather_observer", sanitized.get(ROLE_OBSERVER));
        payload.put("user", sanitized.get(ROLE_USER));
        payload.put("updatedBy", u.getUid());
        payload.put("updatedAt", FieldValue.serverTimestamp());

        ref.get().addOnSuccessListener(existing -> {
            if (existing != null && existing.exists()) {
                ref.update(payload)
                        .addOnSuccessListener(v -> {
                            cachedMatrix = sanitized;
                            saveCacheToPrefs(appCtx, sanitized);
                            notifyListeners();
                            callback.onSuccess(null);
                        })
                        .addOnFailureListener(e -> {
                            FirestoreErrorHandler.handleFirestoreError(
                                    e, FirestoreErrorHandler.OperationType.UPDATE, DOC_PATH);
                            callback.onError("Super Admin permission required to save role permissions.");
                        });
            } else {
                payload.put("createdAt", FieldValue.serverTimestamp());
                ref.set(payload)
                        .addOnSuccessListener(v -> {
                            cachedMatrix = sanitized;
                            saveCacheToPrefs(appCtx, sanitized);
                            notifyListeners();
                            callback.onSuccess(null);
                        })
                        .addOnFailureListener(e -> {
                            FirestoreErrorHandler.handleFirestoreError(
                                    e, FirestoreErrorHandler.OperationType.CREATE, DOC_PATH);
                            callback.onError("Super Admin permission required to create role permissions.");
                        });
            }
        }).addOnFailureListener(e -> {
            FirestoreErrorHandler.handleFirestoreError(e, FirestoreErrorHandler.OperationType.GET, DOC_PATH);
            callback.onError("Failed to contact Firestore.");
        });
    }

    @NonNull
    public static String firestoreFieldForRole(@NonNull String role) {
        if (ROLE_ADMIN.equals(role)) return "admin";
        if (ROLE_METEOROLOGIST.equals(role)) return "meteorologist";
        if (ROLE_OBSERVER.equals(role)) return "weather_observer";
        return "user";
    }

    private static String normalizeConfigurableRole(@Nullable String role) {
        if (ROLE_ADMIN.equals(role)) return ROLE_ADMIN;
        if (ROLE_METEOROLOGIST.equals(role)) return ROLE_METEOROLOGIST;
        if (ROLE_OBSERVER.equals(role)) return ROLE_OBSERVER;
        return ROLE_USER;
    }

    private static Map<String, Map<String, Boolean>> parseFromSnapshot(@NonNull DocumentSnapshot snap) {
        Map<String, Map<String, Boolean>> result = buildDefaultMatrix();
        for (String role : CONFIGURABLE_ROLES) {
            Object rawObj = snap.get(firestoreFieldForRole(role));
            if (rawObj instanceof Map) {
                Map<?, ?> rawMap = (Map<?, ?>) rawObj;
                Map<String, Boolean> target = result.get(role);
                if (target != null) {
                    for (String perm : ALL_PERMISSIONS) {
                        Object v = rawMap.get(perm);
                        if (v instanceof Boolean) {
                            target.put(perm, (Boolean) v);
                        }
                    }
                }
            }
        }
        return result;
    }

    private static Map<String, Map<String, Boolean>> sanitizeMatrix(
            @NonNull Map<String, Map<String, Boolean>> input) {
        Map<String, Map<String, Boolean>> clean = buildDefaultMatrix();
        for (String role : CONFIGURABLE_ROLES) {
            Map<String, Boolean> src = input.get(role);
            Map<String, Boolean> dst = clean.get(role);
            if (src != null && dst != null) {
                for (String perm : ALL_PERMISSIONS) {
                    Boolean v = src.get(perm);
                    if (v != null) dst.put(perm, v);
                }
            }
        }
        return clean;
    }

    private static void ensureLoadedFromPrefs(@NonNull Context appCtx) {
        if (cachedMatrix != null) return;
        Map<String, Map<String, Boolean>> loaded = buildDefaultMatrix();
        try {
            String json = new PreferencesManager(appCtx).getCachedRolePermissionsJson();
            if (json != null && !json.trim().isEmpty()) {
                JSONObject root = new JSONObject(json);
                for (String role : CONFIGURABLE_ROLES) {
                    JSONObject roleObj = root.optJSONObject(role);
                    Map<String, Boolean> dst = loaded.get(role);
                    if (roleObj != null && dst != null) {
                        for (String perm : ALL_PERMISSIONS) {
                            if (roleObj.has(perm)) {
                                dst.put(perm, roleObj.optBoolean(perm, defaultPermission(role, perm)));
                            }
                        }
                    }
                }
            }
        } catch (Exception ignored) {
        }
        cachedMatrix = loaded;
    }

    private static void saveCacheToPrefs(@NonNull Context appCtx,
                                         @NonNull Map<String, Map<String, Boolean>> matrix) {
        try {
            JSONObject root = new JSONObject();
            for (String role : CONFIGURABLE_ROLES) {
                JSONObject roleObj = new JSONObject();
                Map<String, Boolean> perms = matrix.get(role);
                if (perms != null) {
                    for (String perm : ALL_PERMISSIONS) {
                        roleObj.put(perm, Boolean.TRUE.equals(perms.get(perm)));
                    }
                }
                root.put(role, roleObj);
            }
            new PreferencesManager(appCtx).setCachedRolePermissionsJson(root.toString());
        } catch (Exception ignored) {
        }
    }

    private static Map<String, Map<String, Boolean>> deepCopy(
            @NonNull Map<String, Map<String, Boolean>> src) {
        Map<String, Map<String, Boolean>> copy = new LinkedHashMap<>();
        for (Map.Entry<String, Map<String, Boolean>> e : src.entrySet()) {
            copy.put(e.getKey(), new LinkedHashMap<>(e.getValue()));
        }
        return copy;
    }

    private static void notifyListeners() {
        for (Listener l : listeners) {
            try {
                l.onPermissionsUpdated();
            } catch (Exception ignored) {
            }
        }
    }
}
