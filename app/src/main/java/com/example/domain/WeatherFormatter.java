package com.example.domain;

import com.example.R;
import com.example.data.prefs.PreferencesManager;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Formatting helpers for temperatures, wind, pressure, WMO weather codes (English & Bengali),
 * compass headings, lunar astronomy calculations, and weather vector icon mapping.
 */
public final class WeatherFormatter {

    private WeatherFormatter() {}

    public static String formatTemp(double tempC, PreferencesManager prefs) {
        if ("F".equals(prefs.getTempUnit())) {
            double f = (tempC * 9.0 / 5.0) + 32.0;
            return String.format(Locale.US, "%.0f°F", f);
        }
        return String.format(Locale.US, "%.0f°C", tempC);
    }

    public static String formatTempNumber(double tempC, PreferencesManager prefs) {
        if ("F".equals(prefs.getTempUnit())) {
            double f = (tempC * 9.0 / 5.0) + 32.0;
            return String.format(Locale.US, "%.0f°", f);
        }
        return String.format(Locale.US, "%.0f°", tempC);
    }

    public static String formatWind(double kmh, PreferencesManager prefs) {
        String unit = prefs.getWindUnit();
        if ("ms".equals(unit)) {
            return String.format(Locale.US, "%.1f m/s", kmh / 3.6);
        } else if ("mph".equals(unit)) {
            return String.format(Locale.US, "%.1f mph", kmh * 0.621371);
        }
        return String.format(Locale.US, "%.0f km/h", kmh);
    }

    public static String formatPressure(double hpa, PreferencesManager prefs) {
        if ("mmHg".equals(prefs.getPressureUnit())) {
            return String.format(Locale.US, "%.0f mmHg", hpa * 0.750062);
        }
        return String.format(Locale.US, "%.0f hPa", hpa);
    }

    public static String compassDirection(int degrees, boolean isBn) {
        String[] en = {"N", "NE", "E", "SE", "S", "SW", "W", "NW"};
        String[] bn = {"উত্তর", "উত্তর-পূর্ব", "পূর্ব", "দক্ষিণ-পূর্ব", "দক্ষিণ", "দক্ষিণ-পশ্চিম", "পশ্চিম", "উত্তর-পশ্চিম"};
        int idx = (int) Math.round(((degrees % 360) / 45.0)) % 8;
        if (idx < 0) idx += 8;
        return isBn ? bn[idx] : en[idx];
    }

    public static String weatherDescription(int wmoCode, boolean isBn) {
        switch (wmoCode) {
            case 0:
                return isBn ? "পরিষ্কার আকাশ" : "Clear Sky";
            case 1:
                return isBn ? "প্রধানত পরিষ্কার" : "Mainly Clear";
            case 2:
                return isBn ? "আংশিক মেঘলা" : "Partly Cloudy";
            case 3:
                return isBn ? "ঘন মেঘলা" : "Overcast";
            case 45:
                return isBn ? "কুয়াশাচ্ছন্ন" : "Foggy";
            case 48:
                return isBn ? "ঘন কুয়াশা" : "Dense Fog";
            case 51:
            case 53:
            case 55:
                return isBn ? "গুঁড়ি গুঁড়ি বৃষ্টি" : "Drizzle";
            case 56:
            case 57:
                return isBn ? "হিমশীতল গুঁড়ি বৃষ্টি" : "Freezing Drizzle";
            case 61:
                return isBn ? "হালকা বৃষ্টি" : "Light Rain";
            case 63:
                return isBn ? "মাঝারি বৃষ্টি" : "Moderate Rain";
            case 65:
            case 82:
                return isBn ? "ভারী বৃষ্টিপাত" : "Heavy Rain";
            case 66:
            case 67:
                return isBn ? "হিমশীতল বৃষ্টি" : "Freezing Rain";
            case 71:
            case 73:
            case 75:
            case 77:
            case 85:
            case 86:
                return isBn ? "তুষারপাত" : "Snow";
            case 80:
            case 81:
                return isBn ? "দমকা বৃষ্টি" : "Rain Showers";
            case 95:
                return isBn ? "বজ্রসহ বৃষ্টি" : "Thunderstorm";
            case 96:
            case 99:
                return isBn ? "শিলাবৃষ্টি ও বজ্রঝড়" : "Thunderstorm with Hail";
            default:
                return isBn ? "পরিবর্তনশীল আবহাওয়া" : "Variable Weather";
        }
    }

    public static int weatherIconRes(int wmoCode) {
        if (wmoCode == 0 || wmoCode == 1) return R.drawable.ic_weather_sun;
        if (wmoCode == 2) return R.drawable.ic_weather_partly_cloudy;
        if (wmoCode == 3) return R.drawable.ic_weather_cloud;
        if (wmoCode == 45 || wmoCode == 48) return R.drawable.ic_weather_fog;
        if (wmoCode >= 95) return R.drawable.ic_weather_storm;
        if (wmoCode >= 51) return R.drawable.ic_weather_rain;
        return R.drawable.ic_weather_partly_cloudy;
    }

