package com.example;

import android.app.Application;

import androidx.work.Constraints;
import androidx.work.ExistingPeriodicWorkPolicy;
import androidx.work.NetworkType;
import androidx.work.PeriodicWorkRequest;
import androidx.work.WorkManager;

import com.example.data.prefs.PreferencesManager;
import com.example.notifications.NotificationHelper;
import com.example.notifications.WeatherSyncWorker;

import org.osmdroid.config.Configuration;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

public class KaktaruaApplication extends Application {

    private static final ExecutorService STARTUP_EXECUTOR = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "kaktarua-startup-init");
        t.setPriority(Thread.NORM_PRIORITY - 1);
        return t;
    });

    @Override
    public void onCreate() {
        super.onCreate();
        PreferencesManager prefs = new PreferencesManager(this);
        PreferencesManager.applyTheme(prefs.getThemeMode());
        prefs.syncOrApplySavedLanguage(this);

        // Track global live device presence across ALL screens via ProcessLifecycleOwner
        // (must register on main thread; actual Firestore heartbeats run off the main thread)
        com.example.ui.common.AppTelemetryManager.attachProcessLifecycleObserver(this);

        // Offload ALL cold-start disk I/O, JSON parsing, OSMDroid config, and WorkManager SQLite
        // writes off the main thread so first launch after an APK update never triggers an ANR.
        final boolean hourlyQuickEnabled = prefs.isNotifHourlyQuickEnabled();
        final String userAgent = getPackageName() + "/" + BuildConfig.VERSION_NAME + " (Kaktarua WeatherBird)";
        STARTUP_EXECUTOR.execute(() -> {
            try {
                NotificationHelper.createChannels(this);
            } catch (Throwable ignored) {}

            try {
                com.example.data.location.BangladeshAdminDataStore.initialize(this);
                com.example.data.location.BangladeshAdminSyncWorker.schedulePeriodicSync(this);
                com.example.data.location.BangladeshAdminDataStore.triggerSilentStartupSyncIfDue(this);
            } catch (Throwable ignored) {}

            try {
                Configuration.getInstance().setUserAgentValue(userAgent);
            } catch (Throwable ignored) {}

            try {
                Constraints constraints = new Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .setRequiresBatteryNotLow(true)
                        .build();

                PeriodicWorkRequest syncWork = new PeriodicWorkRequest.Builder(
                        WeatherSyncWorker.class, 3, TimeUnit.HOURS
                ).setConstraints(constraints).build();

                WorkManager.getInstance(this).enqueueUniquePeriodicWork(
                        WeatherSyncWorker.UNIQUE_PERIODIC_ALERT_WORK,
                        ExistingPeriodicWorkPolicy.KEEP,
                        syncWork
                );

                if (hourlyQuickEnabled) {
                    WeatherSyncWorker.scheduleHourlyQuickUpdates(this);
                }

                com.example.widget.KaktaruaWeatherWidgetProvider.ensureRealtimeSyncScheduled(this);
            } catch (Throwable ignored) {}

            // Silently pre-warm AI edge socket & 95-station fog/visibility network off the main thread
            try {
                com.example.data.ai.CloudflareProxyAiClient.warmUpAsync();
                com.example.data.remote.SynopObservationClient.fetchLatestBlocking(false);
            } catch (Throwable ignored) {}
        });
    }
}
