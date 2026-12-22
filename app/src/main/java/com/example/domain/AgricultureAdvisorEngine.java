package com.example.domain;

import com.example.data.model.WeatherSnapshot;

import java.util.ArrayList;
import java.util.List;

/**
 * Generates reliable, transparent weather-based agricultural guidance for Bangladesh & global crops.
 * Explains the exact meteorological rationale behind every recommendation.
 * Never prescribes unsafe pesticides or claims to diagnose crop diseases.
 */
public final class AgricultureAdvisorEngine {

    private AgricultureAdvisorEngine() {}

    public static class AdviceItem {
        public final String category;
        public final String recommendation;
        public final String rationale;
        public final String riskLevel; // LOW, MODERATE, HIGH

        public AdviceItem(String category, String recommendation, String rationale, String riskLevel) {
            this.category = category;
            this.recommendation = recommendation;
            this.rationale = rationale;
            this.riskLevel = riskLevel;
        }
    }

    public static List<AdviceItem> generateAdvice(String crop, String growthStage, WeatherSnapshot s, boolean isBn) {
        List<AdviceItem> list = new ArrayList<>();
        if (s == null) return list;

        double rainNext3Days = 0;
        int maxRainProb = 0;
        if (s.daily != null) {
            int days = Math.min(3, s.daily.size());
            for (int i = 0; i < days; i++) {
                rainNext3Days += s.daily.get(i).precipitationSumMm;
                if (s.daily.get(i).rainProbabilityMax > maxRainProb) {
                    maxRainProb = s.daily.get(i).rainProbabilityMax;
                }
            }
        }

        // 1. Irrigation
        if (rainNext3Days >= 18.0 || maxRainProb >= 65) {
            list.add(new AdviceItem(
                    isBn ? "সেচ ব্যবস্থাপনা" : "Irrigation Guidance",
                    isBn ? "আগামী ২–৩ দিন নতুন করে সেচ দেওয়া থেকে বিরত থাকুন এবং জমির পানি নিষ্কাশনের পথ খোলা রাখুন।"
                            : "Pause scheduled irrigation for the next 2–3 days and keep drainage channels clear.",
                    isBn ? String.format("আগামী ৩ দিনে আনুমানিক %.1f মিমি বৃষ্টিপাতের সম্ভাবনা (%d%%) রয়েছে।", rainNext3Days, maxRainProb)
                            : String.format("Forecast shows %.1f mm rainfall over the next 3 days (%d%% max probability).", rainNext3Days, maxRainProb),
                    "MODERATE"
            ));
        } else if (s.todayMaxC >= 33.0 && s.humidity < 65) {
            list.add(new AdviceItem(
                    isBn ? "সেচ ব্যবস্থাপনা" : "Irrigation Guidance",
                    isBn ? "ভোরবেলা বা বিকেলে " + crop + " জমিতে পরিমিত সেচ দিন যাতে মাটির আর্দ্রতা বজায় থাকে।"
                            : "Schedule light irrigation early morning or late afternoon to protect soil moisture for " + crop + ".",
                    isBn ? String.format("উচ্চ তাপমাত্রা (%.0f°C) ও তুলনামূলক কম আর্দ্রতা (%d%%) বাষ্পীভবন বাড়াবে।", s.todayMaxC, s.humidity)
                            : String.format("High daytime temperature (%.0f°C) and %d%% humidity increase evapotranspiration.", s.todayMaxC, s.humidity),
                    "MODERATE"
            ));
        } else {
            list.add(new AdviceItem(
                    isBn ? "সেচ ব্যবস্থাপনা" : "Irrigation Guidance",
                    isBn ? "মাটির আর্দ্রতা পরীক্ষা করে প্রয়োজন অনুযায়ী স্বাভাবিক সেচ দিন।"
                            : "Check topsoil moisture manually and maintain standard irrigation intervals.",
                    isBn ? String.format("মাঝারি তাপমাত্রা (%.0f°C) এবং আগামী ৩ দিনে %.1f মিমি বৃষ্টির পূর্বাভাস।", s.temperatureC, rainNext3Days)
                            : String.format("Moderate temperature (%.0f°C) with %.1f mm rain projected over 3 days.", s.temperatureC, rainNext3Days),
                    "LOW"
            ));
        }

        // 2. Spray Timing (weather window only — safe guidelines, no unsafe pesticide prescriptions)
        boolean poorSprayWindow = s.windSpeedKmh > 15.0 || maxRainProb >= 45 || s.temperatureC > 34.0;
        list.add(new AdviceItem(
                isBn ? "স্প্রে করার উপযোগী সময়" : "Weather Window for Foliar Spraying",
                poorSprayWindow
                        ? (isBn ? "বর্তমানে স্প্রে করা অনুপযোগী—বাতাস কমলে এবং বৃষ্টির ঝুঁকি না থাকলে ভোর বা বিকেলে করুন।"
                        : "Avoid spraying right now—wait for calmer winds (<15 km/h) and dry weather.")
                        : (isBn ? "ভোর ৬–৯টা বা বিকেল ৪–৬টা স্প্রে করার জন্য অনুকূল আবহাওয়া। অনুমোদিত কৃষি কর্মকর্তার পরামর্শ অনুসরণ করুন।"
                        : "Early morning or late afternoon offers calm weather conditions. Follow local agricultural extension guidance."),
                isBn ? String.format("বর্তমান বাতাস %.0f km/h, বৃষ্টি সম্ভাবনা %d%%, তাপমাত্রা %.0f°C (বেশি বাতাস বা বৃষ্টিতে স্প্রে ধুয়ে যায় ও পরিবেশে ছড়িয়ে পড়ে)।",
                        s.windSpeedKmh, maxRainProb, s.temperatureC)
                        : String.format("Current wind %.0f km/h, rain chance %d%%, temp %.0f°C. High wind causes drift and rain causes wash-off.",
                        s.windSpeedKmh, maxRainProb, s.temperatureC),
                poorSprayWindow ? "HIGH" : "LOW"
        ));

        // 3. Fertilizer Application
        boolean heavyRainRisk = rainNext3Days >= 25.0;
        list.add(new AdviceItem(
                isBn ? "সার প্রয়োগের সময়" : "Fertilizer Application Timing",
                heavyRainRisk
                        ? (isBn ? "ভারী বৃষ্টির আগে জমিতে উপরি-প্রয়োগ সার দেবেন না, এতে পুষ্টি ধুয়ে যেতে পারে।"
                        : "Delay top-dress fertilizer application until heavy rain passes to avoid nutrient runoff.")
                        : (isBn ? growthStage + " ধাপে মাটিতে পরিমিত রস থাকাকালীন সার প্রয়োগের জন্য আবহাওয়া অনুকূল।"
                        : "Weather conditions are suitable for scheduled nutrient application during the " + growthStage + " stage."),
                isBn ? String.format("৩ দিনের মোট বৃষ্টিপাতের পূর্বাভাস %.1f মিমি।", rainNext3Days)
                        : String.format("3-day cumulative rainfall forecast is %.1f mm.", rainNext3Days),
                heavyRainRisk ? "HIGH" : "LOW"
        ));

        // 4. Harvesting & Drying Conditions
        boolean goodDrying = s.humidity < 72 && maxRainProb < 30 && s.cloudCover < 55;
        list.add(new AdviceItem(
                isBn ? "ফসল সংগ্রহ ও শুকানো" : "Harvesting & Grain Drying",
                goodDrying
                        ? (isBn ? "পাকা ফসল কাটা ও রোদে শুকানোর জন্য আজ আবহাওয়া বেশ ভালো।"
                        : "Favorable sunlight and moderate humidity for harvesting and open-air drying.")
                        : (isBn ? "আর্দ্রতা বা বৃষ্টির সম্ভাবনার কারণে কাটা ফসল দ্রুত ঢেকে নিরাপদ স্থানে সংরক্ষণ করুন।"
                        : "Keep harvested produce covered and dry due to elevated humidity or shower risk."),
                isBn ? String.format("আর্দ্রতা %d%%, মেঘাচ্ছন্নতা %d%%, বৃষ্টির সম্ভাবনা %d%%।", s.humidity, s.cloudCover, maxRainProb)
                        : String.format("Humidity %d%%, cloud cover %d%%, rain probability %d%%.", s.humidity, s.cloudCover, maxRainProb),
                goodDrying ? "LOW" : "MODERATE"
        ));

        // 5. Heat Stress & Waterlogging Risk
        if (s.todayMaxC >= 36.0) {
            list.add(new AdviceItem(
                    isBn ? "তাপমাত্রাজনিত চাপ (Heat Stress)" : "Crop Heat Stress Risk",
                    isBn ? "ফুল ও দানা গঠনের সময়ে উচ্চ তাপে ফলন কমতে পারে—জমিতে হালকা আর্দ্রতা ধরে রাখুন।"
                            : "Elevated daytime heat can stress flowering crops—maintain gentle soil moisture and avoid midday field work.",
                    isBn ? String.format("আজকের সর্বোচ্চ তাপমাত্রা %.0f°C পূর্বাভাস দেওয়া হয়েছে।", s.todayMaxC)
                            : String.format("Today's high is forecast at %.0f°C.", s.todayMaxC),
                    "HIGH"
            ));
        }

        if (rainNext3Days >= 50.0) {
            list.add(new AdviceItem(
                    isBn ? "জলাবদ্ধতার ঝুঁকি" : "Waterlogging Risk",
                    isBn ? "আলু, শাকসবজি, ভুট্টা ও সরিষার জমিতে অতিরিক্ত পানি জমতে দেবেন না—দ্রুত নালা পরিষ্কার করুন।"
                            : "High waterlogging risk for root crops and vegetables—inspect field bunds and drainage outlets immediately.",
                    isBn ? String.format("আগামী ৩ দিনে %.1f মিমি ভারী বৃষ্টিপাতের পূর্বাভাস।", rainNext3Days)
                            : String.format("%.1f mm heavy rain projected over the next 72 hours.", rainNext3Days),
                    "HIGH"
            ));
        }

        return list;
    }
}
