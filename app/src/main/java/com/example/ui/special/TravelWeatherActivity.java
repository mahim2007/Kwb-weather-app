package com.example.ui.special;

import android.os.Bundle;
import android.view.View;
import android.widget.ArrayAdapter;

import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.LinearLayoutManager;

import com.example.R;
import com.example.data.model.BangladeshDirectory;
import com.example.data.model.WeatherSnapshot;
import com.example.data.prefs.PreferencesManager;
import com.example.data.repository.WeatherRepository;
import com.example.databinding.ActivityTravelWeatherBinding;
import com.example.domain.WeatherFormatter;
import com.example.ui.common.UiInsetsHelper;
import com.example.ui.common.WeatherAdapters;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Analyzes live weather conditions at origin, route midpoint, and destination
 * with rain, fog/visibility, heat, and wind risk warnings (fully bilingual BN/EN).
 */
public class TravelWeatherActivity extends AppCompatActivity {

    private ActivityTravelWeatherBinding binding;
    private WeatherRepository repository;
    private PreferencesManager prefs;
    private WeatherAdapters.SimpleCardAdapter adapter;
    private List<BangladeshDirectory.Place> cities;
    private int activeRequestSeq = 0;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityTravelWeatherBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        UiInsetsHelper.enableAndApplyInsets(this, binding.rootLayout);

        repository = WeatherRepository.getInstance(this);
        prefs = new PreferencesManager(this);
        binding.toolbar.setNavigationOnClickListener(v -> finish());

        boolean isBn = prefs.isBengali();
        binding.tvOriginLabel.setText(R.string.travel_origin_label);
        binding.tvDestLabel.setText(R.string.travel_dest_label);
        binding.btnCheckRoute.setText(R.string.travel_analyze_btn);

        cities = BangladeshDirectory.getAllBangladeshPlaces();
        List<String> labels = new ArrayList<>();
        int activeOriginIdx = 0;
        String activeLoc = prefs.getActiveLocationName() != null ? prefs.getActiveLocationName().trim() : "";
        for (int i = 0; i < cities.size(); i++) {
            BangladeshDirectory.Place p = cities.get(i);
            labels.add(isBn ? p.nameBn : p.nameEn);
            if (!activeLoc.isEmpty() && (p.nameEn.equalsIgnoreCase(activeLoc) || p.nameBn.equalsIgnoreCase(activeLoc))) {
                activeOriginIdx = i;
            }
        }

