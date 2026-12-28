package com.example.viewmodel;

import android.app.Application;

import androidx.annotation.NonNull;
import androidx.lifecycle.AndroidViewModel;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;

import com.example.data.firebase.FirestoreRepository;
import com.example.data.local.SavedLocationEntity;
import com.example.data.model.CloudModels;
import com.example.data.model.WeatherSnapshot;
import com.example.data.prefs.PreferencesManager;
import com.example.data.repository.WeatherRepository;
import com.example.domain.AutomatedAlertEngine;

import java.util.ArrayList;
import java.util.List;

/**
 * Shared MVVM ViewModel driving Home, Forecast, Map, Alerts, and Profile tabs.
 */
public class MainWeatherViewModel extends AndroidViewModel {

    public static class WeatherUiState {
        public final boolean loading;
        public final WeatherSnapshot snapshot;
        public final String errorMessage;

        public WeatherUiState(boolean loading, WeatherSnapshot snapshot, String errorMessage) {
            this.loading = loading;
            this.snapshot = snapshot;
            this.errorMessage = errorMessage;
        }
    }

    private final WeatherRepository repository;
    private final PreferencesManager prefs;

    private final MutableLiveData<WeatherUiState> weatherState = new MutableLiveData<>();
    private final MutableLiveData<List<CloudModels.ManualForecast>> publishedForecasts = new MutableLiveData<>(new ArrayList<>());
    private final MutableLiveData<List<CloudModels.WeatherAlertItem>> allAlerts = new MutableLiveData<>(new ArrayList<>());
    private final MutableLiveData<List<CloudModels.CommunityReport>> verifiedReports = new MutableLiveData<>(new ArrayList<>());
    private final MutableLiveData<String> userRole = new MutableLiveData<>("USER");

    private List<CloudModels.WeatherAlertItem> automatedAlerts = new ArrayList<>();
    private List<CloudModels.WeatherAlertItem> officialAlerts = new ArrayList<>();

    public MainWeatherViewModel(@NonNull Application application) {
        super(application);
        this.repository = WeatherRepository.getInstance(application);
        this.prefs = new PreferencesManager(application);
    }

    public LiveData<WeatherUiState> getWeatherState() { return weatherState; }
    public LiveData<List<CloudModels.ManualForecast>> getPublishedForecasts() { return publishedForecasts; }
    public LiveData<List<CloudModels.WeatherAlertItem>> getAllAlerts() { return allAlerts; }
    public LiveData<List<CloudModels.CommunityReport>> getVerifiedReports() { return verifiedReports; }
    public LiveData<String> getUserRole() { return userRole; }
    public LiveData<List<SavedLocationEntity>> getSavedLocations() { return repository.observeSavedLocations(); }
    public PreferencesManager getPrefs() { return prefs; }
    public WeatherRepository getRepository() { return repository; }

    private static final long RESUME_REFRESH_INTERVAL_MS = 2 * 60 * 1000L; // 2 minutes
    private static final long CLOUD_SYNC_COOLDOWN_MS = 15 * 1000L; // Deduplicate rapid startup syncs
    private long lastCloudSyncAtMillis = 0L;
    private boolean startupFetchInFlight = false;
    private long activeRequestToken = 0L;

    /**
     * Startup loader: immediately shows last snapshot so UI isn't blank, while ALWAYS
     * fetching fresh live weather right away in the background.
     */
    public void loadStartupWeather() {
        loadActiveLocationWeather(false, false);
        refreshCloudDataIfSignedIn(false);
    }

    /** Explicit manual pull-to-refresh or Retry button action — always fetches live network data. */
    public void refreshAll() {
        loadActiveLocationWeather(true, true);
        refreshCloudDataIfSignedIn(true);
    }

    /**
     * Smooth resume helper: refreshes when returning from sub-screens if data is older than 2 min
     * or location changed.
     */
    public void loadActiveLocationWeatherIfStale() {
        if (startupFetchInFlight) {
            return;
        }
        WeatherUiState current = weatherState.getValue();
        if (current != null && current.loading) {
            return;
        }
        if (current != null && current.snapshot != null) {
            WeatherSnapshot snap = current.snapshot;
            String activeName = prefs.getActiveLocationName();
            boolean sameLocation = activeName != null && activeName.equals(snap.locationName)
                    && Math.abs(snap.latitude - prefs.getActiveLat()) < 0.01
                    && Math.abs(snap.longitude - prefs.getActiveLon()) < 0.01;
            long ageMs = System.currentTimeMillis() - snap.fetchedAtMillis;
            if (sameLocation && !snap.fromCache && ageMs >= 0 && ageMs < RESUME_REFRESH_INTERVAL_MS) {
                return;
            }
        }
        loadActiveLocationWeather(false, false);
    }

    public void loadActiveLocationWeather() {
        loadActiveLocationWeather(true, true);
    }

