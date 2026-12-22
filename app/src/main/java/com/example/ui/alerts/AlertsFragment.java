package com.example.ui.alerts;

import android.content.Intent;
import android.content.res.ColorStateList;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.core.view.ViewCompat;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.ViewModelProvider;
import androidx.recyclerview.widget.LinearLayoutManager;

import com.example.R;
import com.example.data.model.CloudModels;
import com.example.data.model.WeatherSnapshot;
import com.example.data.prefs.PreferencesManager;
import com.example.databinding.FragmentAlertsBinding;
import com.example.domain.CardSummaryGenerator;
import com.example.domain.WeatherFormatter;
import com.example.ui.common.WeatherAdapters;
import com.example.ui.home.HomeForecastViews;
import com.example.ui.main.MainActivity;
import com.example.viewmodel.MainWeatherViewModel;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Modernized Weather Safety & Hazard Dashboard (সতর্কতা).
 * Dedicated strictly to active weather risks, official meteorologist bulletins,
 * and local hazard advisories — cleanly separated from the header Notification Center.
 */
public class AlertsFragment extends Fragment {

    private FragmentAlertsBinding binding;
    private MainWeatherViewModel viewModel;
    private WeatherAdapters.AlertAdapter adapter;
    private List<CloudModels.WeatherAlertItem> cloudAlerts = new ArrayList<>();
    private WeatherSnapshot latestSnapshot;
    private String activeFilter = "ALL";

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        binding = FragmentAlertsBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        viewModel = new ViewModelProvider(requireActivity()).get(MainWeatherViewModel.class);

        adapter = new WeatherAdapters.AlertAdapter(item -> {
            if (item == null) return;
            Intent i = new Intent(requireContext(), AlertDetailActivity.class);
            i.putExtra("alert", item);
            startActivity(i);
        });
        binding.rvAlerts.setLayoutManager(new LinearLayoutManager(requireContext()));
        binding.rvAlerts.setAdapter(adapter);

        binding.swipeRefreshAlerts.setOnRefreshListener(() -> viewModel.refreshAll());
        binding.btnAlertsRefresh.setOnClickListener(v -> viewModel.refreshAll());

        binding.chipGroupSeverity.setOnCheckedStateChangeListener((group, checkedIds) -> {
            if (checkedIds.isEmpty()) {
                activeFilter = "ALL";
            } else {
                int id = checkedIds.get(0);
                if (id == R.id.chip_sev_emergency) activeFilter = "EMERGENCY";
                else if (id == R.id.chip_sev_warning) activeFilter = "WARNING";
                else if (id == R.id.chip_sev_advisory) activeFilter = "ADVISORY";
                else if (id == R.id.chip_sev_official) activeFilter = "OFFICIAL";
                else activeFilter = "ALL";
            }
            applyFilter();
        });

        viewModel.getAllAlerts().observe(getViewLifecycleOwner(), items -> {
            cloudAlerts = items != null ? items : new ArrayList<>();
            refreshBadge();
            applyFilter();
        });

