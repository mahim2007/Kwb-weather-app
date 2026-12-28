package com.example.ui.admin;

import android.os.Bundle;
import android.widget.ArrayAdapter;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.LinearLayoutManager;

import com.example.R;
import com.example.data.firebase.FirestoreRepository;
import com.example.data.model.CloudModels;
import com.example.data.prefs.PreferencesManager;
import com.example.data.repository.WeatherRepository;
import com.example.databinding.ActivityAdminAlertManagerBinding;
import com.example.ui.common.UiInsetsHelper;
import com.example.ui.common.WeatherAdapters;

import java.util.ArrayList;
import java.util.List;

/**
 * Allows authorized Meteorologists & Admins to issue official severe weather alerts
 * and expire active bulletins.
 */
public class AlertManagementActivity extends AppCompatActivity {

    private static final String[] SEVERITIES = {"ADVISORY", "WARNING", "EMERGENCY", "INFORMATIONAL"};

    private ActivityAdminAlertManagerBinding binding;
    private FirestoreRepository firestore;
    private PreferencesManager prefs;
    private WeatherAdapters.SimpleCardAdapter adapter;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityAdminAlertManagerBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        UiInsetsHelper.enableAndApplyInsets(this, binding.rootLayout);

        binding.toolbar.setNavigationOnClickListener(v -> finish());
        firestore = WeatherRepository.getInstance(this).getFirestore();
        prefs = new PreferencesManager(this);

        binding.spinnerAlSeverity.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, SEVERITIES));
        adapter = new WeatherAdapters.SimpleCardAdapter();
        binding.rvAdminAlerts.setLayoutManager(new LinearLayoutManager(this));
        binding.rvAdminAlerts.setAdapter(adapter);
        binding.btnIssueAlert.setOnClickListener(v -> issueAlert());

        if (!firestore.isSignedIn()) { deny(); return; }
        firestore.fetchUserRole(new FirestoreRepository.Callback<String>() {
            @Override
            public void onSuccess(String role) {
                if (isFinishing() || isDestroyed()) return;
                if (!com.example.ui.common.RolePermissionManager.hasPermission(
                        AlertManagementActivity.this, role,
                        com.example.ui.common.RolePermissionManager.PERM_MANAGE_ALERTS)) deny();
                else loadActiveAlerts();
            }
            @Override
            public void onError(String message) {
                if (!isFinishing() && !isDestroyed()) deny();
            }
        });
    }

    private void issueAlert() {
        String title = binding.etAlTitle.getText() != null ? binding.etAlTitle.getText().toString().trim() : "";
        String loc = binding.etAlLocation.getText() != null ? binding.etAlLocation.getText().toString().trim() : "";
        String desc = binding.etAlDesc.getText() != null ? binding.etAlDesc.getText().toString().trim() : "";
        String actions = binding.etAlActions.getText() != null ? binding.etAlActions.getText().toString().trim() : "";

        if (title.isEmpty() || loc.isEmpty() || desc.isEmpty()) {
            Toast.makeText(this, "Title, target region, and description are required.", Toast.LENGTH_SHORT).show();
            return;
        }

        CloudModels.WeatherAlertItem alert = new CloudModels.WeatherAlertItem();
        alert.title = title;
        alert.alertType = "Official Bulletin";
        int selectedPos = binding.spinnerAlSeverity.getSelectedItemPosition();
        alert.severity = (selectedPos >= 0 && selectedPos < SEVERITIES.length) ? SEVERITIES[selectedPos] : SEVERITIES[0];
        alert.location = loc;
        alert.latitude = prefs.getActiveLat();
        alert.longitude = prefs.getActiveLon();
        alert.description = desc;
        alert.expectedImpact = "Potential severe weather disruption in " + loc;
        alert.recommendedActions = actions.isEmpty() ? "Stay indoors and monitor WeatherBird updates." : actions;
        alert.source = "Kaktarua WeatherBird Desk";
        alert.expiresAtText = "Valid 24 hours";

        binding.btnIssueAlert.setEnabled(false);
        firestore.issueOfficialAlert(alert, new FirestoreRepository.Callback<String>() {
            @Override
            public void onSuccess(String docId) {
                if (isFinishing() || isDestroyed()) return;
                binding.btnIssueAlert.setEnabled(true);
                binding.etAlTitle.setText("");
                binding.etAlDesc.setText("");
                binding.etAlActions.setText("");
                Toast.makeText(AlertManagementActivity.this, "Official alert published!", Toast.LENGTH_LONG).show();
                loadActiveAlerts();
            }

            @Override
            public void onError(String message) {
                if (isFinishing() || isDestroyed()) return;
                binding.btnIssueAlert.setEnabled(true);
                Toast.makeText(AlertManagementActivity.this, message, Toast.LENGTH_LONG).show();
            }
        });
    }

    private void loadActiveAlerts() {
        firestore.invalidatePublicCaches();
        firestore.fetchActiveAlerts(new FirestoreRepository.Callback<List<CloudModels.WeatherAlertItem>>() {
            @Override
            public void onSuccess(List<CloudModels.WeatherAlertItem> list) {
                if (isFinishing() || isDestroyed() || adapter == null) return;
                List<WeatherAdapters.SimpleCardItem> items = new ArrayList<>();
                if (list != null) {
                    for (CloudModels.WeatherAlertItem a : list) {
                        if (a == null) continue;
                        String title = a.title != null ? a.title : "";
                        String desc = a.description != null ? a.description : "";
                        String sev = a.severity != null ? a.severity : "ADVISORY";
                        String loc = a.location != null ? a.location : "Bangladesh";
                        String pub = a.publishedBy != null ? a.publishedBy : "WeatherBird";
                        items.add(new WeatherAdapters.SimpleCardItem(
                                title, desc, sev, loc + " • By " + pub,
                                "Expire Alert", null,
                                null,
                                () -> firestore.expireAlert(a.id, new FirestoreRepository.Callback<Void>() {
                                    @Override public void onSuccess(Void v) { loadActiveAlerts(); }
                                    @Override public void onError(String m) { Toast.makeText(AlertManagementActivity.this, m, Toast.LENGTH_LONG).show(); }
                                }),
                                null
                        ));
                    }
                }
                adapter.submit(items);
            }
            @Override
            public void onError(String message) {
                if (!isFinishing() && !isDestroyed() && message != null) {
                    Toast.makeText(AlertManagementActivity.this, message, Toast.LENGTH_SHORT).show();
                }
            }
        });
    }

    private void deny() {
        Toast.makeText(this, R.string.access_denied, Toast.LENGTH_LONG).show();
        finish();
    }
}
