package com.example.ui.location;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.location.Address;
import android.location.Geocoder;
import android.os.Bundle;
import android.view.View;
import android.widget.EditText;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.LinearLayoutManager;

import com.example.R;
import com.example.data.local.SavedLocationEntity;
import com.example.data.prefs.PreferencesManager;
import com.example.data.repository.WeatherRepository;
import com.example.databinding.ActivityListToolbarBinding;
import com.example.ui.common.UiInsetsHelper;
import com.example.ui.common.WeatherAdapters;
import com.example.util.DeviceLocationHelper;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class SavedLocationsActivity extends AppCompatActivity {

    private ActivityListToolbarBinding binding;
    private WeatherRepository repository;
    private PreferencesManager prefs;
    private WeatherAdapters.SimpleCardAdapter adapter;

    private final ActivityResultLauncher<String[]> gpsPermissionLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestMultiplePermissions(), res -> {
                if (Boolean.TRUE.equals(res.get(Manifest.permission.ACCESS_FINE_LOCATION))
                        || Boolean.TRUE.equals(res.get(Manifest.permission.ACCESS_COARSE_LOCATION))) {
                    fetchCurrentGpsLocation();
                } else {
                    Toast.makeText(this,
                            prefs.isBengali()
                                    ? "লোকেশন অনুমতি পাওয়া যায়নি। ম্যানুয়ালি শহর নির্বাচন করুন।"
                                    : "Location permission denied. Select a city manually.",
                            Toast.LENGTH_SHORT).show();
                }
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityListToolbarBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        UiInsetsHelper.enableAndApplyInsets(this, binding.rootLayout);

        repository = WeatherRepository.getInstance(this);
        prefs = new PreferencesManager(this);

        binding.toolbar.setTitle(R.string.saved_locations_title);
        binding.toolbar.setNavigationOnClickListener(v -> finish());

        // GPS Pin Location action housed inside Saved Locations
        binding.btnTopAction.setVisibility(View.VISIBLE);
        binding.btnTopAction.setText(R.string.use_current_gps);
        binding.btnTopAction.setIconResource(R.drawable.ic_gps);
        binding.btnTopAction.setOnClickListener(v -> requestGpsPin());

        binding.fabAction.setVisibility(View.VISIBLE);
        binding.fabAction.setText(prefs.isBengali() ? "স্থান যুক্ত করুন" : "Add Location");
        binding.fabAction.setOnClickListener(v -> startActivity(new Intent(this, LocationSearchActivity.class)));

        adapter = new WeatherAdapters.SimpleCardAdapter();
        binding.recyclerView.setLayoutManager(new LinearLayoutManager(this));
        binding.recyclerView.setAdapter(adapter);

        repository.observeSavedLocations().observe(this, list -> {
            List<WeatherAdapters.SimpleCardItem> items = new ArrayList<>();
            if (list != null) {
                boolean isBn = prefs.isBengali();
                for (SavedLocationEntity loc : list) {
                    String formatted = com.example.util.BangladeshDistrictNormalizer.formatDisplayLocation(
                            loc.name, loc.adminArea, loc.country, loc.latitude, loc.longitude, isBn);
                    String title = (loc.customLabel != null && !loc.customLabel.isEmpty())
                            ? loc.customLabel + " (" + formatted + ")" : formatted;
                    String sub = String.format(Locale.US, "%.4f°N, %.4f°E", loc.latitude, loc.longitude);
                    String badge = loc.primaryLocation ? (isBn ? "প্রধান" : "PRIMARY") : (loc.alertsEnabled ? "ALERTS ON" : "MUTED");
                    String footer = loc.country != null ? loc.country : "";

                    items.add(new WeatherAdapters.SimpleCardItem(
                            title, sub, badge, footer,
                            isBn ? "নাম পরিবর্তন" : "Rename",
                            isBn ? "মুছুন" : "Remove",
                            () -> {
                                prefs.setAutoGpsFollowEnabled(false);
                                prefs.setActiveLocation(loc.name, loc.adminArea, loc.country, loc.latitude, loc.longitude);
                                com.example.notifications.FcmTopicManager.syncSubscriptions(this);
                                Toast.makeText(this, isBn ? "সক্রিয় অবস্থান: " + formatted : "Switched to " + formatted, Toast.LENGTH_SHORT).show();
                                finish();
                            },
                            () -> promptRename(loc),
                            () -> {
                                repository.deleteLocation(loc);
                                Toast.makeText(this, isBn ? "মুছে ফেলা হয়েছে: " + formatted : "Removed " + formatted, Toast.LENGTH_SHORT).show();
                            }
                    ));
                }
            }
            binding.tvEmpty.setVisibility(items.isEmpty() ? View.VISIBLE : View.GONE);
            binding.tvEmpty.setText(prefs.isBengali()
                    ? "এখনো কোনো স্থান সংরক্ষিত নেই। বর্তমান জিপিএস লোকেশন ব্যবহার করুন অথবা নতুন শহর যুক্ত করুন।"
                    : "No saved locations yet. Use GPS location above or tap Add Location to bookmark Dhaka, Sylhet, Chattogram, or any global city.");
            adapter.submit(items);
        });
    }

    private void requestGpsPin() {
        if (DeviceLocationHelper.hasLocationPermission(this)) {
            fetchCurrentGpsLocation();
        } else {
            gpsPermissionLauncher.launch(new String[]{
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION
            });
        }
    }

    private void fetchCurrentGpsLocation() {
        binding.progressBar.setVisibility(View.VISIBLE);
        binding.btnTopAction.setEnabled(false);
        DeviceLocationHelper.fetchCurrentLocation(this, prefs.isBengali(), new DeviceLocationHelper.Callback() {
            @Override
            public void onLocationResolved(@androidx.annotation.NonNull DeviceLocationHelper.ResolvedLocation loc) {
                if (isFinishing() || isDestroyed()) return;
                binding.progressBar.setVisibility(View.GONE);
                binding.btnTopAction.setEnabled(true);
                prefs.setAutoGpsFollowEnabled(true);
                prefs.setActiveLocation(loc.name, loc.adminArea, loc.country, loc.latitude, loc.longitude);
                repository.saveLocation(loc.name, loc.adminArea, loc.country, loc.latitude, loc.longitude, true);
                com.example.notifications.FcmTopicManager.syncSubscriptions(SavedLocationsActivity.this);
                String formatted = com.example.util.BangladeshDistrictNormalizer.formatDisplayLocation(
                        loc.name, loc.adminArea, loc.country, loc.latitude, loc.longitude, prefs.isBengali());
                Toast.makeText(SavedLocationsActivity.this,
                        prefs.isBengali()
                                ? "অবস্থান আপডেট হয়েছে: " + formatted
                                : "Updated to " + formatted,
                        Toast.LENGTH_SHORT).show();
                finish();
            }

            @Override
            public void onError(@androidx.annotation.NonNull String message, boolean locationServicesDisabled) {
                if (isFinishing() || isDestroyed()) return;
                binding.progressBar.setVisibility(View.GONE);
                binding.btnTopAction.setEnabled(true);
                Toast.makeText(SavedLocationsActivity.this, message, Toast.LENGTH_LONG).show();
                if (locationServicesDisabled) {
                    try {
                        startActivity(new Intent(android.provider.Settings.ACTION_LOCATION_SOURCE_SETTINGS));
                    } catch (Exception ignored) {}
                }
            }
        });
    }

    private void promptRename(SavedLocationEntity loc) {
        EditText input = new EditText(this);
        input.setHint("e.g., Home, Farm, Office");
        input.setText(loc.customLabel != null ? loc.customLabel : "");
        new AlertDialog.Builder(this)
                .setTitle("Custom Label for " + loc.name)
                .setView(input)
                .setPositiveButton("Save", (d, w) -> repository.renameLocation(loc, input.getText().toString().trim()))
                .setNegativeButton("Cancel", null)
                .show();
    }
}
