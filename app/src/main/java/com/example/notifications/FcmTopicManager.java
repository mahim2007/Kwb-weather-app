package com.example.notifications;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.example.data.model.BangladeshDirectory;
import com.example.data.prefs.PreferencesManager;
import com.google.firebase.messaging.FirebaseMessaging;

import java.util.Locale;

/**
 * Manages hyper-local Firebase Cloud Messaging (FCM) topic subscriptions so 15,000+ users
 * receive targeted severe-weather, cyclone, Kalboishakhi, and lightning push alerts for their
 * exact district & division without flooding unaffected regions.
 *
 * Subscribed topics:
 * - "emergency_all"        : National life-safety emergency alerts (always subscribed)
 * - "all_users"            : General weather alerts (when alerts toggle is ON)
 * - "lang_bn" / "lang_en"  : Language-matched alerts
 * - "district_<slug>"      : Active district topic (e.g., district_rajshahi, district_dhaka)
 * - "division_<slug>"      : Active division topic (e.g., division_rajshahi)
 */
public final class FcmTopicManager {

    private static final String TAG = "FcmTopicManager";
    private static final String PREFS_TOPICS = "kaktarua_fcm_topics_v1";
    private static final String KEY_DISTRICT_TOPIC = "sub_district_topic";
    private static final String KEY_DIVISION_TOPIC = "sub_division_topic";
    private static final String KEY_LANG_TOPIC = "sub_lang_topic";
    private static final String KEY_ALERTS_SUB = "sub_alerts_enabled";

    public static final String TOPIC_EMERGENCY_ALL = "emergency_all";
    public static final String TOPIC_ALL_USERS = "all_users";

    private FcmTopicManager() {}

    /**
     * Synchronizes FCM topic subscriptions with the user's active location, language, and alert toggle.
     * Unsubscribes stale district/division/language topics automatically when changed.
     */
    public static void syncSubscriptions(@NonNull Context context) {
        Context appCtx = context.getApplicationContext();
        try {
            PreferencesManager prefs = new PreferencesManager(appCtx);
            SharedPreferences sp = appCtx.getSharedPreferences(PREFS_TOPICS, Context.MODE_PRIVATE);
            FirebaseMessaging fm = FirebaseMessaging.getInstance();

            // 1. Emergency national life-safety channel (always active)
            fm.subscribeToTopic(TOPIC_EMERGENCY_ALL);

            boolean alertsEnabled = prefs.isNotifAlertsEnabled();
            boolean prevAlertsEnabled = sp.getBoolean(KEY_ALERTS_SUB, false);

            if (alertsEnabled) {
                if (!prevAlertsEnabled) {
                    fm.subscribeToTopic(TOPIC_ALL_USERS);
                }
            } else if (prevAlertsEnabled) {
                fm.unsubscribeFromTopic(TOPIC_ALL_USERS);
            }

            // 2. Language channel
            String desiredLangTopic = prefs.isBengali() ? "lang_bn" : "lang_en";
            String prevLangTopic = sp.getString(KEY_LANG_TOPIC, "");
            if (!desiredLangTopic.equals(prevLangTopic)) {
                if (!prevLangTopic.isEmpty()) {
                    fm.unsubscribeFromTopic(prevLangTopic);
                }
                fm.subscribeToTopic(desiredLangTopic);
            }

            // 3. Hyper-local district & division topics
            String rawLocation = prefs.getActiveLocationName();
            String rawAdmin = prefs.getActiveLocationAdmin();
            double activeLat = prefs.getActiveLat();
            double activeLon = prefs.getActiveLon();
            com.example.util.BangladeshDistrictNormalizer.NormalizedLocation norm =
                    com.example.util.BangladeshDistrictNormalizer.resolve(rawLocation, rawAdmin, activeLat, activeLon);
            String desiredDistrictTopic = norm.knownDistrict
                    ? ("district_" + toTopicSlug(norm.districtEn))
                    : resolveDistrictTopic(rawLocation);
            String desiredDivisionTopic = norm.knownDistrict && !norm.divisionEn.isEmpty()
                    ? ("division_" + toTopicSlug(norm.divisionEn))
                    : resolveDivisionTopic(rawLocation, rawAdmin);

            String prevDistrict = sp.getString(KEY_DISTRICT_TOPIC, "");
            String prevDivision = sp.getString(KEY_DIVISION_TOPIC, "");

            if (!alertsEnabled) {
                if (!prevDistrict.isEmpty()) fm.unsubscribeFromTopic(prevDistrict);
                if (!prevDivision.isEmpty()) fm.unsubscribeFromTopic(prevDivision);
                desiredDistrictTopic = "";
                desiredDivisionTopic = "";
            } else {
                if (!desiredDistrictTopic.equals(prevDistrict)) {
                    if (!prevDistrict.isEmpty()) {
                        fm.unsubscribeFromTopic(prevDistrict);
                    }
                    if (!desiredDistrictTopic.isEmpty()) {
                        fm.subscribeToTopic(desiredDistrictTopic);
                    }
                }
                if (!desiredDivisionTopic.equals(prevDivision)) {
                    if (!prevDivision.isEmpty()) {
                        fm.unsubscribeFromTopic(prevDivision);
                    }
                    if (!desiredDivisionTopic.isEmpty()) {
                        fm.subscribeToTopic(desiredDivisionTopic);
                    }
                }
            }

            sp.edit()
                    .putBoolean(KEY_ALERTS_SUB, alertsEnabled)
                    .putString(KEY_LANG_TOPIC, desiredLangTopic)
                    .putString(KEY_DISTRICT_TOPIC, desiredDistrictTopic)
                    .putString(KEY_DIVISION_TOPIC, desiredDivisionTopic)
                    .apply();

            Log.d(TAG, "FCM topics synced -> district=" + desiredDistrictTopic
                    + ", division=" + desiredDivisionTopic + ", lang=" + desiredLangTopic);
        } catch (Exception e) {
            Log.w(TAG, "FCM topic sync skipped", e);
        }
    }

