package com.example.domain;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.example.data.model.WeatherSnapshot;
import com.example.data.remote.SynopObservationClient;

import java.util.Locale;

/**
 * Standard meteorological condition, visibility, fog, and sunshine analyzer modeled after
 * professional weather forecasting systems:
 *
 * 1. NEVER invents weather or biases forecasts toward any single phenomenon (fog, rain, or sun).
 * 2. Preserves ALL meteorological conditions faithfully: Clear/Sunny, Mainly Clear, Partly Cloudy,
 *    Overcast, Fog/Dense Fog, Drizzle, Light/Moderate/Heavy Rain, Showers, Thunderstorms, Hail, Snow.
 * 3. Uses strict WMO visibility definitions (fog <= 1-2 km) plus live ground-truth surface station
 *    observations (SYNOP/METAR) for current conditions and immediate 0-2h nowcasting.
 * 4. Computes realistic daytime-weighted daily conditions so a single 5 AM dawn mist hour or
 *    midnight cloud patch never mislabels an otherwise sunny day as all-day fog or overcast,
 *    while rain, showers, storms, and genuine persistent daytime fog always show accurately.
 */
public final class FogAndSunshineAnalyzer {

    public static final int FOG_NONE = 0;
    public static final int FOG_MIST = 1;
    public static final int FOG_MODERATE = 2;
    public static final int FOG_DENSE = 3;

    private FogAndSunshineAnalyzer() {}

    /**
     * Refines a weather snapshot using WMO visibility standards, daytime solar/cloud balance,
     * and optional live surface station observations.
     */
    public static void analyzeAndRefine(@Nullable WeatherSnapshot s,
                                        @Nullable SynopObservationClient.RegionalFogObservation regionalFog) {
        if (s == null) return;

        // 1. Evaluate each hourly point strictly by WMO code & measured/modeled visibility
        if (s.hourly != null) {
            for (WeatherSnapshot.HourlyPoint hp : s.hourly) {
                evaluateHourlyPoint(hp);
            }
        }

        // 2. Evaluate current condition strictly (WMO visibility, explicit fog code, or blocked daytime sun)
        int currentFog = evaluateConditionFogSeverity(
                s.weatherCode,
                s.visibilityKm,
                s.temperatureC,
                s.dewPointC,
                s.humidity,
                s.windSpeedKmh,
                s.cloudCover,
                s.cloudCoverLow,
                s.directRadiationWm2,
                s.shortwaveRadiationWm2,
                s.dayTime,
                s.usAqi
        );

        // 3. Fuse live regional surface station observations ONLY for current conditions + immediate 0-2h nowcast
        boolean stationConfirmedFog = false;
        if (regionalFog != null && regionalFog.stationsEvaluated > 0) {
            s.regionalFogEvidence = regionalFog.summaryText;

            if (regionalFog.strongRegionalFog && s.weatherCode < 51) {
                stationConfirmedFog = true;
                int stationFogLevel = regionalFog.denseRegionalFog ? FOG_DENSE : FOG_MODERATE;
                if (stationFogLevel > currentFog) {
                    currentFog = stationFogLevel;
                }
                if (regionalFog.effectiveVisibilityKm != null && regionalFog.effectiveVisibilityKm > 0.0) {
                    if (s.visibilityKm <= 0.0 || regionalFog.effectiveVisibilityKm < s.visibilityKm) {
                        s.visibilityKm = round1(regionalFog.effectiveVisibilityKm);
                    }
                } else {
                    s.visibilityKm = Math.min(s.visibilityKm > 0 ? s.visibilityKm : 10.0,
                            stationFogLevel >= FOG_DENSE ? 0.8 : 1.8);
                }
                if (regionalFog.effectiveCloudCoverPct != null && regionalFog.effectiveCloudCoverPct > s.cloudCover) {
                    s.cloudCover = Math.min(100, regionalFog.effectiveCloudCoverPct);
                }
                if (s.cloudCoverLow < 80) {
                    s.cloudCoverLow = stationFogLevel >= FOG_DENSE ? 95 : 80;
                }
            } else if (regionalFog.moderateMistDetected && s.weatherCode < 51) {
                if (currentFog < FOG_MIST) {
                    currentFog = FOG_MIST;
                }
                if (regionalFog.effectiveVisibilityKm != null && regionalFog.effectiveVisibilityKm > 0.0
                        && (s.visibilityKm <= 0.0 || regionalFog.effectiveVisibilityKm < s.visibilityKm)) {
                    s.visibilityKm = round1(regionalFog.effectiveVisibilityKm);
                }
            } else if (regionalFog.nearestStationDistanceKm <= 40.0
                    && regionalFog.nearestStationCloudCoverPct != null
                    && regionalFog.nearestStationCloudCoverPct >= 85
                    && s.weatherCode <= 1
                    && s.cloudCover < 60) {
                // Live nearby station confirms overcast sky right now
                s.cloudCover = regionalFog.nearestStationCloudCoverPct;
                s.weatherCode = 3;
            }
        }

        // Apply current fog/visibility refinement WITHOUT ever touching precipitation/storm codes (>=51)
        s.fogSeverity = currentFog;
        if (s.weatherCode < 51) {
            if (currentFog >= FOG_DENSE) {
                s.weatherCode = 48;
                if (s.visibilityKm <= 0.0 || s.visibilityKm > 1.0) {
                    s.visibilityKm = 0.8;
                }
            } else if (currentFog == FOG_MODERATE) {
                s.weatherCode = 45;
                if (s.visibilityKm <= 0.0 || s.visibilityKm > 2.2) {
                    s.visibilityKm = 1.8;
                }
            } else if (currentFog == FOG_MIST && s.weatherCode == 0 && s.visibilityKm > 0.0 && s.visibilityKm <= 2.5) {
                s.weatherCode = 45;
            }
        }

        // Immediate nowcast blending (next 2 hours only) when live ground stations confirm active fog
        if (stationConfirmedFog && s.hourly != null && !s.hourly.isEmpty()) {
            int nowcastHours = Math.min(2, s.hourly.size());
            for (int i = 0; i < nowcastHours; i++) {
                WeatherSnapshot.HourlyPoint hp = s.hourly.get(i);
                if (hp.weatherCode >= 51) continue; // Never overwrite rain/storm
                int level = (i == 0) ? currentFog : Math.max(FOG_MODERATE, currentFog - 1);
                if (hp.fogSeverity < level) {
                    hp.fogSeverity = level;
                }
                hp.weatherCode = level >= FOG_DENSE ? 48 : 45;
                double visCap = (i == 0) ? Math.max(0.3, s.visibilityKm) : (level >= FOG_DENSE ? 1.0 : 2.0);
                if (hp.visibilityKm <= 0.0 || hp.visibilityKm > visCap) {
                    hp.visibilityKm = round1(visCap);
                }
                if (hp.sunshineMinutes > 15.0) {
                    hp.sunshineMinutes = level >= FOG_DENSE ? 0.0 : 10.0;
                }
                if (hp.directRadiationWm2 > 90.0) {
                    hp.directRadiationWm2 = level >= FOG_DENSE ? 25.0 : 75.0;
                }
            }
        }

        // 4. Compute balanced, daytime-representative daily icons & honest sunshine outlook
        refineDailyAndSunshineOutlook(s, stationConfirmedFog);
    }

