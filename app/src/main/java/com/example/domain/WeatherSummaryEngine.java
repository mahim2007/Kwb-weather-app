package com.example.domain;

import com.example.data.model.WeatherSnapshot;

import java.util.ArrayList;
import java.util.List;

/**
 * Generates human-readable weather summaries ("আজকের আবহাওয়া সংক্ষেপ"),
 * morning/evening daily briefings, and outdoor activity planning windows
 * strictly from real Open-Meteo weather metrics.
 */
public final class WeatherSummaryEngine {

    private WeatherSummaryEngine() {}

    public static String generateTodaySummary(WeatherSnapshot s, boolean isBn) {
        if (s == null) return "";

        int maxRainProb = 0;
        boolean afternoonRain = false;
        int checkHours = s.hourly != null ? Math.min(s.hourly.size(), 18) : 0;
        for (int i = 0; i < checkHours; i++) {
            WeatherSnapshot.HourlyPoint hp = s.hourly.get(i);
            if (hp.rainProbability > maxRainProb) maxRainProb = hp.rainProbability;
            String hh = WeatherFormatter.formatIsoHour(hp.isoTime);
            if ((hh.startsWith("13") || hh.startsWith("14") || hh.startsWith("15")
                    || hh.startsWith("16") || hh.startsWith("17")) && hp.rainProbability >= 45) {
                afternoonRain = true;
            }
        }
        if (maxRainProb == 0 && s.daily != null && !s.daily.isEmpty()) {
            maxRainProb = s.daily.get(0).rainProbabilityMax;
        }

        String desc = WeatherFormatter.weatherDescription(s.weatherCode, isBn);
        StringBuilder sb = new StringBuilder();

        if (isBn) {
            sb.append("আজ ").append(s.locationName).append("-এ ");
            if (desc.contains("আকাশ")) {
                sb.append(desc).append(" থাকতে পারে");
            } else {
                sb.append(desc).append(" আবহাওয়া বিরাজ করতে পারে");
            }
            sb.append(" (বর্তমান তাপমাত্রা ").append(Math.round(s.temperatureC)).append("°C, আর্দ্রতা ")
                    .append(s.humidity).append("%)। ");

            // Rain status
            if (maxRainProb >= 60) {
                sb.append(afternoonRain ? "বিকেলে বৃষ্টির জোরালো সম্ভাবনা রয়েছে (" : "বৃষ্টির উচ্চ সম্ভাবনা রয়েছে (")
                        .append(maxRainProb).append("%)। ");
            } else if (maxRainProb >= 30) {
                sb.append("হালকা থেকে মাঝারি বৃষ্টির সম্ভাবনা রয়েছে (").append(maxRainProb).append("%)। ");
            } else {
                sb.append("বড় ধরনের বৃষ্টির সম্ভাবনা কম। ");
            }

            // Fog, visibility & sunshine status
            if (s.fogSeverity >= FogAndSunshineAnalyzer.FOG_DENSE || s.weatherCode == 48 || s.visibilityKm < 1.5) {
                sb.append("ঘন কুয়াশার কারণে দৃষ্টিসীমা অনেক কম (")
                        .append(String.format(java.util.Locale.US, "%.1f", s.visibilityKm))
                        .append(" কিমি)—রাস্তায় অত্যন্ত সাবধানে চলাচল করুন। ");
            } else if (s.fogSeverity == FogAndSunshineAnalyzer.FOG_MODERATE || s.weatherCode == 45 || s.visibilityKm < 3.0) {
                sb.append("মাঝারি কুয়াশায় দৃষ্টিসীমা কিছুটা কমেছে (")
                        .append(String.format(java.util.Locale.US, "%.1f", s.visibilityKm))
                        .append(" কিমি)—যাত্রায় সতর্ক থাকুন। ");
            } else if (s.fogSeverity == FogAndSunshineAnalyzer.FOG_MIST || s.visibilityKm < 5.5) {
                sb.append("হালকা কুয়াশা বা ধোঁয়াশা থাকতে পারে। ");
            }
            if (s.sunshineOutlookBn != null && !s.sunshineOutlookBn.isEmpty()) {
                sb.append(s.sunshineOutlookBn).append("। ");
            }

            if (s.windGustKmh >= 35.0 || s.windSpeedKmh >= 24.0) {
                sb.append("দমকা বাতাস বইছে (")
                        .append(Math.round(s.windSpeedKmh)).append(" km/h)—খোলা স্থানে ও নদীপথে সতর্ক থাকুন। ");
            } else {
                sb.append(WeatherFormatter.compassDirection(s.windDirectionDeg, true))
                        .append(" দিক থেকে হালকা বাতাস (").append(Math.round(s.windSpeedKmh)).append(" km/h) বইছে। ");
            }

            // Air Quality / Dust
            if (s.usAqi != null && s.usAqi > 150) {
                sb.append("বায়ুমান অস্বাস্থ্যকর ও ধুলাবালি বেশি (AQI ").append(s.usAqi)
                        .append(")—বাইরে গেলে মাস্ক ব্যবহার করুন। ");
            } else if (s.usAqi != null && s.usAqi > 100) {
                sb.append("বাতাসে ধুলাবালি কিছুটা বেশি (AQI ").append(s.usAqi)
                        .append(")—সংবেদনশীল ব্যক্তিরা সতর্ক থাকুন। ");
            }

            // Thermal / UV tip
            if (s.todayMaxC >= 36.0) {
                sb.append("দুপুরে তীব্র গরম অনুভূত হতে পারে—পর্যাপ্ত পানি পান করুন।");
            } else if (s.todayMinC <= 13.0) {
                sb.append("ভোর ও রাতে শীতের অনুভূতি বেশি—গরম কাপড় সঙ্গে রাখুন।");
            } else if (s.uvIndex >= 7.0 && s.fogSeverity == 0) {
                sb.append("দুপুরে রোদের ইউভি মাত্রা বেশি—টুপি বা সানস্ক্রিন ব্যবহার করুন।");
            } else if (maxRainProb >= 40) {
                sb.append("বাইরে বের হলে ছাতা সঙ্গে রাখা ভালো।");
            } else if (s.fogSeverity >= FogAndSunshineAnalyzer.FOG_MODERATE) {
                sb.append("কুয়াশাচ্ছন্ন আবহাওয়ায় ফগ লাইট ব্যবহার ও উষ্ণ পোশাক পরুন।");
            } else {
                sb.append("সামগ্রিকভাবে দৈনন্দিন চলাচলের জন্য আবহাওয়া সহনীয় রয়েছে।");
            }
        } else {
            sb.append("Today in ").append(s.locationName).append(", expect ")
                    .append(desc.toLowerCase(java.util.Locale.ROOT))
                    .append(" conditions (currently ").append(Math.round(s.temperatureC))
                    .append("°C, humidity ").append(s.humidity).append("%). ");

            if (maxRainProb >= 60) {
                sb.append(afternoonRain ? "Rain is likely this afternoon (" : "High chance of rain (")
                        .append(maxRainProb).append("%). ");
            } else if (maxRainProb >= 30) {
                sb.append("Scattered showers are possible (").append(maxRainProb).append("%). ");
            } else {
                sb.append("Low chance of significant rainfall today. ");
            }

            if (s.fogSeverity >= FogAndSunshineAnalyzer.FOG_DENSE || s.weatherCode == 48 || s.visibilityKm < 1.5) {
                sb.append("Dense fog is sharply reducing visibility (")
                        .append(String.format(java.util.Locale.US, "%.1f", s.visibilityKm))
                        .append(" km)—drive with extra caution. ");
            } else if (s.fogSeverity == FogAndSunshineAnalyzer.FOG_MODERATE || s.weatherCode == 45 || s.visibilityKm < 3.0) {
                sb.append("Reduced visibility due to fog (")
                        .append(String.format(java.util.Locale.US, "%.1f", s.visibilityKm))
                        .append(" km)—commute carefully. ");
            } else if (s.fogSeverity == FogAndSunshineAnalyzer.FOG_MIST || s.visibilityKm < 5.5) {
                sb.append("Light mist or haze may linger outdoors. ");
            }
            if (s.sunshineOutlookEn != null && !s.sunshineOutlookEn.isEmpty()) {
                sb.append(s.sunshineOutlookEn).append(". ");
            }

            if (s.windGustKmh >= 35.0 || s.windSpeedKmh >= 24.0) {
                sb.append("Gusty winds around ").append(Math.round(s.windSpeedKmh)).append(" km/h expected. ");
            } else {
                sb.append("Light ").append(WeatherFormatter.compassDirection(s.windDirectionDeg, false))
                        .append(" breeze at ").append(Math.round(s.windSpeedKmh)).append(" km/h. ");
            }

            if (s.usAqi != null && s.usAqi > 150) {
                sb.append("Air quality is unhealthy with elevated dust (AQI ").append(s.usAqi)
                        .append(")—wear a mask outdoors. ");
            } else if (s.usAqi != null && s.usAqi > 100) {
                sb.append("Moderate dust levels in the air (AQI ").append(s.usAqi).append("). ");
            }

            if (s.todayMaxC >= 36.0) {
                sb.append("Expect intense midday heat—stay hydrated and limit direct sun.");
            } else if (s.todayMinC <= 13.0) {
                sb.append("Chilly morning and night—dress warmly.");
            } else if (s.uvIndex >= 7.0 && s.fogSeverity == 0) {
                sb.append("High midday UV index—use sun protection outdoors.");
            } else if (maxRainProb >= 40) {
                sb.append("Carry an umbrella when heading out.");
            } else if (s.fogSeverity >= FogAndSunshineAnalyzer.FOG_MODERATE) {
                sb.append("Dress warmly and use fog lights on roads.");
            } else {
                sb.append("Overall comfortable conditions for daily commute.");
            }
        }
        return sb.toString().trim();
    }

