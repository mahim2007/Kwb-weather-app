package com.example.notifications;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.work.Constraints;
import androidx.work.ExistingPeriodicWorkPolicy;
import androidx.work.ExistingWorkPolicy;
import androidx.work.NetworkType;
import androidx.work.OneTimeWorkRequest;
import androidx.work.PeriodicWorkRequest;
import androidx.work.WorkManager;
import androidx.work.Worker;
import androidx.work.WorkerParameters;

import com.example.data.model.CloudModels;
import com.example.data.model.WeatherSnapshot;
import com.example.data.prefs.PreferencesManager;
import com.example.data.repository.WeatherRepository;
import com.example.domain.AutomatedAlertEngine;

import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Battery-friendly WorkManager background worker that:
 * 1. Refreshes cached weather for the user's active location every hour (Google Weather style).
 * 2. Updates the silent in-place Hourly Quick Weather notification with live temp & next 3h glance.
 * 3. Evaluates and raises severe weather alert notifications when real thresholds are crossed.
 */
public class WeatherSyncWorker extends Worker {

    public static final String UNIQUE_HOURLY_QUICK_WORK = "meghdoot_hourly_quick_update";
    public static final String UNIQUE_PERIODIC_ALERT_WORK = "meghdoot_periodic_weather_sync";
    public static final String UNIQUE_WIDGET_SYNC_WORK = "kaktarua_widget_realtime_sync";
    private static final String UNIQUE_IMMEDIATE_REFRESH_WORK = "meghdoot_quick_weather_now";

    public WeatherSyncWorker(@NonNull Context context, @NonNull WorkerParameters params) {
        super(context, params);
    }

    public static void scheduleWidgetUpdates(@NonNull Context context) {
        Constraints constraints = new Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build();

        PeriodicWorkRequest widgetRequest = new PeriodicWorkRequest.Builder(
                WeatherSyncWorker.class,
                15, TimeUnit.MINUTES,
                5, TimeUnit.MINUTES
        ).setConstraints(constraints).build();

        WorkManager.getInstance(context.getApplicationContext()).enqueueUniquePeriodicWork(
                UNIQUE_WIDGET_SYNC_WORK,
                ExistingPeriodicWorkPolicy.KEEP,
                widgetRequest
        );
    }

    public static void cancelWidgetUpdates(@NonNull Context context) {
        WorkManager.getInstance(context.getApplicationContext())
                .cancelUniqueWork(UNIQUE_WIDGET_SYNC_WORK);
    }

    public static void scheduleHourlyQuickUpdates(@NonNull Context context) {
        Constraints constraints = new Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build();

        PeriodicWorkRequest hourlyRequest = new PeriodicWorkRequest.Builder(
                WeatherSyncWorker.class,
                1, TimeUnit.HOURS,
                15, TimeUnit.MINUTES
        ).setConstraints(constraints).build();

        WorkManager.getInstance(context.getApplicationContext()).enqueueUniquePeriodicWork(
                UNIQUE_HOURLY_QUICK_WORK,
                ExistingPeriodicWorkPolicy.UPDATE,
                hourlyRequest
        );
    }

    public static void cancelHourlyQuickUpdates(@NonNull Context context) {
        WorkManager.getInstance(context.getApplicationContext())
                .cancelUniqueWork(UNIQUE_HOURLY_QUICK_WORK);
        NotificationHelper.cancelHourlyQuickWeatherNotification(context);
    }

    public static void enqueueImmediateQuickUpdate(@NonNull Context context) {
        Constraints constraints = new Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build();
        OneTimeWorkRequest req = new OneTimeWorkRequest.Builder(WeatherSyncWorker.class)
                .setConstraints(constraints)
                .build();
        WorkManager.getInstance(context.getApplicationContext()).enqueueUniqueWork(
                UNIQUE_IMMEDIATE_REFRESH_WORK,
                ExistingWorkPolicy.REPLACE,
                req
        );
    }

    @NonNull
    @Override
    public Result doWork() {
        Context context = getApplicationContext();
        PreferencesManager prefs = new PreferencesManager(context);
        WeatherRepository repo = WeatherRepository.getInstance(context);
        try {
            WeatherSnapshot snap = repo.loadWeatherBlocking(
                    prefs.getActiveLocationName(),
                    prefs.getActiveLocationAdmin(),
                    prefs.getActiveLocationCountry(),
                    prefs.getActiveLat(),
                    prefs.getActiveLon()
            );

            // 1. Update Google Weather-style Hourly Quick Weather Notification in-place
            if (prefs.isNotifHourlyQuickEnabled()) {
                NotificationHelper.showHourlyQuickWeatherNotification(context, snap);
            } else {
                NotificationHelper.cancelHourlyQuickWeatherNotification(context);
            }

            // 1b. Update Android Home Screen Weather Widgets in-place
            com.example.widget.KaktaruaWeatherWidgetProvider.updateAllWidgets(context, snap);

            // 2. Evaluate & raise severe weather alerts if thresholds are crossed
            List<CloudModels.WeatherAlertItem> alerts = AutomatedAlertEngine.evaluate(snap, prefs.isBengali());
            repo.cacheAlerts(alerts);

            if (prefs.isNotifAlertsEnabled()) {
                for (CloudModels.WeatherAlertItem a : alerts) {
                    if ("EMERGENCY".equals(a.severity) || "WARNING".equals(a.severity)) {
                        String alertKey = com.example.ui.home.HomeForecastViews.alertKey(a);
                        if (prefs.isAlertNotified(alertKey) || prefs.isAlertRead(alertKey)) {
                            continue; // Already delivered once — never send the same alert a second time
                        }
                        String channel = "EMERGENCY".equals(a.severity)
                                ? NotificationHelper.CHANNEL_EMERGENCY
                                : NotificationHelper.CHANNEL_WARNINGS;
                        boolean delivered = NotificationHelper.showWeatherNotification(
                                context, channel, a.severity, a.title, a.description, alertKey.hashCode(),
                                alertKey, a.location, a
                        );
                        if (delivered) {
                            prefs.markAlertNotified(alertKey);
                            break; // Avoid notification spam; notify the highest priority new hazard once
                        }
                    }
                }
            }
            return Result.success();
        } catch (Exception e) {
            return Result.retry();
        }
    }
}