        ArrayAdapter<String> spAdapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, labels);
        binding.spinnerOrigin.setAdapter(spAdapter);
        binding.spinnerDestination.setAdapter(spAdapter);

        if (!cities.isEmpty()) {
            binding.spinnerOrigin.setSelection(activeOriginIdx);
            int destIdx = (activeOriginIdx == 0 && cities.size() > 14) ? 14 : (activeOriginIdx == 0 ? 0 : 0);
            if (destIdx == activeOriginIdx && cities.size() > 1) {
                destIdx = (activeOriginIdx + 1) % cities.size();
            }
            binding.spinnerDestination.setSelection(destIdx);
        }

        adapter = new WeatherAdapters.SimpleCardAdapter();
        binding.rvTravelResults.setLayoutManager(new LinearLayoutManager(this));
        binding.rvTravelResults.setAdapter(adapter);

        binding.btnSwapRoute.setOnClickListener(v -> {
            if (cities == null || cities.isEmpty()) return;
            int o = binding.spinnerOrigin.getSelectedItemPosition();
            int d = binding.spinnerDestination.getSelectedItemPosition();
            binding.spinnerOrigin.setSelection(Math.max(0, Math.min(d, cities.size() - 1)));
            binding.spinnerDestination.setSelection(Math.max(0, Math.min(o, cities.size() - 1)));
            analyzeRoute();
        });

        binding.btnCheckRoute.setOnClickListener(v -> analyzeRoute());
        analyzeRoute();
    }

    private void analyzeRoute() {
        if (cities == null || cities.isEmpty()) return;
        boolean isBn = prefs.isBengali();
        int originPos = Math.max(0, Math.min(binding.spinnerOrigin.getSelectedItemPosition(), cities.size() - 1));
        int destPos = Math.max(0, Math.min(binding.spinnerDestination.getSelectedItemPosition(), cities.size() - 1));
        BangladeshDirectory.Place origin = cities.get(originPos);
        BangladeshDirectory.Place dest = cities.get(destPos);
        double midLat = (origin.lat + dest.lat) / 2.0;
        double midLon = (origin.lon + dest.lon) / 2.0;

        final int seq = ++activeRequestSeq;
        binding.progressTravel.setVisibility(View.VISIBLE);
        WeatherSnapshot[] results = new WeatherSnapshot[3];
        int[] completed = {0};

        String originTitle = isBn ? (origin.nameBn + " • শুরু") : (origin.nameEn + " • Start");
        String midTitle = isBn ? "মধ্যবর্তী পথ" : "Route Midpoint";
        String destTitle = isBn ? (dest.nameBn + " • গন্তব্য") : (dest.nameEn + " • Destination");

        fetchPoint(originTitle, origin.lat, origin.lon, 0, seq, results, completed);
        fetchPoint(midTitle, midLat, midLon, 1, seq, results, completed);
        fetchPoint(destTitle, dest.lat, dest.lon, 2, seq, results, completed);
    }

    private void fetchPoint(String label, double lat, double lon, int idx, int seq,
                            WeatherSnapshot[] results, int[] completed) {
        repository.loadWeather(label, "", "Bangladesh", lat, lon, new WeatherRepository.ResultCallback<WeatherSnapshot>() {
            @Override
            public void onSuccess(WeatherSnapshot data) {
                if (isFinishing() || isDestroyed() || seq != activeRequestSeq) return;
                results[idx] = data;
                completed[0]++;
                if (completed[0] >= 3) renderRoute(results);
            }

            @Override
            public void onError(String message) {
                if (isFinishing() || isDestroyed() || seq != activeRequestSeq) return;
                completed[0]++;
                if (completed[0] >= 3) renderRoute(results);
            }
        });
    }

    private void renderRoute(WeatherSnapshot[] results) {
        if (isFinishing() || isDestroyed()) return;
        binding.progressTravel.setVisibility(View.GONE);
        boolean isBn = prefs.isBengali();
        List<WeatherAdapters.SimpleCardItem> items = new ArrayList<>();
        for (WeatherSnapshot s : results) {
            if (s == null) continue;
            List<String> risks = new ArrayList<>();
            if (s.visibilityKm < 2.0) risks.add(isBn ? "ঘন কুয়াশা" : "Dense Fog");
            if (s.precipitationMm >= 2.0 || s.weatherCode >= 61) risks.add(isBn ? "ভেজা সড়ক ও বৃষ্টি" : "Wet Road / Rain");
            if (s.windGustKmh >= 40.0) risks.add(isBn ? "ঝোড়ো বাতাস" : "Strong Crosswind");
            if (s.temperatureC >= 36.0) risks.add(isBn ? "তীব্র গরম" : "High Heat");
            if (s.weatherCode >= 95) risks.add(isBn ? "বজ্রঝড়" : "Thunderstorm");

            String riskBadge = risks.isEmpty()
                    ? (isBn ? "নিরাপদ" : "CLEAR")
                    : (isBn ? "সতর্কতা" : "CAUTION");
            String sub = WeatherFormatter.formatTemp(s.temperatureC, prefs)
                    + " • " + WeatherFormatter.weatherDescription(s.weatherCode, isBn)
                    + "\n" + (isBn ? "দৃষ্টিসীমা " : "Visibility ") + String.format(Locale.US, "%.1f km", s.visibilityKm)
                    + "  •  " + (isBn ? "বাতাস " : "Wind ") + WeatherFormatter.formatWind(s.windSpeedKmh, prefs);
            String footer = risks.isEmpty()
                    ? (isBn ? "যাত্রার জন্য আবহাওয়া অনুকূল।" : "Conditions look favorable for travel.")
                    : (isBn ? "সতর্কতা: " : "Watch for: ") + String.join(" • ", risks);

            items.add(new WeatherAdapters.SimpleCardItem(s.locationName, sub, riskBadge, footer, null, null, null, null, null));
        }
        adapter.submit(items);
    }
}
