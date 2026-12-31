package com.example.widget;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.SystemClock;
import android.widget.RemoteViews;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.example.R;
import com.example.data.model.WeatherSnapshot;
import com.example.data.prefs.PreferencesManager;
import com.example.data.repository.WeatherRepository;
import com.example.domain.WeatherFormatter;
import com.example.notifications.WeatherSyncWorker;
import com.example.ui.splash.SplashActivity;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Android Home Screen AppWidgetProvider for Kaktarua (কাকতাড়ুয়া).
 *
 * Real-time synchronization architecture (battery-friendly & Play Policy compliant):
 * 1. 15-minute periodic WorkManager sync (active only while at least 1 widget is placed).
 * 2. Non-waking ELAPSED_REALTIME 10-minute inexact AlarmManager tick so widgets stay fresh
 *    while the user's phone is awake (including MIUI/HyperOS devices that throttle updatePeriodMillis).
 * 3. Instant push from MainActivity, WeatherSyncWorker, and location/settings changes.
 * 4. 1-tap refresh button with immediate "Syncing..." visual feedback and zero offline blanking.
 */
public class KaktaruaWeatherWidgetProvider extends AppWidgetProvider {

    public static final String ACTION_WIDGET_REFRESH = "com.aistudio.kaktarua.ACTION_WIDGET_REFRESH";
    public static final String ACTION_WIDGET_ALARM_SYNC = "com.aistudio.kaktarua.ACTION_WIDGET_ALARM_SYNC";

    private static final int REQ_OPEN_APP = 5101;
    private static final int REQ_MANUAL_REFRESH = 5102;
    private static final int REQ_ALARM_SYNC = 5103;
    private static final long ALARM_INTERVAL_MS = 10 * 60 * 1000L; // 10 minutes while device is awake

    private static final ExecutorService WIDGET_EXECUTOR = Executors.newSingleThreadExecutor();

    @Override
    public void onEnabled(Context context) {
        super.onEnabled(context);
        Context appCtx = context.getApplicationContext();
        scheduleRealtimeSync(appCtx);
        requestAsyncRefresh(appCtx);
    }

    @Override
    public void onDisabled(Context context) {
        super.onDisabled(context);
        cancelRealtimeSync(context.getApplicationContext());
    }

    @Override
    public void onUpdate(Context context, AppWidgetManager appWidgetManager, int[] appWidgetIds) {
        if (appWidgetIds == null || appWidgetIds.length == 0) return;
        Context appCtx = context.getApplicationContext();
        scheduleRealtimeSync(appCtx);
        PendingResult pendingResult = goAsync();
        WIDGET_EXECUTOR.execute(() -> {
            try {
                fetchAndPushToWidgets(appCtx, appWidgetManager, appWidgetIds);
            } finally {
                finishQuietly(pendingResult);
            }
        });
    }

    @Override
    public void onAppWidgetOptionsChanged(Context context, AppWidgetManager appWidgetManager,
                                          int appWidgetId, Bundle newOptions) {
        super.onAppWidgetOptionsChanged(context, appWidgetManager, appWidgetId, newOptions);
        Context appCtx = context.getApplicationContext();
        scheduleRealtimeSync(appCtx);
        WIDGET_EXECUTOR.execute(() -> fetchAndPushToWidgets(appCtx, appWidgetManager, new int[]{appWidgetId}));
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        super.onReceive(context, intent);
        if (intent == null || intent.getAction() == null) return;
        String action = intent.getAction();

        boolean isManualRefresh = ACTION_WIDGET_REFRESH.equals(action);
        boolean isSystemOrAlarmSync = ACTION_WIDGET_ALARM_SYNC.equals(action)
                || Intent.ACTION_TIME_CHANGED.equals(action)
                || Intent.ACTION_TIMEZONE_CHANGED.equals(action)
                || Intent.ACTION_MY_PACKAGE_REPLACED.equals(action);

        if (!isManualRefresh && !isSystemOrAlarmSync) return;

        Context appCtx = context.getApplicationContext();
        AppWidgetManager mgr = AppWidgetManager.getInstance(appCtx);
        if (mgr == null) return;
        int[] ids = mgr.getAppWidgetIds(new ComponentName(appCtx, KaktaruaWeatherWidgetProvider.class));
        if (ids == null || ids.length == 0) {
            cancelRealtimeSync(appCtx);
            return;
        }

        scheduleRealtimeSync(appCtx);

        if (isManualRefresh) {
            showSyncingIndicator(appCtx, mgr, ids);
        }

        PendingResult pendingResult = goAsync();
        WIDGET_EXECUTOR.execute(() -> {
            try {
                fetchAndPushToWidgets(appCtx, mgr, ids);
            } finally {
                finishQuietly(pendingResult);
            }
        });
    }