    public static String generateDailyBriefing(WeatherSnapshot s, boolean isBn) {
        return generateDailyBriefing(s, null, isBn);
    }

    public static String generateDailyBriefing(WeatherSnapshot s, com.example.data.prefs.PreferencesManager prefs) {
        return generateDailyBriefing(s, prefs, prefs != null && prefs.isBengali());
    }

    private static String generateDailyBriefing(WeatherSnapshot s, com.example.data.prefs.PreferencesManager prefs, boolean isBn) {
        if (s == null) return "";
        String sunrise = WeatherFormatter.formatIsoTime(s.sunrise, prefs);
        String sunset = WeatherFormatter.formatIsoTime(s.sunset, prefs);
        String minStr = prefs != null ? WeatherFormatter.formatTemp(s.todayMinC, prefs) : Math.round(s.todayMinC) + "°C";
        String maxStr = prefs != null ? WeatherFormatter.formatTemp(s.todayMaxC, prefs) : Math.round(s.todayMaxC) + "°C";
        String windStr = prefs != null ? WeatherFormatter.formatWind(s.windSpeedKmh, prefs) : Math.round(s.windSpeedKmh) + " km/h";
        if (isBn) {
            return "সকালের ব্রিফিং: সূর্যোদয় " + sunrise + ", সর্বনিম্ন " + minStr
                    + ", আর্দ্রতা " + s.humidity + "%।\nসন্ধ্যার ব্রিফিং: সূর্যাস্ত " + sunset
                    + ", সর্বোচ্চ " + maxStr + ", বাতাস "
                    + windStr + " (" + WeatherFormatter.compassDirection(s.windDirectionDeg, true) + ")।";
        } else {
            return "Morning Briefing: Sunrise " + sunrise + ", low " + minStr
                    + ", humidity " + s.humidity + "%.\nEvening Briefing: Sunset " + sunset
                    + ", high " + maxStr + ", wind "
                    + windStr + " (" + WeatherFormatter.compassDirection(s.windDirectionDeg, false) + ").";
        }
    }

