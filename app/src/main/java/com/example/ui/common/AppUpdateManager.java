package com.example.ui.common;

import android.app.Dialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import com.example.BuildConfig;
import com.example.R;
import com.example.data.firebase.FirestoreRepository;
import com.example.data.model.CloudModels;
import com.example.data.prefs.PreferencesManager;
import com.example.data.repository.WeatherRepository;
import com.example.databinding.DialogAppUpdateBinding;
import com.google.gson.Gson;

/**
 * Remote Version Enforcement & Website APK Update Manager.
 *
 * Reads /app_config/release from Cloud Firestore (works for BOTH guest and signed-in users)
 * and caches the latest policy locally so an outdated app cannot bypass a mandatory update
 * by going offline. When a newer mandatory version is published (e.g., v2 / v3), v1 users
 * immediately receive a non-dismissible Material 3 update dialog linking directly to the
 * official website APK download URL.
 */
public final class AppUpdateManager {

    private static final Gson GSON = new Gson();
    private static boolean optionalPromptDismissedThisSession = false;

    @Nullable
    private Dialog activeDialog;
    private boolean activeDialogMandatory = false;
    @Nullable
    private String activeDialogTargetKey = null;

    public void checkForUpdates(@NonNull AppCompatActivity activity) {
        if (activity.isFinishing() || activity.isDestroyed()) return;

        PreferencesManager prefs = new PreferencesManager(activity);

        // 1. Instant offline enforcement from last known cloud policy
        CloudModels.AppReleaseConfig cached = readCachedConfig(prefs);
        if (cached != null) {
            if (!isNewerRelease(cached, BuildConfig.VERSION_CODE, BuildConfig.VERSION_NAME)
                    && BuildConfig.VERSION_CODE >= cached.minRequiredVersionCode) {
                // User already upgraded — clear stale cache
                prefs.setCachedAppReleaseConfigJson("");
                dismissActiveDialog();
            } else if (isMandatoryUpdate(cached)) {
                showUpdateDialog(activity, cached, true);
            }
        }

        // 2. Live check against Cloud Firestore (/app_config/release)
        FirestoreRepository firestore = WeatherRepository.getInstance(activity).getFirestore();
        firestore.fetchAppReleaseConfig(new FirestoreRepository.Callback<CloudModels.AppReleaseConfig>() {
            @Override
            public void onSuccess(@Nullable CloudModels.AppReleaseConfig config) {
                if (activity.isFinishing() || activity.isDestroyed()) return;
                if (config == null) {
                    prefs.setCachedAppReleaseConfigJson("");
                    dismissActiveDialog();
                    return;
                }

                // Persist latest remote policy for offline tamper-resistance
                prefs.setCachedAppReleaseConfigJson(GSON.toJson(config));

                boolean hasNewer = isNewerRelease(config, BuildConfig.VERSION_CODE, BuildConfig.VERSION_NAME);
                boolean mandatory = isMandatoryUpdate(config);

                if (mandatory) {
                    showUpdateDialog(activity, config, true);
                } else if (hasNewer) {
                    if (!optionalPromptDismissedThisSession) {
                        showUpdateDialog(activity, config, false);
                    }
                } else {
                    dismissActiveDialog();
                }
            }

            @Override
            public void onError(String message) {
                // Offline or transient network issue: cached mandatory check above remains active
            }
        });
    }

    /**
     * Compares two semantic version names (e.g. "1.0" vs "1.1", "1.9" vs "1.10", "v2.0" vs "2.0").
     * Returns negative if current < target, 0 if equal/unparseable, positive if current > target.
     */
    public static int compareVersionNames(@Nullable String current, @Nullable String target) {
        if (current == null || target == null) return 0;
        String cleanCurrent = current.trim().replaceFirst("^[vV]", "");
        String cleanTarget = target.trim().replaceFirst("^[vV]", "");
        if (cleanCurrent.isEmpty() || cleanTarget.isEmpty()) return 0;

        String[] a = cleanCurrent.split("[^0-9]+");
        String[] b = cleanTarget.split("[^0-9]+");
        int maxLen = Math.max(a.length, b.length);
        for (int i = 0; i < maxLen; i++) {
            int va = parseSegment(a, i);
            int vb = parseSegment(b, i);
            if (va != vb) {
                return Integer.compare(va, vb);
            }
        }
        return 0;
    }