    public static int heroBackgroundRes(int wmoCode, boolean isDay) {
        if (!isDay) return R.drawable.bg_weather_hero_night;
        if (wmoCode >= 51 || wmoCode == 45 || wmoCode == 48) return R.drawable.bg_weather_hero_rain;
        return R.drawable.bg_weather_hero_day;
    }

    public static String aqiLabel(Integer usAqi, boolean isBn) {
        if (usAqi == null) return isBn ? "তথ্য নেই" : "Unavailable";
        if (usAqi <= 50) return isBn ? usAqi + " (ভালো)" : usAqi + " (Good)";
        if (usAqi <= 100) return isBn ? usAqi + " (মাঝারি)" : usAqi + " (Moderate)";
        if (usAqi <= 150) return isBn ? usAqi + " (সংবেদনশীলদের জন্য অস্বাস্থ্যকর)" : usAqi + " (Unhealthy for Sensitive)";
        if (usAqi <= 200) return isBn ? usAqi + " (অস্বাস্থ্যকর)" : usAqi + " (Unhealthy)";
        if (usAqi <= 300) return isBn ? usAqi + " (খুবই অস্বাস্থ্যকর)" : usAqi + " (Very Unhealthy)";
        return isBn ? usAqi + " (বিপজ্জনক)" : usAqi + " (Hazardous)";
    }

    /**
     * Compact 1-line AQI badge label guaranteed not to truncate on narrow phones.
     */
    public static String aqiCompactLabel(Integer usAqi, boolean isBn) {
        if (usAqi == null) return isBn ? "তথ্য নেই" : "N/A";
        if (usAqi <= 50) return usAqi + (isBn ? " • ভালো" : " • Good");
        if (usAqi <= 100) return usAqi + (isBn ? " • মাঝারি" : " • Moderate");
        if (usAqi <= 150) return usAqi + (isBn ? " • সতর্কতা" : " • Sensitive");
        if (usAqi <= 200) return usAqi + (isBn ? " • অস্বাস্থ্যকর" : " • Unhealthy");
        if (usAqi <= 300) return usAqi + (isBn ? " • খুব খারাপ" : " • Very Poor");
        return usAqi + (isBn ? " • বিপজ্জনক" : " • Hazardous");
    }

    public static String uvCategoryLabel(double uv, boolean isBn) {
        if (uv < 3.0) return isBn ? "কম" : "Low";
        if (uv < 6.0) return isBn ? "মাঝারি" : "Moderate";
        if (uv < 8.0) return isBn ? "বেশি" : "High";
        if (uv < 11.0) return isBn ? "অতি বেশি" : "Very High";
        return isBn ? "চরম" : "Extreme";
    }

    /**
     * Converts "yyyy-MM-dd" into clean human-readable Bengali ("২৪ ডিসেম্বর ২০২৬") or English ("24 Dec 2026").
     */
    public static String formatReadableDateFromIso(String isoDate, boolean isBn) {
        if (isoDate == null || isoDate.length() < 10) return isoDate != null ? isoDate : "";
        try {
            Date d = new SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(isoDate.substring(0, 10));
            if (d == null) return isoDate;
            java.util.Calendar cal = java.util.Calendar.getInstance();
            cal.setTime(d);
            int day = cal.get(java.util.Calendar.DAY_OF_MONTH);
            int month = cal.get(java.util.Calendar.MONTH);
            int year = cal.get(java.util.Calendar.YEAR);
            if (isBn) {
                String[] bnMonths = {"জানুয়ারি", "ফেব্রুয়ারি", "মার্চ", "এপ্রিল", "মে", "জুন",
                        "জুলাই", "আগস্ট", "সেপ্টেম্বর", "অক্টোবর", "নভেম্বর", "ডিসেম্বর"};
                String raw = day + " " + bnMonths[month] + " " + year;
                return CardSummaryGenerator.toBanglaDigits(raw);
            } else {
                return new SimpleDateFormat("dd MMM yyyy", Locale.US).format(d);
            }
        } catch (Exception ignored) {
            return isoDate;
        }
    }

    public static String formatIsoHour(String isoTime) {
        if (isoTime == null || isoTime.length() < 16) return "--:--";
        return isoTime.substring(11, 16);
    }

    /**
     * Formats an ISO timestamp ("yyyy-MM-ddTHH:mm") into 12-hour ("03:30 PM") or 24-hour ("15:30")
     * according to the user's Settings preference.
     */
    public static String formatIsoTime(String isoTime, PreferencesManager prefs) {
        if (isoTime == null || isoTime.length() < 16) return "--:--";
        if (prefs != null && prefs.is24HourFormat()) {
            return isoTime.substring(11, 16);
        }
        try {
            int hour24 = Integer.parseInt(isoTime.substring(11, 13));
            String min = isoTime.substring(14, 16);
            String ampm = hour24 >= 12 ? "PM" : "AM";
            int hour12 = hour24 % 12;
            if (hour12 == 0) hour12 = 12;
            return String.format(Locale.US, "%d:%s %s", hour12, min, ampm);
        } catch (Exception ignored) {
            return isoTime.substring(11, 16);
        }
    }