    public static class OutdoorSlot {
        public final String timeLabel;
        public final String isoTime;
        public final String rating;
        public final int score;
        public final String reason;
        public final double temperatureC;
        public final int rainProbability;
        public final double uvIndex;
        public final double windSpeedKmh;
        public final int weatherCode;

        public OutdoorSlot(String timeLabel,
                           String isoTime,
                           String rating,
                           int score,
                           String reason,
                           double temperatureC,
                           int rainProbability,
                           double uvIndex,
                           double windSpeedKmh,
                           int weatherCode) {
            this.timeLabel = timeLabel;
            this.isoTime = isoTime;
            this.rating = rating;
            this.score = score;
            this.reason = reason;
            this.temperatureC = temperatureC;
            this.rainProbability = rainProbability;
            this.uvIndex = uvIndex;
            this.windSpeedKmh = windSpeedKmh;
            this.weatherCode = weatherCode;
        }
    }

    public static List<OutdoorSlot> computeOutdoorSlots(WeatherSnapshot s, boolean isBn) {
        return computeOutdoorSlots(s, null, isBn);
    }

    public static List<OutdoorSlot> computeOutdoorSlots(WeatherSnapshot s, com.example.data.prefs.PreferencesManager prefs) {
        return computeOutdoorSlots(s, prefs, prefs != null && prefs.isBengali());
    }

