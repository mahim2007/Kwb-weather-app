package com.example.ui.admin;

import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import com.example.R;
import com.example.data.firebase.FirestoreRepository;
import com.example.data.prefs.PreferencesManager;
import com.example.data.repository.WeatherRepository;
import com.example.databinding.ActivityAdminLiveStatsBinding;
import com.example.ui.common.AppTelemetryManager;
import com.example.ui.common.RolePermissionManager;
import com.example.ui.common.UiInsetsHelper;
import com.google.firebase.firestore.ListenerRegistration;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Real-time Live App Statistics Dashboard.
 * Accessible to SUPER_ADMIN, ADMIN, and any role granted PERM_VIEW_LIVE_STATS by SUPER_ADMIN.
 * Displays real Firestore telemetry: Live Active Now, Total Downloads, Active Installs (30d),
 * Active Today (DAU), 3/7/15/30-day inactivity breakdown, and app version distribution.
 */
public class AdminLiveStatsActivity extends AppCompatActivity {

    private static final long LIVE_SWEEP_INTERVAL_MS = 15_000L;

    private ActivityAdminLiveStatsBinding binding;
    private FirestoreRepository firestore;
    private ListenerRegistration statsRegistration;
    private AppTelemetryManager.StatsListener activeStatsListener;
    private ObjectAnimator livePulseAnimator;
    private boolean isBn = true;
    private final Handler sweepHandler = new Handler(Looper.getMainLooper());
    private final Runnable liveSweepRunnable = new Runnable() {
        @Override
        public void run() {
            if (isFinishing() || isDestroyed()) return;
            if (activeStatsListener != null) {
                AppTelemetryManager.recomputeCachedStatsAsync(activeStatsListener);
            }
            sweepHandler.postDelayed(this, LIVE_SWEEP_INTERVAL_MS);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityAdminLiveStatsBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        UiInsetsHelper.enableAndApplyInsets(this, binding.rootLayout);

        isBn = new PreferencesManager(this).isBengali();
        firestore = WeatherRepository.getInstance(this).getFirestore();

        binding.btnBack.setOnClickListener(v -> finish());
        binding.btnRefresh.setOnClickListener(v -> {
            binding.btnRefresh.animate().rotationBy(360f).setDuration(420L)
                    .setInterpolator(new DecelerateInterpolator()).start();
            refreshFromServer();
        });
        binding.swipeRefresh.setColorSchemeColors(
                ContextCompat.getColor(this, R.color.md_primary),
                ContextCompat.getColor(this, R.color.agri_green)
        );
        binding.swipeRefresh.setOnRefreshListener(this::refreshFromServer);

        startLiveDotPulse();

        if (!firestore.isSignedIn()) {
            denyAccess();
            return;
        }

        binding.swipeRefresh.setRefreshing(true);
        firestore.fetchUserRole(new FirestoreRepository.Callback<String>() {
            @Override
            public void onSuccess(String role) {
                if (isFinishing() || isDestroyed()) return;
                boolean allowed = RolePermissionManager.hasPermission(
                        AdminLiveStatsActivity.this, role, RolePermissionManager.PERM_VIEW_LIVE_STATS);
                if (!allowed) {
                    denyAccess();
                    return;
                }
                startObservingStats();
            }

            @Override
            public void onError(String message) {
                if (!isFinishing() && !isDestroyed()) {
                    denyAccess();
                }
            }
        });
    }

    private void startLiveDotPulse() {
        livePulseAnimator = ObjectAnimator.ofFloat(binding.dotLivePulse, View.ALPHA, 1f, 0.25f, 1f);
        livePulseAnimator.setDuration(1500L);
        livePulseAnimator.setRepeatCount(ValueAnimator.INFINITE);
        livePulseAnimator.start();
    }

    private AppTelemetryManager.StatsListener getOrCreateStatsListener() {
        if (activeStatsListener == null) {
            activeStatsListener = new AppTelemetryManager.StatsListener() {
                @Override
                public void onStatsUpdated(@NonNull AppTelemetryManager.LiveStatsSnapshot stats) {
                    if (isFinishing() || isDestroyed() || binding == null) return;
                    if (!stats.fromCache || !com.example.util.NetworkStatusHelper.isOnline(AdminLiveStatsActivity.this)) {
                        binding.swipeRefresh.setRefreshing(false);
                    }
                    renderStats(stats);
                }

                @Override
                public void onError(@NonNull String message) {
                    if (isFinishing() || isDestroyed() || binding == null) return;
                    binding.swipeRefresh.setRefreshing(false);
                    Toast.makeText(AdminLiveStatsActivity.this, message, Toast.LENGTH_LONG).show();
                }
            };
        }
        return activeStatsListener;
    }

    private void refreshFromServer() {
        binding.swipeRefresh.setRefreshing(true);
        AppTelemetryManager.fetchLiveStatsFromServer(this, getOrCreateStatsListener());
        if (statsRegistration == null) {
            statsRegistration = AppTelemetryManager.observeLiveStats(this, getOrCreateStatsListener());
        }
    }

    private void startObservingStats() {
        if (statsRegistration != null) {
            statsRegistration.remove();
            statsRegistration = null;
        }
        // Single real-time server-synced stream (no redundant double collection read)
        statsRegistration = AppTelemetryManager.observeLiveStats(this, getOrCreateStatsListener());
    }

    private void renderStats(@NonNull AppTelemetryManager.LiveStatsSnapshot s) {
        binding.tvStatLiveNow.setText(formatNumber(s.liveNow));
        binding.tvStatTotalDownloads.setText(formatNumber(s.totalDownloads));
        binding.tvStatInstalledDevices.setText(formatNumber(s.activeInstalls30d));
        binding.tvStatActiveToday.setText(formatNumber(s.activeToday));
        binding.tvStatSignedIn.setText(formatNumber(s.signedInDevices));

        String guestLabel = isBn
                ? "গেস্ট ডিভাইস: " + formatNumber(s.guestDevices)
                : "Guest devices: " + formatNumber(s.guestDevices);
        binding.tvStatGuestSub.setText(guestLabel);

        String timeStr = new SimpleDateFormat("hh:mm a", Locale.US).format(new Date(s.computedAtMillis));
        String localizedTime = isBn ? toBanglaDigits(timeStr) : timeStr;
        String statusPrefix = s.fromCache
                ? (isBn ? "ক্যাশড • " : "Cached • ")
                : (isBn ? "লাইভ • " : "Live • ");
        binding.tvLiveUpdatedTime.setText(statusPrefix + localizedTime);

        int denom = Math.max(1, s.totalDownloads);
        bindInactiveRow(binding.tvStatInactive3d, binding.barInactive3d, s.inactive3Days, denom);
        bindInactiveRow(binding.tvStatInactive7d, binding.barInactive7d, s.inactive7Days, denom);
        bindInactiveRow(binding.tvStatInactive15d, binding.barInactive15d, s.inactive15Days, denom);
        bindInactiveRow(binding.tvStatInactive30d, binding.barInactive30d, s.inactive30Days, denom);

        renderVersionDistribution(s, denom);
    }

    private void bindInactiveRow(@NonNull TextView tvValue,
                                 @NonNull com.google.android.material.progressindicator.LinearProgressIndicator bar,
                                 int count,
                                 int total) {
        int pct = Math.min(100, Math.round((count * 100f) / total));
        String text = formatNumber(count) + " (" + formatNumber(pct) + "%)";
        tvValue.setText(text);
        bar.setProgressCompat(pct, true);
    }

    private void renderVersionDistribution(@NonNull AppTelemetryManager.LiveStatsSnapshot s, int total) {
        binding.containerVersionRows.removeAllViews();
        float dp = getResources().getDisplayMetrics().density;

        if (s.topVersions.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText(isBn ? "এখনো কোনো ভার্সন ডেটা নেই" : "No version telemetry recorded yet");
            empty.setTextColor(ContextCompat.getColor(this, R.color.md_on_surface_variant));
            empty.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
            binding.containerVersionRows.addView(empty);
            return;
        }

        for (int i = 0; i < s.topVersions.size(); i++) {
            AppTelemetryManager.VersionStat vs = s.topVersions.get(i);
            if (i > 0) {
                View divider = new View(this);
                divider.setBackgroundColor(ContextCompat.getColor(this, R.color.admin_divider));
                LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, Math.round(1f * dp)));
                dlp.topMargin = Math.round(10f * dp);
                dlp.bottomMargin = Math.round(10f * dp);
                binding.containerVersionRows.addView(divider, dlp);
            }

            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);

