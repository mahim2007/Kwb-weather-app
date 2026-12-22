package com.example.ui.special;

import android.os.Bundle;
import android.view.View;

import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.LinearLayoutManager;

import com.example.R;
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
 * Displays live station weather conditions, fog/visibility alerts, and storm risks
 * across major Bangladesh Railway stations. Explicitly clarifies no live train GPS tracking.
 */
public class RailwayWeatherActivity extends AppCompatActivity {

    private ActivityListToolbarBinding binding;
    private WeatherRepository repository;
    private PreferencesManager prefs;
    private WeatherAdapters.SimpleCardAdapter adapter;
    private final Map<String, WeatherSnapshot> stationSnapshots = new LinkedHashMap<>();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityListToolbarBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        UiInsetsHelper.enableAndApplyInsets(this, binding.rootLayout);

        repository = WeatherRepository.getInstance(this);
        prefs = new PreferencesManager(this);

        binding.toolbar.setTitle(R.string.railway_title);
        binding.toolbar.setNavigationOnClickListener(v -> finish());

        binding.cardBanner.setVisibility(View.VISIBLE);
        binding.tvBanner.setText(R.string.railway_disclaimer);

        adapter = new WeatherAdapters.SimpleCardAdapter();
        binding.recyclerView.setLayoutManager(new LinearLayoutManager(this));
        binding.recyclerView.setAdapter(adapter);

        binding.progressBar.setVisibility(View.VISIBLE);
        List<BangladeshDirectory.Place> stations = BangladeshDirectory.getRailwayStations();
        int limit = Math.min(10, stations.size());
        for (int i = 0; i < limit; i++) {
            BangladeshDirectory.Place st = stations.get(i);
            String label = prefs.isBengali() ? st.nameBn : st.nameEn;
            repository.loadWeather(label, st.divisionEn + " Division", "Bangladesh", st.lat, st.lon,
                    new WeatherRepository.ResultCallback<WeatherSnapshot>() {
                        @Override
                        public void onSuccess(WeatherSnapshot data) {
                            stationSnapshots.put(label, data);
                            binding.progressBar.setVisibility(View.GONE);
                            renderStations();
                        }

                        @Override
                        public void onError(String message) {
                            binding.progressBar.setVisibility(View.GONE);
                        }
                    });
        }
    }

    private void renderStations() {
        boolean isBn = prefs.isBengali();
        List<WeatherAdapters.SimpleCardItem> items = new ArrayList<>();
        for (WeatherSnapshot s : stationSnapshots.values()) {
            boolean fogRisk = s.visibilityKm < 1.5 || s.weatherCode == 45 || s.weatherCode == 48;
            boolean stormRisk = s.weatherCode >= 95 || s.windGustKmh >= 45 || s.precipitationMm >= 8.0;

            String badge = fogRisk ? "FOG VISIBILITY ALERT" : (stormRisk ? "STORM RISK" : "NORMAL");
            String sub = WeatherFormatter.formatTemp(s.temperatureC, prefs)
                    + " • " + WeatherFormatter.weatherDescription(s.weatherCode, isBn)
                    + " • Visibility " + String.format(Locale.US, "%.1f km", s.visibilityKm)
                    + " • Wind " + WeatherFormatter.formatWind(s.windSpeedKmh, prefs);
            String footer = fogRisk
                    ? "Dense fog may reduce rail track visibility and slow schedules."
                    : (stormRisk ? "Heavy rain or storm gusts near station corridor."
                    : "Clear visibility and normal station weather conditions.");

            items.add(new WeatherAdapters.SimpleCardItem(s.locationName, sub, badge, footer, null, null, null, null, null));
        }
        adapter.submit(items);
    }
}
