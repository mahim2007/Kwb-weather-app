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

import java.util.concurrent.TimeUnit;

public class KaktaruaApplication extends Application {

    @Override
    public void onCreate() {
        super.onCreate();
        PreferencesManager prefs = new PreferencesManager(this);
        PreferencesManager.applyTheme(prefs.getThemeMode());
        prefs.syncOrApplySavedLanguage(this);

        NotificationHelper.createChannels(this);

        // Track global live device presence across ALL screens via ProcessLifecycleOwner
        com.example.ui.common.AppTelemetryManager.attachProcessLifecycleObserver(this);

        // Initialize self-updating Bangladesh administrative dataset & schedule invisible background sync
        com.example.data.location.BangladeshAdminDataStore.initialize(this);
        com.example.data.location.BangladeshAdminSyncWorker.schedulePeriodicSync(this);
        com.example.data.location.BangladeshAdminDataStore.triggerSilentStartupSyncIfDue(this);

        // Configure OSMDroid user-agent per OpenStreetMap tile usage policy
        Configuration.getInstance().setUserAgentValue(getPackageName() + "/1.0 (Kaktarua WeatherBird)");

        // Battery-efficient 3-hour background weather & severe alert refresh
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

        // Google Weather-style 1-hour periodic Quick Weather Notification updates
        if (prefs.isNotifHourlyQuickEnabled()) {
            WeatherSyncWorker.scheduleHourlyQuickUpdates(this);
        }

        // Keep existing Android Home Screen Weather Widgets synchronized in real time
        com.example.widget.KaktaruaWeatherWidgetProvider.ensureRealtimeSyncScheduled(this);
    }
}