            TextView tvVer = new TextView(this);
            tvVer.setText("v" + vs.version);
            tvVer.setTextColor(ContextCompat.getColor(this, R.color.md_on_surface));
            tvVer.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
            tvVer.setTypeface(Typeface.DEFAULT_BOLD);
            row.addView(tvVer, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            int pct = Math.min(100, Math.round((vs.count * 100f) / total));
            TextView tvCount = new TextView(this);
            tvCount.setText(formatNumber(vs.count) + " (" + formatNumber(pct) + "%)");
            tvCount.setTextColor(ContextCompat.getColor(this, R.color.md_on_surface_variant));
            tvCount.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
            tvCount.setTypeface(Typeface.DEFAULT_BOLD);
            row.addView(tvCount);

            binding.containerVersionRows.addView(row);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        sweepHandler.removeCallbacks(liveSweepRunnable);
        sweepHandler.postDelayed(liveSweepRunnable, LIVE_SWEEP_INTERVAL_MS);
    }

    @Override
    protected void onPause() {
        sweepHandler.removeCallbacks(liveSweepRunnable);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        sweepHandler.removeCallbacks(liveSweepRunnable);
        if (statsRegistration != null) {
            statsRegistration.remove();
            statsRegistration = null;
        }
        if (livePulseAnimator != null) {
            livePulseAnimator.cancel();
            livePulseAnimator = null;
        }
        super.onDestroy();
    }

    private void denyAccess() {
        Toast.makeText(this, R.string.access_denied, Toast.LENGTH_LONG).show();
        finish();
    }

    private String formatNumber(int value) {
        String formatted = String.format(Locale.US, "%,d", value);
        return isBn ? toBanglaDigits(formatted) : formatted;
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
