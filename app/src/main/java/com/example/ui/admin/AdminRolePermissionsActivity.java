package com.example.ui.admin;

import android.graphics.Typeface;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.StringRes;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import com.example.R;
import com.example.data.firebase.FirestoreRepository;
import com.example.data.prefs.PreferencesManager;
import com.example.data.repository.WeatherRepository;
import com.example.databinding.ActivityAdminRolePermissionsBinding;
import com.example.ui.common.RolePermissionManager;
import com.example.ui.common.UiInsetsHelper;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.materialswitch.MaterialSwitch;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Super Admin Exclusive Granular Role Permission Switch Matrix.
 * Lets SUPER_ADMIN toggle individual capabilities ON/OFF for ADMIN, METEOROLOGIST,
 * WEATHER_OBSERVER, and USER in real time via Firestore (/app_config/role_permissions).
 */
public class AdminRolePermissionsActivity extends AppCompatActivity {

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

    private ActivityAdminRolePermissionsBinding binding;
    private FirestoreRepository firestore;
    private boolean isBn = true;

    private Map<String, Map<String, Boolean>> workingMatrix;
    private final Map<String, MaterialSwitch> switchByKey = new LinkedHashMap<>();
    private String selectedRole = RolePermissionManager.ROLE_ADMIN;
    private boolean bindingSwitches = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityAdminRolePermissionsBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        UiInsetsHelper.enableAndApplyInsets(this, binding.rootLayout);

        isBn = new PreferencesManager(this).isBengali();
        firestore = WeatherRepository.getInstance(this).getFirestore();
        binding.btnBack.setOnClickListener(v -> finish());

        if (!firestore.isSignedIn()) {
            denyAccess();
            return;
        }

