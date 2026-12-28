package com.example.ui.main;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.location.Address;
import android.location.Geocoder;
import android.os.Build;
import android.os.Bundle;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.ViewModelProvider;

import com.example.R;
import com.example.data.ai.AiQuotaManager;
import com.example.data.ai.AppCheckHelper;
import com.example.data.ai.CloudflareProxyAiClient;
import com.example.data.firebase.GoogleAuthHelper;
import com.example.data.prefs.PreferencesManager;
import com.example.databinding.ActivityMainBinding;
import com.example.ui.alerts.AlertsFragment;
import com.example.ui.forecast.ForecastFragment;
import com.example.ui.home.HomeFragment;
import com.example.ui.map.WeatherMapFragment;
import com.example.ui.onboarding.OnboardingActivity;
import com.example.ui.profile.ProfileFragment;
import com.example.viewmodel.MainWeatherViewModel;
import com.google.android.gms.location.FusedLocationProviderClient;
import com.google.android.gms.location.LocationServices;

import java.util.List;
import java.util.Locale;
import java.util.concurrent.Executors;

public class MainActivity extends AppCompatActivity {

    public static final String EXTRA_OPEN_TAB = "extra_open_tab";
    private static final String STATE_ACTIVE_TAB_ID = "state_active_tab_id";

    private ActivityMainBinding binding;
    private MainWeatherViewModel viewModel;
    private final com.example.ui.common.AppUpdateManager appUpdateManager =
            new com.example.ui.common.AppUpdateManager();
    private final com.example.ui.common.CloudLiveConfigManager liveConfigManager =
            new com.example.ui.common.CloudLiveConfigManager();
    private int activeTabId = 0;
    private long lastDispatchedSnapshotMillis = -1L;

