package com.example.data.prefs;

import android.app.LocaleManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.LocaleList;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.core.os.LocaleListCompat;

import java.util.Locale;

/**
 * Manages client-only preferences for Kaktarua WeatherBird: language, theme, measurement units,
 * active location, onboarding status, and notification settings.
 */
public class PreferencesManager {

    private static final String PREF_NAME = "kaktarua_prefs";

    private static final String KEY_ONBOARDING_DONE = "onboarding_done";
    private static final String KEY_LANGUAGE = "language";
    private static final String KEY_THEME = "theme_mode";
    private static final String KEY_TEMP_UNIT = "temp_unit";
    private static final String KEY_WIND_UNIT = "wind_unit";
    private static final String KEY_PRESSURE_UNIT = "pressure_unit";
    private static final String KEY_TIME_FORMAT = "time_format";

    private static final String KEY_LOC_NAME = "active_loc_name";
    private static final String KEY_LOC_ADMIN = "active_loc_admin";
    private static final String KEY_LOC_COUNTRY = "active_loc_country";
    private static final String KEY_LOC_LAT = "active_loc_lat";
    private static final String KEY_LOC_LON = "active_loc_lon";

    private static final String KEY_NOTIF_HOURLY_QUICK = "notif_hourly_quick";
    private static final String KEY_NOTIF_ALERTS = "notif_alerts";
    private static final String KEY_NOTIF_BULLETINS = "notif_bulletins";
    private static final String KEY_NOTIF_RAIN = "notif_rain";
    private static final String KEY_NOTIF_COMMUNITY = "notif_community";
    private static final String KEY_NOTIF_SOUND = "notif_sound";
    private static final String KEY_NOTIF_VIBRATE = "notif_vibrate";
    private static final String KEY_NOTIF_MIN_SEVERITY = "notif_min_severity";
    private static final String KEY_QUIET_HOURS_ENABLED = "quiet_hours_enabled";
    private static final String KEY_QUIET_START_HOUR = "quiet_start_hour";
    private static final String KEY_QUIET_END_HOUR = "quiet_end_hour";
    private static final String KEY_LAST_REPORT_TS = "last_community_report_ts";
    private static final String KEY_DISMISSED_ALERT_SIG = "dismissed_home_alert_signature";
    private static final String KEY_SEEN_ALERTS_FINGERPRINT = "seen_alerts_fingerprint";

    private static final String KEY_USER_PHONE = "user_phone_number";
    private static final String KEY_USER_PHONE_SOURCE = "user_phone_source";
    private static final String KEY_USER_OCCUPATION = "user_occupation";
    private static final String KEY_OUTREACH_CONSENT = "user_outreach_consent";
    private static final String KEY_PROFILE_OWNER_UID = "user_profile_owner_uid";
    private static final String KEY_PROFILE_SYNC_PENDING = "user_profile_sync_pending";

    private final Context appContext;
    private final SharedPreferences prefs;

    public PreferencesManager(Context context) {
        this.appContext = context.getApplicationContext();
        this.prefs = appContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
    }

    public boolean isOnboardingDone() {
        return prefs.getBoolean(KEY_ONBOARDING_DONE, false);
    }

    public void setOnboardingDone(boolean done) {
        prefs.edit().putBoolean(KEY_ONBOARDING_DONE, done).apply();
    }

    public String getProfileOwnerUid() {
        return prefs.getString(KEY_PROFILE_OWNER_UID, "");
    }

    /**
     * Ensures local phone/occupation belong strictly to the active Firebase UID.
     * Prevents Account A's phone/occupation from leaking onto Account B on account switch.
     */
    public void ensureProfileBoundToUid(String uid) {
        if (uid == null || uid.trim().isEmpty()) return;
        String cleanUid = uid.trim();
        String existingOwner = getProfileOwnerUid();
        if (existingOwner.isEmpty()) {
            prefs.edit().putString(KEY_PROFILE_OWNER_UID, cleanUid).apply();
        } else if (!existingOwner.equals(cleanUid)) {
            prefs.edit()
                    .putString(KEY_PROFILE_OWNER_UID, cleanUid)
                    .putString(KEY_USER_PHONE, "")
                    .putString(KEY_USER_PHONE_SOURCE, "NONE")
                    .putString(KEY_USER_OCCUPATION, "UNSPECIFIED")
                    .putBoolean(KEY_PROFILE_SYNC_PENDING, false)
                    .apply();
        }
    }

