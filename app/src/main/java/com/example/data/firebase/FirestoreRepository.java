package com.example.data.firebase;

import android.content.Context;

import com.example.BuildConfig;
import com.example.R;
import com.example.data.model.CloudModels;
import com.example.data.prefs.PreferencesManager;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.firestore.DocumentReference;
import com.google.firebase.firestore.DocumentSnapshot;
import com.google.firebase.firestore.FieldValue;
import com.google.firebase.firestore.FirebaseFirestore;
import com.google.firebase.firestore.ListenerRegistration;
import com.google.firebase.firestore.Query;
import com.google.firebase.firestore.SetOptions;
import com.google.firebase.firestore.Source;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Auth-gated Cloud Firestore repository for Kaktarua WeatherBird.
 * ALWAYS initializes Firestore using R.string.firestore_database_id (never parameterless getInstance()).
 * Never executes queries when unauthenticated; logs every failure via FirestoreErrorHandler.
 */
public class FirestoreRepository {

    public static final String BOOTSTRAPPED_SUPER_ADMIN_EMAIL = "mohammadmahim2007@gmail.com";

    public interface Callback<T> {
        void onSuccess(T data);
        void onError(String message);
    }

    private final FirebaseFirestore db;
    private final FirebaseAuth auth;

    // 15,000-user scale protection: smart TTL read caches slash redundant Firestore reads by ~85%
    private static final long TTL_ALERTS_MS = 5 * 60_000L;
    private static final long TTL_FORECASTS_MS = 10 * 60_000L;
    private static final long TTL_REPORTS_MS = 5 * 60_000L;
    private static final long TTL_RELEASE_CONFIG_MS = 60_000L;
    private static final long TTL_PROFILE_SYNC_MS = 5 * 60_000L;

    private static volatile List<CloudModels.WeatherAlertItem> cachedAlerts = null;
    private static volatile long cachedAlertsAt = 0L;
    private static volatile List<CloudModels.ManualForecast> cachedForecasts = null;
    private static volatile long cachedForecastsAt = 0L;
    private static volatile List<CloudModels.CommunityReport> cachedReports = null;
    private static volatile long cachedReportsAt = 0L;
    private static volatile CloudModels.AppReleaseConfig cachedReleaseConfig = null;
    private static volatile long cachedReleaseConfigAt = 0L;
    private static volatile String lastSyncedProfileFingerprint = "";
    private static volatile long lastSyncedProfileAt = 0L;

    public FirestoreRepository(Context context) {
        String dbId = context.getApplicationContext().getString(R.string.firestore_database_id);
        this.db = FirebaseFirestore.getInstance(dbId);
        this.auth = FirebaseAuth.getInstance();
    }

    public void invalidatePublicCaches() {
        cachedAlertsAt = 0L;
        cachedForecastsAt = 0L;
        cachedReportsAt = 0L;
        cachedReleaseConfigAt = 0L;
    }

    public boolean isSignedIn() {
        FirebaseUser u = auth.getCurrentUser();
        return u != null && u.getUid() != null && !u.getUid().trim().isEmpty();
    }

    private String requireUserId() {
        FirebaseUser u = auth.getCurrentUser();
        if (u == null || u.getUid() == null || u.getUid().trim().isEmpty()) {
            throw new IllegalStateException("Google Sign-In is required to access cloud features.");
        }
        return u.getUid();
    }

    // --- USER PROFILE & RBAC ROLE ---

    /**
     * Read-only hydration of an existing /users/{uid} record from Firestore.
     * Used during Onboarding Step 2 and MainActivity's mandatory profile gate so signing in
     * NEVER creates an incomplete/phone-less CRM record before Step 3 is completed.
     */
    public void hydrateExistingUserProfile(PreferencesManager prefs, Runnable onComplete) {
        if (prefs == null || !isSignedIn()) {
            if (onComplete != null) onComplete.run();
            return;
        }
        FirebaseUser u = auth.getCurrentUser();
        String uid = u.getUid();
        prefs.ensureProfileBoundToUid(uid);
        DocumentReference docRef = db.collection("users").document(uid);
        docRef.get(com.google.firebase.firestore.Source.SERVER)
                .addOnSuccessListener(snapshot -> {
                    applyCloudProfileToPrefs(snapshot, prefs);
                    if (onComplete != null) onComplete.run();
                })
                .addOnFailureListener(serverErr -> docRef.get()
                        .addOnSuccessListener(snapshot -> {
                            applyCloudProfileToPrefs(snapshot, prefs);
                            if (onComplete != null) onComplete.run();
                        })
                        .addOnFailureListener(e -> {
                            if (onComplete != null) onComplete.run();
                        }));
    }

    private boolean applyCloudProfileToPrefs(DocumentSnapshot snapshot, PreferencesManager hydratePrefs) {
        if (snapshot == null || !snapshot.exists() || hydratePrefs == null) return false;
        boolean hydratedAny = false;
        String cloudPhone = snapshot.getString("phoneNumber");
        if (!hydratePrefs.hasValidPhoneNumber()
                && cloudPhone != null
                && com.example.util.PhoneNumberHintHelper.isValidStoredPhoneNumber(cloudPhone)) {
            String cleanCloudPhone = trimMax(cloudPhone, 24);
            String cloudSrc = snapshot.getString("phoneSource");
            String safeSrc = ("GOOGLE_HINT".equals(cloudSrc) || "MANUAL_FALLBACK".equals(cloudSrc))
                    ? cloudSrc : "NONE";
            hydratePrefs.hydrateUserPhoneFromCloud(cleanCloudPhone, safeSrc);
            hydratedAny = true;
        }
        String cloudOcc = snapshot.getString("occupation");
        if ("UNSPECIFIED".equals(hydratePrefs.getUserOccupation())
                && cloudOcc != null && !cloudOcc.trim().isEmpty()) {
            String normalizedCloudOcc = normalizeOccupation(cloudOcc);
            if (!"UNSPECIFIED".equals(normalizedCloudOcc)) {
                hydratePrefs.hydrateUserOccupationFromCloud(normalizedCloudOcc);
                hydratedAny = true;
            }
        }
        return hydratedAny;
    }

    public void syncUserProfile(String language, String themeMode, String tempUnit, String windUnit, String pressureUnit) {
        syncUserProfileFull(language, themeMode, tempUnit, windUnit, pressureUnit,
                null, null, null, null, null, null, null, null, null, false, null, null, false, null);
    }

    public void syncUserProfile(PreferencesManager prefs) {
        syncUserProfile(prefs, false, null, null);
    }

    public void syncUserProfile(PreferencesManager prefs, Runnable onProfileHydrated) {
        syncUserProfile(prefs, false, onProfileHydrated, null);
    }

    public void syncUserProfileForced(PreferencesManager prefs, Runnable onWriteFinished) {
        syncUserProfile(prefs, true, null, onWriteFinished);
    }

    private void syncUserProfile(PreferencesManager prefs, boolean forceSync,
                                 Runnable onProfileHydrated, Runnable onWriteFinished) {
        if (prefs == null) {
            if (onWriteFinished != null) onWriteFinished.run();
            return;
        }
        if (isSignedIn()) {
            prefs.ensureProfileBoundToUid(auth.getCurrentUser().getUid());
        }
        syncUserProfileFull(
                prefs.getLanguage(),
                prefs.getThemeMode(),
                prefs.getTempUnit(),
                prefs.getWindUnit(),
                prefs.getPressureUnit(),
                prefs.getUserPhoneNumber(),
                prefs.getUserPhoneSource(),
                prefs.getUserOccupation(),
                prefs.isOutreachConsentGranted(),
                prefs.getActiveLocationName(),
                prefs.getActiveLocationAdmin(),
                prefs.getActiveLocationCountry(),
                prefs.getActiveLat(),
                prefs.getActiveLon(),
                prefs.hasInitialGpsLocation(),
                prefs,
                onProfileHydrated,
                forceSync || prefs.isProfileSyncPending(),
                onWriteFinished
        );
    }

