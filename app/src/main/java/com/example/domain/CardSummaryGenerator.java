package com.example.domain;

import com.example.data.model.WeatherSnapshot;
import com.example.data.remote.BangladeshBatchWeatherClient;

import java.util.ArrayList;
import java.util.List;

/**
 * Generates concise, natural, editorial-quality Bengali & English weather card summaries
 * strictly from live Open-Meteo hourly & daily data (rain probability, fog duration hours,
 * sunshine/cloudiness, and temperature comfort).
 */
public final class CardSummaryGenerator {

    private CardSummaryGenerator() {}

    public static String fromSnapshot(WeatherSnapshot s, boolean isBn) {
        if (s == null) return "";

        int maxRainProb = 0;
        int fogEndHour = -1;
        int dayCloudSum = 0;
        int dayCloudCount = 0;

        if (s.hourly != null) {
            int limit = Math.min(24, s.hourly.size());
            for (int i = 0; i < limit; i++) {
                WeatherSnapshot.HourlyPoint hp = s.hourly.get(i);
                if (hp.rainProbability > maxRainProb) maxRainProb = hp.rainProbability;

                int hour = parseHour(hp.isoTime);
                boolean foggyHour = hp.fogSeverity >= FogAndSunshineAnalyzer.FOG_MODERATE
                        || hp.weatherCode == 45 || hp.weatherCode == 48
                        || (hp.visibilityKm > 0 && hp.visibilityKm < 3.5)
                        || (hour >= 4 && hour <= 15 && hp.humidity >= 85 && hp.windSpeedKmh <= 12.0 && hp.temperatureC <= 23.0);
                if (foggyHour && hour >= 5 && hour <= 16) {
                    fogEndHour = Math.max(fogEndHour, hour);
                }

                if (hour >= 8 && hour <= 16) {
                    dayCloudSum += Math.max(hp.cloudCover, hp.cloudCoverLow);
                    dayCloudCount++;
                }
            }
        }

        int avgDayCloud = dayCloudCount > 0 ? (dayCloudSum / dayCloudCount) : Math.max(s.cloudCover, s.cloudCoverLow);
        boolean activeFog = s.fogSeverity >= FogAndSunshineAnalyzer.FOG_MODERATE
                || s.weatherCode == 45 || s.weatherCode == 48
                || (s.visibilityKm > 0 && s.visibilityKm < 3.0);
        boolean lowSun = activeFog || fogEndHour >= 12 || avgDayCloud >= 68
                || (s.todaySunshinePercent >= 0 && s.todaySunshinePercent < 40);

        List<String> parts = new ArrayList<>();
        if (isBn) {
            // 1. Rain status
            if (maxRainProb < 20) {
                parts.add("আজকে বৃষ্টির সম্ভাবনা নেই");
            } else if (maxRainProb < 50) {
                parts.add("হালকা বৃষ্টির সামান্য সম্ভাবনা রয়েছে (" + toBanglaDigits(String.valueOf(maxRainProb)) + "%)");
            } else {
                parts.add("বৃষ্টি বা দমকা হাওয়ার জোরালো সম্ভাবনা রয়েছে (" + toBanglaDigits(String.valueOf(maxRainProb)) + "%)");
            }

            // 2. Fog status & duration
            if (s.fogClearHour >= 24 || (activeFog && fogEndHour >= 15)) {
                parts.add("দিনের বড় অংশে ঘন কুয়াশা বিরাজ করতে পারে");
            } else if (fogEndHour >= 6) {
                parts.add(formatBanglaHourWindow(fogEndHour) + " পর্যন্ত কুয়াশা থাকতে পারে");
            } else if (activeFog) {
                parts.add("কুয়াশাচ্ছন্ন আবহাওয়া বিরাজ করছে");
            }

            // 3. Sunshine / cloudiness
            if (lowSun) {
                parts.add("কুয়াশা ও মেঘের কারণে রোদের দেখা কম মিলতে পারে");
            } else if (avgDayCloud >= 40 || s.fogSeverity == FogAndSunshineAnalyzer.FOG_MIST) {
                parts.add("হালকা কুয়াশা বা মেঘের ফাঁকে ম্লান রোদ থাকতে পারে");
            } else {
                parts.add("আকাশ পরিষ্কার ও রোদ থাকার সম্ভাবনা রয়েছে");
            }

            // 4. Thermal comfort
            if (s.todayMaxC >= 36.0) {
                parts.add("দুপুরে তীব্র গরম অনুভূত হতে পারে");
            } else if (s.todayMinC <= 13.0) {
                parts.add("ভোর ও রাতে শীতের তীব্রতা বেশি থাকবে");
            }
            return String.join("। ", parts) + "।";
        } else {
            if (maxRainProb < 20) {
                parts.add("No rain expected today");
            } else if (maxRainProb < 50) {
                parts.add("Light scattered showers possible (" + maxRainProb + "%)");
            } else {
                parts.add("High chance of rain or showers (" + maxRainProb + "%)");
            }

            if (s.fogClearHour >= 24 || (activeFog && fogEndHour >= 15)) {
                parts.add("Dense fog likely across much of the day");
            } else if (fogEndHour >= 6) {
                parts.add("Fog may linger until " + formatEnglishHour(fogEndHour));
            } else if (activeFog) {
                parts.add("Foggy conditions active");
            }

            if (lowSun) {
                parts.add("limited sunshine expected due to fog or low cloud");
            } else if (avgDayCloud >= 40 || s.fogSeverity == FogAndSunshineAnalyzer.FOG_MIST) {
                parts.add("hazy or intermittent sunny intervals");
            } else {
                parts.add("mostly bright with good sunshine");
            }

            if (s.todayMaxC >= 36.0) {
                parts.add("intense midday heat expected");
            } else if (s.todayMinC <= 13.0) {
                parts.add("chilly morning and night conditions");
            }
            return String.join(", ", parts) + ".";
        }
    }

