package com.example.domain;

import com.example.data.model.CloudModels;
import com.example.data.model.WeatherSnapshot;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Single source of truth for real-time automated weather alerts & advisories.
 * Evaluates live + next-24h Open-Meteo metrics across ALL meteorological hazard dimensions
 * (Thunderstorm/Lightning, Rain/Flood, Heatwave/Heat Stress, Cold Wave/Chilly Night,
 * Dense Fog/Low Visibility, Strong Wind/Gusts, High UV, and Air Quality/Dust)
 * ordered strictly by severity and meteorological relevance.
 */
public final class AutomatedAlertEngine {

    private AutomatedAlertEngine() {}

    public static List<CloudModels.WeatherAlertItem> evaluate(WeatherSnapshot s, boolean isBn) {
        List<CloudModels.WeatherAlertItem> alerts = new ArrayList<>();
        if (s == null) return alerts;

        long now = System.currentTimeMillis();
        String loc = (s.locationName != null && !s.locationName.trim().isEmpty())
                ? s.locationName.trim() : "Bangladesh";

        // Inspect next 12–18 hours for upcoming hazards
        int maxRainProb12h = 0;
        double minVis12h = s.visibilityKm > 0 ? s.visibilityKm : 10.0;
        double maxWind12h = Math.max(s.windSpeedKmh, s.windGustKmh);
        double maxUvToday = s.uvIndex;
        boolean stormAhead = s.weatherCode >= 95;
        boolean fogCodeAhead = (s.weatherCode == 45 || s.weatherCode == 48 || s.fogSeverity >= FogAndSunshineAnalyzer.FOG_MODERATE);
        int maxFogSeverity12h = s.fogSeverity;

        if (s.hourly != null) {
            int limit = Math.min(s.hourly.size(), 18);
            for (int i = 0; i < limit; i++) {
                WeatherSnapshot.HourlyPoint hp = s.hourly.get(i);
                if (i < 12 && hp.rainProbability > maxRainProb12h) {
                    maxRainProb12h = hp.rainProbability;
                }
                if (i < 12 && hp.visibilityKm > 0 && hp.visibilityKm < minVis12h) {
                    minVis12h = hp.visibilityKm;
                }
                if (i < 12 && hp.windSpeedKmh > maxWind12h) {
                    maxWind12h = hp.windSpeedKmh;
                }
                if (hp.uvIndex > maxUvToday) {
                    maxUvToday = hp.uvIndex;
                }
                if (i < 12 && hp.weatherCode >= 95) {
                    stormAhead = true;
                }
                if (i < 12 && hp.fogSeverity > maxFogSeverity12h) {
                    maxFogSeverity12h = hp.fogSeverity;
                }
                if (i < 12 && (hp.weatherCode == 45 || hp.weatherCode == 48 || hp.fogSeverity >= FogAndSunshineAnalyzer.FOG_MODERATE)) {
                    fogCodeAhead = true;
                }
            }
        }

        double todayRainMm = s.precipitationMm;
        if (s.daily != null && !s.daily.isEmpty()) {
            todayRainMm = Math.max(todayRainMm, s.daily.get(0).precipitationSumMm);
            maxRainProb12h = Math.max(maxRainProb12h, s.daily.get(0).rainProbabilityMax);
            maxUvToday = Math.max(maxUvToday, s.daily.get(0).uvIndexMax);
            maxWind12h = Math.max(maxWind12h, s.daily.get(0).windSpeedMaxKmh);
        }

        // 1. Severe Thunderstorm / Lightning (Current or next 12h)
        if (stormAhead) {
            boolean activeNow = s.weatherCode >= 95;
            alerts.add(build(
                    "auto_storm_" + loc,
                    isBn ? "বজ্রঝড় ও বিদ্যুৎ চমকানোর সতর্কতা" : "Thunderstorm & Lightning Warning",
                    "THUNDERSTORM",
                    activeNow ? "EMERGENCY" : "WARNING",
                    s, isBn,
                    isBn ? (activeNow
                            ? loc + "-এ বর্তমানে বজ্রসহ ঝোড়ো আবহাওয়া বিরাজ করছে। খোলা মাঠ ও জলাশয়ে বজ্রপাতের উচ্চ ঝুঁকি রয়েছে।"
                            : loc + "-এ আগামী ১২ ঘণ্টার মধ্যে বজ্রঝড় ও দমকা হাওয়ার সম্ভাবনা রয়েছে।")
                            : (activeNow
                            ? "Active thunderstorm conditions detected in " + loc + " with elevated lightning and gust risk."
                            : "Thunderstorm activity is forecast within the next 12 hours in " + loc + "."),
                    isBn ? "আকস্মিক বজ্রপাত, দমকা হাওয়া, বিদ্যুৎ বিভ্রাট ও স্বল্পমেয়াদী ভারী বৃষ্টি হতে পারে।"
                            : "Risk of lightning strikes in open areas, localized power outages, and gusty downpours.",
                    isBn ? "• নিরাপদ পাকা ছাদের নিচে অবস্থান করুন।\n• গাছ, বৈদ্যুতিক খুঁটি ও খোলা মাঠ এড়িয়ে চলুন।\n• বৈদ্যুতিক যন্ত্রপাতির সংযোগ বিচ্ছিন্ন রাখুন।"
                            : "• Seek shelter inside a sturdy building.\n• Avoid trees, open fields, and water bodies.\n• Unplug sensitive electronics.",
                    now
            ));
        }

        // 2. Heavy Rainfall / Rain Advisory
        if (todayRainMm >= 40.0 || s.weatherCode == 65 || s.weatherCode == 82 || s.precipitationMm >= 8.0) {
            alerts.add(build(
                    "auto_rain_" + loc,
                    isBn ? "ভারী বৃষ্টিপাত ও জলাবদ্ধতা সতর্কতা" : "Heavy Rainfall & Waterlogging Warning",
                    "HEAVY_RAIN",
                    todayRainMm >= 85.0 ? "EMERGENCY" : "WARNING",
                    s, isBn,
                    isBn ? String.format(Locale.US, "%s-এ আজ ভারী বৃষ্টিপাত (প্রায় %.1f মিমি) হতে পারে।", loc, todayRainMm)
                            : String.format(Locale.US, "Heavy rainfall projected in %s (around %.1f mm).", loc, todayRainMm),
                    isBn ? "নিম্নাঞ্চলে জলাবদ্ধতা, পিচ্ছিল সড়ক ও যানজটের সম্ভাবনা।"
                            : "Localized urban waterlogging, slippery roads, and travel delays.",
                    isBn ? "• বাইরে বের হলে ছাতা ও রেইনকোট সাথে রাখুন।\n• নিচু ও জলাবদ্ধ রাস্তায় চলাচলে সতর্ক থাকুন।"
                            : "• Carry rain gear and allow extra commute time.\n• Avoid waterlogged roads and exposed power lines.",
                    now
            ));
        } else if (maxRainProb12h >= 55 || todayRainMm >= 10.0) {
            alerts.add(build(
                    "auto_rain_" + loc,
                    isBn ? "বৃষ্টির সম্ভাবনা সতর্কতা (" + maxRainProb12h + "%)"
                            : "Rain & Shower Advisory (" + maxRainProb12h + "%)",
                    "RAIN_ADVISORY",
                    "ADVISORY",
                    s, isBn,
                    isBn ? loc + "-এ আগামী কয়েক ঘণ্টার মধ্যে বৃষ্টির সম্ভাবনা " + maxRainProb12h + "%।"
                            : "Rain chance reaches " + maxRainProb12h + "% over the next 12 hours in " + loc + ".",
                    isBn ? "রাস্তা পিচ্ছিল হতে পারে এবং বাইরের কাজে বিঘ্ন ঘটতে পারে।"
                            : "Wet roads and brief interruptions to outdoor travel or farming work.",
                    isBn ? "• বাইরে যাওয়ার সময় ছাতা সঙ্গে রাখুন।\n• কাটা ফসল বা খোলা জিনিসপত্র নিরাপদ স্থানে ঢেকে রাখুন।"
                            : "• Keep an umbrella handy when heading out.\n• Protect harvested crops or outdoor items from showers.",
                    now
            ));
        }

        // 3. Strong Wind / Storm Gusts
        if (maxWind12h >= 45.0) {
            long peak = Math.round(maxWind12h);
            alerts.add(build(
                    "auto_wind_" + loc,
                    isBn ? "দমকা ও ঝোড়ো হাওয়া সতর্কতা (" + peak + " km/h)"
                            : "Strong Wind & Gust Warning (" + peak + " km/h)",
                    "HIGH_WIND",
                    peak >= 65 ? "EMERGENCY" : "WARNING",
                    s, isBn,
                    isBn ? loc + "-এ বাতাসের ঝাপটা ঘণ্টায় " + peak + " কিমি পর্যন্ত পৌঁছাতে পারে।"
                            : "Wind gusts reaching up to " + peak + " km/h in " + loc + ".",
                    isBn ? "ছোট নৌযান চলাচলে ঝুঁকি এবং গাছের ডাল বা অস্থায়ী স্থাপনার ক্ষতি হতে পারে।"
                            : "Hazardous conditions for riverboats, loose signs, and tree branches.",
                    isBn ? "• নদীপথে ভ্রমণে বাড়তি সতর্ক থাকুন।\n• ছাদ ও বারান্দার আলগা বস্তু বেঁধে রাখুন।"
                            : "• Exercise caution on waterways.\n• Secure loose outdoor items on roofs and balconies.",
                    now
            ));
        } else if (maxWind12h >= 28.0) {
            long peak = Math.round(maxWind12h);
            alerts.add(build(
                    "auto_wind_" + loc,
                    isBn ? "মাঝারি দমকা বাতাস (" + peak + " km/h)"
                            : "Breezy & Gusty Wind Advisory (" + peak + " km/h)",
                    "HIGH_WIND",
                    "ADVISORY",
                    s, isBn,
                    isBn ? loc + "-এ ঘণ্টায় " + peak + " কিমি বেগে দমকা বাতাস বইতে পারে।"
                            : "Gusty winds up to " + peak + " km/h expected in " + loc + ".",
                    isBn ? "খোলা রাস্তায় ধুলাবালি উড়তে পারে এবং মোটরসাইকেল/নৌচলাচলে সামান্য ঝুঁকি হতে পারে।"
                            : "Blowing dust on open roads and choppy inland waterways.",
                    isBn ? "• ধুলাবালি থেকে বাঁচতে চশমা বা মাস্ক ব্যবহার করুন।\n• ছোট নৌযানে চলাচলে সতর্ক থাকুন।"
                            : "• Protect eyes from dust and use care while riding or boating.",
                    now
            ));
        }

        // 4. Heatwave / High Heat Stress
        double peakTemp = Math.max(s.todayMaxC, s.temperatureC);
        if (peakTemp >= 36.0 || s.feelsLikeC >= 39.0) {
            String sev = peakTemp >= 40.0 ? "EMERGENCY" : (peakTemp >= 38.0 ? "WARNING" : "ADVISORY");
            alerts.add(build(
                    "auto_heat_" + loc,
                    isBn ? "তাপপ্রবাহ সতর্কতা (" + Math.round(peakTemp) + "°C)"
                            : "Heatwave Advisory (" + Math.round(peakTemp) + "°C)",
                    "HEATWAVE",
                    sev,
                    s, isBn,
                    isBn ? loc + "-এ সর্বোচ্চ তাপমাত্রা " + Math.round(peakTemp) + "°C (অনুভূত " + Math.round(s.feelsLikeC) + "°C) হতে পারে।"
                            : "Peak temperatures reaching " + Math.round(peakTemp) + "°C (feels like " + Math.round(s.feelsLikeC) + "°C) in " + loc + ".",
                    isBn ? "পানিশূন্যতা, হিট এক্সহশন ও শ্রমজীবী মানুষের স্বাস্থ্যঝুঁকি।"
                            : "Risk of dehydration, heat exhaustion, and heat stress outdoors.",
                    isBn ? "• প্রচুর বিশুদ্ধ পানি ও খাবার স্যালাইন পান করুন।\n• দুপুর ১১টা–৩টা সরাসরি রোদ এড়িয়ে চলুন।"
                            : "• Stay hydrated with water and electrolytes.\n• Avoid direct sun exposure between 11 AM and 3 PM.",
                    now
            ));
        }

        // 5. Cold Wave / Chilly Night & Morning (Crucial for winter in Rangpur/Rajshahi/North BD)
        double lowTemp = Math.min(s.todayMinC, s.temperatureC);
        if (lowTemp <= 10.0) {
            alerts.add(build(
                    "auto_cold_" + loc,
                    isBn ? "শৈত্যপ্রবাহ সতর্কতা (" + Math.round(lowTemp) + "°C)"
                            : "Cold Wave Warning (" + Math.round(lowTemp) + "°C)",
                    "COLD_WAVE",
                    lowTemp <= 8.0 ? "EMERGENCY" : "WARNING",
                    s, isBn,
                    isBn ? loc + "-এ সর্বনিম্ন তাপমাত্রা " + Math.round(lowTemp) + "°C-এ নেমে এসেছে।"
                            : "Minimum temperature dropping to " + Math.round(lowTemp) + "°C in " + loc + ".",
                    isBn ? "শিশু ও বয়স্কদের ঠান্ডাজনিত অসুস্থতা এবং বোরো বীজতলার ক্ষতির ঝুঁকি।"
                            : "High cold-related health risk for children and elderly; winter crop stress.",
                    isBn ? "• পর্যাপ্ত উষ্ণ পোশাক, কানটুপি ও মোজা ব্যবহার করুন।\n• রাতে বোরো বীজতলা পলিথিন দিয়ে ঢেকে রাখুন।"
                            : "• Wear layered warm clothing.\n• Cover sensitive crop nurseries overnight.",
                    now
            ));
        } else if (lowTemp <= 15.0) {
            alerts.add(build(
                    "auto_cold_" + loc,
                    isBn ? "শীতল রাত ও ভোরের পরামর্শ (" + Math.round(lowTemp) + "°C)"
                            : "Chilly Night & Morning Advisory (" + Math.round(lowTemp) + "°C)",
                    "COLD_ADVISORY",
                    "ADVISORY",
                    s, isBn,
                    isBn ? loc + "-এ রাত ও ভোরে তাপমাত্রা " + Math.round(lowTemp) + "°C পর্যন্ত নামতে পারে, হিমেল ভাব থাকবে।"
                            : "Temperatures dipping to " + Math.round(lowTemp) + "°C overnight and early morning in " + loc + ".",
                    isBn ? "সর্দি-কাশি, শিশু ও বয়স্কদের ঠান্ডা লাগার প্রবণতা বাড়তে পারে।"
                            : "Mild cold discomfort during late-night and early-morning commutes.",
                    isBn ? "• রাত ও ভোরে বের হলে হালকা জ্যাকেট বা চাদর সঙ্গে রাখুন।\n• শিশু ও বয়স্কদের ঠান্ডা বাতাস থেকে সুরক্ষিত রাখুন।"
                            : "• Wear a light jacket or sweater during night and early morning.\n• Keep children and seniors warm.",
                    now
            ));
        }

        // 6. Dense Fog / Mist & Low Visibility (Current or next 12h)
        if (minVis12h <= 1.8 || fogCodeAhead || maxFogSeverity12h >= FogAndSunshineAnalyzer.FOG_MODERATE) {
            String visStr = String.format(Locale.US, "%.1f", minVis12h);
            boolean dense = minVis12h <= 1.2 || maxFogSeverity12h >= FogAndSunshineAnalyzer.FOG_DENSE;
            alerts.add(build(
                    "auto_fog_" + loc,
                    isBn ? (dense ? "ঘন কুয়াশা ও কম দৃষ্টিসীমা (" : "কুয়াশা ও কম দৃষ্টিসীমা (") + visStr + " কিমি)"
                            : (dense ? "Dense Fog & Low Visibility (" : "Fog & Reduced Visibility (") + visStr + " km)",
                    "DENSE_FOG",
                    dense ? "WARNING" : "ADVISORY",
                    s, isBn,
                    isBn ? loc + "-এ কুয়াশার কারণে দৃষ্টিসীমা কমে " + visStr + " কিমি-তে নামতে পারে এবং সরাসরি রোদ আড়াল থাকতে পারে।"
                            : "Fog reducing visibility down to " + visStr + " km in " + loc + " with muted sunshine.",
                    isBn ? "মহাসড়ক, ফেরিঘাট ও রেলপথে ধীরগতি ও দুর্ঘটনার ঝুঁকি।"
                            : "Potential delays on highways, river ferries, and trains.",
                    isBn ? "• যানবাহনে ফগ লাইট ব্যবহার করুন এবং ধীরগতিতে চালান।\n• অতিরিক্ত সময় হাতে নিয়ে যাত্রা শুরু করুন।"
                            : "• Drive slowly using fog lights and keep extra distance.\n• Allow extra travel time.",
                    now
            ));
        } else if (minVis12h <= 5.0 || maxFogSeverity12h >= FogAndSunshineAnalyzer.FOG_MIST) {
            String visStr = String.format(Locale.US, "%.1f", minVis12h);
            alerts.add(build(
                    "auto_fog_" + loc,
                    isBn ? "হালকা কুয়াশা ও দৃষ্টিসীমা পরামর্শ (" + visStr + " কিমি)"
                            : "Mist & Reduced Visibility Advisory (" + visStr + " km)",
                    "FOG_MIST",
                    "ADVISORY",
                    s, isBn,
                    isBn ? loc + "-এ আগামী কয়েক ঘণ্টায় হালকা কুয়াশা বা ধোঁয়াশার কারণে দৃষ্টিসীমা " + visStr + " কিমি পর্যন্ত কমতে পারে।"
                            : "Mist or haze may lower visibility to " + visStr + " km over the next few hours in " + loc + ".",
                    isBn ? "রাত ও ভোরের মহাসড়ক এবং নদীপথে দৃশ্যমানতা কিছুটা কমে যেতে পারে।"
                            : "Slightly reduced visibility for late-night and early-morning commuters.",
                    isBn ? "• মোটরসাইকেল ও গাড়ি চালানোর সময় লো-বিম লাইট ব্যবহার করুন।\n• ভোরের যাত্রায় সতর্ক থাকুন।"
                            : "• Use low-beam headlights during late-night or dawn travel.",
                    now
            ));
        }

        // 7. High / Extreme UV Radiation
        if (maxUvToday >= 7.0) {
            alerts.add(build(
                    "auto_uv_" + loc,
                    isBn ? String.format(Locale.US, "তীব্র রোদ ও ইউভি সতর্কতা (UV %.0f)", maxUvToday)
                            : String.format(Locale.US, "High UV Radiation Advisory (UV %.0f)", maxUvToday),
                    "EXTREME_UV",
                    maxUvToday >= 9.0 ? "WARNING" : "ADVISORY",
                    s, isBn,
                    isBn ? String.format(Locale.US, "%s-এ দুপুরে ইউভি সূচক %.1f পর্যন্ত উঠতে পারে।", loc, maxUvToday)
                            : String.format(Locale.US, "Midday UV index peaking around %.1f in %s.", maxUvToday, loc),
                    isBn ? "দীর্ঘক্ষণ রোদে থাকলে ত্বক ও চোখের ক্ষতি হতে পারে।"
                            : "Unprotected midday sun exposure can cause skin and eye strain.",
                    isBn ? "• ছাতা, সানগ্লাস ও সানস্ক্রিন ব্যবহার করুন।\n• দুপুর ১২টা–২টা ছায়ায় থাকার চেষ্টা করুন।"
                            : "• Use shade, sunglasses, and broad-spectrum sunscreen.",
                    now
            ));
        }

        // 8. Poor Air Quality / Dust (Placed after primary weather hazards so AQI doesn't hide weather alerts)
        if (s.usAqi != null && s.usAqi >= 151) {
            alerts.add(build(
                    "auto_aqi_" + loc,
                    isBn ? "অস্বাস্থ্যকর বায়ু মান (AQI " + s.usAqi + ")"
                            : "Unhealthy Air Quality (AQI " + s.usAqi + ")",
                    "AIR_QUALITY",
                    s.usAqi >= 201 ? "WARNING" : "ADVISORY",
                    s, isBn,
                    isBn ? loc + "-এ বর্তমান বায়ু মান সূচক অস্বাস্থ্যকর পর্যায়ে (AQI " + s.usAqi + ") রয়েছে।"
                            : "Air quality in " + loc + " is currently unhealthy (AQI " + s.usAqi + ").",
                    isBn ? "শ্বাসকষ্ট, হাঁপানি ও শিশু-বয়স্কদের স্বাস্থ্য সমস্যা বাড়তে পারে।"
                            : "Increased respiratory irritation for children, seniors, and sensitive groups.",
                    isBn ? "• বাইরে বের হলে মানসম্মত মাস্ক (N95/সার্জিক্যাল) ব্যবহার করুন।\n• খোলা বাতাসে দীর্ঘক্ষণ ভারী ব্যায়াম এড়িয়ে চলুন।"
                            : "• Wear a protective mask outdoors.\n• Reduce prolonged heavy outdoor exertion.",
                    now
            ));
        }

        // Sort strictly by severity rank: EMERGENCY (0) > WARNING (1) > ADVISORY (2) > INFORMATIONAL (3)
        // preserving meteorological hazard ordering within the same severity tier.
        alerts.sort((a, b) -> Integer.compare(severityRank(a.severity), severityRank(b.severity)));

        return alerts;
    }