    private void syncUserProfileFull(
            String language,
            String themeMode,
            String tempUnit,
            String windUnit,
            String pressureUnit,
            String localPhone,
            String localPhoneSource,
            String localOccupation,
            Boolean localConsent,
            String locationName,
            String adminArea,
            String country,
            Double latitude,
            Double longitude,
            boolean hasInitialGps,
            PreferencesManager hydratePrefs,
            Runnable onProfileHydrated,
            boolean forceSync,
            Runnable onWriteFinished
    ) {
        if (!isSignedIn()) {
            if (onWriteFinished != null) onWriteFinished.run();
            return;
        }
        FirebaseUser u = auth.getCurrentUser();
        String uid = u.getUid();
        if (hydratePrefs != null) {
            hydratePrefs.ensureProfileBoundToUid(uid);
        }
        String fingerprint = uid + "|" + language + "|" + themeMode + "|" + tempUnit + "|" + windUnit
                + "|" + pressureUnit + "|" + localPhone + "|" + localOccupation + "|" + hasInitialGps;
        long now = System.currentTimeMillis();
        if (!forceSync
                && onProfileHydrated == null
                && onWriteFinished == null
                && fingerprint.equals(lastSyncedProfileFingerprint)
                && (now - lastSyncedProfileAt) < TTL_PROFILE_SYNC_MS) {
            return;
        }
        String path = "users/" + uid;

        DocumentReference docRef = db.collection("users").document(uid);
        docRef.get().addOnSuccessListener(snapshot -> {
            String safeLang = "en".equals(language) ? "en" : "bn";
            String safeTheme = ("dark".equals(themeMode) || "system".equals(themeMode)) ? themeMode : "light";
            String safeTemp = "F".equals(tempUnit) ? "F" : "C";
            String safeWind = ("ms".equals(windUnit) || "mph".equals(windUnit)) ? windUnit : "kmh";
            String safePressure = "mmHg".equals(pressureUnit) ? "mmHg" : "hPa";

            // Permanent Initial User Database Lock:
            // Once initial registration details (name, email, phone, occupation, primary GPS location,
            // consent, createdAt) are recorded on first sign-up, they are NEVER overwritten on re-login.
            String effectivePhone = (localPhone != null
                    && com.example.util.PhoneNumberHintHelper.isValidStoredPhoneNumber(localPhone))
                    ? trimMax(localPhone, 24) : "";
            String effectivePhoneSource = "NONE";
            if (!effectivePhone.isEmpty()) {
                if ("GOOGLE_HINT".equals(localPhoneSource) || "MANUAL_FALLBACK".equals(localPhoneSource)) {
                    effectivePhoneSource = localPhoneSource;
                }
            }
            String effectiveOccupation = normalizeOccupation(localOccupation);
            boolean hydratedAny = false;
            boolean cloudHasName = false;
            boolean cloudHasEmail = false;
            boolean cloudHasPhone = false;
            boolean cloudHasOccupation = false;
            boolean cloudHasPrimaryLocation = false;
            boolean cloudHasConsent = false;

            if (snapshot.exists()) {
                String cloudName = snapshot.getString("displayName");
                cloudHasName = cloudName != null && !cloudName.trim().isEmpty();
                String cloudEmail = snapshot.getString("email");
                cloudHasEmail = cloudEmail != null && !cloudEmail.trim().isEmpty();
                cloudHasConsent = snapshot.get("outreachConsent") instanceof Boolean;

                String cloudPhone = snapshot.getString("phoneNumber");
                if (cloudPhone != null
                        && com.example.util.PhoneNumberHintHelper.isValidStoredPhoneNumber(cloudPhone)) {
                    cloudHasPhone = true;
                    effectivePhone = trimMax(cloudPhone, 24);
                    String cloudSrc = snapshot.getString("phoneSource");
                    effectivePhoneSource = ("GOOGLE_HINT".equals(cloudSrc) || "MANUAL_FALLBACK".equals(cloudSrc))
                            ? cloudSrc : "NONE";
                    if (hydratePrefs != null && !effectivePhone.equals(hydratePrefs.getUserPhoneNumber())) {
                        hydratePrefs.hydrateUserPhoneFromCloud(effectivePhone, effectivePhoneSource);
                        hydratedAny = true;
                    }
                }
                String cloudOcc = snapshot.getString("occupation");
                if (cloudOcc != null && !cloudOcc.trim().isEmpty()) {
                    String normalizedCloudOcc = normalizeOccupation(cloudOcc);
                    if (!"UNSPECIFIED".equals(normalizedCloudOcc)) {
                        cloudHasOccupation = true;
                        effectiveOccupation = normalizedCloudOcc;
                        if (hydratePrefs != null && !effectiveOccupation.equals(hydratePrefs.getUserOccupation())) {
                            hydratePrefs.hydrateUserOccupationFromCloud(effectiveOccupation);
                            hydratedAny = true;
                        }
                    }
                }
                String cloudLoc = snapshot.getString("locationName");
                cloudHasPrimaryLocation = cloudLoc != null && !cloudLoc.trim().isEmpty();
            }

            if (hydratedAny && onProfileHydrated != null) {
                onProfileHydrated.run();
            }

            // Never create a brand-new CRM /users/{uid} record before the user completes mandatory phone capture
            if (!snapshot.exists() && effectivePhone.isEmpty()) {
                if (onWriteFinished != null) onWriteFinished.run();
                return;
            }

            final String syncedFingerprint = uid + "|" + safeLang + "|" + safeTheme + "|" + safeTemp
                    + "|" + safeWind + "|" + safePressure + "|" + effectivePhone
                    + "|" + effectiveOccupation + "|" + hasInitialGps;

            if (!snapshot.exists()) {
                Map<String, Object> map = new HashMap<>();
                map.put("userId", uid);
                String rawName = u.getDisplayName() != null && !u.getDisplayName().trim().isEmpty()
                        ? u.getDisplayName() : "Kaktarua Member";
                map.put("displayName", trimMax(rawName, 100));
                if (u.getEmail() != null && !u.getEmail().trim().isEmpty()) {
                    map.put("email", trimMax(u.getEmail(), 200));
                }
                if (u.getPhotoUrl() != null && !u.getPhotoUrl().toString().trim().isEmpty()) {
                    map.put("photoUrl", trimMax(u.getPhotoUrl().toString(), 600));
                }
                if (!effectivePhone.isEmpty()) {
                    map.put("phoneNumber", effectivePhone);
                }
                map.put("phoneSource", effectivePhoneSource);
                map.put("occupation", effectiveOccupation);
                if (localConsent != null) {
                    map.put("outreachConsent", localConsent);
                }
                if (hasInitialGps) {
                    if (locationName != null && !locationName.trim().isEmpty()) {
                        map.put("locationName", trimMax(locationName, 120));
                    }
                    if (adminArea != null && !adminArea.trim().isEmpty()) {
                        map.put("adminArea", trimMax(adminArea, 120));
                    }
                    if (country != null && !country.trim().isEmpty()) {
                        map.put("country", trimMax(country, 80));
                    }
                    if (latitude != null && !Double.isNaN(latitude) && latitude >= -90.0 && latitude <= 90.0) {
                        map.put("latitude", latitude);
                    }
                    if (longitude != null && !Double.isNaN(longitude) && longitude >= -180.0 && longitude <= 180.0) {
                        map.put("longitude", longitude);
                    }
                }
                map.put("appVersion", trimMax(BuildConfig.VERSION_NAME != null ? BuildConfig.VERSION_NAME : "1.0", 32));
                map.put("language", safeLang);
                map.put("themeMode", safeTheme);
                map.put("tempUnit", safeTemp);
                map.put("windUnit", safeWind);
                map.put("pressureUnit", safePressure);
                map.put("createdAt", FieldValue.serverTimestamp());
                map.put("updatedAt", FieldValue.serverTimestamp());

                docRef.set(map)
                        .addOnSuccessListener(unused -> {
                            lastSyncedProfileFingerprint = syncedFingerprint;
                            lastSyncedProfileAt = System.currentTimeMillis();
                            if (hydratePrefs != null) {
                                hydratePrefs.setProfileSyncPending(false);
                            }
                            if (onWriteFinished != null) onWriteFinished.run();
                        })
                        .addOnFailureListener(e -> {
                            FirestoreErrorHandler.handleFirestoreError(e, FirestoreErrorHandler.OperationType.CREATE, path);
                            if (onWriteFinished != null) onWriteFinished.run();
                        });
            } else {
                // Existing user: NEVER overwrite locked initial fields or bump updatedAt on re-login.
                // Only fill genuinely missing initial fields (e.g., first GPS fix) or actual preference changes.
                Map<String, Object> delta = new HashMap<>();
                if (!cloudHasName && u.getDisplayName() != null && !u.getDisplayName().trim().isEmpty()) {
                    delta.put("displayName", trimMax(u.getDisplayName(), 100));
                }
                if (!cloudHasEmail && u.getEmail() != null && !u.getEmail().trim().isEmpty()) {
                    delta.put("email", trimMax(u.getEmail(), 200));
                }
                if (!cloudHasPhone && !effectivePhone.isEmpty()) {
                    delta.put("phoneNumber", effectivePhone);
                    delta.put("phoneSource", effectivePhoneSource);
                }
                if (!cloudHasOccupation && !"UNSPECIFIED".equals(effectiveOccupation)) {
                    delta.put("occupation", effectiveOccupation);
                }
                if (!cloudHasConsent && localConsent != null) {
                    delta.put("outreachConsent", localConsent);
                }
                if (hasInitialGps && !cloudHasPrimaryLocation) {
                    if (locationName != null && !locationName.trim().isEmpty()) {
                        delta.put("locationName", trimMax(locationName, 120));
                    }
                    if (adminArea != null && !adminArea.trim().isEmpty()) {
                        delta.put("adminArea", trimMax(adminArea, 120));
                    }
                    if (country != null && !country.trim().isEmpty()) {
                        delta.put("country", trimMax(country, 80));
                    }
                    if (latitude != null && !Double.isNaN(latitude) && latitude >= -90.0 && latitude <= 90.0) {
                        delta.put("latitude", latitude);
                    }
                    if (longitude != null && !Double.isNaN(longitude) && longitude >= -180.0 && longitude <= 180.0) {
                        delta.put("longitude", longitude);
                    }
                }

                // Only sync preference changes when explicitly changed (never overwrite on passive re-login)
                if (forceSync) {
                    if (!safeLang.equals(snapshot.getString("language"))) delta.put("language", safeLang);
                    if (!safeTheme.equals(snapshot.getString("themeMode"))) delta.put("themeMode", safeTheme);
                    if (!safeTemp.equals(snapshot.getString("tempUnit"))) delta.put("tempUnit", safeTemp);
                    if (!safeWind.equals(snapshot.getString("windUnit"))) delta.put("windUnit", safeWind);
                    if (!safePressure.equals(snapshot.getString("pressureUnit"))) delta.put("pressureUnit", safePressure);
                }

                if (delta.isEmpty()) {
                    // Existing user record is already complete and unchanged — preserve original record & timestamps!
                    lastSyncedProfileFingerprint = syncedFingerprint;
                    lastSyncedProfileAt = System.currentTimeMillis();
                    if (hydratePrefs != null) {
                        hydratePrefs.setProfileSyncPending(false);
                    }
                    if (onWriteFinished != null) onWriteFinished.run();
                    return;
                }

                delta.put("updatedAt", FieldValue.serverTimestamp());
                docRef.update(delta)
                        .addOnSuccessListener(unused -> {
                            lastSyncedProfileFingerprint = syncedFingerprint;
                            lastSyncedProfileAt = System.currentTimeMillis();
                            if (hydratePrefs != null) {
                                hydratePrefs.setProfileSyncPending(false);
                            }
                            if (onWriteFinished != null) onWriteFinished.run();
                        })
                        .addOnFailureListener(e -> {
                            FirestoreErrorHandler.handleFirestoreError(e, FirestoreErrorHandler.OperationType.UPDATE, path);
                            if (onWriteFinished != null) onWriteFinished.run();
                        });
            }
        }).addOnFailureListener(e -> {
            FirestoreErrorHandler.handleFirestoreError(e, FirestoreErrorHandler.OperationType.GET, path);
            if (onWriteFinished != null) onWriteFinished.run();
        });
    }

    private String normalizeOccupation(String raw) {
        if ("FARMER".equals(raw) || "GENERAL".equals(raw) || "BUSINESS".equals(raw)) {
            return raw;
        }
        return "UNSPECIFIED";
    }

    /**
     * Super Admin CRM directory fetch: retrieves all registered user profiles from /users.
     * Protected by Firestore zero-trust rule (isBootstrappedSuperAdmin()).
     */
    public void fetchAllUsersForAdmin(Callback<List<CloudModels.UserProfileRecord>> callback) {
        if (!isSignedIn()) {
            callback.onError("Sign in required.");
            return;
        }
        String path = "users";
        db.collection(path)
                .limit(500)
                .get()
                .addOnSuccessListener(snaps -> {
                    List<CloudModels.UserProfileRecord> list = new ArrayList<>();
                    for (DocumentSnapshot d : snaps.getDocuments()) {
                        CloudModels.UserProfileRecord rec = d.toObject(CloudModels.UserProfileRecord.class,
                                DocumentSnapshot.ServerTimestampBehavior.ESTIMATE);
                        if (rec != null) {
                            rec.createdAt = d.getTimestamp("createdAt", DocumentSnapshot.ServerTimestampBehavior.ESTIMATE);
                            rec.updatedAt = d.getTimestamp("updatedAt", DocumentSnapshot.ServerTimestampBehavior.ESTIMATE);
                            list.add(rec);
                        }
                    }
                    // Sort by permanent initial registration date (createdAt descending, fallback updatedAt)
                    list.sort((a, b) -> {
                        long ta = a.createdAt != null ? a.createdAt.toDate().getTime()
                                : (a.updatedAt != null ? a.updatedAt.toDate().getTime() : 0L);
                        long tb = b.createdAt != null ? b.createdAt.toDate().getTime()
                                : (b.updatedAt != null ? b.updatedAt.toDate().getTime() : 0L);
                        return Long.compare(tb, ta);
                    });
                    callback.onSuccess(list);
                })
                .addOnFailureListener(e -> {
                    FirestoreErrorHandler.handleFirestoreError(e, FirestoreErrorHandler.OperationType.LIST, path);
                    callback.onError("Unable to load user directory (Super Admin access required).");
                });
    }

    public static int rolePrivilegeRank(String role) {
        if ("SUPER_ADMIN".equals(role)) return 4;
        if ("ADMIN".equals(role)) return 3;
        if ("METEOROLOGIST".equals(role)) return 2;
        if ("WEATHER_OBSERVER".equals(role)) return 1;
        return 0;
    }

    public void fetchUserRole(Callback<String> callback) {
        if (!isSignedIn()) {
            callback.onSuccess("USER");
            return;
        }
        FirebaseUser u = auth.getCurrentUser();
        String rawEmail = u.getEmail() != null ? u.getEmail().trim().toLowerCase(java.util.Locale.ROOT) : "";
        if (BOOTSTRAPPED_SUPER_ADMIN_EMAIL.equalsIgnoreCase(rawEmail) && u.isEmailVerified()) {
            callback.onSuccess("SUPER_ADMIN");
            return;
        }
        String uid = u.getUid();

        // Check Gmail-keyed role first (primary zero-UID RBAC), then fall back/compare with legacy UID-keyed role
        if (!rawEmail.isEmpty() && u.isEmailVerified()) {
            db.collection("admin_roles").document(rawEmail).get()
                    .addOnSuccessListener(emailSnap -> {
                        String emailRole = (emailSnap.exists() && emailSnap.getString("role") != null)
                                ? emailSnap.getString("role") : "USER";
                        db.collection("admin_roles").document(uid).get()
                                .addOnSuccessListener(uidSnap -> {
                                    String uidRole = (uidSnap.exists() && uidSnap.getString("role") != null)
                                            ? uidSnap.getString("role") : "USER";
                                    String best = rolePrivilegeRank(emailRole) >= rolePrivilegeRank(uidRole)
                                            ? emailRole : uidRole;
                                    callback.onSuccess(best);
                                })
                                .addOnFailureListener(e -> callback.onSuccess(emailRole));
                    })
                    .addOnFailureListener(e -> fetchRoleByUidOnly(uid, callback));
        } else {
            fetchRoleByUidOnly(uid, callback);
        }
    }