    public void clearUserProfileIdentity() {
        prefs.edit()
                .putString(KEY_PROFILE_OWNER_UID, "")
                .putString(KEY_USER_PHONE, "")
                .putString(KEY_USER_PHONE_SOURCE, "NONE")
                .putString(KEY_USER_OCCUPATION, "UNSPECIFIED")
                .putBoolean(KEY_PROFILE_SYNC_PENDING, false)
                .apply();
    }

    public boolean isProfileSyncPending() {
        return prefs.getBoolean(KEY_PROFILE_SYNC_PENDING, false);
    }

    public void setProfileSyncPending(boolean pending) {
        prefs.edit().putBoolean(KEY_PROFILE_SYNC_PENDING, pending).apply();
    }

    public String getUserPhoneNumber() {
        return prefs.getString(KEY_USER_PHONE, "");
    }

    public boolean hasValidPhoneNumber() {
        return com.example.util.PhoneNumberHintHelper.isValidStoredPhoneNumber(getUserPhoneNumber());
    }

    public boolean hasCompleteUserProfile() {
        return hasValidPhoneNumber() && !"UNSPECIFIED".equals(getUserOccupation());
    }

    public void setUserPhoneNumber(String phoneNumber, String source) {
        setUserPhoneNumberInternal(phoneNumber, source, true);
    }

    public void hydrateUserPhoneFromCloud(String phoneNumber, String source) {
        setUserPhoneNumberInternal(phoneNumber, source, false);
    }

    private void setUserPhoneNumberInternal(String phoneNumber, String source, boolean markSyncPending) {
        String clean = phoneNumber != null ? phoneNumber.trim() : "";
        if (clean.length() > 24) clean = clean.substring(0, 24);
        String safeSource = "NONE";
        if (!clean.isEmpty()) {
            if ("GOOGLE_HINT".equals(source)) safeSource = "GOOGLE_HINT";
            else if ("MANUAL_FALLBACK".equals(source)) safeSource = "MANUAL_FALLBACK";
        }
        SharedPreferences.Editor editor = prefs.edit()
                .putString(KEY_USER_PHONE, clean)
                .putString(KEY_USER_PHONE_SOURCE, safeSource);
        if (markSyncPending && !clean.isEmpty()) {
            editor.putBoolean(KEY_PROFILE_SYNC_PENDING, true);
        }
        editor.apply();
    }

    public String getUserPhoneSource() {
        String phone = getUserPhoneNumber();
        if (phone.isEmpty()) return "NONE";
        String stored = prefs.getString(KEY_USER_PHONE_SOURCE, "GOOGLE_HINT");
        if ("GOOGLE_HINT".equals(stored) || "MANUAL_FALLBACK".equals(stored)) {
            return stored;
        }
        return "NONE";
    }

    public String getUserOccupation() {
        String val = prefs.getString(KEY_USER_OCCUPATION, "UNSPECIFIED");
        if ("FARMER".equals(val) || "GENERAL".equals(val) || "BUSINESS".equals(val)) {
            return val;
        }
        return "UNSPECIFIED";
    }

    public void setUserOccupation(String occupation) {
        setUserOccupationInternal(occupation, true);
    }

    public void hydrateUserOccupationFromCloud(String occupation) {
        setUserOccupationInternal(occupation, false);
    }

    private void setUserOccupationInternal(String occupation, boolean markSyncPending) {
        String safe = ("FARMER".equals(occupation) || "GENERAL".equals(occupation) || "BUSINESS".equals(occupation))
                ? occupation : "UNSPECIFIED";
        SharedPreferences.Editor editor = prefs.edit().putString(KEY_USER_OCCUPATION, safe);
        if (markSyncPending && !"UNSPECIFIED".equals(safe)) {
            editor.putBoolean(KEY_PROFILE_SYNC_PENDING, true);
        }
        editor.apply();
    }