    /**
     * Ensures background real-time sync is scheduled whenever at least one Kaktarua widget
     * exists on the user's home screen (safe to call on app launch / resume).
     */
    public static void ensureRealtimeSyncScheduled(@NonNull Context context) {
        Context appCtx = context.getApplicationContext();
        AppWidgetManager mgr = AppWidgetManager.getInstance(appCtx);
        if (mgr == null) return;
        int[] ids = mgr.getAppWidgetIds(new ComponentName(appCtx, KaktaruaWeatherWidgetProvider.class));
        if (ids != null && ids.length > 0) {
            scheduleRealtimeSync(appCtx);
        } else {
            cancelRealtimeSync(appCtx);
        }
    }

    private static void scheduleRealtimeSync(@NonNull Context appCtx) {
        // 1. WorkManager 15-min periodic sync (survives Doze and device reboots)
        WeatherSyncWorker.scheduleWidgetUpdates(appCtx);

        // 2. Non-waking ELAPSED_REALTIME 10-min inexact repeating alarm (zero SCHEDULE_EXACT_ALARM needed)
        try {
            AlarmManager am = (AlarmManager) appCtx.getSystemService(Context.ALARM_SERVICE);
            if (am != null) {
                PendingIntent pi = buildAlarmPendingIntent(appCtx);
                long firstTrigger = SystemClock.elapsedRealtime() + ALARM_INTERVAL_MS;
                am.setInexactRepeating(AlarmManager.ELAPSED_REALTIME, firstTrigger, ALARM_INTERVAL_MS, pi);
            }
        } catch (Exception ignored) {}
    }

    private static void cancelRealtimeSync(@NonNull Context appCtx) {
        WeatherSyncWorker.cancelWidgetUpdates(appCtx);
        try {
            AlarmManager am = (AlarmManager) appCtx.getSystemService(Context.ALARM_SERVICE);
            if (am != null) {
                am.cancel(buildAlarmPendingIntent(appCtx));
            }
        } catch (Exception ignored) {}
    }

    private static PendingIntent buildAlarmPendingIntent(@NonNull Context appCtx) {
        Intent alarmIntent = new Intent(appCtx, KaktaruaWeatherWidgetProvider.class);
        alarmIntent.setAction(ACTION_WIDGET_ALARM_SYNC);
        return PendingIntent.getBroadcast(
                appCtx,
                REQ_ALARM_SYNC,
                alarmIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );
    }

    /**
     * Offloads widget RemoteViews building & AppWidgetManager Binder IPC to a background thread.
     */
    public static void updateAllWidgetsAsync(@NonNull Context context, @Nullable WeatherSnapshot snapshot) {
        if (snapshot == null) return;
        final Context appCtx = context.getApplicationContext();
        WIDGET_EXECUTOR.execute(() -> {
            try {
                updateAllWidgets(appCtx, snapshot);
            } catch (Throwable ignored) {}
        });
    }

    /**
     * Immediately pushes a fresh WeatherSnapshot from MainActivity or WeatherSyncWorker
     * into all active Kaktarua home screen widgets.
     */
    public static void updateAllWidgets(@NonNull Context context, @Nullable WeatherSnapshot snapshot) {
        if (snapshot == null) return;
        Context appCtx = context.getApplicationContext();
        AppWidgetManager mgr = AppWidgetManager.getInstance(appCtx);
        if (mgr == null) return;
        int[] ids = mgr.getAppWidgetIds(new ComponentName(appCtx, KaktaruaWeatherWidgetProvider.class));
        if (ids == null || ids.length == 0) return;

        PreferencesManager prefs = new PreferencesManager(appCtx);
        RemoteViews views = buildRemoteViews(appCtx, snapshot, prefs);
        for (int widgetId : ids) {
            mgr.updateAppWidget(widgetId, views);
        }
    }