    private static int parseSegment(@NonNull String[] parts, int index) {
        if (index >= parts.length || parts[index].isEmpty()) return 0;
        try {
            return Integer.parseInt(parts[index]);
        } catch (NumberFormatException ignored) {
            return 0;
        }
    }

    public static boolean isNewerRelease(
            @NonNull CloudModels.AppReleaseConfig config,
            int currentCode,
            @Nullable String currentName
    ) {
        return config.latestVersionCode > currentCode
                || compareVersionNames(currentName, config.latestVersionName) < 0;
    }

    public static boolean isMandatoryUpdate(@NonNull CloudModels.AppReleaseConfig config) {
        return isMandatoryUpdate(config, BuildConfig.VERSION_CODE, BuildConfig.VERSION_NAME);
    }

    public static boolean isMandatoryUpdate(
            @NonNull CloudModels.AppReleaseConfig config,
            int currentCode,
            @Nullable String currentName
    ) {
        boolean belowMin = config.minRequiredVersionCode > currentCode;
        boolean forcedNewer = config.forceUpdate && isNewerRelease(config, currentCode, currentName);
        return belowMin || forcedNewer;
    }

    private void showUpdateDialog(
            @NonNull AppCompatActivity activity,
            @NonNull CloudModels.AppReleaseConfig config,
            boolean mandatory
    ) {
        if (activity.isFinishing() || activity.isDestroyed()) return;

        String targetKey = config.latestVersionCode + ":" + safeTrim(config.latestVersionName);
        // Avoid flickering if the exact same dialog is already visible
        if (activeDialog != null && activeDialog.isShowing()
                && activeDialogMandatory == mandatory
                && targetKey.equals(activeDialogTargetKey)) {
            return;
        }
        dismissActiveDialog();

        boolean isBn = new PreferencesManager(activity).isBengali();
        DialogAppUpdateBinding binding = DialogAppUpdateBinding.inflate(LayoutInflater.from(activity));

        // Badge styling
        if (mandatory) {
            binding.tvUpdateBadge.setText(R.string.update_required_badge);
            binding.tvUpdateBadge.setBackgroundTintList(
                    ColorStateList.valueOf(ContextCompat.getColor(activity, R.color.admin_kpi_alert_bg)));
            binding.tvUpdateBadge.setTextColor(
                    ContextCompat.getColor(activity, R.color.admin_kpi_alert_text));
        } else {
            binding.tvUpdateBadge.setText(R.string.update_available_badge);
            binding.tvUpdateBadge.setBackgroundTintList(
                    ColorStateList.valueOf(ContextCompat.getColor(activity, R.color.admin_kpi_pill_bg)));
            binding.tvUpdateBadge.setTextColor(
                    ContextCompat.getColor(activity, R.color.admin_kpi_pill_text));
        }

        // Title
        String customTitle = isBn ? safeTrim(config.titleBn) : safeTrim(config.titleEn);
        if (!customTitle.isEmpty()) {
            binding.tvUpdateTitle.setText(customTitle);
        } else {
            binding.tvUpdateTitle.setText(mandatory
                    ? R.string.update_required_title
                    : R.string.update_available_title);
        }

        // Version comparison pill
        String currentName = BuildConfig.VERSION_NAME != null ? BuildConfig.VERSION_NAME : "1.0";
        String targetName = safeTrim(config.latestVersionName).isEmpty()
                ? (config.latestVersionCode + ".0")
                : config.latestVersionName.trim();
        binding.tvUpdateVersions.setText(isBn
                ? ("বর্তমান v" + toBanglaDigits(currentName) + "  →  নতুন v" + toBanglaDigits(targetName))
                : ("Current v" + currentName + "  →  Latest v" + targetName));

        // Release notes
        String customMsg = isBn ? safeTrim(config.messageBn) : safeTrim(config.messageEn);
        if (customMsg.isEmpty()) {
            customMsg = isBn
                    ? "নতুন ফিচার ও উন্নত অভিজ্ঞতার জন্য অ্যাপটি আপডেট করা প্রয়োজন।"
                    : "Please update to the latest version for new features and improvements.";
        }
        binding.tvUpdateMessage.setText(customMsg);

        // Download button -> opens official website / APK download link in browser
        String downloadUrl = safeTrim(config.downloadUrl);
        if (!downloadUrl.startsWith("https://") && !downloadUrl.startsWith("http://")) {
            downloadUrl = "https://kwb.pro.bd";
        }
        final String safeUrl = downloadUrl;
        binding.btnUpdateNow.setOnClickListener(v -> openDownloadLink(activity, safeUrl));

        // Secondary button
        if (mandatory) {
            binding.btnUpdateSecondary.setText(R.string.update_btn_exit);
            binding.btnUpdateSecondary.setOnClickListener(v -> {
                dismissActiveDialog();
                activity.finishAffinity();
            });
        } else {
            binding.btnUpdateSecondary.setText(R.string.update_btn_later);
            binding.btnUpdateSecondary.setOnClickListener(v -> {
                optionalPromptDismissedThisSession = true;
                dismissActiveDialog();
            });
        }

        Dialog dialog = new Dialog(activity);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(binding.getRoot());
        dialog.setCancelable(!mandatory);
        dialog.setCanceledOnTouchOutside(!mandatory);

        if (mandatory) {
            // Back press exits app completely — cannot bypass the mandatory update wall
            dialog.setOnKeyListener((d, keyCode, event) -> {
                if (keyCode == KeyEvent.KEYCODE_BACK && event.getAction() == KeyEvent.ACTION_UP) {
                    dismissActiveDialog();
                    activity.finishAffinity();
                    return true;
                }
                return false;
            });
        }

        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            int horizontalMarginPx = Math.round(24 * activity.getResources().getDisplayMetrics().density);
            int width = Math.min(
                    activity.getResources().getDisplayMetrics().widthPixels - (horizontalMarginPx * 2),
                    Math.round(420 * activity.getResources().getDisplayMetrics().density)
            );
            window.setLayout(width, WindowManager.LayoutParams.WRAP_CONTENT);
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            window.setDimAmount(mandatory ? 0.72f : 0.55f);
        }

