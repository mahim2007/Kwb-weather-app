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
                ? (isBn ? "বাংলাদেশের স্থানসমূহ" : "Bangladesh Locations")
                : (isBn ? "অনুসন্ধানের ফলাফল" : "Search Results"));

        List<WeatherAdapters.SimpleCardItem> items = new ArrayList<>();
        for (BangladeshDirectory.Place p : matches) {
            String title = isBn ? (p.nameBn + " (" + p.nameEn + ")") : (p.nameEn + " • " + p.nameBn);
            String districtEn = !p.districtEn.isEmpty() ? p.districtEn : ("DISTRICT".equals(p.type) ? p.nameEn : "");
            String sub = com.example.util.BangladeshDistrictNormalizer.formatDisplayLocation(
                    p.nameEn, districtEn, "Bangladesh", p.lat, p.lon, isBn);
            String footer = String.format(Locale.US, "%.4f°N, %.4f°E", p.lat, p.lon);
            items.add(new WeatherAdapters.SimpleCardItem(
                    title, sub, p.type, footer,
                    isBn ? "নির্বাচন" : "Select", isBn ? "সংরক্ষণ" : "Save",
                    () -> selectPlace(p.nameEn, districtEn, "Bangladesh", p.lat, p.lon, true, false),
                    () -> selectPlace(p.nameEn, districtEn, "Bangladesh", p.lat, p.lon, true, false),
                    () -> {
                        repository.saveLocation(p.nameEn, districtEn, "Bangladesh", p.lat, p.lon, false);
                        Toast.makeText(this, isBn ? "সংরক্ষিত: " + p.nameBn : "Saved " + p.nameEn, Toast.LENGTH_SHORT).show();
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
                    boolean isBn = prefs.isBengali();
                    for (WeatherApiModels.GeocodingResult g : data) {
                        String rawAdmin = g.admin1 != null ? g.admin1 : "";
                        String country = g.country != null ? g.country : "";
                        boolean isBd = "BD".equalsIgnoreCase(g.countryCode) || "Bangladesh".equalsIgnoreCase(country);
                        String resolvedAdmin = rawAdmin;
                        if (isBd) {
                            com.example.util.BangladeshDistrictNormalizer.NormalizedLocation norm =
                                    com.example.util.BangladeshDistrictNormalizer.resolve(g.name, rawAdmin, g.latitude, g.longitude);
                            resolvedAdmin = norm.knownDistrict ? norm.districtEn : "";
                        }
                        final String finalAdmin = resolvedAdmin;
                        String sub = isBd
                                ? com.example.util.BangladeshDistrictNormalizer.formatDisplayLocation(
                                        g.name, finalAdmin, "Bangladesh", g.latitude, g.longitude, isBn)
                                : ((finalAdmin.isEmpty() ? "" : finalAdmin + ", ") + country);
                        String footer = String.format(Locale.US, "%.4f°, %.4f°", g.latitude, g.longitude);
                        items.add(new WeatherAdapters.SimpleCardItem(
                                g.name, sub, g.countryCode != null ? g.countryCode : "GLOBAL", footer,
                                isBn ? "নির্বাচন" : "Select", isBn ? "সংরক্ষণ" : "Save",
                                () -> selectPlace(g.name, finalAdmin, country, g.latitude, g.longitude, true, false),
                                () -> selectPlace(g.name, finalAdmin, country, g.latitude, g.longitude, true, false),
                                () -> {
                                    repository.saveLocation(g.name, finalAdmin, country, g.latitude, g.longitude, false);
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

    private void selectPlace(String name, String admin, String country, double lat, double lon, boolean save, boolean fromGps) {
        prefs.setAutoGpsFollowEnabled(fromGps);
        prefs.setActiveLocation(name, admin, country, lat, lon);
        if (save) {
            repository.saveLocation(name, admin, country, lat, lon, true);
        }
        com.example.notifications.FcmTopicManager.syncSubscriptions(this);
        String formatted = com.example.util.BangladeshDistrictNormalizer.formatDisplayLocation(
                name, admin, country, lat, lon, prefs.isBengali());
        Toast.makeText(this, prefs.isBengali() ? "সক্রিয় অবস্থান: " + formatted : "Active location: " + formatted, Toast.LENGTH_SHORT).show();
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
                selectPlace(loc.name, loc.adminArea, loc.country, loc.latitude, loc.longitude, true, true);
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
