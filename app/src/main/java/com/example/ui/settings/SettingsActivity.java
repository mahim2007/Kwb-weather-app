package com.example.ui.settings;

import android.Manifest;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;

import com.example.R;
import com.example.data.firebase.FirestoreRepository;
import com.example.data.firebase.GoogleAuthHelper;
import com.example.data.prefs.PreferencesManager;
import com.example.data.repository.WeatherRepository;
import com.example.databinding.ActivitySettingsBinding;
import com.example.notifications.NotificationHelper;
import com.example.notifications.WeatherSyncWorker;
import com.example.ui.common.UiInsetsHelper;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;

public class SettingsActivity extends AppCompatActivity {

    private ActivitySettingsBinding binding;
    private PreferencesManager prefs;

    private final ActivityResultLauncher<String> notifPermissionLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted -> {
                if (Boolean.TRUE.equals(granted)) {
                    WeatherSyncWorker.scheduleHourlyQuickUpdates(this);
                    WeatherSyncWorker.enqueueImmediateQuickUpdate(this);
                    Toast.makeText(this, R.string.notif_hourly_quick_enabled_toast, Toast.LENGTH_SHORT).show();
                }
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivitySettingsBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        UiInsetsHelper.enableAndApplyInsets(this, binding.rootLayout);

        prefs = new PreferencesManager(this);
        binding.toolbar.setNavigationOnClickListener(v -> finish());

        // Restore time format & unit toggles
        binding.toggleTimeFormat.check(prefs.is24HourFormat() ? R.id.btn_time_24h : R.id.btn_time_12h);
        binding.toggleTempUnit.check("F".equals(prefs.getTempUnit()) ? R.id.btn_unit_f : R.id.btn_unit_c);
        String wind = prefs.getWindUnit();
        if ("ms".equals(wind)) binding.toggleWindUnit.check(R.id.btn_wind_ms);
        else if ("mph".equals(wind)) binding.toggleWindUnit.check(R.id.btn_wind_mph);
        else binding.toggleWindUnit.check(R.id.btn_wind_kmh);
        binding.togglePressureUnit.check("mmHg".equals(prefs.getPressureUnit()) ? R.id.btn_press_mmhg : R.id.btn_press_hpa);

        binding.toggleTimeFormat.addOnButtonCheckedListener((g, id, checked) -> {
            if (checked) {
                prefs.setTimeFormat(id == R.id.btn_time_24h ? "24h" : "12h");
                refreshHourlyQuickIfEnabled();
            }
        });
        binding.toggleTempUnit.addOnButtonCheckedListener((g, id, checked) -> {
            if (checked) {
                prefs.setTempUnit(id == R.id.btn_unit_f ? "F" : "C");
                syncCloudPrefs();
                refreshHourlyQuickIfEnabled();
            }
        });
        binding.toggleWindUnit.addOnButtonCheckedListener((g, id, checked) -> {
            if (checked) {
                prefs.setWindUnit(id == R.id.btn_wind_ms ? "ms" : (id == R.id.btn_wind_mph ? "mph" : "kmh"));
                syncCloudPrefs();
                refreshHourlyQuickIfEnabled();
            }
        });
        binding.togglePressureUnit.addOnButtonCheckedListener((g, id, checked) -> {
            if (checked) {
                prefs.setPressureUnit(id == R.id.btn_press_mmhg ? "mmHg" : "hPa");
                syncCloudPrefs();
            }
        });

        // Restore notification switches
        binding.swNotifHourlyQuick.setChecked(prefs.isNotifHourlyQuickEnabled());
        binding.swNotifAlerts.setChecked(prefs.isNotifAlertsEnabled());
        binding.swNotifBulletins.setChecked(prefs.isNotifBulletinsEnabled());
        binding.swNotifRain.setChecked(prefs.isNotifRainEnabled());
        binding.swNotifCommunity.setChecked(prefs.isNotifCommunityEnabled());
        binding.swNotifSound.setChecked(prefs.isNotifSoundEnabled());
        binding.swNotifVibrate.setChecked(prefs.isNotifVibrateEnabled());
        binding.swQuietHours.setChecked(prefs.isQuietHoursEnabled());

        binding.swNotifHourlyQuick.setOnCheckedChangeListener((b, checked) -> {
            prefs.setNotifHourlyQuickEnabled(checked);
            if (checked) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                        && !NotificationHelper.hasNotificationPermission(this)) {
                    notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS);
                } else {
                    WeatherSyncWorker.scheduleHourlyQuickUpdates(this);
                    WeatherSyncWorker.enqueueImmediateQuickUpdate(this);
                    Toast.makeText(this, R.string.notif_hourly_quick_enabled_toast, Toast.LENGTH_SHORT).show();
                }
            } else {
                WeatherSyncWorker.cancelHourlyQuickUpdates(this);
                Toast.makeText(this, R.string.notif_hourly_quick_disabled_toast, Toast.LENGTH_SHORT).show();
            }
        });

        binding.swNotifAlerts.setOnCheckedChangeListener((b, c) -> {
            prefs.setNotifAlertsEnabled(c);
            com.example.notifications.FcmTopicManager.syncSubscriptions(this);
            refreshFcmTopicSummary();
        });
        binding.swNotifBulletins.setOnCheckedChangeListener((b, c) -> prefs.setNotifBulletinsEnabled(c));
        binding.swNotifRain.setOnCheckedChangeListener((b, c) -> prefs.setNotifRainEnabled(c));
        binding.swNotifCommunity.setOnCheckedChangeListener((b, c) -> prefs.setNotifCommunityEnabled(c));
        binding.swNotifSound.setOnCheckedChangeListener((b, c) -> prefs.setNotifSoundEnabled(c));
        binding.swNotifVibrate.setOnCheckedChangeListener((b, c) -> prefs.setNotifVibrateEnabled(c));
        binding.swQuietHours.setOnCheckedChangeListener((b, c) -> prefs.setQuietHoursEnabled(c));

        refreshFcmTopicSummary();

        binding.btnSettingsFeedback.setOnClickListener(v ->
                com.example.ui.common.FeedbackDialogHelper.show(this));
        binding.btnSettingsLegal.setOnClickListener(v -> {
            android.content.Intent i = new android.content.Intent(this, LegalInfoActivity.class);
            i.putExtra(LegalInfoActivity.EXTRA_TAB, LegalInfoActivity.TAB_PRIVACY);
            startActivity(i);
        });
        binding.btnSettingsShare.setOnClickListener(v ->
                com.example.util.WeatherShareHelper.shareAppInvite(this, prefs.isBengali()));

        setupAccountManagementSection();
    }

    private void setupAccountManagementSection() {
        boolean signedIn = FirebaseAuth.getInstance().getCurrentUser() != null;
        binding.cardSettingsAccountManage.setVisibility(signedIn ? View.VISIBLE : View.GONE);
        if (!signedIn) return;

        binding.rowAccountManageToggle.setOnClickListener(v -> {
            boolean expanded = binding.layoutAccountManageExpand.getVisibility() == View.VISIBLE;
            binding.layoutAccountManageExpand.setVisibility(expanded ? View.GONE : View.VISIBLE);
            binding.imgAccountManageChevron.animate().rotation(expanded ? 0f : 180f).setDuration(180).start();
        });

        binding.btnSettingsDeleteAccount.setOnClickListener(v -> confirmAccountDeletion());
    }

    private void confirmAccountDeletion() {
        if (isFinishing() || isDestroyed()) return;
        new MaterialAlertDialogBuilder(this)
                .setIcon(R.drawable.ic_delete)
                .setTitle(R.string.delete_account_confirm_title)
                .setMessage(R.string.delete_account_confirm_msg)
                .setNegativeButton(R.string.btn_cancel, null)
                .setPositiveButton(R.string.delete_account_confirm_action, (d, which) -> executeAccountDeletion())
                .show();
    }

    private void executeAccountDeletion() {
        if (binding == null || isFinishing()) return;
        binding.btnSettingsDeleteAccount.setEnabled(false);

        new FirestoreRepository(this).deleteCurrentUserAccount(this, new FirestoreRepository.Callback<Void>() {
            @Override
            public void onSuccess(Void result) {
                if (isFinishing() || isDestroyed()) return;
                GoogleAuthHelper.signOut(SettingsActivity.this, () -> {
                    if (isFinishing() || isDestroyed()) return;
                    Toast.makeText(SettingsActivity.this, R.string.delete_account_success, Toast.LENGTH_LONG).show();
                    finish();
                });
            }

            @Override
            public void onError(String message) {
                if (binding == null || isFinishing() || isDestroyed()) return;
                binding.btnSettingsDeleteAccount.setEnabled(true);
                if ("RECENT_LOGIN_REQUIRED".equals(message)) {
                    Toast.makeText(SettingsActivity.this, R.string.delete_account_reauth_msg, Toast.LENGTH_LONG).show();
                    GoogleAuthHelper.signInInteractive(SettingsActivity.this, new GoogleAuthHelper.AuthCallback() {
                        @Override
                        public void onSuccess(FirebaseUser user) {
                            if (!isFinishing() && !isDestroyed()) {
                                Toast.makeText(SettingsActivity.this, R.string.delete_account_reauth_ready, Toast.LENGTH_LONG).show();
                            }
                        }

                        @Override public void onCancelled() {}
                        @Override public void onError(String err) {}
                    });
                } else {
                    Toast.makeText(SettingsActivity.this, message, Toast.LENGTH_LONG).show();
                }
            }
        });
    }

    private void refreshFcmTopicSummary() {
        binding.tvFcmTopicStatus.setText(
                com.example.notifications.FcmTopicManager.getActiveDistrictDisplaySummary(this, prefs.isBengali()));
    }

    private void refreshHourlyQuickIfEnabled() {
        com.example.widget.KaktaruaWeatherWidgetProvider.requestAsyncRefresh(this);
        if (prefs.isNotifHourlyQuickEnabled()) {
            WeatherSyncWorker.enqueueImmediateQuickUpdate(this);
        }
    }

    private void syncCloudPrefs() {
        WeatherRepository.getInstance(this).getFirestore().syncUserProfile(
                prefs.getLanguage(), prefs.getThemeMode(),
                prefs.getTempUnit(), prefs.getWindUnit(), prefs.getPressureUnit()
        );
    }
}
