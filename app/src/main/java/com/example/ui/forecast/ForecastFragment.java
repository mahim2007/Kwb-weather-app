package com.example.ui.forecast;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.ViewModelProvider;
import androidx.recyclerview.widget.LinearLayoutManager;

import com.example.R;
import com.example.data.model.WeatherApiModels;
import com.example.data.model.WeatherSnapshot;
import com.example.data.prefs.PreferencesManager;
import com.example.data.repository.WeatherRepository;
import com.example.databinding.FragmentForecastBinding;
import com.example.domain.WeatherFormatter;
import com.example.domain.WeatherSummaryEngine;
import com.example.ui.common.WeatherAdapters;
import com.example.ui.home.HomeForecastViews;
import com.example.viewmodel.MainWeatherViewModel;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;

public class ForecastFragment extends Fragment {

    private FragmentForecastBinding binding;
    private MainWeatherViewModel viewModel;
    private HomeForecastViews.HomeHourlyAdapter hourlyStripAdapter;
    private ForecastDailyProAdapter dailyProAdapter;
    private ForecastSubTabAdapters.HourlyProAdapter hourly24Adapter;
    private ForecastSubTabAdapters.HistoricalProAdapter historyProAdapter;
    private ForecastSubTabAdapters.OutdoorProAdapter outdoorProAdapter;
    private WeatherAdapters.SimpleCardAdapter fallbackAdapter;
    private WeatherSnapshot latestSnapshot;
    private int selectedTab = 0;
    private int selectedDayHighlight = 0;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        binding = FragmentForecastBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        viewModel = new ViewModelProvider(requireActivity()).get(MainWeatherViewModel.class);
        PreferencesManager prefs = viewModel.getPrefs();

        hourlyStripAdapter = new HomeForecastViews.HomeHourlyAdapter(prefs);
        binding.rvFcHourlyStrip.setLayoutManager(
                new LinearLayoutManager(requireContext(), LinearLayoutManager.HORIZONTAL, false));
        binding.rvFcHourlyStrip.setAdapter(hourlyStripAdapter);

        dailyProAdapter = new ForecastDailyProAdapter(prefs);
        binding.rvFcDailyPro.setLayoutManager(new LinearLayoutManager(requireContext()));
        binding.rvFcDailyPro.setAdapter(dailyProAdapter);

        hourly24Adapter = new ForecastSubTabAdapters.HourlyProAdapter(prefs);
        historyProAdapter = new ForecastSubTabAdapters.HistoricalProAdapter(prefs);
        outdoorProAdapter = new ForecastSubTabAdapters.OutdoorProAdapter(prefs);
        fallbackAdapter = new WeatherAdapters.SimpleCardAdapter();
        binding.rvForecastList.setLayoutManager(new LinearLayoutManager(requireContext()));

        binding.swipeForecast.setOnChildScrollUpCallback((parent, child) -> {
            if (binding == null) return false;
            return selectedTab == 0
                    ? binding.scrollForecastOverview.canScrollVertically(-1)
                    : binding.rvForecastList.canScrollVertically(-1);
        });
        binding.swipeForecast.setOnRefreshListener(() -> viewModel.refreshAll());

        binding.btnFcOpen48h.setOnClickListener(v -> binding.chipFcHourly48.setChecked(true));

        binding.chipGroupForecast.setOnCheckedStateChangeListener((group, checkedIds) -> {
            if (checkedIds.isEmpty()) return;
            int id = checkedIds.get(0);
            if (id == R.id.chip_fc_overview) selectedTab = 0;
            else if (id == R.id.chip_fc_hourly48) selectedTab = 1;
            else if (id == R.id.chip_fc_history) selectedTab = 2;
            else selectedTab = 3;
            View selectedChip = group.findViewById(id);
            if (selectedChip != null) {
                int targetX = Math.max(0, selectedChip.getLeft()
                        - (binding.hsvForecastTabs.getWidth() - selectedChip.getWidth()) / 2);
                binding.hsvForecastTabs.smoothScrollTo(targetX, 0);
            }
            renderSelectedTab();
        });

