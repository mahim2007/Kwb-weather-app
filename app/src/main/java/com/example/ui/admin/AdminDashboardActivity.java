package com.example.ui.admin;

import android.content.Intent;
import android.content.res.ColorStateList;
import android.os.Bundle;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import com.example.R;
import com.example.data.firebase.FirestoreRepository;
import com.example.data.model.BangladeshStationRegistry;
import com.example.data.model.CloudModels;
import com.example.data.prefs.PreferencesManager;
import com.example.data.repository.WeatherRepository;
import com.example.databinding.ActivityAdminDashboardBinding;
import com.example.ui.common.CloudLiveConfigManager;
import com.example.ui.common.RolePermissionManager;
import com.example.ui.common.UiInsetsHelper;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Clean, minimal, modern Material 3 Admin Dashboard for Kaktarua WeatherBird.
 * Dynamically gated by RBAC + SUPER_ADMIN RolePermissionManager switches.
 */
public class AdminDashboardActivity extends AppCompatActivity {

    private ActivityAdminDashboardBinding binding;
    private FirestoreRepository firestore;
    private boolean isBn = false;
    private String verifiedRole = "USER";
    private boolean isAuthorized = false;
    private final RolePermissionManager.Listener permListener = () -> runOnUiThread(() -> {
        if (isFinishing() || isDestroyed() || !isAuthorized) return;
        if (!RolePermissionManager.canAccessAdminPanel(this, verifiedRole)) {
            denyAccess();
            return;
        }
        applyRoleUi();
    });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityAdminDashboardBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        UiInsetsHelper.enableAndApplyInsets(this, binding.rootLayout);

        isBn = new PreferencesManager(this).isBengali();
        firestore = WeatherRepository.getInstance(this).getFirestore();

        binding.btnBack.setOnClickListener(v -> finish());
        binding.btnRefresh.setOnClickListener(v -> {
            if (isAuthorized) {
                animateRefreshIcon();
                refreshDashboardData();
            }
        });
        binding.swipeRefresh.setColorSchemeColors(
                ContextCompat.getColor(this, R.color.md_primary),
                ContextCompat.getColor(this, R.color.md_secondary)
        );
        binding.swipeRefresh.setOnRefreshListener(() -> {
            if (isAuthorized) {
                refreshDashboardData();
            } else {
                binding.swipeRefresh.setRefreshing(false);
            }
        });

        playEntranceMotion();

        if (!firestore.isSignedIn()) {
            denyAccess();
            return;
        }

        RolePermissionManager.addListener(permListener);
        RolePermissionManager.startObserving(this);

