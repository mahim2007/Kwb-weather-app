package com.example.ui.common;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;

import com.example.R;
import com.example.data.firebase.FirestoreRepository;
import com.example.data.model.CloudModels;
import com.example.data.prefs.PreferencesManager;
import com.example.data.repository.WeatherRepository;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.firestore.ListenerRegistration;
import com.google.gson.Gson;

import java.lang.ref.WeakReference;
import java.util.concurrent.CopyOnWriteArraySet;

/**
 * Real-time Cloud Live Control & Instant Global App Kill-Switch controller.
 *
 * - Observes /app_config/live_control via Firestore SnapshotListener so changes push to all
 *   15,000+ active users within ~1 second without any APK rebuild or app restart.
 * - Caches the latest state in PreferencesManager for offline tamper protection.
 * - Immediately blocks all non-admin users with a non-dismissible full-screen Maintenance/Shutdown
 *   overlay when appShutdownEnabled == true.
 * - Automatically bypasses blocking for verified ADMIN / SUPER_ADMIN accounts so administrators
 *   can never lock themselves out and can re-enable the app anytime from Admin Panel.
 */
public final class CloudLiveConfigManager {

    public interface ConfigListener {
        void onLiveConfigChanged(@NonNull CloudModels.AppLiveControlConfig config, boolean adminBypassActive);
    }

    private static final Gson GSON = new Gson();
    private static volatile CloudModels.AppLiveControlConfig currentConfig;
    private static volatile String verifiedRole = "USER";
    private static final CopyOnWriteArraySet<ConfigListener> LISTENERS = new CopyOnWriteArraySet<>();

    private ListenerRegistration liveRegistration;
    private AlertDialog shutdownDialog;
    private WeakReference<Activity> hostActivityRef = new WeakReference<>(null);

    @NonNull
    public static CloudModels.AppLiveControlConfig getCurrentConfig(@NonNull Context context) {
        if (currentConfig != null) {
            return currentConfig;
        }
        CloudModels.AppLiveControlConfig restored = loadCached(context);
        currentConfig = restored != null ? restored : new CloudModels.AppLiveControlConfig();
        return currentConfig;
    }

    @NonNull
    public static String getEffectiveDownloadUrl(@NonNull Context context) {
        CloudModels.AppLiveControlConfig cfg = getCurrentConfig(context);
        if (cfg.appDownloadUrl != null && (cfg.appDownloadUrl.startsWith("https://") || cfg.appDownloadUrl.startsWith("http://"))) {
            return cfg.appDownloadUrl.trim();
        }
        return "https://kwb.pro.bd";
    }

    @NonNull
    public static String getEffectiveWebsiteUrl(@NonNull Context context) {
        CloudModels.AppLiveControlConfig cfg = getCurrentConfig(context);
        if (cfg.websiteUrl != null && (cfg.websiteUrl.startsWith("https://") || cfg.websiteUrl.startsWith("http://"))) {
            return cfg.websiteUrl.trim();
        }
        return "https://kaktarua.org";
    }

    public static boolean isAdminBypassAccount() {
        FirebaseUser user = FirebaseAuth.getInstance().getCurrentUser();
        if (user == null) return false;
        if (user.getEmail() != null
                && FirestoreRepository.BOOTSTRAPPED_SUPER_ADMIN_EMAIL.equalsIgnoreCase(user.getEmail().trim())) {
            return true;
        }
        return "SUPER_ADMIN".equalsIgnoreCase(verifiedRole) || "ADMIN".equalsIgnoreCase(verifiedRole);
    }

    public static void addListener(@NonNull ConfigListener listener) {
        LISTENERS.add(listener);
    }

    public static void removeListener(@NonNull ConfigListener listener) {
        LISTENERS.remove(listener);
    }

    public void updateVerifiedRole(@Nullable String role) {
        verifiedRole = (role != null && !role.trim().isEmpty()) ? role.trim() : "USER";
        Activity host = hostActivityRef.get();
        if (host != null && !host.isFinishing() && !host.isDestroyed()) {
            enforceShutdownOverlay(host, getCurrentConfig(host));
            notifyListeners(getCurrentConfig(host));
        }
    }