        viewModel.getWeatherState().observe(getViewLifecycleOwner(), state -> {
            if (binding == null) return;
            binding.swipeRefreshAlerts.setRefreshing(state != null && state.loading);
            if (state != null && state.snapshot != null) {
                latestSnapshot = state.snapshot;
                refreshBadge();
                renderRiskMonitor(latestSnapshot);
                applyFilter();
            }
        });
    }

    @Override
    public void onHiddenChanged(boolean hidden) {
        super.onHiddenChanged(hidden);
        if (!hidden && viewModel != null && binding != null) {
            if (latestSnapshot != null) renderRiskMonitor(latestSnapshot);
            applyFilter();
            refreshBadge();
        }
    }

    @Override
    public void onResume() {
        super.onResume();
        if (viewModel != null && binding != null) {
            if (latestSnapshot != null) renderRiskMonitor(latestSnapshot);
            applyFilter();
            refreshBadge();
        }
    }

    private void refreshBadge() {
        if (!isAdded()) return;
        if (getActivity() instanceof MainActivity) {
            ((MainActivity) getActivity()).refreshAlertBadge();
        }
    }

    private void renderRiskMonitor(@Nullable WeatherSnapshot s) {
        if (binding == null || viewModel == null || !isAdded()) return;
        PreferencesManager prefs = viewModel.getPrefs();
        boolean isBn = prefs.isBengali();

        if (s == null) {
            binding.cardRiskMonitor.setVisibility(View.GONE);
            binding.tvRiskLiveWeather.setText("");
            return;
        }
        binding.cardRiskMonitor.setVisibility(View.VISIBLE);

        String loc = s.locationName != null ? s.locationName : "";
        binding.tvAlertsLocationSub.setText(isBn
                ? loc + " • লাইভ আবহাওয়া ঝুঁকি ও দুর্যোগ পর্যবেক্ষণ"
                : loc + " • Live Weather Risk & Hazard Monitor");

        String tempStr = WeatherFormatter.formatTemp(s.temperatureC, prefs);
        String condStr = WeatherFormatter.weatherDescription(s.weatherCode, isBn);
        binding.tvRiskLiveWeather.setText(tempStr + " • " + condStr);

        binding.tvRiskMonitorTitle.setText(isBn ? "তাৎক্ষণিক ঝুঁকি সূচক" : "Real-Time Hazard Index");
        binding.tvRiskRainLabel.setText(isBn ? "বৃষ্টি ও বজ্রঝড়" : "Rain & Storm");
        binding.tvRiskTempLabel.setText(isBn ? "তাপ / শীতের ঝুঁকি" : "Heat / Cold");
        binding.tvRiskFogLabel.setText(isBn ? "কুয়াশা ও বাতাস" : "Fog & Wind");
        binding.tvRiskAqiLabel.setText(isBn ? "বায়ুমান (AQI)" : "Air Quality");

        int safeColor = ContextCompat.getColor(requireContext(), R.color.agri_green);
        int warnColor = ContextCompat.getColor(requireContext(), R.color.severity_warning_text);
        int dangerColor = ContextCompat.getColor(requireContext(), R.color.severity_emergency_text);
        int advisoryColor = ContextCompat.getColor(requireContext(), R.color.severity_advisory_text);

        // 1. Rain / Storm risk
        int rainProb = (s.daily != null && !s.daily.isEmpty()) ? s.daily.get(0).rainProbabilityMax : 0;
        int rainColor;
        if (s.weatherCode >= 95) {
            binding.tvRiskRainVal.setText(isBn ? "বজ্রঝড় সক্রিয়" : "Storm Active");
            rainColor = dangerColor;
        } else if (rainProb >= 60) {
            binding.tvRiskRainVal.setText(isBn ? "উচ্চ ঝুঁকি (" + rainProb + "%)" : "High (" + rainProb + "%)");
            rainColor = warnColor;
        } else if (rainProb >= 30) {
            binding.tvRiskRainVal.setText(isBn ? "মাঝারি (" + rainProb + "%)" : "Moderate (" + rainProb + "%)");
            rainColor = advisoryColor;
        } else {
            binding.tvRiskRainVal.setText(isBn ? "নিরাপদ (" + rainProb + "%)" : "Low (" + rainProb + "%)");
            rainColor = safeColor;
        }
        binding.tvRiskRainVal.setTextColor(rainColor);
        ViewCompat.setBackgroundTintList(binding.dotRiskRain, ColorStateList.valueOf(rainColor));

        // 2. Heat / Cold risk
        double high = Math.max(s.todayMaxC, s.temperatureC);
        double low = Math.min(s.todayMinC, s.temperatureC);
        int tempColor;
        if (high >= 38.0) {
            binding.tvRiskTempVal.setText(isBn ? "তাপপ্রবাহ (" + Math.round(high) + "°C)" : "Heatwave (" + Math.round(high) + "°C)");
            tempColor = dangerColor;
        } else if (high >= 35.0) {
            binding.tvRiskTempVal.setText(isBn ? "গরম বেশি (" + Math.round(high) + "°C)" : "Hot (" + Math.round(high) + "°C)");
            tempColor = warnColor;
        } else if (low <= 10.0) {
            binding.tvRiskTempVal.setText(isBn ? "শৈত্যপ্রবাহ (" + Math.round(low) + "°C)" : "Cold Wave (" + Math.round(low) + "°C)");
            tempColor = dangerColor;
        } else if (low <= 15.0) {
            binding.tvRiskTempVal.setText(isBn ? "শীতল (" + Math.round(low) + "°C)" : "Chilly (" + Math.round(low) + "°C)");
            tempColor = advisoryColor;
        } else {
            binding.tvRiskTempVal.setText(isBn ? "সহনীয় (" + Math.round(s.temperatureC) + "°C)" : "Comfortable (" + Math.round(s.temperatureC) + "°C)");
            tempColor = safeColor;
        }
        binding.tvRiskTempVal.setTextColor(tempColor);
        ViewCompat.setBackgroundTintList(binding.dotRiskTemp, ColorStateList.valueOf(tempColor));

        // 3. Fog & Wind risk
        int fogColor;
        if (s.windGustKmh >= 40.0) {
            binding.tvRiskFogVal.setText(isBn ? "ঝোড়ো বাতাস" : "Strong Gusts");
            fogColor = dangerColor;
        } else if (s.visibilityKm > 0 && s.visibilityKm <= 2.0) {
            binding.tvRiskFogVal.setText(isBn ? "ঘন কুয়াশা" : "Dense Fog");
            fogColor = warnColor;
        } else if (s.visibilityKm > 0 && s.visibilityKm <= 5.5) {
            binding.tvRiskFogVal.setText(isBn ? String.format(Locale.US, "কুয়াশা (%.1f কিমি)", s.visibilityKm)
                    : String.format(Locale.US, "Misty (%.1f km)", s.visibilityKm));
            fogColor = advisoryColor;
        } else {
            binding.tvRiskFogVal.setText(isBn ? "পরিষ্কার • স্বাভাবিক" : "Clear • Calm");
            fogColor = safeColor;
        }
        binding.tvRiskFogVal.setTextColor(fogColor);
        ViewCompat.setBackgroundTintList(binding.dotRiskFog, ColorStateList.valueOf(fogColor));

        // 4. Air Quality risk
        int aqiColor;
        if (s.usAqi == null) {
            binding.tvRiskAqiVal.setText("--");
            aqiColor = safeColor;
        } else if (s.usAqi >= 201) {
            binding.tvRiskAqiVal.setText(isBn ? "খুব অস্বাস্থ্যকর (" + s.usAqi + ")" : "Very Unhealthy (" + s.usAqi + ")");
            aqiColor = dangerColor;
        } else if (s.usAqi >= 151) {
            binding.tvRiskAqiVal.setText(isBn ? "অস্বাস্থ্যকর (" + s.usAqi + ")" : "Unhealthy (" + s.usAqi + ")");
            aqiColor = warnColor;
        } else if (s.usAqi >= 101) {
            binding.tvRiskAqiVal.setText(isBn ? "সংবেদনশীল (" + s.usAqi + ")" : "Moderate-High (" + s.usAqi + ")");
            aqiColor = advisoryColor;
        } else {
            binding.tvRiskAqiVal.setText(isBn ? "ভালো (" + s.usAqi + ")" : "Good (" + s.usAqi + ")");
            aqiColor = safeColor;
        }
        binding.tvRiskAqiVal.setTextColor(aqiColor);
        ViewCompat.setBackgroundTintList(binding.dotRiskAqi, ColorStateList.valueOf(aqiColor));
    }

    private void renderRiskHero(@NonNull List<CloudModels.WeatherAlertItem> allCombined, boolean isBn) {
        if (binding == null) return;

        int emergencyCount = 0;
        int warningCount = 0;
        int advisoryCount = 0;
        for (CloudModels.WeatherAlertItem a : allCombined) {
            if (a == null) continue;
            if ("EMERGENCY".equalsIgnoreCase(a.severity)) emergencyCount++;
            else if ("WARNING".equalsIgnoreCase(a.severity)) warningCount++;
            else advisoryCount++;
        }

        int total = allCombined.size();
        String countNum = isBn
                ? CardSummaryGenerator.toBanglaDigits(String.valueOf(total))
                : String.valueOf(total);

        if (emergencyCount > 0) {
            binding.cardRiskHero.setBackgroundResource(R.drawable.bg_alert_status_emergency);
            binding.imgRiskHeroIcon.setImageResource(R.drawable.ic_nav_alerts);
            binding.tvRiskHeroTitle.setText(isBn ? "জরুরি দুর্যোগ সতর্কতা" : "Emergency Weather Alert");
            binding.tvRiskHeroSub.setText(allCombined.get(0).title);
            binding.tvRiskActiveCount.setText(isBn ? countNum + "টি সক্রিয় সতর্কতা" : countNum + " Active Alerts");
        } else if (warningCount > 0) {
            binding.cardRiskHero.setBackgroundResource(R.drawable.bg_alert_status_warning);
            binding.imgRiskHeroIcon.setImageResource(R.drawable.ic_nav_alerts);
            binding.tvRiskHeroTitle.setText(isBn ? "আবহাওয়া সতর্কতা সক্রিয়" : "Active Weather Warning");
            binding.tvRiskHeroSub.setText(allCombined.get(0).title);
            binding.tvRiskActiveCount.setText(isBn ? countNum + "টি সক্রিয় সতর্কতা" : countNum + " Active Alerts");
        } else if (advisoryCount > 0) {
            binding.cardRiskHero.setBackgroundResource(R.drawable.bg_alert_status_advisory);
            binding.imgRiskHeroIcon.setImageResource(R.drawable.ic_info_outline);
            binding.tvRiskHeroTitle.setText(isBn ? "সতর্কতামূলক পরামর্শ সক্রিয়" : "Weather Advisory Active");
            binding.tvRiskHeroSub.setText(allCombined.get(0).title);
            binding.tvRiskActiveCount.setText(isBn ? countNum + "টি সক্রিয় পরামর্শ" : countNum + " Active Advisories");
        } else {
            binding.cardRiskHero.setBackgroundResource(R.drawable.bg_alert_status_safe);
            binding.imgRiskHeroIcon.setImageResource(R.drawable.ic_shield_check);
            binding.tvRiskHeroTitle.setText(R.string.alerts_all_clear_title);
            binding.tvRiskHeroSub.setText(isBn
                    ? "বর্তমানে কোনো দুর্যোগ বা বিপদসংকেত নেই"
                    : "No severe weather hazards detected right now");
            binding.tvRiskActiveCount.setText(isBn ? "সব স্বাভাবিক" : "All Clear");
        }
    }

    private void applyFilter() {
        if (binding == null || viewModel == null || !isAdded()) return;
        PreferencesManager prefs = viewModel.getPrefs();
        boolean isBn = prefs.isBengali();

        List<CloudModels.WeatherAlertItem> allCombined =
                HomeForecastViews.mergeActiveAlerts(latestSnapshot, cloudAlerts, isBn);

        renderRiskHero(allCombined, isBn);

        List<CloudModels.WeatherAlertItem> officialList = new ArrayList<>();
        List<CloudModels.WeatherAlertItem> localList = new ArrayList<>();

        for (CloudModels.WeatherAlertItem a : allCombined) {
            if (a == null) continue;
            if ("OFFICIAL".equals(activeFilter)) {
                if (a.automated) continue;
            } else if (!"ALL".equals(activeFilter) && !activeFilter.equalsIgnoreCase(a.severity)) {
                continue;
            }

            if (!a.automated) {
                officialList.add(a);
            } else {
                localList.add(a);
            }
        }

        List<WeatherAdapters.AlertRow> rows = new ArrayList<>();
        if (!officialList.isEmpty()) {
            String countStr = isBn
                    ? CardSummaryGenerator.toBanglaDigits(String.valueOf(officialList.size()))
                    : String.valueOf(officialList.size());
            rows.add(WeatherAdapters.AlertRow.header(
                    getString(R.string.alerts_section_official) + " (" + countStr + ")", true));
            for (CloudModels.WeatherAlertItem a : officialList) {
                rows.add(WeatherAdapters.AlertRow.item(a));
            }
        }
        if (!localList.isEmpty()) {
            String countStr = isBn
                    ? CardSummaryGenerator.toBanglaDigits(String.valueOf(localList.size()))
                    : String.valueOf(localList.size());
            rows.add(WeatherAdapters.AlertRow.header(
                    getString(R.string.alerts_section_local) + " (" + countStr + ")", false));
            for (CloudModels.WeatherAlertItem a : localList) {
                rows.add(WeatherAdapters.AlertRow.item(a));
            }
        }

        adapter.submitRows(rows);
        if (rows.isEmpty()) {
            binding.cardAlertsEmpty.setVisibility(View.VISIBLE);
            binding.rvAlerts.setVisibility(View.GONE);
            if ("ALL".equals(activeFilter) && allCombined.isEmpty()) {
                binding.tvAlertsEmptyTitle.setText(R.string.alerts_all_clear_title);
                binding.tvAlertsEmptyDesc.setText(R.string.alerts_all_clear_desc);
            } else {
                binding.tvAlertsEmptyTitle.setText(R.string.alerts_filter_empty_title);
                binding.tvAlertsEmptyDesc.setText(R.string.alerts_filter_empty_desc);
            }
        } else {
            binding.cardAlertsEmpty.setVisibility(View.GONE);
            binding.rvAlerts.setVisibility(View.VISIBLE);
        }
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        binding = null;
    }
}
