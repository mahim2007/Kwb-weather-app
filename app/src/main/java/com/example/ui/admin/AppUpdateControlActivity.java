package com.example.ui.admin;

import android.app.Dialog;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
import android.os.Bundle;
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
import com.example.databinding.ActivityAppUpdateControlBinding;
import com.example.databinding.DialogAppUpdateBinding;
import com.example.ui.common.AppUpdateManager;
import com.example.ui.common.UiInsetsHelper;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

/**
 * Admin console for remote app release & mandatory update enforcement.
 * Writes to /app_config/release in Cloud Firestore (Admin/Super Admin only).
 */
public class AppUpdateControlActivity extends AppCompatActivity {

    private ActivityAppUpdateControlBinding binding;
    private FirestoreRepository firestore;
    private boolean isBn = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityAppUpdateControlBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        UiInsetsHelper.enableAndApplyInsets(this, binding.rootLayout);

        isBn = new PreferencesManager(this).isBengali();
        firestore = WeatherRepository.getInstance(this).getFirestore();

        binding.toolbar.setNavigationOnClickListener(v -> finish());
        applyLocalizedLabels();

        if (!firestore.isSignedIn()) {
            denyAccess();
            return;
        }

        // Verify Admin or Super Admin role before enabling write actions
        binding.btnSaveReleaseConfig.setEnabled(false);
        firestore.fetchUserRole(new FirestoreRepository.Callback<String>() {
            @Override
            public void onSuccess(String role) {
                if (isFinishing() || isDestroyed()) return;
                if (!com.example.ui.common.RolePermissionManager.hasPermission(
                        AppUpdateControlActivity.this, role,
                        com.example.ui.common.RolePermissionManager.PERM_MANAGE_APP_UPDATES)) {
                    denyAccess();
                    return;
                }
                binding.btnSaveReleaseConfig.setEnabled(true);
                loadCurrentConfig();
            }

            @Override
            public void onError(String message) {
                if (!isFinishing() && !isDestroyed()) denyAccess();
            }
        });