    public void startObserving(@NonNull Activity activity) {
        hostActivityRef = new WeakReference<>(activity);
        // Apply cached config immediately (offline tamper protection)
        CloudModels.AppLiveControlConfig cached = getCurrentConfig(activity);
        enforceShutdownOverlay(activity, cached);
        notifyListeners(cached);

        if (liveRegistration != null) {
            return;
        }

        FirestoreRepository repo = WeatherRepository.getInstance(activity).getFirestore();
        liveRegistration = repo.listenAppLiveControl(new FirestoreRepository.Callback<CloudModels.AppLiveControlConfig>() {
            @Override
            public void onSuccess(CloudModels.AppLiveControlConfig cfg) {
                if (cfg == null) return;
                currentConfig = cfg;
                saveCache(activity, cfg);
                Activity host = hostActivityRef.get();
                if (host != null && !host.isFinishing() && !host.isDestroyed()) {
                    host.runOnUiThread(() -> {
                        enforceShutdownOverlay(host, cfg);
                        notifyListeners(cfg);
                    });
                } else {
                    notifyListeners(cfg);
                }
            }

            @Override
            public void onError(String message) {
                // Keep cached config active seamlessly when offline
            }
        });
    }

    public void reevaluate(@NonNull Activity activity) {
        hostActivityRef = new WeakReference<>(activity);
        CloudModels.AppLiveControlConfig cfg = getCurrentConfig(activity);
        enforceShutdownOverlay(activity, cfg);
        notifyListeners(cfg);
    }

    public void stopObserving() {
        if (liveRegistration != null) {
            liveRegistration.remove();
            liveRegistration = null;
        }
        dismissShutdownDialog();
        hostActivityRef.clear();
    }

    private void notifyListeners(@NonNull CloudModels.AppLiveControlConfig cfg) {
        boolean bypass = isAdminBypassAccount();
        for (ConfigListener l : LISTENERS) {
            try {
                l.onLiveConfigChanged(cfg, bypass);
            } catch (Exception ignored) {}
        }
    }

