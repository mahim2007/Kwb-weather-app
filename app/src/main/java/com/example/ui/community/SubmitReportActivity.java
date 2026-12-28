package com.example.ui.community;

import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.PickVisualMediaRequest;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;

import com.bumptech.glide.Glide;
import com.example.data.firebase.FirestoreRepository;
import com.example.data.model.CloudModels;
import com.example.data.prefs.PreferencesManager;
import com.example.data.repository.WeatherRepository;
import com.example.databinding.ActivitySubmitReportBinding;
import com.example.ui.common.UiInsetsHelper;
import com.google.android.material.chip.Chip;

public class SubmitReportActivity extends AppCompatActivity {

    private static final long COOLDOWN_MS = 3 * 60 * 1000L; // 3-minute anti-spam cooldown

    private ActivitySubmitReportBinding binding;
    private FirestoreRepository firestore;
    private PreferencesManager prefs;
    private String selectedEvent = "Rain started";
    private Uri selectedPhotoUri;

    private final ActivityResultLauncher<PickVisualMediaRequest> photoPickerLauncher =
            registerForActivityResult(new ActivityResultContracts.PickVisualMedia(), uri -> {
                if (uri != null) {
                    selectedPhotoUri = uri;
                    binding.imgReportPreview.setVisibility(View.VISIBLE);
                    Glide.with(this).load(uri).centerCrop().into(binding.imgReportPreview);
                }
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivitySubmitReportBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        UiInsetsHelper.enableAndApplyInsets(this, binding.rootLayout);

        firestore = WeatherRepository.getInstance(this).getFirestore();
        prefs = new PreferencesManager(this);

        if (!firestore.isSignedIn()) {
            Toast.makeText(this, "Sign in with Google to submit a report.", Toast.LENGTH_LONG).show();
            finish();
            return;
        }
        firestore.fetchUserRole(new FirestoreRepository.Callback<String>() {
            @Override
            public void onSuccess(String role) {
                if (isFinishing() || isDestroyed()) return;
                if (!com.example.ui.common.RolePermissionManager.hasPermission(
                        SubmitReportActivity.this, role,
                        com.example.ui.common.RolePermissionManager.PERM_SUBMIT_COMMUNITY)) {
                    Toast.makeText(SubmitReportActivity.this, com.example.R.string.perm_denied_feature, Toast.LENGTH_LONG).show();
                    finish();
                }
            }
            @Override public void onError(String message) {}
        });

        binding.toolbar.setNavigationOnClickListener(v -> finish());
        binding.etReportLocation.setText(prefs.getActiveLocationName());

        binding.chipGroupEvents.setOnCheckedStateChangeListener((group, checkedIds) -> {
            if (!checkedIds.isEmpty()) {
                Chip chip = group.findViewById(checkedIds.get(0));
                if (chip != null) selectedEvent = chip.getText().toString();
            }
        });

        binding.btnPickPhoto.setOnClickListener(v ->
                photoPickerLauncher.launch(new PickVisualMediaRequest.Builder()
                        .setMediaType(ActivityResultContracts.PickVisualMedia.ImageOnly.INSTANCE)
                        .build()));

        binding.btnSubmitReport.setOnClickListener(v -> submit());
    }

    private void submit() {
        long elapsed = System.currentTimeMillis() - prefs.getLastCommunityReportTimestamp();
        if (elapsed < COOLDOWN_MS) {
            long waitSec = (COOLDOWN_MS - elapsed) / 1000L;
            Toast.makeText(this, "Anti-spam protection: please wait " + waitSec + "s before submitting another report.", Toast.LENGTH_LONG).show();
            return;
        }

        String location = binding.etReportLocation.getText() != null ? binding.etReportLocation.getText().toString().trim() : "";
        if (location.isEmpty()) {
            binding.etReportLocation.setError("Location is required");
            return;
        }

        String desc = binding.etReportDesc.getText() != null ? binding.etReportDesc.getText().toString().trim() : "";
        String tempStr = binding.etReportTemp.getText() != null ? binding.etReportTemp.getText().toString().trim() : "";

        CloudModels.CommunityReport report = new CloudModels.CommunityReport();
        report.eventType = selectedEvent;
        report.locationName = location;
        report.latitude = prefs.getActiveLat();
        report.longitude = prefs.getActiveLon();
        report.description = desc;
        if (!tempStr.isEmpty()) {
            try {
                report.temperatureC = Double.parseDouble(tempStr);
            } catch (NumberFormatException ignored) {}
        }
        if (selectedPhotoUri != null) {
            report.photoUrl = selectedPhotoUri.toString();
        }

        binding.btnSubmitReport.setEnabled(false);
        firestore.submitCommunityReport(report, new FirestoreRepository.Callback<String>() {
            @Override
            public void onSuccess(String docId) {
                prefs.setLastCommunityReportTimestamp(System.currentTimeMillis());
                Toast.makeText(SubmitReportActivity.this,
                        "Report submitted for WeatherBird moderation!", Toast.LENGTH_LONG).show();
                finish();
            }

            @Override
            public void onError(String message) {
                binding.btnSubmitReport.setEnabled(true);
                Toast.makeText(SubmitReportActivity.this, message, Toast.LENGTH_LONG).show();
            }
        });
    }
}
