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

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Displays immutable admin action audit logs (forecast publication, alert issuance,
 * community moderation, and role assignments).
 */
public class AuditLogActivity extends AppCompatActivity {

    private ActivityListToolbarBinding binding;
    private FirestoreRepository firestore;
    private WeatherAdapters.SimpleCardAdapter adapter;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityListToolbarBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        UiInsetsHelper.enableAndApplyInsets(this, binding.rootLayout);

        binding.toolbar.setTitle(R.string.admin_audit_log);
        binding.toolbar.setNavigationOnClickListener(v -> finish());
        firestore = WeatherRepository.getInstance(this).getFirestore();

        binding.cardBanner.setVisibility(View.VISIBLE);
        binding.tvBanner.setText("Append-only audit trail enforced by Firestore Security Rules (edits and deletions are blocked server-side).");

        adapter = new WeatherAdapters.SimpleCardAdapter();
        binding.recyclerView.setLayoutManager(new LinearLayoutManager(this));
        binding.recyclerView.setAdapter(adapter);

        if (!firestore.isSignedIn()) { deny(); return; }
        firestore.fetchUserRole(new FirestoreRepository.Callback<String>() {
            @Override
            public void onSuccess(String role) {
                if (!FirestoreRepository.canAccessAdminPanel(role)) { deny(); return; }
                loadLogs("SUPER_ADMIN".equals(role));
            }
            @Override public void onError(String message) { deny(); }
        });
    }

    private void loadLogs(boolean isSuperAdmin) {
        binding.progressBar.setVisibility(View.VISIBLE);
        firestore.fetchAuditLogs(isSuperAdmin, new FirestoreRepository.Callback<List<CloudModels.AuditLogEntry>>() {
            @Override
            public void onSuccess(List<CloudModels.AuditLogEntry> logs) {
                binding.progressBar.setVisibility(View.GONE);
                SimpleDateFormat fmt = new SimpleDateFormat("dd MMM yyyy, hh:mm a", Locale.US);
                List<WeatherAdapters.SimpleCardItem> items = new ArrayList<>();
                if (logs != null) {
                    for (CloudModels.AuditLogEntry log : logs) {
                        String timeStr = log.createdAt != null ? fmt.format(log.createdAt.toDate()) : "Pending timestamp";
                        items.add(new WeatherAdapters.SimpleCardItem(
                                log.action,
                                log.details,
                                log.targetCollection,
                                "Actor: " + log.actorEmail + " • " + timeStr,
                                null, null, null, null, null
                        ));
                    }
                }
                binding.tvEmpty.setVisibility(items.isEmpty() ? View.VISIBLE : View.GONE);
                binding.tvEmpty.setText("No admin audit events recorded yet.");
                adapter.submit(items);
            }

            @Override
            public void onError(String message) {
                binding.progressBar.setVisibility(View.GONE);
                Toast.makeText(AuditLogActivity.this, message, Toast.LENGTH_LONG).show();
            }
        });
    }

    private void deny() {
        Toast.makeText(this, R.string.access_denied, Toast.LENGTH_LONG).show();
        finish();
    }
}
