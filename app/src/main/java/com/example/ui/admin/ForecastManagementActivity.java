package com.example.ui.admin;

import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.LinearLayoutManager;

import com.example.R;
import com.example.data.firebase.FirestoreRepository;
import com.example.data.model.CloudModels;
import com.example.data.repository.WeatherRepository;
import com.example.databinding.ActivityListToolbarBinding;
import com.example.ui.common.UiInsetsHelper;
import com.example.ui.common.WeatherAdapters;

import java.util.ArrayList;
import java.util.List;

/**
 * Lists and manages manual WeatherBird forecasts (edit, publish/archive, delete).
 */
public class ForecastManagementActivity extends AppCompatActivity {

    private ActivityListToolbarBinding binding;
    private FirestoreRepository firestore;
    private WeatherAdapters.SimpleCardAdapter adapter;
    private boolean isSuperAdmin = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityListToolbarBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        UiInsetsHelper.enableAndApplyInsets(this, binding.rootLayout);

        firestore = WeatherRepository.getInstance(this).getFirestore();
        binding.toolbar.setTitle(R.string.admin_forecast_management);
        binding.toolbar.setNavigationOnClickListener(v -> finish());

        adapter = new WeatherAdapters.SimpleCardAdapter();
        binding.recyclerView.setLayoutManager(new LinearLayoutManager(this));
        binding.recyclerView.setAdapter(adapter);

        binding.fabAction.setVisibility(View.VISIBLE);
        binding.fabAction.setText("New Forecast");
        binding.fabAction.setOnClickListener(v -> startActivity(new Intent(this, AdminForecastEditorActivity.class)));

        verifyAndLoad();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (firestore.isSignedIn()) loadForecasts();
    }

    private void verifyAndLoad() {
        if (!firestore.isSignedIn()) { deny(); return; }
        firestore.fetchUserRole(new FirestoreRepository.Callback<String>() {
            @Override
            public void onSuccess(String role) {
                if (!com.example.ui.common.RolePermissionManager.hasPermission(
                        ForecastManagementActivity.this, role,
                        com.example.ui.common.RolePermissionManager.PERM_MANAGE_FORECASTS)) { deny(); return; }
                isSuperAdmin = "SUPER_ADMIN".equals(role);
                loadForecasts();
            }
            @Override public void onError(String message) { deny(); }
        });
    }

    private void loadForecasts() {
        binding.progressBar.setVisibility(View.VISIBLE);
        firestore.fetchManageableForecasts(isSuperAdmin, new FirestoreRepository.Callback<List<CloudModels.ManualForecast>>() {
            @Override
            public void onSuccess(List<CloudModels.ManualForecast> list) {
                binding.progressBar.setVisibility(View.GONE);
                List<WeatherAdapters.SimpleCardItem> items = new ArrayList<>();
                if (list != null) {
                    for (CloudModels.ManualForecast f : list) {
                        String nextStatus = "PUBLISHED".equals(f.status) ? "ARCHIVED" : "PUBLISHED";
                        String primaryLabel = "PUBLISHED".equals(f.status) ? "Archive" : "Publish";
                        items.add(new WeatherAdapters.SimpleCardItem(
                                f.title,
                                f.targetLocation + " • " + f.forecastDate + " • " + f.weatherCondition,
                                f.status,
                                "By " + f.authorName + (f.overrideAutomated ? " • OVERRIDE ACTIVE" : ""),
                                primaryLabel, "Delete",
                                () -> {
                                    Intent i = new Intent(ForecastManagementActivity.this, AdminForecastEditorActivity.class);
                                    i.putExtra("forecast", f);
                                    startActivity(i);
                                },
                                () -> firestore.updateForecastStatus(f.id, nextStatus, new FirestoreRepository.Callback<Void>() {
                                    @Override public void onSuccess(Void v) { loadForecasts(); }
                                    @Override public void onError(String m) { Toast.makeText(ForecastManagementActivity.this, m, Toast.LENGTH_LONG).show(); }
                                }),
                                () -> firestore.deleteForecast(f.id, new FirestoreRepository.Callback<Void>() {
                                    @Override public void onSuccess(Void v) { loadForecasts(); }
                                    @Override public void onError(String m) { Toast.makeText(ForecastManagementActivity.this, m, Toast.LENGTH_LONG).show(); }
                                })
                        ));
                    }
                }
                binding.tvEmpty.setVisibility(items.isEmpty() ? View.VISIBLE : View.GONE);
                binding.tvEmpty.setText("No manual forecasts created yet. Tap New Forecast to publish an official WeatherBird bulletin.");
                adapter.submit(items);
            }

            @Override
            public void onError(String message) {
                binding.progressBar.setVisibility(View.GONE);
                Toast.makeText(ForecastManagementActivity.this, message, Toast.LENGTH_LONG).show();
            }
        });
    }

    private void deny() {
        Toast.makeText(this, R.string.access_denied, Toast.LENGTH_LONG).show();
        finish();
    }
}
