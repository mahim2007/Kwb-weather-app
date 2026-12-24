package com.example.ui.agriculture;

import android.app.DatePickerDialog;
import android.os.Bundle;
import android.view.View;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.LinearLayoutManager;

import com.example.R;
import com.example.data.ai.AiQuotaManager;
import com.example.data.ai.MeghdootAiClient;
import com.example.data.local.AgricultureProfileEntity;
import com.example.data.model.WeatherSnapshot;
import com.example.data.prefs.PreferencesManager;
import com.example.data.repository.WeatherRepository;
import com.example.databinding.ActivityAgricultureBinding;
import com.example.domain.AgricultureAdvisorEngine;
import com.example.domain.WeatherFormatter;
import com.example.ui.common.UiInsetsHelper;
import com.example.ui.common.WeatherAdapters;
import com.google.android.material.chip.Chip;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public class AgricultureActivity extends AppCompatActivity {

    private ActivityAgricultureBinding binding;
    private WeatherRepository repository;
    private PreferencesManager prefs;
    private WeatherAdapters.SimpleCardAdapter adviceAdapter;
    private WeatherAdapters.SimpleCardAdapter profileAdapter;
    private WeatherSnapshot currentSnapshot;
    private String selectedCrop;
    private String selectedStage;
    private String selectedPlantingIso;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityAgricultureBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        UiInsetsHelper.enableAndApplyInsets(this, binding.rootLayout);

        repository = WeatherRepository.getInstance(this);
        prefs = new PreferencesManager(this);
        boolean isBn = prefs.isBengali();

        binding.toolbar.setNavigationOnClickListener(v -> finish());

        // Set crisp single-language crop chip labels (no cluttered double-language labels)
        configureCropChips(isBn);
        selectedCrop = isBn ? "ধান" : "Rice";
        selectedStage = getString(R.string.agri_stage_vegetative);
        selectedPlantingIso = new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date());
        binding.tvPlantingDateValue.setText(WeatherFormatter.formatReadableDateFromIso(selectedPlantingIso, isBn));
        binding.tvAgriLocationTemp.setText(prefs.getActiveLocationName());
        binding.tvAgriWeatherSummary.setText(isBn ? "আবহাওয়া লোড হচ্ছে..." : "Loading field weather...");

        adviceAdapter = new WeatherAdapters.SimpleCardAdapter();
        binding.rvAgriAdvice.setLayoutManager(new LinearLayoutManager(this));
        binding.rvAgriAdvice.setAdapter(adviceAdapter);

        profileAdapter = new WeatherAdapters.SimpleCardAdapter();
        binding.rvAgriProfiles.setLayoutManager(new LinearLayoutManager(this));
        binding.rvAgriProfiles.setAdapter(profileAdapter);

        binding.chipGroupCrops.setOnCheckedStateChangeListener((group, checkedIds) -> {
            if (!checkedIds.isEmpty()) {
                Chip chip = group.findViewById(checkedIds.get(0));
                if (chip != null) {
                    selectedCrop = chip.getText().toString();
                    refreshAdvice();
                }
            }
        });

        binding.chipGroupStage.setOnCheckedStateChangeListener((group, checkedIds) -> {
            if (!checkedIds.isEmpty()) {
                Chip chip = group.findViewById(checkedIds.get(0));
                if (chip != null) {
                    selectedStage = chip.getText().toString();
                    refreshAdvice();
                }
            }
        });

        binding.btnPickPlantingDate.setOnClickListener(v -> openPlantingDatePicker());
        binding.btnAskAgriAi.setOnClickListener(v -> askAiCropAdvisor());

        binding.btnSaveAgriProfile.setOnClickListener(v -> {
            repository.saveAgricultureProfile(
                    selectedCrop, selectedPlantingIso, selectedStage,
                    prefs.getActiveLocationName(), prefs.getActiveLat(), prefs.getActiveLon(), ""
            );
            Toast.makeText(this,
                    isBn ? selectedCrop + " প্রোফাইল সেভ হয়েছে" : "Saved " + selectedCrop + " profile",
                    Toast.LENGTH_SHORT).show();
            refreshAdvice();
        });

        repository.observeAgricultureProfiles().observe(this, profiles -> {
            List<WeatherAdapters.SimpleCardItem> items = new ArrayList<>();
            if (profiles != null) {
                for (AgricultureProfileEntity p : profiles) {
                    String niceDate = WeatherFormatter.formatReadableDateFromIso(p.plantingDate, isBn);
                    items.add(new WeatherAdapters.SimpleCardItem(
                            p.cropType + " • " + p.locationName,
                            p.growthStage + " • " + niceDate,
                            isBn ? "সংরক্ষিত" : "SAVED", null,
                            isBn ? "মুছুন" : "Delete", null,
                            null,
                            () -> repository.deleteAgricultureProfile(p),
                            null
                    ));
                }
            }
            boolean hasSaved = !items.isEmpty();
            binding.tvSavedCropsHeader.setVisibility(hasSaved ? View.VISIBLE : View.GONE);
            binding.rvAgriProfiles.setVisibility(hasSaved ? View.VISIBLE : View.GONE);
            profileAdapter.submit(items);
        });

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
                        currentSnapshot = data;
                        refreshAdvice();
                    }

                    @Override
                    public void onError(String message) {
                        if (isFinishing() || isDestroyed()) return;
                        binding.tvAgriWeatherSummary.setText(isBn
                                ? "আবহাওয়া তথ্য লোড করা যায়নি" : "Unable to load weather");
                    }
                }
        );
    }

    private void configureCropChips(boolean isBn) {
        binding.chipCropRice.setText(isBn ? "ধান" : "Rice");
        binding.chipCropWheat.setText(isBn ? "গম" : "Wheat");
        binding.chipCropPotato.setText(isBn ? "আলু" : "Potato");
        binding.chipCropJute.setText(isBn ? "পাট" : "Jute");
        binding.chipCropMustard.setText(isBn ? "সরিষা" : "Mustard");
        binding.chipCropMaize.setText(isBn ? "ভুট্টা" : "Maize");
        binding.chipCropVeg.setText(isBn ? "সবজি" : "Vegetables");
        binding.chipCropTea.setText(isBn ? "চা" : "Tea");
        binding.chipCropMango.setText(isBn ? "আম" : "Mango");
    }

    private void openPlantingDatePicker() {
        Calendar cal = Calendar.getInstance();
        try {
            Date parsed = new SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(selectedPlantingIso);
            if (parsed != null) cal.setTime(parsed);
        } catch (Exception ignored) {}

        new DatePickerDialog(
                this,
                (view, year, month, dayOfMonth) -> {
                    selectedPlantingIso = String.format(Locale.US, "%04d-%02d-%02d", year, month + 1, dayOfMonth);
                    binding.tvPlantingDateValue.setText(
                            WeatherFormatter.formatReadableDateFromIso(selectedPlantingIso, prefs.isBengali()));
                },
                cal.get(Calendar.YEAR),
                cal.get(Calendar.MONTH),
                cal.get(Calendar.DAY_OF_MONTH)
        ).show();
    }

    private void refreshAdvice() {
        if (currentSnapshot == null) return;
        boolean isBn = prefs.isBengali();

        binding.imgAgriWeatherIcon.setImageResource(WeatherFormatter.weatherIconRes(currentSnapshot.weatherCode));
        binding.tvAgriLocationTemp.setText(currentSnapshot.locationName + " • "
                + WeatherFormatter.formatTemp(currentSnapshot.temperatureC, prefs));
        binding.tvAgriWeatherSummary.setText(
                (isBn ? "আর্দ্রতা " : "Humidity ") + currentSnapshot.humidity + "% • "
                        + (isBn ? "বাতাস " : "Wind ") + WeatherFormatter.formatWind(currentSnapshot.windSpeedKmh, prefs));

        List<AgricultureAdvisorEngine.AdviceItem> advice =
                AgricultureAdvisorEngine.generateAdvice(selectedCrop, selectedStage, currentSnapshot, isBn);

        // Bind instant 4-pill field readiness dashboard
        if (advice.size() >= 4) {
            bindStatusPill(binding.tvStatIrrigate, advice.get(0).riskLevel);
            bindStatusPill(binding.tvStatSpray, advice.get(1).riskLevel);
            bindStatusPill(binding.tvStatFertilizer, advice.get(2).riskLevel);
            bindStatusPill(binding.tvStatDrying, advice.get(3).riskLevel);
        }

        List<WeatherAdapters.SimpleCardItem> items = new ArrayList<>();
        for (AgricultureAdvisorEngine.AdviceItem a : advice) {
            items.add(new WeatherAdapters.SimpleCardItem(
                    a.category,
                    a.recommendation,
                    localizedRiskBadge(a.riskLevel, isBn),
                    a.rationale,
                    null, null, null, null, null
            ));
        }
        adviceAdapter.submit(items);
    }

    private void bindStatusPill(TextView tv, String riskLevel) {
        if ("HIGH".equalsIgnoreCase(riskLevel)) {
            tv.setText(R.string.agri_status_avoid);
            tv.setTextColor(ContextCompat.getColor(this, R.color.severity_emergency_text));
        } else if ("MODERATE".equalsIgnoreCase(riskLevel)) {
            tv.setText(R.string.agri_status_caution);
            tv.setTextColor(ContextCompat.getColor(this, R.color.severity_warning_text));
        } else {
            tv.setText(R.string.agri_status_good);
            tv.setTextColor(ContextCompat.getColor(this, R.color.agri_green));
        }
    }

    private String localizedRiskBadge(String riskLevel, boolean isBn) {
        if ("HIGH".equalsIgnoreCase(riskLevel)) {
            return isBn ? "বন্ধ রাখুন" : "HOLD";
        } else if ("MODERATE".equalsIgnoreCase(riskLevel)) {
            return isBn ? "সতর্কতা" : "CAUTION";
        }
        return isBn ? "উপযোগী" : "GOOD";
    }

    private void askAiCropAdvisor() {
        boolean isBn = prefs.isBengali();
        if (currentSnapshot == null) {
            Toast.makeText(this,
                    isBn ? "লাইভ আবহাওয়ার তথ্য লোড হচ্ছে..." : "Waiting for live weather data...",
                    Toast.LENGTH_SHORT).show();
            return;
        }

        String cacheKey = AiQuotaManager.buildCropCacheKey(currentSnapshot.locationName, selectedCrop, selectedStage, isBn);
        String cachedAdvice = AiQuotaManager.getCachedSummary(this, cacheKey);
        if (cachedAdvice != null) {
            binding.cardAgriAiResult.setVisibility(View.VISIBLE);
            binding.progressAgriAi.setVisibility(View.GONE);
            binding.tvAgriAiBody.setText(com.example.domain.MarkdownFormatter.format(
                    getString(R.string.ai_cached_agri_prefix) + cachedAdvice));
            return;
        }

        binding.cardAgriAiResult.setVisibility(View.VISIBLE);
        binding.progressAgriAi.setVisibility(View.VISIBLE);
        binding.tvAgriAiBody.setText(R.string.ai_agri_loading);
        binding.btnAskAgriAi.setEnabled(false);

        String sysPrompt = isBn
                ? "আপনি বাংলাদেশের কৃষি-আবহাওয়া বিশেষজ্ঞ (কাকতাড়ুয়া AI, কাকতাড়ুয়া ওয়েদারবার্ড)। কখনো \"নমস্কার\" বলবেন না এবং অযাচিতভাবে ওয়েবসাইট লিংক লিখবেন না। নিচের লাইভ ৭ দিনের আবহাওয়ার তথ্য অনুযায়ী কৃষককে ৪টি সহজ ও সংক্ষিপ্ত পয়েন্টে পরামর্শ দিন: সেচ, স্প্রে করার সময়, সার ও ফসল সুরক্ষা। কোনো রাসায়নিকের মাত্রা লিখবেন না।\n\n"
                + MeghdootAiClient.formatSnapshotContext(currentSnapshot, "Farm Location Weather")
                : "You are an agricultural meteorology advisor for Bangladesh (Kaktarua AI, Kaktarua WeatherBird). Do not include website URLs unless asked. Give 4 short, farmer-friendly bullet points based strictly on the 7-day forecast below: irrigation, spray window, fertilizer, and crop protection. Never prescribe chemical dosages.\n\n"
                + MeghdootAiClient.formatSnapshotContext(currentSnapshot, "Farm Location Weather");

        String userPrompt = String.format(Locale.US,
                "Crop: %s | Stage: %s | Planted: %s. Give concise weather-based field advice for the next 7 days.",
                selectedCrop, selectedStage, selectedPlantingIso);

        MeghdootAiClient.generateGroundedStream(this, sysPrompt, userPrompt, isBn, new MeghdootAiClient.StreamCallback() {
            @Override
            public void onChunk(String partialFullText) {
                if (isFinishing() || isDestroyed()) return;
                binding.tvAgriAiBody.setText(com.example.domain.MarkdownFormatter.format(partialFullText));
            }

            @Override
            public void onComplete(String fullText) {
                if (isFinishing() || isDestroyed()) return;
                AiQuotaManager.putCachedSummary(AgricultureActivity.this, cacheKey, fullText);
                binding.progressAgriAi.setVisibility(View.GONE);
                binding.tvAgriAiBody.setText(com.example.domain.MarkdownFormatter.format(fullText));
                binding.btnAskAgriAi.setEnabled(true);
            }

            @Override
            public void onError(String userMessage) {
                if (isFinishing() || isDestroyed()) return;
                binding.progressAgriAi.setVisibility(View.GONE);
                binding.tvAgriAiBody.setText(userMessage);
                binding.btnAskAgriAi.setEnabled(true);
            }
        });
    }
}
