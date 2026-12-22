package com.example.notifications;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.example.data.model.CloudModels;
import com.example.data.prefs.PreferencesManager;
import com.example.domain.CardSummaryGenerator;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Persistent Notification Center inbox store for Kaktarua WeatherBird.
 * Records every delivered weather notification, alert notification, meteorologist bulletin,
 * and hourly quick update with its exact arrival timestamp (date & time).
 */
public final class NotificationInboxStore {

    private static final String PREF_NAME = "kaktarua_notification_inbox_v1";
    private static final String KEY_ITEMS_JSON = "inbox_items_json";
    private static final String KEY_DISMISSED_IDS = "dismissed_notification_ids";
    private static final int MAX_ITEMS = 60;

    public static final String CAT_ALERT = "ALERT";
    public static final String CAT_BULLETIN = "BULLETIN";
    public static final String CAT_WEATHER_UPDATE = "WEATHER_UPDATE";
    public static final String CAT_RAIN = "RAIN";
    public static final String CAT_COMMUNITY = "COMMUNITY";
    public static final String CAT_GENERAL = "GENERAL";

    private NotificationInboxStore() {}

    public static final class NotificationEntry {
        @NonNull public String id = "";
        @NonNull public String category = CAT_GENERAL;
        @NonNull public String severity = "INFO";
        @NonNull public String title = "";
        @NonNull public String body = "";
        @NonNull public String location = "";
        public long receivedAtMillis = 0L;
        public boolean read = false;
        @Nullable public CloudModels.WeatherAlertItem linkedAlert = null;
    }

    private static SharedPreferences getPrefs(@NonNull Context context) {
        return context.getApplicationContext().getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
    }

    /**
     * Records a notification into the inbox if its dedup ID does not already exist
     * and was not explicitly cleared by the user.
     *
     * @return true if newly added, false if duplicate/ignored.
     */
    public static synchronized boolean recordNotification(@NonNull Context context,
                                                          @NonNull String dedupId,
                                                          @NonNull String category,
                                                          @NonNull String severity,
                                                          @NonNull String title,
                                                          @NonNull String body,
                                                          @Nullable String location,
                                                          long receivedAtMillis,
                                                          @Nullable CloudModels.WeatherAlertItem linkedAlert) {
        String cleanId = dedupId.trim();
        String cleanTitle = title.trim();
        String cleanBody = body.trim();
        if (cleanId.isEmpty() || cleanTitle.isEmpty()) return false;

        SharedPreferences prefs = getPrefs(context);
        java.util.Set<String> dismissed = prefs.getStringSet(KEY_DISMISSED_IDS, null);
        if (dismissed != null && dismissed.contains(cleanId)) {
            return false;
        }

        List<NotificationEntry> current = getAllNotifications(context);
        for (NotificationEntry existing : current) {
            if (cleanId.equals(existing.id)) {
                return false; // Already recorded with its original arrival date & time
            }
        }

        NotificationEntry entry = new NotificationEntry();
        entry.id = cleanId;
        entry.category = normalizeCategory(category);
        entry.severity = normalizeSeverity(severity);
        entry.title = cleanTitle;
        entry.body = cleanBody;
        entry.location = location != null ? location.trim() : "";
        entry.receivedAtMillis = receivedAtMillis > 0L ? receivedAtMillis : System.currentTimeMillis();
        entry.read = false;
        entry.linkedAlert = linkedAlert;

        current.add(0, entry);
        if (current.size() > MAX_ITEMS) {
            current = new ArrayList<>(current.subList(0, MAX_ITEMS));
        }

        saveList(prefs, current);
        return true;
    }

