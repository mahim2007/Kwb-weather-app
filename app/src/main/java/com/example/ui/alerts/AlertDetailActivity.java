package com.example.ui.alerts;

import android.content.res.ColorStateList;
import android.os.Bundle;
import android.view.View;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.view.ViewCompat;

import com.example.R;
import com.example.data.model.CloudModels;
import com.example.data.prefs.PreferencesManager;
import com.example.databinding.ActivityAlertDetailBinding;
import com.example.notifications.NotificationInboxStore;
import com.example.ui.common.UiInsetsHelper;

import java.util.Locale;

public class AlertDetailActivity extends AppCompatActivity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        ActivityAlertDetailBinding binding = ActivityAlertDetailBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        UiInsetsHelper.enableAndApplyInsets(this, binding.rootLayout);

        binding.toolbar.setNavigationOnClickListener(v -> finish());

        CloudModels.WeatherAlertItem alert = null;
        try {
            Object extra = getIntent() != null ? getIntent().getSerializableExtra("alert") : null;
            if (extra instanceof CloudModels.WeatherAlertItem) {
                alert = (CloudModels.WeatherAlertItem) extra;
            }
        } catch (Exception ignored) {
        }

        if (alert == null) {
            finish();
            return;
        }

        PreferencesManager prefs = new PreferencesManager(this);
        boolean isBn = prefs.isBengali();

        String alertKey = com.example.ui.home.HomeForecastViews.alertKey(alert);
        if (!alertKey.isEmpty()) {
            prefs.markAlertRead(alertKey);
            NotificationInboxStore.markRead(this, alertKey);
        }

        String severity = safe(alert.severity).isEmpty() ? "ADVISORY" : alert.severity.trim().toUpperCase(Locale.US);
        String alertType = formatAlertType(alert.alertType, isBn);

        int bgColor;
        int textColor;
        int sevLabelRes;
        if ("EMERGENCY".equals(severity)) {
            bgColor = ContextCompat.getColor(this, R.color.severity_emergency_bg);
            textColor = ContextCompat.getColor(this, R.color.severity_emergency_text);
            sevLabelRes = R.string.severity_emergency;
        } else if ("WARNING".equals(severity)) {
            bgColor = ContextCompat.getColor(this, R.color.severity_warning_bg);
            textColor = ContextCompat.getColor(this, R.color.severity_warning_text);
            sevLabelRes = R.string.severity_warning;
        } else if ("ADVISORY".equals(severity)) {
            bgColor = ContextCompat.getColor(this, R.color.severity_advisory_bg);
            textColor = ContextCompat.getColor(this, R.color.severity_advisory_text);
            sevLabelRes = R.string.severity_advisory;
        } else {
            bgColor = ContextCompat.getColor(this, R.color.severity_info_bg);
            textColor = ContextCompat.getColor(this, R.color.severity_info_text);
            sevLabelRes = R.string.severity_info;
        }

        String sevText = getString(sevLabelRes) + (!alertType.isEmpty() ? " • " + alertType : "");
        binding.tvAlertDetailSeverity.setText(sevText);
        ViewCompat.setBackgroundTintList(binding.tvAlertDetailSeverity, ColorStateList.valueOf(bgColor));
        binding.tvAlertDetailSeverity.setTextColor(textColor);
        binding.viewDetailAccent.setBackgroundColor(textColor);

        String title = safe(alert.title).isEmpty() ? getString(R.string.alert_details_title) : safe(alert.title);
        binding.tvAlertDetailTitle.setText(title);

        String location = safe(alert.location).isEmpty()
                ? (isBn ? "বাংলাদেশ" : "Bangladesh") : safe(alert.location);
        String source = safe(alert.source).isEmpty()
                ? (isBn ? "কাকতাড়ুয়া ওয়েদারবার্ড" : "Kaktarua WeatherBird") : safe(alert.source);

        StringBuilder meta = new StringBuilder();
        meta.append(location).append(" • ").append(source);
        if (alert.issuedAtMillis > 0L) {
            meta.append("\n")
                    .append(isBn ? "জারির সময়: " : "Issued: ")
                    .append(NotificationInboxStore.formatExactDateTime(alert.issuedAtMillis, prefs));
        }
        if (!safe(alert.publishedBy).isEmpty() && !safe(alert.publishedBy).equalsIgnoreCase(source)) {
            meta.append("\n").append(isBn ? "প্রকাশক: " : "Published by: ").append(safe(alert.publishedBy));
        }
        if (!safe(alert.expiresAtText).isEmpty()) {
            meta.append("\n").append(isBn ? "অবস্থা: " : "Status: ").append(safe(alert.expiresAtText));
        }
        binding.tvAlertDetailMeta.setText(meta.toString());

        String desc = safe(alert.description);
        if (desc.isEmpty()) {
            binding.tvAlertDetailDesc.setVisibility(View.GONE);
        } else {
            binding.tvAlertDetailDesc.setVisibility(View.VISIBLE);
            binding.tvAlertDetailDesc.setText(desc);
        }

        String impact = safe(alert.expectedImpact);
        binding.tvAlertDetailImpact.setText(!impact.isEmpty()
                ? impact
                : (isBn ? "স্থানীয়ভাবে আবহাওয়াজনিত ভোগান্তি হতে পারে। নিয়মিত আপডেটের সাথে যুক্ত থাকুন।"
                        : "Localized weather disruption is possible. Stay alert to updates."));

        String actions = safe(alert.recommendedActions);
        binding.tvAlertDetailActions.setText(!actions.isEmpty()
                ? actions
                : (isBn ? "• নিরাপদ স্থানে অবস্থান করুন এবং নিয়মিত আবহাওয়া বার্তা অনুসরণ করুন।"
                        : "• Stay in a safe place and follow official weather advisories."));

        final CloudModels.WeatherAlertItem finalAlert = alert;
        binding.btnShareAlert.setOnClickListener(v ->
                com.example.util.WeatherShareHelper.shareWeatherAlert(this, finalAlert, isBn));
        binding.btnOpenEmergencyGuide.setOnClickListener(v ->
                startActivity(new android.content.Intent(this, com.example.ui.special.EmergencyGuideActivity.class)));
    }

    private static String safe(String v) {
        return v == null ? "" : v.trim();
    }

    private static String formatAlertType(String type, boolean isBn) {
        String t = safe(type).toUpperCase(Locale.US);
        if (t.isEmpty()) return "";
        if (t.contains("STORM") || t.contains("LIGHTNING")) return isBn ? "বজ্রঝড়" : "Thunderstorm";
        if (t.contains("HEAVY_RAIN") || t.contains("FLOOD")) return isBn ? "ভারী বৃষ্টি" : "Heavy Rain";
        if (t.contains("RAIN")) return isBn ? "বৃষ্টি" : "Rain";
        if (t.contains("WIND") || t.contains("CYCLONE")) return isBn ? "ঝোড়ো বাতাস" : "Strong Wind";
        if (t.contains("HEAT")) return isBn ? "তাপপ্রবাহ" : "Heatwave";
        if (t.contains("COLD")) return isBn ? "শৈত্যপ্রবাহ" : "Cold";
        if (t.contains("FOG") || t.contains("MIST")) return isBn ? "কুয়াশা" : "Fog";
        if (t.contains("UV")) return isBn ? "ইউভি" : "UV";
        if (t.contains("AIR") || t.contains("AQI")) return isBn ? "বায়ুমান" : "Air Quality";
        return type.replace('_', ' ');
    }
}