        viewModel.getWeatherState().observe(getViewLifecycleOwner(), state -> {
            if (state == null || binding == null) return;
            binding.swipeForecast.setRefreshing(state.loading);
            if (state.snapshot != null) {
                latestSnapshot = state.snapshot;
                bindHeader(state.snapshot, prefs);
                renderSelectedTab();
            }
        });
    }

    @Override
    public void onResume() {
        super.onResume();
        if (binding != null && latestSnapshot != null && viewModel != null) {
            bindHeader(latestSnapshot, viewModel.getPrefs());
            renderSelectedTab();
        }
    }

    private void bindHeader(WeatherSnapshot s, PreferencesManager prefs) {
        String loc = s.locationName != null ? s.locationName : prefs.getActiveLocationName();
        String country = s.country != null && !s.country.isEmpty() ? ", " + s.country : "";
        binding.tvForecastLocation.setText(loc + country);
        binding.tvForecastNowTemp.setText(WeatherFormatter.formatTempNumber(s.temperatureC, prefs));
        binding.imgForecastNowIcon.setImageResource(!s.dayTime && (s.weatherCode == 0 || s.weatherCode == 1)
                ? R.drawable.ic_weather_moon
                : WeatherFormatter.weatherIconRes(s.weatherCode));
    }

    private void renderSelectedTab() {
        if (binding == null) return;
        PreferencesManager prefs = viewModel.getPrefs();
        binding.progressForecast.setVisibility(View.GONE);

        if (selectedTab == 0) {
            binding.scrollForecastOverview.setVisibility(View.VISIBLE);
            binding.layoutForecastSecondary.setVisibility(View.GONE);
            renderOverview(prefs);
            return;
        }

        binding.scrollForecastOverview.setVisibility(View.GONE);
        binding.layoutForecastSecondary.setVisibility(View.VISIBLE);

        if (selectedTab == 1) {
            // Next 24-Hour Detailed Forecast (International Pro Cards)
            binding.tvForecastBanner.setVisibility(View.VISIBLE);
            binding.tvForecastBanner.setText(R.string.forecast_hourly24_banner);
            if (latestSnapshot != null && latestSnapshot.hourly != null && !latestSnapshot.hourly.isEmpty()) {
                int limit = Math.min(24, latestSnapshot.hourly.size());
                List<WeatherSnapshot.HourlyPoint> slice24 = new ArrayList<>(latestSnapshot.hourly.subList(0, limit));
                if (binding.rvForecastList.getAdapter() != hourly24Adapter) {
                    binding.rvForecastList.setAdapter(hourly24Adapter);
                }
                hourly24Adapter.submit(slice24);
            } else {
                showFallbackMessage(getString(R.string.weather_unavailable_title),
                        getString(R.string.weather_unavailable_desc));
            }

        } else if (selectedTab == 2) {
            // Past 7 Days Historical Weather Archive (International Pro Cards)
            binding.tvForecastBanner.setVisibility(View.VISIBLE);
            binding.tvForecastBanner.setText(R.string.forecast_history_banner);
            if (binding.rvForecastList.getAdapter() != historyProAdapter) {
                binding.rvForecastList.setAdapter(historyProAdapter);
            }
            loadHistoricalArchive(prefs);

        } else {
            // 24-Hour Outdoor Activity Planner (International Pro Suitability Cards)
            binding.tvForecastBanner.setVisibility(View.VISIBLE);
            binding.tvForecastBanner.setText(R.string.forecast_outdoor_banner);
            List<WeatherSummaryEngine.OutdoorSlot> slots = WeatherSummaryEngine.computeOutdoorSlots(latestSnapshot, prefs);
            if (!slots.isEmpty()) {
                if (binding.rvForecastList.getAdapter() != outdoorProAdapter) {
                    binding.rvForecastList.setAdapter(outdoorProAdapter);
                }
                outdoorProAdapter.submit(slots);
            } else {
                showFallbackMessage(getString(R.string.weather_unavailable_title),
                        getString(R.string.weather_unavailable_desc));
            }
        }
    }

    private void showFallbackMessage(String title, String subtitle) {
        List<WeatherAdapters.SimpleCardItem> items = new ArrayList<>();
        items.add(new WeatherAdapters.SimpleCardItem(title, subtitle, null, null, null, null, null, null, null));
        binding.rvForecastList.setAdapter(fallbackAdapter);
        fallbackAdapter.submit(items);
    }

    private void renderOverview(PreferencesManager prefs) {
        if (latestSnapshot == null || binding == null) return;
        if (latestSnapshot.hourly != null) {
            int hCount = Math.min(24, latestSnapshot.hourly.size());
            hourlyStripAdapter.submit(latestSnapshot.hourly.subList(0, hCount));
            binding.viewHourlyTrend.setData(latestSnapshot.hourly, prefs);
        }
        if (latestSnapshot.daily != null) {
            dailyProAdapter.submit(latestSnapshot.daily);
            populateCompactSevenDay(prefs);
        }
    }

    private void populateCompactSevenDay(PreferencesManager prefs) {
        if (latestSnapshot == null || binding == null) return;
        HomeForecastViews.populateSevenDayGrid(
                binding.layoutFcSevenDayGrid,
                latestSnapshot.daily,
                prefs,
                selectedDayHighlight,
                dayIdx -> {
                    selectedDayHighlight = dayIdx;
                    populateCompactSevenDay(prefs);
                    dailyProAdapter.expandPosition(dayIdx);
                }
        );
    }

    private void loadHistoricalArchive(PreferencesManager prefs) {
        binding.progressForecast.setVisibility(View.VISIBLE);
        SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
        Calendar end = Calendar.getInstance();
        end.add(Calendar.DAY_OF_YEAR, -2);
        Calendar start = Calendar.getInstance();
        start.add(Calendar.DAY_OF_YEAR, -9);

        viewModel.getRepository().fetchHistorical(
                prefs.getActiveLat(),
                prefs.getActiveLon(),
                fmt.format(start.getTime()),
                fmt.format(end.getTime()),
                new WeatherRepository.ResultCallback<WeatherApiModels.HistoricalArchiveResponse>() {
                    @Override
                    public void onSuccess(WeatherApiModels.HistoricalArchiveResponse data) {
                        if (binding == null || !isAdded()) return;
                        binding.progressForecast.setVisibility(View.GONE);
                        List<ForecastSubTabAdapters.HistoricalDayItem> items = new ArrayList<>();
                        if (data != null && data.daily != null && data.daily.time != null) {
                            for (int i = data.daily.time.size() - 1; i >= 0; i--) {
                                String date = data.daily.time.get(i);
                                double maxT = (data.daily.temperature2mMax != null && i < data.daily.temperature2mMax.size() && data.daily.temperature2mMax.get(i) != null)
                                        ? data.daily.temperature2mMax.get(i) : 0;
                                double minT = (data.daily.temperature2mMin != null && i < data.daily.temperature2mMin.size() && data.daily.temperature2mMin.get(i) != null)
                                        ? data.daily.temperature2mMin.get(i) : 0;
                                double rain = (data.daily.precipitationSum != null && i < data.daily.precipitationSum.size() && data.daily.precipitationSum.get(i) != null)
                                        ? data.daily.precipitationSum.get(i) : 0;
                                int code = (data.daily.weatherCode != null && i < data.daily.weatherCode.size() && data.daily.weatherCode.get(i) != null)
                                        ? data.daily.weatherCode.get(i) : 0;
                                items.add(new ForecastSubTabAdapters.HistoricalDayItem(date, code, maxT, minT, rain));
                            }
                        }
                        if (items.isEmpty()) {
                            showFallbackMessage(
                                    prefs.isBengali() ? "পূর্ববর্তী তথ্য পাওয়া যায়নি" : "Historical data unavailable",
                                    prefs.isBengali() ? "এই অবস্থানের জন্য কোনো আর্কাইভ রেকর্ড পাওয়া যায়নি।" : "No archive records returned for this location.");
                        } else {
                            if (binding.rvForecastList.getAdapter() != historyProAdapter) {
                                binding.rvForecastList.setAdapter(historyProAdapter);
                            }
                            historyProAdapter.submit(items);
                        }
                    }

                    @Override
                    public void onError(String message) {
                        if (binding == null || !isAdded()) return;
                        binding.progressForecast.setVisibility(View.GONE);
                        showFallbackMessage(
                                prefs.isBengali() ? "আর্কাইভ লোড করা যায়নি" : "Historical archive unavailable",
                                message);
                    }
                }
        );
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        binding = null;
    }
}
