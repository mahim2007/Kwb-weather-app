package com.example.data.location;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.work.Constraints;
import androidx.work.ExistingPeriodicWorkPolicy;
import androidx.work.NetworkType;
import androidx.work.PeriodicWorkRequest;
import androidx.work.WorkManager;
import androidx.work.Worker;
import androidx.work.WorkerParameters;

import java.util.concurrent.TimeUnit;

/**
 * Invisible, battery-friendly WorkManager worker that periodically checks
 * /app_config/bd_admin_data for newer Bangladesh administrative dataset versions
 * and updates the local offline cache automatically when online.
 */
public class BangladeshAdminSyncWorker extends Worker {

    public static final String UNIQUE_PERIODIC_ADMIN_SYNC = "kaktarua_bd_admin_data_sync";

    public BangladeshAdminSyncWorker(@NonNull Context context, @NonNull WorkerParameters params) {
        super(context, params);
    }

    public static void schedulePeriodicSync(@NonNull Context context) {
        Constraints constraints = new Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .setRequiresBatteryNotLow(true)
                .build();

        PeriodicWorkRequest req = new PeriodicWorkRequest.Builder(
                BangladeshAdminSyncWorker.class,
                24, TimeUnit.HOURS,
                2, TimeUnit.HOURS
        ).setConstraints(constraints).build();

        WorkManager.getInstance(context.getApplicationContext()).enqueueUniquePeriodicWork(
                UNIQUE_PERIODIC_ADMIN_SYNC,
                ExistingPeriodicWorkPolicy.KEEP,
                req
        );
    }

    @NonNull
    @Override
    public Result doWork() {
        boolean ok = BangladeshAdminDataStore.syncFromCloudBlocking(getApplicationContext());
        return ok ? Result.success() : Result.retry();
    }
}