    /**
     * Triggers an async refresh of all active home screen widgets (e.g. after unit/language change).
     */
    public static void requestAsyncRefresh(@NonNull Context context) {
        Context appCtx = context.getApplicationContext();
        AppWidgetManager mgr = AppWidgetManager.getInstance(appCtx);
        if (mgr == null) return;
        int[] ids = mgr.getAppWidgetIds(new ComponentName(appCtx, KaktaruaWeatherWidgetProvider.class));
        if (ids == null || ids.length == 0) return;
        WIDGET_EXECUTOR.execute(() -> fetchAndPushToWidgets(appCtx, mgr, ids));
    }

    private static void showSyncingIndicator(@NonNull Context appCtx,
                                             @NonNull AppWidgetManager mgr,
                                             @NonNull int[] appWidgetIds) {
        try {
            PreferencesManager prefs = new PreferencesManager(appCtx);
            boolean isBn = prefs.isBengali();
            String brandShort = isBn ? "কাকতাড়ুয়া" : "Kaktarua";
            String syncing = isBn ? "আপডেট হচ্ছে..." : "Syncing...";
            RemoteViews partial = new RemoteViews(appCtx.getPackageName(), R.layout.widget_kaktarua_weather);
            partial.setTextViewText(R.id.tv_widget_updated, brandShort + " • " + syncing);
            for (int widgetId : appWidgetIds) {
                mgr.partiallyUpdateAppWidget(widgetId, partial);
            }
        } catch (Exception ignored) {}
    }

    private static void fetchAndPushToWidgets(@NonNull Context appCtx,
                                              @NonNull AppWidgetManager mgr,
                                              @NonNull int[] appWidgetIds) {
        PreferencesManager prefs = new PreferencesManager(appCtx);
        WeatherRepository repo = WeatherRepository.getInstance(appCtx);
        try {
            WeatherSnapshot snap = repo.loadWeatherBlocking(
                    prefs.getActiveLocationName(),
                    prefs.getActiveLocationAdmin(),
                    prefs.getActiveLocationCountry(),
                    prefs.getActiveLat(),
                    prefs.getActiveLon()
            );
            RemoteViews views = buildRemoteViews(appCtx, snap, prefs);
            for (int widgetId : appWidgetIds) {
                mgr.updateAppWidget(widgetId, views);
            }
        } catch (Exception ignored) {
            // Fall back to latest Room cached weather instead of blanking out the widget offline
            WeatherSnapshot cached = repo.getCachedWeatherBlocking(prefs.getActiveLat(), prefs.getActiveLon());
            RemoteViews fallback = (cached != null)
                    ? buildRemoteViews(appCtx, cached, prefs)
                    : buildPlaceholderViews(appCtx, prefs);
            for (int widgetId : appWidgetIds) {
                mgr.updateAppWidget(widgetId, fallback);
            }
        }
    }

