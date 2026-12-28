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
 * Displays admin action audit logs (forecast publication, alert issuance,
 * community moderation, and role assignments). Super Admins can remove
 * individual test logs or clear all logs.
 */
public class AuditLogActivity extends AppCompatActivity {

    private ActivityListToolbarBinding binding;
    private FirestoreRepository firestore;
    private WeatherAdapters.SimpleCardAdapter adapter;
    private boolean isSuperAdmin = false;
    private boolean isBn = true;
    private final List<String> currentLogIds = new ArrayList<>();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityListToolbarBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        UiInsetsHelper.enableAndApplyInsets(this, binding.rootLayout);

        firestore = WeatherRepository.getInstance(this).getFirestore();
        isBn = new com.example.data.prefs.PreferencesManager(this).isBengali();

        binding.toolbar.setTitle(R.string.admin_audit_log);
        binding.toolbar.setNavigationOnClickListener(v -> finish());

        binding.cardBanner.setVisibility(View.VISIBLE);
        binding.tvBanner.setText(isBn
                ? "অ্যাডমিন ও মডারেশন কার্যক্রমের অডিট লগ এখানে সংরক্ষিত থাকে।"
                : "Admin and moderation activity logs are recorded here.");

        adapter = new WeatherAdapters.SimpleCardAdapter();
        binding.recyclerView.setLayoutManager(new LinearLayoutManager(this));
        binding.recyclerView.setAdapter(adapter);

        int dangerBg = ContextCompat.getColor(this, R.color.severity_emergency_bg);
        int dangerText = ContextCompat.getColor(this, R.color.severity_emergency_text);
        binding.btnTopAction.setBackgroundTintList(ColorStateList.valueOf(dangerBg));
        binding.btnTopAction.setTextColor(dangerText);
        binding.btnTopAction.setOnClickListener(v -> confirmClearAllLogs());

