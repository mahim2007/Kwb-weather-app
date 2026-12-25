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

    private static final long RESUME_REFRESH_INTERVAL_MS = 3 * 60 * 1000L; // 3 minutes

    public void refreshAll() {
        loadActiveLocationWeather();
        refreshCloudDataIfSignedIn();
    }

    /**
     * Smooth resume helper: avoids unnecessary loading spinner flashes when returning
     * from sub-screens if fresh weather for the exact active location is already in memory.
     */
    public void loadActiveLocationWeatherIfStale() {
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
            if (sameLocation && ageMs >= 0 && ageMs < RESUME_REFRESH_INTERVAL_MS) {
                return;
            }
        }
        loadActiveLocationWeather();
    }

    public void loadActiveLocationWeather() {
        WeatherUiState current = weatherState.getValue();
        WeatherSnapshot existingSnapshot = current != null ? current.snapshot : null;
        weatherState.setValue(new WeatherUiState(true, existingSnapshot, null));

        repository.loadWeather(
                prefs.getActiveLocationName(),
                prefs.getActiveLocationAdmin(),
                prefs.getActiveLocationCountry(),
                prefs.getActiveLat(),
                prefs.getActiveLon(),
                new WeatherRepository.ResultCallback<WeatherSnapshot>() {
                    @Override
                    public void onSuccess(WeatherSnapshot data) {
                        weatherState.setValue(new WeatherUiState(false, data, null));
                        automatedAlerts = AutomatedAlertEngine.evaluate(data, prefs.isBengali());
                        mergeAndEmitAlerts();
                    }

                    @Override
                    public void onError(String message) {
                        weatherState.setValue(new WeatherUiState(false, existingSnapshot, message));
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
        if (repository.getFirestore().isSignedIn()) {
            repository.getFirestore().syncUserProfile(prefs);
        }
        loadActiveLocationWeather();
    }

    public void refreshCloudDataIfSignedIn() {
        FirestoreRepository fs = repository.getFirestore();
        if (!fs.isSignedIn()) {
            userRole.setValue("USER");
            publishedForecasts.setValue(new ArrayList<>());
            officialAlerts = new ArrayList<>();
            verifiedReports.setValue(new ArrayList<>());
            mergeAndEmitAlerts();
            return;
        }

        fs.syncUserProfile(prefs);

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