        binding.tvAdminRolePill.setText("...");
        firestore.fetchUserRole(new FirestoreRepository.Callback<String>() {
            @Override
            public void onSuccess(String role) {
                if (isFinishing() || isDestroyed()) return;
                if (!RolePermissionManager.canAccessAdminPanel(AdminDashboardActivity.this, role)) {
                    denyAccess();
                    return;
                }
                verifiedRole = role;
                isAuthorized = true;
                applyRoleUi();
                setupActions();
                refreshDashboardData();
            }

            @Override
            public void onError(String message) {
                if (!isFinishing() && !isDestroyed()) {
                    denyAccess();
                }
            }
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (isAuthorized) {
            applyRoleUi();
            refreshDashboardData();
        }
    }

    @Override
    protected void onDestroy() {
        RolePermissionManager.removeListener(permListener);
        super.onDestroy();
    }

    private void applyRoleUi() {
        boolean isSuper = "SUPER_ADMIN".equals(verifiedRole);
        boolean canLiveStats = RolePermissionManager.hasPermission(this, verifiedRole, RolePermissionManager.PERM_VIEW_LIVE_STATS);
        boolean canLiveControl = RolePermissionManager.hasPermission(this, verifiedRole, RolePermissionManager.PERM_MANAGE_LIVE_CONTROL);
        boolean canAppUpdate = RolePermissionManager.hasPermission(this, verifiedRole, RolePermissionManager.PERM_MANAGE_APP_UPDATES);
        boolean canApiConfig = RolePermissionManager.hasPermission(this, verifiedRole, RolePermissionManager.PERM_MANAGE_API_CONFIG);
        boolean canAuditLogs = RolePermissionManager.hasPermission(this, verifiedRole, RolePermissionManager.PERM_VIEW_AUDIT_LOGS);
        boolean canForecasts = RolePermissionManager.hasPermission(this, verifiedRole, RolePermissionManager.PERM_MANAGE_FORECASTS);
        boolean canAlerts = RolePermissionManager.hasPermission(this, verifiedRole, RolePermissionManager.PERM_MANAGE_ALERTS);
        boolean canModeration = RolePermissionManager.hasPermission(this, verifiedRole, RolePermissionManager.PERM_MODERATE_COMMUNITY);

        // App & Access Control rows
        binding.btnAdminLiveStats.setVisibility(canLiveStats ? View.VISIBLE : View.GONE);
        binding.dividerLiveStats.setVisibility(canLiveStats ? View.VISIBLE : View.GONE);

        binding.btnAdminRolePermissions.setVisibility(isSuper ? View.VISIBLE : View.GONE);
        binding.dividerRolePermissions.setVisibility(isSuper ? View.VISIBLE : View.GONE);

        binding.btnAdminLiveControl.setVisibility(canLiveControl ? View.VISIBLE : View.GONE);
        binding.dividerLiveControl.setVisibility(canLiveControl ? View.VISIBLE : View.GONE);

        binding.btnAdminAppUpdate.setVisibility(canAppUpdate ? View.VISIBLE : View.GONE);
        binding.dividerAppUpdate.setVisibility(canAppUpdate ? View.VISIBLE : View.GONE);

        binding.btnAdminUsers.setVisibility(isSuper ? View.VISIBLE : View.GONE);
        binding.btnAdminUserDirectory.setVisibility(isSuper ? View.VISIBLE : View.GONE);
        binding.dividerCrm.setVisibility(isSuper ? View.VISIBLE : View.GONE);

        binding.btnAdminApiConfig.setVisibility(canApiConfig ? View.VISIBLE : View.GONE);
        binding.dividerApiConfig.setVisibility((canApiConfig && (isSuper || canAppUpdate || canLiveControl || canLiveStats)) ? View.VISIBLE : View.GONE);

        binding.btnAdminAuditLog.setVisibility(canAuditLogs ? View.VISIBLE : View.GONE);
        binding.dividerAuditLog.setVisibility((canAuditLogs && (canApiConfig || isSuper || canAppUpdate || canLiveControl || canLiveStats)) ? View.VISIBLE : View.GONE);

        boolean anyCtrl = canLiveStats || isSuper || canLiveControl || canAppUpdate || canApiConfig || canAuditLogs;
        binding.tvSectionCtrl.setVisibility(anyCtrl ? View.VISIBLE : View.GONE);
        binding.cardSectionCtrl.setVisibility(anyCtrl ? View.VISIBLE : View.GONE);

        // Quick actions + Weather & Content Operations rows
        binding.btnHeroCreateForecast.setVisibility(canForecasts ? View.VISIBLE : View.GONE);
        binding.btnHeroIssueAlert.setVisibility(canAlerts ? View.VISIBLE : View.GONE);
        binding.layoutQuickActions.setVisibility((canForecasts || canAlerts) ? View.VISIBLE : View.GONE);

        binding.btnAdminCreateForecast.setVisibility(canForecasts ? View.VISIBLE : View.GONE);
        binding.dividerCreateForecast.setVisibility(canForecasts ? View.VISIBLE : View.GONE);
        binding.btnAdminManageForecasts.setVisibility(canForecasts ? View.VISIBLE : View.GONE);
        binding.dividerManageForecasts.setVisibility((canForecasts && (canAlerts || canModeration)) ? View.VISIBLE : View.GONE);

        binding.btnAdminManageAlerts.setVisibility(canAlerts ? View.VISIBLE : View.GONE);
        binding.dividerManageAlerts.setVisibility((canAlerts && canModeration) ? View.VISIBLE : View.GONE);
        binding.btnAdminModeration.setVisibility(canModeration ? View.VISIBLE : View.GONE);

        boolean anyOps = canForecasts || canAlerts || canModeration;
        binding.tvSectionOps.setVisibility(anyOps ? View.VISIBLE : View.GONE);
        binding.cardSectionOps.setVisibility(anyOps ? View.VISIBLE : View.GONE);

        updateLiveControlPill();

        if (isSuper) {
            binding.tvAdminRolePill.setText(R.string.admin_role_super_admin);
            binding.tvKpiFourthLabel.setText(R.string.admin_stat_users);
        } else if ("ADMIN".equals(verifiedRole)) {
            binding.tvAdminRolePill.setText(R.string.admin_role_admin);
            configureNonSuperFourthStat();
        } else if ("METEOROLOGIST".equals(verifiedRole)) {
            binding.tvAdminRolePill.setText(R.string.admin_role_meteorologist);
            configureNonSuperFourthStat();
        } else if ("WEATHER_OBSERVER".equals(verifiedRole)) {
            binding.tvAdminRolePill.setText(R.string.role_tab_observer);
            configureNonSuperFourthStat();
        } else {
            binding.tvAdminRolePill.setText(R.string.role_tab_user);
            configureNonSuperFourthStat();
        }
    }

    private void configureNonSuperFourthStat() {
        binding.btnAdminUserDirectory.setVisibility(View.GONE);
        binding.dividerCrm.setVisibility(View.GONE);
        binding.tvKpiFourthLabel.setText(R.string.admin_stat_stations);
        binding.tvKpiFourthValue.setText(formatCount(BangladeshStationRegistry.getAllStations().size()));
    }

    private void setupActions() {
        binding.btnHeroCreateForecast.setOnClickListener(v ->
                startActivity(new Intent(this, AdminForecastEditorActivity.class)));
        binding.btnHeroIssueAlert.setOnClickListener(v ->
                startActivity(new Intent(this, AlertManagementActivity.class)));

        binding.cardKpiBulletins.setOnClickListener(v -> {
            if (RolePermissionManager.hasPermission(this, verifiedRole, RolePermissionManager.PERM_MANAGE_FORECASTS)) {
                startActivity(new Intent(this, ForecastManagementActivity.class));
            }
        });
        binding.cardKpiAlerts.setOnClickListener(v -> {
            if (RolePermissionManager.hasPermission(this, verifiedRole, RolePermissionManager.PERM_MANAGE_ALERTS)) {
                startActivity(new Intent(this, AlertManagementActivity.class));
            }
        });
        binding.cardKpiPending.setOnClickListener(v -> {
            if (RolePermissionManager.hasPermission(this, verifiedRole, RolePermissionManager.PERM_MODERATE_COMMUNITY)) {
                startActivity(new Intent(this, CommunityModerationActivity.class));
            }
        });
        binding.cardKpiUsers.setOnClickListener(v -> {
            if ("SUPER_ADMIN".equals(verifiedRole)) {
                startActivity(new Intent(this, AdminUserDirectoryActivity.class));
            } else if (RolePermissionManager.hasPermission(this, verifiedRole, RolePermissionManager.PERM_MANAGE_API_CONFIG)) {
                startActivity(new Intent(this, ApiConfigActivity.class));
            }
        });

        binding.btnAdminLiveStats.setOnClickListener(v ->
                startActivity(new Intent(this, AdminLiveStatsActivity.class)));
        binding.btnAdminRolePermissions.setOnClickListener(v ->
                startActivity(new Intent(this, AdminRolePermissionsActivity.class)));

        binding.btnAdminCreateForecast.setOnClickListener(v ->
                startActivity(new Intent(this, AdminForecastEditorActivity.class)));
        binding.btnAdminManageForecasts.setOnClickListener(v ->
                startActivity(new Intent(this, ForecastManagementActivity.class)));
        binding.btnAdminManageAlerts.setOnClickListener(v ->
                startActivity(new Intent(this, AlertManagementActivity.class)));
        binding.btnAdminModeration.setOnClickListener(v ->
                startActivity(new Intent(this, CommunityModerationActivity.class)));

        if ("SUPER_ADMIN".equals(verifiedRole)) {
            binding.btnAdminUserDirectory.setOnClickListener(v ->
                    startActivity(new Intent(this, AdminUserDirectoryActivity.class)));
        }
        binding.btnAdminUsers.setOnClickListener(v ->
                startActivity(new Intent(this, UserManagementActivity.class)));
        binding.btnAdminApiConfig.setOnClickListener(v ->
                startActivity(new Intent(this, ApiConfigActivity.class)));
        binding.btnAdminAppUpdate.setOnClickListener(v ->
                startActivity(new Intent(this, AppUpdateControlActivity.class)));
        binding.btnAdminLiveControl.setOnClickListener(v ->
                startActivity(new Intent(this, CloudLiveControlActivity.class)));
        binding.btnAdminAuditLog.setOnClickListener(v ->
                startActivity(new Intent(this, AuditLogActivity.class)));
    }

    private void refreshDashboardData() {
        boolean isSuper = "SUPER_ADMIN".equals(verifiedRole);
        boolean canMod = RolePermissionManager.hasPermission(this, verifiedRole, RolePermissionManager.PERM_MODERATE_COMMUNITY);
        int totalTasks = (isSuper ? 4 : 3) + (canMod ? 1 : 0);
        AtomicInteger remaining = new AtomicInteger(totalTasks);
        AtomicInteger pendingWeatherCount = new AtomicInteger(0);
        AtomicInteger pendingChatCount = new AtomicInteger(0);
        Runnable updatePendingBadge = () -> {
            if (isFinishing() || isDestroyed()) return;
            int combined = pendingWeatherCount.get() + pendingChatCount.get();
            binding.tvKpiPendingValue.setText(formatCount(combined));
            if (combined > 0) {
                binding.tvModPendingPill.setVisibility(View.VISIBLE);
                binding.tvModPendingPill.setText(formatCount(combined));
            } else {
                binding.tvModPendingPill.setVisibility(View.GONE);
            }
        };
        Runnable markDone = () -> {
            if (remaining.decrementAndGet() <= 0 && !isFinishing() && !isDestroyed()) {
                binding.swipeRefresh.setRefreshing(false);
            }
        };

        firestore.fetchPublishedForecasts(new FirestoreRepository.Callback<List<CloudModels.ManualForecast>>() {
            @Override
            public void onSuccess(List<CloudModels.ManualForecast> forecasts) {
                if (isFinishing() || isDestroyed()) return;
                binding.tvKpiBulletinsValue.setText(formatCount(forecasts != null ? forecasts.size() : 0));
                markDone.run();
            }

            @Override
            public void onError(String message) {
                markDone.run();
            }
        });

        firestore.fetchActiveAlerts(new FirestoreRepository.Callback<List<CloudModels.WeatherAlertItem>>() {
            @Override
            public void onSuccess(List<CloudModels.WeatherAlertItem> alerts) {
                if (isFinishing() || isDestroyed()) return;
                binding.tvKpiAlertsValue.setText(formatCount(alerts != null ? alerts.size() : 0));
                markDone.run();
            }

            @Override
            public void onError(String message) {
                markDone.run();
            }
        });

        firestore.fetchCommunityReports(true, new FirestoreRepository.Callback<List<CloudModels.CommunityReport>>() {
            @Override
            public void onSuccess(List<CloudModels.CommunityReport> reports) {
                if (isFinishing() || isDestroyed()) return;
                int pending = 0;
                if (reports != null) {
                    for (CloudModels.CommunityReport r : reports) {
                        if (r != null && "PENDING".equalsIgnoreCase(r.status)) {
                            pending++;
                        }
                    }
                }
                pendingWeatherCount.set(pending);
                updatePendingBadge.run();
                markDone.run();
            }

            @Override
            public void onError(String message) {
                markDone.run();
            }
        });

        if (canMod) {
            firestore.fetchLiveChatReports(new FirestoreRepository.Callback<List<CloudModels.LiveChatReport>>() {
                @Override
                public void onSuccess(List<CloudModels.LiveChatReport> chatReports) {
                    if (isFinishing() || isDestroyed()) return;
                    int pending = 0;
                    if (chatReports != null) {
                        for (CloudModels.LiveChatReport r : chatReports) {
                            if (r != null && "PENDING".equalsIgnoreCase(r.status)) {
                                pending++;
                            }
                        }
                    }
                    pendingChatCount.set(pending);
                    updatePendingBadge.run();
                    markDone.run();
                }

                @Override
                public void onError(String message) {
                    markDone.run();
                }
            });
        }

        if (isSuper) {
            firestore.fetchAllUsersForAdmin(new FirestoreRepository.Callback<List<CloudModels.UserProfileRecord>>() {
                @Override
                public void onSuccess(List<CloudModels.UserProfileRecord> users) {
                    if (isFinishing() || isDestroyed()) return;
                    int total = users != null ? users.size() : 0;
                    binding.tvKpiFourthValue.setText(formatCount(total));
                    if (total > 0) {
                        binding.tvCrmCountPill.setVisibility(View.VISIBLE);
                        binding.tvCrmCountPill.setText(formatCount(total));
                    } else {
                        binding.tvCrmCountPill.setVisibility(View.GONE);
                    }
                    markDone.run();
                }

                @Override
                public void onError(String message) {
                    markDone.run();
                }
            });
        }

        updateLiveControlPill();
    }

    private void updateLiveControlPill() {
        CloudModels.AppLiveControlConfig cfg = CloudLiveConfigManager.getCurrentConfig(this);
        if (cfg.appShutdownEnabled) {
            binding.tvLiveControlPill.setText(R.string.live_ctrl_status_paused);
            styleBadge(binding.tvLiveControlPill, R.color.admin_kpi_alert_bg, R.color.admin_kpi_alert_text);
        } else {
            binding.tvLiveControlPill.setText(R.string.live_ctrl_status_online);
            styleBadge(binding.tvLiveControlPill, R.color.admin_kpi_ok_bg, R.color.admin_kpi_ok_text);
        }
    }

    private void styleBadge(@NonNull TextView tv, int bgColorRes, int textColorRes) {
        tv.setBackgroundTintList(ColorStateList.valueOf(ContextCompat.getColor(this, bgColorRes)));
        tv.setTextColor(ContextCompat.getColor(this, textColorRes));
    }

    private void animateRefreshIcon() {
        binding.btnRefresh.animate()
                .rotationBy(360f)
                .setDuration(480L)
                .setInterpolator(new DecelerateInterpolator())
                .start();
    }

    private void playEntranceMotion() {
        binding.layoutDashboardContent.setAlpha(0f);
        binding.layoutDashboardContent.setTranslationY(14f);
        binding.layoutDashboardContent.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(220L)
                .setInterpolator(new DecelerateInterpolator())
                .start();
    }

    @NonNull
    private String formatCount(int n) {
        String s = String.valueOf(n);
        return isBn ? toBanglaDigits(s) : s;
    }

    @NonNull
    private String toBanglaDigits(@NonNull String s) {
        char[] bn = {'০', '১', '২', '৩', '৪', '৫', '৬', '৭', '৮', '৯'};
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= '0' && c <= '9') sb.append(bn[c - '0']);
            else sb.append(c);
        }
        return sb.toString();
    }

    private void denyAccess() {
        Toast.makeText(this, R.string.access_denied, Toast.LENGTH_LONG).show();
        finish();
    }
}