    /**
     * Evaluates a single hourly point using WMO weather_code and visibility standards.
     * Trusts the meteorological model's native code for all conditions (clear, cloudy, rain, storm, snow)
     * and only updates to fog if explicit WMO visibility criteria (<= 1.5 km) or blocked midday fog deck apply.
     */
    static void evaluateHourlyPoint(@NonNull WeatherSnapshot.HourlyPoint hp) {
        int hour = parseHour(hp.isoTime);
        boolean isDayHour = hour >= 8 && hour <= 16;
        int severity = evaluateConditionFogSeverity(
                hp.weatherCode,
                hp.visibilityKm,
                hp.temperatureC,
                hp.dewPointC,
                hp.humidity,
                hp.windSpeedKmh,
                hp.cloudCover,
                hp.cloudCoverLow,
                hp.directRadiationWm2,
                hp.shortwaveRadiationWm2,
                isDayHour,
                null
        );
        hp.fogSeverity = severity;
        if (hp.weatherCode < 51) {
            if (severity >= FOG_DENSE) {
                hp.weatherCode = 48;
                if (hp.visibilityKm <= 0.0 || hp.visibilityKm > 1.0) {
                    hp.visibilityKm = 0.8;
                }
                if (isDayHour && hp.sunshineMinutes > 15.0) {
                    hp.sunshineMinutes = 5.0;
                }
            } else if (severity == FOG_MODERATE) {
                hp.weatherCode = 45;
                if (hp.visibilityKm <= 0.0 || hp.visibilityKm > 2.2) {
                    hp.visibilityKm = 1.8;
                }
                if (isDayHour && hp.sunshineMinutes > 25.0) {
                    hp.sunshineMinutes = 15.0;
                }
            }
        }
    }

