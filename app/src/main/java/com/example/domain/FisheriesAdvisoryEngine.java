package com.example.domain;

import androidx.annotation.NonNull;

import com.example.data.model.WeatherSnapshot;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Fisheries, Aquaculture & River/Marine Safety Advisory Engine for Bangladesh.
 * Aligns with Kaktarua WeatherBird Vision #7 ("মৎস্য ও জলসম্পদ পর্যবেক্ষণ"):
 * - Computes pond dissolved-oxygen (DO) drop risk, thermal stress, embankment overflow risk & feeding guidance
 * - Computes live boat/trawler navigation safety & estimated River (1–4) / Maritime (1–10) wind-signal guidance
 */
public final class FisheriesAdvisoryEngine {

    public static final int LEVEL_SAFE = 0;
    public static final int LEVEL_CAUTION = 1;
    public static final int LEVEL_DANGER = 2;

    public static final class FisheriesReport {
        public final int boatSafetyLevel;
        public final String boatSafetyTitle;
        public final String boatSafetySummary;

        public final int estimatedRiverSignal;
        public final String riverSignalLabel;
        public final int estimatedMaritimeSignal;
        public final String maritimeSignalLabel;

        public final int oxygenRiskLevel;
        public final String oxygenStatusTitle;
        public final String oxygenAdvice;

        public final int thermalRiskLevel;
        public final String thermalStatusTitle;
        public final String thermalAdvice;

        public final int overflowRiskLevel;
        public final String overflowStatusTitle;
        public final String overflowAdvice;

        public final List<String> actionTips;

        public FisheriesReport(int boatSafetyLevel, String boatSafetyTitle, String boatSafetySummary,
                               int estimatedRiverSignal, String riverSignalLabel,
                               int estimatedMaritimeSignal, String maritimeSignalLabel,
                               int oxygenRiskLevel, String oxygenStatusTitle, String oxygenAdvice,
                               int thermalRiskLevel, String thermalStatusTitle, String thermalAdvice,
                               int overflowRiskLevel, String overflowStatusTitle, String overflowAdvice,
                               List<String> actionTips) {
            this.boatSafetyLevel = boatSafetyLevel;
            this.boatSafetyTitle = boatSafetyTitle;
            this.boatSafetySummary = boatSafetySummary;
            this.estimatedRiverSignal = estimatedRiverSignal;
            this.riverSignalLabel = riverSignalLabel;
            this.estimatedMaritimeSignal = estimatedMaritimeSignal;
            this.maritimeSignalLabel = maritimeSignalLabel;
            this.oxygenRiskLevel = oxygenRiskLevel;
            this.oxygenStatusTitle = oxygenStatusTitle;
            this.oxygenAdvice = oxygenAdvice;
            this.thermalRiskLevel = thermalRiskLevel;
            this.thermalStatusTitle = thermalStatusTitle;
            this.thermalAdvice = thermalAdvice;
            this.overflowRiskLevel = overflowRiskLevel;
            this.overflowStatusTitle = overflowStatusTitle;
            this.overflowAdvice = overflowAdvice;
            this.actionTips = actionTips;
        }
    }

    private FisheriesAdvisoryEngine() {}

