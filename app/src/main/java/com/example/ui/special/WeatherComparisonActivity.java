package com.example.ui.special;

import android.os.Bundle;
import android.view.View;

import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.LinearLayoutManager;

import com.example.R;
import com.example.data.local.SavedLocationEntity;
import com.example.data.model.BangladeshDirectory;
import com.example.data.model.WeatherSnapshot;
import com.example.data.prefs.PreferencesManager;
import com.example.data.repository.WeatherRepository;
import com.example.databinding.ActivityListToolbarBinding;
import com.example.domain.WeatherFormatter;
import com.example.ui.common.UiInsetsHelper;
import com.example.ui.common.WeatherAdapters;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Side-by-side live weather comparison across saved locations and major Bangladesh divisions (bilingual BN/EN).
 */
public class WeatherComparisonActivity extends AppCompatActivity {

    private ActivityListToolbarBinding binding;
    private WeatherRepository repository;
    private PreferencesManager prefs;
    private WeatherAdapters.SimpleCardAdapter adapter;
    private final Map<String, WeatherSnapshot> snapshots = new LinkedHashMap<>();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityListToolbarBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        UiInsetsHelper.enableAndApplyInsets(this, binding.rootLayout);

        repository = WeatherRepository.getInstance(this);
        prefs = new PreferencesManager(this);

        boolean isBn = prefs.isBengali();
        binding.toolbar.setTitle(R.string.compare_title);
        binding.toolbar.setNavigationOnClickListener(v -> finish());
        binding.cardBanner.setVisibility(View.VISIBLE);
        binding.tvBanner.setText(isBn
                ? "আপনার সংরক্ষিত স্থান ও বাংলাদেশের বিভাগীয় শহরগুলোর লাইভ আবহাওয়া তুলনা।"
                : "Live weather comparison across your saved cities and Bangladesh divisional hubs.");

        adapter = new WeatherAdapters.SimpleCardAdapter();
        binding.recyclerView.setLayoutManager(new LinearLayoutManager(this));
        binding.recyclerView.setAdapter(adapter);

        binding.progressBar.setVisibility(View.VISIBLE);
        repository.observeSavedLocations().observe(this, saved -> {
            List<BangladeshDirectory.Place> targets = new ArrayList<>();
            if (saved != null && !saved.isEmpty()) {
                for (SavedLocationEntity s : saved) {
                    targets.add(new BangladeshDirectory.Place(s.name, s.name, s.adminArea, "SAVED", s.latitude, s.longitude));
                }
            }
            for (BangladeshDirectory.Place anchor : BangladeshDirectory.getMajorMapAnchors()) {
                boolean dup = false;
                for (BangladeshDirectory.Place t : targets) {
                    if (t.nameEn.equalsIgnoreCase(anchor.nameEn)) { dup = true; break; }
                }
                if (!dup && targets.size() < 8) targets.add(anchor);
            }
            fetchTargets(targets);
        });
    }

    private void fetchTargets(List<BangladeshDirectory.Place> targets) {
        for (BangladeshDirectory.Place p : targets) {
            repository.loadWeather(p.nameEn, p.divisionEn, "Bangladesh", p.lat, p.lon,
                    new WeatherRepository.ResultCallback<WeatherSnapshot>() {
                        @Override
                        public void onSuccess(WeatherSnapshot data) {
                            snapshots.put(p.nameEn, data);
                            binding.progressBar.setVisibility(View.GONE);
                            renderComparison();
                        }

                        @Override
                        public void onError(String message) {
                            binding.progressBar.setVisibility(View.GONE);
                        }
                    });
        }
    }

    private void renderComparison() {
        boolean isBn = prefs.isBengali();
        List<WeatherAdapters.SimpleCardItem> items = new ArrayList<>();
        for (WeatherSnapshot s : snapshots.values()) {
            String title = s.locationName + " — " + WeatherFormatter.formatTemp(s.temperatureC, prefs);
            String sub = WeatherFormatter.weatherDescription(s.weatherCode, isBn)
                    + " • " + (isBn ? "অনুভূত " : "Feels ") + WeatherFormatter.formatTemp(s.feelsLikeC, prefs)
                    + " • " + (isBn ? "সর্বোচ্চ/নিম্ন " : "H/L ")
                    + WeatherFormatter.formatTempNumber(s.todayMaxC, prefs)
                    + "/" + WeatherFormatter.formatTempNumber(s.todayMinC, prefs);
            String badge = "AQI: " + (s.usAqi != null ? s.usAqi : "N/A");
            String footer = (isBn ? "আর্দ্রতা " : "Humidity ") + s.humidity + "% • "
                    + (isBn ? "বাতাস " : "Wind ") + WeatherFormatter.formatWind(s.windSpeedKmh, prefs)
                    + " • " + (isBn ? "বৃষ্টি " : "Rain ") + String.format(Locale.US, "%.1f mm", s.precipitationMm)
                    + " • UV " + String.format(Locale.US, "%.1f", s.uvIndex);
            items.add(new WeatherAdapters.SimpleCardItem(title, sub, badge, footer, null, null, null, null, null));
        }
        adapter.submit(items);
    }
}
