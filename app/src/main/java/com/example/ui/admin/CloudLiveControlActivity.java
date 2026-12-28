package com.example.ui.admin;

import android.content.res.ColorStateList;
import android.os.Bundle;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import com.example.R;
import com.example.data.firebase.FirestoreRepository;
import com.example.data.model.CloudModels;
import com.example.data.prefs.PreferencesManager;
import com.example.data.repository.WeatherRepository;
import com.example.databinding.ActivityCloudLiveControlBinding;
import com.example.ui.common.UiInsetsHelper;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

/**
 * Admin & Super Admin Real-Time Cloud Live Control Console.
 * Updates /app_config/live_control in Firestore — changes push immediately to all active
 * users (15,000+) within ~1 second without requiring an APK rebuild:
 *  - Emergency Global Kill-Switch (pause/resume entire app; Admins always bypass)
 *  - Live Home Announcement / Notice Banner
 *  - Instant Feature Toggles (AI, Community Beta Unlock, Seed & Nursery Beta Unlock, Cards, Agri, Radar)
 *  - Dynamic Cloud Download/Website URLs & Extra OTA Live Radar Tab
 */
public class CloudLiveControlActivity extends AppCompatActivity {

    private ActivityCloudLiveControlBinding binding;
    private FirestoreRepository firestore;
    private boolean isBn = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityCloudLiveControlBinding.inflate(getLayoutInflater());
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

        binding.btnPublishLiveControl.setEnabled(false);
        firestore.fetchUserRole(new FirestoreRepository.Callback<String>() {
            @Override
            public void onSuccess(String role) {
                if (isFinishing() || isDestroyed()) return;
                if (!com.example.ui.common.RolePermissionManager.hasPermission(
                        CloudLiveControlActivity.this, role,
                        com.example.ui.common.RolePermissionManager.PERM_MANAGE_LIVE_CONTROL)) {
                    denyAccess();
                    return;
                }
                binding.btnPublishLiveControl.setEnabled(true);
                loadCurrentConfig();
            }

            @Override
            public void onError(String message) {
                if (!isFinishing() && !isDestroyed()) denyAccess();
            }
        });

