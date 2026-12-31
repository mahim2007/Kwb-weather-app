package com.example.ui.home;

import android.content.Intent;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.ViewModelProvider;

import com.example.R;
import com.example.data.model.CloudModels;
import com.example.data.model.WeatherSnapshot;
import com.example.data.prefs.PreferencesManager;
import com.example.databinding.FragmentHomeBinding;
import com.example.domain.AiWeatherSummaryManager;
import com.example.domain.WeatherFormatter;
import com.example.domain.WeatherSummaryEngine;
import com.example.ui.agriculture.AgricultureActivity;
import com.example.ui.ai.AiAgentActivity;
import com.example.ui.alerts.AlertDetailActivity;
import com.example.ui.cards.WeatherCardStudioActivity;
import com.example.ui.community.CommunityReportsActivity;
import com.example.ui.location.LocationSearchActivity;
import com.example.ui.location.SavedLocationsActivity;
import com.example.ui.main.MainActivity;
import com.example.ui.special.EmergencyGuideActivity;
import com.example.ui.special.FisheriesMarineActivity;
import com.example.ui.special.SeedNurseryActivity;
import com.example.ui.special.TravelWeatherActivity;
import com.example.ui.special.WeatherCalendarActivity;
import com.example.ui.special.WeatherComparisonActivity;
import com.example.ui.weather.CurrentWeatherDetailActivity;
import com.example.util.NetworkStatusHelper;
import com.example.util.WeatherShareHelper;
import com.example.util.WeatherVoiceHelper;
import com.example.viewmodel.MainWeatherViewModel;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import android.net.Uri;
import android.text.TextUtils;
import androidx.core.content.ContextCompat;
import com.example.ui.admin.CloudLiveControlActivity;
import com.example.ui.common.CloudLiveConfigManager;

import java.util.List;
import java.util.Locale;

public class HomeFragment extends Fragment {

    private FragmentHomeBinding binding;
    private MainWeatherViewModel viewModel;
    private WeatherSnapshot latestSnapshot;
    private List<CloudModels.WeatherAlertItem> latestCloudAlerts;
    private HomeForecastViews.UniversalAlert activeUniversalAlert;
    private WeatherVoiceHelper voiceHelper;
    private boolean briefingExpanded = false;
    private String activeSummaryKey = "";
    private final CloudLiveConfigManager.ConfigListener liveConfigListener = (cfg, adminBypass) -> {
        if (binding == null || !isAdded()) return;
        binding.getRoot().post(() -> {
            if (binding == null || !isAdded()) return;
            applyLiveControlUi(cfg, adminBypass);
        });
    };

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        binding = FragmentHomeBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        viewModel = new ViewModelProvider(requireActivity()).get(MainWeatherViewModel.class);
        PreferencesManager prefs = viewModel.getPrefs();

        binding.swipeRefresh.setOnRefreshListener(() -> {
            viewModel.refreshAll();
            if (getActivity() instanceof MainActivity) {
                ((MainActivity) getActivity()).checkMovementAndRefreshGpsIfNeeded(true);
            }
        });

        binding.btnLocationSelector.setOnClickListener(v ->
                startActivity(new Intent(requireContext(), SavedLocationsActivity.class)));

        binding.btnSearch.setOnClickListener(v ->
                startActivity(new Intent(requireContext(), LocationSearchActivity.class)));

        binding.btnNotifications.setOnClickListener(v ->
                startActivity(new Intent(requireContext(), com.example.ui.notifications.NotificationsActivity.class)));

        binding.btnRetryWeather.setOnClickListener(v -> viewModel.refreshAll());
        binding.btnHeroRefresh.setOnClickListener(v -> viewModel.refreshAll());
        binding.cardOfflineBanner.setOnClickListener(v -> viewModel.refreshAll());

