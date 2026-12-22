package com.example.ui.agriculture;

import android.os.Bundle;
import android.view.View;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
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
    private String selectedCrop = "Rice (ধান)";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityAgricultureBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        UiInsetsHelper.enableAndApplyInsets(this, binding.rootLayout);

        repository = WeatherRepository.getInstance(this);
        prefs = new PreferencesManager(this);

        binding.toolbar.setNavigationOnClickListener(v -> finish());
        binding.etPlantingDate.setText(new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date()));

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

        binding.btnAskAgriAi.setOnClickListener(v -> askAiCropAdvisor());

        binding.btnSaveAgriProfile.setOnClickListener(v -> {
            String stage = binding.etGrowthStage.getText() != null ? binding.etGrowthStage.getText().toString().trim() : "Vegetative";
            String date = binding.etPlantingDate.getText() != null ? binding.etPlantingDate.getText().toString().trim() : "";
            repository.saveAgricultureProfile(
                    selectedCrop, date, stage,
                    prefs.getActiveLocationName(), prefs.getActiveLat(), prefs.getActiveLon(), ""
            );
            Toast.makeText(this, "Saved crop profile for " + selectedCrop, Toast.LENGTH_SHORT).show();
            refreshAdvice();
        });

        repository.observeAgricultureProfiles().observe(this, profiles -> {
            List<WeatherAdapters.SimpleCardItem> items = new ArrayList<>();
            if (profiles != null) {
                for (AgricultureProfileEntity p : profiles) {
                    items.add(new WeatherAdapters.SimpleCardItem(
                            p.cropType + " • " + p.locationName,
                            "Stage: " + p.growthStage + " • Planted: " + p.plantingDate,
                            "SAVED", null,
                            "Delete", null,
                            null,
                            () -> repository.deleteAgricultureProfile(p),
                            null
                    ));
                }
            }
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
                        currentSnapshot = data;
                        refreshAdvice();
                    }

                    @Override
                    public void onError(String message) {
                        binding.tvAgriWeatherSummary.setText("Weather data unavailable: " + message);
                    }
                }
        );
    }

    private void refreshAdvice() {
        if (currentSnapshot == null) return;
        boolean isBn = prefs.isBengali();
        String stage = binding.etGrowthStage.getText() != null ? binding.etGrowthStage.getText().toString().trim() : "Vegetative";

        binding.tvAgriWeatherSummary.setText(currentSnapshot.locationName + " • "
                + WeatherFormatter.formatTemp(currentSnapshot.temperatureC, prefs)
                + " • Humidity " + currentSnapshot.humidity + "% • Wind "
                + WeatherFormatter.formatWind(currentSnapshot.windSpeedKmh, prefs));

        List<AgricultureAdvisorEngine.AdviceItem> advice = AgricultureAdvisorEngine.generateAdvice(selectedCrop, stage, currentSnapshot, isBn);
        List<WeatherAdapters.SimpleCardItem> items = new ArrayList<>();
        for (AgricultureAdvisorEngine.AdviceItem a : advice) {
            items.add(new WeatherAdapters.SimpleCardItem(
                    a.category,
                    a.recommendation,
                    "RISK: " + a.riskLevel,
                    "Meteorological rationale: " + a.rationale,
                    null, null, null, null, null
            ));
        }
        adviceAdapter.submit(items);
    }

    private void askAiCropAdvisor() {
        if (currentSnapshot == null) {
            Toast.makeText(this, "Waiting for live weather data...", Toast.LENGTH_SHORT).show();
            return;
        }
        boolean isBn = prefs.isBengali();
        String stage = binding.etGrowthStage.getText() != null ? binding.etGrowthStage.getText().toString().trim() : "Vegetative";
        String plantingDate = binding.etPlantingDate.getText() != null ? binding.etPlantingDate.getText().toString().trim() : "";

        String cacheKey = AiQuotaManager.buildCropCacheKey(currentSnapshot.locationName, selectedCrop, stage, isBn);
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
                ? "আপনি বাংলাদেশের কৃষি-আবহাওয়া বিশেষজ্ঞ (কাকতাড়ুয়া AI, কাকতাড়ুয়া ওয়েদারবার্ড)। কখনো \"নমস্কার\" বলবেন না এবং অযাচিতভাবে ওয়েবসাইট লিংক লিখবেন না। নিচের লাইভ ৭ দিনের আবহাওয়ার তথ্য অনুযায়ী কৃষককে ৪-৫টি বাস্তবসম্মত ও সংক্ষিপ্ত পয়েন্টে পরামর্শ দিন: সেচ, কীটনাশক/সার স্প্রে করার সঠিক সময়, কুয়াশা/বৃষ্টি বা ঝড় থেকে সুরক্ষা। কোনো রাসায়নিকের মাত্রা লিখবেন না।\n\n"
                + MeghdootAiClient.formatSnapshotContext(currentSnapshot, "Farm Location Weather")
                : "You are an agricultural meteorology advisor for Bangladesh (Kaktarua AI, Kaktarua WeatherBird). Do not include website URLs unless asked. Give 4-5 practical, concise bullet points based strictly on the 7-day forecast below: irrigation timing, safe spraying wind/rain windows, and weather protection. Never prescribe chemical dosages.\n\n"
                + MeghdootAiClient.formatSnapshotContext(currentSnapshot, "Farm Location Weather");

        String userPrompt = String.format(Locale.US,
                "Crop: %s | Growth Stage: %s | Planting Date: %s. Provide actionable weather-based field advice for the next 7 days.",
                selectedCrop, stage, plantingDate);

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
