package com.example.ui.admin;

import android.content.res.ColorStateList;
import android.os.Bundle;
import android.view.View;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.LinearLayoutManager;

import com.example.R;
import com.example.data.firebase.FirestoreRepository;
import com.example.data.model.CloudModels;
import com.example.data.repository.WeatherRepository;
import com.example.databinding.ActivityListToolbarBinding;
import com.example.ui.common.UiInsetsHelper;
import com.example.ui.common.WeatherAdapters;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Allows Meteorologists and Admins to verify or reject submitted WeatherBird community reports,
 * and allows Super Admins to delete individual reports or clear moderation history.
 */
public class CommunityModerationActivity extends AppCompatActivity {

    private ActivityListToolbarBinding binding;
    private FirestoreRepository firestore;
    private WeatherAdapters.SimpleCardAdapter adapter;
    private boolean isSuperAdmin = false;
    private boolean isBn = true;
    private final List<String> currentReportIds = new ArrayList<>();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityListToolbarBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        UiInsetsHelper.enableAndApplyInsets(this, binding.rootLayout);

        firestore = WeatherRepository.getInstance(this).getFirestore();
        isBn = new com.example.data.prefs.PreferencesManager(this).isBengali();

        binding.toolbar.setTitle(R.string.admin_moderation);
        binding.toolbar.setNavigationOnClickListener(v -> finish());

        adapter = new WeatherAdapters.SimpleCardAdapter();
        binding.recyclerView.setLayoutManager(new LinearLayoutManager(this));
        binding.recyclerView.setAdapter(adapter);

        int dangerBg = ContextCompat.getColor(this, R.color.severity_emergency_bg);
        int dangerText = ContextCompat.getColor(this, R.color.severity_emergency_text);
        binding.btnTopAction.setBackgroundTintList(ColorStateList.valueOf(dangerBg));
        binding.btnTopAction.setTextColor(dangerText);
        binding.btnTopAction.setOnClickListener(v -> confirmClearAllReports());