    /**
     * Compact hourly label ("3 PM" in 12h mode or "15:00" in 24h mode).
     */
    public static String formatIsoHourShort(String isoTime, PreferencesManager prefs) {
        if (isoTime == null || isoTime.length() < 16) return "--";
        if (prefs != null && prefs.is24HourFormat()) {
            return isoTime.substring(11, 16);
        }
        try {
            int hour24 = Integer.parseInt(isoTime.substring(11, 13));
            if (hour24 == 0) return "12 AM";
            if (hour24 < 12) return hour24 + " AM";
            if (hour24 == 12) return "12 PM";
            return (hour24 - 12) + " PM";
        } catch (Exception ignored) {
            return isoTime.substring(11, 16);
        }
    }

    /**
     * Converts a raw "HH:mm" string (e.g., lunar rise/set) into 12h or 24h per Settings.
     */
    public static String formatRawClock(String hhMm, PreferencesManager prefs) {
        if (hhMm == null || hhMm.length() < 5 || !hhMm.contains(":")) return "--:--";
        if (prefs != null && prefs.is24HourFormat()) return hhMm;
        try {
            int hour24 = Integer.parseInt(hhMm.substring(0, 2));
            String min = hhMm.substring(3, 5);
            String ampm = hour24 >= 12 ? "PM" : "AM";
            int hour12 = hour24 % 12;
            if (hour12 == 0) hour12 = 12;
            return String.format(Locale.US, "%d:%s %s", hour12, min, ampm);
        } catch (Exception ignored) {
            return hhMm;
        }
    }

    public static String formatClockTime(long millis) {
        return formatClockTime(millis, null);
    }

    public static String formatClockTime(long millis, PreferencesManager prefs) {
        if (millis <= 0) return "--:--";
        String pattern = (prefs != null && prefs.is24HourFormat()) ? "dd MMM, HH:mm" : "dd MMM, hh:mm a";
        return new SimpleDateFormat(pattern, Locale.US).format(new Date(millis));
    }

    public static String formatShortClock(long millis, PreferencesManager prefs) {
        if (millis <= 0) return "--:--";
        String pattern = (prefs != null && prefs.is24HourFormat()) ? "HH:mm" : "hh:mm a";
        return new SimpleDateFormat(pattern, Locale.US).format(new Date(millis));
    }

    public static class LunarInfo {
        public final String moonrise;
        public final String moonset;
        public final String phaseEn;
        public final String phaseBn;

        public LunarInfo(String moonrise, String moonset, String phaseEn, String phaseBn) {
            this.moonrise = moonrise;
            this.moonset = moonset;
            this.phaseEn = phaseEn;
            this.phaseBn = phaseBn;
        }
    }

    /**
     * Computes approximate astronomical lunar age, phase, moonrise and moonset
     * from synodic lunar cycle epoch (known new moon: 2000-01-06 18:14 UTC).
     */
    public static LunarInfo computeLunarInfo(long epochMillis) {
        final double synodicMonth = 29.53058867;
        final double knownNewMoonDays = 10962.7597; // 2000-01-06 18:14 UTC in Unix days
        double days = epochMillis / 86400000.0;
        double age = (days - knownNewMoonDays) % synodicMonth;
        if (age < 0) age += synodicMonth;

        // Moon rises ~50 minutes later each day after ~06:00 at New Moon
        double riseHour = (6.0 + (age / synodicMonth) * 24.0) % 24.0;
        double setHour = (riseHour + 12.2) % 24.0;

        String riseStr = String.format(Locale.US, "%02d:%02d", (int) riseHour, (int) ((riseHour % 1.0) * 60));
        String setStr = String.format(Locale.US, "%02d:%02d", (int) setHour, (int) ((setHour % 1.0) * 60));

        if (age < 1.85 || age > 27.68) return new LunarInfo(riseStr, setStr, "New Moon", "অমাবস্যা");
        if (age < 5.54) return new LunarInfo(riseStr, setStr, "Waxing Crescent", "শুক্লপক্ষ (নতুন চাঁদ)");
        if (age < 9.23) return new LunarInfo(riseStr, setStr, "First Quarter", "প্রথম চতুর্থাংশ");
        if (age < 12.92) return new LunarInfo(riseStr, setStr, "Waxing Gibbous", "বর্ধনশীল চাঁদ");
        if (age < 16.61) return new LunarInfo(riseStr, setStr, "Full Moon", "পূর্ণিমা");
        if (age < 20.30) return new LunarInfo(riseStr, setStr, "Waning Gibbous", "কৃষ্ণপক্ষ");
        if (age < 23.99) return new LunarInfo(riseStr, setStr, "Last Quarter", "শেষ চতুর্থাংশ");
        return new LunarInfo(riseStr, setStr, "Waning Crescent", "ক্ষয়িষ্ণু চাঁদ");
    }
}