    public boolean isOutreachConsentGranted() {
        return prefs.getBoolean(KEY_OUTREACH_CONSENT, true);
    }

    public void setOutreachConsentGranted(boolean granted) {
        prefs.edit().putBoolean(KEY_OUTREACH_CONSENT, granted).apply();
    }

    public String getLanguage() {
        String stored = prefs.getString(KEY_LANGUAGE, "bn");
        return "en".equals(stored) ? "en" : "bn";
    }

    public void setLanguage(String lang) {
        String safeLang = "en".equals(lang) ? "en" : "bn";
        prefs.edit().putString(KEY_LANGUAGE, safeLang).commit();
        applyLanguage(appContext, safeLang);
    }

    public boolean isBengali() {
        return "bn".equals(getLanguage());
    }

    /**
     * Ensures the actual Android per-app locale matches the saved preference (default "bn")
     * immediately on cold launch across API 26–36, including Android 13+ where
     * AppCompatDelegate.setApplicationLocales() is a no-op during Application.onCreate().
     */
    public void syncOrApplySavedLanguage(@NonNull Context context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            LocaleManager lm = context.getSystemService(LocaleManager.class);
            if (lm != null) {
                LocaleList current = lm.getApplicationLocales();
                if (!current.isEmpty()) {
                    Locale first = current.get(0);
                    String langCode = first != null ? first.getLanguage() : "";
                    if ("en".equalsIgnoreCase(langCode) || "bn".equalsIgnoreCase(langCode)) {
                        String normalized = "en".equalsIgnoreCase(langCode) ? "en" : "bn";
                        if (!normalized.equals(getLanguage())) {
                            prefs.edit().putString(KEY_LANGUAGE, normalized).apply();
                        }
                        return;
                    }
                }
            }
        }
        applyLanguage(context, getLanguage());
    }

    public static void applyLanguage(@NonNull Context context, String lang) {
        String safeLang = "en".equals(lang) ? "en" : "bn";
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            LocaleManager lm = context.getSystemService(LocaleManager.class);
            if (lm != null) {
                LocaleList desired = LocaleList.forLanguageTags(safeLang);
                if (!desired.equals(lm.getApplicationLocales())) {
                    lm.setApplicationLocales(desired);
                }
            }
        }
        LocaleListCompat desiredCompat = LocaleListCompat.forLanguageTags(safeLang);
        if (!desiredCompat.equals(AppCompatDelegate.getApplicationLocales())) {
            AppCompatDelegate.setApplicationLocales(desiredCompat);
        }
    }

    public static void applyLanguage(String lang) {
        String safeLang = "en".equals(lang) ? "en" : "bn";
        LocaleListCompat locales = LocaleListCompat.forLanguageTags(safeLang);
        if (!locales.equals(AppCompatDelegate.getApplicationLocales())) {
            AppCompatDelegate.setApplicationLocales(locales);
        }
    }

    public String getThemeMode() {
        return prefs.getString(KEY_THEME, "light");
    }

    public void setThemeMode(String mode) {
        prefs.edit().putString(KEY_THEME, mode).apply();
        applyTheme(mode);
    }

    public static void applyTheme(String mode) {
        if ("dark".equals(mode)) {
            AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_YES);
        } else if ("system".equals(mode)) {
            AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM);
        } else {
            AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_NO);
        }
    }

    public String getTempUnit() {
        return prefs.getString(KEY_TEMP_UNIT, "C");
    }

    public void setTempUnit(String unit) {
        prefs.edit().putString(KEY_TEMP_UNIT, unit).apply();
    }

    public String getWindUnit() {
        return prefs.getString(KEY_WIND_UNIT, "kmh");
    }

    public void setWindUnit(String unit) {
        prefs.edit().putString(KEY_WIND_UNIT, unit).apply();
    }

    public String getPressureUnit() {
        return prefs.getString(KEY_PRESSURE_UNIT, "hPa");
    }

    public void setPressureUnit(String unit) {
        prefs.edit().putString(KEY_PRESSURE_UNIT, unit).apply();
    }

    public String getTimeFormat() {
        return prefs.getString(KEY_TIME_FORMAT, "12h");
    }

    public void setTimeFormat(String format) {
        String safe = "24h".equals(format) ? "24h" : "12h";
        prefs.edit().putString(KEY_TIME_FORMAT, safe).apply();
    }

    public boolean is24HourFormat() {
        return "24h".equals(getTimeFormat());
    }

    public void setActiveLocation(String name, String adminArea, String country, double lat, double lon) {
        prefs.edit()
                .putString(KEY_LOC_NAME, name)
                .putString(KEY_LOC_ADMIN, adminArea != null ? adminArea : "")
                .putString(KEY_LOC_COUNTRY, country != null ? country : "Bangladesh")
                .putLong(KEY_LOC_LAT, Double.doubleToRawLongBits(lat))
                .putLong(KEY_LOC_LON, Double.doubleToRawLongBits(lon))
                .apply();
    }

    public String getActiveLocationName() {
        return prefs.getString(KEY_LOC_NAME, "Dhaka");
    }

    public String getActiveLocationAdmin() {
        return prefs.getString(KEY_LOC_ADMIN, "Dhaka");
    }

    public String getActiveLocationCountry() {
        return prefs.getString(KEY_LOC_COUNTRY, "Bangladesh");
    }

    public double getActiveLat() {
        return Double.longBitsToDouble(prefs.getLong(KEY_LOC_LAT, Double.doubleToRawLongBits(23.8103)));
    }

    public double getActiveLon() {
        return Double.longBitsToDouble(prefs.getLong(KEY_LOC_LON, Double.doubleToRawLongBits(90.4125)));
    }

    public boolean isNotifHourlyQuickEnabled() {
        return prefs.getBoolean(KEY_NOTIF_HOURLY_QUICK, true);
    }

    public void setNotifHourlyQuickEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_NOTIF_HOURLY_QUICK, enabled).apply();
    }

    public boolean isNotifAlertsEnabled() {
        return prefs.getBoolean(KEY_NOTIF_ALERTS, true);
    }

    public void setNotifAlertsEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_NOTIF_ALERTS, enabled).apply();
    }

    public boolean isNotifBulletinsEnabled() {
        return prefs.getBoolean(KEY_NOTIF_BULLETINS, true);
    }

    public void setNotifBulletinsEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_NOTIF_BULLETINS, enabled).apply();
    }

    public boolean isNotifRainEnabled() {
        return prefs.getBoolean(KEY_NOTIF_RAIN, true);
    }

    public void setNotifRainEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_NOTIF_RAIN, enabled).apply();
    }

    public boolean isNotifCommunityEnabled() {
        return prefs.getBoolean(KEY_NOTIF_COMMUNITY, false);
    }

    public void setNotifCommunityEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_NOTIF_COMMUNITY, enabled).apply();
    }

    public boolean isNotifSoundEnabled() {
        return prefs.getBoolean(KEY_NOTIF_SOUND, true);
    }

    public void setNotifSoundEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_NOTIF_SOUND, enabled).apply();
    }

    public boolean isNotifVibrateEnabled() {
        return prefs.getBoolean(KEY_NOTIF_VIBRATE, true);
    }

    public void setNotifVibrateEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_NOTIF_VIBRATE, enabled).apply();
    }

    public String getNotifMinSeverity() {
        return prefs.getString(KEY_NOTIF_MIN_SEVERITY, "ADVISORY");
    }

    public void setNotifMinSeverity(String severity) {
        prefs.edit().putString(KEY_NOTIF_MIN_SEVERITY, severity).apply();
    }

    public boolean isQuietHoursEnabled() {
        return prefs.getBoolean(KEY_QUIET_HOURS_ENABLED, false);
    }

    public void setQuietHoursEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_QUIET_HOURS_ENABLED, enabled).apply();
    }

    public int getQuietStartHour() {
        return prefs.getInt(KEY_QUIET_START_HOUR, 23);
    }

    public int getQuietEndHour() {
        return prefs.getInt(KEY_QUIET_END_HOUR, 6);
    }

    public void setQuietHours(int startHour, int endHour) {
        prefs.edit().putInt(KEY_QUIET_START_HOUR, startHour).putInt(KEY_QUIET_END_HOUR, endHour).apply();
    }

    public long getLastCommunityReportTimestamp() {
        return prefs.getLong(KEY_LAST_REPORT_TS, 0L);
    }

    public void setLastCommunityReportTimestamp(long ts) {
        prefs.edit().putLong(KEY_LAST_REPORT_TS, ts).apply();
    }

    public String getDismissedHomeAlertSignature() {
        return prefs.getString(KEY_DISMISSED_ALERT_SIG, "");
    }

    public void setDismissedHomeAlertSignature(String signature) {
        prefs.edit().putString(KEY_DISMISSED_ALERT_SIG, signature != null ? signature : "").apply();
    }

    public String getSeenAlertsFingerprint() {
        return prefs.getString(KEY_SEEN_ALERTS_FINGERPRINT, "");
    }

    public void setSeenAlertsFingerprint(String fingerprint) {
        prefs.edit().putString(KEY_SEEN_ALERTS_FINGERPRINT, fingerprint != null ? fingerprint : "").apply();
    }

    private static final String KEY_READ_ALERT_KEYS = "read_alert_keys_v1";
    private static final String KEY_NOTIFIED_ALERT_KEYS = "notified_alert_keys_v1";
    private static final int MAX_TRACKED_ALERT_KEYS = 250;

    public java.util.Set<String> getReadAlertKeys() {
        java.util.Set<String> stored = prefs.getStringSet(KEY_READ_ALERT_KEYS, null);
        return stored != null ? new java.util.HashSet<>(stored) : new java.util.HashSet<>();
    }

    public boolean isAlertRead(String key) {
        if (key == null || key.isEmpty()) return false;
        java.util.Set<String> stored = prefs.getStringSet(KEY_READ_ALERT_KEYS, null);
        return stored != null && stored.contains(key);
    }

    public void markAlertRead(String key) {
        if (key == null || key.isEmpty()) return;
        java.util.Set<String> updated = getReadAlertKeys();
        if (updated.add(key)) {
            trimSetIfNeeded(updated);
            prefs.edit().putStringSet(KEY_READ_ALERT_KEYS, updated).apply();
        }
        markAlertNotified(key);
    }

    public void markAlertsRead(java.util.Collection<String> keys) {
        if (keys == null || keys.isEmpty()) return;
        java.util.Set<String> updatedRead = getReadAlertKeys();
        java.util.Set<String> updatedNotified = getNotifiedAlertKeys();
        boolean changed = false;
        for (String k : keys) {
            if (k != null && !k.isEmpty()) {
                if (updatedRead.add(k)) changed = true;
                if (updatedNotified.add(k)) changed = true;
            }
        }
        if (changed) {
            trimSetIfNeeded(updatedRead);
            trimSetIfNeeded(updatedNotified);
            prefs.edit()
                    .putStringSet(KEY_READ_ALERT_KEYS, updatedRead)
                    .putStringSet(KEY_NOTIFIED_ALERT_KEYS, updatedNotified)
                    .apply();
        }
    }

    public java.util.Set<String> getNotifiedAlertKeys() {
        java.util.Set<String> stored = prefs.getStringSet(KEY_NOTIFIED_ALERT_KEYS, null);
        return stored != null ? new java.util.HashSet<>(stored) : new java.util.HashSet<>();
    }

    public boolean isAlertNotified(String key) {
        if (key == null || key.isEmpty()) return false;
        java.util.Set<String> stored = prefs.getStringSet(KEY_NOTIFIED_ALERT_KEYS, null);
        return stored != null && stored.contains(key);
    }

    public void markAlertNotified(String key) {
        if (key == null || key.isEmpty()) return;
        java.util.Set<String> updated = getNotifiedAlertKeys();
        if (updated.add(key)) {
            trimSetIfNeeded(updated);
            prefs.edit().putStringSet(KEY_NOTIFIED_ALERT_KEYS, updated).apply();
        }
    }

    private void trimSetIfNeeded(java.util.Set<String> set) {
        if (set.size() <= MAX_TRACKED_ALERT_KEYS) return;
        java.util.Iterator<String> it = set.iterator();
        int toRemove = set.size() - (MAX_TRACKED_ALERT_KEYS - 40);
        while (it.hasNext() && toRemove > 0) {
            it.next();
            it.remove();
            toRemove--;
        }
    }

    private static final String KEY_CACHED_APP_RELEASE_JSON = "cached_app_release_config_v1";
    private static final String KEY_CACHED_LIVE_CONTROL_JSON = "cached_app_live_control_v1";
    private static final String KEY_CACHED_ROLE_PERMS_JSON = "cached_role_permissions_v1";
    private static final String KEY_FEATURE_TOUR_DONE = "feature_tour_done_v1";
    private static final String KEY_DEVICE_INSTALL_ID = "device_install_uuid_v1";
    private static final String KEY_FIRST_INSTALL_MILLIS = "device_first_install_millis_v1";
    private static final String KEY_DEVICE_TELEMETRY_REGISTERED = "device_telemetry_registered_v1";
    private static final String KEY_HAS_INITIAL_GPS_LOCATION = "has_initial_gps_location_v1";
    private static final String KEY_AUTO_GPS_FOLLOW = "auto_gps_follow_v1";

    public boolean isFeatureTourDone() {
        return prefs.getBoolean(KEY_FEATURE_TOUR_DONE, false);
    }

    public void setFeatureTourDone(boolean done) {
        prefs.edit().putBoolean(KEY_FEATURE_TOUR_DONE, done).apply();
    }

    public boolean isDeviceTelemetryRegistered() {
        return prefs.getBoolean(KEY_DEVICE_TELEMETRY_REGISTERED, false);
    }

    public void setDeviceTelemetryRegistered(boolean registered) {
        prefs.edit().putBoolean(KEY_DEVICE_TELEMETRY_REGISTERED, registered).apply();
    }

    public boolean hasInitialGpsLocation() {
        return prefs.getBoolean(KEY_HAS_INITIAL_GPS_LOCATION, false);
    }

    public void setHasInitialGpsLocation(boolean resolved) {
        prefs.edit().putBoolean(KEY_HAS_INITIAL_GPS_LOCATION, resolved).apply();
    }

    public boolean isAutoGpsFollowEnabled() {
        return prefs.getBoolean(KEY_AUTO_GPS_FOLLOW, true);
    }

    public void setAutoGpsFollowEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_AUTO_GPS_FOLLOW, enabled).apply();
    }

    @NonNull
    public String getOrCreateInstallId() {
        String existing = prefs.getString(KEY_DEVICE_INSTALL_ID, "");
        if (existing != null && existing.matches("^dev_[a-zA-Z0-9]{16,40}$")) {
            return existing;
        }
        String raw = java.util.UUID.randomUUID().toString().replace("-", "");
        String generated = "dev_" + raw.substring(0, 24);
        prefs.edit()
                .putString(KEY_DEVICE_INSTALL_ID, generated)
                .putBoolean(KEY_DEVICE_TELEMETRY_REGISTERED, false)
                .apply();
        return generated;
    }

    public long getOrCreateFirstInstallMillis() {
        long existing = prefs.getLong(KEY_FIRST_INSTALL_MILLIS, 0L);
        if (existing > 0L) {
            return existing;
        }
        long now = System.currentTimeMillis();
        prefs.edit().putLong(KEY_FIRST_INSTALL_MILLIS, now).apply();
        return now;
    }

    public String getCachedAppReleaseConfigJson() {
        return prefs.getString(KEY_CACHED_APP_RELEASE_JSON, "");
    }

    public void setCachedAppReleaseConfigJson(String json) {
        prefs.edit().putString(KEY_CACHED_APP_RELEASE_JSON, json != null ? json : "").apply();
    }

    public String getCachedLiveControlConfigJson() {
        return prefs.getString(KEY_CACHED_LIVE_CONTROL_JSON, "");
    }

    public void setCachedLiveControlConfigJson(String json) {
        prefs.edit().putString(KEY_CACHED_LIVE_CONTROL_JSON, json != null ? json : "").apply();
    }

    public String getCachedRolePermissionsJson() {
        return prefs.getString(KEY_CACHED_ROLE_PERMS_JSON, "");
    }

    public void setCachedRolePermissionsJson(String json) {
        prefs.edit().putString(KEY_CACHED_ROLE_PERMS_JSON, json != null ? json : "").apply();
    }
}
