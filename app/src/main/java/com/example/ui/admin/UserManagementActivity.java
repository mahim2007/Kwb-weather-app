package com.example.ui.admin;

import android.content.Intent;
import android.graphics.Typeface;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.StringRes;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.LinearLayoutManager;

import com.example.R;
import com.example.data.firebase.FirestoreRepository;
import com.example.data.model.CloudModels;
import com.example.data.prefs.PreferencesManager;
import com.example.data.repository.WeatherRepository;
import com.example.databinding.ActivityAdminUsersBinding;
import com.example.ui.common.RolePermissionManager;
import com.example.ui.common.UiInsetsHelper;
import com.example.ui.common.WeatherAdapters;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.materialswitch.MaterialSwitch;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Super Admin Gmail-Only Role & Facebook-Page-Style Per-User Access Control screen.
 * Allows granting, customizing individual permission switches, editing, or revoking
 * SUPER_ADMIN, ADMIN, METEOROLOGIST, WEATHER_OBSERVER, or USER access using Gmail only.
 */
public class UserManagementActivity extends AppCompatActivity {

    private static final String[] ROLES = {
            "ADMIN",
            "METEOROLOGIST",
            "SUPER_ADMIN",
            "WEATHER_OBSERVER",
            "USER"
    };

    private static class PermRowMeta {
        final String key;
        @StringRes final int titleRes;
        @StringRes final int descRes;

        PermRowMeta(String key, @StringRes int titleRes, @StringRes int descRes) {
            this.key = key;
            this.titleRes = titleRes;
            this.descRes = descRes;
        }
    }

    private static final PermRowMeta[] ADMIN_GROUP = {
            new PermRowMeta(RolePermissionManager.PERM_ACCESS_ADMIN_PANEL,
                    R.string.perm_access_admin_panel, R.string.perm_access_admin_panel_desc),
            new PermRowMeta(RolePermissionManager.PERM_VIEW_LIVE_STATS,
                    R.string.perm_view_live_stats, R.string.perm_view_live_stats_desc),
            new PermRowMeta(RolePermissionManager.PERM_MANAGE_LIVE_CONTROL,
                    R.string.perm_manage_live_control, R.string.perm_manage_live_control_desc),
            new PermRowMeta(RolePermissionManager.PERM_MANAGE_APP_UPDATES,
                    R.string.perm_manage_app_updates, R.string.perm_manage_app_updates_desc),
            new PermRowMeta(RolePermissionManager.PERM_MANAGE_API_CONFIG,
                    R.string.perm_manage_api_config, R.string.perm_manage_api_config_desc),
            new PermRowMeta(RolePermissionManager.PERM_VIEW_AUDIT_LOGS,
                    R.string.perm_view_audit_logs, R.string.perm_view_audit_logs_desc),
    };

    private static final PermRowMeta[] OPS_GROUP = {
            new PermRowMeta(RolePermissionManager.PERM_MANAGE_FORECASTS,
                    R.string.perm_manage_forecasts, R.string.perm_manage_forecasts_desc),
            new PermRowMeta(RolePermissionManager.PERM_MANAGE_ALERTS,
                    R.string.perm_manage_alerts, R.string.perm_manage_alerts_desc),
            new PermRowMeta(RolePermissionManager.PERM_MODERATE_COMMUNITY,
                    R.string.perm_moderate_community, R.string.perm_moderate_community_desc),
            new PermRowMeta(RolePermissionManager.PERM_SUBMIT_COMMUNITY,
                    R.string.perm_submit_community, R.string.perm_submit_community_desc),
            new PermRowMeta(RolePermissionManager.PERM_USE_AI_ASSISTANT,
                    R.string.perm_use_ai_assistant, R.string.perm_use_ai_assistant_desc),
    };

    private ActivityAdminUsersBinding binding;
    private FirestoreRepository firestore;
    private WeatherAdapters.SimpleCardAdapter adapter;
    private boolean isBn = false;

    private final Map<String, MaterialSwitch> switchByKey = new LinkedHashMap<>();
    private final Map<String, Boolean> workingUserPerms = new LinkedHashMap<>();
    private boolean bindingSwitches = false;
    private boolean hydratingEditUser = false;
    @Nullable private String editingEmail = null;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityAdminUsersBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        UiInsetsHelper.enableAndApplyInsets(this, binding.rootLayout);