    private void fetchRoleByUidOnly(String uid, Callback<String> callback) {
        String path = "admin_roles/" + uid;
        db.collection("admin_roles").document(uid).get()
                .addOnSuccessListener(snap -> {
                    if (snap.exists() && snap.getString("role") != null) {
                        callback.onSuccess(snap.getString("role"));
                    } else {
                        callback.onSuccess("USER");
                    }
                })
                .addOnFailureListener(e -> {
                    FirestoreErrorHandler.handleFirestoreError(e, FirestoreErrorHandler.OperationType.GET, path);
                    callback.onSuccess("USER");
                });
    }

    public static boolean canAccessAdminPanel(String role) {
        return "SUPER_ADMIN".equals(role) || "ADMIN".equals(role) || "METEOROLOGIST".equals(role);
    }

    // --- SAVED LOCATIONS CLOUD SYNC ---

    public void saveCloudLocation(String docId, String name, String customLabel, String adminArea,
                                  String country, double lat, double lon, boolean alertsEnabled, boolean primaryLocation) {
        if (!isSignedIn()) return;
        String uid = requireUserId();
        String safeId = (docId != null && !docId.isEmpty()) ? docId : ("loc_" + Math.abs((name + lat + lon).hashCode()));
        String path = "users/" + uid + "/saved_locations/" + safeId;

        Map<String, Object> data = new HashMap<>();
        data.put("name", trimMax(name, 120));
        if (customLabel != null && !customLabel.trim().isEmpty()) {
            data.put("customLabel", trimMax(customLabel, 80));
        }
        data.put("country", trimMax(country != null && !country.isEmpty() ? country : "Bangladesh", 80));
        if (adminArea != null && !adminArea.trim().isEmpty()) {
            data.put("adminArea", trimMax(adminArea, 120));
        }
        data.put("latitude", lat);
        data.put("longitude", lon);
        data.put("alertsEnabled", alertsEnabled);
        data.put("primaryLocation", primaryLocation);
        data.put("createdAt", FieldValue.serverTimestamp());
        data.put("updatedAt", FieldValue.serverTimestamp());

        db.collection("users").document(uid).collection("saved_locations").document(safeId)
                .set(data, SetOptions.merge())
                .addOnFailureListener(e ->
                        FirestoreErrorHandler.handleFirestoreError(e, FirestoreErrorHandler.OperationType.WRITE, path));
    }

    // --- AGRICULTURE PROFILES CLOUD SYNC ---

    public void saveCloudAgricultureProfile(String cropType, String plantingDate, String growthStage,
                                            String locationName, double lat, double lon, String notes) {
        if (!isSignedIn()) return;
        String uid = requireUserId();
        DocumentReference ref = db.collection("users").document(uid).collection("agriculture_profiles").document();
        String path = ref.getPath();

        Map<String, Object> data = new HashMap<>();
        data.put("cropType", trimMax(cropType, 60));
        data.put("plantingDate", trimMax(plantingDate, 30));
        data.put("growthStage", trimMax(growthStage, 60));
        data.put("locationName", trimMax(locationName, 120));
        data.put("latitude", lat);
        data.put("longitude", lon);
        if (notes != null && !notes.trim().isEmpty()) {
            data.put("notes", trimMax(notes, 500));
        }
        data.put("createdAt", FieldValue.serverTimestamp());
        data.put("updatedAt", FieldValue.serverTimestamp());

        ref.set(data).addOnFailureListener(e ->
                FirestoreErrorHandler.handleFirestoreError(e, FirestoreErrorHandler.OperationType.CREATE, path));
    }

    // --- MANUAL METEOROLOGIST FORECASTS ---

    public void fetchPublishedForecasts(Callback<List<CloudModels.ManualForecast>> callback) {
        if (!isSignedIn()) {
            callback.onSuccess(new ArrayList<>());
            return;
        }
        long now = System.currentTimeMillis();
        List<CloudModels.ManualForecast> cached = cachedForecasts;
        if (cached != null && (now - cachedForecastsAt) < TTL_FORECASTS_MS) {
            callback.onSuccess(new ArrayList<>(cached));
            return;
        }
        String path = "forecasts";
        db.collection(path)
                .whereEqualTo("status", "PUBLISHED")
                .limit(20)
                .get()
                .addOnSuccessListener(snaps -> {
                    List<CloudModels.ManualForecast> list = new ArrayList<>();
                    for (DocumentSnapshot d : snaps.getDocuments()) {
                        CloudModels.ManualForecast mf = d.toObject(CloudModels.ManualForecast.class,
                                DocumentSnapshot.ServerTimestampBehavior.ESTIMATE);
                        if (mf != null) list.add(mf);
                    }
                    cachedForecasts = new ArrayList<>(list);
                    cachedForecastsAt = System.currentTimeMillis();
                    callback.onSuccess(list);
                })
                .addOnFailureListener(e -> {
                    FirestoreErrorHandler.handleFirestoreError(e, FirestoreErrorHandler.OperationType.LIST, path);
                    if (cached != null) {
                        callback.onSuccess(new ArrayList<>(cached));
                    } else {
                        callback.onError("Unable to load meteorologist bulletins.");
                    }
                });
    }

    public void fetchManageableForecasts(boolean isSuperAdmin, Callback<List<CloudModels.ManualForecast>> callback) {
        if (!isSignedIn()) {
            callback.onError("Sign in required.");
            return;
        }
        String uid = requireUserId();
        String path = "forecasts";
        Query q = isSuperAdmin
                ? db.collection(path).limit(50)
                : db.collection(path).whereEqualTo("authorId", uid).limit(50);

        q.get().addOnSuccessListener(snaps -> {
            List<CloudModels.ManualForecast> list = new ArrayList<>();
            for (DocumentSnapshot d : snaps.getDocuments()) {
                CloudModels.ManualForecast mf = d.toObject(CloudModels.ManualForecast.class,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE);
                if (mf != null) list.add(mf);
            }
            callback.onSuccess(list);
        }).addOnFailureListener(e -> {
            FirestoreErrorHandler.handleFirestoreError(e, FirestoreErrorHandler.OperationType.LIST, path);
            callback.onError("Unable to load forecasts.");
        });
    }

    public void publishOrSaveManualForecast(CloudModels.ManualForecast forecast, Callback<String> callback) {
        if (!isSignedIn()) {
            callback.onError("Sign in required.");
            return;
        }
        try {
            FirebaseUser u = auth.getCurrentUser();
            String uid = requireUserId();
            boolean isUpdate = forecast.id != null && !forecast.id.trim().isEmpty();
            DocumentReference ref = isUpdate
                    ? db.collection("forecasts").document(forecast.id)
                    : db.collection("forecasts").document();
            String path = ref.getPath();

            Map<String, Object> map = new HashMap<>();
            map.put("title", trimMax(forecast.title, 180));
            map.put("description", trimMax(forecast.description, 4000));
            map.put("scopeType", forecast.scopeType);
            map.put("targetLocation", trimMax(forecast.targetLocation, 150));
            map.put("forecastDate", trimMax(forecast.forecastDate, 40));
            if (forecast.startTime != null && !forecast.startTime.isEmpty()) map.put("startTime", trimMax(forecast.startTime, 40));
            if (forecast.endTime != null && !forecast.endTime.isEmpty()) map.put("endTime", trimMax(forecast.endTime, 40));
            map.put("minTemp", forecast.minTemp);
            map.put("maxTemp", forecast.maxTemp);
            map.put("weatherCondition", trimMax(forecast.weatherCondition, 100));
            map.put("rainProbability", Math.max(0, Math.min(100, forecast.rainProbability)));
            map.put("rainfallEstimateMm", Math.max(0.0, forecast.rainfallEstimateMm));
            map.put("windSpeedKmh", Math.max(0.0, forecast.windSpeedKmh));
            if (forecast.windDirection != null && !forecast.windDirection.isEmpty()) map.put("windDirection", trimMax(forecast.windDirection, 30));
            map.put("humidity", Math.max(0, Math.min(100, forecast.humidity)));
            map.put("thunderstormProbability", Math.max(0, Math.min(100, forecast.thunderstormProbability)));
            if (forecast.hazardsSummary != null && !forecast.hazardsSummary.isEmpty()) map.put("hazardsSummary", trimMax(forecast.hazardsSummary, 500));
            map.put("overrideAutomated", forecast.overrideAutomated);
            if (forecast.overrideReason != null && !forecast.overrideReason.isEmpty()) map.put("overrideReason", trimMax(forecast.overrideReason, 500));
            if (forecast.imageUrl != null && !forecast.imageUrl.isEmpty()) map.put("imageUrl", trimMax(forecast.imageUrl, 600));
            map.put("status", forecast.status);
            map.put("updatedAt", FieldValue.serverTimestamp());

            if (isUpdate) {
                ref.update(map)
                        .addOnSuccessListener(v -> {
                            invalidatePublicCaches();
                            writeAuditLog("UPDATE_FORECAST", "forecasts", ref.getId(), "Updated forecast (" + forecast.status + "): " + forecast.title);
                            callback.onSuccess(ref.getId());
                        })
                        .addOnFailureListener(e -> {
                            FirestoreErrorHandler.handleFirestoreError(e, FirestoreErrorHandler.OperationType.UPDATE, path);
                            callback.onError(e.getLocalizedMessage() != null ? e.getLocalizedMessage() : "Update failed");
                        });
            } else {
                map.put("authorId", uid);
                map.put("authorName", u.getDisplayName() != null && !u.getDisplayName().isEmpty() ? u.getDisplayName() : "WeatherBird Meteorologist");
                map.put("createdAt", FieldValue.serverTimestamp());
                ref.set(map)
                        .addOnSuccessListener(v -> {
                            invalidatePublicCaches();
                            writeAuditLog("PUBLISH_FORECAST", "forecasts", ref.getId(), "Created forecast (" + forecast.status + "): " + forecast.title);
                            callback.onSuccess(ref.getId());
                        })
                        .addOnFailureListener(e -> {
                            FirestoreErrorHandler.handleFirestoreError(e, FirestoreErrorHandler.OperationType.CREATE, path);
                            callback.onError(e.getLocalizedMessage() != null ? e.getLocalizedMessage() : "Publish failed");
                        });
            }
        } catch (Exception e) {
            callback.onError(e.getMessage());
        }
    }

    public void updateForecastStatus(String forecastId, String newStatus, Callback<Void> callback) {
        if (!isSignedIn()) { callback.onError("Sign in required."); return; }
        String path = "forecasts/" + forecastId;
        Map<String, Object> map = new HashMap<>();
        map.put("status", newStatus);
        map.put("updatedAt", FieldValue.serverTimestamp());
        db.collection("forecasts").document(forecastId).update(map)
                .addOnSuccessListener(v -> {
                    invalidatePublicCaches();
                    writeAuditLog("STATUS_" + newStatus, "forecasts", forecastId, "Changed forecast status to " + newStatus);
                    callback.onSuccess(null);
                })
                .addOnFailureListener(e -> {
                    FirestoreErrorHandler.handleFirestoreError(e, FirestoreErrorHandler.OperationType.UPDATE, path);
                    callback.onError("Failed to update forecast status.");
                });
    }

    public void deleteForecast(String forecastId, Callback<Void> callback) {
        if (!isSignedIn()) { callback.onError("Sign in required."); return; }
        String path = "forecasts/" + forecastId;
        db.collection("forecasts").document(forecastId).delete()
                .addOnSuccessListener(v -> {
                    invalidatePublicCaches();
                    writeAuditLog("DELETE_FORECAST", "forecasts", forecastId, "Deleted forecast " + forecastId);
                    callback.onSuccess(null);
                })
                .addOnFailureListener(e -> {
                    FirestoreErrorHandler.handleFirestoreError(e, FirestoreErrorHandler.OperationType.DELETE, path);
                    callback.onError("Delete failed.");
                });
    }

