package com.example.ui.community;

import android.os.Bundle;
import android.view.View;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import com.bumptech.glide.Glide;
import com.example.data.firebase.FirestoreRepository;
import com.example.data.model.CloudModels;
import com.example.data.repository.WeatherRepository;
import com.example.databinding.ActivityReportDetailBinding;
import com.example.ui.common.UiInsetsHelper;

import java.util.Locale;

public class ReportDetailActivity extends AppCompatActivity {

    private ActivityReportDetailBinding binding;
    private FirestoreRepository firestore;
    private CloudModels.CommunityReport report;
    private boolean hasVoted = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityReportDetailBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        UiInsetsHelper.enableAndApplyInsets(this, binding.rootLayout);

        binding.toolbar.setNavigationOnClickListener(v -> finish());
        firestore = WeatherRepository.getInstance(this).getFirestore();

        report = (CloudModels.CommunityReport) getIntent().getSerializableExtra("report");
        if (report == null) {
            finish();
            return;
        }

        render();

        binding.btnRdConfirm.setOnClickListener(v -> castVote(true));
        binding.btnRdDispute.setOnClickListener(v -> castVote(false));
    }

    private void render() {
        binding.tvRdStatus.setText(report.status);
        binding.tvRdEvent.setText(report.eventType);
        String meta = report.locationName + " (" + String.format(Locale.US, "%.3f°N, %.3f°E", report.latitude, report.longitude) + ")"
                + "\nObserver: " + report.authorName
                + (report.temperatureC != null ? " • Observed Temp: " + String.format(Locale.US, "%.1f°C", report.temperatureC) : "");
        binding.tvRdMeta.setText(meta);

        binding.tvRdDesc.setText(report.description != null && !report.description.isEmpty()
                ? report.description : "No additional notes provided by observer.");
        binding.tvRdVotes.setText("Confirmed by " + report.confirmCount + " • Disputed by " + report.disputeCount);

        if (report.photoUrl != null && !report.photoUrl.trim().isEmpty()) {
            binding.imgRdPhoto.setVisibility(View.VISIBLE);
            Glide.with(this).load(report.photoUrl).centerCrop().into(binding.imgRdPhoto);
        } else {
            binding.imgRdPhoto.setVisibility(View.GONE);
        }
    }

    private void castVote(boolean confirm) {
        if (!firestore.isSignedIn()) {
            Toast.makeText(this, "Sign in with Google to vote.", Toast.LENGTH_SHORT).show();
            return;
        }
        if (hasVoted) {
            Toast.makeText(this, "Your vote was already recorded for this session.", Toast.LENGTH_SHORT).show();
            return;
        }
        int newConfirm = confirm ? report.confirmCount + 1 : report.confirmCount;
        int newDispute = confirm ? report.disputeCount : report.disputeCount + 1;

        binding.btnRdConfirm.setEnabled(false);
        binding.btnRdDispute.setEnabled(false);

        firestore.voteOnReport(report.id, newConfirm, newDispute, new FirestoreRepository.Callback<Void>() {
            @Override
            public void onSuccess(Void data) {
                hasVoted = true;
                report.confirmCount = newConfirm;
                report.disputeCount = newDispute;
                render();
                Toast.makeText(ReportDetailActivity.this, confirm ? "Observation confirmed!" : "Observation disputed.", Toast.LENGTH_SHORT).show();
            }

            @Override
            public void onError(String message) {
                binding.btnRdConfirm.setEnabled(true);
                binding.btnRdDispute.setEnabled(true);
                Toast.makeText(ReportDetailActivity.this, message, Toast.LENGTH_LONG).show();
            }
        });
    }
}
