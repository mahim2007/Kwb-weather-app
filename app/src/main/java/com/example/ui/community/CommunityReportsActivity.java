package com.example.ui.community;

import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.LinearLayoutManager;

import com.example.R;
import com.example.data.firebase.FirestoreRepository;
import com.example.data.firebase.GoogleAuthHelper;
import com.example.data.model.CloudModels;
import com.example.data.repository.WeatherRepository;
import com.example.databinding.ActivityListToolbarBinding;
import com.example.ui.common.UiInsetsHelper;
import com.example.ui.common.WeatherAdapters;
import com.google.firebase.auth.FirebaseUser;

import java.util.ArrayList;
import java.util.List;

public class CommunityReportsActivity extends AppCompatActivity {

    private ActivityListToolbarBinding binding;
    private FirestoreRepository firestore;
    private WeatherAdapters.SimpleCardAdapter adapter;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityListToolbarBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        UiInsetsHelper.enableAndApplyInsets(this, binding.rootLayout);

        firestore = WeatherRepository.getInstance(this).getFirestore();
        binding.toolbar.setTitle(R.string.community_title);
        binding.toolbar.setNavigationOnClickListener(v -> finish());

        adapter = new WeatherAdapters.SimpleCardAdapter();
        binding.recyclerView.setLayoutManager(new LinearLayoutManager(this));
        binding.recyclerView.setAdapter(adapter);

        binding.fabAction.setVisibility(View.VISIBLE);
        binding.fabAction.setText(R.string.btn_submit_report);
        binding.fabAction.setOnClickListener(v -> {
            if (!firestore.isSignedIn()) {
                triggerGoogleSignIn();
                return;
            }
            startActivity(new Intent(this, SubmitReportActivity.class));
        });

        binding.btnTopAction.setText(R.string.sign_in_google);
        binding.btnTopAction.setOnClickListener(v -> triggerGoogleSignIn());
    }

    @Override
    protected void onResume() {
        super.onResume();
        loadReports();
    }

    private void triggerGoogleSignIn() {
        GoogleAuthHelper.signInInteractive(this, new GoogleAuthHelper.AuthCallback() {
            @Override
            public void onSuccess(FirebaseUser user) {
                Toast.makeText(CommunityReportsActivity.this, "Signed in as " + user.getDisplayName(), Toast.LENGTH_SHORT).show();
                loadReports();
            }
            @Override public void onCancelled() {}
            @Override public void onError(String message) {
                Toast.makeText(CommunityReportsActivity.this, message, Toast.LENGTH_LONG).show();
            }
        });
    }

    private void loadReports() {
        if (!firestore.isSignedIn()) {
            binding.cardBanner.setVisibility(View.VISIBLE);
            binding.tvBanner.setText(R.string.sign_in_required_community);
            binding.btnTopAction.setVisibility(View.VISIBLE);
            binding.tvEmpty.setVisibility(View.VISIBLE);
            binding.tvEmpty.setText("Sign in with Google to view verified community weather reports and submit your own observations.");
            adapter.submit(new ArrayList<>());
            return;
        }

        binding.cardBanner.setVisibility(View.GONE);
        binding.btnTopAction.setVisibility(View.GONE);
        binding.progressBar.setVisibility(View.VISIBLE);

        firestore.fetchCommunityReports(false, new FirestoreRepository.Callback<List<CloudModels.CommunityReport>>() {
            @Override
            public void onSuccess(List<CloudModels.CommunityReport> verified) {
                firestore.fetchMyCommunityReports(new FirestoreRepository.Callback<List<CloudModels.CommunityReport>>() {
                    @Override
                    public void onSuccess(List<CloudModels.CommunityReport> mine) {
                        binding.progressBar.setVisibility(View.GONE);
                        List<CloudModels.CommunityReport> combined = new ArrayList<>();
                        if (verified != null) combined.addAll(verified);
                        if (mine != null) {
                            for (CloudModels.CommunityReport m : mine) {
                                boolean exists = false;
                                for (CloudModels.CommunityReport v : combined) {
                                    if (v.id != null && v.id.equals(m.id)) { exists = true; break; }
                                }
                                if (!exists) combined.add(m);
                            }
                        }
                        renderReports(combined);
                    }

                    @Override
                    public void onError(String message) {
                        binding.progressBar.setVisibility(View.GONE);
                        renderReports(verified != null ? verified : new ArrayList<>());
                    }
                });
            }

            @Override
            public void onError(String message) {
                binding.progressBar.setVisibility(View.GONE);
                Toast.makeText(CommunityReportsActivity.this, message, Toast.LENGTH_LONG).show();
            }
        });
    }

    private void renderReports(List<CloudModels.CommunityReport> reports) {
        List<WeatherAdapters.SimpleCardItem> items = new ArrayList<>();
        for (CloudModels.CommunityReport r : reports) {
            String sub = r.locationName + (r.description != null && !r.description.isEmpty() ? " — " + r.description : "");
            String footer = "By " + r.authorName + " • Confirm: " + r.confirmCount + " • Dispute: " + r.disputeCount;
            items.add(new WeatherAdapters.SimpleCardItem(
                    r.eventType, sub, r.status, footer,
                    "Details / Vote", null,
                    () -> openDetail(r),
                    () -> openDetail(r),
                    null
            ));
        }
        binding.tvEmpty.setVisibility(items.isEmpty() ? View.VISIBLE : View.GONE);
        binding.tvEmpty.setText("No active verified community reports yet. Be the first WeatherBird observer to report live sky conditions!");
        adapter.submit(items);
    }

    private void openDetail(CloudModels.CommunityReport report) {
        Intent i = new Intent(this, ReportDetailActivity.class);
        i.putExtra("report", report);
        startActivity(i);
    }
}