    public static int severityRank(String sev) {
        if ("EMERGENCY".equalsIgnoreCase(sev)) return 0;
        if ("WARNING".equalsIgnoreCase(sev)) return 1;
        if ("ADVISORY".equalsIgnoreCase(sev)) return 2;
        return 3;
    }

    private static CloudModels.WeatherAlertItem build(String id, String title, String type, String severity,
                                                      WeatherSnapshot s, boolean isBn, String desc, String impact,
                                                      String actions, long now) {
        CloudModels.WeatherAlertItem item = new CloudModels.WeatherAlertItem();
        item.id = id;
        item.title = title;
        item.alertType = type;
        item.severity = severity;
        item.location = s.locationName;
        item.latitude = s.latitude;
        item.longitude = s.longitude;
        item.description = desc;
        item.expectedImpact = impact;
        item.recommendedActions = actions;
        item.source = isBn ? "কাকতাড়ুয়া লাইভ মনিটর" : "Kaktarua Live Monitor";
        item.publishedBy = "Kaktarua WeatherBird";
        item.expiresAtText = isBn ? "সক্রিয় • লাইভ পর্যবেক্ষণ" : "Active • Live Monitor";
        item.status = "ACTIVE";
        item.automated = true;
        item.issuedAtMillis = now;
        return item;
    }
}