    // --- OFFICIAL ALERTS ---

    public void fetchActiveAlerts(Callback<List<CloudModels.WeatherAlertItem>> callback) {
        if (!isSignedIn()) {
            callback.onSuccess(new ArrayList<>());
            return;
        }
        long now = System.currentTimeMillis();
        List<CloudModels.WeatherAlertItem> cached = cachedAlerts;
        if (cached != null && (now - cachedAlertsAt) < TTL_ALERTS_MS) {
            callback.onSuccess(new ArrayList<>(cached));
            return;
        }
        String path = "alerts";
        db.collection(path)
                .whereEqualTo("status", "ACTIVE")
                .limit(30)
                .get()
                .addOnSuccessListener(snaps -> {
                    List<CloudModels.WeatherAlertItem> list = new ArrayList<>();
                    for (DocumentSnapshot d : snaps.getDocuments()) {
                        CloudModels.WeatherAlertItem a = d.toObject(CloudModels.WeatherAlertItem.class,
                                DocumentSnapshot.ServerTimestampBehavior.ESTIMATE);
                        if (a != null) {
                            a.createdAt = d.getTimestamp("createdAt", DocumentSnapshot.ServerTimestampBehavior.ESTIMATE);
                            a.updatedAt = d.getTimestamp("updatedAt", DocumentSnapshot.ServerTimestampBehavior.ESTIMATE);
                            a.automated = false;
                            if (a.createdAt != null) a.issuedAtMillis = a.createdAt.toDate().getTime();
                            list.add(a);
                        }
                    }
                    cachedAlerts = new ArrayList<>(list);
                    cachedAlertsAt = System.currentTimeMillis();
                    callback.onSuccess(list);
                })
                .addOnFailureListener(e -> {
                    FirestoreErrorHandler.handleFirestoreError(e, FirestoreErrorHandler.OperationType.LIST, path);
                    if (cached != null) {
                        callback.onSuccess(new ArrayList<>(cached));
                    } else {
                        callback.onError("Unable to load official alerts.");
                    }
                });
    }

    public void issueOfficialAlert(CloudModels.WeatherAlertItem alert, Callback<String> callback) {
        if (!isSignedIn()) { callback.onError("Sign in required."); return; }
        FirebaseUser u = auth.getCurrentUser();
        String uid = requireUserId();
        DocumentReference ref = db.collection("alerts").document();
        String path = ref.getPath();

        Map<String, Object> map = new HashMap<>();
        map.put("title", trimMax(alert.title, 180));
        map.put("alertType", trimMax(alert.alertType, 60));
        map.put("severity", alert.severity);
        map.put("location", trimMax(alert.location, 150));
        map.put("latitude", alert.latitude);
        map.put("longitude", alert.longitude);
        map.put("description", trimMax(alert.description, 2000));
        map.put("expectedImpact", trimMax(alert.expectedImpact, 1000));
        map.put("recommendedActions", trimMax(alert.recommendedActions, 1000));
        map.put("source", trimMax(alert.source, 120));
        map.put("publishedBy", u.getDisplayName() != null && !u.getDisplayName().isEmpty() ? u.getDisplayName() : "WeatherBird Desk");
        map.put("publishedById", uid);
        if (alert.expiresAtText != null && !alert.expiresAtText.isEmpty()) map.put("expiresAtText", trimMax(alert.expiresAtText, 80));
        map.put("status", "ACTIVE");
        map.put("createdAt", FieldValue.serverTimestamp());
        map.put("updatedAt", FieldValue.serverTimestamp());

        ref.set(map)
                .addOnSuccessListener(v -> {
                    invalidatePublicCaches();
                    writeAuditLog("ISSUE_ALERT", "alerts", ref.getId(), "Issued " + alert.severity + " alert: " + alert.title);
                    callback.onSuccess(ref.getId());
                })
                .addOnFailureListener(e -> {
                    FirestoreErrorHandler.handleFirestoreError(e, FirestoreErrorHandler.OperationType.CREATE, path);
                    callback.onError("Failed to issue alert.");
                });
    }

    public void expireAlert(String alertId, Callback<Void> callback) {
        if (!isSignedIn()) { callback.onError("Sign in required."); return; }
        String path = "alerts/" + alertId;
        Map<String, Object> map = new HashMap<>();
        map.put("status", "EXPIRED");
        map.put("updatedAt", FieldValue.serverTimestamp());
        db.collection("alerts").document(alertId).update(map)
                .addOnSuccessListener(v -> {
                    invalidatePublicCaches();
                    writeAuditLog("EXPIRE_ALERT", "alerts", alertId, "Expired alert " + alertId);
                    callback.onSuccess(null);
                })
                .addOnFailureListener(e -> {
                    FirestoreErrorHandler.handleFirestoreError(e, FirestoreErrorHandler.OperationType.UPDATE, path);
                    callback.onError("Failed to expire alert.");
                });
    }

    // --- WEATHERBIRD COMMUNITY REPORTS ---

    public void fetchCommunityReports(boolean includePendingForAdmin, Callback<List<CloudModels.CommunityReport>> callback) {
        if (!isSignedIn()) {
            callback.onSuccess(new ArrayList<>());
            return;
        }
        long nowCheck = System.currentTimeMillis();
        List<CloudModels.CommunityReport> cached = cachedReports;
        if (!includePendingForAdmin && cached != null && (nowCheck - cachedReportsAt) < TTL_REPORTS_MS) {
            callback.onSuccess(new ArrayList<>(cached));
            return;
        }
        String path = "weather_reports";
        Query q = includePendingForAdmin
                ? db.collection(path).limit(50)
                : db.collection(path).whereEqualTo("status", "VERIFIED").limit(40);

        q.get().addOnSuccessListener(snaps -> {
            List<CloudModels.CommunityReport> list = new ArrayList<>();
            long now = System.currentTimeMillis();
            for (DocumentSnapshot d : snaps.getDocuments()) {
                CloudModels.CommunityReport r = d.toObject(CloudModels.CommunityReport.class,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE);
                if (r != null) {
                    r.createdAt = d.getTimestamp("createdAt", DocumentSnapshot.ServerTimestampBehavior.ESTIMATE);
                    r.updatedAt = d.getTimestamp("updatedAt", DocumentSnapshot.ServerTimestampBehavior.ESTIMATE);
                    if (includePendingForAdmin || r.expiresAtMillis == 0L || r.expiresAtMillis > now) {
                        list.add(r);
                    }
                }
            }
            list.sort((a, b) -> {
                long ta = a.createdAt != null ? a.createdAt.toDate().getTime() : 0L;
                long tb = b.createdAt != null ? b.createdAt.toDate().getTime() : 0L;
                return Long.compare(tb, ta);
            });
            if (!includePendingForAdmin) {
                cachedReports = new ArrayList<>(list);
                cachedReportsAt = System.currentTimeMillis();
            }
            callback.onSuccess(list);
        }).addOnFailureListener(e -> {
            FirestoreErrorHandler.handleFirestoreError(e, FirestoreErrorHandler.OperationType.LIST, path);
            if (!includePendingForAdmin && cached != null) {
                callback.onSuccess(new ArrayList<>(cached));
            } else {
                callback.onError("Unable to load community reports.");
            }
        });
    }

    public void fetchMyCommunityReports(Callback<List<CloudModels.CommunityReport>> callback) {
        if (!isSignedIn()) {
            callback.onSuccess(new ArrayList<>());
            return;
        }
        String uid = requireUserId();
        String path = "weather_reports";
        db.collection(path).whereEqualTo("userId", uid).limit(30).get()
                .addOnSuccessListener(snaps -> {
                    List<CloudModels.CommunityReport> list = new ArrayList<>();
                    for (DocumentSnapshot d : snaps.getDocuments()) {
                        CloudModels.CommunityReport r = d.toObject(CloudModels.CommunityReport.class,
                                DocumentSnapshot.ServerTimestampBehavior.ESTIMATE);
                        if (r != null) {
                            r.createdAt = d.getTimestamp("createdAt", DocumentSnapshot.ServerTimestampBehavior.ESTIMATE);
                            r.updatedAt = d.getTimestamp("updatedAt", DocumentSnapshot.ServerTimestampBehavior.ESTIMATE);
                            list.add(r);
                        }
                    }
                    callback.onSuccess(list);
                })
                .addOnFailureListener(e -> {
                    FirestoreErrorHandler.handleFirestoreError(e, FirestoreErrorHandler.OperationType.LIST, path);
                    callback.onError("Unable to load your reports.");
                });
    }

    public void submitCommunityReport(CloudModels.CommunityReport report, Callback<String> callback) {
        if (!isSignedIn()) { callback.onError("Sign in required."); return; }
        FirebaseUser u = auth.getCurrentUser();
        String uid = requireUserId();
        DocumentReference ref = db.collection("weather_reports").document();
        String path = ref.getPath();

        Map<String, Object> map = new HashMap<>();
        map.put("userId", uid);
        map.put("authorName", u.getDisplayName() != null && !u.getDisplayName().isEmpty() ? u.getDisplayName() : "WeatherBird Observer");
        map.put("eventType", trimMax(report.eventType, 60));
        map.put("locationName", trimMax(report.locationName, 150));
        map.put("latitude", report.latitude);
        map.put("longitude", report.longitude);
        if (report.description != null && !report.description.trim().isEmpty()) {
            map.put("description", trimMax(report.description, 800));
        }
        if (report.temperatureC != null) {
            map.put("temperatureC", report.temperatureC);
        }
        if (report.photoUrl != null && !report.photoUrl.trim().isEmpty()) {
            map.put("photoUrl", trimMax(report.photoUrl, 600));
        }
        map.put("status", "PENDING");
        map.put("confirmCount", 0);
        map.put("disputeCount", 0);
        map.put("expiresAtMillis", computeExpirationMillis(report.eventType));
        map.put("createdAt", FieldValue.serverTimestamp());
        map.put("updatedAt", FieldValue.serverTimestamp());

        ref.set(map)
                .addOnSuccessListener(v -> callback.onSuccess(ref.getId()))
                .addOnFailureListener(e -> {
                    FirestoreErrorHandler.handleFirestoreError(e, FirestoreErrorHandler.OperationType.CREATE, path);
                    callback.onError("Failed to submit report.");
                });
    }

    public void voteOnReport(String reportId, int newConfirmCount, int newDisputeCount, Callback<Void> callback) {
        if (!isSignedIn()) { callback.onError("Sign in required."); return; }
        String path = "weather_reports/" + reportId;
        Map<String, Object> map = new HashMap<>();
        map.put("confirmCount", newConfirmCount);
        map.put("disputeCount", newDisputeCount);
        map.put("updatedAt", FieldValue.serverTimestamp());

        db.collection("weather_reports").document(reportId).update(map)
                .addOnSuccessListener(v -> callback.onSuccess(null))
                .addOnFailureListener(e -> {
                    FirestoreErrorHandler.handleFirestoreError(e, FirestoreErrorHandler.OperationType.UPDATE, path);
                    callback.onError("Vote could not be recorded.");
                });
    }

    public void moderateReport(String reportId, String newStatus, Callback<Void> callback) {
        if (!isSignedIn()) { callback.onError("Sign in required."); return; }
        String path = "weather_reports/" + reportId;
        Map<String, Object> map = new HashMap<>();
        map.put("status", newStatus);
        map.put("updatedAt", FieldValue.serverTimestamp());
        db.collection("weather_reports").document(reportId).update(map)
                .addOnSuccessListener(v -> {
                    invalidatePublicCaches();
                    writeAuditLog("MODERATE_REPORT_" + newStatus, "weather_reports", reportId, "Set report status to " + newStatus);
                    callback.onSuccess(null);
                })
                .addOnFailureListener(e -> {
                    FirestoreErrorHandler.handleFirestoreError(e, FirestoreErrorHandler.OperationType.UPDATE, path);
                    callback.onError("Moderation update failed.");
                });
    }

