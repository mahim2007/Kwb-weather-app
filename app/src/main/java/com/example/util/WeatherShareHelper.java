package com.example.util;

import android.content.Context;
import android.content.Intent;

import androidx.annotation.NonNull;

import com.example.data.model.CloudModels;
import com.example.data.model.WeatherSnapshot;
import com.example.data.prefs.PreferencesManager;
import com.example.domain.WeatherFormatter;

import java.util.Locale;

/**
 * 1-tap WhatsApp / Facebook / Messenger / SMS sharing utility for Kaktarua WeatherBird.
 * Shares crisp, well-formatted Bengali & English live weather updates, emergency alerts,
 * and app download invitations to drive organic community growth.
 */
public final class WeatherShareHelper {

    public static final String OFFICIAL_DOWNLOAD_URL = "https://kwb.pro.bd";
    public static final String OFFICIAL_WEBSITE_URL = "https://kaktarua.org";

    private WeatherShareHelper() {}

    public static void shareCurrentWeather(@NonNull Context context,
                                           @NonNull WeatherSnapshot s,
                                           @NonNull PreferencesManager prefs) {
        boolean isBn = prefs.isBengali();
        String city = BangladeshDistrictNormalizer.formatDisplayLocation(
                s.locationName,
                s.adminArea != null && !s.adminArea.isEmpty() ? s.adminArea : prefs.getActiveLocationAdmin(),
                s.country,
                s.latitude,
                s.longitude,
                isBn);
        if (city.isEmpty()) city = isBn ? "বাংলাদেশ" : "Bangladesh";
        String condition = WeatherFormatter.weatherDescription(s.weatherCode, isBn);
        String temp = WeatherFormatter.formatTemp(s.temperatureC, prefs);
        String hi = WeatherFormatter.formatTempNumber(s.todayMaxC, prefs);
        String lo = WeatherFormatter.formatTempNumber(s.todayMinC, prefs);
        String wind = WeatherFormatter.formatWind(s.windSpeedKmh, prefs);
        int rain = (s.daily != null && !s.daily.isEmpty()) ? s.daily.get(0).rainProbabilityMax : 0;

        String downloadUrl = com.example.ui.common.CloudLiveConfigManager.getEffectiveDownloadUrl(context);
        String websiteUrl = com.example.ui.common.CloudLiveConfigManager.getEffectiveWebsiteUrl(context);

        String body;
        if (isBn) {
            body = "কাকতাড়ুয়া আবহাওয়া আপডেট (" + city + ")\n"
                    + "━━━━━━━━━━━━━━━\n"
                    + "বর্তমান তাপমাত্রা: " + temp + " (" + condition + ")\n"
                    + "সর্বোচ্চ / সর্বনিম্ন: " + hi + "° / " + lo + "°\n"
                    + "বৃষ্টির সম্ভাবনা: " + rain + "% • আর্দ্রতা: " + s.humidity + "%\n"
                    + "বাতাস: " + wind + "\n\n"
                    + "কৃষক ও সবার জন্য নির্ভরযোগ্য আবহাওয়া অ্যাপ — কাকতাড়ুয়া ওয়েদারবার্ড\n"
                    + "অ্যাপ ডাউনলোড: " + downloadUrl + "\n"
                    + "কাকতাড়ুয়া ওয়েদারবার্ড ওয়েবসাইট: " + websiteUrl;
        } else {
            body = "Kaktarua Weather Update (" + city + ")\n"
                    + "━━━━━━━━━━━━━━━\n"
                    + "Now: " + temp + " (" + condition + ")\n"
                    + "High / Low: " + hi + "° / " + lo + "°\n"
                    + "Rain Chance: " + rain + "% • Humidity: " + s.humidity + "%\n"
                    + "Wind: " + wind + "\n\n"
                    + "Reliable weather & farmer alerts by Kaktarua WeatherBird\n"
                    + "App Download: " + downloadUrl + "\n"
                    + "Kaktarua WeatherBird Website: " + websiteUrl;
        }

        launchShareSheet(context, isBn ? "আবহাওয়া শেয়ার করুন" : "Share Weather Update", body);
    }

