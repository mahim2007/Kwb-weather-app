package com.example.ui.special;

import android.os.Bundle;
import android.view.View;

import androidx.appcompat.app.AppCompatActivity;

import com.example.R;
import com.example.data.ai.MeghdootAiClient;
import com.example.data.model.WeatherApiModels;
import com.example.data.model.WeatherSnapshot;
import com.example.data.prefs.PreferencesManager;
import com.example.data.repository.WeatherRepository;
import com.example.databinding.ActivityWeatherCalendarBinding;
import com.example.domain.MarkdownFormatter;
import com.example.domain.WeatherFormatter;
import com.example.ui.common.UiInsetsHelper;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;

/**
 * Interactive Weather Calendar supporting 14-day live forecasts, historical weather archive
 * records, and real-time Kaktarua AI insights for any selected date.
 */
public class WeatherCalendarActivity extends AppCompatActivity {

    private ActivityWeatherCalendarBinding binding;
    private WeatherRepository repository;
    private PreferencesManager prefs;
    private WeatherSnapshot cachedForecast;

    private String selectedIsoDate = "";
    private String selectedDateContext = "";
    private String selectedAiFocus = "GENERAL";
    private int activeAiRequestSeq = 0;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityWeatherCalendarBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        UiInsetsHelper.enableAndApplyInsets(this, binding.rootLayout);

        repository = WeatherRepository.getInstance(this);
        prefs = new PreferencesManager(this);
        boolean isBn = prefs.isBengali();
        binding.toolbar.setNavigationOnClickListener(v -> finish());