    public void deleteCommunityReport(String reportId, Callback<Void> callback) {
        if (!isSignedIn()) { callback.onError("Sign in required."); return; }
        if (reportId == null || reportId.trim().isEmpty()) { callback.onError("Invalid report ID."); return; }
        String path = "weather_reports/" + reportId;
        db.collection("weather_reports").document(reportId).delete()
                .addOnSuccessListener(v -> {
                    invalidatePublicCaches();
                    callback.onSuccess(null);
                })
                .addOnFailureListener(e -> {
                    FirestoreErrorHandler.handleFirestoreError(e, FirestoreErrorHandler.OperationType.DELETE, path);
                    callback.onError("Failed to delete report.");
                });
    }

    public void deleteAllCommunityReports(List<String> reportIds, Callback<Void> callback) {
        if (!isSignedIn()) { callback.onError("Sign in required."); return; }
        if (reportIds == null || reportIds.isEmpty()) { callback.onSuccess(null); return; }
        deleteDocumentsInBatches("weather_reports", reportIds, 0, new Callback<Void>() {
            @Override
            public void onSuccess(Void data) {
                invalidatePublicCaches();
                callback.onSuccess(null);
            }
            @Override
            public void onError(String message) {
                callback.onError(message);
            }
        });
    }

    // --- REAL-TIME COMMUNITY LIVE WEATHER CHAT ---

    public ListenerRegistration observeLiveChatMessages(int limit, Callback<List<CloudModels.LiveChatMessage>> callback) {
        if (!isSignedIn()) {
            callback.onSuccess(new ArrayList<>());
            return null;
        }
        String path = "live_chat_messages";
        return db.collection(path)
                .orderBy("createdAt", Query.Direction.DESCENDING)
                .limit(Math.max(10, Math.min(120, limit)))
                .addSnapshotListener((snaps, err) -> {
                    if (err != null) {
                        FirestoreErrorHandler.handleFirestoreError(err, FirestoreErrorHandler.OperationType.LIST, path);
                        callback.onError("Unable to load live chat messages.");
                        return;
                    }
                    List<CloudModels.LiveChatMessage> list = new ArrayList<>();
                    if (snaps != null) {
                        for (DocumentSnapshot d : snaps.getDocuments()) {
                            CloudModels.LiveChatMessage msg = d.toObject(CloudModels.LiveChatMessage.class,
                                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE);
                            if (msg != null) {
                                msg.createdAt = d.getTimestamp("createdAt", DocumentSnapshot.ServerTimestampBehavior.ESTIMATE);
                                list.add(msg);
                            }
                        }
                    }
                    // Reverse descending query results into natural oldest->newest chat order
                    java.util.Collections.reverse(list);
                    callback.onSuccess(list);
                });
    }

    public void sendLiveChatMessage(String text, String senderRole, String locationName, Callback<String> callback) {
        sendLiveChatMessage(text, null, senderRole, locationName, callback);
    }

    public void sendLiveChatMessage(String text, String imageData, String senderRole, String locationName, Callback<String> callback) {
        if (!isSignedIn()) {
            callback.onError("Sign in required.");
            return;
        }
        String cleanText = trimMax(text, 400);
        String cleanImage = (imageData != null && !imageData.trim().isEmpty()) ? imageData.trim() : null;
        if (cleanText.isEmpty() && cleanImage == null) {
            callback.onError("Message cannot be empty.");
            return;
        }
        if (cleanImage != null && cleanImage.length() > 260000) {
            callback.onError("Image is too large. Please choose a smaller photo.");
            return;
        }
        FirebaseUser u = auth.getCurrentUser();
        String uid = requireUserId();
        String safeRole = ("SUPER_ADMIN".equals(senderRole)
                || "ADMIN".equals(senderRole)
                || "METEOROLOGIST".equals(senderRole)
                || "WEATHER_OBSERVER".equals(senderRole)) ? senderRole : "USER";
        String displayName = resolveCurrentUserDisplayName(u);
        String photoUrl = resolveCurrentUserPhotoUrl(u);

        DocumentReference ref = db.collection("live_chat_messages").document();
        String path = ref.getPath();

        Map<String, Object> map = new HashMap<>();
        map.put("userId", uid);
        map.put("senderName", displayName);
        map.put("senderRole", safeRole);
        if (!photoUrl.isEmpty()) {
            map.put("senderPhotoUrl", photoUrl);
        }
        if (locationName != null && !locationName.trim().isEmpty()) {
            map.put("locationName", trimMax(locationName, 80));
        }
        map.put("text", cleanText);
        if (cleanImage != null) {
            map.put("imageData", cleanImage);
        }
        map.put("createdAt", FieldValue.serverTimestamp());

        ref.set(map)
                .addOnSuccessListener(v -> callback.onSuccess(ref.getId()))
                .addOnFailureListener(e -> {
                    FirestoreErrorHandler.handleFirestoreError(e, FirestoreErrorHandler.OperationType.CREATE, path);
                    callback.onError("Could not send message. Please try again.");
                });
    }

    private String resolveCurrentUserPhotoUrl(FirebaseUser u) {
        if (u == null || u.getPhotoUrl() == null) return "";
        String url = u.getPhotoUrl().toString().trim();
        if (url.startsWith("https://") && url.length() <= 600) {
            return url;
        }
        return "";
    }

    public void toggleLiveChatReaction(String messageId, String reactionKey, String currentUserReaction, Callback<Void> callback) {
        if (!isSignedIn()) {
            if (callback != null) callback.onError("Sign in required.");
            return;
        }
        if (messageId == null || messageId.trim().isEmpty()) {
            if (callback != null) callback.onError("Invalid message ID.");
            return;
        }
        if (!"LOVE".equals(reactionKey) && !"SAD".equals(reactionKey) && !"CARE".equals(reactionKey)
                && !"ANGRY".equals(reactionKey) && !"DISLIKE".equals(reactionKey) && !"LIKE".equals(reactionKey)) {
            if (callback != null) callback.onError("Invalid reaction.");
            return;
        }
        String uid = requireUserId();
        String path = "live_chat_messages/" + messageId;
        Object nextValue = reactionKey.equals(currentUserReaction) ? FieldValue.delete() : reactionKey;
        db.collection("live_chat_messages").document(messageId)
                .update("reactions." + uid, nextValue)
                .addOnSuccessListener(v -> {
                    if (callback != null) callback.onSuccess(null);
                })
                .addOnFailureListener(e -> {
                    FirestoreErrorHandler.handleFirestoreError(e, FirestoreErrorHandler.OperationType.UPDATE, path);
                    if (callback != null) callback.onError("Unable to update reaction.");
                });
    }

    public void deleteLiveChatMessage(String messageId, Callback<Void> callback) {
        if (!isSignedIn()) { callback.onError("Sign in required."); return; }
        if (messageId == null || messageId.trim().isEmpty()) { callback.onError("Invalid message ID."); return; }
        String path = "live_chat_messages/" + messageId;
        db.collection("live_chat_messages").document(messageId).delete()
                .addOnSuccessListener(v -> callback.onSuccess(null))
                .addOnFailureListener(e -> {
                    FirestoreErrorHandler.handleFirestoreError(e, FirestoreErrorHandler.OperationType.DELETE, path);
                    callback.onError("Unable to delete message.");
                });
    }

    // --- REAL-TIME LIVE CHAT PRESENCE (/live_chat_presence/{userId}) ---

    public void setLiveChatPresenceActive() {
        if (!isSignedIn()) return;
        FirebaseUser u = auth.getCurrentUser();
        String uid = requireUserId();
        String path = "live_chat_presence/" + uid;
        String photoUrl = resolveCurrentUserPhotoUrl(u);
        Map<String, Object> map = new HashMap<>();
        map.put("userId", uid);
        map.put("displayName", resolveCurrentUserDisplayName(u));
        if (!photoUrl.isEmpty()) {
            map.put("photoUrl", photoUrl);
        }
        map.put("active", true);
        map.put("lastSeenMillis", System.currentTimeMillis());
        map.put("lastSeenAt", FieldValue.serverTimestamp());

        db.collection("live_chat_presence").document(uid)
                .set(map)
                .addOnFailureListener(e ->
                        FirestoreErrorHandler.handleFirestoreError(e, FirestoreErrorHandler.OperationType.WRITE, path));
    }

    public void clearLiveChatPresence() {
        if (!isSignedIn()) return;
        String uid = requireUserId();
        db.collection("live_chat_presence").document(uid)
                .delete()
                .addOnFailureListener(e -> {
                    // Best-effort cleanup on screen exit; expired heartbeats auto-drop in 65s
                });
    }

    public ListenerRegistration observeLiveChatPresence(Callback<List<CloudModels.LiveChatPresence>> callback) {
        if (!isSignedIn()) {
            callback.onSuccess(new ArrayList<>());
            return null;
        }
        String path = "live_chat_presence";
        return db.collection(path)
                .whereEqualTo("active", true)
                .limit(200)
                .addSnapshotListener((snaps, err) -> {
                    if (err != null) {
                        FirestoreErrorHandler.handleFirestoreError(err, FirestoreErrorHandler.OperationType.LIST, path);
                        callback.onError("Unable to observe live presence.");
                        return;
                    }
                    List<CloudModels.LiveChatPresence> list = new ArrayList<>();
                    if (snaps != null) {
                        for (DocumentSnapshot d : snaps.getDocuments()) {
                            CloudModels.LiveChatPresence p = d.toObject(CloudModels.LiveChatPresence.class,
                                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE);
                            if (p != null) {
                                p.lastSeenAt = d.getTimestamp("lastSeenAt", DocumentSnapshot.ServerTimestampBehavior.ESTIMATE);
                                list.add(p);
                            }
                        }
                    }
                    callback.onSuccess(list);
                });
    }

    // --- LIVE CHAT READ RECEIPTS (/live_chat_read_receipts/{userId}) ---

    public void updateLiveChatReadReceipt(String lastSeenMessageId, long lastSeenMessageMillis) {
        if (!isSignedIn()) return;
        if (lastSeenMessageId == null || lastSeenMessageId.trim().isEmpty()) return;
        FirebaseUser u = auth.getCurrentUser();
        String uid = requireUserId();
        String path = "live_chat_read_receipts/" + uid;
        String photoUrl = resolveCurrentUserPhotoUrl(u);

        Map<String, Object> map = new HashMap<>();
        map.put("userId", uid);
        map.put("displayName", resolveCurrentUserDisplayName(u));
        if (!photoUrl.isEmpty()) {
            map.put("photoUrl", photoUrl);
        }
        map.put("lastSeenMessageId", trimMax(lastSeenMessageId, 128));
        map.put("lastSeenMessageMillis", Math.max(0L, lastSeenMessageMillis));
        map.put("seenAt", FieldValue.serverTimestamp());

        db.collection("live_chat_read_receipts").document(uid)
                .set(map)
                .addOnFailureListener(e ->
                        FirestoreErrorHandler.handleFirestoreError(e, FirestoreErrorHandler.OperationType.WRITE, path));
    }

    public ListenerRegistration observeLiveChatReadReceipts(Callback<List<CloudModels.LiveChatReadReceipt>> callback) {
        if (!isSignedIn()) {
            callback.onSuccess(new ArrayList<>());
            return null;
        }
        String path = "live_chat_read_receipts";
        return db.collection(path)
                .limit(150)
                .addSnapshotListener((snaps, err) -> {
                    if (err != null) {
                        FirestoreErrorHandler.handleFirestoreError(err, FirestoreErrorHandler.OperationType.LIST, path);
                        callback.onError("Unable to observe read receipts.");
                        return;
                    }
                    List<CloudModels.LiveChatReadReceipt> list = new ArrayList<>();
                    if (snaps != null) {
                        for (DocumentSnapshot d : snaps.getDocuments()) {
                            CloudModels.LiveChatReadReceipt r = d.toObject(CloudModels.LiveChatReadReceipt.class,
                                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE);
                            if (r != null) {
                                r.seenAt = d.getTimestamp("seenAt", DocumentSnapshot.ServerTimestampBehavior.ESTIMATE);
                                list.add(r);
                            }
                        }
                    }
                    callback.onSuccess(list);
                });
    }