        binding.btnPublishLiveControl.setOnClickListener(v -> attemptPublish());
    }

    private void applyLocalizedLabels() {
        binding.tvLiveSyncHint.setText(isBn
                ? "এখান থেকে পরিবর্তন করলে APK আপডেট ছাড়াই ১ সেকেন্ডে সব ব্যবহারকারীর অ্যাপে কার্যকর হবে।"
                : "Changes published here take effect live within ~1 second across all users — no APK update needed.");

        binding.tilShutdownTitleBn.setHint(isBn ? "অ্যাপ বন্ধের শিরোনাম (বাংলা)" : "Shutdown Title (Bengali)");
        binding.tilShutdownMsgBn.setHint(isBn ? "অ্যাপ বন্ধের বার্তা (বাংলা)" : "Shutdown Message (Bengali)");
        binding.tilShutdownTitleEn.setHint(isBn ? "অ্যাপ বন্ধের শিরোনাম (English)" : "Shutdown Title (English)");
        binding.tilShutdownMsgEn.setHint(isBn ? "অ্যাপ বন্ধের বার্তা (English)" : "Shutdown Message (English)");
        binding.tilShutdownSupportUrl.setHint(isBn ? "ওয়েবসাইট / সাপোর্ট লিংক (ঐচ্ছিক https://)" : "Support / Website URL (optional https://)");

        binding.tvBannerSectionTitle.setText(isBn ? "হোম লাইভ নোটিশ ব্যানার" : "Live Home Notice Banner");
        binding.tilBannerTitleBn.setHint(isBn ? "নোটিশ শিরোনাম (বাংলা)" : "Banner Title (Bengali)");
        binding.tilBannerBodyBn.setHint(isBn ? "নোটিশ বিস্তারিত (বাংলা)" : "Banner Message (Bengali)");
        binding.tilBannerTitleEn.setHint(isBn ? "নোটিশ শিরোনাম (English)" : "Banner Title (English)");
        binding.tilBannerBodyEn.setHint(isBn ? "নোটিশ বিস্তারিত (English)" : "Banner Message (English)");
        binding.tilBannerUrl.setHint(isBn ? "ব্যানার ট্যাপ লিংক (ঐচ্ছিক https://)" : "Banner Click URL (optional https://)");

        binding.tvFeaturesSectionTitle.setText(isBn
                ? "তাৎক্ষণিক ফিচার কন্ট্রোল (চালু / বন্ধ)"
                : "Instant Feature Toggles (On / Off)");

        binding.tvLinksSectionTitle.setText(isBn
                ? "ক্লাউড লিংক ও অতিরিক্ত লাইভ রাডার"
                : "Dynamic Cloud URLs & Extra OTA Radar");
        binding.tilCloudDownloadUrl.setHint(isBn ? "অ্যাপ ডাউনলোড লিংক (ডিফল্ট https://kwb.pro.bd)" : "App Download URL (default https://kwb.pro.bd)");
        binding.tilCloudWebsiteUrl.setHint(isBn ? "ওয়েবসাইট লিংক (ডিফল্ট https://kaktarua.org)" : "Website URL (default https://kaktarua.org)");
        binding.switchCustomRadar.setText(isBn ? "অতিরিক্ত ক্লাউড রাডার / স্যাটেলাইট ট্যাব চালু করুন" : "Enable Extra Cloud Radar / Satellite Tab");
        binding.tilCustomRadarBn.setHint(isBn ? "রাডার ট্যাবের নাম (বাংলা)" : "Extra Radar Label (Bengali)");
        binding.tilCustomRadarEn.setHint(isBn ? "রাডার ট্যাবের নাম (English)" : "Extra Radar Label (English)");
        binding.tilCustomRadarUrl.setHint(isBn ? "রাডার / স্যাটেলাইট URL (https://...)" : "Extra Radar / Satellite URL (https://...)");
    }

    private void loadCurrentConfig() {
        firestore.fetchAppLiveControl(new FirestoreRepository.Callback<CloudModels.AppLiveControlConfig>() {
            @Override
            public void onSuccess(CloudModels.AppLiveControlConfig cfg) {
                if (isFinishing() || isDestroyed()) return;
                bindConfigToForm(cfg != null ? cfg : new CloudModels.AppLiveControlConfig());
            }

            @Override
            public void onError(String message) {
                if (isFinishing() || isDestroyed()) return;
                bindConfigToForm(new CloudModels.AppLiveControlConfig());
            }
        });
    }

    private void bindConfigToForm(@NonNull CloudModels.AppLiveControlConfig cfg) {
        updateStatusBadge(cfg.appShutdownEnabled);

        binding.switchAppShutdown.setChecked(cfg.appShutdownEnabled);
        binding.etShutdownTitleBn.setText(safe(cfg.shutdownTitleBn, "সেবা সাময়িকভাবে বন্ধ রয়েছে"));
        binding.etShutdownMsgBn.setText(safe(cfg.shutdownMessageBn,
                "রক্ষণাবেক্ষণ বা জরুরি আপডেটের জন্য Kaktarua WeatherBird অ্যাপটি সাময়িকভাবে বন্ধ রাখা হয়েছে। অনুগ্রহ করে কিছুক্ষণ পর আবার চেষ্টা করুন।"));
        binding.etShutdownTitleEn.setText(safe(cfg.shutdownTitleEn, "Service Temporarily Paused"));
        binding.etShutdownMsgEn.setText(safe(cfg.shutdownMessageEn,
                "Kaktarua WeatherBird is temporarily paused for maintenance. Please check back shortly."));
        binding.etShutdownSupportUrl.setText(safe(cfg.shutdownSupportUrl, "https://kaktarua.org"));

        binding.switchBannerEnabled.setChecked(cfg.bannerEnabled);
        if ("EMERGENCY".equalsIgnoreCase(cfg.bannerSeverity)) {
            binding.toggleBannerSeverity.check(R.id.btn_sev_emergency);
        } else if ("WARNING".equalsIgnoreCase(cfg.bannerSeverity)) {
            binding.toggleBannerSeverity.check(R.id.btn_sev_warning);
        } else {
            binding.toggleBannerSeverity.check(R.id.btn_sev_info);
        }
        binding.etBannerTitleBn.setText(cfg.bannerTitleBn != null ? cfg.bannerTitleBn : "");
        binding.etBannerBodyBn.setText(cfg.bannerBodyBn != null ? cfg.bannerBodyBn : "");
        binding.etBannerTitleEn.setText(cfg.bannerTitleEn != null ? cfg.bannerTitleEn : "");
        binding.etBannerBodyEn.setText(cfg.bannerBodyEn != null ? cfg.bannerBodyEn : "");
        binding.etBannerUrl.setText(cfg.bannerActionUrl != null ? cfg.bannerActionUrl : "");

        binding.switchFeatAi.setChecked(cfg.aiAssistantEnabled);
        binding.switchFeatCommunity.setChecked(cfg.communityReportsEnabled);
        binding.switchFeatSeedNursery.setChecked(cfg.seedNurseryEnabled);
        binding.switchFeatCards.setChecked(cfg.weatherCardsEnabled);
        binding.switchFeatAgri.setChecked(cfg.agricultureEnabled);
        binding.switchFeatRadar.setChecked(cfg.radarMapEnabled);

        binding.etCloudDownloadUrl.setText(safe(cfg.appDownloadUrl, "https://kwb.pro.bd"));
        binding.etCloudWebsiteUrl.setText(safe(cfg.websiteUrl, "https://kaktarua.org"));

        binding.switchCustomRadar.setChecked(cfg.customRadarEnabled);
        binding.etCustomRadarBn.setText(cfg.customRadarNameBn != null ? cfg.customRadarNameBn : "");
        binding.etCustomRadarEn.setText(cfg.customRadarNameEn != null ? cfg.customRadarNameEn : "");
        binding.etCustomRadarUrl.setText(cfg.customRadarUrl != null ? cfg.customRadarUrl : "");
    }

    private void updateStatusBadge(boolean shutdownEnabled) {
        if (shutdownEnabled) {
            binding.tvLiveStatusBadge.setText(R.string.live_ctrl_status_paused);
            binding.tvLiveStatusBadge.setBackgroundTintList(
                    ColorStateList.valueOf(ContextCompat.getColor(this, R.color.admin_kpi_alert_bg)));
            binding.tvLiveStatusBadge.setTextColor(ContextCompat.getColor(this, R.color.admin_kpi_alert_text));
        } else {
            binding.tvLiveStatusBadge.setText(R.string.live_ctrl_status_online);
            binding.tvLiveStatusBadge.setBackgroundTintList(
                    ColorStateList.valueOf(ContextCompat.getColor(this, R.color.admin_kpi_ok_bg)));
            binding.tvLiveStatusBadge.setTextColor(ContextCompat.getColor(this, R.color.admin_kpi_ok_text));
        }
    }

    private void attemptPublish() {
        CloudModels.AppLiveControlConfig cfg = buildConfigFromForm();
        if (cfg == null) return;

        if (cfg.appShutdownEnabled) {
            new MaterialAlertDialogBuilder(this)
                    .setTitle(isBn ? "সবার জন্য অ্যাপ বন্ধ করবেন?" : "Shut Down App for All Users?")
                    .setMessage(isBn
                            ? "এটি প্রকাশ করলে তাৎক্ষণিকভাবে সব সাধারণ ব্যবহারকারীর অ্যাপ বন্ধ হয়ে যাবে এবং আপনার দেওয়া বার্তাটি দেখাবে।\n\nআপনি (Admin / Super Admin) সবসময় প্রবেশ করে আবার অ্যাপ চালু করতে পারবেন।"
                            : "Publishing with Kill-Switch ON will immediately pause the app for all regular users and show your custom notice.\n\nYou (Admin / Super Admin) will still have full access to turn the app back on anytime.")
                    .setNegativeButton(android.R.string.cancel, null)
                    .setPositiveButton(isBn ? "হ্যাঁ, অ্যাপ বন্ধ করুন" : "Confirm Shutdown", (d, w) -> publishToCloud(cfg))
                    .show();
        } else {
            publishToCloud(cfg);
        }
    }

    @Nullable
    private CloudModels.AppLiveControlConfig buildConfigFromForm() {
        CloudModels.AppLiveControlConfig cfg = new CloudModels.AppLiveControlConfig();
        cfg.appShutdownEnabled = binding.switchAppShutdown.isChecked();
        cfg.shutdownTitleBn = getText(binding.etShutdownTitleBn);
        cfg.shutdownMessageBn = getText(binding.etShutdownMsgBn);
        cfg.shutdownTitleEn = getText(binding.etShutdownTitleEn);
        cfg.shutdownMessageEn = getText(binding.etShutdownMsgEn);
        cfg.shutdownSupportUrl = getText(binding.etShutdownSupportUrl);

        cfg.bannerEnabled = binding.switchBannerEnabled.isChecked();
        int sevId = binding.toggleBannerSeverity.getCheckedButtonId();
        if (sevId == R.id.btn_sev_emergency) cfg.bannerSeverity = "EMERGENCY";
        else if (sevId == R.id.btn_sev_warning) cfg.bannerSeverity = "WARNING";
        else cfg.bannerSeverity = "INFO";
        cfg.bannerTitleBn = getText(binding.etBannerTitleBn);
        cfg.bannerBodyBn = getText(binding.etBannerBodyBn);
        cfg.bannerTitleEn = getText(binding.etBannerTitleEn);
        cfg.bannerBodyEn = getText(binding.etBannerBodyEn);
        cfg.bannerActionUrl = getText(binding.etBannerUrl);

        cfg.aiAssistantEnabled = binding.switchFeatAi.isChecked();
        cfg.communityReportsEnabled = binding.switchFeatCommunity.isChecked();
        cfg.seedNurseryEnabled = binding.switchFeatSeedNursery.isChecked();
        cfg.weatherCardsEnabled = binding.switchFeatCards.isChecked();
        cfg.agricultureEnabled = binding.switchFeatAgri.isChecked();
        cfg.radarMapEnabled = binding.switchFeatRadar.isChecked();

        cfg.appDownloadUrl = getText(binding.etCloudDownloadUrl);
        cfg.websiteUrl = getText(binding.etCloudWebsiteUrl);

        cfg.customRadarEnabled = binding.switchCustomRadar.isChecked();
        cfg.customRadarNameBn = getText(binding.etCustomRadarBn);
        cfg.customRadarNameEn = getText(binding.etCustomRadarEn);
        cfg.customRadarUrl = getText(binding.etCustomRadarUrl);

        if (!isEmptyOrHttpUrl(cfg.shutdownSupportUrl)
                || !isEmptyOrHttpUrl(cfg.bannerActionUrl)
                || !isEmptyOrHttpUrl(cfg.appDownloadUrl)
                || !isEmptyOrHttpUrl(cfg.websiteUrl)
                || !isEmptyOrHttpUrl(cfg.customRadarUrl)) {
            Toast.makeText(this,
                    isBn ? "সব লিংক অবশ্যই https:// বা http:// দিয়ে শুরু হতে হবে।"
                            : "All URLs must start with https:// or http://",
                    Toast.LENGTH_LONG).show();
            return null;
        }
        if (cfg.customRadarEnabled && cfg.customRadarUrl.isEmpty()) {
            Toast.makeText(this,
                    isBn ? "অতিরিক্ত রাডার চালু করতে একটি বৈধ URL দিন।"
                            : "Enter a valid URL to enable the extra radar tab.",
                    Toast.LENGTH_SHORT).show();
            return null;
        }
        return cfg;
    }

    private void publishToCloud(@NonNull CloudModels.AppLiveControlConfig cfg) {
        binding.btnPublishLiveControl.setEnabled(false);
        binding.btnPublishLiveControl.setText(R.string.live_ctrl_saving);
        firestore.saveAppLiveControl(cfg, new FirestoreRepository.Callback<Void>() {
            @Override
            public void onSuccess(Void data) {
                if (isFinishing() || isDestroyed()) return;
                binding.btnPublishLiveControl.setEnabled(true);
                binding.btnPublishLiveControl.setText(R.string.live_ctrl_save_btn);
                updateStatusBadge(cfg.appShutdownEnabled);
                Toast.makeText(CloudLiveControlActivity.this, R.string.live_ctrl_saved_toast, Toast.LENGTH_LONG).show();
            }

            @Override
            public void onError(String message) {
                if (isFinishing() || isDestroyed()) return;
                binding.btnPublishLiveControl.setEnabled(true);
                binding.btnPublishLiveControl.setText(R.string.live_ctrl_save_btn);
                Toast.makeText(CloudLiveControlActivity.this, message, Toast.LENGTH_LONG).show();
            }
        });
    }

    private boolean isEmptyOrHttpUrl(@NonNull String u) {
        return u.isEmpty() || u.startsWith("https://") || u.startsWith("http://");
    }

    @NonNull
    private String safe(@Nullable String val, @NonNull String fallback) {
        return (val != null && !val.trim().isEmpty()) ? val.trim() : fallback;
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