    public static void shareWeatherAlert(@NonNull Context context,
                                         @NonNull CloudModels.WeatherAlertItem alert,
                                         boolean isBn) {
        String downloadUrl = com.example.ui.common.CloudLiveConfigManager.getEffectiveDownloadUrl(context);
        String websiteUrl = com.example.ui.common.CloudLiveConfigManager.getEffectiveWebsiteUrl(context);
        String sev = alert.severity != null ? alert.severity.toUpperCase(Locale.US) : "ADVISORY";
        String sevLabel;
        if (isBn) {
            if ("EMERGENCY".equals(sev)) sevLabel = "জরুরি সতর্কতা";
            else if ("WARNING".equals(sev)) sevLabel = "আবহাওয়া সতর্কবার্তা";
            else sevLabel = "আবহাওয়া পরামর্শ";
        } else {
            sevLabel = sev;
        }
        String loc = alert.location != null && !alert.location.trim().isEmpty()
                ? alert.location.trim()
                : (isBn ? "বাংলাদেশ" : "Bangladesh");
        String title = alert.title != null ? alert.title.trim() : sevLabel;
        String desc = alert.description != null ? alert.description.trim() : "";
        String actions = alert.recommendedActions != null ? alert.recommendedActions.trim() : "";

        StringBuilder sb = new StringBuilder();
        sb.append("⚠ ").append(sevLabel).append(" — ").append(loc).append("\n");
        sb.append(title).append("\n");
        if (!desc.isEmpty()) {
            sb.append("\n").append(desc).append("\n");
        }
        if (!actions.isEmpty()) {
            sb.append("\n").append(isBn ? "করণীয়:\n" : "Safety Actions:\n").append(actions).append("\n");
        }
        sb.append("\n").append(isBn
                ? "— কাকতাড়ুয়া ওয়েদারবার্ড সতর্কবার্তা\nঅ্যাপ ডাউনলোড: " + downloadUrl
                + "\nকাকতাড়ুয়া ওয়েদারবার্ড ওয়েবসাইট: " + websiteUrl
                : "— Kaktarua WeatherBird Alert\nApp Download: " + downloadUrl
                + "\nKaktarua WeatherBird Website: " + websiteUrl);

        launchShareSheet(context, isBn ? "সতর্কবার্তা শেয়ার করুন" : "Share Weather Alert", sb.toString());
    }

    public static void shareAppInvite(@NonNull Context context, boolean isBn) {
        String downloadUrl = com.example.ui.common.CloudLiveConfigManager.getEffectiveDownloadUrl(context);
        String websiteUrl = com.example.ui.common.CloudLiveConfigManager.getEffectiveWebsiteUrl(context);
        String body = isBn
                ? "কাকতাড়ুয়া — বাংলাদেশের কৃষক ও সাধারণ মানুষের জন্য নির্ভরযোগ্য আবহাওয়া, কালবৈশাখী/ঘূর্ণিঝড় সতর্কতা, কৃষি ও মৎস্য পরামর্শ এবং বাংলা AI অ্যাপ!\n\n"
                + "অ্যাপ ডাউনলোড: " + downloadUrl + "\n"
                + "কাকতাড়ুয়া ওয়েদারবার্ড ওয়েবসাইট: " + websiteUrl
                : "Kaktarua WeatherBird — Accurate Bangladesh weather, severe storm alerts, agriculture & fisheries guidance, and Bengali AI assistant!\n\n"
                + "App Download: " + downloadUrl + "\n"
                + "Kaktarua WeatherBird Website: " + websiteUrl;
        launchShareSheet(context, isBn ? "কাকতাড়ুয়া অ্যাপ শেয়ার করুন" : "Share Kaktarua App", body);
    }

    private static void launchShareSheet(@NonNull Context context, @NonNull String chooserTitle, @NonNull String text) {
        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType("text/plain");
        send.putExtra(Intent.EXTRA_SUBJECT, chooserTitle);
        send.putExtra(Intent.EXTRA_TEXT, text);
        Intent chooser = Intent.createChooser(send, chooserTitle);
        if (!(context instanceof android.app.Activity)) {
            chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        }
        context.startActivity(chooser);
    }
}