    @NonNull
    public static FisheriesReport evaluate(@NonNull WeatherSnapshot s, boolean isBn) {
        double wind = Math.max(0.0, s.windSpeedKmh);
        double gust = Math.max(wind, s.windGustKmh);
        double effectiveWind = Math.max(wind, gust * 0.85);
        double pressure = s.pressureHpa > 0 ? s.pressureHpa : 1010.0;
        double temp = s.temperatureC;
        int cloud = s.cloudCover;
        int humidity = s.humidity;
        double visKm = s.visibilityKm > 0 ? s.visibilityKm : 10.0;
        boolean stormCode = s.weatherCode >= 95;
        double rain24h = (s.daily != null && !s.daily.isEmpty()) ? s.daily.get(0).precipitationSumMm : s.precipitationMm;
        int rainProb = (s.daily != null && !s.daily.isEmpty()) ? s.daily.get(0).rainProbabilityMax : 0;

        // 1. River Port Signal (1-4) & Maritime Signal (1-10) weather-derived estimation
        int riverSignal;
        if (effectiveWind >= 89.0 || pressure < 985.0) {
            riverSignal = 4;
        } else if (effectiveWind >= 62.0 || pressure < 996.0) {
            riverSignal = 3;
        } else if (effectiveWind >= 45.0 || (stormCode && gust >= 42.0)) {
            riverSignal = 2;
        } else if (effectiveWind >= 28.0 || stormCode || visKm < 2.0) {
            riverSignal = 1;
        } else {
            riverSignal = 0;
        }

        int seaSignal;
        if (effectiveWind >= 89.0 || pressure < 982.0) {
            seaSignal = 8;
        } else if (effectiveWind >= 62.0 || pressure < 994.0) {
            seaSignal = 5;
        } else if (effectiveWind >= 45.0 || pressure < 1002.0) {
            seaSignal = 4;
        } else if (effectiveWind >= 32.0 || stormCode) {
            seaSignal = 3;
        } else if (effectiveWind >= 22.0) {
            seaSignal = 1;
        } else {
            seaSignal = 0;
        }

        String riverLabel = formatRiverSignalLabel(riverSignal, isBn);
        String seaLabel = formatMaritimeSignalLabel(seaSignal, isBn);

        // 2. Boat & Trawler Safety Status
        int boatLevel;
        String boatTitle;
        String boatSummary;
        if (riverSignal >= 2 || effectiveWind >= 42.0 || stormCode || visKm < 1.2) {
            boatLevel = LEVEL_DANGER;
            boatTitle = isBn ? "নৌযান ও ট্রলারের জন্য ঝুঁকিপূর্ণ" : "Hazardous for Boats & Trawlers";
            boatSummary = isBn
                    ? String.format(Locale.US, "দমকা হাওয়া %.0f কিমি/ঘণ্টা ও উত্তাল আবহাওয়া। ছোট নৌকা, মাছ ধরার ট্রলার ও লঞ্চ নিরাপদ আশ্রয়ে রাখুন।", gust)
                    : String.format(Locale.US, "Gusts up to %.0f km/h with rough water risk. Keep fishing boats and trawlers in safe shelter.", gust);
        } else if (riverSignal == 1 || effectiveWind >= 25.0 || visKm < 4.0 || rainProb >= 70) {
            boatLevel = LEVEL_CAUTION;
            boatTitle = isBn ? "সতর্কতার সাথে নৌ-চলাচল" : "Use Caution on Rivers & Coast";
            boatSummary = isBn
                    ? String.format(Locale.US, "বাতাস %.0f কিমি/ঘণ্টা ও দৃষ্টিসীমা %.1f কিমি। উপকূল ও বড় নদীতে সাবধানে চলাচল করুন এবং লাইফ জ্যাকেট রাখুন।", wind, visKm)
                    : String.format(Locale.US, "Wind %.0f km/h and visibility %.1f km. Stay near shore, monitor squalls, and carry life jackets.", wind, visKm);
        } else {
            boatLevel = LEVEL_SAFE;
            boatTitle = isBn ? "মাছ ধরা ও নৌ-চলাচলের অনুকূল" : "Favorable for Fishing & Boating";
            boatSummary = isBn
                    ? String.format(Locale.US, "বাতাস সহনীয় (%.0f কিমি/ঘণ্টা) এবং দৃষ্টিসীমা ভালো (%.1f কিমি)। নদী ও উপকূলে স্বাভাবিক কার্যক্রম চালানো যাবে।", wind, visKm)
                    : String.format(Locale.US, "Calm winds (%.0f km/h) and good visibility (%.1f km). Normal river & coastal fishing conditions.", wind, visKm);
        }

        // 3. Pond Dissolved Oxygen (DO) Drop Risk
        // Cloudy/rainy humid weather with low wind reduces phytoplankton photosynthesis -> severe dawn DO drop
        int oxygenLevel;
        String oxygenTitle;
        String oxygenAdvice;
        if ((cloud >= 75 && humidity >= 80 && wind < 10.0) || (rain24h >= 25.0 && temp >= 28.0)) {
            oxygenLevel = LEVEL_DANGER;
            oxygenTitle = isBn ? "অক্সিজেন ঘাটতির উচ্চ ঝুঁকি" : "High Dissolved Oxygen Drop Risk";
            oxygenAdvice = isBn
                    ? "মেঘলা আকাশ ও ভ্যাপসা আবহাওয়ায় ভোররাতে পুকুরে অক্সিজেন দ্রুত কমতে পারে। এ্যারেটর চালান বা বাঁশ দিয়ে পানি নাড়ান এবং খাবার ৩০-৫০% কমান।"
                    : "Overcast humid weather sharply cuts dawn pond oxygen. Run aerators early, agitate water, and reduce feed by 30–50%.";
        } else if (cloud >= 55 || (temp >= 33.0 && wind < 8.0)) {
            oxygenLevel = LEVEL_CAUTION;
            oxygenTitle = isBn ? "অক্সিজেন নজরদারি প্রয়োজন" : "Moderate Oxygen Watch";
            oxygenAdvice = isBn
                    ? "ভোরবেলা মাছ পানির ওপর ভাসছে কিনা খেয়াল রাখুন। প্রয়োজনে পুকুরে নতুন পানি দিন ও অতিরিক্ত সার প্রয়োগ বন্ধ রাখুন।"
                    : "Watch for fish gasping near the surface at dawn. Exchange fresh water if needed and avoid excess fertilizer.";
        } else {
            oxygenLevel = LEVEL_SAFE;
            oxygenTitle = isBn ? "অক্সিজেন মাত্রা অনুকূলে" : "Healthy Oxygen Conditions";
            oxygenAdvice = isBn
                    ? "পর্যাপ্ত সূর্যালোক ও বাতাস থাকায় পুকুরে প্রাকৃতিক অক্সিজেন উৎপাদন ভালো থাকবে।"
                    : "Good sunlight and breeze support natural oxygen production in ponds.";
        }

        // 4. Water Temperature & Thermal Stress
        int thermalLevel;
        String thermalTitle;
        String thermalAdvice;
        if (temp >= 35.5) {
            thermalLevel = LEVEL_DANGER;
            thermalTitle = isBn ? "তীব্র তাপজনিত চাপ (গরম পানি)" : "High Thermal Stress Risk";
            thermalAdvice = isBn
                    ? "দুপুরে পানির উপরিভাগ অতিরিক্ত গরম হতে পারে। গভীরতা কমপক্ষে ৪-৫ ফুট রাখুন, দুপুরে খাবার দেবেন না (শুধু সকালে ও বিকেলে দিন)।"
                    : "Surface water may overheat at midday. Maintain 4–5 ft depth and shift feeding to cool morning/evening hours.";
        } else if (temp <= 15.0) {
            thermalLevel = LEVEL_CAUTION;
            thermalTitle = isBn ? "শীতজনিত রোগ ও ক্ষুধামন্দা ঝুঁকি" : "Cold Stress & Fungal Watch";
            thermalAdvice = isBn
                    ? "ঠান্ডা পানিতে মাছের হজমশক্তি কমে যায় এবং ক্ষতরোগের ঝুঁকি বাড়ে। খাবার ৪০% কমিয়ে দিন এবং প্রতি শতকে ২৫০-৩০০ গ্রাম চুন প্রয়োগের পরামর্শ নিন।"
                    : "Cool water lowers fish metabolism and raises fungal risk. Cut feed by 40% and maintain lime/water biosecurity.";
        } else if (temp >= 32.5 || temp <= 18.0) {
            thermalLevel = LEVEL_CAUTION;
            thermalTitle = isBn ? "তাপমাত্রা কিছুটা ওঠানামা করছে" : "Mild Temperature Fluctuation";
            thermalAdvice = isBn
                    ? "মাছের খাবার খাওয়ার প্রবণতা দেখে পরিমিত খাবার দিন। পুকুরের পানির গভীরতা স্বাভাবিক রাখুন।"
                    : "Adjust daily feed based on fish appetite and maintain steady water depth.";
        } else {
            thermalLevel = LEVEL_SAFE;
            thermalTitle = isBn ? "মাছ চাষের আদর্শ তাপমাত্রা" : "Optimal Aquaculture Temperature";
            thermalAdvice = isBn
                    ? "কার্প, তেলাপিয়া, পাঙ্গাস ও চিংড়ির দ্রুত বৃদ্ধির জন্য আজকের তাপমাত্রা অত্যন্ত অনুকূলে।"
                    : "Ideal temperature window for healthy growth of carp, tilapia, pangas, and shrimp.";
        }

        // 5. Pond Overflow & Embankment Risk
        int overflowLevel;
        String overflowTitle;
        String overflowAdvice;
        if (rain24h >= 40.0 || rainProb >= 80) {
            overflowLevel = LEVEL_DANGER;
            overflowTitle = isBn ? "পুকুর উপচে মাছ ভেসে যাওয়ার ঝুঁকি" : "High Pond Overflow Risk";
            overflowAdvice = isBn
                    ? "ভারী বৃষ্টির সম্ভাবনা আছে! এখনই পুকুরের পাড়ে জাল বা বানা শক্ত করে বেঁধে দিন এবং অতিরিক্ত পানি বের হওয়ার নালায় নেট দিন।"
                    : "Heavy rainfall ahead! Reinforce pond embankments with perimeter netting and screen all water outlets immediately.";
        } else if (rain24h >= 15.0 || rainProb >= 55) {
            overflowLevel = LEVEL_CAUTION;
            overflowTitle = isBn ? "মাঝারি বৃষ্টির সতর্কতা" : "Moderate Rain Advisory";
            overflowAdvice = isBn
                    ? "বৃষ্টির পর পুকুরের pH কমে যেতে পারে। পাড়ের নিচু অংশ পরীক্ষা করুন এবং বৃষ্টির মধ্যে খাবার দেবেন না।"
                    : "Rain runoff can lower pond pH. Inspect low banks and pause feeding during active showers.";
        } else {
            overflowLevel = LEVEL_SAFE;
            overflowTitle = isBn ? "পাড় ও পানির স্তর নিরাপদ" : "Embankments Safe";
            overflowAdvice = isBn
                    ? "বৃষ্টিজনিত প্লাবনের আশঙ্কা নেই। নিয়মিত পাড় পরিষ্কার ও পানির রঙ পর্যবেক্ষণ করুন।"
                    : "No rain overflow risk today. Continue routine pond monitoring.";
        }

        // 6. Actionable Practical Checklist
        List<String> tips = new ArrayList<>();
        if (isBn) {
            tips.add(oxygenLevel == LEVEL_DANGER
                    ? "• ভোর ৪টা–৭টার মধ্যে পুকুরে অক্সিজেন ঘাটতি সবচেয়ে বেশি হয় — এ্যারেটর বা পানি আলোড়নের ব্যবস্থা প্রস্তুত রাখুন।"
                    : "• সকাল ৯টা থেকে ১১টা এবং বিকেল ৪টায় মাছকে নিয়মিত পরিমিত খাবার দিন।");
            tips.add(overflowLevel >= LEVEL_CAUTION
                    ? "• বৃষ্টির পানিতে বাইরের দূষিত পানি ঢোকা আটকাতে পুকুরের চারপাশে নেট ও ছোট আইল দিন।"
                    : "• পুকুরের পানির রঙ হালকা সবুজ রাখুন; গাঢ় সবুজ বা লালচে হলে সার দেওয়া বন্ধ করুন।");
            tips.add(boatLevel >= LEVEL_CAUTION
                    ? "• নদী ও সাগরে যাওয়ার আগে বিএমডি-র সর্বশেষ সংকেত ও কাকতাড়ুয়া সতর্কবার্তা দেখে নিন।"
                    : "• নদীতে মাছ ধরার সময় ফোনে চার্জ, টর্চ ও লাইফ জ্যাকেট সাথে রাখুন।");
            tips.add("• মাছের হঠাৎ মড়ক বা রোগ দেখলে নিকটস্থ উপজেলা মৎস্য অফিস বা ১৬১২৩ নম্বরে যোগাযোগ করুন।");
        } else {
            tips.add(oxygenLevel == LEVEL_DANGER
                    ? "• Dawn (4–7 AM) is the peak oxygen-drop window — keep aerators or water agitation ready."
                    : "• Feed fish in balanced portions between 9–11 AM and 4 PM.");
            tips.add(overflowLevel >= LEVEL_CAUTION
                    ? "• Install fine-mesh nets along pond banks and outlets to block runoff and prevent fish escape."
                    : "• Keep pond water light green; pause fertilization if water turns dark green or reddish.");
            tips.add(boatLevel >= LEVEL_CAUTION
                    ? "• Check official port bulletins and Kaktarua alerts before heading into rivers or open bay."
                    : "• Always carry a charged phone, flashlight, and life jackets on river/coastal boats.");
            tips.add("• For sudden fish disease or water quality emergencies, call Krishi/Fisheries Call Center 16123.");
        }

        return new FisheriesReport(
                boatLevel, boatTitle, boatSummary,
                riverSignal, riverLabel,
                seaSignal, seaLabel,
                oxygenLevel, oxygenTitle, oxygenAdvice,
                thermalLevel, thermalTitle, thermalAdvice,
                overflowLevel, overflowTitle, overflowAdvice,
                tips
        );
    }

