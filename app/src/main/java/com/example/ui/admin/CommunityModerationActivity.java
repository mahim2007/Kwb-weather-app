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
    private final List<String> currentChatReportIds = new ArrayList<>();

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
        final List<CloudModels.LiveChatReport>[] chatHolder = new List[]{null};
        final List<CloudModels.CommunityReport>[] weatherHolder = new List[]{null};
        final boolean[] chatDone = {false};
        final boolean[] weatherDone = {false};

        Runnable renderIfReady = () -> {
            if (!chatDone[0] || !weatherDone[0] || isFinishing() || isDestroyed()) return;
            binding.progressBar.setVisibility(View.GONE);
            SimpleDateFormat fmt = new SimpleDateFormat("dd MMM, hh:mm a", Locale.US);
            List<WeatherAdapters.SimpleCardItem> items = new ArrayList<>();
            currentReportIds.clear();
            currentChatReportIds.clear();

            // 1. Live Community Chat Reports (shown prominently at top)
            if (chatHolder[0] != null) {
                for (CloudModels.LiveChatReport cr : chatHolder[0]) {
                    if (cr == null) continue;
                    if (cr.id != null && !cr.id.trim().isEmpty()) {
                        currentChatReportIds.add(cr.id);
                    }
                    String title = (isBn ? "🚩 চ্যাট রিপোর্ট • " : "🚩 Chat Report • ")
                            + (cr.senderName != null && !cr.senderName.isEmpty() ? cr.senderName : "Member");
                    String msgBody = (cr.messageText != null && !cr.messageText.trim().isEmpty())
                            ? "\"" + cr.messageText.trim() + "\""
                            : "";
                    if (cr.hasImage) {
                        msgBody = msgBody.isEmpty()
                                ? (isBn ? "[📷 ছবি সংযুক্ত]" : "[📷 Photo attached]")
                                : (msgBody + " " + (isBn ? "[📷 ছবি]" : "[📷 Photo]"));
                    }
                    String reasonPart = (isBn ? "কারণ: " : "Reason: ") + (cr.reason != null ? cr.reason : "");
                    String sub = reasonPart + (msgBody.isEmpty() ? "" : ("\n" + msgBody));
                    String timePart = cr.createdAt != null ? " • " + fmt.format(cr.createdAt.toDate()) : "";
                    String reporterLabel = (cr.reporterName != null && !cr.reporterName.isEmpty())
                            ? cr.reporterName : "User";
                    String footer = (isBn ? "রিপোর্টকারী: " : "Reported by: ") + reporterLabel + timePart;

                    boolean isPending = "PENDING".equalsIgnoreCase(cr.status);
                    String action1Label = isPending ? (isBn ? "মেসেজ মুছুন" : "Delete Msg") : null;
                    String action2Label = isPending ? (isBn ? "বাতিল" : "Dismiss") : null;
                    String deleteLabel = isSuperAdmin ? (isBn ? "মুছুন" : "Delete") : null;

                    items.add(new WeatherAdapters.SimpleCardItem(
                            title, sub, cr.status, footer,
                            action1Label, action2Label, deleteLabel,
                            null,
                            isPending ? () -> deleteReportedChatMessage(cr) : null,
                            isPending ? () -> dismissChatReport(cr) : null,
                            isSuperAdmin ? () -> confirmDeleteChatReport(cr) : null
                    ));
                }
            }

            // 2. Community Weather Observation Reports
            if (weatherHolder[0] != null) {
                for (CloudModels.CommunityReport r : weatherHolder[0]) {
                    if (r == null) continue;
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

            int totalCount = currentReportIds.size() + currentChatReportIds.size();
            if (isSuperAdmin && totalCount > 0) {
                binding.btnTopAction.setVisibility(View.VISIBLE);
                binding.btnTopAction.setText(isBn
                        ? "সব মডারেশন হিস্ট্রি মুছুন (" + totalCount + ")"
                        : "Clear All Moderation History (" + totalCount + ")");
            } else {
                binding.btnTopAction.setVisibility(View.GONE);
            }
            binding.tvEmpty.setVisibility(items.isEmpty() ? View.VISIBLE : View.GONE);
            binding.tvEmpty.setText(isBn
                    ? "বর্তমানে পর্যালোচনার জন্য কোনো রিপোর্ট নেই।"
                    : "No reports currently awaiting review.");
            adapter.submit(items);
        };

        firestore.fetchLiveChatReports(new FirestoreRepository.Callback<List<CloudModels.LiveChatReport>>() {
            @Override
            public void onSuccess(List<CloudModels.LiveChatReport> list) {
                chatHolder[0] = list;
                chatDone[0] = true;
                renderIfReady.run();
            }

            @Override
            public void onError(String message) {
                chatDone[0] = true;
                renderIfReady.run();
            }
        });

        firestore.fetchCommunityReports(true, new FirestoreRepository.Callback<List<CloudModels.CommunityReport>>() {
            @Override
            public void onSuccess(List<CloudModels.CommunityReport> list) {
                weatherHolder[0] = list;
                weatherDone[0] = true;
                renderIfReady.run();
            }

            @Override
            public void onError(String message) {
                weatherDone[0] = true;
                if (!isFinishing() && !isDestroyed()) {
                    Toast.makeText(CommunityModerationActivity.this, message, Toast.LENGTH_SHORT).show();
                }
                renderIfReady.run();
            }
        });
    }

    private void deleteReportedChatMessage(CloudModels.LiveChatReport cr) {
        if (cr == null || cr.id == null) return;
        new MaterialAlertDialogBuilder(this)
                .setTitle(isBn ? "রিপোর্টকৃত মেসেজ মুছবেন?" : "Delete reported message?")
                .setMessage(isBn
                        ? "এই মেসেজটি লাইভ চ্যাট থেকে সবার জন্য মুছে ফেলা হবে এবং রিপোর্টটি সমাধান হিসেবে চিহ্নিত হবে।"
                        : "This message will be removed from live chat for everyone and the report marked resolved.")
                .setNegativeButton(isBn ? "বাতিল" : "Cancel", null)
                .setPositiveButton(isBn ? "মেসেজ মুছুন" : "Delete Msg", (d, w) -> {
                    binding.progressBar.setVisibility(View.VISIBLE);
                    Runnable markResolved = () -> firestore.updateLiveChatReportStatus(cr.id, "MESSAGE_DELETED",
                            new FirestoreRepository.Callback<Void>() {
                                @Override
                                public void onSuccess(Void data) {
                                    if (isFinishing() || isDestroyed()) return;
                                    Toast.makeText(CommunityModerationActivity.this,
                                            isBn ? "মেসেজ মুছে ফেলা হয়েছে" : "Reported message removed",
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
                    if (cr.messageId != null && !cr.messageId.trim().isEmpty()) {
                        firestore.deleteLiveChatMessage(cr.messageId, new FirestoreRepository.Callback<Void>() {
                            @Override public void onSuccess(Void data) { markResolved.run(); }
                            @Override public void onError(String message) { markResolved.run(); }
                        });
                    } else {
                        markResolved.run();
                    }
                })
                .show();
    }

    private void dismissChatReport(CloudModels.LiveChatReport cr) {
        if (cr == null || cr.id == null) return;
        firestore.updateLiveChatReportStatus(cr.id, "DISMISSED", new FirestoreRepository.Callback<Void>() {
            @Override
            public void onSuccess(Void data) {
                if (isFinishing() || isDestroyed()) return;
                Toast.makeText(CommunityModerationActivity.this,
                        isBn ? "রিপোর্ট বাতিল করা হয়েছে" : "Report dismissed",
                        Toast.LENGTH_SHORT).show();
                loadQueue();
            }
            @Override
            public void onError(String message) {
                if (isFinishing() || isDestroyed()) return;
                Toast.makeText(CommunityModerationActivity.this, message, Toast.LENGTH_LONG).show();
            }
        });
    }

    private void confirmDeleteChatReport(CloudModels.LiveChatReport cr) {
        if (cr == null || cr.id == null || cr.id.trim().isEmpty()) return;
        new MaterialAlertDialogBuilder(this)
                .setTitle(isBn ? "চ্যাট রিপোর্ট মুছবেন?" : "Delete chat report?")
                .setMessage(isBn ? "এই রিপোর্ট এন্ট্রিটি স্থায়ীভাবে মুছে ফেলা হবে।" : "This chat report record will be permanently deleted.")
                .setNegativeButton(isBn ? "বাতিল" : "Cancel", null)
                .setPositiveButton(isBn ? "মুছুন" : "Delete", (d, w) -> {
                    binding.progressBar.setVisibility(View.VISIBLE);
                    firestore.deleteLiveChatReport(cr.id, new FirestoreRepository.Callback<Void>() {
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
        int totalCount = currentReportIds.size() + currentChatReportIds.size();
        if (totalCount == 0) return;
        List<String> weatherIds = new ArrayList<>(currentReportIds);
        List<String> chatIds = new ArrayList<>(currentChatReportIds);
        new MaterialAlertDialogBuilder(this)
                .setTitle(isBn ? "সব মডারেশন হিস্ট্রি মুছবেন?" : "Clear all moderation history?")
                .setMessage(isBn
                        ? "মোট " + totalCount + "টি রিপোর্ট স্থায়ীভাবে মুছে ফেলা হবে।"
                        : "All " + totalCount + " reports will be permanently deleted.")
                .setNegativeButton(isBn ? "বাতিল" : "Cancel", null)
                .setPositiveButton(isBn ? "সব মুছুন" : "Delete All", (d, w) -> {
                    binding.progressBar.setVisibility(View.VISIBLE);
                    binding.btnTopAction.setEnabled(false);
                    firestore.deleteAllCommunityReports(weatherIds, new FirestoreRepository.Callback<Void>() {
                        @Override
                        public void onSuccess(Void data) {
                            firestore.deleteAllLiveChatReports(chatIds, new FirestoreRepository.Callback<Void>() {
                                @Override
                                public void onSuccess(Void d2) {
                                    if (isFinishing() || isDestroyed()) return;
                                    binding.btnTopAction.setEnabled(true);
                                    Toast.makeText(CommunityModerationActivity.this,
                                            isBn ? "সব মডারেশন হিস্ট্রি মুছে ফেলা হয়েছে" : "All moderation history cleared",
                                            Toast.LENGTH_SHORT).show();
                                    loadQueue();
                                }
                                @Override
                                public void onError(String msg) {
                                    if (isFinishing() || isDestroyed()) return;
                                    binding.btnTopAction.setEnabled(true);
                                    binding.progressBar.setVisibility(View.GONE);
                                    Toast.makeText(CommunityModerationActivity.this, msg, Toast.LENGTH_LONG).show();
                                }
                            });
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