    /**
     * Strict WMO-aligned fog severity evaluator (0=None, 1=Mist, 2=Moderate Fog, 3=Dense Fog).
     *
     * Rules are grounded strictly in WMO meteorological standards:
     * - Active precipitation, thunderstorms, hail, or snow (weatherCode >= 51) NEVER become fog.
     * - Fog is flagged ONLY from explicit WMO fog codes (45/48), actual WMO fog visibility
     *   (<= 1.0 km dense, <= 2.0 km fog, <= 4.0 km mist), or an unmistakable daytime ground-hugging
     *   winter fog sheet blocking direct sunlight (lowCloud >= 88%, directRad < 70 W/m2, RH >= 84%, T-Td <= 2.2).
     * - Never fabricates fog from normal humidity, dawn grass dew, AQI, or ordinary clouds.
     */
    public static int evaluateConditionFogSeverity(int weatherCode,
                                                   double visibilityKm,
                                                   double tempC,
                                                   double dewPointC,
                                                   int humidityPct,
                                                   double windKmh,
                                                   int totalCloudPct,
                                                   int lowCloudPct,
                                                   double directRadiationWm2,
                                                   double shortwaveRadiationWm2,
                                                   boolean isDaytime,
                                                   @Nullable Integer usAqi) {
        // Active precipitation, showers, snow, or thunderstorms always retain full priority
        if (weatherCode >= 51) {
            return (visibilityKm > 0.0 && visibilityKm <= 1.2) ? FOG_MIST : FOG_NONE;
        }

        int severity = FOG_NONE;

        // 1. Standard WMO Fog codes and WMO horizontal visibility thresholds
        if (weatherCode == 48 || (visibilityKm > 0.0 && visibilityKm <= 1.0)) {
            severity = Math.max(severity, FOG_DENSE);
        } else if (weatherCode == 45 || (visibilityKm > 0.0 && visibilityKm <= 2.0)) {
            severity = Math.max(severity, FOG_MODERATE);
        } else if (visibilityKm > 0.0 && visibilityKm <= 4.0) {
            severity = Math.max(severity, FOG_MIST);
        }

        // 2. Daytime shallow winter radiation/stratus fog blanket missed by upper-level NWP weather_code:
        //    Requires ALL physical signals simultaneously (cool calm air + saturated/near-saturated +
        //    very high low-stratus deck + strongly attenuated direct solar beam).
        double dewSpread = tempC - dewPointC;
        if (isDaytime
                && tempC <= 23.0
                && windKmh <= 12.0
                && lowCloudPct >= 85
                && humidityPct >= 82
                && dewSpread <= 2.8
                && shortwaveRadiationWm2 > 25.0) {
            double directRatio = directRadiationWm2 / Math.max(1.0, shortwaveRadiationWm2);
            if (directRadiationWm2 < 75.0 && directRatio < 0.30) {
                severity = Math.max(severity, (lowCloudPct >= 90 && humidityPct >= 86) ? FOG_DENSE : FOG_MODERATE);
            }
        }

        return severity;
    }