    private void loadActiveLocationWeather(boolean showSpinner, boolean forceNetwork) {
        WeatherUiState current = weatherState.getValue();
        WeatherSnapshot existingSnapshot = current != null ? current.snapshot : null;
        final long requestToken = ++activeRequestToken;
        startupFetchInFlight = true;

        if (showSpinner || existingSnapshot == null) {
            weatherState.setValue(new WeatherUiState(showSpinner, existingSnapshot, null));
        }

        repository.loadWeatherCacheFirst(
                prefs.getActiveLocationName(),
                prefs.getActiveLocationAdmin(),
                prefs.getActiveLocationCountry(),
                prefs.getActiveLat(),
                prefs.getActiveLon(),
                forceNetwork,
                new WeatherRepository.CacheFirstWeatherCallback() {
                    @Override
                    public void onCacheHit(WeatherSnapshot cached, boolean willRefreshInBackground) {
                        if (requestToken != activeRequestToken || forceNetwork) return;
                        if (!willRefreshInBackground) {
                            startupFetchInFlight = false;
                        }
                        weatherState.setValue(new WeatherUiState(false, cached, null));
                        automatedAlerts = AutomatedAlertEngine.evaluate(cached, prefs.isBengali());
                        mergeAndEmitAlerts();
                    }

                    @Override
                    public void onFreshSuccess(WeatherSnapshot data) {
                        if (requestToken != activeRequestToken) return;
                        startupFetchInFlight = false;
                        weatherState.setValue(new WeatherUiState(false, data, null));
                        automatedAlerts = AutomatedAlertEngine.evaluate(data, prefs.isBengali());
                        mergeAndEmitAlerts();
                    }

                    @Override
                    public void onError(String message) {
                        if (requestToken != activeRequestToken) return;
                        startupFetchInFlight = false;
                        WeatherUiState latest = weatherState.getValue();
                        WeatherSnapshot keepSnap = latest != null && latest.snapshot != null
                                ? latest.snapshot : existingSnapshot;
                        weatherState.setValue(new WeatherUiState(false, keepSnap, message));
                    }
                }
        );
    }

    public void selectLocation(String name, String adminArea, String country, double lat, double lon, boolean saveAsFavorite) {
        prefs.setActiveLocation(name, adminArea, country, lat, lon);
        com.example.notifications.FcmTopicManager.syncSubscriptions(getApplication());
        if (saveAsFavorite) {
            repository.saveLocation(name, adminArea, country, lat, lon, true);
        }
        // Intentionally do NOT sync city switches to /users/{uid}; primary registration location stays immutable in Firestore.
        loadActiveLocationWeather(true, true);
    }

    public void refreshCloudDataIfSignedIn() {
        refreshCloudDataIfSignedIn(false);
    }

    public void refreshCloudDataIfSignedIn(boolean force) {
        FirestoreRepository fs = repository.getFirestore();
        if (!fs.isSignedIn()) {
            userRole.setValue("USER");
            publishedForecasts.setValue(new ArrayList<>());
            officialAlerts = new ArrayList<>();
            verifiedReports.setValue(new ArrayList<>());
            mergeAndEmitAlerts();
            return;
        }

        long now = System.currentTimeMillis();
        if (!force && (now - lastCloudSyncAtMillis) < CLOUD_SYNC_COOLDOWN_MS) {
            return;
        }
        lastCloudSyncAtMillis = now;

        if (prefs.isProfileSyncPending()) {
            fs.syncUserProfile(prefs);
        }

        fs.fetchUserRole(new FirestoreRepository.Callback<String>() {
            @Override public void onSuccess(String role) { userRole.setValue(role); }
            @Override public void onError(String message) { userRole.setValue("USER"); }
        });

        fs.fetchPublishedForecasts(new FirestoreRepository.Callback<List<CloudModels.ManualForecast>>() {
            @Override public void onSuccess(List<CloudModels.ManualForecast> data) { publishedForecasts.setValue(data); }
            @Override public void onError(String message) {}
        });

        fs.fetchActiveAlerts(new FirestoreRepository.Callback<List<CloudModels.WeatherAlertItem>>() {
            @Override
            public void onSuccess(List<CloudModels.WeatherAlertItem> data) {
                officialAlerts = data != null ? data : new ArrayList<>();
                mergeAndEmitAlerts();
            }
            @Override public void onError(String message) {}
        });

        fs.fetchCommunityReports(false, new FirestoreRepository.Callback<List<CloudModels.CommunityReport>>() {
            @Override public void onSuccess(List<CloudModels.CommunityReport> data) { verifiedReports.setValue(data); }
            @Override public void onError(String message) {}
        });
    }

    private void mergeAndEmitAlerts() {
        List<CloudModels.WeatherAlertItem> combined = new ArrayList<>();
        combined.addAll(officialAlerts);
        combined.addAll(automatedAlerts);
        allAlerts.setValue(combined);
        repository.cacheAlerts(combined);
    }
}