        voiceHelper = new WeatherVoiceHelper(requireContext());
        voiceHelper.setListener(new WeatherVoiceHelper.VoiceStateListener() {
            @Override
            public void onSpeakingChanged(boolean speaking) {
                if (binding == null || !isAdded()) return;
                binding.btnSummaryVoice.setImageResource(
                        speaking ? R.drawable.ic_stop_voice : R.drawable.ic_volume_up);
                binding.btnSummaryVoice.setContentDescription(getString(
                        speaking ? R.string.home_stop_briefing : R.string.home_listen_briefing));
            }

            @Override
            public void onError(@NonNull String message) {
                if (!isAdded()) return;
                android.widget.Toast.makeText(requireContext(), message, android.widget.Toast.LENGTH_SHORT).show();
            }
        });

        binding.btnSummaryVoice.setOnClickListener(v -> {
            if (voiceHelper == null || binding == null) return;
            if (voiceHelper.isSpeaking()) {
                voiceHelper.stop();
            } else {
                CharSequence raw = binding.tvTodaySummary.getText();
                String summaryText = raw != null ? raw.toString().trim() : "";
                if (!summaryText.isEmpty()) {
                    voiceHelper.speak(summaryText, prefs.isBengali());
                }
            }
        });

        binding.btnHeroShare.setOnClickListener(v -> {
            if (latestSnapshot != null) {
                WeatherShareHelper.shareCurrentWeather(requireContext(), latestSnapshot, prefs);
            }
        });

        View.OnClickListener openDetail = v -> {
            if (latestSnapshot != null) {
                Intent i = new Intent(requireContext(), CurrentWeatherDetailActivity.class);
                i.putExtra("snapshot", latestSnapshot);
                startActivity(i);
            }
        };
        binding.cardHeroWeather.setOnClickListener(openDetail);
        binding.btnDetailedMetrics.setOnClickListener(openDetail);

        binding.cardHomeAiAgent.setOnClickListener(v -> {
            if (!CloudLiveConfigManager.getCurrentConfig(requireContext()).aiAssistantEnabled) {
                showFeaturePausedDialog(getString(R.string.ai_agent_title));
                return;
            }
            startActivity(new Intent(requireContext(), AiAgentActivity.class));
        });

        binding.btnToggleBriefing.setOnClickListener(v -> {
            briefingExpanded = !briefingExpanded;
            binding.layoutDailyBriefingExpand.setVisibility(briefingExpanded ? View.VISIBLE : View.GONE);
            binding.tvToggleBriefingLabel.setText(briefingExpanded
                    ? R.string.home_hide_briefing
                    : R.string.home_show_briefing);
            binding.imgBriefingChevron.animate().rotation(briefingExpanded ? 180f : 0f).setDuration(180).start();
        });

        // Capture the alert item BEFORE marking read & refreshing the banner (which can null out activeUniversalAlert)
        View.OnClickListener openAlertAction = v -> {
            HomeForecastViews.UniversalAlert current = activeUniversalAlert;
            if (current != null && current.detailItem != null) {
                CloudModels.WeatherAlertItem detailToOpen = current.detailItem;
                String key = HomeForecastViews.alertKey(detailToOpen);
                prefs.markAlertRead(key);
                com.example.notifications.NotificationInboxStore.markRead(requireContext(), key);
                refreshUniversalAlertBanner(prefs.isBengali());
                Intent i = new Intent(requireContext(), AlertDetailActivity.class);
                i.putExtra("alert", detailToOpen);
                startActivity(i);
            } else if (getActivity() instanceof MainActivity) {
                ((MainActivity) getActivity()).navigateToTab(R.id.nav_alerts);
            }
        };
        binding.cardHomeAlert.setOnClickListener(openAlertAction);
        binding.btnHomeAlertDetails.setOnClickListener(openAlertAction);