    // --- LIVE CHAT MESSAGE REPORTING & ADMIN MODERATION (/live_chat_reports/{reportId}) ---

    public void reportLiveChatMessage(CloudModels.LiveChatMessage msg, String reason, Callback<String> callback) {
        if (!isSignedIn()) {
            callback.onError("Sign in required.");
            return;
        }
        if (msg == null || msg.id == null || msg.id.trim().isEmpty()) {
            callback.onError("Invalid message.");
            return;
        }
        FirebaseUser u = auth.getCurrentUser();
        String uid = requireUserId();
        String cleanReason = trimMax(reason, 300);
        if (cleanReason.isEmpty()) {
            cleanReason = "Inappropriate content";
        }
        DocumentReference ref = db.collection("live_chat_reports").document();
        String path = ref.getPath();

        Map<String, Object> map = new HashMap<>();
        map.put("messageId", trimMax(msg.id, 128));
        map.put("messageText", trimMax(msg.text != null ? msg.text : "", 400));
        map.put("hasImage", msg.imageData != null && !msg.imageData.trim().isEmpty());
        map.put("senderId", trimMax(msg.userId != null && !msg.userId.trim().isEmpty() ? msg.userId : "unknown", 128));
        map.put("senderName", trimMax(msg.senderName != null && !msg.senderName.trim().isEmpty() ? msg.senderName : "Kaktarua Member", 80));
        map.put("reporterId", uid);
        map.put("reporterName", resolveCurrentUserDisplayName(u));
        if (u.getEmail() != null && !u.getEmail().trim().isEmpty()) {
            map.put("reporterEmail", trimMax(u.getEmail(), 200));
        }
        map.put("reason", cleanReason);
        map.put("status", "PENDING");
        map.put("createdAt", FieldValue.serverTimestamp());
        map.put("updatedAt", FieldValue.serverTimestamp());

        ref.set(map)
                .addOnSuccessListener(v -> callback.onSuccess(ref.getId()))
                .addOnFailureListener(e -> {
                    FirestoreErrorHandler.handleFirestoreError(e, FirestoreErrorHandler.OperationType.CREATE, path);
                    callback.onError("Could not submit report. Please try again.");
                });
    }

    public void fetchLiveChatReports(Callback<List<CloudModels.LiveChatReport>> callback) {
        if (!isSignedIn()) {
            callback.onSuccess(new ArrayList<>());
            return;
        }
        String path = "live_chat_reports";
        db.collection(path)
                .limit(60)
                .get()
                .addOnSuccessListener(snaps -> {
                    List<CloudModels.LiveChatReport> list = new ArrayList<>();
                    for (DocumentSnapshot d : snaps.getDocuments()) {
                        CloudModels.LiveChatReport r = d.toObject(CloudModels.LiveChatReport.class,
                                DocumentSnapshot.ServerTimestampBehavior.ESTIMATE);
                        if (r != null) {
                            r.createdAt = d.getTimestamp("createdAt", DocumentSnapshot.ServerTimestampBehavior.ESTIMATE);
                            r.updatedAt = d.getTimestamp("updatedAt", DocumentSnapshot.ServerTimestampBehavior.ESTIMATE);
                            list.add(r);
                        }
                    }
                    // Pending reports first, then newest first
                    list.sort((a, b) -> {
                        boolean aPending = "PENDING".equalsIgnoreCase(a.status);
                        boolean bPending = "PENDING".equalsIgnoreCase(b.status);
                        if (aPending != bPending) return aPending ? -1 : 1;
                        long ta = a.createdAt != null ? a.createdAt.toDate().getTime() : 0L;
                        long tb = b.createdAt != null ? b.createdAt.toDate().getTime() : 0L;
                        return Long.compare(tb, ta);
                    });
                    callback.onSuccess(list);
                })
                .addOnFailureListener(e -> {
                    FirestoreErrorHandler.handleFirestoreError(e, FirestoreErrorHandler.OperationType.LIST, path);
                    callback.onError("Unable to load chat reports.");
                });
    }

    public void updateLiveChatReportStatus(String reportId, String newStatus, Callback<Void> callback) {
        if (!isSignedIn()) { callback.onError("Sign in required."); return; }
        String uid = requireUserId();
        String path = "live_chat_reports/" + reportId;
        Map<String, Object> map = new HashMap<>();
        map.put("status", newStatus);
        map.put("reviewedBy", uid);
        map.put("updatedAt", FieldValue.serverTimestamp());

        db.collection("live_chat_reports").document(reportId).update(map)
                .addOnSuccessListener(v -> {
                    writeAuditLog("CHAT_REPORT_" + newStatus, "live_chat_reports", reportId, "Marked chat report " + newStatus);
                    callback.onSuccess(null);
                })
                .addOnFailureListener(e -> {
                    FirestoreErrorHandler.handleFirestoreError(e, FirestoreErrorHandler.OperationType.UPDATE, path);
                    callback.onError("Unable to update chat report.");
                });
    }

    public void deleteLiveChatReport(String reportId, Callback<Void> callback) {
        if (!isSignedIn()) { callback.onError("Sign in required."); return; }
        if (reportId == null || reportId.trim().isEmpty()) { callback.onError("Invalid report ID."); return; }
        String path = "live_chat_reports/" + reportId;
        db.collection("live_chat_reports").document(reportId).delete()
                .addOnSuccessListener(v -> callback.onSuccess(null))
                .addOnFailureListener(e -> {
                    FirestoreErrorHandler.handleFirestoreError(e, FirestoreErrorHandler.OperationType.DELETE, path);
                    callback.onError("Failed to delete chat report.");
                });
    }

    public void deleteAllLiveChatReports(List<String> reportIds, Callback<Void> callback) {
        if (!isSignedIn()) { callback.onError("Sign in required."); return; }
        if (reportIds == null || reportIds.isEmpty()) { callback.onSuccess(null); return; }
        deleteDocumentsInBatches("live_chat_reports", reportIds, 0, callback);
    }

    private String resolveCurrentUserDisplayName(FirebaseUser u) {
        if (u == null) return "Kaktarua Member";
        if (u.getDisplayName() != null && !u.getDisplayName().trim().isEmpty()) {
            return trimMax(u.getDisplayName(), 80);
        }
        if (u.getEmail() != null && u.getEmail().contains("@")) {
            return trimMax(u.getEmail().substring(0, u.getEmail().indexOf('@')), 80);
        }
        return "Kaktarua Member";
    }

    // --- ADMIN ROLES, API CONFIG & AUDIT LOGS ---

    public void fetchAdminRoles(Callback<List<CloudModels.AdminRoleRecord>> callback) {
        if (!isSignedIn()) { callback.onError("Sign in required."); return; }
        String path = "admin_roles";
        db.collection(path).limit(50).get()
                .addOnSuccessListener(snaps -> {
                    List<CloudModels.AdminRoleRecord> list = new ArrayList<>();
                    for (DocumentSnapshot d : snaps.getDocuments()) {
                        CloudModels.AdminRoleRecord r = d.toObject(CloudModels.AdminRoleRecord.class,
                                DocumentSnapshot.ServerTimestampBehavior.ESTIMATE);
                        if (r != null) list.add(r);
                    }
                    callback.onSuccess(list);
                })
                .addOnFailureListener(e -> {
                    FirestoreErrorHandler.handleFirestoreError(e, FirestoreErrorHandler.OperationType.LIST, path);
                    callback.onError("Unable to load roles (Super Admin required).");
                });
    }

    public void assignRoleByEmail(String rawEmail, String displayName, String role, Callback<Void> callback) {
        assignRoleByEmail(rawEmail, displayName, role, null, callback);
    }

    public void assignRoleByEmail(String rawEmail, String displayName, String role,
                                  Map<String, Boolean> customPermissions, Callback<Void> callback) {
        if (!isSignedIn()) { callback.onError("Sign in required."); return; }
        String normalizedEmail = rawEmail != null ? rawEmail.trim().toLowerCase(java.util.Locale.ROOT) : "";
        if (normalizedEmail.isEmpty() || !normalizedEmail.matches("^[a-z0-9._%+\\-]+@[a-z0-9.\\-]+\\.[a-z]{2,}$")) {
            callback.onError("Please enter a valid Gmail address.");
            return;
        }
        String effectiveName = (displayName != null && !displayName.trim().isEmpty())
                ? displayName.trim()
                : normalizedEmail.substring(0, normalizedEmail.indexOf('@'));
        assignRole(normalizedEmail, normalizedEmail, effectiveName, role, customPermissions, callback);
    }

    public void assignRole(String targetDocKey, String email, String displayName, String role, Callback<Void> callback) {
        assignRole(targetDocKey, email, displayName, role, null, callback);
    }

    public void assignRole(String targetDocKey, String email, String displayName, String role,
                           Map<String, Boolean> customPermissions, Callback<Void> callback) {
        if (!isSignedIn()) { callback.onError("Sign in required."); return; }
        String actorUid = requireUserId();
        String path = "admin_roles/" + targetDocKey;
        DocumentReference ref = db.collection("admin_roles").document(targetDocKey);

        Map<String, Boolean> sanitizedCustom = (!"SUPER_ADMIN".equals(role) && customPermissions != null)
                ? com.example.ui.common.RolePermissionManager.sanitizeSingleUserPerms(customPermissions, role)
                : null;

        ref.get().addOnSuccessListener(existingSnap -> {
            Map<String, Object> map = new HashMap<>();
            map.put("email", trimMax(email, 200));
            if (displayName != null && !displayName.isEmpty()) map.put("displayName", trimMax(displayName, 100));
            map.put("role", role);
            map.put("assignedBy", actorUid);
            map.put("updatedAt", FieldValue.serverTimestamp());

            if (existingSnap.exists()) {
                if (sanitizedCustom != null) {
                    map.put("customPermissions", sanitizedCustom);
                } else {
                    map.put("customPermissions", FieldValue.delete());
                }
                ref.update(map)
                        .addOnSuccessListener(v -> {
                            writeAuditLog("ASSIGN_ROLE", "admin_roles", targetDocKey,
                                    "Updated role to " + role + (sanitizedCustom != null ? " (custom access)" : "") + " for " + email);
                            callback.onSuccess(null);
                        })
                        .addOnFailureListener(e -> {
                            FirestoreErrorHandler.handleFirestoreError(e, FirestoreErrorHandler.OperationType.UPDATE, path);
                            callback.onError("Role update failed (Super Admin required).");
                        });
            } else {
                map.put("userId", targetDocKey);
                if (sanitizedCustom != null) {
                    map.put("customPermissions", sanitizedCustom);
                }
                map.put("createdAt", FieldValue.serverTimestamp());
                ref.set(map)
                        .addOnSuccessListener(v -> {
                            writeAuditLog("ASSIGN_ROLE", "admin_roles", targetDocKey,
                                    "Assigned " + role + (sanitizedCustom != null ? " (custom access)" : "") + " to " + email);
                            callback.onSuccess(null);
                        })
                        .addOnFailureListener(e -> {
                            FirestoreErrorHandler.handleFirestoreError(e, FirestoreErrorHandler.OperationType.CREATE, path);
                            callback.onError("Role assignment failed (Super Admin required).");
                        });
            }
        }).addOnFailureListener(e -> {
            FirestoreErrorHandler.handleFirestoreError(e, FirestoreErrorHandler.OperationType.GET, path);
            callback.onError("Role assignment failed (Super Admin required).");
        });
    }

