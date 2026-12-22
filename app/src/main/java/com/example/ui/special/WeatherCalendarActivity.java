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
import java.util.Locale;

/**
 * Interactive Weather Calendar supporting 14-day live forecasts, Open-Meteo historical archive
 * records, and real-time Meghdoot / WeatherBird AI insights for any selected date.
 */
public class WeatherCalendarActivity extends AppCompatActivity {

    private ActivityWeatherCalendarBinding binding;
    private WeatherRepository repository;
    private PreferencesManager prefs;
    private WeatherSnapshot cachedForecast;

    private String selectedIsoDate = "";
    private String selectedDateContext = "";
    private boolean selectedDateHasMetrics = false;
    private int activeAiRequestSeq = 0;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityWeatherCalendarBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        UiInsetsHelper.enableAndApplyInsets(this, binding.rootLayout);

        repository = WeatherRepository.getInstance(this);
        prefs = new PreferencesManager(this);
        binding.toolbar.setNavigationOnClickListener(v -> finish());

        String today = new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Calendar.getInstance().getTime());
        selectedIsoDate = today;
        binding.tvCalDate.setText(today + " • " + prefs.getActiveLocationName());
        binding.tvCalDetails.setText(prefs.isBengali() ? "আবহাওয়ার তথ্য লোড হচ্ছে..." : "Loading weather data...");

        binding.btnCalAiAnalyze.setOnClickListener(v -> requestCalendarAiAdvice("GENERAL"));
        binding.chipCalAiGeneral.setOnClickListener(v -> requestCalendarAiAdvice("GENERAL"));
        binding.chipCalAiTravel.setOnClickListener(v -> requestCalendarAiAdvice("TRAVEL"));
        binding.chipCalAiAgri.setOnClickListener(v -> requestCalendarAiAdvice("AGRI"));

        repository.loadWeather(
                prefs.getActiveLocationName(),
                prefs.getActiveLocationAdmin(),
                prefs.getActiveLocationCountry(),
                prefs.getActiveLat(),
                prefs.getActiveLon(),
                new WeatherRepository.ResultCallback<WeatherSnapshot>() {
                    @Override
                    public void onSuccess(WeatherSnapshot data) {
                        cachedForecast = data;
                        inspectDate(today);
                    }

                    @Override
                    public void onError(String message) {
                        binding.tvCalDetails.setText("Unable to load weather: " + message);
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
        selectedDateHasMetrics = false;
        activeAiRequestSeq++;

        binding.cardCalAiResult.setVisibility(View.GONE);
        binding.progressCalAi.setVisibility(View.GONE);
        binding.btnCalAiAnalyze.setEnabled(true);
        binding.tvCalDate.setText(isoDate + " • " + prefs.getActiveLocationName());

        // Check if within 14-day forecast window
        if (cachedForecast != null && cachedForecast.daily != null) {
            for (WeatherSnapshot.DailyPoint d : cachedForecast.daily) {
                if (isoDate.equals(d.isoDate)) {
                    String details = (isBn ? "আবহাওয়া: " : "Condition: ") + WeatherFormatter.weatherDescription(d.weatherCode, isBn)
                            + "\n" + (isBn ? "সর্বোচ্চ / সর্বনিম্ন: " : "High / Low: ") + WeatherFormatter.formatTemp(d.maxTempC, prefs) + " / " + WeatherFormatter.formatTemp(d.minTempC, prefs)
                            + "\n" + (isBn ? "বৃষ্টির সম্ভাবনা: " : "Rain Probability: ") + d.rainProbabilityMax + "% (" + String.format(Locale.US, "%.1f mm", d.precipitationSumMm) + ")"
                            + "\n" + (isBn ? "সর্বোচ্চ বাতাস: " : "Max Wind: ") + WeatherFormatter.formatWind(d.windSpeedMaxKmh, prefs)
                            + "\n" + (isBn ? "সর্বোচ্চ ইউভি সূচক: " : "Max UV Index: ") + String.format(Locale.US, "%.1f", d.uvIndexMax)
                            + "\n" + (isBn ? "সূর্যোদয় / সূর্যাস্ত: " : "Sunrise / Sunset: ") + WeatherFormatter.formatIsoTime(d.sunrise, prefs) + " / " + WeatherFormatter.formatIsoTime(d.sunset, prefs)
                            + (d.extendedUncertain
                            ? (isBn ? "\nদ্রষ্টব্য: দীর্ঘমেয়াদী পূর্বাভাসে (৮–১৪ দিন) অনিশ্চয়তা তুলনামূলক বেশি।"
                            : "\nNote: Extended range (Day 8–14) carries higher forecast uncertainty.")
                            : "");
                    binding.tvCalDetails.setText(details);
                    selectedDateHasMetrics = true;
                    selectedDateContext = "Forecast Data\nDate: " + isoDate
                            + "\nLocation: " + prefs.getActiveLocationName() + ", " + prefs.getActiveLocationCountry()
                            + "\nCondition: " + WeatherFormatter.weatherDescription(d.weatherCode, false)
                            + "\nHigh/Low: " + String.format(Locale.US, "%.1f°C / %.1f°C", d.maxTempC, d.minTempC)
                            + "\nRain Probability: " + d.rainProbabilityMax + "%, Total Precipitation: " + String.format(Locale.US, "%.1f mm", d.precipitationSumMm)
                            + "\nMax Wind: " + String.format(Locale.US, "%.1f km/h", d.windSpeedMaxKmh)
                            + "\nMax UV: " + String.format(Locale.US, "%.1f", d.uvIndexMax)
                            + "\nSunrise/Sunset: " + d.sunrise + " / " + d.sunset
                            + (d.extendedUncertain ? "\nUncertainty: Extended range (Day 8-14)" : "");
                    return;
                }
            }
        }

        // Check if past date (query Open-Meteo Historical Archive)
        String today = new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Calendar.getInstance().getTime());
        if (isoDate.compareTo(today) < 0) {
            binding.progressCalendar.setVisibility(View.VISIBLE);
            binding.tvCalDetails.setText(isBn
                    ? "পূর্ববর্তী আবহাওয়ার রেকর্ড লোড হচ্ছে..."
                    : "Fetching historical weather archive...");
            repository.fetchHistorical(prefs.getActiveLat(), prefs.getActiveLon(), isoDate, isoDate,
                    new WeatherRepository.ResultCallback<WeatherApiModels.HistoricalArchiveResponse>() {
                        @Override
                        public void onSuccess(WeatherApiModels.HistoricalArchiveResponse data) {
                            if (!isoDate.equals(selectedIsoDate)) return;
                            binding.progressCalendar.setVisibility(View.GONE);
                            if (data != null && data.daily != null && data.daily.time != null && !data.daily.time.isEmpty()) {
                                double maxT = data.daily.temperature2mMax != null && data.daily.temperature2mMax.get(0) != null ? data.daily.temperature2mMax.get(0) : 0;
                                double minT = data.daily.temperature2mMin != null && data.daily.temperature2mMin.get(0) != null ? data.daily.temperature2mMin.get(0) : 0;
                                double rain = data.daily.precipitationSum != null && data.daily.precipitationSum.get(0) != null ? data.daily.precipitationSum.get(0) : 0;
                                int code = data.daily.weatherCode != null && data.daily.weatherCode.get(0) != null ? data.daily.weatherCode.get(0) : 0;
                                String text = (isBn ? "পূর্ববর্তী আবহাওয়া রেকর্ড\n" : "Historical Weather Record\n")
                                        + (isBn ? "আবহাওয়া: " : "Condition: ") + WeatherFormatter.weatherDescription(code, isBn)
                                        + "\n" + (isBn ? "সর্বোচ্চ / সর্বনিম্ন: " : "High / Low: ") + WeatherFormatter.formatTemp(maxT, prefs) + " / " + WeatherFormatter.formatTemp(minT, prefs)
                                        + "\n" + (isBn ? "মোট বৃষ্টিপাত: " : "Total Rainfall: ") + String.format(Locale.US, "%.1f mm", rain);
                                binding.tvCalDetails.setText(text);
                                selectedDateHasMetrics = true;
                                selectedDateContext = "Historical Weather Record\nDate: " + isoDate
                                        + "\nLocation: " + prefs.getActiveLocationName() + ", " + prefs.getActiveLocationCountry()
                                        + "\nCondition: " + WeatherFormatter.weatherDescription(code, false)
                                        + "\nHigh/Low: " + String.format(Locale.US, "%.1f°C / %.1f°C", maxT, minT)
                                        + "\nTotal Rainfall: " + String.format(Locale.US, "%.1f mm", rain);
                            } else {
                                binding.tvCalDetails.setText(isBn
                                        ? isoDate + " তারিখের কোনো আর্কাইভ রেকর্ড এখনো পাওয়া যায়নি (সাম্প্রতিক ১-২ দিনের তথ্য প্রসেস হতে কিছুটা সময় লাগে)।"
                                        : "No historical archive record available for " + isoDate + " (recent 1–2 days may still be processing).");
                                selectedDateContext = "Date: " + isoDate + " (Recent past date without finalized archive data yet) at " + prefs.getActiveLocationName();
                            }
                        }

                        @Override
                        public void onError(String message) {
                            if (!isoDate.equals(selectedIsoDate)) return;
                            binding.progressCalendar.setVisibility(View.GONE);
                            binding.tvCalDetails.setText("Historical archive unavailable: " + message);
                        }
                    });
        } else {
            binding.tvCalDetails.setText(isBn
                    ? "নির্ভরযোগ্য সংখ্যাত্মক আবহাওয়া পূর্বাভাস আগামী ১৪ দিন পর্যন্ত পাওয়া যায়। এর পরের তারিখের জন্য নিচের AI বাটনে ট্যাপ করে ঋতুভিত্তিক সাধারণ আবহাওয়া ধারণা জানতে পারবেন।"
                    : "Reliable numerical forecast data is available up to 14 days ahead. Tap WeatherBird AI below for general seasonal planning guidance without fabricated forecasts.");
            selectedDateContext = "Future Date beyond 14-day forecast window: " + isoDate
                    + " at " + prefs.getActiveLocationName() + ", " + prefs.getActiveLocationCountry()
                    + ". No numerical forecast is available for this date; provide honest seasonal climate expectations only.";
        }
    }

    private void requestCalendarAiAdvice(String focusMode) {
        boolean isBn = prefs.isBengali();
        final int reqId = ++activeAiRequestSeq;

        binding.cardCalAiResult.setVisibility(View.VISIBLE);
        binding.progressCalAi.setVisibility(View.VISIBLE);
        binding.btnCalAiAnalyze.setEnabled(false);
        binding.tvCalAiTitle.setText(getString(R.string.wb_cal_ai_result_title) + " • " + selectedIsoDate);
        binding.tvCalAiResult.setText(isBn
                ? selectedIsoDate + " তারিখের আবহাওয়া বিশ্লেষণ করে AI পরামর্শ তৈরি হচ্ছে..."
                : "Generating WeatherBird AI guidance for " + selectedIsoDate + "...");

        String sysPrompt = isBn
                ? "আপনি কাকতাড়ুয়া আবহাওয়া অ্যাপের (কাকতাড়ুয়া ওয়েদারবার্ড, রংপুর বিভাগ) স্মার্ট আবহাওয়া ক্যালেন্ডার পরামর্শদাতা। কখনো \"নমস্কার\" বলবেন না এবং অযাচিতভাবে কোনো ওয়েবসাইট লিংক লিখবেন না। প্রদত্ত বাস্তব আবহাওয়া তথ্যের উপর ভিত্তি করে সহজ বাংলায় ৩–৫টি স্পষ্ট পয়েন্টে পরামর্শ দিন। ১৪ দিনের বাইরের তারিখ হলে স্পষ্ট করে বলবেন যে নির্দিষ্ট পূর্বাভাস নেই, কেবল মৌসুমি সাধারণ ধারণা দেওয়া হচ্ছে। কোনো তথ্য বানিয়ে বলবেন না। প্রয়োজনে **বোল্ড** ও বুলেট পয়েন্ট ব্যবহার করুন।"
                : "You are the Kaktarua WeatherBird (Rangpur Division) Calendar Weather Advisor. Never include unsolicited website URLs. Based strictly on the provided weather data for the selected date, provide 3–5 concise, practical bullet points. If the date is beyond 14 days, transparently state no numerical forecast exists and share only general seasonal climate context. Never fabricate numbers.";

        String focusInstruction;
        if ("TRAVEL".equals(focusMode)) {
            focusInstruction = isBn
                    ? "এই তারিখে ভ্রমণ, যাতায়াত, রাস্তা/নৌপথের ঝুঁকি এবং পোশাক ও ছাতা/সতর্কতা নিয়ে নির্দিষ্ট পরামর্শ দিন।"
                    : "Focus on travel, road/river safety, clothing, and umbrella/sun protection for this date.";
        } else if ("AGRI".equals(focusMode)) {
            focusInstruction = isBn
                    ? "এই তারিখের আবহাওয়া অনুযায়ী কৃষি কাজ, সেচ, ফসল কাটা বা শুকানো এবং মাঠের কাজের জন্য বাস্তবসম্মত পরামর্শ দিন।"
                    : "Focus on practical field work, irrigation, harvesting, or crop drying guidance for this date.";
        } else {
            focusInstruction = isBn
                    ? "এই তারিখের আবহাওয়ার সারসংক্ষেপ, পোশাক, বাইরের কাজ/অনুষ্ঠান এবং প্রয়োজনীয় সতর্কতা সংক্ষেপে বলুন।"
                    : "Summarize the day's weather outlook, recommended clothing, outdoor/event suitability, and key precautions.";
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