        if (!firestore.isSignedIn()) { deny(); return; }
        firestore.fetchUserRole(new FirestoreRepository.Callback<String>() {
            @Override
            public void onSuccess(String role) {
                if (isFinishing() || isDestroyed()) return;
                if (!com.example.ui.common.RolePermissionManager.hasPermission(
                        AuditLogActivity.this, role,
                        com.example.ui.common.RolePermissionManager.PERM_VIEW_AUDIT_LOGS)) { deny(); return; }
                isSuperAdmin = "SUPER_ADMIN".equals(role);
                if (isSuperAdmin) {
                    binding.tvBanner.setText(isBn
                            ? "সুপার অ্যাডমিন হিসেবে আপনি যেকোনো অডিট লগ আলাদাভাবে বা একসাথে সবগুলো মুছতে পারবেন।"
                            : "As Super Admin, you can delete individual audit logs or clear all records.");
                } else {
                    binding.tvBanner.setText(isBn
                            ? "এখানে আপনার অ্যাডমিন ও মডারেশন কার্যক্রমের রেকর্ড দেখানো হচ্ছে (শুধু সুপার অ্যাডমিন মুছতে পারবেন)।"
                            : "Showing your activity trail (only Super Admin can remove audit records).");
                }
                loadLogs();
            }
            @Override public void onError(String message) {
                if (!isFinishing() && !isDestroyed()) deny();
            }
        });
    }

    private void loadLogs() {
        binding.progressBar.setVisibility(View.VISIBLE);
        firestore.fetchAuditLogs(isSuperAdmin, new FirestoreRepository.Callback<List<CloudModels.AuditLogEntry>>() {
            @Override
            public void onSuccess(List<CloudModels.AuditLogEntry> logs) {
                if (isFinishing() || isDestroyed()) return;
                binding.progressBar.setVisibility(View.GONE);
                SimpleDateFormat fmt = new SimpleDateFormat("dd MMM yyyy, hh:mm a", Locale.US);
                List<WeatherAdapters.SimpleCardItem> items = new ArrayList<>();
                currentLogIds.clear();
                if (logs != null) {
                    for (CloudModels.AuditLogEntry log : logs) {
                        if (log.id != null && !log.id.trim().isEmpty()) {
                            currentLogIds.add(log.id);
                        }
                        String timeStr = log.createdAt != null
                                ? fmt.format(log.createdAt.toDate())
                                : (isBn ? "এইমাত্র" : "Just now");
                        String deleteLabel = isSuperAdmin ? (isBn ? "মুছুন" : "Delete") : null;
                        Runnable onDelete = isSuperAdmin ? () -> confirmDeleteSingle(log) : null;
                        items.add(new WeatherAdapters.SimpleCardItem(
                                log.action,
                                log.details,
                                log.targetCollection,
                                (isBn ? "অ্যাক্টর: " : "Actor: ") + log.actorEmail + " • " + timeStr,
                                null, null, deleteLabel,
                                null, null, null, onDelete
                        ));
                    }
                }
                if (isSuperAdmin && !currentLogIds.isEmpty()) {
                    binding.btnTopAction.setVisibility(View.VISIBLE);
                    binding.btnTopAction.setText(isBn
                            ? "সব অডিট লগ মুছুন (" + currentLogIds.size() + ")"
                            : "Clear All Audit Logs (" + currentLogIds.size() + ")");
                } else {
                    binding.btnTopAction.setVisibility(View.GONE);
                }
                binding.tvEmpty.setVisibility(items.isEmpty() ? View.VISIBLE : View.GONE);
                binding.tvEmpty.setText(isBn
                        ? "এখনো কোনো অডিট লগ রেকর্ড নেই।"
                        : "No admin audit events recorded yet.");
                adapter.submit(items);
            }

            @Override
            public void onError(String message) {
                if (isFinishing() || isDestroyed()) return;
                binding.progressBar.setVisibility(View.GONE);
                Toast.makeText(AuditLogActivity.this, message, Toast.LENGTH_LONG).show();
            }
        });
    }

    private void confirmDeleteSingle(CloudModels.AuditLogEntry log) {
        if (log == null || log.id == null || log.id.trim().isEmpty()) return;
        new MaterialAlertDialogBuilder(this)
                .setTitle(isBn ? "অডিট লগ মুছবেন?" : "Delete audit log?")
                .setMessage(isBn
                        ? "এই অডিট লগটি স্থায়ীভাবে মুছে ফেলা হবে:\n" + log.action
                        : "This audit log will be permanently deleted:\n" + log.action)
                .setNegativeButton(isBn ? "বাতিল" : "Cancel", null)
                .setPositiveButton(isBn ? "মুছুন" : "Delete", (d, w) -> {
                    binding.progressBar.setVisibility(View.VISIBLE);
                    firestore.deleteAuditLog(log.id, new FirestoreRepository.Callback<Void>() {
                        @Override
                        public void onSuccess(Void data) {
                            if (isFinishing() || isDestroyed()) return;
                            Toast.makeText(AuditLogActivity.this,
                                    isBn ? "অডিট লগ মুছে ফেলা হয়েছে" : "Audit log deleted",
                                    Toast.LENGTH_SHORT).show();
                            loadLogs();
                        }
                        @Override
                        public void onError(String message) {
                            if (isFinishing() || isDestroyed()) return;
                            binding.progressBar.setVisibility(View.GONE);
                            Toast.makeText(AuditLogActivity.this, message, Toast.LENGTH_LONG).show();
                        }
                    });
                })
                .show();
    }

    private void confirmClearAllLogs() {
        if (currentLogIds.isEmpty()) return;
        List<String> idsToDelete = new ArrayList<>(currentLogIds);
        new MaterialAlertDialogBuilder(this)
                .setTitle(isBn ? "সব অডিট লগ মুছবেন?" : "Clear all audit logs?")
                .setMessage(isBn
                        ? "মোট " + idsToDelete.size() + "টি অডিট লগ স্থায়ীভাবে মুছে ফেলা হবে। এটি আর ফিরিয়ে আনা যাবে না।"
                        : "All " + idsToDelete.size() + " audit logs will be permanently deleted. This cannot be undone.")
                .setNegativeButton(isBn ? "বাতিল" : "Cancel", null)
                .setPositiveButton(isBn ? "সব মুছুন" : "Delete All", (d, w) -> {
                    binding.progressBar.setVisibility(View.VISIBLE);
                    binding.btnTopAction.setEnabled(false);
                    firestore.deleteAllAuditLogs(idsToDelete, new FirestoreRepository.Callback<Void>() {
                        @Override
                        public void onSuccess(Void data) {
                            if (isFinishing() || isDestroyed()) return;
                            binding.btnTopAction.setEnabled(true);
                            Toast.makeText(AuditLogActivity.this,
                                    isBn ? "সব অডিট লগ মুছে ফেলা হয়েছে" : "All audit logs cleared",
                                    Toast.LENGTH_SHORT).show();
                            loadLogs();
                        }
                        @Override
                        public void onError(String message) {
                            if (isFinishing() || isDestroyed()) return;
                            binding.btnTopAction.setEnabled(true);
                            binding.progressBar.setVisibility(View.GONE);
                            Toast.makeText(AuditLogActivity.this, message, Toast.LENGTH_LONG).show();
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
