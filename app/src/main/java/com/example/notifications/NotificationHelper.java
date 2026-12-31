package com.example.notifications;

import android.Manifest;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.os.Build;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.drawable.IconCompat;

import com.example.R;
import com.example.data.model.WeatherSnapshot;
import com.example.data.prefs.PreferencesManager;
import com.example.domain.WeatherFormatter;
import com.example.ui.main.MainActivity;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;

/**
 * Manages Kaktarua WeatherBird notification channels, Google Weather-style hourly quick weather updates,
 * severity filtering, and quiet hours.
 * CRITICAL RULE: EMERGENCY alerts are NEVER suppressed by quiet hours.
 */
public final class NotificationHelper {

    public static final String CHANNEL_EMERGENCY = "kaktarua_emergency_alerts";
    public static final String CHANNEL_WARNINGS = "kaktarua_weather_warnings";
    public static final String CHANNEL_BULLETINS = "kaktarua_meteorologist_bulletins";
    public static final String CHANNEL_RAIN = "kaktarua_rain_briefings";
    public static final String CHANNEL_COMMUNITY = "kaktarua_community_updates";
    public static final String CHANNEL_HOURLY_QUICK = "kaktarua_hourly_quick_updates";

    public static final int NOTIFICATION_ID_HOURLY_QUICK = 4001;