    private final ActivityResultLauncher<String[]> gpsPermissionLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestMultiplePermissions(), result -> {
                if (Boolean.TRUE.equals(result.get(Manifest.permission.ACCESS_FINE_LOCATION))
                        || Boolean.TRUE.equals(result.get(Manifest.permission.ACCESS_COARSE_LOCATION))) {
                    fetchGpsLocation();
                } else {
                    boolean isBn = new PreferencesManager(this).isBengali();
                    Toast.makeText(this,
                            isBn ? "লোকেশন অনুমতি দেওয়া হয়নি। ম্যানুয়ালি শহর নির্বাচন করুন।"
                                    : "Location permission denied. Select a city manually.",
                            Toast.LENGTH_SHORT).show();
                }
            });

    private final ActivityResultLauncher<String> notifPermissionLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted -> {
                if (Boolean.TRUE.equals(granted) && viewModel != null) {
                    MainWeatherViewModel.WeatherUiState ws = viewModel.getWeatherState().getValue();
                    if (ws != null && ws.snapshot != null) {
                        com.example.notifications.NotificationHelper.showHourlyQuickWeatherNotification(this, ws.snapshot);
                    } else {
                        com.example.notifications.WeatherSyncWorker.enqueueImmediateQuickUpdate(this);
                    }
                }
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        AppCheckHelper.configureAppCheck(this, getIntent());
        new PreferencesManager(this).syncOrApplySavedLanguage(this);
        if (redirectToOnboardingIfIncomplete()) {
            return;
        }
        EdgeToEdge.enable(this);
        binding = ActivityMainBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        ViewCompat.setOnApplyWindowInsetsListener(binding.mainRoot, (v, insets) -> {
            Insets sys = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            binding.fragmentContainer.setPadding(sys.left, sys.top, sys.right, 0);
            binding.bottomNav.setPadding(0, 0, 0, sys.bottom);
            return insets;
        });

        viewModel = new ViewModelProvider(this).get(MainWeatherViewModel.class);

        // Pre-warm AI edge TLS socket, cloud quota, and hyper-local district FCM alert channels
        CloudflareProxyAiClient.warmUpAsync();
        AiQuotaManager.syncFromCloud(this, null);
        com.example.notifications.FcmTopicManager.syncSubscriptions(this);

        // Silent auto sign-in for returning Google accounts (never blocks guest weather usage)
        GoogleAuthHelper.attemptSilentSignIn(this,
                () -> {
                    viewModel.refreshCloudDataIfSignedIn();
                    AiQuotaManager.syncFromCloud(this, null);
                },
                () -> viewModel.refreshCloudDataIfSignedIn());

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                    != PackageManager.PERMISSION_GRANTED) {
                notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS);
            }
        }

        configureBottomNavLabels();

        binding.bottomNav.setOnItemSelectedListener(item -> {
            int id = item.getItemId();
            if (isValidTabId(id)) {
                showTabFragment(id);
                return true;
            }
            return false;
        });

        binding.bottomNav.setOnItemReselectedListener(item -> {
            int id = item.getItemId();
            if (isValidTabId(id)) {
                Fragment existing = getSupportFragmentManager().findFragmentByTag(tabTagForId(id));
                if (existing == null || existing.isHidden() || activeTabId != id) {
                    showTabFragment(id);
                }
            }
        });

        if (savedInstanceState == null) {
            int initialTab = getIntent() != null ? getIntent().getIntExtra(EXTRA_OPEN_TAB, R.id.nav_home) : R.id.nav_home;
            if (!isValidTabId(initialTab)) initialTab = R.id.nav_home;
            showTabFragment(initialTab);
            binding.bottomNav.setSelectedItemId(initialTab);
        } else {
            activeTabId = savedInstanceState.getInt(STATE_ACTIVE_TAB_ID, R.id.nav_home);
            showTabFragment(activeTabId);
        }

        observeAlertBadge();
        viewModel.getUserRole().observe(this, role -> liveConfigManager.updateVerifiedRole(role));
        liveConfigManager.startObserving(this);
        viewModel.loadStartupWeather();

        getOnBackPressedDispatcher().addCallback(this, new androidx.activity.OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (binding != null && binding.bottomNav.getSelectedItemId() != R.id.nav_home) {
                    binding.bottomNav.setSelectedItemId(R.id.nav_home);
                } else {
                    setEnabled(false);
                    getOnBackPressedDispatcher().onBackPressed();
                }
            }
        });
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (intent != null && binding != null && intent.hasExtra(EXTRA_OPEN_TAB)) {
            int tabId = intent.getIntExtra(EXTRA_OPEN_TAB, R.id.nav_home);
            if (isValidTabId(tabId)) {
                showTabFragment(tabId);
                binding.bottomNav.setSelectedItemId(tabId);
            }
        }
    }

    @Override
    protected void onSaveInstanceState(@androidx.annotation.NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        if (activeTabId != 0) {
            outState.putInt(STATE_ACTIVE_TAB_ID, activeTabId);
        }
    }

    private void observeAlertBadge() {
        viewModel.getAllAlerts().observe(this, alerts -> updateAlertsNavBadge());
        viewModel.getWeatherState().observe(this, state -> {
            updateAlertsNavBadge();
            if (state != null && state.snapshot != null && !state.loading
                    && state.snapshot.fetchedAtMillis != lastDispatchedSnapshotMillis) {
                lastDispatchedSnapshotMillis = state.snapshot.fetchedAtMillis;
                com.example.notifications.NotificationHelper.showHourlyQuickWeatherNotification(this, state.snapshot);
                com.example.widget.KaktaruaWeatherWidgetProvider.updateAllWidgets(this, state.snapshot);
            }
        });
    }

    private void configureBottomNavLabels() {
        binding.bottomNav.post(() -> {
            if (binding == null) return;
            android.view.View menuView = binding.bottomNav.getChildAt(0);
            if (!(menuView instanceof android.view.ViewGroup)) return;
            android.view.ViewGroup group = (android.view.ViewGroup) menuView;
            for (int i = 0; i < group.getChildCount(); i++) {
                android.view.View item = group.getChildAt(i);
                android.view.View smallLabel = item.findViewById(com.google.android.material.R.id.navigation_bar_item_small_label_view);
                android.view.View largeLabel = item.findViewById(com.google.android.material.R.id.navigation_bar_item_large_label_view);
                applyCleanNavLabelStyle(smallLabel);
                applyCleanNavLabelStyle(largeLabel);
            }
        });
    }

    private void applyCleanNavLabelStyle(@androidx.annotation.Nullable android.view.View v) {
        if (v instanceof android.widget.TextView) {
            android.widget.TextView tv = (android.widget.TextView) v;
            tv.setSingleLine(false);
            tv.setMaxLines(2);
            tv.setGravity(android.view.Gravity.CENTER);
            tv.setTextAlignment(android.view.View.TEXT_ALIGNMENT_CENTER);
            tv.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 10f);
            tv.setLineSpacing(0f, 0.92f);
        }
    }

    public void refreshAlertBadge() {
        updateAlertsNavBadge();
    }

    private void updateAlertsNavBadge() {
        if (binding == null || viewModel == null) return;
        List<com.example.data.model.CloudModels.WeatherAlertItem> cloudAlerts = viewModel.getAllAlerts().getValue();
        MainWeatherViewModel.WeatherUiState ws = viewModel.getWeatherState().getValue();
        com.example.data.model.WeatherSnapshot snapshot = ws != null ? ws.snapshot : null;

        List<com.example.data.model.CloudModels.WeatherAlertItem> active =
                com.example.ui.home.HomeForecastViews.mergeActiveAlerts(
                        snapshot, cloudAlerts, viewModel.getPrefs().isBengali());

        boolean hasEmergency = false;
        for (com.example.data.model.CloudModels.WeatherAlertItem a : active) {
            if (a != null && "EMERGENCY".equalsIgnoreCase(a.severity)) {
                hasEmergency = true;
                break;
            }
        }

        if (hasEmergency) {
            com.google.android.material.badge.BadgeDrawable badge = binding.bottomNav.getOrCreateBadge(R.id.nav_alerts);
            badge.clearNumber();
            badge.setVisible(true);
            badge.setBackgroundColor(android.graphics.Color.parseColor("#E52424"));
        } else {
            binding.bottomNav.removeBadge(R.id.nav_alerts);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (redirectToOnboardingIfIncomplete()) {
            return;
        }
        appUpdateManager.checkForUpdates(this);
        liveConfigManager.reevaluate(this);
        viewModel.loadActiveLocationWeatherIfStale();
        updateAlertsNavBadge();
        com.example.widget.KaktaruaWeatherWidgetProvider.ensureRealtimeSyncScheduled(this);
    }

    @Override
    protected void onDestroy() {
        appUpdateManager.dismissActiveDialog();
        liveConfigManager.stopObserving();
        super.onDestroy();
    }

    private boolean redirectToOnboardingIfIncomplete() {
        PreferencesManager prefs = new PreferencesManager(this);
        if (!prefs.isOnboardingDone()) {
            Intent onboarding = new Intent(this, OnboardingActivity.class);
            onboarding.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
            AppCheckHelper.forwardDebugTokenExtra(getIntent(), onboarding);
            startActivity(onboarding);
            finish();
            return true;
        }
        return false;
    }

    public void navigateToTab(int menuItemId) {
        binding.bottomNav.setSelectedItemId(menuItemId);
    }

    public void requestGpsWeatherUpdate() {
        if (com.example.util.DeviceLocationHelper.hasLocationPermission(this)) {
            fetchGpsLocation();
        } else {
            gpsPermissionLauncher.launch(new String[]{
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION
            });
        }
    }

    private void fetchGpsLocation() {
        boolean isBn = viewModel.getPrefs().isBengali();
        com.example.util.DeviceLocationHelper.fetchCurrentLocation(this, isBn,
                new com.example.util.DeviceLocationHelper.Callback() {
                    @Override
                    public void onLocationResolved(@androidx.annotation.NonNull com.example.util.DeviceLocationHelper.ResolvedLocation loc) {
                        if (isFinishing() || isDestroyed()) return;
                        viewModel.selectLocation(loc.name, loc.adminArea, loc.country, loc.latitude, loc.longitude, true);
                        Toast.makeText(MainActivity.this,
                                isBn ? "অবস্থান আপডেট হয়েছে: " + loc.name : "Updated to " + loc.name,
                                Toast.LENGTH_SHORT).show();
                    }

                    @Override
                    public void onError(@androidx.annotation.NonNull String message, boolean locationServicesDisabled) {
                        if (isFinishing() || isDestroyed()) return;
                        Toast.makeText(MainActivity.this, message, Toast.LENGTH_LONG).show();
                    }
                });
    }

    private boolean isValidTabId(int menuItemId) {
        return menuItemId == R.id.nav_home
                || menuItemId == R.id.nav_forecast
                || menuItemId == R.id.nav_map
                || menuItemId == R.id.nav_alerts
                || menuItemId == R.id.nav_profile;
    }

    private String tabTagForId(int menuItemId) {
        if (menuItemId == R.id.nav_forecast) return "tab_forecast";
        if (menuItemId == R.id.nav_map) return "tab_map";
        if (menuItemId == R.id.nav_alerts) return "tab_alerts";
        if (menuItemId == R.id.nav_profile) return "tab_profile";
        return "tab_home";
    }

    private Fragment createTabFragment(int menuItemId) {
        if (menuItemId == R.id.nav_forecast) return new ForecastFragment();
        if (menuItemId == R.id.nav_map) return new WeatherMapFragment();
        if (menuItemId == R.id.nav_alerts) return new AlertsFragment();
        if (menuItemId == R.id.nav_profile) return new ProfileFragment();
        return new HomeFragment();
    }

    /**
     * Instant cached hide/show fragment switching eliminates layout re-inflation lag
     * and keeps scroll position + lightweight map viewports warm across bottom-nav hops.
     */
    private void showTabFragment(int menuItemId) {
        androidx.fragment.app.FragmentManager fm = getSupportFragmentManager();
        String targetTag = tabTagForId(menuItemId);
        Fragment target = fm.findFragmentByTag(targetTag);

        androidx.fragment.app.FragmentTransaction tx = fm.beginTransaction();
        tx.setCustomAnimations(android.R.anim.fade_in, android.R.anim.fade_out);

        for (Fragment existing : fm.getFragments()) {
            if (existing != null && existing.getTag() != null && existing.getTag().startsWith("tab_")) {
                if (existing != target && !existing.isHidden()) {
                    tx.hide(existing);
                }
            }
        }

        if (target == null) {
            target = createTabFragment(menuItemId);
            tx.add(R.id.fragment_container, target, targetTag);
        } else {
            tx.show(target);
        }

        activeTabId = menuItemId;
        tx.commitAllowingStateLoss();
    }
}