    public void revokeRole(String targetDocKey, String email, Callback<Void> callback) {
        if (!isSignedIn()) { callback.onError("Sign in required."); return; }
        String path = "admin_roles/" + targetDocKey;
        db.collection("admin_roles").document(targetDocKey).delete()
                .addOnSuccessListener(v -> {
                    writeAuditLog("REVOKE_ROLE", "admin_roles", targetDocKey, "Revoked role for " + email);
                    callback.onSuccess(null);
                })
                .addOnFailureListener(e -> {
                    FirestoreErrorHandler.handleFirestoreError(e, FirestoreErrorHandler.OperationType.DELETE, path);
                    callback.onError("Failed to remove role (Super Admin required).");
                });
    }

    public void fetchAuditLogs(boolean isSuperAdmin, Callback<List<CloudModels.AuditLogEntry>> callback) {
        if (!isSignedIn()) { callback.onError("Sign in required."); return; }
        String uid = requireUserId();
        String path = "audit_logs";
        Query q = isSuperAdmin
                ? db.collection(path).limit(60)
                : db.collection(path).whereEqualTo("actorId", uid).limit(60);

        q.get().addOnSuccessListener(snaps -> {
            List<CloudModels.AuditLogEntry> list = new ArrayList<>();
            for (DocumentSnapshot d : snaps.getDocuments()) {
                CloudModels.AuditLogEntry e = d.toObject(CloudModels.AuditLogEntry.class,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE);
                if (e != null) {
                    e.createdAt = d.getTimestamp("createdAt", DocumentSnapshot.ServerTimestampBehavior.ESTIMATE);
                    list.add(e);
                }
            }
            list.sort((a, b) -> {
                long ta = a.createdAt != null ? a.createdAt.toDate().getTime() : 0L;
                long tb = b.createdAt != null ? b.createdAt.toDate().getTime() : 0L;
                return Long.compare(tb, ta);
            });
            callback.onSuccess(list);
        }).addOnFailureListener(e -> {
            FirestoreErrorHandler.handleFirestoreError(e, FirestoreErrorHandler.OperationType.LIST, path);
            callback.onError("Unable to load audit logs.");
        });
    }

    public void deleteAuditLog(String logId, Callback<Void> callback) {
        if (!isSignedIn()) { callback.onError("Sign in required."); return; }
        if (logId == null || logId.trim().isEmpty()) { callback.onError("Invalid audit log ID."); return; }
        String path = "audit_logs/" + logId;
        db.collection("audit_logs").document(logId).delete()
                .addOnSuccessListener(v -> callback.onSuccess(null))
                .addOnFailureListener(e -> {
                    FirestoreErrorHandler.handleFirestoreError(e, FirestoreErrorHandler.OperationType.DELETE, path);
                    callback.onError("Unable to delete audit log (Super Admin required).");
                });
    }

    public void deleteAllAuditLogs(List<String> logIds, Callback<Void> callback) {
        if (!isSignedIn()) { callback.onError("Sign in required."); return; }
        if (logIds == null || logIds.isEmpty()) { callback.onSuccess(null); return; }
        deleteDocumentsInBatches("audit_logs", logIds, 0, callback);
    }

    private void deleteDocumentsInBatches(String collection, List<String> ids, int startIndex, Callback<Void> callback) {
        if (startIndex >= ids.size()) {
            callback.onSuccess(null);
            return;
        }
        int end = Math.min(ids.size(), startIndex + 450);
        com.google.firebase.firestore.WriteBatch batch = db.batch();
        int queued = 0;
        for (int i = startIndex; i < end; i++) {
            String docId = ids.get(i);
            if (docId != null && !docId.trim().isEmpty()) {
                batch.delete(db.collection(collection).document(docId));
                queued++;
            }
        }
        if (queued == 0) {
            deleteDocumentsInBatches(collection, ids, end, callback);
            return;
        }
        batch.commit()
                .addOnSuccessListener(v -> deleteDocumentsInBatches(collection, ids, end, callback))
                .addOnFailureListener(e -> {
                    FirestoreErrorHandler.handleFirestoreError(e, FirestoreErrorHandler.OperationType.DELETE, collection);
                    callback.onError("Bulk delete failed (Super Admin required).");
                });
    }

    public void writeAuditLog(String action, String targetCollection, String targetId, String details) {
        if (!isSignedIn()) return;
        FirebaseUser u = auth.getCurrentUser();
        DocumentReference ref = db.collection("audit_logs").document();
        String path = ref.getPath();

        Map<String, Object> map = new HashMap<>();
        map.put("actorId", u.getUid());
        map.put("actorEmail", u.getEmail() != null ? u.getEmail() : u.getUid());
        map.put("action", trimMax(action, 80));
        map.put("targetCollection", trimMax(targetCollection, 80));
        map.put("targetId", trimMax(targetId, 128));
        map.put("details", trimMax(details, 1000));
        map.put("createdAt", FieldValue.serverTimestamp());

        ref.set(map).addOnFailureListener(e ->
                FirestoreErrorHandler.handleFirestoreError(e, FirestoreErrorHandler.OperationType.CREATE, path));
    }

    // --- REMOTE APP RELEASE & FORCE UPDATE POLICY ---

    /**
     * Reads /app_config/release (public single non-PII config document) so BOTH signed-in and
     * guest users on older APK versions immediately receive mandatory or optional update prompts.
     */
    public void fetchAppReleaseConfig(Callback<CloudModels.AppReleaseConfig> callback) {
        fetchAppReleaseConfig(false, callback);
    }

    /**
     * Reads /app_config/release directly from Firestore Server (with graceful default/cache fallback
     * when offline) so newly published force-update policies take effect immediately without being
     * masked by stale local Firestore cache.
     */
    public void fetchAppReleaseConfig(boolean forceFresh, Callback<CloudModels.AppReleaseConfig> callback) {
        long now = System.currentTimeMillis();
        if (!forceFresh && cachedReleaseConfigAt > 0L && (now - cachedReleaseConfigAt) < TTL_RELEASE_CONFIG_MS) {
            callback.onSuccess(cachedReleaseConfig);
            return;
        }
        String path = "app_config/release";
        DocumentReference ref = db.collection("app_config").document("release");
        ref.get(Source.SERVER)
                .addOnSuccessListener(snap -> deliverReleaseConfig(snap, callback))
                .addOnFailureListener(serverErr -> ref.get()
                        .addOnSuccessListener(snap -> deliverReleaseConfig(snap, callback))
                        .addOnFailureListener(e -> {
                            FirestoreErrorHandler.handleFirestoreError(e, FirestoreErrorHandler.OperationType.GET, path);
                            callback.onError("Unable to check app update config.");
                        }));
    }

    private void deliverReleaseConfig(
            DocumentSnapshot snap,
            Callback<CloudModels.AppReleaseConfig> callback
    ) {
        CloudModels.AppReleaseConfig cfg = null;
        if (snap != null && snap.exists()) {
            cfg = snap.toObject(
                    CloudModels.AppReleaseConfig.class,
                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
            );
        }
        cachedReleaseConfig = cfg;
        cachedReleaseConfigAt = System.currentTimeMillis();
        callback.onSuccess(cfg);
    }

    /**
     * Admin-only write to /app_config/release. Preserves immutable createdAt on updates and
     * enforces exact schema parity with firestore.rules.
     */
    public void saveAppReleaseConfig(CloudModels.AppReleaseConfig config, Callback<Void> callback) {
        if (!isSignedIn()) {
            callback.onError("Sign in required.");
            return;
        }
        String uid = requireUserId();
        int latestCode = Math.max(1, Math.min(100000, config.latestVersionCode));
        int minCode = Math.max(1, Math.min(latestCode, config.minRequiredVersionCode));
        String versionName = trimMax(config.latestVersionName, 32);
        if (versionName.isEmpty()) versionName = latestCode + ".0";
        String url = trimMax(config.downloadUrl, 500);
        if (!url.startsWith("https://") && !url.startsWith("http://")) {
            callback.onError("Download URL must start with https:// or http://");
            return;
        }
        String msgBn = trimMax(config.messageBn, 1000);
        if (msgBn.isEmpty()) {
            msgBn = "নতুন ভার্সন উপলব্ধ হয়েছে। নিরবচ্ছিন্ন সেবা পেতে এখনই আপডেট করুন।";
        }
        String msgEn = trimMax(config.messageEn, 1000);
        if (msgEn.isEmpty()) {
            msgEn = "A new version is available. Please update now to continue using Kaktarua.";
        }

        String path = "app_config/release";
        DocumentReference ref = db.collection("app_config").document("release");

        Map<String, Object> map = new HashMap<>();
        map.put("latestVersionCode", latestCode);
        map.put("minRequiredVersionCode", minCode);
        map.put("latestVersionName", versionName);
        map.put("forceUpdate", config.forceUpdate);
        map.put("downloadUrl", url);
        if (config.titleBn != null && !config.titleBn.trim().isEmpty()) {
            map.put("titleBn", trimMax(config.titleBn, 120));
        }
        if (config.titleEn != null && !config.titleEn.trim().isEmpty()) {
            map.put("titleEn", trimMax(config.titleEn, 120));
        }
        map.put("messageBn", msgBn);
        map.put("messageEn", msgEn);
        map.put("updatedBy", uid);
        map.put("updatedAt", FieldValue.serverTimestamp());

        final String auditSummary = "v" + versionName + " (code " + latestCode + ", min " + minCode
                + ", force=" + config.forceUpdate + ")";

        ref.get().addOnSuccessListener(existing -> {
            if (existing != null && existing.exists()) {
                ref.update(map)
                        .addOnSuccessListener(v -> {
                            invalidatePublicCaches();
                            writeAuditLog("UPDATE_APP_RELEASE", "app_config", "release", "Updated release policy: " + auditSummary);
                            callback.onSuccess(null);
                        })
                        .addOnFailureListener(e -> {
                            FirestoreErrorHandler.handleFirestoreError(e, FirestoreErrorHandler.OperationType.UPDATE, path);
                            callback.onError(e.getLocalizedMessage() != null ? e.getLocalizedMessage() : "Update failed (Admin required).");
                        });
            } else {
                map.put("createdAt", FieldValue.serverTimestamp());
                ref.set(map)
                        .addOnSuccessListener(v -> {
                            invalidatePublicCaches();
                            writeAuditLog("UPDATE_APP_RELEASE", "app_config", "release", "Published release policy: " + auditSummary);
                            callback.onSuccess(null);
                        })
                        .addOnFailureListener(e -> {
                            FirestoreErrorHandler.handleFirestoreError(e, FirestoreErrorHandler.OperationType.CREATE, path);
                            callback.onError(e.getLocalizedMessage() != null ? e.getLocalizedMessage() : "Publish failed (Admin required).");
                        });
            }
        }).addOnFailureListener(e -> {
            FirestoreErrorHandler.handleFirestoreError(e, FirestoreErrorHandler.OperationType.GET, path);
            callback.onError("Unable to reach cloud config.");
        });
    }

    // --- REAL-TIME CLOUD LIVE CONTROL & GLOBAL APP KILL-SWITCH ---

    /**
     * Subscribes to /app_config/live_control in real time so emergency shutdowns, live banners,
     * feature flags, and cloud URLs take effect within ~1 second without any APK update.
     */
    public ListenerRegistration listenAppLiveControl(Callback<CloudModels.AppLiveControlConfig> callback) {
        final String path = "app_config/live_control";
        return db.collection("app_config").document("live_control")
                .addSnapshotListener((snap, err) -> {
                    if (err != null) {
                        FirestoreErrorHandler.handleFirestoreError(err, FirestoreErrorHandler.OperationType.GET, path);
                        callback.onError("Unable to sync live control.");
                        return;
                    }
                    CloudModels.AppLiveControlConfig cfg = null;
                    if (snap != null && snap.exists()) {
                        cfg = snap.toObject(
                                CloudModels.AppLiveControlConfig.class,
                                DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                        );
                    }
                    callback.onSuccess(cfg != null ? cfg : new CloudModels.AppLiveControlConfig());
                });
    }