    private static void refineDailyAndSunshineOutlook(@NonNull WeatherSnapshot s, boolean stationConfirmedFog) {
        String todayIso = (s.daily != null && !s.daily.isEmpty()) ? s.daily.get(0).isoDate : null;

        int fogEndHour = -1;
        int middayFogHours = 0;
        int daytimeEvaluatedHours = 0;
        double hourlySunMinutesToday = 0.0;
        int maxHourlyFogToday = s.fogSeverity;

        if (s.hourly != null) {
            int limit = Math.min(24, s.hourly.size());
            for (int i = 0; i < limit; i++) {
                WeatherSnapshot.HourlyPoint hp = s.hourly.get(i);
                boolean isToday = todayIso == null || (hp.isoTime != null && hp.isoTime.startsWith(todayIso));
                int hour = parseHour(hp.isoTime);

                if (isToday) {
                    if (hp.fogSeverity > maxHourlyFogToday) {
                        maxHourlyFogToday = hp.fogSeverity;
                    }
                    if (hour >= 8 && hour <= 16) {
                        daytimeEvaluatedHours++;
                        hourlySunMinutesToday += Math.max(0.0, hp.sunshineMinutes);
                        if (hp.fogSeverity >= FOG_MODERATE) {
                            middayFogHours++;
                            fogEndHour = Math.max(fogEndHour, hour);
                        } else if (hp.fogSeverity == FOG_MIST && hour <= 10) {
                            fogEndHour = Math.max(fogEndHour, hour);
                        }
                    } else if (hour >= 5 && hour <= 7 && hp.fogSeverity >= FOG_MODERATE) {
                        fogEndHour = Math.max(fogEndHour, hour);
                    }
                }
            }
        }

        if (fogEndHour >= 15) {
            s.fogClearHour = 24;
        } else if (fogEndHour >= 6) {
            s.fogClearHour = fogEndHour + 1;
        } else if (s.fogSeverity >= FOG_MODERATE) {
            s.fogClearHour = 24;
        } else {
            s.fogClearHour = -1;
        }

        if (s.todayDaylightHours <= 0.0) {
            s.todayDaylightHours = 10.7;
        }

        // Today (Day 0): keep real rain/storms intact; only show fog when live or persistent daytime fog exists;
        // normalize single-hour dawn mist on sunny days to actual daytime sky condition.
        if (s.daily != null && !s.daily.isEmpty()) {
            WeatherSnapshot.DailyPoint today = s.daily.get(0);
            today.fogSeverity = Math.max(today.fogSeverity, maxHourlyFogToday);
            boolean todayHasPrecip = isPrecipitationDay(today);

            if (!todayHasPrecip) {
                if (stationConfirmedFog || middayFogHours >= 3 || (s.dayTime && s.fogSeverity >= FOG_MODERATE)) {
                    today.weatherCode = (s.fogSeverity >= FOG_DENSE || middayFogHours >= 5) ? 48 : 45;
                } else if ((today.weatherCode == 45 || today.weatherCode == 48)
                        && s.fogSeverity < FOG_MODERATE
                        && today.sunshinePercent >= 55) {
                    today.weatherCode = skyCodeFromSunshinePercent(today.sunshinePercent);
                }
            }

            double effectiveSunH = s.todaySunshineHours;
            if (daytimeEvaluatedHours >= 3) {
                double remainingSunH = hourlySunMinutesToday / 60.0;
                if (stationConfirmedFog || (s.dayTime && s.fogSeverity >= FOG_MODERATE)) {
                    effectiveSunH = Math.min(effectiveSunH, Math.max(0.5, remainingSunH + 1.0));
                }
            }
            if (s.fogSeverity >= FOG_DENSE && s.dayTime) {
                effectiveSunH = Math.min(effectiveSunH, 2.5);
            } else if (s.fogSeverity == FOG_MODERATE && s.dayTime) {
                effectiveSunH = Math.min(effectiveSunH, 4.5);
            }
            s.todaySunshineHours = round1(Math.max(0.0, Math.min(s.todayDaylightHours, effectiveSunH)));
            s.todaySunshinePercent = Math.max(0, Math.min(100,
                    (int) Math.round((s.todaySunshineHours / Math.max(1.0, s.todayDaylightHours)) * 100.0)));
            today.sunshineHours = s.todaySunshineHours;
            today.sunshinePercent = s.todaySunshinePercent;
        } else if (s.todaySunshinePercent < 0) {
            int estPct = s.fogSeverity >= FOG_DENSE ? 15
                    : (s.fogSeverity == FOG_MODERATE ? 35
                    : Math.max(10, 100 - s.cloudCover));
            s.todaySunshinePercent = estPct;
            s.todaySunshineHours = round1(s.todayDaylightHours * estPct / 100.0);
        }

        // Future Days (Days 1..13) — Standard Professional Weather App Daily Aggregation:
        // 1. Rain / Drizzle / Showers / Thunderstorms / Snow ALWAYS keep their exact WMO precipitation code.
        // 2. For Days 1..2 where hourly data exists, determine non-rain daytime condition from the actual
        //    8 AM - 5 PM daytime hours (persistent daytime fog -> Fog, otherwise average daytime cloud cover).
        // 3. For Days 3..13 (daily summary only), trust the NWP daily weather_code, ONLY normalizing raw
        //    max-over-24h artifacts where a single 5 AM mist or midnight cloud hour marked a bright sunny
        //    day (>= 60-75% direct sunshine) as all-day Fog or Overcast.
        if (s.daily != null) {
            for (int d = 1; d < s.daily.size(); d++) {
                WeatherSnapshot.DailyPoint dp = s.daily.get(d);
                if (isPrecipitationDay(dp)) {
                    continue; // Rain, drizzle, showers, storms, snow are ALWAYS preserved untouched
                }

                if (d < 3 && s.hourly != null && dp.isoDate != null) {
                    int dayHours = 0;
                    int dayFogHours = 0;
                    int dayDenseFogHours = 0;
                    int cloudSum = 0;
                    int maxDayFog = FOG_NONE;
                    int maxPrecipCode = -1;

                    for (WeatherSnapshot.HourlyPoint hp : s.hourly) {
                        if (hp.isoTime != null && hp.isoTime.startsWith(dp.isoDate)) {
                            if (hp.weatherCode >= 51 && hp.weatherCode > maxPrecipCode) {
                                maxPrecipCode = hp.weatherCode;
                            }
                            int hr = parseHour(hp.isoTime);
                            if (hr >= 8 && hr <= 17) {
                                dayHours++;
                                cloudSum += Math.max(0, Math.min(100, hp.cloudCover));
                                if (hp.fogSeverity >= FOG_MODERATE) {
                                    dayFogHours++;
                                    if (hp.fogSeverity >= FOG_DENSE) dayDenseFogHours++;
                                    maxDayFog = Math.max(maxDayFog, hp.fogSeverity);
                                }
                            }
                        }
                    }

                    if (maxPrecipCode >= 51) {
                        dp.weatherCode = maxPrecipCode;
                        continue;
                    }
                    dp.fogSeverity = Math.max(dp.fogSeverity, maxDayFog);

                    if (dayHours >= 4) {
                        if (dayFogHours >= 4) {
                            // Genuine persistent daytime fog
                            dp.weatherCode = dayDenseFogHours >= 3 ? 48 : 45;
                        } else {
                            // Representative daytime sky condition (Clear / Mainly Clear / Partly Cloudy / Overcast)
                            int avgDayCloud = Math.round((float) cloudSum / dayHours);
                            dp.weatherCode = skyCodeFromCloudCover(avgDayCloud);
                        }
                        continue;
                    }
                }

                // Days 3..13 (or fallback if hourly didn't cover the full day):
                if ((dp.weatherCode == 45 || dp.weatherCode == 48) && dp.sunshinePercent >= 55) {
                    dp.weatherCode = skyCodeFromSunshinePercent(dp.sunshinePercent);
                } else if (dp.weatherCode == 3 && dp.sunshinePercent >= 65) {
                    dp.weatherCode = skyCodeFromSunshinePercent(dp.sunshinePercent);
                }
            }
        }

        buildSunshineOutlookStrings(s);
    }

