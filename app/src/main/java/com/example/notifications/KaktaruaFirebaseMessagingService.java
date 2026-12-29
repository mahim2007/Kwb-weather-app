package com.example.notifications;

import android.util.Log;

import androidx.annotation.NonNull;

import com.example.data.prefs.PreferencesManager;
import com.google.firebase.messaging.FirebaseMessagingService;
import com.google.firebase.messaging.RemoteMessage;

import java.util.Map;

/**
 * Firebase Cloud Messaging receiver for Kaktarua WeatherBird alerts, meteorologist bulletins,
 * and community notifications. Respects user category toggles and quiet hours
 * while never suppressing EMERGENCY alerts.
 */
public class KaktaruaFirebaseMessagingService extends FirebaseMessagingService {

    private static final String TAG = "KaktaruaFCM";

    @Override
    public void onNewToken(@NonNull String token) {
        super.onNewToken(token);
        Log.d(TAG, "FCM registration token refreshed (length=" + token.length() + ")");
    }

    @Override
    public void onMessageReceived(@NonNull RemoteMessage remoteMessage) {
        super.onMessageReceived(remoteMessage);
        PreferencesManager prefs = new PreferencesManager(this);
        Map<String, String> data = remoteMessage.getData();

        String category = data.get("category") != null ? data.get("category") : "alert";
        String severity = data.get("severity") != null ? data.get("severity") : "ADVISORY";
        String title = data.get("title");
        String body = data.get("body");

        if (remoteMessage.getNotification() != null) {
            if (title == null) title = remoteMessage.getNotification().getTitle();
            if (body == null) body = remoteMessage.getNotification().getBody();
        }
        if (title == null) title = "Kaktarua Weather Alert";
        if (body == null) body = "Tap to view the latest weather update.";

        boolean isEmergency = "EMERGENCY".equalsIgnoreCase(severity);
        String channelId = NotificationHelper.CHANNEL_WARNINGS;

        if (isEmergency) {
            channelId = NotificationHelper.CHANNEL_EMERGENCY;
        } else if ("bulletin".equalsIgnoreCase(category)) {
            if (!prefs.isNotifBulletinsEnabled()) return;
            channelId = NotificationHelper.CHANNEL_BULLETINS;
        } else if ("rain".equalsIgnoreCase(category)) {
            if (!prefs.isNotifRainEnabled()) return;
            channelId = NotificationHelper.CHANNEL_RAIN;
        } else if ("community".equalsIgnoreCase(category)) {
            if (!prefs.isNotifCommunityEnabled()) return;
            channelId = NotificationHelper.CHANNEL_COMMUNITY;
        } else {
            if (!prefs.isNotifAlertsEnabled()) return;
        }

        String alertId = data.get("alertId");
        String fcmKey = (alertId != null && !alertId.trim().isEmpty())
                ? "CLOUD|" + alertId.trim()
                : "FCM|" + category.toLowerCase(java.util.Locale.US)
                + "|" + severity.toUpperCase(java.util.Locale.US)
                + "|" + title.trim() + "|" + body.trim();

        if (prefs.isAlertNotified(fcmKey) || prefs.isAlertRead(fcmKey)) {
            return; // Already shown once — do not notify a second time
        }

        int id = fcmKey.hashCode();
        String location = data.get("location") != null ? data.get("location") : prefs.getActiveLocationName();
        boolean delivered = NotificationHelper.showWeatherNotification(
                this, channelId, severity, title, body, id, fcmKey, location, null);
        if (delivered) {
            prefs.markAlertNotified(fcmKey);
        }
    }
}