        // WeatherBird Special Services Quick Dock (Controlled in real-time via Cloud Live Control)
        binding.cardHubWeatherCards.setOnClickListener(v -> {
            if (!CloudLiveConfigManager.getCurrentConfig(requireContext()).weatherCardsEnabled) {
                showFeaturePausedDialog(getString(R.string.dock_cards));
                return;
            }
            startActivity(new Intent(requireContext(), WeatherCardStudioActivity.class));
        });
        binding.cardHubAgriculture.setOnClickListener(v -> {
            if (!CloudLiveConfigManager.getCurrentConfig(requireContext()).agricultureEnabled) {
                showFeaturePausedDialog(getString(R.string.dock_agriculture));
                return;
            }
            startActivity(new Intent(requireContext(), AgricultureActivity.class));
        });
        binding.cardHubCommunity.setOnClickListener(v ->
                startActivity(new Intent(requireContext(), com.example.ui.ai.LiveWeatherChatActivity.class)));
        binding.cardHubTravel.setOnClickListener(v -> startActivity(new Intent(requireContext(), TravelWeatherActivity.class)));
        binding.cardHubSeedNursery.setOnClickListener(v ->
                startActivity(new Intent(requireContext(), SeedNurseryActivity.class)));
        binding.cardHubCompare.setOnClickListener(v -> startActivity(new Intent(requireContext(), WeatherComparisonActivity.class)));
        binding.cardHubCalendar.setOnClickListener(v -> startActivity(new Intent(requireContext(), WeatherCalendarActivity.class)));
        binding.cardHubRadar.setOnClickListener(v -> {
            if (!CloudLiveConfigManager.getCurrentConfig(requireContext()).radarMapEnabled) {
                showFeaturePausedDialog(getString(R.string.dock_radar));
                return;
            }
            if (getActivity() instanceof MainActivity) {
                ((MainActivity) getActivity()).navigateToTab(R.id.nav_map);
            }
        });
        binding.cardHubFisheries.setOnClickListener(v ->
                startActivity(new Intent(requireContext(), FisheriesMarineActivity.class)));
        binding.cardHubEmergency.setOnClickListener(v ->
                startActivity(new Intent(requireContext(), EmergencyGuideActivity.class)));
        binding.cardHubShareApp.setOnClickListener(v ->
                WeatherShareHelper.shareAppInvite(requireContext(), prefs.isBengali()));

        binding.cardAdminShutdownWarning.setOnClickListener(v ->
                startActivity(new Intent(requireContext(), CloudLiveControlActivity.class)));

        CloudLiveConfigManager.addListener(liveConfigListener);
        applyLiveControlUi(
                CloudLiveConfigManager.getCurrentConfig(requireContext()),
                CloudLiveConfigManager.isAdminBypassAccount()
        );

        attachTactilePressFeedback(
                binding.cardHubWeatherCards,
                binding.cardHubAgriculture,
                binding.cardHubCommunity,
                binding.cardHubTravel,
                binding.cardHubSeedNursery,
                binding.cardHubCompare,
                binding.cardHubCalendar,
                binding.cardHubRadar,
                binding.cardHubFisheries,
                binding.cardHubEmergency,
                binding.cardHubShareApp,
                binding.cardHomeAiAgent,
                binding.cardHeroWeather
        );

