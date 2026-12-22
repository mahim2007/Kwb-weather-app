package com.example.ui.special;

import android.os.Bundle;
import android.view.View;
import android.widget.ArrayAdapter;

import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.LinearLayoutManager;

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
        binding.tvOriginLabel.setText(isBn ? "যাত্রার শুরু (Origin)" : "Origin City");
        binding.tvDestLabel.setText(isBn ? "গন্তব্য শহর (Destination)" : "Destination City");
        binding.btnCheckRoute.setText(isBn ? "রুট আবহাওয়া বিশ্লেষণ করুন" : "Analyze Route Weather");

        cities = BangladeshDirectory.getAllBangladeshPlaces();
        List<String> labels = new ArrayList<>();
        for (BangladeshDirectory.Place p : cities) {
            labels.add(isBn ? (p.nameBn + " (" + p.nameEn + ")") : (p.nameEn + " (" + p.nameBn + ")"));
        }

        ArrayAdapter<String> spAdapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, labels);
        binding.spinnerOrigin.setAdapter(spAdapter);
        binding.spinnerDestination.setAdapter(spAdapter);
        if (cities.size() > 14) binding.spinnerDestination.setSelection(14); // Chattogram default

        adapter = new WeatherAdapters.SimpleCardAdapter();
        binding.rvTravelResults.setLayoutManager(new LinearLayoutManager(this));
        binding.rvTravelResults.setAdapter(adapter);

        binding.btnCheckRoute.setOnClickListener(v -> analyzeRoute());
        analyzeRoute();
    }

    private void analyzeRoute() {
        boolean isBn = prefs.isBengali();
        BangladeshDirectory.Place origin = cities.get(binding.spinnerOrigin.getSelectedItemPosition());
        BangladeshDirectory.Place dest = cities.get(binding.spinnerDestination.getSelectedItemPosition());
        double midLat = (origin.lat + dest.lat) / 2.0;
        double midLon = (origin.lon + dest.lon) / 2.0;

        binding.progressTravel.setVisibility(View.VISIBLE);
        WeatherSnapshot[] results = new WeatherSnapshot[3];
        int[] completed = {0};

        String originTitle = isBn ? (origin.nameBn + " (যাত্রা শুরু)") : (origin.nameEn + " (Origin)");
        String midTitle = isBn ? "মধ্যবর্তী রুট (Midpoint)" : "Route Midpoint";
        String destTitle = isBn ? (dest.nameBn + " (গন্তব্য)") : (dest.nameEn + " (Destination)");

        fetchPoint(originTitle, origin.lat, origin.lon, 0, results, completed);
        fetchPoint(midTitle, midLat, midLon, 1, results, completed);
        fetchPoint(destTitle, dest.lat, dest.lon, 2, results, completed);
    }

    private void fetchPoint(String label, double lat, double lon, int idx, WeatherSnapshot[] results, int[] completed) {
        repository.loadWeather(label, "", "Bangladesh", lat, lon, new WeatherRepository.ResultCallback<WeatherSnapshot>() {
            @Override
            public void onSuccess(WeatherSnapshot data) {
                results[idx] = data;
                completed[0]++;
                if (completed[0] >= 3) renderRoute(results);
            }

            @Override
            public void onError(String message) {
                completed[0]++;
                if (completed[0] >= 3) renderRoute(results);
            }
        });
    }

    private void renderRoute(WeatherSnapshot[] results) {
        binding.progressTravel.setVisibility(View.GONE);
        boolean isBn = prefs.isBengali();
        List<WeatherAdapters.SimpleCardItem> items = new ArrayList<>();
        for (WeatherSnapshot s : results) {
            if (s == null) continue;
            List<String> risks = new ArrayList<>();
            if (s.visibilityKm < 2.0) risks.add(isBn ? "ঘন কুয়াশা / কম দৃষ্টিসীমা" : "Low Visibility / Fog Risk");
            if (s.precipitationMm >= 2.0 || s.weatherCode >= 61) risks.add(isBn ? "ভেজা সড়ক / বৃষ্টির ঝুঁকি" : "Wet Road / Rain Risk");
            if (s.windGustKmh >= 40.0) risks.add(isBn ? "ঝোড়ো বাতাস" : "Strong Crosswind");
            if (s.temperatureC >= 36.0) risks.add(isBn ? "তীব্র তাপদাহ" : "High Heat Exposure");
            if (s.weatherCode >= 95) risks.add(isBn ? "বজ্রসহ ঝড়" : "Thunderstorm / Lightning");

            String riskBadge = risks.isEmpty()
                    ? (isBn ? "স্বাভাবিক" : "LOW RISK")
                    : (isBn ? "সতর্কতা" : "CAUTION");
            String sub = WeatherFormatter.formatTemp(s.temperatureC, prefs)
                    + " • " + WeatherFormatter.weatherDescription(s.weatherCode, isBn)
                    + " • " + (isBn ? "দৃষ্টিসীমা " : "Vis ") + String.format(Locale.US, "%.1f km", s.visibilityKm)
                    + " • " + (isBn ? "বাতাস " : "Wind ") + WeatherFormatter.formatWind(s.windSpeedKmh, prefs);
            String footer = risks.isEmpty()
                    ? (isBn ? "সড়ক ও মহাসড়কের আবহাওয়া ভ্রমণের জন্য অনুকূল রয়েছে।" : "Road & highway weather conditions appear favorable.")
                    : (isBn ? "ভ্রমণ ঝুঁকি: " : "Travel risks: ") + String.join(", ", risks);

            items.add(new WeatherAdapters.SimpleCardItem(s.locationName, sub, riskBadge, footer, null, null, null, null, null));
        }
        adapter.submit(items);
    }
}
