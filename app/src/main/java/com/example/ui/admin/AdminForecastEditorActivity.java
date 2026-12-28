package com.example.ui.admin;

import android.content.Intent;
import android.os.Bundle;
import android.widget.ArrayAdapter;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import com.example.R;
import com.example.data.firebase.FirestoreRepository;
import com.example.data.model.CloudModels;
import com.example.data.repository.WeatherRepository;
import com.example.databinding.ActivityAdminForecastEditorBinding;
import com.example.ui.common.UiInsetsHelper;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Manual Meteorologist Forecast Editor allowing authorized staff to draft, preview,
 * or publish custom weather bulletins with optional automated-forecast override.
 */
public class AdminForecastEditorActivity extends AppCompatActivity {

    private static final String[] SCOPES = {"BANGLADESH", "DIVISION", "DISTRICT", "UPAZILA", "GLOBAL", "CUSTOM"};

    private ActivityAdminForecastEditorBinding binding;
    private FirestoreRepository firestore;
    private CloudModels.ManualForecast editingForecast;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityAdminForecastEditorBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        UiInsetsHelper.enableAndApplyInsets(this, binding.rootLayout);

        binding.toolbar.setNavigationOnClickListener(v -> finish());
        firestore = WeatherRepository.getInstance(this).getFirestore();

        if (!firestore.isSignedIn()) {
            deny();
            return;
        }
        firestore.fetchUserRole(new FirestoreRepository.Callback<String>() {
            @Override
            public void onSuccess(String role) {
                if (!com.example.ui.common.RolePermissionManager.hasPermission(
                        AdminForecastEditorActivity.this, role,
                        com.example.ui.common.RolePermissionManager.PERM_MANAGE_FORECASTS)) deny();
            }
            @Override public void onError(String message) { deny(); }
        });

        binding.spinnerMfScope.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, SCOPES));
        binding.etMfDate.setText(new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date()));

        editingForecast = (CloudModels.ManualForecast) getIntent().getSerializableExtra("forecast");
        if (editingForecast != null) {
            populateExisting(editingForecast);
        }

        binding.btnMfPreview.setOnClickListener(v -> {
            CloudModels.ManualForecast f = buildFromForm("PREVIEW");
            if (f == null) return;
            Intent i = new Intent(this, ForecastPreviewActivity.class);
            i.putExtra("forecast", f);
            startActivity(i);
        });

        binding.btnMfSaveDraft.setOnClickListener(v -> submit("DRAFT"));
        binding.btnMfPublish.setOnClickListener(v -> submit("PUBLISHED"));
    }

    private void populateExisting(CloudModels.ManualForecast f) {
        binding.etMfTitle.setText(f.title);
        binding.etMfDesc.setText(f.description);
        binding.etMfLocation.setText(f.targetLocation);
        binding.etMfDate.setText(f.forecastDate);
        binding.etMfMinTemp.setText(String.valueOf(f.minTemp));
        binding.etMfMaxTemp.setText(String.valueOf(f.maxTemp));
        binding.etMfCondition.setText(f.weatherCondition);
        binding.etMfRainProb.setText(String.valueOf(f.rainProbability));
        binding.etMfRainMm.setText(String.valueOf(f.rainfallEstimateMm));
        binding.etMfWind.setText(String.valueOf(f.windSpeedKmh));
        binding.etMfStormProb.setText(String.valueOf(f.thunderstormProbability));
        binding.etMfHazards.setText(f.hazardsSummary);
        binding.swMfOverride.setChecked(f.overrideAutomated);
        binding.etMfOverrideReason.setText(f.overrideReason);
        for (int i = 0; i < SCOPES.length; i++) {
            if (SCOPES[i].equalsIgnoreCase(f.scopeType)) {
                binding.spinnerMfScope.setSelection(i);
                break;
            }
        }
    }

    private CloudModels.ManualForecast buildFromForm(String status) {
        String title = textOf(binding.etMfTitle);
        String desc = textOf(binding.etMfDesc);
        String loc = textOf(binding.etMfLocation);
        String date = textOf(binding.etMfDate);
        String cond = textOf(binding.etMfCondition);

        if (title.isEmpty() || desc.isEmpty() || loc.isEmpty()) {
            Toast.makeText(this, "Title, description, and target location are required.", Toast.LENGTH_SHORT).show();
            return null;
        }
        boolean override = binding.swMfOverride.isChecked();
        String overrideReason = textOf(binding.etMfOverrideReason);
        if (override && overrideReason.isEmpty()) {
            binding.etMfOverrideReason.setError("Provide meteorological rationale when overriding automated forecasts");
            return null;
        }

        CloudModels.ManualForecast f = editingForecast != null ? editingForecast : new CloudModels.ManualForecast();
        f.title = title;
        f.description = desc;
        f.scopeType = SCOPES[binding.spinnerMfScope.getSelectedItemPosition()];
        f.targetLocation = loc;
        f.forecastDate = date.isEmpty() ? new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date()) : date;
        f.minTemp = parseDouble(textOf(binding.etMfMinTemp), 22.0);
        f.maxTemp = parseDouble(textOf(binding.etMfMaxTemp), 33.0);
        f.weatherCondition = cond.isEmpty() ? "Partly Cloudy" : cond;
        f.rainProbability = parseInt(textOf(binding.etMfRainProb), 0);
        f.rainfallEstimateMm = parseDouble(textOf(binding.etMfRainMm), 0.0);
        f.windSpeedKmh = parseDouble(textOf(binding.etMfWind), 12.0);
        f.thunderstormProbability = parseInt(textOf(binding.etMfStormProb), 0);
        f.hazardsSummary = textOf(binding.etMfHazards);
        f.overrideAutomated = override;
        f.overrideReason = overrideReason;
        f.status = status;
        return f;
    }

    private void submit(String status) {
        CloudModels.ManualForecast f = buildFromForm(status);
        if (f == null) return;
        binding.btnMfPublish.setEnabled(false);
        binding.btnMfSaveDraft.setEnabled(false);

        firestore.publishOrSaveManualForecast(f, new FirestoreRepository.Callback<String>() {
            @Override
            public void onSuccess(String docId) {
                Toast.makeText(AdminForecastEditorActivity.this,
                        "PUBLISHED".equals(status) ? "Forecast published!" : "Draft saved!", Toast.LENGTH_LONG).show();
                finish();
            }

            @Override
            public void onError(String message) {
                binding.btnMfPublish.setEnabled(true);
                binding.btnMfSaveDraft.setEnabled(true);
                Toast.makeText(AdminForecastEditorActivity.this, message, Toast.LENGTH_LONG).show();
            }
        });
    }

    private String textOf(android.widget.EditText et) {
        return et.getText() != null ? et.getText().toString().trim() : "";
    }

    private double parseDouble(String s, double def) {
        try { return Double.parseDouble(s); } catch (Exception e) { return def; }
    }

    private int parseInt(String s, int def) {
        try { return Integer.parseInt(s); } catch (Exception e) { return def; }
    }

    private void deny() {
        Toast.makeText(this, R.string.access_denied, Toast.LENGTH_LONG).show();
        finish();
    }
}
