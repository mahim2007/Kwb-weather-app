package com.example.ui.admin;

import android.os.Bundle;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.LinearLayoutManager;

import com.example.R;
import com.example.data.firebase.FirestoreRepository;
import com.example.data.model.CloudModels;
import com.example.data.prefs.PreferencesManager;
import com.example.data.repository.WeatherRepository;
import com.example.databinding.ActivityAdminUsersBinding;
import com.example.ui.common.UiInsetsHelper;
import com.example.ui.common.WeatherAdapters;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Super Admin Gmail-Only Role Management screen.
 * Allows granting or revoking SUPER_ADMIN, ADMIN, METEOROLOGIST, WEATHER_OBSERVER, or USER
 * access using only the user's Gmail address — no Firebase UID required.
 */
public class UserManagementActivity extends AppCompatActivity {

    // Ordered from highest authority to lowest authority
    private static final String[] ROLES = {
            "ADMIN",
            "METEOROLOGIST",
            "SUPER_ADMIN",
            "WEATHER_OBSERVER",
            "USER"
    };

    private ActivityAdminUsersBinding binding;
    private FirestoreRepository firestore;
    private WeatherAdapters.SimpleCardAdapter adapter;
    private boolean isBn = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityAdminUsersBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        UiInsetsHelper.enableAndApplyInsets(this, binding.rootLayout);

        isBn = new PreferencesManager(this).isBengali();
        binding.toolbar.setNavigationOnClickListener(v -> finish());
        firestore = WeatherRepository.getInstance(this).getFirestore();

        if (!firestore.isSignedIn()) {
            deny();
            return;
        }
        firestore.fetchUserRole(new FirestoreRepository.Callback<String>() {
            @Override
            public void onSuccess(String role) {
                if (!"SUPER_ADMIN".equals(role)) {
                    Toast.makeText(UserManagementActivity.this,
                            isBn ? "রোল নির্ধারণের জন্য সুপার অ্যাডমিন অ্যাক্সেস প্রয়োজন।"
                                    : "Super Admin access required for role assignments.",
                            Toast.LENGTH_LONG).show();
                    finish();
                    return;
                }
                loadRoles();
            }

            @Override
            public void onError(String message) {
                deny();
            }
        });