    @NonNull
    private static String formatRiverSignalLabel(int signal, boolean isBn) {
        if (isBn) {
            switch (signal) {
                case 4: return "নৌ-মহাবিপদ সংকেত ৪ (আনুমানিক)";
                case 3: return "নৌ-বিপদ সংকেত ৩ (আনুমানিক)";
                case 2: return "নৌ-হুঁশিয়ারি সংকেত ২ (আনুমানিক)";
                case 1: return "নৌ-সতর্কতা সংকেত ১ (আনুমানিক)";
                default: return "স্বাভাবিক (কোনো নৌ-সংকেত নেই)";
            }
        } else {
            switch (signal) {
                case 4: return "River Great Danger Signal 4 (Est.)";
                case 3: return "River Danger Signal 3 (Est.)";
                case 2: return "River Warning Signal 2 (Est.)";
                case 1: return "River Cautionary Signal 1 (Est.)";
                default: return "Normal (No River Signal)";
            }
        }
    }

    @NonNull
    private static String formatMaritimeSignalLabel(int signal, boolean isBn) {
        if (isBn) {
            if (signal >= 8) return "মহাবিপদ সংকেত ৮–১০ (আনুমানিক)";
            if (signal >= 5) return "বিপদ সংকেত ৫–৭ (আনুমানিক)";
            if (signal == 4) return "স্থানীয় হুঁশিয়ারি সংকেত ৪ (আনুমানিক)";
            if (signal == 3) return "স্থানীয় সতর্ক সংকেত ৩ (আনুমানিক)";
            if (signal >= 1) return "দূরবর্তী সতর্ক সংকেত ১–২ (আনুমানিক)";
            return "স্বাভাবিক (কোনো সমুদ্র সংকেত নেই)";
        } else {
            if (signal >= 8) return "Maritime Great Danger 8–10 (Est.)";
            if (signal >= 5) return "Maritime Danger 5–7 (Est.)";
            if (signal == 4) return "Local Warning Signal 4 (Est.)";
            if (signal == 3) return "Local Cautionary Signal 3 (Est.)";
            if (signal >= 1) return "Distant Cautionary 1–2 (Est.)";
            return "Normal (No Sea Signal)";
        }
    }
}