    /**
     * Returns the normalized FCM topic slug for any Bangladesh location/district name
     * (e.g. "Rajshahi" or "রাজশাহী" -> "district_rajshahi").
     */
    @NonNull
    public static String resolveDistrictTopic(@Nullable String locationName) {
        if (locationName == null || locationName.trim().isEmpty()) return "";
        com.example.util.BangladeshDistrictNormalizer.NormalizedLocation norm =
                com.example.util.BangladeshDistrictNormalizer.resolve(locationName, null, null, null);
        if (norm.knownDistrict && !norm.districtEn.isEmpty()) {
            return "district_" + toTopicSlug(norm.districtEn);
        }
        String slug = toTopicSlug(locationName.trim());
        return slug.isEmpty() ? "" : ("district_" + slug);
    }

    @NonNull
    public static String resolveDivisionTopic(@Nullable String locationName, @Nullable String adminArea) {
        com.example.util.BangladeshDistrictNormalizer.NormalizedLocation norm =
                com.example.util.BangladeshDistrictNormalizer.resolve(locationName, adminArea, null, null);
        if (norm.knownDistrict && !norm.divisionEn.isEmpty()) {
            return "division_" + toTopicSlug(norm.divisionEn);
        }
        String cleanDiv = com.example.util.BangladeshDistrictNormalizer.cleanDivisionName(adminArea);
        if (!cleanDiv.isEmpty()) {
            String slug = toTopicSlug(cleanDiv);
            if (!slug.isEmpty()) {
                return "division_" + slug;
            }
        }
        return "";
    }

    @NonNull
    public static String getActiveDistrictDisplaySummary(@NonNull Context context, boolean isBn) {
        PreferencesManager prefs = new PreferencesManager(context);
        String loc = prefs.getActiveLocationName();
        String topic = resolveDistrictTopic(loc);
        if (!prefs.isNotifAlertsEnabled()) {
            return isBn
                    ? "জরুরি সতর্কতা চ্যানেল চালু আছে (সাধারণ জেলা অ্যালার্ট বন্ধ)"
                    : "National emergency alerts active (local alerts paused)";
        }
        if (topic.isEmpty()) {
            return isBn
                    ? "সক্রিয় চ্যানেল: জাতীয় জরুরি ও আবহাওয়া অ্যালার্ট"
                    : "Active channel: National weather & emergency alerts";
        }
        return isBn
                ? "সক্রিয় জেলা চ্যানেল: " + loc + " (" + topic + ")"
                : "Subscribed district channel: " + loc + " (" + topic + ")";
    }

    @NonNull
    private static String toTopicSlug(@NonNull String raw) {
        String lower = raw.trim().toLowerCase(Locale.US);
        StringBuilder sb = new StringBuilder();
        boolean prevUnderscore = false;
        for (int i = 0; i < lower.length(); i++) {
            char c = lower.charAt(i);
            if ((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')) {
                sb.append(c);
                prevUnderscore = false;
            } else if (!prevUnderscore && sb.length() > 0) {
                sb.append('_');
                prevUnderscore = true;
            }
        }
        int len = sb.length();
        if (len > 0 && sb.charAt(len - 1) == '_') {
            sb.setLength(len - 1);
        }
        return sb.toString();
    }
}