        String[] displayLabels = new String[ROLES.length];
        for (int i = 0; i < ROLES.length; i++) {
            displayLabels[i] = formatRoleOptionLabel(ROLES[i]);
        }
        ArrayAdapter<String> spinnerAdapter = new ArrayAdapter<>(
                this, android.R.layout.simple_spinner_item, displayLabels);
        spinnerAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        binding.spinnerRole.setAdapter(spinnerAdapter);
        binding.spinnerRole.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                updateRolePowerHint(ROLES[position]);
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {}
        });
        updateRolePowerHint(ROLES[0]);

        adapter = new WeatherAdapters.SimpleCardAdapter();
        binding.rvAdminRoles.setLayoutManager(new LinearLayoutManager(this));
        binding.rvAdminRoles.setAdapter(adapter);

        binding.btnAssignRole.setOnClickListener(v -> assignRoleByEmail());
        binding.btnOpenRolePermissions.setOnClickListener(v ->
                startActivity(new android.content.Intent(this, AdminRolePermissionsActivity.class)));
    }

    private String formatRoleOptionLabel(String role) {
        if ("SUPER_ADMIN".equals(role)) {
            return isBn ? "SUPER_ADMIN (সর্বোচ্চ ক্ষমতা)" : "SUPER_ADMIN (Highest Authority)";
        }
        if ("ADMIN".equals(role)) {
            return isBn ? "ADMIN (অ্যাডমিন)" : "ADMIN (App & Live Control)";
        }
        if ("METEOROLOGIST".equals(role)) {
            return isBn ? "METEOROLOGIST (আবহাওয়াবিদ)" : "METEOROLOGIST (Forecasts & Alerts)";
        }
        if ("WEATHER_OBSERVER".equals(role)) {
            return isBn ? "WEATHER_OBSERVER (পর্যবেক্ষক)" : "WEATHER_OBSERVER (Field Observer)";
        }
        return isBn ? "USER (সাধারণ ব্যবহারকারী)" : "USER (Standard User)";
    }

    private void updateRolePowerHint(String role) {
        if ("SUPER_ADMIN".equals(role)) {
            binding.tvRolePowerHint.setText(R.string.role_desc_super_admin);
        } else if ("ADMIN".equals(role)) {
            binding.tvRolePowerHint.setText(R.string.role_desc_admin);
        } else if ("METEOROLOGIST".equals(role)) {
            binding.tvRolePowerHint.setText(R.string.role_desc_meteorologist);
        } else if ("WEATHER_OBSERVER".equals(role)) {
            binding.tvRolePowerHint.setText(R.string.role_desc_observer);
        } else {
            binding.tvRolePowerHint.setText(R.string.role_desc_user);
        }
    }

    private void assignRoleByEmail() {
        String email = binding.etRoleEmail.getText() != null
                ? binding.etRoleEmail.getText().toString().trim().toLowerCase(Locale.ROOT)
                : "";
        String name = binding.etRoleName.getText() != null
                ? binding.etRoleName.getText().toString().trim()
                : "";
        String role = ROLES[binding.spinnerRole.getSelectedItemPosition()];

        if (email.isEmpty() || !email.matches("^[a-z0-9._%+\\-]+@[a-z0-9.\\-]+\\.[a-z]{2,}$")) {
            Toast.makeText(this, R.string.role_invalid_email_toast, Toast.LENGTH_SHORT).show();
            return;
        }

        binding.btnAssignRole.setEnabled(false);
        firestore.assignRoleByEmail(email, name, role, new FirestoreRepository.Callback<Void>() {
            @Override
            public void onSuccess(Void data) {
                if (isFinishing() || isDestroyed()) return;
                binding.btnAssignRole.setEnabled(true);
                binding.etRoleEmail.setText("");
                binding.etRoleName.setText("");
                Toast.makeText(UserManagementActivity.this,
                        getString(R.string.role_assigned_success_toast, role, email),
                        Toast.LENGTH_LONG).show();
                loadRoles();
            }

            @Override
            public void onError(String message) {
                if (isFinishing() || isDestroyed()) return;
                binding.btnAssignRole.setEnabled(true);
                Toast.makeText(UserManagementActivity.this, message, Toast.LENGTH_LONG).show();
            }
        });
    }

    private void confirmRevokeRole(CloudModels.AdminRoleRecord record) {
        String targetEmail = record.email != null ? record.email : record.userId;
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.role_remove_confirm_title)
                .setMessage(getString(R.string.role_remove_confirm_msg, targetEmail, record.role))
                .setNegativeButton(R.string.btn_cancel, null)
                .setPositiveButton(R.string.role_remove_btn, (d, which) ->
                        firestore.revokeRole(record.userId, targetEmail, new FirestoreRepository.Callback<Void>() {
                            @Override
                            public void onSuccess(Void data) {
                                if (isFinishing() || isDestroyed()) return;
                                Toast.makeText(UserManagementActivity.this,
                                        getString(R.string.role_removed_success_toast, targetEmail),
                                        Toast.LENGTH_SHORT).show();
                                loadRoles();
                            }

                            @Override
                            public void onError(String message) {
                                if (isFinishing() || isDestroyed()) return;
                                Toast.makeText(UserManagementActivity.this, message, Toast.LENGTH_LONG).show();
                            }
                        }))
                .show();
    }

    private void loadRoles() {
        firestore.fetchAdminRoles(new FirestoreRepository.Callback<List<CloudModels.AdminRoleRecord>>() {
            @Override
            public void onSuccess(List<CloudModels.AdminRoleRecord> list) {
                if (isFinishing() || isDestroyed()) return;
                List<WeatherAdapters.SimpleCardItem> items = new ArrayList<>();
                items.add(new WeatherAdapters.SimpleCardItem(
                        getString(R.string.role_root_title),
                        FirestoreRepository.BOOTSTRAPPED_SUPER_ADMIN_EMAIL,
                        "SUPER_ADMIN",
                        getString(R.string.role_root_desc),
                        null, null, null, null, null
                ));
                if (list != null) {
                    for (CloudModels.AdminRoleRecord r : list) {
                        if (r == null) continue;
                        String title = (r.displayName != null && !r.displayName.trim().isEmpty())
                                ? r.displayName.trim()
                                : (r.email != null ? r.email : r.userId);
                        String subtitle = r.email != null && !r.email.isEmpty() ? r.email : r.userId;
                        boolean isRootEmail = FirestoreRepository.BOOTSTRAPPED_SUPER_ADMIN_EMAIL.equalsIgnoreCase(subtitle);
                        items.add(new WeatherAdapters.SimpleCardItem(
                                title,
                                subtitle,
                                r.role,
                                "",
                                null,
                                isRootEmail ? null : getString(R.string.role_remove_btn),
                                null,
                                null,
                                isRootEmail ? null : () -> confirmRevokeRole(r)
                        ));
                    }
                }
                adapter.submit(items);
            }

            @Override
            public void onError(String message) {
                if (isFinishing() || isDestroyed()) return;
                Toast.makeText(UserManagementActivity.this, message, Toast.LENGTH_LONG).show();
            }
        });
    }

    private void deny() {
        Toast.makeText(this, R.string.access_denied, Toast.LENGTH_LONG).show();
        finish();
    }
}
