package com.example.util;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;

import androidx.annotation.NonNull;

import com.example.data.ai.AiQuotaManager;

/**
 * Lightweight real-time network availability and relative cache-age formatter
 * for Kaktarua's rural low-bandwidth / offline-first experience.
 */
public final class NetworkStatusHelper {

    private NetworkStatusHelper() {}

    public static boolean isOnline(@NonNull Context context) {
        try {
            ConnectivityManager cm = (ConnectivityManager) context.getApplicationContext()
                    .getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return true;
            Network active = cm.getActiveNetwork();
            if (active == null) return false;
            NetworkCapabilities caps = cm.getNetworkCapabilities(active);
            if (caps == null) return false;
            return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    && (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                    || caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
                    || caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET));
        } catch (Exception ignored) {
            return true;
        }
    }

    /**
     * Formats human-friendly relative age such as "১৫ মিনিট আগে" or "15 min ago".
     */
    @NonNull
    public static String formatRelativeAge(long updatedAtMillis, boolean isBn) {
        if (updatedAtMillis <= 0L) {
            return isBn ? "কিছুক্ষণ আগে" : "just now";
        }
        long diffMs = Math.max(0L, System.currentTimeMillis() - updatedAtMillis);
        long mins = diffMs / 60_000L;
        if (mins < 1L) {
            return isBn ? "এইমাত্র" : "just now";
        }
        if (mins < 60L) {
            return isBn
                    ? AiQuotaManager.toBengaliDigits(String.valueOf(mins)) + " মিনিট আগে"
                    : mins + " min ago";
        }
        long hours = mins / 60L;
        if (hours < 24L) {
            return isBn
                    ? AiQuotaManager.toBengaliDigits(String.valueOf(hours)) + " ঘণ্টা আগে"
                    : hours + (hours == 1L ? " hr ago" : " hrs ago");
        }
        long days = hours / 24L;
        return isBn
                ? AiQuotaManager.toBengaliDigits(String.valueOf(days)) + " দিন আগে"
                : days + (days == 1L ? " day ago" : " days ago");
    }
}