    private void enforceShutdownOverlay(@NonNull Activity activity, @NonNull CloudModels.AppLiveControlConfig cfg) {
        if (activity.isFinishing() || activity.isDestroyed()) return;

        boolean shouldBlock = cfg.appShutdownEnabled && !isAdminBypassAccount();
        if (!shouldBlock) {
            dismissShutdownDialog();
            return;
        }

        boolean isBn = new PreferencesManager(activity).isBengali();
        String title = isBn ? cfg.shutdownTitleBn : cfg.shutdownTitleEn;
        if (TextUtils.isEmpty(title)) {
            title = isBn ? cfg.shutdownTitleEn : cfg.shutdownTitleBn;
        }
        if (TextUtils.isEmpty(title)) {
            title = activity.getString(R.string.shutdown_default_title);
        }

        String msg = isBn ? cfg.shutdownMessageBn : cfg.shutdownMessageEn;
        if (TextUtils.isEmpty(msg)) {
            msg = isBn ? cfg.shutdownMessageEn : cfg.shutdownMessageBn;
        }
        if (TextUtils.isEmpty(msg)) {
            msg = activity.getString(R.string.shutdown_default_message);
        }

        final String supportUrl = (cfg.shutdownSupportUrl != null
                && (cfg.shutdownSupportUrl.startsWith("https://") || cfg.shutdownSupportUrl.startsWith("http://")))
                ? cfg.shutdownSupportUrl.trim()
                : "";

        if (shutdownDialog != null && shutdownDialog.isShowing()) {
            TextView tvTitle = shutdownDialog.findViewById(R.id.tv_shutdown_title);
            TextView tvMsg = shutdownDialog.findViewById(R.id.tv_shutdown_message);
            MaterialButton btnWebsite = shutdownDialog.findViewById(R.id.btn_shutdown_website);
            if (tvTitle != null) tvTitle.setText(title);
            if (tvMsg != null) tvMsg.setText(msg);
            if (btnWebsite != null) {
                btnWebsite.setVisibility(supportUrl.isEmpty() ? View.GONE : View.VISIBLE);
                btnWebsite.setOnClickListener(v -> openUrl(activity, supportUrl));
            }
            return;
        }

        View view = LayoutInflater.from(activity).inflate(R.layout.dialog_app_shutdown, null);
        TextView tvTitle = view.findViewById(R.id.tv_shutdown_title);
        TextView tvMsg = view.findViewById(R.id.tv_shutdown_message);
        MaterialButton btnWebsite = view.findViewById(R.id.btn_shutdown_website);
        MaterialButton btnRetry = view.findViewById(R.id.btn_shutdown_retry);
        MaterialButton btnExit = view.findViewById(R.id.btn_shutdown_exit);

        tvTitle.setText(title);
        tvMsg.setText(msg);

        if (!supportUrl.isEmpty()) {
            btnWebsite.setVisibility(View.VISIBLE);
            btnWebsite.setOnClickListener(v -> openUrl(activity, supportUrl));
        } else {
            btnWebsite.setVisibility(View.GONE);
        }

        btnRetry.setOnClickListener(v -> {
            btnRetry.setEnabled(false);
            WeatherRepository.getInstance(activity).getFirestore().fetchAppLiveControl(
                    new FirestoreRepository.Callback<CloudModels.AppLiveControlConfig>() {
                        @Override
                        public void onSuccess(CloudModels.AppLiveControlConfig latest) {
                            if (activity.isFinishing() || activity.isDestroyed()) return;
                            activity.runOnUiThread(() -> {
                                btnRetry.setEnabled(true);
                                currentConfig = latest;
                                saveCache(activity, latest);
                                enforceShutdownOverlay(activity, latest);
                                notifyListeners(latest);
                                if (latest.appShutdownEnabled && !isAdminBypassAccount()) {
                                    Toast.makeText(activity, R.string.shutdown_still_paused_toast, Toast.LENGTH_SHORT).show();
                                }
                            });
                        }

                        @Override
                        public void onError(String message) {
                            if (activity.isFinishing() || activity.isDestroyed()) return;
                            activity.runOnUiThread(() -> {
                                btnRetry.setEnabled(true);
                                Toast.makeText(activity, R.string.shutdown_still_paused_toast, Toast.LENGTH_SHORT).show();
                            });
                        }
                    }
            );
        });

        btnExit.setOnClickListener(v -> {
            dismissShutdownDialog();
            activity.finishAffinity();
        });

        shutdownDialog = new MaterialAlertDialogBuilder(activity)
                .setView(view)
                .setCancelable(false)
                .create();
        shutdownDialog.setCanceledOnTouchOutside(false);
        shutdownDialog.setOnKeyListener((d, keyCode, event) -> keyCode == android.view.KeyEvent.KEYCODE_BACK);

        if (shutdownDialog.getWindow() != null) {
            shutdownDialog.getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        }

        try {
            shutdownDialog.show();
        } catch (Exception ignored) {}
    }

    public void dismissShutdownDialog() {
        if (shutdownDialog != null) {
            try {
                if (shutdownDialog.isShowing()) {
                    shutdownDialog.dismiss();
                }
            } catch (Exception ignored) {}
            shutdownDialog = null;
        }
    }

    private void openUrl(@NonNull Activity activity, @NonNull String url) {
        try {
            activity.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Exception e) {
            Toast.makeText(activity, activity.getString(R.string.update_open_link_error, url), Toast.LENGTH_LONG).show();
        }
    }

    private static void saveCache(@NonNull Context context, @NonNull CloudModels.AppLiveControlConfig cfg) {
        try {
            new PreferencesManager(context).setCachedLiveControlConfigJson(GSON.toJson(cfg));
        } catch (Exception ignored) {}
    }

    @Nullable
    private static CloudModels.AppLiveControlConfig loadCached(@NonNull Context context) {
        try {
            String raw = new PreferencesManager(context).getCachedLiveControlConfigJson();
            if (TextUtils.isEmpty(raw)) return null;
            return GSON.fromJson(raw, CloudModels.AppLiveControlConfig.class);
        } catch (Exception e) {
            return null;
        }
    }
}
