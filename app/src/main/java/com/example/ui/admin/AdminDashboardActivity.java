package com.example.ui.admin;

import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import com.example.R;
import com.example.data.ai.CloudflareProxyAiClient;
import com.example.data.firebase.FirestoreRepository;
import com.example.data.model.BangladeshStationRegistry;
import com.example.data.model.CloudModels;
import com.example.data.prefs.PreferencesManager;
import com.example.data.remote.SynopObservationClient;
import com.example.data.repository.WeatherRepository;
import com.example.databinding.ActivityAdminDashboardBinding;
import com.example.databinding.ItemAdminActivityRowBinding;
import com.example.ui.common.UiInsetsHelper;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * International Modern Enterprise Command Center for Kaktarua WeatherBird.
 * Features RBAC authorization, live 2x2 operational KPIs, real-time 95-station telemetry &
 * infrastructure health strip, categorized module cards, grouped governance console, and a
 * live recent administrative activity timeline.
 */
public class AdminDashboardActivity extends AppCompatActivity {

    private ActivityAdminDashboardBinding binding;
    private FirestoreRepository firestore;
    private PreferencesManager prefs;
    private final ExecutorService telemetryExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "admin-telemetry");
        t.setDaemon(true);
        return t;
    });
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private String verifiedRole = "USER";
    private boolean isAuthorized = false;
    private boolean isBn = false;
    private ObjectAnimator liveDotAnimator;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityAdminDashboardBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        UiInsetsHelper.enableAndApplyInsets(this, binding.rootLayout);

        prefs = new PreferencesManager(this);
        isBn = prefs.isBengali();
        firestore = WeatherRepository.getInstance(this).getFirestore();

        binding.btnBack.setOnClickListener(v -> finish());
        binding.btnRefresh.setOnClickListener(v -> {
            if (isAuthorized) {
                animateRefreshIcon();
                refreshDashboardData(true);
            }
        });
        binding.swipeRefresh.setColorSchemeColors(
                ContextCompat.getColor(this, R.color.md_primary),
                ContextCompat.getColor(this, R.color.md_secondary)
        );
        binding.swipeRefresh.setOnRefreshListener(() -> {
            if (isAuthorized) {
                refreshDashboardData(true);
            } else {
                binding.swipeRefresh.setRefreshing(false);
            }
        });

        startLiveDotPulse();
        playEntranceMotion();

        if (!firestore.isSignedIn()) {
            denyAccess();
            return;
        }

        bindIdentityHeader();
        binding.tvAdminRolePill.setText("...");

        firestore.fetchUserRole(new FirestoreRepository.Callback<String>() {
            @Override
            public void onSuccess(String role) {
                if (isFinishing() || isDestroyed()) return;
                if (!FirestoreRepository.canAccessAdminPanel(role)) {
                    denyAccess();
                    return;
                }
                verifiedRole = role;
                isAuthorized = true;
                applyRoleUi();
                setupActions();
                refreshDashboardData(false);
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
            refreshDashboardData(false);
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (liveDotAnimator != null) {
            liveDotAnimator.cancel();
        }
        telemetryExecutor.shutdownNow();
    }

    private void bindIdentityHeader() {
        FirebaseUser user = FirebaseAuth.getInstance().getCurrentUser();
        String name = (user != null && user.getDisplayName() != null && !user.getDisplayName().trim().isEmpty())
                ? user.getDisplayName().trim()
                : (isBn ? "ওয়েদারবার্ড অ্যাডমিন" : "WeatherBird Admin");
        String email = (user != null && user.getEmail() != null) ? user.getEmail() : "";
        binding.tvAdminGreeting.setText(name);
        binding.tvAdminEmail.setText(email);
        updateSyncClock();
    }

    private void applyRoleUi() {
        boolean isSuper = "SUPER_ADMIN".equals(verifiedRole);
        boolean isAdminRole = isSuper || "ADMIN".equals(verifiedRole);
        binding.btnAdminAppUpdate.setVisibility(isAdminRole ? View.VISIBLE : View.GONE);
        binding.dividerAppUpdate.setVisibility(isAdminRole ? View.VISIBLE : View.GONE);
        binding.btnAdminLiveControl.setVisibility(isAdminRole ? View.VISIBLE : View.GONE);
        binding.dividerLiveControl.setVisibility(isAdminRole ? View.VISIBLE : View.GONE);
        updateLiveControlPill();
        if (isSuper) {
            binding.tvAdminRolePill.setText(R.string.admin_role_super_admin);
            binding.btnAdminUserDirectory.setVisibility(View.VISIBLE);
            binding.dividerCrm.setVisibility(View.VISIBLE);
            binding.tvKpiFourthLabel.setText(R.string.admin_kpi_users_label);
            binding.ivKpiFourthIcon.setImageResource(R.drawable.ic_nav_profile);
        } else if ("ADMIN".equals(verifiedRole)) {
            binding.tvAdminRolePill.setText(R.string.admin_role_admin);
            configureNonSuperFourthKpi();
        } else {
            binding.tvAdminRolePill.setText(R.string.admin_role_meteorologist);
            configureNonSuperFourthKpi();
        }
    }

    private void configureNonSuperFourthKpi() {
        binding.btnAdminUserDirectory.setVisibility(View.GONE);
        binding.dividerCrm.setVisibility(View.GONE);
        binding.tvKpiFourthLabel.setText(R.string.admin_kpi_stations_label);
        binding.ivKpiFourthIcon.setImageResource(R.drawable.ic_nav_map);
    }

    private void setupActions() {
        // Hero quick broadcast actions
        binding.btnHeroCreateForecast.setOnClickListener(v ->
                startActivity(new Intent(this, AdminForecastEditorActivity.class)));
        binding.btnHeroIssueAlert.setOnClickListener(v ->
                startActivity(new Intent(this, AlertManagementActivity.class)));

        // Interactive 2x2 KPI cards
        binding.cardKpiBulletins.setOnClickListener(v ->
                startActivity(new Intent(this, ForecastManagementActivity.class)));
        binding.cardKpiAlerts.setOnClickListener(v ->
                startActivity(new Intent(this, AlertManagementActivity.class)));
        binding.cardKpiPending.setOnClickListener(v ->
                startActivity(new Intent(this, CommunityModerationActivity.class)));
        binding.cardKpiUsers.setOnClickListener(v -> {
            if ("SUPER_ADMIN".equals(verifiedRole)) {
                startActivity(new Intent(this, AdminUserDirectoryActivity.class));
            } else {
                startActivity(new Intent(this, ApiConfigActivity.class));
            }
        });

        // System health telemetry card
        binding.cardSystemHealth.setOnClickListener(v ->
                startActivity(new Intent(this, ApiConfigActivity.class)));

        // Operations 2x2 module cards
        binding.btnAdminCreateForecast.setOnClickListener(v ->
                startActivity(new Intent(this, AdminForecastEditorActivity.class)));
        binding.btnAdminManageForecasts.setOnClickListener(v ->
                startActivity(new Intent(this, ForecastManagementActivity.class)));
        binding.btnAdminManageAlerts.setOnClickListener(v ->
                startActivity(new Intent(this, AlertManagementActivity.class)));
        binding.btnAdminModeration.setOnClickListener(v ->
                startActivity(new Intent(this, CommunityModerationActivity.class)));

        // Governance grouped list rows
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

        // Recent activity View All link
        binding.btnViewAllActivity.setOnClickListener(v ->
                startActivity(new Intent(this, AuditLogActivity.class)));
    }

    private void refreshDashboardData(boolean forceStationRefresh) {
        boolean isSuper = "SUPER_ADMIN".equals(verifiedRole);
        int totalTasks = isSuper ? 5 : 4;
        AtomicInteger remaining = new AtomicInteger(totalTasks);
        Runnable markDone = () -> {
            if (remaining.decrementAndGet() <= 0 && !isFinishing() && !isDestroyed()) {
                binding.swipeRefresh.setRefreshing(false);
                updateSyncClock();
            }
        };

        // 1. Published Bulletins KPI
        firestore.fetchPublishedForecasts(new FirestoreRepository.Callback<List<CloudModels.ManualForecast>>() {
            @Override
            public void onSuccess(List<CloudModels.ManualForecast> forecasts) {
                if (isFinishing() || isDestroyed()) return;
                int count = forecasts != null ? forecasts.size() : 0;
                binding.tvKpiBulletinsValue.setText(formatCount(count));
                binding.tvKpiBulletinsBadge.setText(count > 0 ? R.string.admin_kpi_live : R.string.admin_kpi_all_clear);
                markDone.run();
            }

            @Override
            public void onError(String message) {
                markDone.run();
            }
        });

        // 2. Active Official Alerts KPI
        firestore.fetchActiveAlerts(new FirestoreRepository.Callback<List<CloudModels.WeatherAlertItem>>() {
            @Override
            public void onSuccess(List<CloudModels.WeatherAlertItem> alerts) {
                if (isFinishing() || isDestroyed()) return;
                int count = alerts != null ? alerts.size() : 0;
                binding.tvKpiAlertsValue.setText(formatCount(count));
                if (count > 0) {
                    styleBadge(binding.tvKpiAlertsBadge, R.color.admin_kpi_alert_bg, R.color.admin_kpi_alert_text);
                    binding.tvKpiAlertsBadge.setText(isBn ? "সক্রিয়" : "Active");
                } else {
                    styleBadge(binding.tvKpiAlertsBadge, R.color.admin_kpi_ok_bg, R.color.admin_kpi_ok_text);
                    binding.tvKpiAlertsBadge.setText(R.string.admin_kpi_all_clear);
                }
                markDone.run();
            }

            @Override
            public void onError(String message) {
                markDone.run();
            }
        });

        // 3. Pending Community Reports Moderation Queue KPI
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
                binding.tvKpiPendingValue.setText(formatCount(pending));
                if (pending > 0) {
                    styleBadge(binding.tvKpiPendingBadge, R.color.admin_kpi_warn_bg, R.color.admin_kpi_warn_text);
                    binding.tvKpiPendingBadge.setText(R.string.admin_kpi_needs_action);
                    binding.tvModPendingPill.setVisibility(View.VISIBLE);
                    binding.tvModPendingPill.setText(formatCount(pending));
                } else {
                    styleBadge(binding.tvKpiPendingBadge, R.color.admin_kpi_ok_bg, R.color.admin_kpi_ok_text);
                    binding.tvKpiPendingBadge.setText(R.string.admin_kpi_all_clear);
                    binding.tvModPendingPill.setVisibility(View.GONE);
                }
                markDone.run();
            }

            @Override
            public void onError(String message) {
                markDone.run();
            }
        });

        // 4. Super Admin Registered Users CRM KPI
        if (isSuper) {
            firestore.fetchAllUsersForAdmin(new FirestoreRepository.Callback<List<CloudModels.UserProfileRecord>>() {
                @Override
                public void onSuccess(List<CloudModels.UserProfileRecord> users) {
                    if (isFinishing() || isDestroyed()) return;
                    int total = users != null ? users.size() : 0;
                    int withPhone = 0;
                    if (users != null) {
                        for (CloudModels.UserProfileRecord u : users) {
                            if (u != null && u.phoneNumber != null && !u.phoneNumber.trim().isEmpty()) {
                                withPhone++;
                            }
                        }
                    }
                    binding.tvKpiFourthValue.setText(formatCount(total));
                    styleBadge(binding.tvKpiFourthBadge, R.color.admin_kpi_ok_bg, R.color.admin_kpi_ok_text);
                    binding.tvKpiFourthBadge.setText(isBn
                            ? (toBanglaDigits(String.valueOf(withPhone)) + " ফোন")
                            : (withPhone + " phone"));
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

        // 5. Recent Admin Activity Timeline
        firestore.fetchAuditLogs(isSuper, new FirestoreRepository.Callback<List<CloudModels.AuditLogEntry>>() {
            @Override
            public void onSuccess(List<CloudModels.AuditLogEntry> logs) {
                if (isFinishing() || isDestroyed()) return;
                renderRecentActivity(logs);
                markDone.run();
            }

            @Override
            public void onError(String message) {
                if (!isFinishing() && !isDestroyed()) {
                    renderRecentActivity(null);
                }
                markDone.run();
            }
        });

        // Live Background Telemetry Strip (95-station network + AI Edge Engine)
        updateInfrastructureTelemetry(forceStationRefresh);
        updateLiveControlPill();
    }

    private void updateLiveControlPill() {
        CloudModels.AppLiveControlConfig cfg =
                com.example.ui.common.CloudLiveConfigManager.getCurrentConfig(this);
        if (cfg.appShutdownEnabled) {
            binding.tvLiveControlPill.setText(R.string.live_ctrl_status_paused);
            styleBadge(binding.tvLiveControlPill, R.color.admin_kpi_alert_bg, R.color.admin_kpi_alert_text);
        } else {
            binding.tvLiveControlPill.setText(R.string.live_ctrl_status_online);
            styleBadge(binding.tvLiveControlPill, R.color.admin_kpi_ok_bg, R.color.admin_kpi_ok_text);
        }
    }

    private void updateInfrastructureTelemetry(boolean forceRefresh) {
        boolean edgeActive = CloudflareProxyAiClient.isConfigured();
        binding.tvHealthAiValue.setText(edgeActive
                ? (isBn ? "এজ সচল" : "Edge Active")
                : (isBn ? "প্রস্তুত" : "Ready"));
        binding.tvHealthCloudValue.setText(R.string.admin_health_online);

        int totalEndpoints = BangladeshStationRegistry.getAllStations().size();
        telemetryExecutor.execute(() -> {
            SynopObservationClient.StationDataset ds = SynopObservationClient.fetchLatestBlocking(forceRefresh);
            int reporting = (ds != null && ds.allObservations != null) ? ds.allObservations.size() : 0;
            mainHandler.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (reporting > 0) {
                    String ratio = isBn
                            ? (toBanglaDigits(reporting + "/" + totalEndpoints) + " লাইভ")
                            : (reporting + "/" + totalEndpoints + " Live");
                    binding.tvHealthStationsValue.setText(ratio);
                    if (!"SUPER_ADMIN".equals(verifiedRole)) {
                        binding.tvKpiFourthValue.setText(formatCount(reporting));
                        styleBadge(binding.tvKpiFourthBadge, R.color.admin_kpi_ok_bg, R.color.admin_kpi_ok_text);
                        binding.tvKpiFourthBadge.setText(isBn
                                ? ("/" + toBanglaDigits(String.valueOf(totalEndpoints)))
                                : ("/" + totalEndpoints));
                    }
                } else {
                    String fallback = isBn
                            ? (toBanglaDigits(String.valueOf(totalEndpoints)) + " স্টেশন")
                            : (totalEndpoints + " Ready");
                    binding.tvHealthStationsValue.setText(fallback);
                    if (!"SUPER_ADMIN".equals(verifiedRole)) {
                        binding.tvKpiFourthValue.setText(formatCount(totalEndpoints));
                    }
                }
            });
        });
    }

    private void renderRecentActivity(@Nullable List<CloudModels.AuditLogEntry> logs) {
        binding.containerRecentActivity.removeAllViews();
        if (logs == null || logs.isEmpty()) {
            binding.tvActivityEmpty.setVisibility(View.VISIBLE);
            return;
        }

        List<CloudModels.AuditLogEntry> sorted = new ArrayList<>(logs);
        sorted.sort((a, b) -> {
            long ta = (a != null && a.createdAt != null) ? a.createdAt.toDate().getTime() : 0L;
            long tb = (b != null && b.createdAt != null) ? b.createdAt.toDate().getTime() : 0L;
            return Long.compare(tb, ta);
        });

        int limit = Math.min(4, sorted.size());
        binding.tvActivityEmpty.setVisibility(View.GONE);
        LayoutInflater inflater = LayoutInflater.from(this);

        for (int i = 0; i < limit; i++) {
            CloudModels.AuditLogEntry entry = sorted.get(i);
            if (entry == null) continue;

            ItemAdminActivityRowBinding row = ItemAdminActivityRowBinding.inflate(
                    inflater, binding.containerRecentActivity, false);

            String action = entry.action != null ? entry.action : "";
            row.tvActivityTitle.setText(formatActionLabel(action));

            String actor = formatActorShort(entry.actorEmail);
            String detail = (entry.details != null && !entry.details.trim().isEmpty())
                    ? entry.details.trim()
                    : entry.targetCollection;
            row.tvActivityMeta.setText(actor.isEmpty() ? detail : (actor + " • " + detail));

            long ts = entry.createdAt != null ? entry.createdAt.toDate().getTime() : 0L;
            row.tvActivityTime.setText(formatRelativeTime(ts));

            bindActivityIcon(row, action);
            row.getRoot().setOnClickListener(v ->
                    startActivity(new Intent(this, AuditLogActivity.class)));

            binding.containerRecentActivity.addView(row.getRoot());

            if (i < limit - 1) {
                View divider = new View(this);
                android.widget.LinearLayout.LayoutParams lp = new android.widget.LinearLayout.LayoutParams(
                        android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                        Math.max(1, Math.round(getResources().getDisplayMetrics().density))
                );
                lp.setMarginStart(Math.round(62 * getResources().getDisplayMetrics().density));
                divider.setLayoutParams(lp);
                divider.setBackgroundColor(ContextCompat.getColor(this, R.color.admin_divider));
                binding.containerRecentActivity.addView(divider);
            }
        }
    }

    private void bindActivityIcon(@NonNull ItemAdminActivityRowBinding row, @NonNull String action) {
        String upper = action.toUpperCase(Locale.US);
        int bgColor;
        int fgColor;
        int iconRes;

        if (upper.contains("ALERT")) {
            bgColor = R.color.severity_emergency_bg;
            fgColor = R.color.severity_emergency_text;
            iconRes = R.drawable.ic_nav_alerts;
        } else if (upper.contains("FORECAST")) {
            bgColor = R.color.dock_cards_bg;
            fgColor = R.color.dock_cards_fg;
            iconRes = R.drawable.ic_nav_forecast;
        } else if (upper.contains("MODERATE") || upper.contains("REPORT")) {
            bgColor = R.color.dock_community_bg;
            fgColor = R.color.dock_community_fg;
            iconRes = R.drawable.ic_community;
        } else if (upper.contains("ROLE")) {
            bgColor = R.color.dock_rail_bg;
            fgColor = R.color.dock_rail_fg;
            iconRes = R.drawable.ic_admin;
        } else {
            bgColor = R.color.dock_agri_bg;
            fgColor = R.color.dock_agri_fg;
            iconRes = R.drawable.ic_shield_check;
        }

        row.flActivityIcon.setBackgroundTintList(
                ColorStateList.valueOf(ContextCompat.getColor(this, bgColor)));
        row.ivActivityIcon.setImageResource(iconRes);
        row.ivActivityIcon.setImageTintList(
                ColorStateList.valueOf(ContextCompat.getColor(this, fgColor)));
    }

    @NonNull
    private String formatActionLabel(@NonNull String action) {
        String upper = action.toUpperCase(Locale.US);
        if (upper.contains("PUBLISH_FORECAST")) return isBn ? "নতুন পূর্বাভাস প্রকাশ" : "Published Forecast";
        if (upper.contains("UPDATE_FORECAST")) return isBn ? "পূর্বাভাস হালনাগাদ" : "Updated Forecast";
        if (upper.contains("DELETE_FORECAST")) return isBn ? "পূর্বাভাস মুছে ফেলা" : "Deleted Forecast";
        if (upper.contains("ISSUE_ALERT")) return isBn ? "অফিশিয়াল সতর্কতা জারি" : "Issued Official Alert";
        if (upper.contains("EXPIRE_ALERT")) return isBn ? "সতর্কতার মেয়াদ সমাপ্ত" : "Expired Alert";
        if (upper.contains("MODERATE_REPORT_VERIFIED")) return isBn ? "কমিউনিটি রিপোর্ট অনুমোদন" : "Verified Report";
        if (upper.contains("MODERATE_REPORT")) return isBn ? "রিপোর্ট মডারেশন" : "Moderated Report";
        if (upper.contains("ASSIGN_ROLE")) return isBn ? "অ্যাডমিন রোল নির্ধারণ" : "Assigned Role";
        if (upper.contains("APP_RELEASE")) return isBn ? "অ্যাপ আপডেট পলিসি হালনাগাদ" : "Updated App Release Policy";
        if (upper.contains("LIVE_CONTROL")) return isBn ? "ক্লাউড লাইভ কন্ট্রোল আপডেট" : "Updated Cloud Live Control";
        if (upper.startsWith("STATUS_")) return isBn ? "পূর্বাভাস স্ট্যাটাস পরিবর্তন" : "Forecast Status Changed";
        return action.replace('_', ' ');
    }

    @NonNull
    private String formatActorShort(@Nullable String email) {
        if (email == null || email.trim().isEmpty()) return "";
        int at = email.indexOf('@');
        return at > 0 ? email.substring(0, at) : email.trim();
    }

    @NonNull
    private String formatRelativeTime(long utcMillis) {
        if (utcMillis <= 0L) return isBn ? "এইমাত্র" : "Now";
        long diffSec = Math.max(0L, (System.currentTimeMillis() - utcMillis) / 1000L);
        if (diffSec < 60L) return isBn ? "এইমাত্র" : "Just now";
        long mins = diffSec / 60L;
        if (mins < 60L) return isBn ? (toBanglaDigits(String.valueOf(mins)) + " মি. আগে") : (mins + "m ago");
        long hrs = mins / 60L;
        if (hrs < 24L) return isBn ? (toBanglaDigits(String.valueOf(hrs)) + " ঘ. আগে") : (hrs + "h ago");
        long days = hrs / 24L;
        return isBn ? (toBanglaDigits(String.valueOf(days)) + " দিন আগে") : (days + "d ago");
    }

    private void updateSyncClock() {
        SimpleDateFormat fmt = new SimpleDateFormat("hh:mm a", Locale.US);
        fmt.setTimeZone(TimeZone.getTimeZone("Asia/Dhaka"));
        String timeStr = fmt.format(new Date());
        binding.tvLastSynced.setText(isBn
                ? ("আপডেট: " + toBanglaDigits(timeStr))
                : ("Synced " + timeStr));
    }

    private void styleBadge(@NonNull android.widget.TextView tv, int bgColorRes, int textColorRes) {
        tv.setBackgroundTintList(ColorStateList.valueOf(ContextCompat.getColor(this, bgColorRes)));
        tv.setTextColor(ContextCompat.getColor(this, textColorRes));
    }

    private void startLiveDotPulse() {
        liveDotAnimator = ObjectAnimator.ofFloat(binding.viewLiveDot, View.ALPHA, 1.0f, 0.25f);
        liveDotAnimator.setDuration(950L);
        liveDotAnimator.setRepeatMode(ValueAnimator.REVERSE);
        liveDotAnimator.setRepeatCount(ValueAnimator.INFINITE);
        liveDotAnimator.start();
    }

    private void animateRefreshIcon() {
        binding.btnRefresh.animate()
                .rotationBy(360f)
                .setDuration(550L)
                .setInterpolator(new DecelerateInterpolator())
                .start();
    }

    private void playEntranceMotion() {
        binding.layoutDashboardContent.setAlpha(0f);
        binding.layoutDashboardContent.setTranslationY(20f);
        binding.layoutDashboardContent.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(260L)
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