        if (!firestore.isSignedIn()) { deny(); return; }
        firestore.fetchUserRole(new FirestoreRepository.Callback<String>() {
            @Override
            public void onSuccess(String role) {
                if (isFinishing() || isDestroyed()) return;
                if (!com.example.ui.common.RolePermissionManager.hasPermission(
                        CommunityModerationActivity.this, role,
                        com.example.ui.common.RolePermissionManager.PERM_MODERATE_COMMUNITY)) { deny(); return; }
                isSuperAdmin = "SUPER_ADMIN".equals(role);
                loadQueue();
            }
            @Override public void onError(String message) {
                if (!isFinishing() && !isDestroyed()) deny();
            }
        });
    }

    private void loadQueue() {
        binding.progressBar.setVisibility(View.VISIBLE);
        firestore.fetchCommunityReports(isSuperAdmin, new FirestoreRepository.Callback<List<CloudModels.CommunityReport>>() {
            @Override
            public void onSuccess(List<CloudModels.CommunityReport> list) {
                if (isFinishing() || isDestroyed()) return;
                binding.progressBar.setVisibility(View.GONE);
                SimpleDateFormat fmt = new SimpleDateFormat("dd MMM, hh:mm a", Locale.US);
                List<WeatherAdapters.SimpleCardItem> items = new ArrayList<>();
                currentReportIds.clear();
                if (list != null) {
                    for (CloudModels.CommunityReport r : list) {
                        if (r.id != null && !r.id.trim().isEmpty()) {
                            currentReportIds.add(r.id);
                        }
                        String desc = r.description != null && !r.description.trim().isEmpty()
                                ? " — " + r.description.trim() : "";
                        String sub = (r.locationName != null ? r.locationName : "") + desc;
                        String timePart = r.createdAt != null ? " • " + fmt.format(r.createdAt.toDate()) : "";
                        String footer = (isBn ? "পর্যবেক্ষক: " : "Observer: ") + r.authorName
                                + " • " + (isBn ? "নিশ্চিত: " : "Confirm: ") + r.confirmCount
                                + " • " + (isBn ? "ভিন্নমত: " : "Dispute: ") + r.disputeCount
                                + timePart;
                        String verifyLabel = isBn ? "অনুমোদন" : "Verify";
                        String rejectLabel = isBn ? "বাতিল" : "Reject";
                        String deleteLabel = isSuperAdmin ? (isBn ? "মুছুন" : "Delete") : null;
                        Runnable onDelete = isSuperAdmin ? () -> confirmDeleteSingle(r) : null;
                        items.add(new WeatherAdapters.SimpleCardItem(
                                r.eventType, sub, r.status, footer,
                                verifyLabel, rejectLabel, deleteLabel,
                                null,
                                () -> moderate(r.id, "VERIFIED"),
                                () -> moderate(r.id, "REJECTED"),
                                onDelete
                        ));
                    }
                }
                if (isSuperAdmin && !currentReportIds.isEmpty()) {
                    binding.btnTopAction.setVisibility(View.VISIBLE);
                    binding.btnTopAction.setText(isBn
                            ? "সব মডারেশন হিস্ট্রি মুছুন (" + currentReportIds.size() + ")"
                            : "Clear All Moderation History (" + currentReportIds.size() + ")");
                } else {
                    binding.btnTopAction.setVisibility(View.GONE);
                }
                binding.tvEmpty.setVisibility(items.isEmpty() ? View.VISIBLE : View.GONE);
                binding.tvEmpty.setText(isBn
                        ? "বর্তমানে পর্যালোচনার জন্য কোনো কমিউনিটি রিপোর্ট নেই।"
                        : "No community reports currently awaiting review.");
                adapter.submit(items);
            }

            @Override
            public void onError(String message) {
                if (isFinishing() || isDestroyed()) return;
                binding.progressBar.setVisibility(View.GONE);
                Toast.makeText(CommunityModerationActivity.this, message, Toast.LENGTH_LONG).show();
            }
        });
    }

    private void moderate(String reportId, String status) {
        firestore.moderateReport(reportId, status, new FirestoreRepository.Callback<Void>() {
            @Override
            public void onSuccess(Void data) {
                if (isFinishing() || isDestroyed()) return;
                String msg = isBn
                        ? ("VERIFIED".equals(status) ? "রিপোর্ট অনুমোদিত হয়েছে" : "রিপোর্ট বাতিল করা হয়েছে")
                        : "Report marked " + status;
                Toast.makeText(CommunityModerationActivity.this, msg, Toast.LENGTH_SHORT).show();
                loadQueue();
            }

            @Override
            public void onError(String message) {
                if (isFinishing() || isDestroyed()) return;
                Toast.makeText(CommunityModerationActivity.this, message, Toast.LENGTH_LONG).show();
            }
        });
    }

    private void confirmDeleteSingle(CloudModels.CommunityReport report) {
        if (report == null || report.id == null || report.id.trim().isEmpty()) return;
        new MaterialAlertDialogBuilder(this)
                .setTitle(isBn ? "রিপোর্ট মুছবেন?" : "Delete report?")
                .setMessage(isBn
                        ? "এই কমিউনিটি রিপোর্টটি স্থায়ীভাবে মুছে ফেলা হবে:\n" + report.eventType + " (" + report.locationName + ")"
                        : "This community report will be permanently deleted:\n" + report.eventType + " (" + report.locationName + ")")
                .setNegativeButton(isBn ? "বাতিল" : "Cancel", null)
                .setPositiveButton(isBn ? "মুছুন" : "Delete", (d, w) -> {
                    binding.progressBar.setVisibility(View.VISIBLE);
                    firestore.deleteCommunityReport(report.id, new FirestoreRepository.Callback<Void>() {
                        @Override
                        public void onSuccess(Void data) {
                            if (isFinishing() || isDestroyed()) return;
                            Toast.makeText(CommunityModerationActivity.this,
                                    isBn ? "রিপোর্ট মুছে ফেলা হয়েছে" : "Report deleted",
                                    Toast.LENGTH_SHORT).show();
                            loadQueue();
                        }
                        @Override
                        public void onError(String message) {
                            if (isFinishing() || isDestroyed()) return;
                            binding.progressBar.setVisibility(View.GONE);
                            Toast.makeText(CommunityModerationActivity.this, message, Toast.LENGTH_LONG).show();
                        }
                    });
                })
                .show();
    }

    private void confirmClearAllReports() {
        if (currentReportIds.isEmpty()) return;
        List<String> idsToDelete = new ArrayList<>(currentReportIds);
        new MaterialAlertDialogBuilder(this)
                .setTitle(isBn ? "সব মডারেশন হিস্ট্রি মুছবেন?" : "Clear all moderation history?")
                .setMessage(isBn
                        ? "মোট " + idsToDelete.size() + "টি কমিউনিটি রিপোর্ট স্থায়ীভাবে মুছে ফেলা হবে।"
                        : "All " + idsToDelete.size() + " community reports will be permanently deleted.")
                .setNegativeButton(isBn ? "বাতিল" : "Cancel", null)
                .setPositiveButton(isBn ? "সব মুছুন" : "Delete All", (d, w) -> {
                    binding.progressBar.setVisibility(View.VISIBLE);
                    binding.btnTopAction.setEnabled(false);
                    firestore.deleteAllCommunityReports(idsToDelete, new FirestoreRepository.Callback<Void>() {
                        @Override
                        public void onSuccess(Void data) {
                            if (isFinishing() || isDestroyed()) return;
                            binding.btnTopAction.setEnabled(true);
                            Toast.makeText(CommunityModerationActivity.this,
                                    isBn ? "সব মডারেশন হিস্ট্রি মুছে ফেলা হয়েছে" : "All moderation history cleared",
                                    Toast.LENGTH_SHORT).show();
                            loadQueue();
                        }
                        @Override
                        public void onError(String message) {
                            if (isFinishing() || isDestroyed()) return;
                            binding.btnTopAction.setEnabled(true);
                            binding.progressBar.setVisibility(View.GONE);
                            Toast.makeText(CommunityModerationActivity.this, message, Toast.LENGTH_LONG).show();
                        }
                    });
                })
                .show();
    }

    private void deny() {
        Toast.makeText(this, R.string.access_denied, Toast.LENGTH_LONG).show();
        finish();
    }
}
