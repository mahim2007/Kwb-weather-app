package com.example.notifications;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * Handles the 1-tap "Refresh" action button inside the Google Weather-style
 * hourly quick weather notification by enqueueing an immediate background sync.
 */
public class QuickWeatherRefreshReceiver extends BroadcastReceiver {

    public static final String ACTION_REFRESH_QUICK_WEATHER =
            "com.aistudio.meghdoot.ACTION_REFRESH_QUICK_WEATHER";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null || intent == null) return;
        if (ACTION_REFRESH_QUICK_WEATHER.equals(intent.getAction())) {
            WeatherSyncWorker.enqueueImmediateQuickUpdate(context);
        }
    }
}