    private static RemoteViews buildRemoteViews(@NonNull Context ctx,
                                                @NonNull WeatherSnapshot s,
                                                @NonNull PreferencesManager prefs) {
        boolean isBn = prefs.isBengali();
        RemoteViews views = new RemoteViews(ctx.getPackageName(), R.layout.widget_kaktarua_weather);

        String location = com.example.util.BangladeshDistrictNormalizer.formatDisplayLocation(
                (s.locationName != null && !s.locationName.isEmpty()) ? s.locationName : prefs.getActiveLocationName(),
                (s.adminArea != null && !s.adminArea.isEmpty()) ? s.adminArea : prefs.getActiveLocationAdmin(),
                (s.country != null && !s.country.isEmpty()) ? s.country : prefs.getActiveLocationCountry(),
                s.latitude,
                s.longitude,
                isBn);
        views.setTextViewText(R.id.tv_widget_location, location);

        String clock = WeatherFormatter.formatShortClock(s.fetchedAtMillis, prefs);
        String brandShort = isBn ? "কাকতাড়ুয়া" : "Kaktarua";
        views.setTextViewText(R.id.tv_widget_updated, brandShort + " • " + clock);

        views.setTextViewText(R.id.tv_widget_temp, WeatherFormatter.formatTempNumber(s.temperatureC, prefs));
        views.setTextViewText(R.id.tv_widget_condition, WeatherFormatter.weatherDescription(s.weatherCode, isBn));

        String hiLo = "↑" + WeatherFormatter.formatTempNumber(s.todayMaxC, prefs)
                + "  ↓" + WeatherFormatter.formatTempNumber(s.todayMinC, prefs);
        views.setTextViewText(R.id.tv_widget_hilo, hiLo);

        int iconRes = (!s.dayTime && (s.weatherCode == 0 || s.weatherCode == 1))
                ? R.drawable.ic_weather_moon
                : WeatherFormatter.weatherIconRes(s.weatherCode);
        views.setImageViewResource(R.id.img_widget_icon, iconRes);

        int rainChance = 0;
        if (s.daily != null && !s.daily.isEmpty()) {
            rainChance = s.daily.get(0).rainProbabilityMax;
        } else if (s.hourly != null && !s.hourly.isEmpty()) {
            rainChance = s.hourly.get(0).rainProbability;
        }

        views.setTextViewText(R.id.tv_widget_humidity_lbl, isBn ? "আর্দ্রতা" : "Humidity");
        views.setTextViewText(R.id.tv_widget_humidity, s.humidity + "%");

        views.setTextViewText(R.id.tv_widget_rain_lbl, isBn ? "বৃষ্টি" : "Rain");
        views.setTextViewText(R.id.tv_widget_rain, rainChance + "%");

        views.setTextViewText(R.id.tv_widget_wind_lbl, isBn ? "বাতাস" : "Wind");
        views.setTextViewText(R.id.tv_widget_wind, WeatherFormatter.formatWind(s.windSpeedKmh, prefs));

        if (s.usAqi != null) {
            views.setTextViewText(R.id.tv_widget_aqi_lbl, isBn ? "বায়ুমান" : "AQI");
            views.setTextViewText(R.id.tv_widget_aqi, String.valueOf(s.usAqi));
        } else {
            views.setTextViewText(R.id.tv_widget_aqi_lbl, isBn ? "অনুভূত" : "Feels");
            views.setTextViewText(R.id.tv_widget_aqi, WeatherFormatter.formatTempNumber(s.feelsLikeC, prefs));
        }

        attachClickIntents(ctx, views);
        return views;
    }

    private static RemoteViews buildPlaceholderViews(@NonNull Context ctx, @NonNull PreferencesManager prefs) {
        boolean isBn = prefs.isBengali();
        RemoteViews views = new RemoteViews(ctx.getPackageName(), R.layout.widget_kaktarua_weather);
        String placeholderLoc = com.example.util.BangladeshDistrictNormalizer.formatDisplayLocation(
                prefs.getActiveLocationName(),
                prefs.getActiveLocationAdmin(),
                prefs.getActiveLocationCountry(),
                prefs.getActiveLat(),
                prefs.getActiveLon(),
                isBn);
        views.setTextViewText(R.id.tv_widget_location, placeholderLoc);
        views.setTextViewText(R.id.tv_widget_updated, isBn ? "কাকতাড়ুয়া" : "Kaktarua");
        views.setTextViewText(R.id.tv_widget_temp, "--°");
        views.setTextViewText(R.id.tv_widget_condition, isBn ? "রিফ্রেশ করতে ট্যাপ করুন" : "Tap to refresh");
        views.setTextViewText(R.id.tv_widget_hilo, "↑--°  ↓--°");
        views.setTextViewText(R.id.tv_widget_humidity, "--%");
        views.setTextViewText(R.id.tv_widget_rain, "--%");
        views.setTextViewText(R.id.tv_widget_wind, "--");
        views.setTextViewText(R.id.tv_widget_aqi, "--");
        attachClickIntents(ctx, views);
        return views;
    }

    private static void attachClickIntents(@NonNull Context ctx, @NonNull RemoteViews views) {
        Intent openApp = new Intent(ctx, SplashActivity.class);
        openApp.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent openPending = PendingIntent.getActivity(
                ctx, REQ_OPEN_APP, openApp, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        views.setOnClickPendingIntent(R.id.widget_root, openPending);

        Intent refreshIntent = new Intent(ctx, KaktaruaWeatherWidgetProvider.class);
        refreshIntent.setAction(ACTION_WIDGET_REFRESH);
        PendingIntent refreshPending = PendingIntent.getBroadcast(
                ctx, REQ_MANUAL_REFRESH, refreshIntent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        views.setOnClickPendingIntent(R.id.btn_widget_refresh, refreshPending);
    }

    private static void finishQuietly(@Nullable PendingResult pendingResult) {
        if (pendingResult != null) {
            try { pendingResult.finish(); } catch (Exception ignored) {}
        }
    }
}