        binding.btnSavePermissions.setEnabled(false);
        firestore.fetchUserRole(new FirestoreRepository.Callback<String>() {
            @Override
            public void onSuccess(String role) {
                if (isFinishing() || isDestroyed()) return;
                if (!RolePermissionManager.ROLE_SUPER_ADMIN.equals(role)) {
                    denyAccess();
                    return;
                }
                initializeScreen();
            }

            @Override
            public void onError(String message) {
                if (!isFinishing() && !isDestroyed()) denyAccess();
            }
        });
    }

    private void initializeScreen() {
        RolePermissionManager.startObserving(this);
        workingMatrix = RolePermissionManager.getCurrentMatrix(this);

        buildSwitchRows(binding.containerAdminSwitches, ADMIN_GROUP);
        buildSwitchRows(binding.containerOpsSwitches, OPS_GROUP);

        binding.chipGroupRoles.setOnCheckedStateChangeListener((group, checkedIds) -> {
            if (checkedIds == null || checkedIds.isEmpty()) return;
            int id = checkedIds.get(0);
            if (id == R.id.chip_role_meteorologist) {
                selectedRole = RolePermissionManager.ROLE_METEOROLOGIST;
            } else if (id == R.id.chip_role_observer) {
                selectedRole = RolePermissionManager.ROLE_OBSERVER;
            } else if (id == R.id.chip_role_user) {
                selectedRole = RolePermissionManager.ROLE_USER;
            } else {
                selectedRole = RolePermissionManager.ROLE_ADMIN;
            }
            bindSwitchesForSelectedRole();
        });

        binding.btnResetDefaults.setOnClickListener(v -> confirmResetDefaults());
        binding.btnSavePermissions.setOnClickListener(v -> savePermissionsToCloud());
        binding.btnSavePermissions.setEnabled(true);

        bindSwitchesForSelectedRole();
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
                dlp.leftMargin = Math.round(16f * dp);
                container.addView(div, dlp);
            }

            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setMinimumHeight(Math.round(64f * dp));
            int padH = Math.round(16f * dp);
            int padV = Math.round(12f * dp);
            row.setPadding(padH, padV, padH, padV);

            LinearLayout textCol = new LinearLayout(this);
            textCol.setOrientation(LinearLayout.VERTICAL);

            TextView tvTitle = new TextView(this);
            tvTitle.setText(meta.titleRes);
            tvTitle.setTextColor(ContextCompat.getColor(this, R.color.md_on_surface));
            tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
            tvTitle.setTypeface(Typeface.DEFAULT_BOLD);
            textCol.addView(tvTitle);

            TextView tvDesc = new TextView(this);
            tvDesc.setText(meta.descRes);
            tvDesc.setTextColor(ContextCompat.getColor(this, R.color.md_on_surface_variant));
            tvDesc.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            LinearLayout.LayoutParams descLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            descLp.topMargin = Math.round(2f * dp);
            textCol.addView(tvDesc, descLp);

            LinearLayout.LayoutParams textLp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            textLp.rightMargin = Math.round(12f * dp);
            row.addView(textCol, textLp);

            MaterialSwitch sw = new MaterialSwitch(this);
            sw.setContentDescription(getString(meta.titleRes));
            sw.setOnCheckedChangeListener((buttonView, isChecked) -> {
                if (bindingSwitches) return;
                Map<String, Boolean> roleMap = workingMatrix.get(selectedRole);
                if (roleMap != null) {
                    roleMap.put(meta.key, isChecked);
                    // Automatically enable admin dashboard entry if an admin-panel tool is switched on
                    if (isChecked && isAdminPanelCapability(meta.key)) {
                        roleMap.put(RolePermissionManager.PERM_ACCESS_ADMIN_PANEL, true);
                        MaterialSwitch panelSw = switchByKey.get(RolePermissionManager.PERM_ACCESS_ADMIN_PANEL);
                        if (panelSw != null && !panelSw.isChecked()) {
                            bindingSwitches = true;
                            panelSw.setChecked(true);
                            bindingSwitches = false;
                        }
                    }
                    updateSummaryLine();
                }
            });
            row.addView(sw);

            row.setClickable(true);
            row.setFocusable(true);
            row.setOnClickListener(v -> sw.toggle());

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

    private void bindSwitchesForSelectedRole() {
        Map<String, Boolean> roleMap = workingMatrix.get(selectedRole);
        if (roleMap == null) return;
        bindingSwitches = true;
        for (Map.Entry<String, MaterialSwitch> entry : switchByKey.entrySet()) {
            boolean enabled = Boolean.TRUE.equals(roleMap.get(entry.getKey()));
            entry.getValue().setChecked(enabled);
        }
        bindingSwitches = false;
        updateSummaryLine();
    }

    private void updateSummaryLine() {
        Map<String, Boolean> roleMap = workingMatrix.get(selectedRole);
        int enabledCount = 0;
        int total = RolePermissionManager.ALL_PERMISSIONS.length;
        if (roleMap != null) {
            for (String perm : RolePermissionManager.ALL_PERMISSIONS) {
                if (Boolean.TRUE.equals(roleMap.get(perm))) enabledCount++;
            }
        }
        String roleLabel = readableRoleName(selectedRole);
        String summary = getString(R.string.role_perm_summary_fmt, roleLabel, enabledCount, total);
        binding.tvRolePermSummary.setText(isBn ? toBanglaDigits(summary) : summary);
    }

    private String readableRoleName(@NonNull String role) {
        if (RolePermissionManager.ROLE_ADMIN.equals(role)) return getString(R.string.role_tab_admin);
        if (RolePermissionManager.ROLE_METEOROLOGIST.equals(role)) return getString(R.string.role_tab_meteorologist);
        if (RolePermissionManager.ROLE_OBSERVER.equals(role)) return getString(R.string.role_tab_observer);
        return getString(R.string.role_tab_user);
    }

    private void confirmResetDefaults() {
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.role_perm_reset_title)
                .setMessage(R.string.role_perm_reset_msg)
                .setNegativeButton(R.string.btn_cancel, null)
                .setPositiveButton(R.string.role_perm_reset, (d, w) -> {
                    workingMatrix = RolePermissionManager.buildDefaultMatrix();
                    bindSwitchesForSelectedRole();
                    Toast.makeText(this, R.string.role_perm_reset_done, Toast.LENGTH_SHORT).show();
                })
                .show();
    }

    private void savePermissionsToCloud() {
        binding.btnSavePermissions.setEnabled(false);
        RolePermissionManager.saveMatrix(this, workingMatrix, new FirestoreRepository.Callback<Void>() {
            @Override
            public void onSuccess(Void data) {
                if (isFinishing() || isDestroyed()) return;
                binding.btnSavePermissions.setEnabled(true);
                firestore.writeAuditLog("UPDATE_ROLE_PERMISSIONS", "app_config", "role_permissions",
                        "Updated switchable capability permissions for roles");
                Toast.makeText(AdminRolePermissionsActivity.this,
                        R.string.role_perm_saved_toast, Toast.LENGTH_LONG).show();
            }

            @Override
            public void onError(String message) {
                if (isFinishing() || isDestroyed()) return;
                binding.btnSavePermissions.setEnabled(true);
                Toast.makeText(AdminRolePermissionsActivity.this, message, Toast.LENGTH_LONG).show();
            }
        });
    }

    private void denyAccess() {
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
