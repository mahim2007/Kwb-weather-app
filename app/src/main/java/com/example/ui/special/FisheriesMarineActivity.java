package com.example.ui.special;

import android.content.Intent;
import android.content.res.ColorStateList;
import android.os.Bundle;
import android.view.View;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import com.example.R;
import com.example.data.model.WeatherSnapshot;
import com.example.data.prefs.PreferencesManager;
import com.example.data.repository.WeatherRepository;
import com.example.databinding.ActivityFisheriesMarineBinding;
import com.example.domain.FisheriesAdvisoryEngine;
import com.example.domain.WeatherFormatter;
import com.example.ui.ai.AiAgentActivity;
import com.example.ui.common.UiInsetsHelper;
import com.example.util.WeatherVoiceHelper;

import java.util.Locale;

/**
 * Fisheries, Aquaculture & River/Marine Port Safety Screen (মৎস্য ও নদীবন্দর পরামর্শ).
 * Aligned with Kaktarua WeatherBird Vision #7: delivers live pond dissolved-oxygen risk,
 * thermal stress, embankment overflow alerts, boat safety status, and Bangladesh port signal guidance.
 */
public class FisheriesMarineActivity extends AppCompatActivity {

    private ActivityFisheriesMarineBinding binding;
    private PreferencesManager prefs;
    private WeatherRepository repository;
    private WeatherVoiceHelper voiceHelper;
    private WeatherSnapshot activeSnapshot;
    private FisheriesAdvisoryEngine.FisheriesReport lastReport;
    private boolean signalGuideExpanded = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityFisheriesMarineBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        UiInsetsHelper.enableAndApplyInsets(this, binding.rootLayout);

        prefs = new PreferencesManager(this);
        repository = WeatherRepository.getInstance(this);
        voiceHelper = new WeatherVoiceHelper(this);
        voiceHelper.setListener(new WeatherVoiceHelper.VoiceStateListener() {
            @Override
            public void onSpeakingChanged(boolean speaking) {
                if (isFinishing() || isDestroyed()) return;
                binding.btnFisheriesVoice.setImageResource(
                        speaking ? R.drawable.ic_stop_voice : R.drawable.ic_volume_up);
            }

            @Override
            public void onError(@NonNull String message) {
                if (isFinishing() || isDestroyed()) return;
                Toast.makeText(FisheriesMarineActivity.this, message, Toast.LENGTH_SHORT).show();
            }
        });

        binding.toolbar.setNavigationOnClickListener(v -> finish());
        binding.tvFisheriesLocation.setText(prefs.getActiveLocationName());

        binding.btnToggleSignalGuide.setOnClickListener(v -> {
            signalGuideExpanded = !signalGuideExpanded;
            binding.tvSignalReferenceBody.setVisibility(signalGuideExpanded ? View.VISIBLE : View.GONE);
            binding.btnToggleSignalGuide.setText(signalGuideExpanded
                    ? R.string.fisheries_hide_signal_guide
                    : R.string.fisheries_view_signal_guide);
        });

        binding.btnFisheriesVoice.setOnClickListener(v -> toggleVoiceBriefing());

        binding.btnAskFisheriesAi.setOnClickListener(v -> {
            boolean isBn = prefs.isBengali();
            String prompt = isBn
                    ? "আজকের আবহাওয়া অনুযায়ী পুকুরে মাছ চাষ (অক্সিজেন, খাবার ও পানি ব্যবস্থাপনা) এবং নদীতে মাছ ধরার নৌকার নিরাপত্তায় করণীয় কী?"
                    : "Based on today's live weather, what should fish farmers do for pond oxygen, feeding, and river/coastal fishing boat safety?";
            Intent i = new Intent(this, AiAgentActivity.class);
            i.putExtra(AiAgentActivity.EXTRA_INITIAL_PROMPT, prompt);
            startActivity(i);
        });