    /**
     * One-shot fetch of /app_config/live_control (used by Admin Live Control screen and Shutdown Retry button).
     */
    public void fetchAppLiveControl(Callback<CloudModels.AppLiveControlConfig> callback) {
        final String path = "app_config/live_control";
        db.collection("app_config").document("live_control")
                .get()
                .addOnSuccessListener(snap -> {
                    CloudModels.AppLiveControlConfig cfg = null;
                    if (snap != null && snap.exists()) {
                        cfg = snap.toObject(
                                CloudModels.AppLiveControlConfig.class,
                                DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                        );
                    }
                    callback.onSuccess(cfg != null ? cfg : new CloudModels.AppLiveControlConfig());
                })
                .addOnFailureListener(e -> {
                    FirestoreErrorHandler.handleFirestoreError(e, FirestoreErrorHandler.OperationType.GET, path);
                    callback.onError("Unable to load live control config.");
                });
    }

    /**
     * Admin-only save to /app_config/live_control. Enforces exact firestore.rules schema parity,
     * preserves immutable createdAt on update, and records an audit log entry.
     */
    public void saveAppLiveControl(CloudModels.AppLiveControlConfig cfg, Callback<Void> callback) {
        if (!isSignedIn()) {
            callback.onError("Sign in required.");
            return;
        }
        String uid = requireUserId();
        String sev = (cfg.bannerSeverity != null) ? cfg.bannerSeverity.trim().toUpperCase(java.util.Locale.US) : "INFO";
        if (!"INFO".equals(sev) && !"WARNING".equals(sev) && !"EMERGENCY".equals(sev)) {
            sev = "INFO";
        }

        String supportUrl = sanitizeOptionalUrl(cfg.shutdownSupportUrl, 500);
        if (supportUrl == null) { callback.onError("Support URL must start with https:// or http://"); return; }
        String bannerUrl = sanitizeOptionalUrl(cfg.bannerActionUrl, 500);
        if (bannerUrl == null) { callback.onError("Banner URL must start with https:// or http://"); return; }
        String downloadUrl = sanitizeOptionalUrl(cfg.appDownloadUrl, 500);
        if (downloadUrl == null) { callback.onError("Download URL must start with https:// or http://"); return; }
        String webUrl = sanitizeOptionalUrl(cfg.websiteUrl, 500);
        if (webUrl == null) { callback.onError("Website URL must start with https:// or http://"); return; }
        String radarUrl = sanitizeOptionalUrl(cfg.customRadarUrl, 1500);
        if (radarUrl == null) { callback.onError("Custom Radar URL must start with https:// or http://"); return; }

        final String path = "app_config/live_control";
        DocumentReference ref = db.collection("app_config").document("live_control");

        Map<String, Object> map = new HashMap<>();
        map.put("appShutdownEnabled", cfg.appShutdownEnabled);
        map.put("shutdownTitleBn", trimMax(cfg.shutdownTitleBn, 120));
        map.put("shutdownTitleEn", trimMax(cfg.shutdownTitleEn, 120));
        map.put("shutdownMessageBn", trimMax(cfg.shutdownMessageBn, 1000));
        map.put("shutdownMessageEn", trimMax(cfg.shutdownMessageEn, 1000));
        map.put("shutdownSupportUrl", supportUrl);

        map.put("bannerEnabled", cfg.bannerEnabled);
        map.put("bannerSeverity", sev);
        map.put("bannerTitleBn", trimMax(cfg.bannerTitleBn, 140));
        map.put("bannerTitleEn", trimMax(cfg.bannerTitleEn, 140));
        map.put("bannerBodyBn", trimMax(cfg.bannerBodyBn, 600));
        map.put("bannerBodyEn", trimMax(cfg.bannerBodyEn, 600));
        map.put("bannerActionUrl", bannerUrl);

        map.put("aiAssistantEnabled", cfg.aiAssistantEnabled);
        map.put("communityReportsEnabled", cfg.communityReportsEnabled);
        map.put("seedNurseryEnabled", cfg.seedNurseryEnabled);
        map.put("weatherCardsEnabled", cfg.weatherCardsEnabled);
        map.put("agricultureEnabled", cfg.agricultureEnabled);
        map.put("radarMapEnabled", cfg.radarMapEnabled);

        map.put("appDownloadUrl", downloadUrl);
        map.put("websiteUrl", webUrl);

        map.put("customRadarEnabled", cfg.customRadarEnabled);
        map.put("customRadarNameBn", trimMax(cfg.customRadarNameBn, 60));
        map.put("customRadarNameEn", trimMax(cfg.customRadarNameEn, 60));
        map.put("customRadarUrl", radarUrl);

        map.put("updatedBy", uid);
        map.put("updatedAt", FieldValue.serverTimestamp());

        final String summary = "shutdown=" + cfg.appShutdownEnabled
                + ", banner=" + cfg.bannerEnabled
                + ", ai=" + cfg.aiAssistantEnabled
                + ", community=" + cfg.communityReportsEnabled
                + ", seeds=" + cfg.seedNurseryEnabled
                + ", customRadar=" + cfg.customRadarEnabled;

        ref.get().addOnSuccessListener(existing -> {
            if (existing != null && existing.exists()) {
                ref.update(map)
                        .addOnSuccessListener(v -> {
                            writeAuditLog("UPDATE_LIVE_CONTROL", "app_config", "live_control", "Updated live control: " + summary);
                            callback.onSuccess(null);
                        })
                        .addOnFailureListener(e -> {
                            FirestoreErrorHandler.handleFirestoreError(e, FirestoreErrorHandler.OperationType.UPDATE, path);
                            callback.onError(e.getLocalizedMessage() != null ? e.getLocalizedMessage() : "Update failed (Admin required).");
                        });
            } else {
                map.put("createdAt", FieldValue.serverTimestamp());
                ref.set(map)
                        .addOnSuccessListener(v -> {
                            writeAuditLog("UPDATE_LIVE_CONTROL", "app_config", "live_control", "Published live control: " + summary);
                            callback.onSuccess(null);
                        })
                        .addOnFailureListener(e -> {
                            FirestoreErrorHandler.handleFirestoreError(e, FirestoreErrorHandler.OperationType.CREATE, path);
                            callback.onError(e.getLocalizedMessage() != null ? e.getLocalizedMessage() : "Publish failed (Admin required).");
                        });
            }
        }).addOnFailureListener(e -> {
            FirestoreErrorHandler.handleFirestoreError(e, FirestoreErrorHandler.OperationType.GET, path);
            callback.onError("Unable to reach cloud config.");
        });
    }

    private String sanitizeOptionalUrl(String raw, int maxLen) {
        String trimmed = trimMax(raw, maxLen);
        if (trimmed.isEmpty()) return "";
        if (trimmed.startsWith("https://") || trimmed.startsWith("http://")) {
            return trimmed;
        }
        return null;
    }

    // --- USER FEEDBACK & BUG REPORTING ---

    public void submitUserFeedback(String category, String message, String locationName, Callback<String> callback) {
        if (!isSignedIn()) {
            callback.onError("SIGN_IN_REQUIRED");
            return;
        }
        FirebaseUser u = auth.getCurrentUser();
        String uid = requireUserId();
        String safeCategory = ("BUG".equals(category) || "FEATURE".equals(category)
                || "DATA_ACCURACY".equals(category)) ? category : "GENERAL";
        String safeMessage = trimMax(message, 1500);
        if (safeMessage.length() < 5) {
            callback.onError("Message is too short.");
            return;
        }

        DocumentReference ref = db.collection("feedback_reports").document();
        String path = ref.getPath();

        Map<String, Object> map = new HashMap<>();
        map.put("userId", uid);
        if (u.getEmail() != null && !u.getEmail().trim().isEmpty()) {
            map.put("userEmail", trimMax(u.getEmail(), 200));
        }
        map.put("category", safeCategory);
        map.put("message", safeMessage);
        String deviceModel = (android.os.Build.MANUFACTURER != null ? android.os.Build.MANUFACTURER : "")
                + " " + (android.os.Build.MODEL != null ? android.os.Build.MODEL : "");
        map.put("deviceModel", trimMax(deviceModel.trim(), 120));
        map.put("androidVersion", trimMax("Android " + android.os.Build.VERSION.RELEASE + " (API " + android.os.Build.VERSION.SDK_INT + ")", 40));
        map.put("appVersion", trimMax(BuildConfig.VERSION_NAME + " (" + BuildConfig.VERSION_CODE + ")", 32));
        if (locationName != null && !locationName.trim().isEmpty()) {
            map.put("locationName", trimMax(locationName, 120));
        }
        map.put("createdAt", FieldValue.serverTimestamp());

        ref.set(map)
                .addOnSuccessListener(v -> callback.onSuccess(ref.getId()))
                .addOnFailureListener(e -> {
                    FirestoreErrorHandler.handleFirestoreError(e, FirestoreErrorHandler.OperationType.CREATE, path);
                    callback.onError(e.getLocalizedMessage() != null ? e.getLocalizedMessage() : "Unable to submit feedback.");
                });
    }

    // --- PERMANENT ACCOUNT DELETION (PLAY STORE COMPLIANCE & USER PRIVACY) ---

    public void deleteCurrentUserAccount(Context context, Callback<Void> callback) {
        FirebaseUser user = auth.getCurrentUser();
        if (user == null) {
            callback.onError("Not signed in.");
            return;
        }
        String uid = user.getUid();
        DocumentReference userDoc = db.collection("users").document(uid);

        // Clean up user-owned deletable subcollections first (saved_locations, agriculture_profiles, ai_chats)
        deleteSubcollectionBestEffort(userDoc, "saved_locations", () ->
                deleteSubcollectionBestEffort(userDoc, "agriculture_profiles", () ->
                        deleteSubcollectionBestEffort(userDoc, "ai_chats", () -> {
                            // Delete main user profile doc, then delete Firebase Auth account
                            userDoc.delete().addOnCompleteListener(docTask -> {
                                user.delete().addOnSuccessListener(v -> {
                                    invalidatePublicCaches();
                                    lastSyncedProfileFingerprint = "";
                                    lastSyncedProfileAt = 0L;
                                    com.example.data.ai.AiQuotaManager.onAccountChanged(context);
                                    callback.onSuccess(null);
                                }).addOnFailureListener(err -> {
                                    String msg = err != null && err.getMessage() != null ? err.getMessage() : "Account deletion failed.";
                                    if (err instanceof com.google.firebase.auth.FirebaseAuthRecentLoginRequiredException
                                            || msg.toLowerCase(java.util.Locale.US).contains("recent")) {
                                        callback.onError("RECENT_LOGIN_REQUIRED");
                                    } else {
                                        callback.onError(msg);
                                    }
                                });
                            });
                        })
                )
        );
    }

    private void deleteSubcollectionBestEffort(DocumentReference userDoc, String subcollection, Runnable onDone) {
        userDoc.collection(subcollection).limit(100).get()
                .addOnSuccessListener(snaps -> {
                    if (snaps == null || snaps.isEmpty()) {
                        onDone.run();
                        return;
                    }
                    com.google.firebase.firestore.WriteBatch batch = db.batch();
                    for (DocumentSnapshot doc : snaps.getDocuments()) {
                        batch.delete(doc.getReference());
                    }
                    batch.commit().addOnCompleteListener(t -> onDone.run());
                })
                .addOnFailureListener(e -> onDone.run());
    }

    private long computeExpirationMillis(String eventType) {
        long now = System.currentTimeMillis();
        if (eventType == null) return now + 3 * 3600_000L;
        String lower = eventType.toLowerCase();
        if (lower.contains("flood") || lower.contains("waterlog")) return now + 24 * 3600_000L;
        if (lower.contains("fog")) return now + 6 * 3600_000L;
        if (lower.contains("lightning") || lower.contains("thunder") || lower.contains("hail")) return now + 2 * 3600_000L;
        return now + 4 * 3600_000L;
    }

    private String trimMax(String input, int maxLen) {
        if (input == null) return "";
        String trimmed = input.trim();
        return trimmed.length() <= maxLen ? trimmed : trimmed.substring(0, maxLen);
    }
}