    private static final java.util.concurrent.atomic.AtomicBoolean CHANNELS_CREATED =
            new java.util.concurrent.atomic.AtomicBoolean(false);
    private static final java.util.concurrent.ExecutorService NOTIF_EXECUTOR =
            java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "kaktarua-notif-worker");
                t.setPriority(Thread.NORM_PRIORITY - 1);
                return t;
            });

    private NotificationHelper() {}

    public static void createChannels(Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        if (!CHANNELS_CREATED.compareAndSet(false, true)) return;
        NotificationManager nm = context.getApplicationContext().getSystemService(NotificationManager.class);
        if (nm == null) {
            CHANNELS_CREATED.set(false);
            return;
        }

        NotificationChannel emergency = new NotificationChannel(
                CHANNEL_EMERGENCY, "Emergency Weather Alerts", NotificationManager.IMPORTANCE_HIGH);
        emergency.setDescription("Critical cyclones, flash floods, and severe storm emergencies.");
        emergency.enableVibration(true);
        emergency.setBypassDnd(true);

        NotificationChannel warnings = new NotificationChannel(
                CHANNEL_WARNINGS, "Weather Warnings & Advisories", NotificationManager.IMPORTANCE_DEFAULT);
        warnings.setDescription("Thunderstorm, heatwave, cold wave, heavy rain, and fog warnings.");

        NotificationChannel bulletins = new NotificationChannel(
                CHANNEL_BULLETINS, "WeatherBird Meteorologist Bulletins", NotificationManager.IMPORTANCE_DEFAULT);
        bulletins.setDescription("Human-authored meteorologist forecasts and official bulletins.");

        NotificationChannel rain = new NotificationChannel(
                CHANNEL_RAIN, "Rain & Daily Briefings", NotificationManager.IMPORTANCE_LOW);
        rain.setDescription("Morning/evening weather summaries and rain reminders.");

        NotificationChannel community = new NotificationChannel(
                CHANNEL_COMMUNITY, "Community Weather Reports", NotificationManager.IMPORTANCE_LOW);
        community.setDescription("Optional verified WeatherBird community observations.");

        NotificationChannel hourlyQuick = new NotificationChannel(
                CHANNEL_HOURLY_QUICK,
                context.getString(R.string.notif_hourly_quick_channel),
                NotificationManager.IMPORTANCE_LOW);
        hourlyQuick.setDescription(context.getString(R.string.notif_hourly_quick_channel_desc));
        hourlyQuick.setShowBadge(false);
        hourlyQuick.enableVibration(false);
        hourlyQuick.setSound(null, null);

        nm.createNotificationChannel(emergency);
        nm.createNotificationChannel(warnings);
        nm.createNotificationChannel(bulletins);
        nm.createNotificationChannel(rain);
        nm.createNotificationChannel(community);
        nm.createNotificationChannel(hourlyQuick);
    }

    public static boolean isInQuietHours(PreferencesManager prefs) {
        if (!prefs.isQuietHoursEnabled()) return false;
        int hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        int start = prefs.getQuietStartHour();
        int end = prefs.getQuietEndHour();
        if (start <= end) {
            return hour >= start && hour < end;
        }
        return hour >= start || hour < end;
    }

    public static boolean hasNotificationPermission(Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true;
        return ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
                == PackageManager.PERMISSION_GRANTED;
    }

    public static boolean showWeatherNotification(Context context, String channelId, String severity,
                                                  String title, String body, int notificationId) {
        return showWeatherNotification(context, channelId, severity, title, body, notificationId,
                null, null, null);
    }

    public static boolean showWeatherNotification(Context context, String channelId, String severity,
                                                  String title, String body, int notificationId,
                                                  @Nullable String dedupId,
                                                  @Nullable String location,
                                                  @Nullable com.example.data.model.CloudModels.WeatherAlertItem linkedAlert) {
        PreferencesManager prefs = new PreferencesManager(context);
        boolean isEmergency = "EMERGENCY".equalsIgnoreCase(severity);

        long now = System.currentTimeMillis();
        String safeDedup = (dedupId != null && !dedupId.trim().isEmpty())
                ? dedupId.trim()
                : ("NOTIF|" + channelId + "|" + notificationId + "|" + (title != null ? title.trim() : ""));
        NotificationInboxStore.recordNotification(
                context,
                safeDedup,
                NotificationInboxStore.categoryForChannel(channelId),
                severity != null ? severity : "INFO",
                title != null ? title : "",
                body != null ? body : "",
                location != null ? location : prefs.getActiveLocationName(),
                now,
                linkedAlert
        );

        // Quiet hours never suppress EMERGENCY alerts
        if (!isEmergency && isInQuietHours(prefs)) {
            return false;
        }

        if (!hasNotificationPermission(context)) {
            return false;
        }

        Intent notifIntent = new Intent(context, com.example.ui.notifications.NotificationsActivity.class);
        Intent parentIntent = new Intent(context, MainActivity.class);
        parentIntent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pi = androidx.core.app.TaskStackBuilder.create(context)
                .addNextIntent(parentIntent)
                .addNextIntent(notifIntent)
                .getPendingIntent(notificationId, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Bitmap brandLargeIcon = buildCircularAppIconBitmap(context, R.drawable.img_kaktarua_icon_fg, 128);
        NotificationCompat.Builder builder = new NotificationCompat.Builder(context, channelId)
                .setSmallIcon(R.drawable.ic_kaktarua_notif)
                .setColor(ContextCompat.getColor(context, R.color.md_primary))
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(body))
                .setAutoCancel(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(pi)
                .setPriority(isEmergency ? NotificationCompat.PRIORITY_MAX : NotificationCompat.PRIORITY_DEFAULT);

        if (brandLargeIcon != null) {
            builder.setLargeIcon(brandLargeIcon);
        }

        if (!prefs.isNotifSoundEnabled() && !isEmergency) {
            builder.setSilent(true);
        }

        NotificationManagerCompat.from(context).notify(notificationId, builder.build());
        return true;
    }

    /**
     * Posts or refreshes a single in-place modern minimal weather notification using
     * DecoratedCustomViewStyle with clean collapsed and expanded RemoteViews layouts
     * (hero temperature, city & condition, aligned 3-hour forecast + metric column, and
     * 1-tap Refresh & Forecast actions).
     */
    /**
     * Offloads RemoteViews + Bitmap rendering and NotificationManager IPC to a background worker
     * so calling from MainActivity never stalls the UI thread.
     */
    public static void showHourlyQuickWeatherNotificationAsync(@NonNull Context context,
                                                               @Nullable WeatherSnapshot snap) {
        if (snap == null) return;
        final Context appCtx = context.getApplicationContext();
        NOTIF_EXECUTOR.execute(() -> {
            try {
                showHourlyQuickWeatherNotification(appCtx, snap);
            } catch (Throwable ignored) {}
        });
    }

    public static void showHourlyQuickWeatherNotification(@NonNull Context context,
                                                          @Nullable WeatherSnapshot snap) {
        if (snap == null) return;
        PreferencesManager prefs = new PreferencesManager(context);
        if (!prefs.isNotifHourlyQuickEnabled()) {
            cancelHourlyQuickWeatherNotification(context);
            return;
        }
        if (isInQuietHours(prefs) || !hasNotificationPermission(context)) {
            return;
        }

        createChannels(context);

        boolean isBn = prefs.isBengali();
        String tempNumRaw = WeatherFormatter.formatTempNumber(snap.temperatureC, prefs);
        String tempDisplay = formatLocalized(tempNumRaw, isBn);
        String highDisplay = formatLocalized(WeatherFormatter.formatTempNumber(snap.todayMaxC, prefs), isBn);
        String lowDisplay = formatLocalized(WeatherFormatter.formatTempNumber(snap.todayMinC, prefs), isBn);
        String desc = WeatherFormatter.weatherDescription(snap.weatherCode, isBn);
        String location = (snap.locationName != null && !snap.locationName.trim().isEmpty())
                ? snap.locationName.trim() : "Bangladesh";
        int todayRainProb = (snap.daily != null && !snap.daily.isEmpty())
                ? snap.daily.get(0).rainProbabilityMax : 0;
        String humPct = formatLocalized(snap.humidity + "%", isBn);
        String rainPct = formatLocalized(todayRainProb + "%", isBn);
        String windDisplay = formatLocalized(WeatherFormatter.formatWind(snap.windSpeedKmh, prefs), isBn);

        // Clean concise strings for accessibility, lockscreen fallback, and Notification Center
        String cleanTitle = location + "  •  " + tempDisplay + " " + desc;
        String collapsedSubLine = isBn
                ? ("↑" + highDisplay + "  ↓" + lowDisplay + "  •  "
                    + (todayRainProb >= 20 ? ("বৃষ্টি " + rainPct) : ("আর্দ্রতা " + humPct)))
                : ("H " + highDisplay + "  L " + lowDisplay + "  •  "
                    + (todayRainProb >= 20 ? ("Rain " + rainPct) : ("Humidity " + humPct)));
        String cleanInboxSummary = isBn
                ? ("সর্বোচ্চ " + highDisplay + " / সর্বনিম্ন " + lowDisplay
                    + "  •  আর্দ্রতা " + humPct + "  •  বাতাস " + windDisplay)
                : ("H " + highDisplay + " / L " + lowDisplay
                    + "  •  Humidity " + humPct + "  •  Wind " + windDisplay);

        String updatedTime = formatLocalized(
                WeatherFormatter.formatShortClock(
                        snap.fetchedAtMillis > 0 ? snap.fetchedAtMillis : System.currentTimeMillis(), prefs),
                isBn
        );
        String subText = updatedTime;

        // Build clean minimal collapsed RemoteViews
        android.widget.RemoteViews collapsedRv = new android.widget.RemoteViews(
                context.getPackageName(), R.layout.notif_weather_collapsed);
        collapsedRv.setTextViewText(R.id.notif_temp_main, tempDisplay);
        collapsedRv.setTextViewText(R.id.notif_title_line, location + " · " + desc);
        collapsedRv.setTextViewText(R.id.notif_sub_line, collapsedSubLine);
        Bitmap mainWeatherBmp = drawableToBitmap(context, WeatherFormatter.weatherIconRes(snap.weatherCode), 112);
        if (mainWeatherBmp != null) {
            collapsedRv.setImageViewBitmap(R.id.notif_weather_icon, mainWeatherBmp);
        }

        // Build clean minimal expanded RemoteViews
        android.widget.RemoteViews expandedRv = new android.widget.RemoteViews(
                context.getPackageName(), R.layout.notif_weather_expanded);
        expandedRv.setTextViewText(R.id.notif_exp_temp, tempDisplay);
        expandedRv.setTextViewText(R.id.notif_exp_location, location);
        expandedRv.setTextViewText(R.id.notif_exp_condition,
                desc + "  ·  ↑" + highDisplay + " ↓" + lowDisplay);
        if (mainWeatherBmp != null) {
            expandedRv.setImageViewBitmap(R.id.notif_exp_icon, mainWeatherBmp);
        }

        // Populate 3 clean aligned hourly forecast columns
        java.util.List<WeatherSnapshot.HourlyPoint> nextThree = pickNextThreeHours(snap);
        int[] timeIds = {R.id.notif_h1_time, R.id.notif_h2_time, R.id.notif_h3_time};
        int[] iconIds = {R.id.notif_h1_icon, R.id.notif_h2_icon, R.id.notif_h3_icon};
        int[] tempIds = {R.id.notif_h1_temp, R.id.notif_h2_temp, R.id.notif_h3_temp};
        int[] colIds = {R.id.notif_col_1, R.id.notif_col_2, R.id.notif_col_3};
        for (int i = 0; i < 3; i++) {
            if (i < nextThree.size()) {
                WeatherSnapshot.HourlyPoint hp = nextThree.get(i);
                expandedRv.setViewVisibility(colIds[i], android.view.View.VISIBLE);
                expandedRv.setTextViewText(timeIds[i],
                        formatLocalized(WeatherFormatter.formatIsoHourShort(hp.isoTime, prefs), isBn));
                expandedRv.setTextViewText(tempIds[i],
                        formatLocalized(WeatherFormatter.formatTempNumber(hp.temperatureC, prefs), isBn));
                Bitmap hBmp = drawableToBitmap(context, WeatherFormatter.weatherIconRes(hp.weatherCode), 64);
                if (hBmp != null) {
                    expandedRv.setImageViewBitmap(iconIds[i], hBmp);
                }
            } else {
                expandedRv.setViewVisibility(colIds[i], android.view.View.GONE);
            }
        }

        // 4th Column: Rain probability when relevant (>= 20%), otherwise Humidity
        if (todayRainProb >= 20) {
            expandedRv.setTextViewText(R.id.notif_metric_label, isBn ? "বৃষ্টি" : "Rain");
            expandedRv.setTextViewText(R.id.notif_metric_value, rainPct);
            Bitmap rainBmp = drawableToBitmap(context, R.drawable.ic_metric_rain_cloud, 64);
            if (rainBmp != null) expandedRv.setImageViewBitmap(R.id.notif_metric_icon, rainBmp);
        } else {
            expandedRv.setTextViewText(R.id.notif_metric_label, isBn ? "আর্দ্রতা" : "Humidity");
            expandedRv.setTextViewText(R.id.notif_metric_value, humPct);
            Bitmap humBmp = drawableToBitmap(context, R.drawable.ic_metric_humidity_drop, 64);
            if (humBmp != null) expandedRv.setImageViewBitmap(R.id.notif_metric_icon, humBmp);
        }

        // Open Home on notification body tap
        Intent homeIntent = new Intent(context, MainActivity.class);
        homeIntent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent homePi = PendingIntent.getActivity(
                context, NOTIFICATION_ID_HOURLY_QUICK, homeIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        // Action 1: Immediate background Refresh right from the notification shade
        Intent refreshIntent = new Intent(context, QuickWeatherRefreshReceiver.class);
        refreshIntent.setAction(QuickWeatherRefreshReceiver.ACTION_REFRESH_QUICK_WEATHER);
        PendingIntent refreshPi = PendingIntent.getBroadcast(
                context, NOTIFICATION_ID_HOURLY_QUICK + 1, refreshIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        // Action 2: Jump directly to Forecast tab
        Intent forecastIntent = new Intent(context, MainActivity.class);
        forecastIntent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        forecastIntent.putExtra(MainActivity.EXTRA_OPEN_TAB, R.id.nav_forecast);
        PendingIntent forecastPi = PendingIntent.getActivity(
                context, NOTIFICATION_ID_HOURLY_QUICK + 2, forecastIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        NotificationCompat.Builder builder = new NotificationCompat.Builder(context, CHANNEL_HOURLY_QUICK)
                .setContentTitle(cleanTitle)
                .setContentText(collapsedSubLine)
                .setSubText(subText)
                .setStyle(new NotificationCompat.DecoratedCustomViewStyle())
                .setCustomContentView(collapsedRv)
                .setCustomBigContentView(expandedRv)
                .setContentIntent(homePi)
                .setOnlyAlertOnce(true)
                .setSilent(true)
                .setAutoCancel(false)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setCategory(NotificationCompat.CATEGORY_STATUS)
                .setWhen(System.currentTimeMillis())
                .setShowWhen(false)
                .addAction(0, context.getString(R.string.notif_action_refresh), refreshPi)
                .addAction(0, context.getString(R.string.notif_action_forecast), forecastPi);

        builder.setColor(ContextCompat.getColor(context, R.color.md_primary));
        IconCompat tempIcon = buildTemperatureStatusIcon(tempNumRaw);
        if (tempIcon != null) {
            builder.setSmallIcon(tempIcon);
        } else {
            builder.setSmallIcon(R.drawable.ic_kaktarua_notif);
        }

        NotificationManagerCompat.from(context).notify(NOTIFICATION_ID_HOURLY_QUICK, builder.build());

        // Record once per hour bucket in the Notification Center with clean minimal summary
        String hourBucket = new SimpleDateFormat("yyyyMMddHH", Locale.US).format(new Date());
        NotificationInboxStore.recordNotification(
                context,
                "HOURLY|" + hourBucket + "|" + location,
                NotificationInboxStore.CAT_WEATHER_UPDATE,
                "INFO",
                cleanTitle,
                cleanInboxSummary,
                location,
                System.currentTimeMillis(),
                null
        );
    }

    public static void cancelHourlyQuickWeatherNotification(@NonNull Context context) {
        NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID_HOURLY_QUICK);
    }

    @NonNull
    private static java.util.List<WeatherSnapshot.HourlyPoint> pickNextThreeHours(@NonNull WeatherSnapshot snap) {
        java.util.List<WeatherSnapshot.HourlyPoint> out = new java.util.ArrayList<>(3);
        if (snap.hourly == null || snap.hourly.isEmpty()) return out;
        String nowHourKey = new SimpleDateFormat("yyyy-MM-dd'T'HH", Locale.US).format(new Date());
        int startIdx = 0;
        for (int i = 0; i < snap.hourly.size(); i++) {
            String iso = snap.hourly.get(i).isoTime;
            if (iso != null && iso.compareTo(nowHourKey) > 0) {
                startIdx = i;
                break;
            }
        }
        for (int i = startIdx; i < snap.hourly.size() && out.size() < 3; i++) {
            WeatherSnapshot.HourlyPoint hp = snap.hourly.get(i);
            if (hp != null && hp.isoTime != null) {
                out.add(hp);
            }
        }
        return out;
    }

    @NonNull
    private static String formatLocalized(@NonNull String input, boolean isBn) {
        if (!isBn) return input;
        return com.example.domain.CardSummaryGenerator.toBanglaDigits(input);
    }

    @Nullable
    private static IconCompat buildTemperatureStatusIcon(@NonNull String tempText) {
        try {
            int size = 96;
            Bitmap bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(bmp);
            Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            paint.setColor(Color.WHITE);
            paint.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
            paint.setTextAlign(Paint.Align.CENTER);
            float textSize = tempText.length() >= 4 ? 50f : 62f;
            paint.setTextSize(textSize);
            Paint.FontMetrics fm = paint.getFontMetrics();
            float y = (size / 2f) - ((fm.ascent + fm.descent) / 2f);
            canvas.drawText(tempText, size / 2f, y, paint);
            return IconCompat.createWithBitmap(bmp);
        } catch (Exception ignored) {
            return null;
        }
    }

    @Nullable
    private static Bitmap drawableToBitmap(@NonNull Context context, int resId, int sizePx) {
        try {
            Drawable drawable = ContextCompat.getDrawable(context, resId);
            if (drawable == null) return null;
            Bitmap bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(bmp);
            drawable.setBounds(0, 0, sizePx, sizePx);
            drawable.draw(canvas);
            return bmp;
        } catch (Exception ignored) {
            return null;
        }
    }

    @Nullable
    private static Bitmap buildCircularAppIconBitmap(@NonNull Context context, int resId, int sizePx) {
        try {
            Bitmap src = drawableToBitmap(context, resId, sizePx);
            if (src == null) return null;
            Bitmap out = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(out);
            Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            android.graphics.Path clip = new android.graphics.Path();
            clip.addCircle(sizePx / 2f, sizePx / 2f, sizePx / 2f, android.graphics.Path.Direction.CW);
            canvas.clipPath(clip);
            canvas.drawBitmap(src, 0, 0, paint);
            src.recycle();
            return out;
        } catch (Exception ignored) {
            return null;
        }
    }
}