        loadLiveWeather();
    }

    private void loadLiveWeather() {
        repository.loadWeather(
                prefs.getActiveLocationName(),
                prefs.getActiveLocationAdmin(),
                prefs.getActiveLocationCountry(),
                prefs.getActiveLat(),
                prefs.getActiveLon(),
                new WeatherRepository.ResultCallback<WeatherSnapshot>() {
                    @Override
                    public void onSuccess(WeatherSnapshot data) {
                        if (isFinishing() || isDestroyed()) return;
                        activeSnapshot = data;
                        renderReport(data);
                    }

                    @Override
                    public void onError(String message) {
                        if (isFinishing() || isDestroyed()) return;
                        binding.tvBoatSafetyTitle.setText(R.string.fisheries_title);
                        binding.tvBoatSafetySummary.setText(message);
                    }
                }
        );
    }

    private void renderReport(@NonNull WeatherSnapshot s) {
        boolean isBn = prefs.isBengali();
        FisheriesAdvisoryEngine.FisheriesReport report = FisheriesAdvisoryEngine.evaluate(s, isBn);
        lastReport = report;

        binding.tvFisheriesLocation.setText(s.locationName + " • " + WeatherFormatter.formatTemp(s.temperatureC, prefs));
        binding.tvBoatSafetyTitle.setText(report.boatSafetyTitle);
        binding.tvBoatSafetySummary.setText(report.boatSafetySummary);

        binding.tvMetricWind.setText(WeatherFormatter.formatWind(s.windSpeedKmh, prefs));
        binding.tvMetricPressure.setText(String.format(Locale.US, "%.0f hPa", s.pressureHpa > 0 ? s.pressureHpa : 1010.0));
        binding.tvMetricVisibility.setText(String.format(Locale.US, "%.1f km", s.visibilityKm > 0 ? s.visibilityKm : 10.0));

        // Color code hero badge & title
        int bgColor;
        int fgColor;
        if (report.boatSafetyLevel == FisheriesAdvisoryEngine.LEVEL_DANGER) {
            bgColor = ContextCompat.getColor(this, R.color.severity_emergency_bg);
            fgColor = ContextCompat.getColor(this, R.color.severity_emergency_text);
        } else if (report.boatSafetyLevel == FisheriesAdvisoryEngine.LEVEL_CAUTION) {
            bgColor = ContextCompat.getColor(this, R.color.severity_advisory_bg);
            fgColor = ContextCompat.getColor(this, R.color.severity_advisory_text);
        } else {
            bgColor = ContextCompat.getColor(this, R.color.severity_info_bg);
            fgColor = ContextCompat.getColor(this, R.color.severity_info_text);
        }
        binding.frameBoatIcon.setBackgroundTintList(ColorStateList.valueOf(bgColor));
        binding.imgBoatIcon.setImageTintList(ColorStateList.valueOf(fgColor));
        binding.tvBoatSafetyTitle.setTextColor(fgColor);

        // Signals
        binding.tvRiverSignal.setText(report.riverSignalLabel);
        binding.tvSeaSignal.setText(report.maritimeSignalLabel);

        // Pond health metrics
        binding.tvOxygenTitle.setText(report.oxygenStatusTitle);
        binding.tvOxygenAdvice.setText(report.oxygenAdvice);
        applyRiskTint(binding.tvOxygenTitle, report.oxygenRiskLevel);

        binding.tvThermalTitle.setText(report.thermalStatusTitle);
        binding.tvThermalAdvice.setText(report.thermalAdvice);
        applyRiskTint(binding.tvThermalTitle, report.thermalRiskLevel);

        binding.tvOverflowTitle.setText(report.overflowStatusTitle);
        binding.tvOverflowAdvice.setText(report.overflowAdvice);
        applyRiskTint(binding.tvOverflowTitle, report.overflowRiskLevel);

        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < report.actionTips.size(); i++) {
            if (i > 0) sb.append("\n");
            sb.append(report.actionTips.get(i));
        }
        binding.tvFisheriesTips.setText(sb.toString());
    }

    private void applyRiskTint(@NonNull android.widget.TextView tv, int level) {
        int colorRes = R.color.severity_info_text;
        if (level == FisheriesAdvisoryEngine.LEVEL_DANGER) {
            colorRes = R.color.severity_emergency_text;
        } else if (level == FisheriesAdvisoryEngine.LEVEL_CAUTION) {
            colorRes = R.color.severity_advisory_text;
        }
        tv.setTextColor(ContextCompat.getColor(this, colorRes));
    }

    private void toggleVoiceBriefing() {
        if (voiceHelper == null || lastReport == null) return;
        if (voiceHelper.isSpeaking()) {
            voiceHelper.stop();
            return;
        }
        boolean isBn = prefs.isBengali();
        String city = activeSnapshot != null && activeSnapshot.locationName != null
                ? activeSnapshot.locationName
                : prefs.getActiveLocationName();
        String spoken = (isBn ? "কাকতাড়ুয়া মৎস্য ও নৌ-নিরাপত্তা বার্তা। " + city + "। " : "Kaktarua Fisheries and Marine briefing for " + city + ". ")
                + lastReport.boatSafetyTitle + "। "
                + lastReport.boatSafetySummary + " "
                + lastReport.oxygenStatusTitle + "। "
                + lastReport.oxygenAdvice + " "
                + lastReport.overflowAdvice;
        voiceHelper.speak(spoken, isBn);
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (voiceHelper != null) voiceHelper.stop();
    }

    @Override
    protected void onDestroy() {
        if (voiceHelper != null) voiceHelper.shutdown();
        super.onDestroy();
    }
}