    private static List<OutdoorSlot> computeOutdoorSlots(WeatherSnapshot s, com.example.data.prefs.PreferencesManager prefs, boolean isBn) {
        List<OutdoorSlot> slots = new ArrayList<>();
        if (s == null || s.hourly == null) return slots;
        int limit = Math.min(s.hourly.size(), 24);
        for (int i = 0; i < limit; i += 2) {
            WeatherSnapshot.HourlyPoint hp = s.hourly.get(i);
            int score = 100;
            if (hp.rainProbability >= 60) score -= 50;
            else if (hp.rainProbability >= 30) score -= 25;
            if (hp.temperatureC >= 36) score -= 30;
            else if (hp.temperatureC >= 32) score -= 12;
            if (hp.uvIndex >= 8) score -= 20;
            if (hp.windSpeedKmh >= 35) score -= 25;
            if (hp.fogSeverity >= FogAndSunshineAnalyzer.FOG_DENSE || (hp.visibilityKm > 0 && hp.visibilityKm <= 1.2)) {
                score -= 35;
            } else if (hp.fogSeverity == FogAndSunshineAnalyzer.FOG_MODERATE || (hp.visibilityKm > 0 && hp.visibilityKm <= 2.5)) {
                score -= 20;
            } else if (hp.fogSeverity == FogAndSunshineAnalyzer.FOG_MIST) {
                score -= 10;
            }
            if (score < 5) score = 5;

            String rating;
            if (score >= 75) rating = isBn ? "চমৎকার" : "Great";
            else if (score >= 50) rating = isBn ? "মোটামুটি" : "Fair";
            else rating = isBn ? "অনুপযোগী" : "Avoid";

            String tempStr = prefs != null ? WeatherFormatter.formatTemp(hp.temperatureC, prefs) : String.format("%.0f°C", hp.temperatureC);
            String windStr = prefs != null ? WeatherFormatter.formatWind(hp.windSpeedKmh, prefs) : String.format("%.0f km/h", hp.windSpeedKmh);
            String reason = isBn
                    ? String.format("তাপমাত্রা %s • বৃষ্টি %d%% • UV %.1f • বাতাস %s",
                    tempStr, hp.rainProbability, hp.uvIndex, windStr)
                    : String.format("Temp %s • Rain %d%% • UV %.1f • Wind %s",
                    tempStr, hp.rainProbability, hp.uvIndex, windStr);

            String label = WeatherFormatter.formatIsoTime(hp.isoTime, prefs);
            slots.add(new OutdoorSlot(label, hp.isoTime, rating, score, reason,
                    hp.temperatureC, hp.rainProbability, hp.uvIndex, hp.windSpeedKmh, hp.weatherCode));
        }
        return slots;
    }
}