    @NonNull
    public static synchronized List<NotificationEntry> getAllNotifications(@NonNull Context context) {
        List<NotificationEntry> result = new ArrayList<>();
        SharedPreferences prefs = getPrefs(context);
        String raw = prefs.getString(KEY_ITEMS_JSON, "[]");
        if (raw == null || raw.isEmpty()) return result;
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                NotificationEntry e = new NotificationEntry();
                e.id = o.optString("id", "");
                e.category = normalizeCategory(o.optString("category", CAT_GENERAL));
                e.severity = normalizeSeverity(o.optString("severity", "INFO"));
                e.title = o.optString("title", "");
                e.body = o.optString("body", "");
                e.location = o.optString("location", "");
                e.receivedAtMillis = o.optLong("receivedAtMillis", 0L);
                e.read = o.optBoolean("read", false);
                JSONObject alertObj = o.optJSONObject("linkedAlert");
                if (alertObj != null) {
                    e.linkedAlert = alertFromJson(alertObj);
                }
                if (!e.id.isEmpty() && !e.title.isEmpty()) {
                    result.add(e);
                }
            }
        } catch (Exception ignored) {
        }
        result.sort((a, b) -> Long.compare(b.receivedAtMillis, a.receivedAtMillis));
        return result;
    }

    public static synchronized int getUnreadCount(@NonNull Context context) {
        int count = 0;
        for (NotificationEntry e : getAllNotifications(context)) {
            if (!e.read) count++;
        }
        return count;
    }

    public static synchronized void markRead(@NonNull Context context, @NonNull String id) {
        if (id.trim().isEmpty()) return;
        SharedPreferences prefs = getPrefs(context);
        List<NotificationEntry> list = getAllNotifications(context);
        boolean changed = false;
        for (NotificationEntry e : list) {
            if (id.equals(e.id) && !e.read) {
                e.read = true;
                changed = true;
            }
        }
        if (changed) {
            saveList(prefs, list);
        }
    }

    public static synchronized void markAllRead(@NonNull Context context) {
        SharedPreferences prefs = getPrefs(context);
        List<NotificationEntry> list = getAllNotifications(context);
        boolean changed = false;
        for (NotificationEntry e : list) {
            if (!e.read) {
                e.read = true;
                changed = true;
            }
        }
        if (changed) {
            saveList(prefs, list);
        }
    }

    public static synchronized void deleteNotification(@NonNull Context context, @NonNull String id) {
        if (id.trim().isEmpty()) return;
        SharedPreferences prefs = getPrefs(context);
        List<NotificationEntry> list = getAllNotifications(context);
        boolean removed = list.removeIf(e -> id.equals(e.id));
        if (removed) {
            saveList(prefs, list);
            rememberDismissedIds(prefs, java.util.Collections.singletonList(id));
        }
    }

    public static synchronized void clearAll(@NonNull Context context) {
        SharedPreferences prefs = getPrefs(context);
        List<NotificationEntry> list = getAllNotifications(context);
        List<String> ids = new ArrayList<>();
        for (NotificationEntry e : list) {
            if (!e.id.isEmpty()) ids.add(e.id);
        }
        rememberDismissedIds(prefs, ids);
        prefs.edit().putString(KEY_ITEMS_JSON, "[]").apply();
    }

    private static void rememberDismissedIds(@NonNull SharedPreferences prefs, @NonNull List<String> ids) {
        if (ids.isEmpty()) return;
        java.util.Set<String> stored = prefs.getStringSet(KEY_DISMISSED_IDS, null);
        java.util.Set<String> updated = stored != null ? new java.util.HashSet<>(stored) : new java.util.HashSet<>();
        updated.addAll(ids);
        if (updated.size() > 250) {
            java.util.Iterator<String> it = updated.iterator();
            int drop = updated.size() - 200;
            while (it.hasNext() && drop > 0) {
                it.next();
                it.remove();
                drop--;
            }
        }
        prefs.edit().putStringSet(KEY_DISMISSED_IDS, updated).apply();
    }

    private static void saveList(@NonNull SharedPreferences prefs, @NonNull List<NotificationEntry> list) {
        try {
            JSONArray arr = new JSONArray();
            for (NotificationEntry e : list) {
                JSONObject o = new JSONObject();
                o.put("id", e.id);
                o.put("category", e.category);
                o.put("severity", e.severity);
                o.put("title", e.title);
                o.put("body", e.body);
                o.put("location", e.location);
                o.put("receivedAtMillis", e.receivedAtMillis);
                o.put("read", e.read);
                if (e.linkedAlert != null) {
                    o.put("linkedAlert", alertToJson(e.linkedAlert));
                }
                arr.put(o);
            }
            prefs.edit().putString(KEY_ITEMS_JSON, arr.toString()).apply();
        } catch (Exception ignored) {
        }
    }

    private static JSONObject alertToJson(@NonNull CloudModels.WeatherAlertItem a) {
        JSONObject o = new JSONObject();
        try {
            o.put("id", a.id != null ? a.id : "");
            o.put("title", a.title != null ? a.title : "");
            o.put("alertType", a.alertType != null ? a.alertType : "");
            o.put("severity", a.severity != null ? a.severity : "ADVISORY");
            o.put("location", a.location != null ? a.location : "");
            o.put("description", a.description != null ? a.description : "");
            o.put("expectedImpact", a.expectedImpact != null ? a.expectedImpact : "");
            o.put("recommendedActions", a.recommendedActions != null ? a.recommendedActions : "");
            o.put("source", a.source != null ? a.source : "Kaktarua WeatherBird");
            o.put("publishedBy", a.publishedBy != null ? a.publishedBy : "");
            o.put("expiresAtText", a.expiresAtText != null ? a.expiresAtText : "");
            o.put("status", a.status != null ? a.status : "ACTIVE");
            o.put("automated", a.automated);
            o.put("issuedAtMillis", a.issuedAtMillis);
        } catch (Exception ignored) {
        }
        return o;
    }

    @NonNull
    private static CloudModels.WeatherAlertItem alertFromJson(@NonNull JSONObject o) {
        CloudModels.WeatherAlertItem a = new CloudModels.WeatherAlertItem();
        a.id = o.optString("id", "");
        a.title = o.optString("title", "");
        a.alertType = o.optString("alertType", "WEATHER");
        a.severity = o.optString("severity", "ADVISORY");
        a.location = o.optString("location", "");
        a.description = o.optString("description", "");
        a.expectedImpact = o.optString("expectedImpact", "");
        a.recommendedActions = o.optString("recommendedActions", "");
        a.source = o.optString("source", "Kaktarua WeatherBird");
        a.publishedBy = o.optString("publishedBy", "");
        a.expiresAtText = o.optString("expiresAtText", "");
        a.status = o.optString("status", "ACTIVE");
        a.automated = o.optBoolean("automated", false);
        a.issuedAtMillis = o.optLong("issuedAtMillis", 0L);
        return a;
    }

    private static String normalizeCategory(@Nullable String c) {
        if (c == null) return CAT_GENERAL;
        String u = c.trim().toUpperCase(Locale.US);
        if (u.contains("BULLETIN")) return CAT_BULLETIN;
        if (u.contains("WEATHER") || u.contains("HOURLY") || u.contains("QUICK")) return CAT_WEATHER_UPDATE;
        if (u.contains("RAIN")) return CAT_RAIN;
        if (u.contains("COMMUNITY")) return CAT_COMMUNITY;
        if (u.contains("ALERT") || u.contains("WARN") || u.contains("EMERG")) return CAT_ALERT;
        return CAT_GENERAL;
    }

    private static String normalizeSeverity(@Nullable String s) {
        if (s == null) return "INFO";
        String u = s.trim().toUpperCase(Locale.US);
        if ("EMERGENCY".equals(u) || "WARNING".equals(u) || "ADVISORY".equals(u)) return u;
        return "INFO";
    }

    /**
     * Maps an Android notification channel ID to an inbox category.
     */
    @NonNull
    public static String categoryForChannel(@Nullable String channelId) {
        if (NotificationHelper.CHANNEL_BULLETINS.equals(channelId)) return CAT_BULLETIN;
        if (NotificationHelper.CHANNEL_HOURLY_QUICK.equals(channelId)) return CAT_WEATHER_UPDATE;
        if (NotificationHelper.CHANNEL_RAIN.equals(channelId)) return CAT_RAIN;
        if (NotificationHelper.CHANNEL_COMMUNITY.equals(channelId)) return CAT_COMMUNITY;
        if (NotificationHelper.CHANNEL_EMERGENCY.equals(channelId)
                || NotificationHelper.CHANNEL_WARNINGS.equals(channelId)) return CAT_ALERT;
        return CAT_GENERAL;
    }

    /**
     * Formats exact arrival date & time for display on every notification card.
     * Example (bn): "২২ ডিসে ২০২৬ • ০১:৩২ AM" (or 24h "০১:৩২")
     * Example (en): "22 Dec 2026 • 01:32 AM"
     */
    @NonNull
    public static String formatExactDateTime(long millis, @NonNull PreferencesManager prefs) {
        if (millis <= 0L) return "--";
        boolean isBn = prefs.isBengali();
        boolean is24h = prefs.is24HourFormat();
        Date date = new Date(millis);
        String timePattern = is24h ? "HH:mm" : "hh:mm a";
        String timeStr = new SimpleDateFormat(timePattern, Locale.US).format(date);

        if (isBn) {
            Calendar cal = Calendar.getInstance();
            cal.setTime(date);
            String[] bnMonths = {
                    "জানু", "ফেব্রু", "মার্চ", "এপ্রি", "মে", "জুন",
                    "জুলাই", "আগস্ট", "সেপ্টে", "অক্টো", "নভে", "ডিসে"
            };
            int day = cal.get(Calendar.DAY_OF_MONTH);
            int month = cal.get(Calendar.MONTH);
            int year = cal.get(Calendar.YEAR);
            String datePart = CardSummaryGenerator.toBanglaDigits(String.valueOf(day))
                    + " " + bnMonths[Math.max(0, Math.min(11, month))]
                    + " " + CardSummaryGenerator.toBanglaDigits(String.valueOf(year));
            String bnTime = CardSummaryGenerator.toBanglaDigits(timeStr);
            return datePart + " • " + bnTime;
        } else {
            String datePart = new SimpleDateFormat("dd MMM yyyy", Locale.US).format(date);
            return datePart + " • " + timeStr;
        }
    }

    /**
     * Compact relative time pill shown alongside exact date & time.
     */
    @NonNull
    public static String formatRelativeHint(long millis, boolean isBn) {
        if (millis <= 0L) return "";
        long diff = Math.max(0L, System.currentTimeMillis() - millis);
        long mins = diff / 60_000L;
        if (mins < 1) return isBn ? "এইমাত্র" : "Just now";
        if (mins < 60) {
            return isBn
                    ? CardSummaryGenerator.toBanglaDigits(String.valueOf(mins)) + " মি. আগে"
                    : mins + "m ago";
        }
        long hours = mins / 60L;
        if (hours < 24) {
            return isBn
                    ? CardSummaryGenerator.toBanglaDigits(String.valueOf(hours)) + " ঘণ্টা আগে"
                    : hours + "h ago";
        }
        long days = hours / 24L;
        if (days == 1) return isBn ? "গতকাল" : "Yesterday";
        return isBn
                ? CardSummaryGenerator.toBanglaDigits(String.valueOf(days)) + " দিন আগে"
                : days + "d ago";
    }
}
