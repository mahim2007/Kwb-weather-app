package com.example.ui.main;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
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
import com.example.data.repository.WeatherRepository;
import com.example.databinding.ActivityMainBinding;
import com.example.ui.alerts.AlertsFragment;
import com.example.ui.forecast.ForecastFragment;
import com.example.ui.home.HomeFragment;
import com.example.ui.map.WeatherMapFragment;
import com.example.ui.onboarding.OnboardingActivity;
import com.example.ui.profile.ProfileFragment;
import com.example.util.DeviceLocationHelper;
import com.example.viewmodel.MainWeatherViewModel;

import java.util.List;

public class MainActivity extends AppCompatActivity {

    public static final String EXTRA_OPEN_TAB = "extra_open_tab";
    private static final String STATE_ACTIVE_TAB_ID = "state_active_tab_id";

    private ActivityMainBinding binding;
    private MainWeatherViewModel viewModel;
    private final com.example.ui.common.AppUpdateManager appUpdateManager =
            new com.example.ui.common.AppUpdateManager();
    private final com.example.ui.common.CloudLiveConfigManager liveConfigManager =
            new com.example.ui.common.CloudLiveConfigManager();
    private com.example.ui.common.FeatureTourOverlay activeTourOverlay;
    private boolean tourScheduled = false;
    private boolean checkingProfileGate = false;
    private boolean userExplicitlySignedOut = false;
    private boolean weatherStartupLoaded = false;
    private boolean autoPromptedLocationThisSession = false;
    private boolean locationPromptInFlight = false;
    private boolean notifPromptedThisSession = false;
    private boolean isResolvingGateGps = false;
    private boolean isCheckingMovementGps = false;
    private long lastMovementGpsCheckMs = 0L;
    private static final long MOVEMENT_CHECK_THROTTLE_MS = 45_000L;
    private static final float MOVEMENT_REFRESH_THRESHOLD_METERS = 800f;
    private int activeTabId = 0;
    private long lastDispatchedSnapshotMillis = -1L;

