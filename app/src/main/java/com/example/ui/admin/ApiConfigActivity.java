package com.example.ui.admin;

import android.os.Bundle;
import android.view.View;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.LinearLayoutManager;

import com.example.R;
import com.example.data.firebase.FirestoreRepository;
import com.example.data.model.WeatherSnapshot;
import com.example.data.repository.WeatherRepository;
import com.example.databinding.ActivityListToolbarBinding;
import com.example.ui.common.UiInsetsHelper;
import com.example.ui.common.WeatherAdapters;

import java.util.ArrayList;
import java.util.List;

/**
 * Displays active Weather & Radar API provider configuration, rate limits,
 * and allows running a live provider connectivity health check.
 */
public class ApiConfigActivity extends AppCompatActivity {

    private ActivityListToolbarBinding binding;
    private WeatherRepository repository;
    private FirestoreRepository firestore;
    private WeatherAdapters.SimpleCardAdapter adapter;
    private String openMeteoStatus = "Active (Ready)";
    private String rainViewerStatus = "Active (Ready)";
    private String bafRadarStatus = "Active (Ready)";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityListToolbarBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        UiInsetsHelper.enableAndApplyInsets(this, binding.rootLayout);

        binding.toolbar.setTitle(R.string.admin_api_config);
        binding.toolbar.setNavigationOnClickListener(v -> finish());

        repository = WeatherRepository.getInstance(this);
        firestore = repository.getFirestore();

        if (!firestore.isSignedIn()) { deny(); return; }
        firestore.fetchUserRole(new FirestoreRepository.Callback<String>() {
            @Override
            public void onSuccess(String role) {
                if (!com.example.ui.common.RolePermissionManager.hasPermission(
                        ApiConfigActivity.this, role,
                        com.example.ui.common.RolePermissionManager.PERM_MANAGE_API_CONFIG)) deny();
            }
            @Override public void onError(String message) { deny(); }
        });

        binding.cardBanner.setVisibility(View.VISIBLE);
        binding.tvBanner.setText("Clean WeatherProvider adapter architecture. Zero hardcoded private API keys in source code.");

        binding.btnTopAction.setVisibility(View.VISIBLE);
        binding.btnTopAction.setText("Run Live API Health Check");
        binding.btnTopAction.setOnClickListener(v -> runHealthCheck());

        adapter = new WeatherAdapters.SimpleCardAdapter();
        binding.recyclerView.setLayoutManager(new LinearLayoutManager(this));
        binding.recyclerView.setAdapter(adapter);
        renderProviders();
    }

    private void runHealthCheck() {
        binding.progressBar.setVisibility(View.VISIBLE);
        repository.loadWeather("Dhaka", "Dhaka Division", "Bangladesh", 23.8103, 90.4125,
                new WeatherRepository.ResultCallback<WeatherSnapshot>() {
                    @Override
                    public void onSuccess(WeatherSnapshot data) {
                        openMeteoStatus = data.fromCache ? "Offline Cache Fallback" : "Healthy (200 OK)";
                        repository.fetchRainViewerTileUrl(new WeatherRepository.ResultCallback<String>() {
                            @Override
                            public void onSuccess(String url) {
                                rainViewerStatus = "Healthy (Live Radar Tiles)";
                                checkBafRadar();
                            }

                            @Override
                            public void onError(String message) {
                                rainViewerStatus = "Unreachable: " + message;
                                checkBafRadar();
                            }
                        });
                    }

                    @Override
                    public void onError(String message) {
                        openMeteoStatus = "Error: " + message;
                        checkBafRadar();
                    }
                });
    }

    private void checkBafRadar() {
        com.example.data.remote.BafRadarFetcher.fetchLatestRadarImages(
                new com.example.data.remote.BafRadarFetcher.Callback() {
                    @Override
                    public void onSuccess(com.example.data.remote.BafRadarFetcher.FetchResult result) {
                        binding.progressBar.setVisibility(View.GONE);
                        bafRadarStatus = "Healthy (" + result.images.size() + " live frame(s))";
                        renderProviders();
                        Toast.makeText(ApiConfigActivity.this, "Health check complete", Toast.LENGTH_SHORT).show();
                    }

                    @Override
                    public void onError(String message) {
                        binding.progressBar.setVisibility(View.GONE);
                        bafRadarStatus = "Check Notice: " + message;
                        renderProviders();
                    }
                });
    }

    private void renderProviders() {
        List<WeatherAdapters.SimpleCardItem> items = new ArrayList<>();
        items.add(new WeatherAdapters.SimpleCardItem(
                "Open-Meteo Weather & Forecast API (Primary)",
                "https://api.open-meteo.com/v1/forecast • 14-day daily + 48h hourly + current metrics",
                openMeteoStatus,
                "Tier: Free / No API Key Required • Attribution: Open-Meteo",
                null, null, null, null, null
        ));
        items.add(new WeatherAdapters.SimpleCardItem(
                "Open-Meteo Air Quality & Historical Archive",
                "air-quality-api.open-meteo.com & archive-api.open-meteo.com",
                openMeteoStatus,
                "Tier: Free / No API Key Required • CAMS AQI + ERA5 Historical",
                null, null, null, null, null
        ));
        items.add(new WeatherAdapters.SimpleCardItem(
                "Open-Meteo Geocoding API",
                "geocoding-api.open-meteo.com/v1/search • Global city & village search",
                "Active",
                "Tier: Free / No API Key Required • Paired with offline 64-district Bangladesh directory",
                null, null, null, null, null
        ));
        items.add(new WeatherAdapters.SimpleCardItem(
                "Bangladesh Air Force Weather Radar (BAF Met)",
                "https://met.baf.mil.bd/Radar • Native live radar image viewer with pinch-zoom",
                bafRadarStatus,
                "Source: Directorate of Meteorology, Bangladesh Air Force",
                null, null, null, null, null
        ));
        items.add(new WeatherAdapters.SimpleCardItem(
                "RainViewer Precipitation Radar API",
                "https://api.rainviewer.com/public/weather-maps.json",
                rainViewerStatus,
                "Tier: Free Public Radar Tiles • Rendered over OSMDroid OpenStreetMap",
                null, null, null, null, null
        ));
        items.add(new WeatherAdapters.SimpleCardItem(
                "Optional Secondary Providers (Extensible Adapter)",
                "WeatherProvider.java interface supports plugging in OpenWeatherMap or WeatherAPI via AI Studio Secrets",
                "READY TO EXTEND",
                "No paid keys required for full production operation",
                null, null, null, null, null
        ));
        adapter.submit(items);
    }

    private void deny() {
        Toast.makeText(this, R.string.access_denied, Toast.LENGTH_LONG).show();
        finish();
    }
}