        String today = new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Calendar.getInstance().getTime());
        selectedIsoDate = today;
        binding.tvCalDate.setText(WeatherFormatter.formatReadableDateFromIso(today, isBn)
                + " • " + prefs.getActiveLocationName());
        binding.tvCalDetails.setText(isBn ? "আবহাওয়ার তথ্য লোড হচ্ছে..." : "Loading weather data...");

        binding.chipGroupCalAi.setOnCheckedStateChangeListener((group, checkedIds) -> {
            if (checkedIds == null || checkedIds.isEmpty()) {
                selectedAiFocus = "GENERAL";
                return;
            }
            int checkedId = checkedIds.get(0);
            if (checkedId == R.id.chip_cal_ai_travel) {
                selectedAiFocus = "TRAVEL";
            } else if (checkedId == R.id.chip_cal_ai_agri) {
                selectedAiFocus = "AGRI";
            } else {
                selectedAiFocus = "GENERAL";
            }
        });

        binding.btnCalAiAnalyze.setOnClickListener(v -> requestCalendarAiAdvice(selectedAiFocus));

        repository.loadWeather(
                prefs.getActiveLocationName(),
                prefs.getActiveLocationAdmin(),
                prefs.getActiveLocationCountry(),
                prefs.getActiveLat(),
                prefs.getActiveLon(),
                new WeatherRepository.ResultCallback<WeatherSnapshot>() {
                    @Override
                    public void onSuccess(WeatherSnapshot data) {
                        if (isFinishing() || isDestroyed()) return;
                        cachedForecast = data;
                        inspectDate(selectedIsoDate);
                    }

                    @Override
                    public void onError(String message) {
                        if (isFinishing() || isDestroyed()) return;
                        binding.layoutCalMetrics.setVisibility(View.GONE);
                        binding.tvCalDetails.setVisibility(View.VISIBLE);
                        binding.tvCalDetails.setText(isBn
                                ? "আবহাওয়ার তথ্য লোড করা যায়নি। ইন্টারনেট সংযোগ যাচাই করুন।"
                                : "Unable to load weather data. Please check your connection.");
                    }
                }
        );

        binding.calendarView.setOnDateChangeListener((view, year, month, dayOfMonth) -> {
            String isoDate = String.format(Locale.US, "%04d-%02d-%02d", year, month + 1, dayOfMonth);
            inspectDate(isoDate);
        });
    }

    private void inspectDate(String isoDate) {
        boolean isBn = prefs.isBengali();
        selectedIsoDate = isoDate;
        selectedDateContext = "";
        activeAiRequestSeq++;

        binding.cardCalAiResult.setVisibility(View.GONE);
        binding.progressCalAi.setVisibility(View.GONE);
        binding.progressCalendar.setVisibility(View.GONE);
        binding.btnCalAiAnalyze.setEnabled(true);

        String niceDate = WeatherFormatter.formatReadableDateFromIso(isoDate, isBn);
        binding.tvCalDate.setText(niceDate + " • " + prefs.getActiveLocationName());

        // Check if within 14-day forecast window
        if (cachedForecast != null && cachedForecast.daily != null) {
            for (WeatherSnapshot.DailyPoint d : cachedForecast.daily) {
                if (isoDate.equals(d.isoDate)) {
                    binding.tvCalTypeBadge.setVisibility(View.VISIBLE);
                    binding.tvCalTypeBadge.setText(isBn ? "পূর্বাভাস" : "Forecast");
                    binding.layoutCalMetrics.setVisibility(View.VISIBLE);
                    binding.tvCalDetails.setVisibility(View.GONE);

                    binding.imgCalWeatherIcon.setImageResource(WeatherFormatter.weatherIconRes(d.weatherCode));
                    binding.tvCalHiLo.setText(WeatherFormatter.formatTempNumber(d.maxTempC, prefs)
                            + " / " + WeatherFormatter.formatTempNumber(d.minTempC, prefs));
                    binding.tvCalCondition.setText(WeatherFormatter.weatherDescription(d.weatherCode, isBn));

                    binding.tvCalStat1Label.setText(R.string.home_rain_chance);
                    binding.tvCalStat1Val.setText(d.rainProbabilityMax + "%");
                    binding.tvCalStat2Label.setText(R.string.metric_wind);
                    binding.tvCalStat2Val.setText(WeatherFormatter.formatWind(d.windSpeedMaxKmh, prefs));
                    binding.tvCalStat3Label.setText(R.string.metric_uv);
                    binding.tvCalStat3Val.setText(String.format(Locale.US, "%.1f", d.uvIndexMax));

                    String sunLine = (isBn ? "সূর্যোদয় " : "Sunrise ") + WeatherFormatter.formatIsoTime(d.sunrise, prefs)
                            + "  •  " + (isBn ? "সূর্যাস্ত " : "Sunset ") + WeatherFormatter.formatIsoTime(d.sunset, prefs);
                    if (d.extendedUncertain) {
                        sunLine += isBn ? "\nদীর্ঘমেয়াদী পূর্বাভাস (৮–১৪ দিন)" : "\nExtended range forecast (Days 8–14)";
                    }
                    binding.tvCalSunNote.setVisibility(View.VISIBLE);
                    binding.tvCalSunNote.setText(sunLine);

                    selectedDateContext = "Forecast Data\nDate: " + isoDate
                            + "\nLocation: " + prefs.getActiveLocationName() + ", " + prefs.getActiveLocationCountry()
                            + "\nCondition: " + WeatherFormatter.weatherDescription(d.weatherCode, false)
                            + "\nHigh/Low: " + String.format(Locale.US, "%.1f°C / %.1f°C", d.maxTempC, d.minTempC)
                            + "\nRain Probability: " + d.rainProbabilityMax + "%, Rainfall: " + String.format(Locale.US, "%.1f mm", d.precipitationSumMm)
                            + "\nMax Wind: " + String.format(Locale.US, "%.1f km/h", d.windSpeedMaxKmh)
                            + "\nMax UV: " + String.format(Locale.US, "%.1f", d.uvIndexMax);
                    return;
                }
            }
        }

        // Past date -> query historical archive safely
        String today = new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Calendar.getInstance().getTime());
        if (isoDate.compareTo(today) < 0) {
            binding.tvCalTypeBadge.setVisibility(View.VISIBLE);
            binding.tvCalTypeBadge.setText(isBn ? "পূর্ববর্তী রেকর্ড" : "Archive");
            binding.layoutCalMetrics.setVisibility(View.GONE);
            binding.tvCalDetails.setVisibility(View.VISIBLE);
            binding.progressCalendar.setVisibility(View.VISIBLE);
            binding.tvCalDetails.setText(isBn
                    ? "পূর্ববর্তী আবহাওয়ার রেকর্ড লোড হচ্ছে..."
                    : "Fetching historical record...");

            repository.fetchHistorical(prefs.getActiveLat(), prefs.getActiveLon(), isoDate, isoDate,
                    new WeatherRepository.ResultCallback<WeatherApiModels.HistoricalArchiveResponse>() {
                        @Override
                        public void onSuccess(WeatherApiModels.HistoricalArchiveResponse data) {
                            if (isFinishing() || isDestroyed() || !isoDate.equals(selectedIsoDate)) return;
                            binding.progressCalendar.setVisibility(View.GONE);
                            if (data != null && data.daily != null && data.daily.time != null && !data.daily.time.isEmpty()) {
                                double maxT = safeDoubleFirst(data.daily.temperature2mMax, 0.0);
                                double minT = safeDoubleFirst(data.daily.temperature2mMin, 0.0);
                                double rain = safeDoubleFirst(data.daily.precipitationSum, 0.0);
                                double wind = safeDoubleFirst(data.daily.windSpeed10mMax, 0.0);
                                int code = safeIntFirst(data.daily.weatherCode, 0);

                                binding.layoutCalMetrics.setVisibility(View.VISIBLE);
                                binding.tvCalDetails.setVisibility(View.GONE);
                                binding.imgCalWeatherIcon.setImageResource(WeatherFormatter.weatherIconRes(code));
                                binding.tvCalHiLo.setText(WeatherFormatter.formatTempNumber(maxT, prefs)
                                        + " / " + WeatherFormatter.formatTempNumber(minT, prefs));
                                binding.tvCalCondition.setText(WeatherFormatter.weatherDescription(code, isBn));

                                binding.tvCalStat1Label.setText(R.string.metric_precipitation);
                                binding.tvCalStat1Val.setText(String.format(Locale.US, "%.1f mm", rain));
                                binding.tvCalStat2Label.setText(R.string.metric_wind);
                                binding.tvCalStat2Val.setText(WeatherFormatter.formatWind(wind, prefs));
                                binding.tvCalStat3Label.setText(isBn ? "ধরন" : "Record");
                                binding.tvCalStat3Val.setText(isBn ? "আর্কাইভ" : "Verified");
                                binding.tvCalSunNote.setVisibility(View.GONE);

                                selectedDateContext = "Historical Weather Record\nDate: " + isoDate
                                        + "\nLocation: " + prefs.getActiveLocationName() + ", " + prefs.getActiveLocationCountry()
                                        + "\nCondition: " + WeatherFormatter.weatherDescription(code, false)
                                        + "\nHigh/Low: " + String.format(Locale.US, "%.1f°C / %.1f°C", maxT, minT)
                                        + "\nTotal Rainfall: " + String.format(Locale.US, "%.1f mm", rain);
                            } else {
                                binding.layoutCalMetrics.setVisibility(View.GONE);
                                binding.tvCalDetails.setVisibility(View.VISIBLE);
                                binding.tvCalDetails.setText(isBn
                                        ? niceDate + " তারিখের রেকর্ড এখনো তৈরি হয়নি (সাম্প্রতিক ১–২ দিনের তথ্য হালনাগাদ হতে কিছুটা সময় লাগে)।"
                                        : "No archive record yet for " + niceDate + " (recent 1–2 days take a short time to finalize).");
                                selectedDateContext = "Date: " + isoDate + " (Recent past date) at " + prefs.getActiveLocationName();
                            }
                        }

                        @Override
                        public void onError(String message) {
                            if (isFinishing() || isDestroyed() || !isoDate.equals(selectedIsoDate)) return;
                            binding.progressCalendar.setVisibility(View.GONE);
                            binding.layoutCalMetrics.setVisibility(View.GONE);
                            binding.tvCalDetails.setVisibility(View.VISIBLE);
                            binding.tvCalDetails.setText(isBn
                                    ? "পূর্ববর্তী আবহাওয়া রেকর্ড এই মুহূর্তে পাওয়া যাচ্ছে না।"
                                    : "Historical archive is temporarily unavailable.");
                        }
                    });
        } else {
            binding.tvCalTypeBadge.setVisibility(View.VISIBLE);
            binding.tvCalTypeBadge.setText(isBn ? "মৌসুমি ধারণা" : "Seasonal");
            binding.layoutCalMetrics.setVisibility(View.GONE);
            binding.tvCalDetails.setVisibility(View.VISIBLE);
            binding.tvCalDetails.setText(isBn
                    ? "নির্ভরযোগ্য পূর্বাভাস আগামী ১৪ দিন পর্যন্ত পাওয়া যায়। এর পরের তারিখের জন্য নিচের AI বাটনে ট্যাপ করে মৌসুমি ধারণা জেনে নিন।"
                    : "Numerical forecasts cover the next 14 days. Tap AI below for seasonal planning guidance.");
            selectedDateContext = "Future Date beyond 14-day forecast window: " + isoDate
                    + " at " + prefs.getActiveLocationName() + ", " + prefs.getActiveLocationCountry()
                    + ". Provide honest seasonal climate expectations only.";
        }
    }

    private double safeDoubleFirst(List<Double> list, double fallback) {
        if (list == null || list.isEmpty() || list.get(0) == null) return fallback;
        return list.get(0);
    }

    private int safeIntFirst(List<Integer> list, int fallback) {
        if (list == null || list.isEmpty() || list.get(0) == null) return fallback;
        return list.get(0);
    }

    private void requestCalendarAiAdvice(String focusMode) {
        boolean isBn = prefs.isBengali();
        final int reqId = ++activeAiRequestSeq;
        String niceDate = WeatherFormatter.formatReadableDateFromIso(selectedIsoDate, isBn);

        binding.cardCalAiResult.setVisibility(View.VISIBLE);
        binding.progressCalAi.setVisibility(View.VISIBLE);
        binding.btnCalAiAnalyze.setEnabled(false);
        binding.tvCalAiTitle.setText(getString(R.string.wb_cal_ai_result_title) + " • " + niceDate);
        binding.tvCalAiResult.setText(isBn
                ? niceDate + " তারিখের পরামর্শ তৈরি হচ্ছে..."
                : "Generating AI advice for " + niceDate + "...");

        String sysPrompt = isBn
                ? "আপনি কাকতাড়ুয়া আবহাওয়া অ্যাপের (কাকতাড়ুয়া ওয়েদারবার্ড) স্মার্ট আবহাওয়া ক্যালেন্ডার পরামর্শদাতা। কখনো \"নমস্কার\" বলবেন না এবং অযাচিতভাবে কোনো ওয়েবসাইট লিংক লিখবেন না। প্রদত্ত বাস্তব আবহাওয়া তথ্যের উপর ভিত্তি করে সহজ বাংলায় ৩–৪টি সংক্ষিপ্ত পয়েন্টে পরামর্শ দিন। ১৪ দিনের বাইরের তারিখ হলে স্পষ্ট করে বলবেন যে নির্দিষ্ট পূর্বাভাস নেই, কেবল মৌসুমি ধারণা দেওয়া হচ্ছে।"
                : "You are Kaktarua WeatherBird's Calendar Weather Advisor. Never include unsolicited website URLs. Give 3–4 short, practical bullet points based strictly on the provided weather data. Beyond 14 days, state clearly that only seasonal guidance is given.";

        String focusInstruction;
        if ("TRAVEL".equals(focusMode)) {
            focusInstruction = isBn
                    ? "এই তারিখে ভ্রমণ, যাতায়াত, রাস্তা/নৌপথের ঝুঁকি ও পোশাক নিয়ে সংক্ষিপ্ত পরামর্শ দিন।"
                    : "Focus on travel, road safety, clothing, and umbrella protection for this date.";
        } else if ("AGRI".equals(focusMode)) {
            focusInstruction = isBn
                    ? "এই তারিখে সেচ, স্প্রে, ফসল কাটা বা শুকানোর জন্য কৃষকের উপযোগী সংক্ষিপ্ত পরামর্শ দিন।"
                    : "Focus on practical irrigation, spraying, harvesting, or drying guidance for farmers.";
        } else {
            focusInstruction = isBn
                    ? "এই তারিখের আবহাওয়ার সারসংক্ষেপ, পোশাক ও বাইরের কাজের উপযোগিতা সংক্ষেপে বলুন।"
                    : "Summarize the day's outlook, clothing, and outdoor suitability concisely.";
        }

        String contextData = selectedDateContext.isEmpty()
                ? ("Date: " + selectedIsoDate + ", Location: " + prefs.getActiveLocationName())
                : selectedDateContext;
        String userPrompt = "SELECTED DATE DATA:\n" + contextData + "\n\nREQUEST:\n" + focusInstruction;

        MeghdootAiClient.generateGroundedStream(this, sysPrompt, userPrompt, isBn, new MeghdootAiClient.StreamCallback() {
            @Override
            public void onChunk(String partialFullText) {
                if (reqId != activeAiRequestSeq || isFinishing() || isDestroyed()) return;
                binding.tvCalAiResult.setText(MarkdownFormatter.format(partialFullText));
            }

            @Override
            public void onComplete(String fullText) {
                if (reqId != activeAiRequestSeq || isFinishing() || isDestroyed()) return;
                binding.progressCalAi.setVisibility(View.GONE);
                binding.btnCalAiAnalyze.setEnabled(true);
                binding.tvCalAiResult.setText(MarkdownFormatter.format(fullText));
            }

            @Override
            public void onError(String userMessage) {
                if (reqId != activeAiRequestSeq || isFinishing() || isDestroyed()) return;
                binding.progressCalAi.setVisibility(View.GONE);
                binding.btnCalAiAnalyze.setEnabled(true);
                binding.tvCalAiResult.setText(userMessage);
            }
        });
    }
}