        binding.btnTestLink.setOnClickListener(v -> {
            String url = getText(binding.etDownloadUrl);
            if (!url.startsWith("https://") && !url.startsWith("http://")) {
                Toast.makeText(this,
                        isBn ? "সঠিক https:// লিংক দিন।" : "Enter a valid https:// URL.",
                        Toast.LENGTH_SHORT).show();
                return;
            }
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
            } catch (Exception e) {
                Toast.makeText(this,
                        getString(R.string.update_open_link_error, url),
                        Toast.LENGTH_LONG).show();
            }
        });

        binding.btnPreviewPopup.setOnClickListener(v -> showPreviewDialog());
        binding.btnSaveReleaseConfig.setOnClickListener(v -> attemptSaveConfig());
    }

    private void applyLocalizedLabels() {
        binding.tvStatusPill.setText(isBn ? "রিমোট আপডেট কন্ট্রোল" : "REMOTE RELEASE POLICY");
        binding.tvInstalledVersion.setText(isBn
                ? ("আপনার ফোনের ভার্সন: v" + BuildConfig.VERSION_NAME + " (কোড " + BuildConfig.VERSION_CODE + ")")
                : ("Installed App: v" + BuildConfig.VERSION_NAME + " (Code " + BuildConfig.VERSION_CODE + ")"));
        binding.tvCloudStatusDesc.setText(isBn
                ? "ক্লাউড আপডেট পলিসি লোড হচ্ছে..."
                : "Loading active cloud release policy...");

        binding.tvVersionSectionTitle.setText(isBn ? "ভার্সন ও বাধ্যতামূলক নিয়ম" : "Version & Enforcement Policy");
        binding.tilLatestCode.setHint(isBn ? "নতুন ভার্সন কোড (যেমন 2)" : "Latest Version Code (e.g. 2)");
        binding.tilLatestCode.setHelperText(isBn
                ? "পুরোনো v1.0 (কোড 1) APK-এ পপআপ পাঠাতে কমপক্ষে 2 দিন।"
                : "Set at least 2 so older v1.0 (code 1) APKs receive the update popup.");
        binding.tilLatestName.setHint(isBn ? "ভার্সন নাম (যেমন 1.1)" : "Version Name (e.g. 1.1)");
        binding.tilMinCode.setHint(isBn ? "ন্যূনতম বাধ্যতামূলক ভার্সন কোড" : "Minimum Required Version Code");
        binding.tilMinCode.setHelperText(isBn
                ? "যাদের ভার্সন কোড এর কম, তাদের অ্যাপ আপডেট না করা পর্যন্ত চলবে না।"
                : "Users below this versionCode are blocked until they install the update.");

        binding.tvForceTitle.setText(isBn ? "বাধ্যতামূলক আপডেট (Force Update)" : "Mandatory Force Update");
        binding.tvForceDesc.setText(isBn
                ? "চালু থাকলে পুরোনো ভার্সন ব্যবহারকারীরা পপআপ বন্ধ করতে পারবেন না।"
                : "Blocks older versions with a non-dismissible popup until updated.");

        binding.tvLinkSectionTitle.setText(isBn ? "ওয়েবসাইট / APK ডাউনলোড লিংক" : "Website / APK Download Link");
        binding.tilDownloadUrl.setHint(isBn ? "ডাউনলোড URL (https://kwb.pro.bd)" : "Download URL (https://kwb.pro.bd)");
        binding.btnTestLink.setText(isBn ? "লিংক টেস্ট করুন" : "Test Link");

        binding.tvMsgSectionTitle.setText(isBn ? "পপআপ বার্তা (রিলিজ নোট)" : "Popup Message (Release Notes)");
        binding.tilMsgBn.setHint(isBn ? "বাংলা বার্তা" : "Bengali Message");
        binding.tilMsgEn.setHint(isBn ? "ইংরেজি বার্তা" : "English Message");

        binding.btnPreviewPopup.setText(isBn ? "পপআপ প্রিভিউ দেখুন" : "Preview Update Popup");
        binding.btnSaveReleaseConfig.setText(isBn ? "সংরক্ষণ ও লাইভ চালু করুন" : "Save & Publish Live");
    }

    private void loadCurrentConfig() {
        firestore.fetchAppReleaseConfig(true, new FirestoreRepository.Callback<CloudModels.AppReleaseConfig>() {
            @Override
            public void onSuccess(@Nullable CloudModels.AppReleaseConfig cfg) {
                if (isFinishing() || isDestroyed()) return;
                if (cfg == null) {
                    binding.tvCloudStatusDesc.setText(isBn
                            ? "বর্তমানে কোনো আপডেট পপআপ চালু নেই (v" + BuildConfig.VERSION_NAME + " স্বাভাবিকভাবে চলছে)।"
                            : "No update prompt is active yet (v" + BuildConfig.VERSION_NAME + " running normally).");
                    binding.etLatestCode.setText(String.valueOf(BuildConfig.VERSION_CODE));
                    binding.etLatestName.setText(BuildConfig.VERSION_NAME);
                    binding.etMinCode.setText(String.valueOf(BuildConfig.VERSION_CODE));
                    binding.switchForceUpdate.setChecked(false);
                    binding.etDownloadUrl.setText("https://kwb.pro.bd");
                    binding.etMsgBn.setText("কাকতাড়ুয়ার নতুন ভার্সন প্রকাশিত হয়েছে। নিরবচ্ছিন্ন ও নির্ভুল আবহাওয়া সেবার জন্য এখনই নতুন ভার্সন ডাউনলোড করে আপডেট করুন।");
                    binding.etMsgEn.setText("A new version of Kaktarua is now available. Please download and install the latest release for uninterrupted weather service.");
                } else {
                    updateCloudStatusBanner(cfg);
                    binding.etLatestCode.setText(String.valueOf(cfg.latestVersionCode));
                    binding.etLatestName.setText(cfg.latestVersionName != null ? cfg.latestVersionName : "");
                    binding.etMinCode.setText(String.valueOf(cfg.minRequiredVersionCode));
                    binding.switchForceUpdate.setChecked(cfg.forceUpdate);
                    binding.etDownloadUrl.setText(cfg.downloadUrl != null ? cfg.downloadUrl : "https://kwb.pro.bd");
                    binding.etMsgBn.setText(cfg.messageBn != null ? cfg.messageBn : "");
                    binding.etMsgEn.setText(cfg.messageEn != null ? cfg.messageEn : "");
                }
            }

            @Override
            public void onError(String message) {
                if (isFinishing() || isDestroyed()) return;
                binding.tvCloudStatusDesc.setText(isBn
                        ? "ক্লাউড পলিসি লোড করা যায়নি। নিচে নতুন পলিসি সেট করে সংরক্ষণ করুন।"
                        : "Could not load existing policy. Configure below and save.");
            }
        });
    }

    private void updateCloudStatusBanner(@NonNull CloudModels.AppReleaseConfig cfg) {
        String mode = cfg.forceUpdate
                ? (isBn ? "বাধ্যতামূলক (অ্যাপ ব্লক)" : "Mandatory (Blocking)")
                : (isBn ? "ঐচ্ছিক রিমাইন্ডার" : "Optional Reminder");
        binding.tvCloudStatusDesc.setText(isBn
                ? ("লাইভ পলিসি: v" + cfg.latestVersionName + " (কোড " + cfg.latestVersionCode
                + ") • ন্যূনতম কোড " + cfg.minRequiredVersionCode + " • " + mode)
                : ("Live Policy: v" + cfg.latestVersionName + " (Code " + cfg.latestVersionCode
                + ") • Min Code " + cfg.minRequiredVersionCode + " • " + mode));
    }

    @Nullable
    private CloudModels.AppReleaseConfig buildAndValidateConfig() {
        int latestCode;
        int minCode;
        try {
            latestCode = Integer.parseInt(getText(binding.etLatestCode));
            minCode = Integer.parseInt(getText(binding.etMinCode));
        } catch (NumberFormatException e) {
            Toast.makeText(this,
                    isBn ? "সঠিক সংখ্যায় ভার্সন কোড দিন (যেমন 1, 2, 3)।"
                            : "Enter valid numeric version codes (e.g. 1, 2, 3).",
                    Toast.LENGTH_SHORT).show();
            return null;
        }

        if (latestCode < 1 || minCode < 1) {
            Toast.makeText(this,
                    isBn ? "ভার্সন কোড কমপক্ষে ১ হতে হবে।" : "Version code must be at least 1.",
                    Toast.LENGTH_SHORT).show();
            return null;
        }
        if (minCode > latestCode) {
            Toast.makeText(this,
                    isBn ? "ন্যূনতম ভার্সন কোড সর্বশেষ ভার্সন কোডের চেয়ে বড় হতে পারবে না।"
                            : "Minimum required code cannot be higher than latest version code.",
                    Toast.LENGTH_LONG).show();
            return null;
        }

        String latestName = getText(binding.etLatestName);
        if (latestName.isEmpty()) latestName = latestCode + ".0";

        String url = getText(binding.etDownloadUrl);
        if (!url.startsWith("https://") && !url.startsWith("http://")) {
            Toast.makeText(this,
                    isBn ? "ডাউনলোড লিংক অবশ্যই https:// দিয়ে শুরু হতে হবে।"
                            : "Download URL must start with https://",
                    Toast.LENGTH_LONG).show();
            return null;
        }

        String msgBn = getText(binding.etMsgBn);
        String msgEn = getText(binding.etMsgEn);
        if (msgBn.isEmpty() || msgEn.isEmpty()) {
            Toast.makeText(this,
                    isBn ? "বাংলা ও ইংরেজি উভয় বার্তা লিখুন।" : "Please fill both Bengali and English messages.",
                    Toast.LENGTH_SHORT).show();
            return null;
        }

        CloudModels.AppReleaseConfig cfg = new CloudModels.AppReleaseConfig();
        cfg.latestVersionCode = latestCode;
        cfg.minRequiredVersionCode = minCode;
        cfg.latestVersionName = latestName;
        cfg.forceUpdate = binding.switchForceUpdate.isChecked();
        cfg.downloadUrl = url;
        cfg.messageBn = msgBn;
        cfg.messageEn = msgEn;
        return cfg;
    }

    private void attemptSaveConfig() {
        CloudModels.AppReleaseConfig cfg = buildAndValidateConfig();
        if (cfg == null) return;

        // Guardrail: Older v1.0 (versionCode = 1) APKs compare strictly by integer versionCode > 1.
        // If Admin bumps version name (e.g. 1.1) or turns on Force Update while leaving code at 1,
        // warn clearly and offer a 1-tap fix to set code = 2 so all old APKs immediately get the popup.
        boolean versionNameIsNewerThanV1 = AppUpdateManager.compareVersionNames("1.0", cfg.latestVersionName) < 0;
        if (cfg.latestVersionCode <= 1 && (cfg.forceUpdate || versionNameIsNewerThanV1)) {
            int suggestedCode = Math.max(2, BuildConfig.VERSION_CODE);
            new MaterialAlertDialogBuilder(this)
                    .setTitle(isBn ? "ভার্সন কোড ১ থাকলে পুরোনো APK পপআপ পাবে না" : "Old APKs Won't Trigger on Code 1")
                    .setMessage(isBn
                            ? ("আগের ইনস্টল করা v1.0 অ্যাপগুলোর ভার্সন কোড ১। তাই 'নতুন ভার্সন কোড' ১ থাকলে পুরোনো ব্যবহারকারীরা আপডেট পপআপ পাবেন না।\n\n"
                            + "কোড স্বয়ংক্রিয়ভাবে " + suggestedCode + " করে পাবলিশ করবেন?")
                            : ("Already installed v1.0 APKs have versionCode 1 and only trigger the update dialog when Latest Version Code is greater than 1.\n\n"
                            + "Auto-set version code to " + suggestedCode + " and publish?"))
                    .setNegativeButton(isBn ? "নিজে এডিট করব" : "Edit Manually", null)
                    .setPositiveButton(isBn
                            ? ("কোড " + suggestedCode + " করে পাবলিশ করুন")
                            : ("Set Code " + suggestedCode + " & Publish"), (d, w) -> {
                        cfg.latestVersionCode = suggestedCode;
                        if (cfg.forceUpdate && cfg.minRequiredVersionCode < suggestedCode) {
                            cfg.minRequiredVersionCode = suggestedCode;
                        }
                        binding.etLatestCode.setText(String.valueOf(cfg.latestVersionCode));
                        binding.etMinCode.setText(String.valueOf(cfg.minRequiredVersionCode));
                        confirmAndPublish(cfg);
                    })
                    .show();
            return;
        }

        confirmAndPublish(cfg);
    }

    private void confirmAndPublish(@NonNull CloudModels.AppReleaseConfig cfg) {
        boolean willBlockCurrentDevice = AppUpdateManager.isMandatoryUpdate(cfg);

        if (willBlockCurrentDevice) {
            new MaterialAlertDialogBuilder(this)
                    .setTitle(isBn ? "বাধ্যতামূলক আপডেট চালু করবেন?" : "Activate Mandatory Force Update?")
                    .setMessage(isBn
                            ? ("এটি চালু করলে v" + BuildConfig.VERSION_NAME
                            + " (কোড " + BuildConfig.VERSION_CODE + ") ব্যবহারকারী সকলের ফোনে (আপনার ফোনসহ) "
                            + "বাধ্যতামূলক আপডেট পপআপ দেখাবে এবং নতুন v" + cfg.latestVersionName
                            + " ইনস্টল না করা পর্যন্ত অ্যাপ চলবে না।\n\n"
                            + "ওয়েবসাইটে নতুন APK আপলোড করা শেষ হলে নিশ্চিত করুন।")
                            : ("Publishing this policy will block all v" + BuildConfig.VERSION_NAME
                            + " (code " + BuildConfig.VERSION_CODE + ") installations—including this device—until v"
                            + cfg.latestVersionName + " is installed.\n\n"
                            + "Confirm only after uploading the new release APK to your website."))
                    .setNegativeButton(android.R.string.cancel, null)
                    .setPositiveButton(isBn ? "হ্যাঁ, চালু করুন" : "Publish Now", (d, w) -> publishConfig(cfg))
                    .show();
        } else {
            publishConfig(cfg);
        }
    }

    private void publishConfig(@NonNull CloudModels.AppReleaseConfig cfg) {
        binding.btnSaveReleaseConfig.setEnabled(false);
        firestore.saveAppReleaseConfig(cfg, new FirestoreRepository.Callback<Void>() {
            @Override
            public void onSuccess(Void data) {
                if (isFinishing() || isDestroyed()) return;
                binding.btnSaveReleaseConfig.setEnabled(true);
                updateCloudStatusBanner(cfg);
                Toast.makeText(AppUpdateControlActivity.this,
                        isBn ? "আপডেট পলিসি সফলভাবে লাইভ হয়েছে!" : "App update policy published live!",
                        Toast.LENGTH_LONG).show();
            }

            @Override
            public void onError(String message) {
                if (isFinishing() || isDestroyed()) return;
                binding.btnSaveReleaseConfig.setEnabled(true);
                Toast.makeText(AppUpdateControlActivity.this, message, Toast.LENGTH_LONG).show();
            }
        });
    }

    private void showPreviewDialog() {
        CloudModels.AppReleaseConfig cfg = buildAndValidateConfig();
        if (cfg == null) return;

        boolean mandatory = cfg.forceUpdate || cfg.minRequiredVersionCode > BuildConfig.VERSION_CODE;
        DialogAppUpdateBinding preview = DialogAppUpdateBinding.inflate(LayoutInflater.from(this));

        if (mandatory) {
            preview.tvUpdateBadge.setText(R.string.update_required_badge);
            preview.tvUpdateBadge.setBackgroundTintList(
                    ColorStateList.valueOf(ContextCompat.getColor(this, R.color.admin_kpi_alert_bg)));
            preview.tvUpdateBadge.setTextColor(ContextCompat.getColor(this, R.color.admin_kpi_alert_text));
            preview.tvUpdateTitle.setText(R.string.update_required_title);
        } else {
            preview.tvUpdateBadge.setText(R.string.update_available_badge);
            preview.tvUpdateBadge.setBackgroundTintList(
                    ColorStateList.valueOf(ContextCompat.getColor(this, R.color.admin_kpi_pill_bg)));
            preview.tvUpdateBadge.setTextColor(ContextCompat.getColor(this, R.color.admin_kpi_pill_text));
            preview.tvUpdateTitle.setText(R.string.update_available_title);
        }

        preview.tvUpdateVersions.setText(isBn
                ? ("বর্তমান v" + BuildConfig.VERSION_NAME + "  →  নতুন v" + cfg.latestVersionName)
                : ("Current v" + BuildConfig.VERSION_NAME + "  →  Latest v" + cfg.latestVersionName));
        preview.tvUpdateMessage.setText(isBn ? cfg.messageBn : cfg.messageEn);

        Dialog dialog = new Dialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(preview.getRoot());
        dialog.setCancelable(true);

        preview.btnUpdateNow.setOnClickListener(v -> {
            dialog.dismiss();
            Toast.makeText(this,
                    (isBn ? "প্রিভিউ লিংক: " : "Preview link: ") + cfg.downloadUrl,
                    Toast.LENGTH_SHORT).show();
        });
        preview.btnUpdateSecondary.setText(isBn ? "প্রিভিউ বন্ধ করুন" : "Close Preview");
        preview.btnUpdateSecondary.setOnClickListener(v -> dialog.dismiss());

        Window w = dialog.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            int margin = Math.round(24 * getResources().getDisplayMetrics().density);
            int width = Math.min(
                    getResources().getDisplayMetrics().widthPixels - (margin * 2),
                    Math.round(420 * getResources().getDisplayMetrics().density)
            );
            w.setLayout(width, WindowManager.LayoutParams.WRAP_CONTENT);
        }
        dialog.show();
    }

    @NonNull
    private String getText(@Nullable com.google.android.material.textfield.TextInputEditText et) {
        return (et != null && et.getText() != null) ? et.getText().toString().trim() : "";
    }

    private void denyAccess() {
        Toast.makeText(this, R.string.access_denied, Toast.LENGTH_LONG).show();
        finish();
    }
}