    private static boolean isPrecipitationDay(@NonNull WeatherSnapshot.DailyPoint dp) {
        return dp.weatherCode >= 51
                || dp.rainProbabilityMax >= 45
                || dp.precipitationSumMm >= 1.0;
    }

    private static int skyCodeFromCloudCover(int avgCloudPct) {
        if (avgCloudPct < 20) return 0; // Clear / Sunny
        if (avgCloudPct < 45) return 1; // Mainly Clear
        if (avgCloudPct < 78) return 2; // Partly Cloudy
        return 3;                       // Overcast
    }

    private static int skyCodeFromSunshinePercent(int sunshinePct) {
        if (sunshinePct >= 82) return 0; // Clear / Sunny
        if (sunshinePct >= 66) return 1; // Mainly Clear
        return 2;                        // Partly Cloudy
    }

    private static void buildSunshineOutlookStrings(@NonNull WeatherSnapshot s) {
        if (s.weatherCode >= 51) {
            s.sunshineOutlookBn = "মেঘলা ও বৃষ্টিপ্রবণ আবহাওয়ায় সরাসরি রোদের সম্ভাবনা কম";
            s.sunshineOutlookEn = "Low chance of direct sunshine due to rain and cloud cover";
            return;
        }
        if (s.fogSeverity >= FOG_DENSE) {
            if (s.fogClearHour >= 9 && s.fogClearHour <= 15) {
                s.sunshineOutlookBn = "ঘন কুয়াশায় রোদ আড়াল রয়েছে; " + formatBanglaHour(s.fogClearHour) + "-এর আগে রোদ ওঠার সম্ভাবনা কম";
                s.sunshineOutlookEn = "Dense fog is blocking sunlight; sun is unlikely before " + formatEnglishHour(s.fogClearHour);
            } else {
                s.sunshineOutlookBn = "ঘন কুয়াশার চাদরে রোদ আড়াল রয়েছে; আজ তেমন রোদ ওঠার সম্ভাবনা কম";
                s.sunshineOutlookEn = "Persistent dense fog is blocking sunlight; little to no direct sun expected today";
            }
        } else if (s.fogSeverity == FOG_MODERATE) {
            if (s.fogClearHour >= 9 && s.fogClearHour <= 14) {
                s.sunshineOutlookBn = "মাঝারি কুয়াশায় রোদ ম্লান রয়েছে; " + formatBanglaHour(s.fogClearHour) + "-এর পর হালকা রোদ উঠতে পারে";
                s.sunshineOutlookEn = "Moderate fog is dimming sunlight; weak sun breaks possible after " + formatEnglishHour(s.fogClearHour);
            } else {
                s.sunshineOutlookBn = "কুয়াশার কারণে রোদ ম্লান থাকতে পারে, উজ্জ্বল রোদের সম্ভাবনা কম";
                s.sunshineOutlookEn = "Fog may keep sunlight muted with limited sunny breaks";
            }
        } else if (s.fogSeverity == FOG_MIST || s.cloudCover >= 75) {
            s.sunshineOutlookBn = "হালকা কুয়াশা বা মেঘের কারণে রোদ কিছুটা ম্লান ও বিরতি দিয়ে উঠতে পারে";
            s.sunshineOutlookEn = "Mist or cloud cover may keep sunshine hazy and intermittent";
        } else if (s.todaySunshinePercent >= 0 && s.todaySunshinePercent < 45) {
            s.sunshineOutlookBn = "আংশিক মেঘলা থাকায় দিনের বড় অংশে হালকা ও ম্লান রোদ থাকতে পারে";
            s.sunshineOutlookEn = "Partly cloudy skies with brief or muted sunny intervals";
        } else if (s.dayTime && s.directRadiationWm2 > 0 && s.directRadiationWm2 < 120.0) {
            s.sunshineOutlookBn = "বর্তমানে সরাসরি রোদের তীব্রতা কম; হালকা ম্লান রোদ থাকতে পারে";
            s.sunshineOutlookEn = "Direct sunlight is currently weak and diffused";
        } else {
            s.sunshineOutlookBn = "আকাশ তুলনামূলক পরিষ্কার থাকায় দিনের বেলায় রোদ ওঠার ভালো সম্ভাবনা রয়েছে";
            s.sunshineOutlookEn = "Relatively clear skies with good chances of daytime sunshine";
        }
    }