        isBn = new PreferencesManager(this).isBengali();
        binding.toolbar.setNavigationOnClickListener(v -> finish());
        firestore = WeatherRepository.getInstance(this).getFirestore();
        RolePermissionManager.startObserving(this);

        if (!firestore.isSignedIn()) {
            deny();
            return;
        }
        firestore.fetchUserRole(new FirestoreRepository.Callback<String>() {
            @Override
            public void onSuccess(String role) {
                if (isFinishing() || isDestroyed()) return;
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
                if (!isFinishing() && !isDestroyed()) deny();
            }
        });

        buildSwitchRows(binding.containerUserAdminSwitches, ADMIN_GROUP);
        buildSwitchRows(binding.containerUserOpsSwitches, OPS_GROUP);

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
                String selectedRole = ROLES[position];
                updateRolePowerHint(selectedRole);
                if (!hydratingEditUser) {
                    applyRoleDefaultsToSwitches(selectedRole);
                }
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {}
        });

        updateRolePowerHint(ROLES[0]);
        applyRoleDefaultsToSwitches(ROLES[0]);

        binding.btnResetUserPerms.setOnClickListener(v -> {
            String selectedRole = ROLES[binding.spinnerRole.getSelectedItemPosition()];
            applyRoleDefaultsToSwitches(selectedRole);
        });
        binding.btnCancelEdit.setOnClickListener(v -> exitEditMode());

        adapter = new WeatherAdapters.SimpleCardAdapter();
        binding.rvAdminRoles.setLayoutManager(new LinearLayoutManager(this));
        binding.rvAdminRoles.setAdapter(adapter);

        binding.btnAssignRole.setOnClickListener(v -> assignRoleByEmail());
        binding.btnOpenRolePermissions.setOnClickListener(v ->
                startActivity(new Intent(this, AdminRolePermissionsActivity.class)));
    }

    private void buildSwitchRows(@NonNull LinearLayout container, @NonNull PermRowMeta[] items) {
        container.removeAllViews();
        float dp = getResources().getDisplayMetrics().density;

        for (int i = 0; i < items.length; i++) {
            PermRowMeta meta = items[i];
            if (i > 0) {
                View div = new View(this);
                div.setBackgroundColor(ContextCompat.getColor(this, R.color.admin_divider));
                LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, Math.round(1f * dp)));
                dlp.leftMargin = Math.round(14f * dp);
                container.addView(div, dlp);
            }

            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setMinimumHeight(Math.round(58f * dp));
            int padH = Math.round(14f * dp);
            int padV = Math.round(10f * dp);
            row.setPadding(padH, padV, padH, padV);

            LinearLayout textCol = new LinearLayout(this);
            textCol.setOrientation(LinearLayout.VERTICAL);

            TextView tvTitle = new TextView(this);
            tvTitle.setText(meta.titleRes);
            tvTitle.setTextColor(ContextCompat.getColor(this, R.color.md_on_surface));
            tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
            tvTitle.setTypeface(Typeface.DEFAULT_BOLD);
            textCol.addView(tvTitle);

            TextView tvDesc = new TextView(this);
            tvDesc.setText(meta.descRes);
            tvDesc.setTextColor(ContextCompat.getColor(this, R.color.md_on_surface_variant));
            tvDesc.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
            LinearLayout.LayoutParams descLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            descLp.topMargin = Math.round(2f * dp);
            textCol.addView(tvDesc, descLp);

            LinearLayout.LayoutParams textLp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            textLp.rightMargin = Math.round(10f * dp);
            row.addView(textCol, textLp);

            MaterialSwitch sw = new MaterialSwitch(this);
            sw.setContentDescription(getString(meta.titleRes));
            sw.setOnCheckedChangeListener((buttonView, isChecked) -> {
                if (bindingSwitches) return;
                workingUserPerms.put(meta.key, isChecked);
                if (isChecked && isAdminPanelCapability(meta.key)) {
                    workingUserPerms.put(RolePermissionManager.PERM_ACCESS_ADMIN_PANEL, true);
                    MaterialSwitch panelSw = switchByKey.get(RolePermissionManager.PERM_ACCESS_ADMIN_PANEL);
                    if (panelSw != null && !panelSw.isChecked()) {
                        bindingSwitches = true;
                        panelSw.setChecked(true);
                        bindingSwitches = false;
                    }
                }
                updatePermCountSummary();
            });
            row.addView(sw);

            row.setClickable(true);
            row.setFocusable(true);
            row.setOnClickListener(v -> {
                if (sw.isEnabled()) sw.toggle();
            });

            switchByKey.put(meta.key, sw);
            container.addView(row);
        }
    }

    private boolean isAdminPanelCapability(@NonNull String key) {
        return RolePermissionManager.PERM_VIEW_LIVE_STATS.equals(key)
                || RolePermissionManager.PERM_MANAGE_LIVE_CONTROL.equals(key)
                || RolePermissionManager.PERM_MANAGE_APP_UPDATES.equals(key)
                || RolePermissionManager.PERM_MANAGE_FORECASTS.equals(key)
                || RolePermissionManager.PERM_MANAGE_ALERTS.equals(key)
                || RolePermissionManager.PERM_MODERATE_COMMUNITY.equals(key)
                || RolePermissionManager.PERM_VIEW_AUDIT_LOGS.equals(key)
                || RolePermissionManager.PERM_MANAGE_API_CONFIG.equals(key);
    }

    private void applyRoleDefaultsToSwitches(@NonNull String role) {
        boolean isSuperAdmin = RolePermissionManager.ROLE_SUPER_ADMIN.equals(role);
        Map<String, Map<String, Boolean>> matrix = RolePermissionManager.getCurrentMatrix(this);
        Map<String, Boolean> template = matrix.get(role);

        workingUserPerms.clear();
        for (String perm : RolePermissionManager.ALL_PERMISSIONS) {
            boolean enabled = isSuperAdmin
                    || (template != null && template.containsKey(perm)
                        ? Boolean.TRUE.equals(template.get(perm))
                        : RolePermissionManager.defaultPermission(role, perm));
            workingUserPerms.put(perm, enabled);
        }
        renderSwitches(isSuperAdmin);
    }

    private void applyCustomPermsToSwitches(@NonNull String role, @Nullable Map<String, Boolean> savedPerms) {
        boolean isSuperAdmin = RolePermissionManager.ROLE_SUPER_ADMIN.equals(role);
        if (isSuperAdmin || savedPerms == null || savedPerms.isEmpty()) {
            applyRoleDefaultsToSwitches(role);
            return;
        }
        Map<String, Map<String, Boolean>> matrix = RolePermissionManager.getCurrentMatrix(this);
        Map<String, Boolean> fallback = matrix.get(role);

        workingUserPerms.clear();
        for (String perm : RolePermissionManager.ALL_PERMISSIONS) {
            boolean enabled;
            if (savedPerms.containsKey(perm)) {
                enabled = Boolean.TRUE.equals(savedPerms.get(perm));
            } else if (fallback != null && fallback.containsKey(perm)) {
                enabled = Boolean.TRUE.equals(fallback.get(perm));
            } else {
                enabled = RolePermissionManager.defaultPermission(role, perm);
            }
            workingUserPerms.put(perm, enabled);
        }
        renderSwitches(false);
    }

    private void renderSwitches(boolean lockedSuperAdmin) {
        bindingSwitches = true;
        for (Map.Entry<String, MaterialSwitch> entry : switchByKey.entrySet()) {
            MaterialSwitch sw = entry.getValue();
            sw.setChecked(lockedSuperAdmin || Boolean.TRUE.equals(workingUserPerms.get(entry.getKey())));
            sw.setEnabled(!lockedSuperAdmin);
            sw.setAlpha(lockedSuperAdmin ? 0.6f : 1f);
        }
        bindingSwitches = false;

        binding.tvUserPermSuperAdminNote.setVisibility(lockedSuperAdmin ? View.VISIBLE : View.GONE);
        binding.btnResetUserPerms.setVisibility(lockedSuperAdmin ? View.GONE : View.VISIBLE);
        updatePermCountSummary();
    }

    private void updatePermCountSummary() {
        int enabled = 0;
        int total = RolePermissionManager.ALL_PERMISSIONS.length;
        for (String perm : RolePermissionManager.ALL_PERMISSIONS) {
            if (Boolean.TRUE.equals(workingUserPerms.get(perm))) enabled++;
        }
        String text = getString(R.string.user_perm_count_fmt, enabled, total);
        binding.tvUserPermCount.setText(isBn ? toBanglaDigits(text) : text);
    }

    private void startEditingUser(@NonNull CloudModels.AdminRoleRecord record) {
        String email = (record.email != null && !record.email.trim().isEmpty())
                ? record.email.trim().toLowerCase(Locale.ROOT)
                : record.userId;
        editingEmail = email;
        hydratingEditUser = true;
        try {
            binding.etRoleEmail.setText(email);
            binding.etRoleName.setText(record.displayName != null ? record.displayName : "");
            int roleIdx = findRoleIndex(record.role);
            binding.spinnerRole.setSelection(roleIdx, false);
            String resolvedRole = ROLES[roleIdx];
            updateRolePowerHint(resolvedRole);
            applyCustomPermsToSwitches(resolvedRole, record.customPermissions);
        } finally {
            binding.spinnerRole.post(() -> hydratingEditUser = false);
        }

        binding.layoutEditingBanner.setVisibility(View.VISIBLE);
        binding.tvEditingUserLabel.setText(getString(R.string.user_perm_editing_banner, email));
        binding.btnAssignRole.setText(R.string.user_perm_update_btn);
        binding.scrollAdminUsers.smoothScrollTo(0, 0);
    }

    private void exitEditMode() {
        editingEmail = null;
        binding.layoutEditingBanner.setVisibility(View.GONE);
        binding.etRoleEmail.setText("");
        binding.etRoleName.setText("");
        binding.btnAssignRole.setText(R.string.role_assign_btn);
        String selectedRole = ROLES[binding.spinnerRole.getSelectedItemPosition()];
        applyRoleDefaultsToSwitches(selectedRole);
    }

    private int findRoleIndex(@Nullable String role) {
        if (role != null) {
            for (int i = 0; i < ROLES.length; i++) {
                if (ROLES[i].equals(role)) return i;
            }
        }
        return 0;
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

        Map<String, Boolean> perUserPerms = RolePermissionManager.ROLE_SUPER_ADMIN.equals(role)
                ? null
                : new LinkedHashMap<>(workingUserPerms);

        binding.btnAssignRole.setEnabled(false);
        firestore.assignRoleByEmail(email, name, role, perUserPerms, new FirestoreRepository.Callback<Void>() {
            @Override
            public void onSuccess(Void data) {
                if (isFinishing() || isDestroyed()) return;
                binding.btnAssignRole.setEnabled(true);
                exitEditMode();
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
                                if (targetEmail.equalsIgnoreCase(editingEmail)) {
                                    exitEditMode();
                                }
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
                    int totalPerms = RolePermissionManager.ALL_PERMISSIONS.length;
                    for (CloudModels.AdminRoleRecord r : list) {
                        if (r == null) continue;
                        String title = (r.displayName != null && !r.displayName.trim().isEmpty())
                                ? r.displayName.trim()
                                : (r.email != null ? r.email : r.userId);
                        String subtitle = r.email != null && !r.email.isEmpty() ? r.email : r.userId;
                        boolean isRootEmail = FirestoreRepository.BOOTSTRAPPED_SUPER_ADMIN_EMAIL.equalsIgnoreCase(subtitle);

                        String permSummary;
                        if (RolePermissionManager.ROLE_SUPER_ADMIN.equals(r.role)) {
                            permSummary = getString(R.string.user_perm_super_admin_locked);
                        } else if (r.customPermissions != null && !r.customPermissions.isEmpty()) {
                            int enabledCount = 0;
                            for (String perm : RolePermissionManager.ALL_PERMISSIONS) {
                                if (Boolean.TRUE.equals(r.customPermissions.get(perm))) enabledCount++;
                            }
                            String raw = getString(R.string.user_perm_custom_summary_fmt, enabledCount, totalPerms);
                            permSummary = isBn ? toBanglaDigits(raw) : raw;
                        } else {
                            permSummary = getString(R.string.user_perm_default_summary_fmt, r.role);
                        }

                        items.add(new WeatherAdapters.SimpleCardItem(
                                title,
                                subtitle,
                                r.role,
                                permSummary,
                                isRootEmail ? null : getString(R.string.user_perm_edit_btn),
                                isRootEmail ? null : getString(R.string.role_remove_btn),
                                isRootEmail ? null : () -> startEditingUser(r),
                                isRootEmail ? null : () -> startEditingUser(r),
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

    private static String toBanglaDigits(@NonNull String s) {
        char[] bn = {'০', '১', '২', '৩', '৪', '৫', '৬', '৭', '৮', '৯'};
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= '0' && c <= '9') sb.append(bn[c - '0']);
            else sb.append(c);
        }
        return sb.toString();
    }
}