        observeViewModel();
    }

    private void applyLiveControlUi(@NonNull CloudModels.AppLiveControlConfig cfg, boolean adminBypass) {
        if (binding == null || !isAdded()) return;
        boolean isBn = viewModel != null && viewModel.getPrefs().isBengali();

        // 1. Admin Shutdown Bypass Warning Strip
        binding.cardAdminShutdownWarning.setVisibility(
                cfg.appShutdownEnabled && adminBypass ? View.VISIBLE : View.GONE);

        // 2. Cloud Live Notice / Announcement Banner
        String title = isBn ? cfg.bannerTitleBn : cfg.bannerTitleEn;
        if (TextUtils.isEmpty(title)) title = isBn ? cfg.bannerTitleEn : cfg.bannerTitleBn;
        String body = isBn ? cfg.bannerBodyBn : cfg.bannerBodyEn;
        if (TextUtils.isEmpty(body)) body = isBn ? cfg.bannerBodyEn : cfg.bannerBodyBn;

        boolean hasBannerText = !TextUtils.isEmpty(title) || !TextUtils.isEmpty(body);
        if (cfg.bannerEnabled && hasBannerText) {
            binding.cardCloudLiveBanner.setVisibility(View.VISIBLE);
            binding.tvCloudBannerTitle.setVisibility(TextUtils.isEmpty(title) ? View.GONE : View.VISIBLE);
            binding.tvCloudBannerTitle.setText(title != null ? title : "");
            binding.tvCloudBannerBody.setVisibility(TextUtils.isEmpty(body) ? View.GONE : View.VISIBLE);
            binding.tvCloudBannerBody.setText(body != null ? body : "");

            int bgColorRes;
            int fgColorRes;
            int strokeColorRes;
            if ("EMERGENCY".equalsIgnoreCase(cfg.bannerSeverity)) {
                bgColorRes = R.color.severity_emergency_bg;
                fgColorRes = R.color.severity_emergency_text;
                strokeColorRes = R.color.severity_emergency_text;
            } else if ("WARNING".equalsIgnoreCase(cfg.bannerSeverity)) {
                bgColorRes = R.color.severity_warning_bg;
                fgColorRes = R.color.severity_warning_text;
                strokeColorRes = R.color.severity_warning_text;
            } else {
                bgColorRes = R.color.md_primary_container;
                fgColorRes = R.color.md_on_primary_container;
                strokeColorRes = R.color.md_primary;
            }

            int bgColor = ContextCompat.getColor(requireContext(), bgColorRes);
            int fgColor = ContextCompat.getColor(requireContext(), fgColorRes);
            int strokeColor = ContextCompat.getColor(requireContext(), strokeColorRes);

            binding.cardCloudLiveBanner.setCardBackgroundColor(bgColor);
            binding.cardCloudLiveBanner.setStrokeColor(strokeColor);
            binding.tvCloudBannerTitle.setTextColor(fgColor);
            binding.tvCloudBannerBody.setTextColor(fgColor);
            binding.imgCloudBannerLink.setColorFilter(fgColor);

            final String actionUrl = (cfg.bannerActionUrl != null
                    && (cfg.bannerActionUrl.startsWith("https://") || cfg.bannerActionUrl.startsWith("http://")))
                    ? cfg.bannerActionUrl.trim()
                    : "";
            binding.imgCloudBannerLink.setVisibility(actionUrl.isEmpty() ? View.GONE : View.VISIBLE);
            binding.cardCloudLiveBanner.setClickable(!actionUrl.isEmpty());
            binding.cardCloudLiveBanner.setOnClickListener(actionUrl.isEmpty() ? null : v -> {
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(actionUrl)));
                } catch (Exception ignored) {}
            });
        } else {
            binding.cardCloudLiveBanner.setVisibility(View.GONE);
        }

        // 3. Community Live Chat & Seed Nursery are always unlocked
        binding.badgeCommunityLock.setVisibility(View.GONE);
        binding.flCommunityIconBox.setAlpha(1.0f);

        binding.badgeSeedLock.setVisibility(View.GONE);
        binding.flSeedIconBox.setAlpha(1.0f);
    }

    private void showFeaturePausedDialog(@NonNull String featureName) {
        if (!isAdded()) return;
        new MaterialAlertDialogBuilder(requireContext())
                .setIcon(R.drawable.ic_power_switch)
                .setTitle(featureName)
                .setMessage(R.string.feature_paused_by_admin)
                .setPositiveButton(R.string.btn_got_it, (dialog, which) -> dialog.dismiss())
                .show();
    }

    private void showFeatureUnderDevelopmentDialog(@NonNull String featureName) {
        if (!isAdded()) return;
        new MaterialAlertDialogBuilder(requireContext())
                .setIcon(R.drawable.ic_lock_small)
                .setTitle(featureName)
                .setMessage(R.string.feature_coming_soon_msg)
                .setPositiveButton(R.string.btn_got_it, (dialog, which) -> dialog.dismiss())
                .show();
    }

    @android.annotation.SuppressLint("ClickableViewAccessibility")
    private void attachTactilePressFeedback(@NonNull View... views) {
        final android.view.animation.OvershootInterpolator springBack = new android.view.animation.OvershootInterpolator(1.5f);
        final android.view.animation.DecelerateInterpolator pressIn = new android.view.animation.DecelerateInterpolator();
        for (View target : views) {
            if (target == null) continue;
            target.setOnTouchListener((v, event) -> {
                switch (event.getActionMasked()) {
                    case android.view.MotionEvent.ACTION_DOWN:
                        v.animate().cancel();
                        v.animate()
                                .scaleX(0.95f)
                                .scaleY(0.95f)
                                .setDuration(90L)
                                .setInterpolator(pressIn)
                                .start();
                        break;
                    case android.view.MotionEvent.ACTION_UP:
                    case android.view.MotionEvent.ACTION_CANCEL:
                        v.animate().cancel();
                        v.animate()
                                .scaleX(1f)
                                .scaleY(1f)
                                .setDuration(170L)
                                .setInterpolator(springBack)
                                .start();
                        break;
                }
                return false;
            });
        }
    }

    @Override
    public void onHiddenChanged(boolean hidden) {
        super.onHiddenChanged(hidden);
        if (!hidden && viewModel != null && binding != null) {
            refreshUniversalAlertBanner(viewModel.getPrefs().isBengali());
        }
    }

    @Override
    public void onResume() {
        super.onResume();
        if (viewModel != null) {
            PreferencesManager prefs = viewModel.getPrefs();
            if (latestSnapshot != null && binding != null) {
                renderWeather(latestSnapshot, prefs);
            }
            refreshUniversalAlertBanner(prefs.isBengali());
            if (binding != null && isAdded()) {
                applyLiveControlUi(
                        CloudLiveConfigManager.getCurrentConfig(requireContext()),
                        CloudLiveConfigManager.isAdminBypassAccount()
                );
            }
        }
    }

    private void observeViewModel() {
        PreferencesManager prefs = viewModel.getPrefs();

        viewModel.getWeatherState().observe(getViewLifecycleOwner(), state -> {
            if (state == null || binding == null) return;
            binding.swipeRefresh.setRefreshing(state.loading);
            binding.tvTopLocation.setText(formatHeaderLocation(
                    prefs.getActiveLocationName(),
                    prefs.getActiveLocationAdmin(),
                    prefs.getActiveLocationCountry(),
                    prefs.getActiveLat(),
                    prefs.getActiveLon(),
                    prefs.isBengali()));

            if (state.snapshot != null) {
                latestSnapshot = state.snapshot;
                binding.cardErrorState.setVisibility(View.GONE);
                binding.layoutWeatherContent.setVisibility(View.VISIBLE);
                renderWeather(state.snapshot, prefs);
                refreshUniversalAlertBanner(prefs.isBengali());
                binding.getRoot().post(this::refreshNotificationBellBadge);
                if (!state.loading && state.errorMessage != null && !state.errorMessage.isEmpty() && isAdded()) {
                    android.widget.Toast.makeText(requireContext(), state.errorMessage, android.widget.Toast.LENGTH_SHORT).show();
                }
            } else if (!state.loading && state.errorMessage != null) {
                binding.layoutWeatherContent.setVisibility(View.GONE);
                binding.cardErrorState.setVisibility(View.VISIBLE);
                binding.tvErrorDesc.setText(state.errorMessage);
            }
        });

        viewModel.getAllAlerts().observe(getViewLifecycleOwner(), alerts -> {
            latestCloudAlerts = alerts;
            if (alerts != null && isAdded()) {
                for (CloudModels.WeatherAlertItem a : alerts) {
                    if (a == null || a.automated) continue;
                    String key = HomeForecastViews.alertKey(a);
                    if (!key.isEmpty()) {
                        long ts = a.issuedAtMillis > 0L ? a.issuedAtMillis : System.currentTimeMillis();
                        com.example.notifications.NotificationInboxStore.recordNotification(
                                requireContext(),
                                key,
                                com.example.notifications.NotificationInboxStore.CAT_ALERT,
                                a.severity != null ? a.severity : "ADVISORY",
                                a.title != null ? a.title : "",
                                a.description != null ? a.description : "",
                                a.location,
                                ts,
                                a
                        );
                    }
                }
            }
            refreshUniversalAlertBanner(prefs.isBengali());
        });

        viewModel.getPublishedForecasts().observe(getViewLifecycleOwner(), forecasts -> {
            if (binding == null) return;
            if (forecasts != null && isAdded()) {
                for (CloudModels.ManualForecast mf : forecasts) {
                    if (mf == null || mf.id == null || mf.id.trim().isEmpty()) continue;
                    com.example.notifications.NotificationInboxStore.recordNotification(
                            requireContext(),
                            "BULLETIN|" + mf.id.trim(),
                            com.example.notifications.NotificationInboxStore.CAT_BULLETIN,
                            "INFO",
                            mf.title != null && !mf.title.trim().isEmpty()
                                    ? mf.title : getString(R.string.meteorologist_forecast_badge),
                            mf.description != null ? mf.description : "",
                            mf.targetLocation,
                            System.currentTimeMillis(),
                            null
                    );
                }
            }
            CloudModels.ManualForecast matched = findRelevantForecast(
                    forecasts, prefs.getActiveLocationName(), prefs.getActiveLocationAdmin());
            if (matched != null) {
                binding.cardMeteorologistBulletin.setVisibility(View.VISIBLE);
                binding.tvMeteoBadge.setText(matched.overrideAutomated
                        ? getString(R.string.override_active_badge)
                        : getString(R.string.meteorologist_forecast_badge));
                binding.tvMeteoTitle.setText(matched.title);
                binding.tvMeteoBody.setText(matched.description);
                boolean isBn = prefs.isBengali();
                String meta = matched.targetLocation + " • " + matched.forecastDate
                        + " • " + Math.round(matched.minTemp) + "°–" + Math.round(matched.maxTemp) + "°C"
                        + " • " + (isBn ? "বৃষ্টি " : "Rain ") + matched.rainProbability + "%"
                        + (matched.authorName != null && !matched.authorName.trim().isEmpty()
                        ? (" • " + matched.authorName) : "");
                if (matched.overrideAutomated && matched.overrideReason != null && !matched.overrideReason.isEmpty()) {
                    meta += (isBn ? "\nবিশেষ নোট: " : "\nNote: ") + matched.overrideReason;
                }
                binding.tvMeteoMeta.setText(meta);
            } else {
                binding.cardMeteorologistBulletin.setVisibility(View.GONE);
            }
            refreshNotificationBellBadge();
        });
    }

    private void refreshNotificationBellBadge() {
        if (binding == null || !isAdded()) return;
        int unreadNotifs = com.example.notifications.NotificationInboxStore.getUnreadCount(requireContext());
        if (unreadNotifs > 0) {
            binding.tvNotifBadge.setVisibility(View.VISIBLE);
            binding.tvNotifBadge.setText(String.valueOf(Math.min(unreadNotifs, 99)));
        } else {
            binding.tvNotifBadge.setVisibility(View.GONE);
        }
    }

    private void refreshUniversalAlertBanner(boolean isBn) {
        if (binding == null || viewModel == null || !isAdded()) return;

        activeUniversalAlert = HomeForecastViews.resolveUniversalAlert(
                requireContext(), latestSnapshot, latestCloudAlerts, isBn);

        // Also record active severe local alerts into the notification inbox once per day
        if (activeUniversalAlert != null && activeUniversalAlert.detailItem != null) {
            CloudModels.WeatherAlertItem top = activeUniversalAlert.detailItem;
            if ("EMERGENCY".equalsIgnoreCase(top.severity) || "WARNING".equalsIgnoreCase(top.severity)) {
                com.example.notifications.NotificationInboxStore.recordNotification(
                        requireContext(),
                        HomeForecastViews.alertKey(top),
                        com.example.notifications.NotificationInboxStore.CAT_ALERT,
                        top.severity != null ? top.severity : "WARNING",
                        top.title != null ? top.title : "",
                        top.description != null ? top.description : "",
                        top.location,
                        top.issuedAtMillis > 0L ? top.issuedAtMillis : System.currentTimeMillis(),
                        top
                );
            }
        }

        refreshNotificationBellBadge();

        if (getActivity() instanceof MainActivity) {
            ((MainActivity) getActivity()).refreshAlertBadge();
        }

        if (activeUniversalAlert != null) {
            binding.cardHomeAlert.setVisibility(View.VISIBLE);
            binding.tvHomeAlertTitle.setText(activeUniversalAlert.title);
            binding.tvHomeAlertDesc.setText(activeUniversalAlert.message);
        } else {
            binding.cardHomeAlert.setVisibility(View.GONE);
        }
    }

    private void renderWeather(WeatherSnapshot s, PreferencesManager prefs) {
        if (binding == null || !isAdded() || s == null || prefs == null) return;
        boolean isBn = prefs.isBengali();
        binding.tvTopLocation.setText(formatHeaderLocation(
                s.locationName,
                s.adminArea != null && !s.adminArea.isEmpty() ? s.adminArea : prefs.getActiveLocationAdmin(),
                s.country,
                s.latitude,
                s.longitude,
                isBn));

        boolean isOffline = !NetworkStatusHelper.isOnline(requireContext());
        if (isOffline || s.stale) {
            binding.cardOfflineBanner.setVisibility(View.VISIBLE);
            String ageText = NetworkStatusHelper.formatRelativeAge(s.fetchedAtMillis, isBn);
            if (isOffline) {
                binding.tvOfflineBanner.setText(isBn
                        ? "অফলাইন মোড • সংরক্ষিত তথ্য (" + ageText + ") • রিফ্রেশ করতে ট্যাপ করুন"
                        : "Offline Mode • Cached weather (" + ageText + ") • Tap to retry");
            } else {
                binding.tvOfflineBanner.setText(getString(R.string.stale_data_banner, ageText));
            }
        } else {
            binding.cardOfflineBanner.setVisibility(View.GONE);
        }

        // Premium Atmospheric Hero Card
        binding.layoutHeroBg.setBackgroundResource(WeatherFormatter.heroBackgroundRes(s.weatherCode, s.dayTime));
        binding.imgHeroScenic.setImageResource(s.dayTime
                ? R.drawable.bg_hero_scenic_overlay
                : R.drawable.bg_hero_scenic_night);
        binding.imgHeroPillIcon.setImageResource(!s.dayTime && (s.weatherCode == 0 || s.weatherCode == 1)
                ? R.drawable.ic_weather_moon
                : WeatherFormatter.weatherIconRes(s.weatherCode));

        double displayTemp = "F".equals(prefs.getTempUnit())
                ? (s.temperatureC * 9.0 / 5.0) + 32.0
                : s.temperatureC;
        binding.tvCurrentTemp.setText(String.format(Locale.US, "%.0f", displayTemp));
        binding.tvCurrentTempUnit.setText("F".equals(prefs.getTempUnit()) ? "°F" : "°C");
        binding.tvCurrentCondition.setText(WeatherFormatter.weatherDescription(s.weatherCode, isBn));

        String hiLo = getString(R.string.high_low,
                WeatherFormatter.formatTempNumber(s.todayMaxC, prefs),
                WeatherFormatter.formatTempNumber(s.todayMinC, prefs));
        binding.tvFeelsAndHiLo.setText(hiLo);

        // Hero Frosted Glass Live Metrics Bar
        int rainChance = 0;
        if (s.daily != null && !s.daily.isEmpty()) {
            rainChance = s.daily.get(0).rainProbabilityMax;
        } else if (s.hourly != null && !s.hourly.isEmpty()) {
            rainChance = s.hourly.get(0).rainProbability;
        }
        binding.tvHeroHumidity.setText(s.humidity + "%");
        binding.tvHeroWind.setText(WeatherFormatter.formatWind(s.windSpeedKmh, prefs));
        binding.tvHeroRain.setText(rainChance + "%");

        binding.tvLastUpdated.setText(getString(R.string.wb_updated_short,
                WeatherFormatter.formatShortClock(s.fetchedAtMillis, prefs)));
        binding.tvDataSource.setText(R.string.brand_powered_by);

        // Pre-loaded AI Today's Weather Summary (smart weather-change cached, zero clicks needed)
        String summaryKey = AiWeatherSummaryManager.buildLocationKey(s, isBn);
        activeSummaryKey = summaryKey;
        String instantCachedAi = AiWeatherSummaryManager.getLastCachedAiSummary(requireContext(), s, isBn);
        if (instantCachedAi != null && !instantCachedAi.isEmpty()) {
            binding.tvTodaySummary.setText(instantCachedAi);
            binding.tvSummaryAiBadge.setVisibility(View.VISIBLE);
        } else {
            binding.tvTodaySummary.setText(WeatherSummaryEngine.generateTodaySummary(s, isBn));
            binding.tvSummaryAiBadge.setVisibility(View.VISIBLE);
        }
        AiWeatherSummaryManager.loadSummary(requireContext(), s, isBn, new AiWeatherSummaryManager.SummaryCallback() {
            @Override
            public void onLoading(boolean loading) {
                if (binding == null || !isAdded() || !summaryKey.equals(activeSummaryKey)) return;
                binding.progressTodaySummary.setVisibility(loading ? View.VISIBLE : View.GONE);
            }

            @Override
            public void onSummaryReady(@NonNull String summaryText, boolean fromAi) {
                if (binding == null || !isAdded() || !summaryKey.equals(activeSummaryKey)) return;
                binding.tvTodaySummary.setText(summaryText);
                binding.tvSummaryAiBadge.setVisibility(fromAi ? View.VISIBLE : View.GONE);
            }
        });

        binding.tvDailyBriefing.setText(WeatherSummaryEngine.generateDailyBriefing(s, prefs));

        // Atmosphere & Sun Strip
        binding.tvMAqi.setText(WeatherFormatter.aqiCompactLabel(s.usAqi, isBn));
        binding.tvMUv.setText(String.format(Locale.US, "%.1f • %s", s.uvIndex, WeatherFormatter.uvCategoryLabel(s.uvIndex, isBn)));
        binding.tvMPressure.setText(WeatherFormatter.formatPressure(s.pressureHpa, prefs));
        binding.tvMVisibility.setText(String.format(Locale.US, "%.1f km", s.visibilityKm));
        binding.tvMSunrise.setText(formatSunClock(s.sunrise, prefs));
        binding.tvMSunset.setText(formatSunClock(s.sunset, prefs));
    }

    private String formatHeaderLocation(@Nullable String city,
                                        @Nullable String adminArea,
                                        @Nullable String country,
                                        double lat,
                                        double lon,
                                        boolean isBn) {
        return com.example.util.BangladeshDistrictNormalizer.formatDisplayLocation(
                city, adminArea, country, lat, lon, isBn);
    }

    private String formatSunClock(String raw, PreferencesManager prefs) {
        if (raw == null || raw.isEmpty()) return "--:--";
        if (raw.length() >= 16 && raw.contains("T")) {
            return WeatherFormatter.formatIsoTime(raw, prefs);
        }
        return WeatherFormatter.formatRawClock(raw, prefs);
    }

    private CloudModels.ManualForecast findRelevantForecast(List<CloudModels.ManualForecast> list, String loc, String admin) {
        if (list == null || list.isEmpty()) return null;
        String locLower = loc != null ? loc.toLowerCase(Locale.ROOT) : "";
        String adminLower = admin != null ? admin.toLowerCase(Locale.ROOT) : "";
        CloudModels.ManualForecast fallbackNational = null;
        for (CloudModels.ManualForecast mf : list) {
            String target = mf.targetLocation != null ? mf.targetLocation.toLowerCase(Locale.ROOT) : "";
            if (!locLower.isEmpty() && target.contains(locLower)) return mf;
            if (!adminLower.isEmpty() && target.contains(adminLower)) return mf;
            if ("BANGLADESH".equalsIgnoreCase(mf.scopeType) || "GLOBAL".equalsIgnoreCase(mf.scopeType) || target.contains("bangladesh")) {
                if (fallbackNational == null) fallbackNational = mf;
            }
        }
        return fallbackNational != null ? fallbackNational : list.get(0);
    }

    @Override
    public void onPause() {
        super.onPause();
        if (voiceHelper != null) {
            voiceHelper.stop();
        }
    }

    @Override
    public void onDestroyView() {
        CloudLiveConfigManager.removeListener(liveConfigListener);
        if (voiceHelper != null) {
            voiceHelper.shutdown();
            voiceHelper = null;
        }
        super.onDestroyView();
        binding = null;
    }
}