    @NonNull
    public static String fogSeverityLabel(int severity, boolean isBn) {
        switch (severity) {
            case FOG_DENSE:
                return isBn ? "ঘন কুয়াশা" : "DENSE_FOG";
            case FOG_MODERATE:
                return isBn ? "মাঝারি কুয়াশা" : "MODERATE_FOG";
            case FOG_MIST:
                return isBn ? "হালকা কুয়াশা/ধোঁয়াশা" : "LIGHT_MIST_HAZE";
            default:
                return isBn ? "কুয়াশা নেই" : "NONE";
        }
    }

    private static int parseHour(@Nullable String isoTime) {
        if (isoTime == null || isoTime.length() < 13) return -1;
        try {
            return Integer.parseInt(isoTime.substring(11, 13));
        } catch (Exception ignored) {
            return -1;
        }
    }

    @NonNull
    private static String formatBanglaHour(int hour24) {
        String period;
        int h12;
        if (hour24 < 12) {
            period = "সকাল ";
            h12 = hour24 == 0 ? 12 : hour24;
        } else if (hour24 == 12) {
            period = "দুপুর ";
            h12 = 12;
        } else {
            period = "দুপুর ";
            h12 = hour24 - 12;
        }
        return period + CardSummaryGenerator.toBanglaDigits(String.valueOf(h12)) + "টা";
    }

    @NonNull
    private static String formatEnglishHour(int hour24) {
        if (hour24 == 0) return "12 AM";
        if (hour24 < 12) return hour24 + " AM";
        if (hour24 == 12) return "12 PM";
        return (hour24 - 12) + " PM";
    }

    private static double round1(double v) {
        return Math.round(v * 10.0) / 10.0;
    }
}