    private final ActivityResultLauncher<String[]> locationGatePermissionLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestMultiplePermissions(), result -> {
                locationPromptInFlight = false;
                if (Boolean.TRUE.equals(result.get(Manifest.permission.ACCESS_FINE_LOCATION))
                        || Boolean.TRUE.equals(result.get(Manifest.permission.ACCESS_COARSE_LOCATION))) {
                    resolveInitialGpsSilently(true);
                }
                // Never block with a custom popup if denied — proceed cleanly to notification prompt & tour
                requestNotificationPermissionIfNeeded();
                scheduleFirstTimeFeatureTourIfNeeded();
            });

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
                        com.example.notifications.NotificationHelper.showHourlyQuickWeatherNotificationAsync(this, ws.snapshot);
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

        // Silent auto sign-in for returning Google accounts + mandatory phone/role profile gate
        com.example.ui.common.RolePermissionManager.startObserving(this);
        GoogleAuthHelper.attemptSilentSignIn(this,
                () -> {
                    if (isFinishing() || isDestroyed()) return;
                    enforceMandatoryProfileGate(false);
                    viewModel.refreshCloudDataIfSignedIn();
                    AiQuotaManager.syncFromCloud(this, null);
                    com.example.ui.common.RolePermissionManager.startObserving(this);
                    com.example.ui.common.AppTelemetryManager.sendImmediateHeartbeat(this);
                },
                () -> {
                    if (isFinishing() || isDestroyed()) return;
                    enforceMandatoryProfileGate(true);
                    viewModel.refreshCloudDataIfSignedIn();
                });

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

        // Load weather immediately and request ONLY the native Android location dialog when needed
        evaluateLocationGateAndLoadWeather(true);

        getOnBackPressedDispatcher().addCallback(this, new androidx.activity.OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (activeTourOverlay != null && activeTourOverlay.isActive()) {
                    activeTourOverlay.dismissSilently();
                    activeTourOverlay = null;
                    return;
                }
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
                com.example.notifications.NotificationHelper.showHourlyQuickWeatherNotificationAsync(this, state.snapshot);
                com.example.widget.KaktaruaWeatherWidgetProvider.updateAllWidgetsAsync(this, state.snapshot);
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
        if (com.google.firebase.auth.FirebaseAuth.getInstance().getCurrentUser() != null) {
            enforceMandatoryProfileGate(false);
        }
        appUpdateManager.checkForUpdates(this);
        liveConfigManager.reevaluate(this);
        com.example.ui.common.RolePermissionManager.startObserving(this);
        evaluateLocationGateAndLoadWeather(false);
        checkMovementAndRefreshGpsIfNeeded(false);
        if (weatherStartupLoaded) {
            viewModel.loadActiveLocationWeatherIfStale();
            updateAlertsNavBadge();
            if (!locationPromptInFlight) {
                scheduleFirstTimeFeatureTourIfNeeded();
            }
        }
    }

    /**
     * Silently checks if the user has moved >= 800m (e.g., traveling by train/bus across
     * upazila or district borders) and updates the live displayed location + weather automatically.
     * Does NOT overwrite the user's permanent initial registration location in Firestore.
     */
    public void checkMovementAndRefreshGpsIfNeeded(boolean forceNow) {
        if (binding == null || viewModel == null || isFinishing() || isDestroyed()) return;
        if (isResolvingGateGps || isCheckingMovementGps) return;
        if (!DeviceLocationHelper.hasLocationPermission(this)) return;

        PreferencesManager prefs = viewModel.getPrefs();
        if (!prefs.hasInitialGpsLocation() || !prefs.isAutoGpsFollowEnabled()) return;

        long now = System.currentTimeMillis();
        if (!forceNow && (now - lastMovementGpsCheckMs) < MOVEMENT_CHECK_THROTTLE_MS) return;
        lastMovementGpsCheckMs = now;
        isCheckingMovementGps = true;

        DeviceLocationHelper.fetchLocationIfMoved(
                this,
                prefs.isBengali(),
                prefs.getActiveLat(),
                prefs.getActiveLon(),
                MOVEMENT_REFRESH_THRESHOLD_METERS,
                new DeviceLocationHelper.MovementCallback() {
                    @Override
                    public void onMovedAndResolved(@androidx.annotation.NonNull DeviceLocationHelper.ResolvedLocation loc,
                                                   float distanceMovedMeters) {
                        isCheckingMovementGps = false;
                        if (binding == null || isFinishing() || isDestroyed()) return;
                        if (!prefs.isAutoGpsFollowEnabled()) return;
                        viewModel.selectLocation(loc.name, loc.adminArea, loc.country, loc.latitude, loc.longitude, true);
                        com.example.notifications.FcmTopicManager.syncSubscriptions(MainActivity.this);
                    }

                    @Override
                    public void onUnchangedOrSkipped() {
                        isCheckingMovementGps = false;
                    }
                });
    }

    private void launchNativeLocationPermissionPrompt() {
        locationGatePermissionLauncher.launch(new String[]{
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION
        });
    }

    private void evaluateLocationGateAndLoadWeather(boolean allowAutoPrompt) {
        if (binding == null || isFinishing() || isDestroyed()) return;
        PreferencesManager prefs = viewModel.getPrefs();

        boolean missingLocPerm = !DeviceLocationHelper.hasLocationPermission(this);
        boolean shouldPromptLocationNow = missingLocPerm
                && allowAutoPrompt
                && !autoPromptedLocationThisSession;

        if (shouldPromptLocationNow) {
            autoPromptedLocationThisSession = true;
            locationPromptInFlight = true;
        }

        // Always load weather smoothly without custom popups, while deferring notification permission
        // and feature tour until the native Android location permission dialog completes.
        startWeatherAndPostGateFlow(!locationPromptInFlight);

        if (missingLocPerm) {
            if (shouldPromptLocationNow) {
                binding.mainRoot.post(() -> {
                    if (isFinishing() || isDestroyed()) {
                        locationPromptInFlight = false;
                        return;
                    }
                    if (!DeviceLocationHelper.hasLocationPermission(MainActivity.this)) {
                        launchNativeLocationPermissionPrompt();
                    } else {
                        locationPromptInFlight = false;
                        resolveInitialGpsSilently(false);
                        requestNotificationPermissionIfNeeded();
                        scheduleFirstTimeFeatureTourIfNeeded();
                    }
                });
            }
            return;
        }

        // Permission already granted: silently resolve initial GPS once, OR automatically
        // refresh GPS if a previously cached location was a generic/unnamed road string.
        boolean needsRoadSelfHeal = com.example.util.BangladeshDistrictNormalizer.isGenericOrUnnamedRoad(
                prefs.getActiveLocationName());
        if ((!prefs.hasInitialGpsLocation() || needsRoadSelfHeal) && !isResolvingGateGps) {
            resolveInitialGpsSilently(needsRoadSelfHeal);
        }
    }

    private void resolveInitialGpsSilently(boolean forceRefresh) {
        if (binding == null || isFinishing() || isDestroyed()) return;
        if (isResolvingGateGps && !forceRefresh) return;
        isResolvingGateGps = true;

        PreferencesManager prefs = viewModel.getPrefs();
        DeviceLocationHelper.fetchCurrentLocation(this, prefs.isBengali(),
                new DeviceLocationHelper.Callback() {
                    @Override
                    public void onLocationResolved(@androidx.annotation.NonNull DeviceLocationHelper.ResolvedLocation loc) {
                        isResolvingGateGps = false;
                        if (binding == null || isFinishing() || isDestroyed()) return;
                        prefs.setHasInitialGpsLocation(true);
                        prefs.setAutoGpsFollowEnabled(true);
                        viewModel.selectLocation(loc.name, loc.adminArea, loc.country, loc.latitude, loc.longitude, true);
                        com.example.notifications.FcmTopicManager.syncSubscriptions(MainActivity.this);
                        // Persist primary GPS location ONCE in Firestore if not already locked for this account
                        WeatherRepository repo = WeatherRepository.getInstance(MainActivity.this);
                        if (repo.getFirestore().isSignedIn()) {
                            repo.getFirestore().syncUserProfileForced(prefs, null);
                        }
                    }

                    @Override
                    public void onError(@androidx.annotation.NonNull String message, boolean locationServicesDisabled) {
                        isResolvingGateGps = false;
                        // Silently keep existing weather loaded without blocking overlays or settings redirects
                    }
                });
    }

    private void startWeatherAndPostGateFlow(boolean promptExtrasNow) {
        if (isFinishing() || isDestroyed() || binding == null) return;
        if (!weatherStartupLoaded) {
            weatherStartupLoaded = true;
            viewModel.loadStartupWeather();
            updateAlertsNavBadge();
        }
        if (promptExtrasNow && !locationPromptInFlight) {
            requestNotificationPermissionIfNeeded();
            scheduleFirstTimeFeatureTourIfNeeded();
        }
    }

    private void requestNotificationPermissionIfNeeded() {
        if (isFinishing() || isDestroyed() || binding == null || locationPromptInFlight) return;
        if (!notifPromptedThisSession && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            notifPromptedThisSession = true;
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                    != PackageManager.PERMISSION_GRANTED) {
                notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS);
            }
        }
    }

    @Override
    protected void onDestroy() {
        if (activeTourOverlay != null && activeTourOverlay.isActive()) {
            activeTourOverlay.dismissSilently();
            activeTourOverlay = null;
        }
        appUpdateManager.dismissActiveDialog();
        liveConfigManager.stopObserving();
        com.example.ui.common.RolePermissionManager.stopObserving();
        super.onDestroy();
    }

    private void scheduleFirstTimeFeatureTourIfNeeded() {
        if (locationPromptInFlight) return;
        PreferencesManager prefs = new PreferencesManager(this);
        if (prefs.isFeatureTourDone() || tourScheduled || activeTabId != R.id.nav_home || binding == null) {
            return;
        }
        tourScheduled = true;
        binding.mainRoot.postDelayed(this::startFirstTimeFeatureTour, 750L);
    }

    private void startFirstTimeFeatureTour() {
        if (isFinishing() || isDestroyed() || binding == null) return;
        PreferencesManager prefs = new PreferencesManager(this);
        if (prefs.isFeatureTourDone() || activeTabId != R.id.nav_home) return;

        Fragment homeFragment = getSupportFragmentManager().findFragmentByTag("tab_home");
        android.view.View homeRoot = homeFragment != null ? homeFragment.getView() : null;
        if (homeRoot == null) return;

        boolean isBn = prefs.isBengali();
        java.util.List<com.example.ui.common.FeatureTourOverlay.TourStep> steps = new java.util.ArrayList<>();

        steps.add(new com.example.ui.common.FeatureTourOverlay.TourStep(
                () -> homeRoot.findViewById(R.id.btn_location_selector),
                isBn ? "আপনার অবস্থান ও শহর" : "Your Location & Cities",
                isBn ? "এখানে ট্যাপ করে বাংলাদেশের যেকোনো জেলা, উপজেলা বা বিশ্বের যেকোনো শহরের আবহাওয়া বেছে নিন।"
                        : "Tap here to switch between districts, upazilas, or any city worldwide."
        ));

        steps.add(new com.example.ui.common.FeatureTourOverlay.TourStep(
                () -> homeRoot.findViewById(R.id.card_hero_weather),
                isBn ? "লাইভ আবহাওয়া কার্ড" : "Live Weather Summary",
                isBn ? "বর্তমান তাপমাত্রা, আর্দ্রতা, বাতাস ও বৃষ্টির সম্ভাবনা এক নজরে দেখুন এবং শেয়ার করুন।"
                        : "View live temperature, humidity, wind, rain chance at a glance, and share cards."
        ));

        steps.add(new com.example.ui.common.FeatureTourOverlay.TourStep(
                () -> homeRoot.findViewById(R.id.card_home_ai_agent),
                isBn ? "কাকতাড়ুয়া AI সহকারী" : "Kaktarua AI Assistant",
                isBn ? "আবহাওয়া, বৃষ্টি, ভ্রমণ বা চাষাবাদ নিয়ে সরাসরি বাংলায় প্রশ্ন করুন এবং তাৎক্ষণিক পরামর্শ পান।"
                        : "Ask anything about rain, travel, or farming and get instant hyper-local AI advice."
        ));

        steps.add(new com.example.ui.common.FeatureTourOverlay.TourStep(
                () -> homeRoot.findViewById(R.id.card_home_special_services),
                isBn ? "কাকতাড়ুয়া বিশেষ সেবা" : "Special Weather Services",
                isBn ? "ওয়েদার কার্ড, কৃষি পরামর্শ, ভ্রমণ, মৎস্য, আবহাওয়া ক্যালেন্ডার ও তুলনার সব টুল এখানে পাবেন।"
                        : "Access Weather Cards, Agriculture, Travel, Marine, Calendar, and City Comparison."
        ));

        steps.add(new com.example.ui.common.FeatureTourOverlay.TourStep(
                () -> binding != null ? binding.bottomNav.findViewById(R.id.nav_forecast) : null,
                isBn ? "ঘণ্টা ও সাপ্তাহিক পূর্বাভাস" : "Hourly & Weekly Forecast",
                isBn ? "আগামী ৪৮ ঘণ্টার এবং ৭ দিনের বিস্তারিত তাপমাত্রা ও বৃষ্টির পূর্বাভাস এখানে দেখুন।"
                        : "Explore detailed 48-hour and 7-day temperature and rainfall forecasts."
        ));

        steps.add(new com.example.ui.common.FeatureTourOverlay.TourStep(
                () -> binding != null ? binding.bottomNav.findViewById(R.id.nav_map) : null,
                isBn ? "লাইভ রাডার ও স্যাটেলাইট ম্যাপ" : "Live Radar & Satellite Map",
                isBn ? "ঘূর্ণিঝড়, মেঘের গতিবিধি, বৃষ্টিপাত ও বজ্রপাতের লাইভ স্যাটেলাইট চিত্র দেখুন।"
                        : "Track live cyclone, cloud cover, rainfall radar, and satellite imagery."
        ));

        steps.add(new com.example.ui.common.FeatureTourOverlay.TourStep(
                () -> binding != null ? binding.bottomNav.findViewById(R.id.nav_alerts) : null,
                isBn ? "জরুরি সতর্কতা ও প্রোফাইল" : "Alerts & Profile Settings",
                isBn ? "সরকারি দুর্যোগ ও আবহাওয়া সতর্কতা এখানে পাবেন, আর প্রোফাইল থেকে ভাষা, থিম ও অ্যাকাউন্ট নিয়ন্ত্রণ করুন।"
                        : "Stay updated with official weather alerts, and customize language, theme, and account in Profile."
        ));

        activeTourOverlay = com.example.ui.common.FeatureTourOverlay.attachAndStart(
                this,
                steps,
                isBn,
                () -> {
                    prefs.setFeatureTourDone(true);
                    activeTourOverlay = null;
                }
        );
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

    public void markUserSignedOutFromProfile() {
        userExplicitlySignedOut = true;
        checkingProfileGate = false;
        com.example.ui.common.AppTelemetryManager.sendImmediateHeartbeat(this);
    }

    public void onUserSignedInFromProfile() {
        userExplicitlySignedOut = false;
        checkingProfileGate = false;
        com.example.ui.common.AppTelemetryManager.sendImmediateHeartbeat(this);
        enforceMandatoryProfileGate(false);
    }

    /**
     * Closes every possible phone-number bypass path (older APK upgrades, Android Auto Backup
     * restores, premature Step-2 exits, or Google account switches) by verifying both local
     * and cloud /users/{uid} profiles before allowing continued app access.
     */
    private void enforceMandatoryProfileGate(boolean silentSignInFailed) {
        if (isFinishing() || isDestroyed()) return;
        PreferencesManager prefs = new PreferencesManager(this);
        com.google.firebase.auth.FirebaseUser currentUser =
                com.google.firebase.auth.FirebaseAuth.getInstance().getCurrentUser();

        if (currentUser != null) {
            prefs.ensureProfileBoundToUid(currentUser.getUid());
            if (prefs.hasCompleteUserProfile()) {
                if (prefs.isProfileSyncPending()) {
                    com.example.data.repository.WeatherRepository.getInstance(this)
                            .getFirestore().syncUserProfileForced(prefs, null);
                }
                return;
            }
            if (checkingProfileGate) return;
            checkingProfileGate = true;
            com.example.data.repository.WeatherRepository.getInstance(this)
                    .getFirestore()
                    .hydrateExistingUserProfile(prefs, () -> runOnUiThread(() -> {
                        checkingProfileGate = false;
                        if (isFinishing() || isDestroyed()) return;
                        com.google.firebase.auth.FirebaseUser u =
                                com.google.firebase.auth.FirebaseAuth.getInstance().getCurrentUser();
                        if (u == null) return;
                        if (prefs.hasCompleteUserProfile()) {
                            if (viewModel != null) {
                                viewModel.refreshCloudDataIfSignedIn();
                            }
                            return;
                        }
                        // Signed-in user has no phone number or occupation in local OR cloud Firestore
                        Intent completeProfile = new Intent(this, OnboardingActivity.class);
                        completeProfile.putExtra(OnboardingActivity.EXTRA_COMPLETE_PROFILE_ONLY, true);
                        completeProfile.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
                        AppCheckHelper.forwardDebugTokenExtra(getIntent(), completeProfile);
                        startActivity(completeProfile);
                        finish();
                    }));
        } else if (silentSignInFailed && !userExplicitlySignedOut && !prefs.hasValidPhoneNumber()) {
            Intent signInOnboarding = new Intent(this, OnboardingActivity.class);
            signInOnboarding.putExtra(OnboardingActivity.EXTRA_START_STEP, 1);
            signInOnboarding.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
            AppCheckHelper.forwardDebugTokenExtra(getIntent(), signInOnboarding);
            startActivity(signInOnboarding);
            finish();
        }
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
        PreferencesManager prefs = viewModel.getPrefs();
        boolean isBn = prefs.isBengali();
        DeviceLocationHelper.fetchCurrentLocation(this, isBn,
                new DeviceLocationHelper.Callback() {
                    @Override
                    public void onLocationResolved(@androidx.annotation.NonNull DeviceLocationHelper.ResolvedLocation loc) {
                        if (isFinishing() || isDestroyed()) return;
                        boolean wasFirstRealGps = !prefs.hasInitialGpsLocation();
                        prefs.setAutoGpsFollowEnabled(true);
                        viewModel.selectLocation(loc.name, loc.adminArea, loc.country, loc.latitude, loc.longitude, true);
                        com.example.notifications.FcmTopicManager.syncSubscriptions(MainActivity.this);
                        if (wasFirstRealGps) {
                            prefs.setHasInitialGpsLocation(true);
                            WeatherRepository repo = WeatherRepository.getInstance(MainActivity.this);
                            if (repo.getFirestore().isSignedIn()) {
                                // Locks primary location ONCE if not already stored in Firestore; never overwrites existing primary location
                                repo.getFirestore().syncUserProfileForced(prefs, null);
                            }
                        }
                        String formattedLabel = com.example.util.BangladeshDistrictNormalizer.formatDisplayLocation(
                                loc.name, loc.adminArea, loc.country, loc.latitude, loc.longitude, isBn);
                        Toast.makeText(MainActivity.this,
                                isBn ? "অবস্থান আপডেট হয়েছে: " + formattedLabel : "Updated to " + formattedLabel,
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
