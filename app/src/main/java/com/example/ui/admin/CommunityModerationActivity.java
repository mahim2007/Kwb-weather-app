package com.example.ui.admin;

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
 * Allows Meteorologists and Admins to verify or reject submitted WeatherBird community reports.
 */
public class CommunityModerationActivity extends AppCompatActivity {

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

        binding.toolbar.setTitle(R.string.admin_moderation);
        binding.toolbar.setNavigationOnClickListener(v -> finish());
        firestore = WeatherRepository.getInstance(this).getFirestore();

        adapter = new WeatherAdapters.SimpleCardAdapter();
        binding.recyclerView.setLayoutManager(new LinearLayoutManager(this));
        binding.recyclerView.setAdapter(adapter);

        if (!firestore.isSignedIn()) { deny(); return; }
        firestore.fetchUserRole(new FirestoreRepository.Callback<String>() {
            @Override
            public void onSuccess(String role) {
                if (!FirestoreRepository.canAccessAdminPanel(role)) { deny(); return; }
                isSuperAdmin = "SUPER_ADMIN".equals(role);
                loadQueue();
            }
            @Override public void onError(String message) { deny(); }
        });
    }

    private void loadQueue() {
        binding.progressBar.setVisibility(View.VISIBLE);
        firestore.fetchCommunityReports(isSuperAdmin, new FirestoreRepository.Callback<List<CloudModels.CommunityReport>>() {
            @Override
            public void onSuccess(List<CloudModels.CommunityReport> list) {
                binding.progressBar.setVisibility(View.GONE);
                List<WeatherAdapters.SimpleCardItem> items = new ArrayList<>();
                if (list != null) {
                    for (CloudModels.CommunityReport r : list) {
                        String sub = r.locationName + " — " + (r.description != null ? r.description : "");
                        String footer = "Observer: " + r.authorName + " • Confirm: " + r.confirmCount + " • Dispute: " + r.disputeCount;
                        items.add(new WeatherAdapters.SimpleCardItem(
                                r.eventType, sub, r.status, footer,
                                "Verify", "Reject",
                                null,
                                () -> moderate(r.id, "VERIFIED"),
                                () -> moderate(r.id, "REJECTED")
                        ));
                    }
                }
                binding.tvEmpty.setVisibility(items.isEmpty() ? View.VISIBLE : View.GONE);
                binding.tvEmpty.setText("No community reports currently awaiting review.");
                adapter.submit(items);
            }

            @Override
            public void onError(String message) {
                binding.progressBar.setVisibility(View.GONE);
                Toast.makeText(CommunityModerationActivity.this, message, Toast.LENGTH_LONG).show();
            }
        });
    }

    private void moderate(String reportId, String status) {
        firestore.moderateReport(reportId, status, new FirestoreRepository.Callback<Void>() {
            @Override
            public void onSuccess(Void data) {
                Toast.makeText(CommunityModerationActivity.this, "Report marked " + status, Toast.LENGTH_SHORT).show();
                loadQueue();
            }

            @Override
            public void onError(String message) {
                Toast.makeText(CommunityModerationActivity.this, message, Toast.LENGTH_LONG).show();
            }
        });
    }

    private void deny() {
        Toast.makeText(this, R.string.access_denied, Toast.LENGTH_LONG).show();
        finish();
    }
}