        activeDialog = dialog;
        activeDialogMandatory = mandatory;
        activeDialogTargetKey = targetKey;
        dialog.show();
    }

    private void openDownloadLink(@NonNull AppCompatActivity activity, @NonNull String url) {
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            activity.startActivity(intent);
        } catch (ActivityNotFoundException | IllegalArgumentException e) {
            Toast.makeText(activity,
                    activity.getString(R.string.update_open_link_error, url),
                    Toast.LENGTH_LONG).show();
        }
    }

    public void dismissActiveDialog() {
        if (activeDialog != null) {
            try {
                if (activeDialog.isShowing()) {
                    activeDialog.dismiss();
                }
            } catch (Exception ignored) {
            }
            activeDialog = null;
        }
        activeDialogMandatory = false;
        activeDialogTargetKey = null;
    }

    @Nullable
    private CloudModels.AppReleaseConfig readCachedConfig(@NonNull PreferencesManager prefs) {
        String raw = prefs.getCachedAppReleaseConfigJson();
        if (raw == null || raw.trim().isEmpty()) return null;
        try {
            return GSON.fromJson(raw, CloudModels.AppReleaseConfig.class);
        } catch (Exception ignored) {
            return null;
        }
    }

    @NonNull
    private String safeTrim(@Nullable String s) {
        return s == null ? "" : s.trim();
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
}