    public static String fromDistrictData(BangladeshBatchWeatherClient.DistrictWeatherData d, boolean isExtremeHigh, boolean isBn) {
        return fromDistrictData(d, isExtremeHigh, false, isBn);
    }

    public static String fromDistrictData(BangladeshBatchWeatherClient.DistrictWeatherData d,
                                          boolean isExtremeHigh, boolean isLiveMode, boolean isBn) {
        if (d == null) return "";
        List<String> parts = new ArrayList<>();
        if (isBn) {
            if (isLiveMode) {
                parts.add("বর্তমান আর্দ্রতা " + toBanglaDigits(String.valueOf(d.humidity))
                        + "% ও বাতাসের গতি " + toBanglaDigits(String.valueOf(Math.round(d.windSpeedKmh))) + " কিমি/ঘণ্টা");
            }
            if (d.rainProbMax < 20) {
                parts.add("আজকে বৃষ্টির সম্ভাবনা নেই");
            } else if (d.rainProbMax < 50) {
                parts.add("হালকা বৃষ্টির সম্ভাবনা (" + toBanglaDigits(String.valueOf(d.rainProbMax)) + "%)");
            } else {
                parts.add("বৃষ্টির উচ্চ সম্ভাবনা (" + toBanglaDigits(String.valueOf(d.rainProbMax)) + "%)");
            }

            if (d.weatherCode == 45 || d.weatherCode == 48 || (!isExtremeHigh && d.minTempC <= 16.0 && d.humidity >= 80)) {
                parts.add("সকাল থেকে দুপুর পর্যন্ত কুয়াশা থাকতে পারে");
            }

            if (d.cloudCover >= 65) {
                parts.add("আকাশে মেঘের উপস্থিতি বেশি থাকতে পারে");
            } else if (isExtremeHigh) {
                parts.add("তীব্র রোদ ও গরম অনুভূত হতে পারে");
            } else {
                parts.add("শীতল হাওয়া ও হালকা রোদ থাকতে পারে");
            }
            return String.join("। ", parts) + "।";
        } else {
            if (isLiveMode) {
                parts.add("Live humidity " + d.humidity + "% with " + Math.round(d.windSpeedKmh) + " km/h wind");
            }
            if (d.rainProbMax < 20) parts.add("No rain expected today");
            else if (d.rainProbMax < 50) parts.add("Slight chance of rain (" + d.rainProbMax + "%)");
            else parts.add("High chance of rain (" + d.rainProbMax + "%)");

            if (d.weatherCode == 45 || d.weatherCode == 48 || (!isExtremeHigh && d.minTempC <= 16.0 && d.humidity >= 80)) {
                parts.add("morning fog likely");
            }

            if (d.cloudCover >= 65) parts.add("mostly cloudy skies");
            else if (isExtremeHigh) parts.add("bright sun and intense warmth");
            else parts.add("cool breeze with gentle sunlight");

            return String.join(", ", parts) + ".";
        }
    }

    private static int parseHour(String isoTime) {
        if (isoTime == null || isoTime.length() < 13) return -1;
        try {
            return Integer.parseInt(isoTime.substring(11, 13));
        } catch (Exception e) {
            return -1;
        }
    }

    private static String formatBanglaHourWindow(int hour24) {
        if (hour24 < 12) {
            return "সকাল " + toBanglaDigits(String.valueOf(hour24)) + "টা";
        } else if (hour24 == 12) {
            return "দুপুর ১২টা";
        } else {
            return "দুপুর " + toBanglaDigits(String.valueOf(hour24 - 12)) + "টা";
        }
    }

    private static String formatEnglishHour(int hour24) {
        if (hour24 < 12) return hour24 + " AM";
        if (hour24 == 12) return "12 PM";
        return (hour24 - 12) + " PM";
    }

    public static String toBanglaDigits(String input) {
        if (input == null) return "";
        char[] bn = {'০', '১', '২', '৩', '৪', '৫', '৬', '৭', '৮', '৯'};
        StringBuilder sb = new StringBuilder(input.length());
        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);
            if (c >= '0' && c <= '9') sb.append(bn[c - '0']);
            else sb.append(c);
        }
        return sb.toString();
    }
}
