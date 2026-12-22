package com.example.ui.location;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.pm.PackageManager;
import android.location.Address;
import android.location.Geocoder;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.LinearLayoutManager;

import com.example.data.model.BangladeshDirectory;
import com.example.data.model.WeatherApiModels;
import com.example.data.prefs.PreferencesManager;
import com.example.data.repository.WeatherRepository;
import com.example.databinding.ActivityLocationSearchBinding;
import com.example.ui.common.UiInsetsHelper;
import com.example.ui.common.WeatherAdapters;
import com.example.util.DeviceLocationHelper;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class LocationSearchActivity extends AppCompatActivity {

    private ActivityLocationSearchBinding binding;
    private WeatherAdapters.SimpleCardAdapter adapter;
    private WeatherRepository repository;
    private PreferencesManager prefs;

    private final ActivityResultLauncher<String[]> gpsLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestMultiplePermissions(), res -> {
                if (Boolean.TRUE.equals(res.get(Manifest.permission.ACCESS_FINE_LOCATION))
                        || Boolean.TRUE.equals(res.get(Manifest.permission.ACCESS_COARSE_LOCATION))) {
                    fetchCurrentGps();
                } else {
                    Toast.makeText(this, "GPS permission denied.", Toast.LENGTH_SHORT).show();
                }
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityLocationSearchBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        UiInsetsHelper.enableAndApplyInsets(this, binding.rootLayout);

        repository = WeatherRepository.getInstance(this);
        prefs = new PreferencesManager(this);

        binding.toolbar.setNavigationOnClickListener(v -> finish());
        adapter = new WeatherAdapters.SimpleCardAdapter();
        binding.rvSearchResults.setLayoutManager(new LinearLayoutManager(this));
        binding.rvSearchResults.setAdapter(adapter);

        showBangladeshPlaces("");

        binding.etSearchQuery.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                showBangladeshPlaces(s != null ? s.toString() : "");
            }
            @Override public void afterTextChanged(Editable s) {}
        });

        binding.btnSearchGlobal.setOnClickListener(v -> searchGlobalApi());

        binding.btnUseGps.setOnClickListener(v -> {
            if (DeviceLocationHelper.hasLocationPermission(this)) {
                fetchCurrentGps();
            } else {
                gpsLauncher.launch(new String[]{
                        Manifest.permission.ACCESS_FINE_LOCATION,
                        Manifest.permission.ACCESS_COARSE_LOCATION
                });
            }
        });
    }

    private void showBangladeshPlaces(String query) {
        boolean isBn = prefs.isBengali();
        List<BangladeshDirectory.Place> matches = BangladeshDirectory.search(query);
        binding.tvSearchSection.setText(query.trim().isEmpty()
                ? "Bangladesh Divisions, 64 Districts & Upazilas (" + matches.size() + ")"
                : "Bangladesh Directory Matches (" + matches.size() + ")");

        List<WeatherAdapters.SimpleCardItem> items = new ArrayList<>();
        for (BangladeshDirectory.Place p : matches) {
            String title = isBn ? (p.nameBn + " (" + p.nameEn + ")") : (p.nameEn + " • " + p.nameBn);
            String sub = p.divisionEn + " Division, Bangladesh";
            String footer = String.format(Locale.US, "%.4f°N, %.4f°E", p.lat, p.lon);
            items.add(new WeatherAdapters.SimpleCardItem(
                    title, sub, p.type, footer,
                    "Select", "Save",
                    () -> selectPlace(p.nameEn, p.divisionEn + " Division", "Bangladesh", p.lat, p.lon, true),
                    () -> selectPlace(p.nameEn, p.divisionEn + " Division", "Bangladesh", p.lat, p.lon, true),
                    () -> {
                        repository.saveLocation(p.nameEn, p.divisionEn + " Division", "Bangladesh", p.lat, p.lon, false);
                        Toast.makeText(this, "Saved " + p.nameEn, Toast.LENGTH_SHORT).show();
                    }
            ));
        }
        adapter.submit(items);
    }

    private void searchGlobalApi() {
        String q = binding.etSearchQuery.getText() != null ? binding.etSearchQuery.getText().toString().trim() : "";
        if (q.length() < 2) {
            Toast.makeText(this, "Enter at least 2 characters to search worldwide.", Toast.LENGTH_SHORT).show();
            return;
        }
        binding.progressSearch.setVisibility(View.VISIBLE);
        binding.tvSearchSection.setText(prefs.isBengali() ? "বিশ্বব্যাপী স্থান অনুসন্ধান" : "Global Location Results");
        repository.searchRemoteLocations(q, prefs.getLanguage(), new WeatherRepository.ResultCallback<List<WeatherApiModels.GeocodingResult>>() {
            @Override
            public void onSuccess(List<WeatherApiModels.GeocodingResult> data) {
                binding.progressSearch.setVisibility(View.GONE);
                List<WeatherAdapters.SimpleCardItem> items = new ArrayList<>();
                if (data != null) {
                    for (WeatherApiModels.GeocodingResult g : data) {
                        String admin = g.admin1 != null ? g.admin1 : "";
                        String country = g.country != null ? g.country : "";
                        String sub = (admin.isEmpty() ? "" : admin + ", ") + country;
                        String footer = String.format(Locale.US, "%.4f°, %.4f°", g.latitude, g.longitude);
                        items.add(new WeatherAdapters.SimpleCardItem(
                                g.name, sub, g.countryCode != null ? g.countryCode : "GLOBAL", footer,
                                "Select", "Save",
                                () -> selectPlace(g.name, admin, country, g.latitude, g.longitude, true),
                                () -> selectPlace(g.name, admin, country, g.latitude, g.longitude, true),
                                () -> {
                                    repository.saveLocation(g.name, admin, country, g.latitude, g.longitude, false);
                                    Toast.makeText(LocationSearchActivity.this, "Saved " + g.name, Toast.LENGTH_SHORT).show();
                                }
                        ));
                    }
                }
                if (items.isEmpty()) {
                    Toast.makeText(LocationSearchActivity.this, "No global locations found for \"" + q + "\"", Toast.LENGTH_SHORT).show();
                }
                adapter.submit(items);
            }

            @Override
            public void onError(String message) {
                binding.progressSearch.setVisibility(View.GONE);
                Toast.makeText(LocationSearchActivity.this, message, Toast.LENGTH_LONG).show();
            }
        });
    }

    private void selectPlace(String name, String admin, String country, double lat, double lon, boolean save) {
        prefs.setActiveLocation(name, admin, country, lat, lon);
        if (save) {
            repository.saveLocation(name, admin, country, lat, lon, true);
        }
        Toast.makeText(this, "Active location: " + name, Toast.LENGTH_SHORT).show();
        finish();
    }

    private void fetchCurrentGps() {
        binding.progressSearch.setVisibility(View.VISIBLE);
        binding.btnUseGps.setEnabled(false);
        DeviceLocationHelper.fetchCurrentLocation(this, prefs.isBengali(), new DeviceLocationHelper.Callback() {
            @Override
            public void onLocationResolved(@androidx.annotation.NonNull DeviceLocationHelper.ResolvedLocation loc) {
                if (isFinishing() || isDestroyed()) return;
                binding.progressSearch.setVisibility(View.GONE);
                binding.btnUseGps.setEnabled(true);
                selectPlace(loc.name, loc.adminArea, loc.country, loc.latitude, loc.longitude, true);
            }

            @Override
            public void onError(@androidx.annotation.NonNull String message, boolean locationServicesDisabled) {
                if (isFinishing() || isDestroyed()) return;
                binding.progressSearch.setVisibility(View.GONE);
                binding.btnUseGps.setEnabled(true);
                Toast.makeText(LocationSearchActivity.this, message, Toast.LENGTH_LONG).show();
            }
        });
    }
}
