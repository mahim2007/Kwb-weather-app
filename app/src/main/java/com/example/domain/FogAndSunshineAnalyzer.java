package com.example.domain;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.example.data.model.WeatherSnapshot;
import com.example.data.remote.SynopObservationClient;

import java.util.Locale;

/**
 * Physical boundary-layer fog, low-stratus, visibility, and direct sunshine analyzer.
 *
 * Global NWP models frequently output WMO weather_code=0 ("Clear Sky") over the
 * Indo-Gangetic / Bangladesh plains during shallow winter radiation/advection fog decks
 * because mid- and upper-level clouds are absent. This engine cross-checks:
 *   1. Real ground-truth surface station observations (SYNOP + airport METAR visibility/weather/clouds
 *      across surrounding stations within ~85 km).
 *   2. Boundary-layer physics: visibility, low-level stratus cloud cover (cloud_cover_low),
 *      temperature/dew-point depression (T - Td), relative humidity, wind speed, and PM2.5/AQI smog-fog.
 *   3. Solar radiation & sunshine duration (direct_radiation, shortwave_radiation, sunshine_duration)
 *      to determine honestly whether direct sunlight is reaching the ground or blocked by fog/stratus.
 *
 * Works nationwide across all 64 districts and all seasons with zero location hardcoding.
 */
public final class FogAndSunshineAnalyzer {

    public static final int FOG_NONE = 0;
    public static final int FOG_MIST = 1;
    public static final int FOG_MODERATE = 2;
    public static final int FOG_DENSE = 3;

    private FogAndSunshineAnalyzer() {}

    /**
     * Runs boundary-layer fog & sunshine analysis on a freshly mapped Open-Meteo snapshot
     * (without station data yet) or re-runs it with live regional station observations fused in.
     */
    public static void analyzeAndRefine(@Nullable WeatherSnapshot s,
                                        @Nullable SynopObservationClient.RegionalFogObservation regionalFog) {
        if (s == null) return;

        // 1. Evaluate every hourly point for physical fog/stratus/visibility
        if (s.hourly != null) {
            for (WeatherSnapshot.HourlyPoint hp : s.hourly) {
                evaluateHourlyPoint(hp, s.usAqi);
            }
        }

        // 2. Evaluate current conditions from NWP boundary-layer fields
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

        // 3. Fuse real-time ground-truth station fog / visibility / sky observations (if available)
        boolean stationConfirmedFog = false;
        if (regionalFog != null && regionalFog.stationsEvaluated > 0) {
            s.regionalFogEvidence = regionalFog.summaryText;

            if (regionalFog.strongRegionalFog) {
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
                if (s.cloudCover < 75) {
                    s.cloudCover = stationFogLevel >= FOG_DENSE ? 90 : 75;
                }
            } else if (regionalFog.moderateMistDetected) {
                if (currentFog < FOG_MIST) {
                    currentFog = FOG_MIST;
                }
                if (regionalFog.effectiveVisibilityKm != null && regionalFog.effectiveVisibilityKm > 0.0
                        && (s.visibilityKm <= 0.0 || regionalFog.effectiveVisibilityKm < s.visibilityKm)) {
                    s.visibilityKm = round1(regionalFog.effectiveVisibilityKm);
                }
            } else if (regionalFog.nearestStationDistanceKm <= 45.0
                    && regionalFog.nearestStationCloudCoverPct != null
                    && regionalFog.nearestStationCloudCoverPct >= 80
                    && s.cloudCover < 60) {
                // Nearby station reports overcast/stratus deck while global model missed it
                s.cloudCover = regionalFog.nearestStationCloudCoverPct;
                if (s.weatherCode <= 1) {
                    s.weatherCode = 3;
                }
            }
        }

        // Apply refined visibility & WMO weather code to current snapshot (never override active rain/storm)
        s.fogSeverity = currentFog;
        if (s.weatherCode < 51) {
            if (currentFog >= FOG_DENSE) {
                s.weatherCode = 48;
                if (s.visibilityKm <= 0.0 || s.visibilityKm > 1.2) {
                    s.visibilityKm = 0.8;
                }
            } else if (currentFog == FOG_MODERATE) {
                s.weatherCode = 45;
                if (s.visibilityKm <= 0.0 || s.visibilityKm > 2.8) {
                    s.visibilityKm = 2.0;
                }
            } else if (currentFog == FOG_MIST) {
                if (s.visibilityKm <= 0.0 || s.visibilityKm > 4.5) {
                    s.visibilityKm = 3.8;
                }
                // Upgrade misleading "Clear Sky" to Foggy/Mist when daytime visibility is reduced or overcast
                if (s.weatherCode == 0 && (s.visibilityKm <= 3.5 || s.cloudCoverLow >= 65)) {
                    s.weatherCode = 45;
                }
            } else if (s.cloudCoverLow >= 85 && s.weatherCode <= 1) {
                s.weatherCode = 3;
            }
        }

        // Propagate station-confirmed active fog into the immediate near-term hourly window (first 3-4h)
        // so Hourly Forecast, Alerts, and Kaktarua AI stay 100% consistent with live reality.
        if (stationConfirmedFog && s.hourly != null && !s.hourly.isEmpty()) {
            int propagateHours = Math.min(4, s.hourly.size());
            for (int i = 0; i < propagateHours; i++) {
                WeatherSnapshot.HourlyPoint hp = s.hourly.get(i);
                int decayedLevel = (i <= 1) ? currentFog : Math.max(FOG_MODERATE, currentFog - 1);
                if (hp.fogSeverity < decayedLevel) {
                    hp.fogSeverity = decayedLevel;
                }
                if (hp.weatherCode < 51) {
                    hp.weatherCode = decayedLevel >= FOG_DENSE ? 48 : 45;
                }
                double visCap = (i == 0) ? Math.max(0.3, s.visibilityKm) : (decayedLevel >= FOG_DENSE ? 1.2 : 2.5);
                if (hp.visibilityKm <= 0.0 || hp.visibilityKm > visCap) {
                    hp.visibilityKm = round1(visCap);
                }
                if (hp.cloudCoverLow < 80) hp.cloudCoverLow = 85;
                if (hp.cloudCover < 75) hp.cloudCover = 80;
                // Thick fog blocks direct solar beam even if model thought sky was clear
                if (hp.sunshineMinutes > 15.0) {
                    hp.sunshineMinutes = decayedLevel >= FOG_DENSE ? 0.0 : 10.0;
                }
                if (hp.directRadiationWm2 > 90.0) {
                    hp.directRadiationWm2 = decayedLevel >= FOG_DENSE ? 25.0 : 75.0;
                }
            }
        }

        // 4. Recompute today's fog clearing hour, effective sunshine hours/percent, and daily fog codes
        refineDailyAndSunshineOutlook(s, stationConfirmedFog);
    }

    /**
     * Evaluates a single hourly point using physical fog/stratus/radiation thresholds.
     */
    static void evaluateHourlyPoint(@NonNull WeatherSnapshot.HourlyPoint hp, @Nullable Integer usAqi) {
        int hour = parseHour(hp.isoTime);
        boolean isDayHour = hour >= 7 && hour <= 17;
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
                usAqi
        );
        hp.fogSeverity = severity;
        if (hp.weatherCode < 51) {
            if (severity >= FOG_DENSE) {
                hp.weatherCode = 48;
                if (hp.visibilityKm <= 0.0 || hp.visibilityKm > 1.2) {
                    hp.visibilityKm = 0.8;
                }
                if (isDayHour && hp.sunshineMinutes > 15.0) {
                    hp.sunshineMinutes = 5.0;
                }
            } else if (severity == FOG_MODERATE) {
                hp.weatherCode = 45;
                if (hp.visibilityKm <= 0.0 || hp.visibilityKm > 2.8) {
                    hp.visibilityKm = 2.0;
                }
                if (isDayHour && hp.sunshineMinutes > 25.0) {
                    hp.sunshineMinutes = 15.0;
                }
            } else if (severity == FOG_MIST) {
                if (hp.visibilityKm <= 0.0 || hp.visibilityKm > 4.5) {
                    hp.visibilityKm = 3.8;
                }
            } else if (hp.cloudCoverLow >= 85 && hp.weatherCode <= 1) {
                hp.weatherCode = 3;
            }
        }
    }

    /**
     * Pure physical boundary-layer fog severity evaluator (0=None, 1=Mist/Haze, 2=Moderate Fog, 3=Dense Fog).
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
        // Active precipitation/thunderstorm takes precedence over fog classification
        if (weatherCode >= 51) {
            return (visibilityKm > 0 && visibilityKm <= 1.5) ? FOG_MIST : FOG_NONE;
        }

        int severity = FOG_NONE;
        double dewSpread = tempC - dewPointC;
        boolean coolSeasonAir = tempC <= 24.5;
        boolean calmOrLightWind = windKmh <= 14.5;
        boolean highPollutantHaze = usAqi != null && usAqi >= 145;

        // Rule 1: Explicit WMO Fog code or low visibility
        if (weatherCode == 48 || (visibilityKm > 0.0 && visibilityKm <= 1.0)) {
            severity = Math.max(severity, FOG_DENSE);
        } else if (weatherCode == 45 || (visibilityKm > 0.0 && visibilityKm <= 2.5)) {
            severity = Math.max(severity, FOG_MODERATE);
        } else if (visibilityKm > 0.0 && visibilityKm <= 4.5) {
            severity = Math.max(severity, FOG_MIST);
        }

        // Rule 2: Saturated boundary-layer radiation fog (small T - Td spread + high RH + light wind)
        if (coolSeasonAir && calmOrLightWind) {
            if (dewSpread <= 1.4 && humidityPct >= 90) {
                severity = Math.max(severity, FOG_DENSE);
            } else if (dewSpread <= 2.2 && humidityPct >= 85) {
                severity = Math.max(severity, FOG_MODERATE);
            } else if (dewSpread <= 3.0 && humidityPct >= 80) {
                severity = Math.max(severity, FOG_MIST);
            }
        }

        // Rule 3: Shallow winter low-stratus / fog sheet (classic Himawari-9 northern BD fog blanket!)
        // Often has lowCloudPct >= 70% while global NWP outputs weatherCode = 0..2 and temp ~14-23°C.
        if (coolSeasonAir && windKmh <= 16.0) {
            if (lowCloudPct >= 85 && (humidityPct >= 76 || dewSpread <= 3.8)) {
                severity = Math.max(severity, (humidityPct >= 84 || dewSpread <= 2.4) ? FOG_DENSE : FOG_MODERATE);
            } else if (lowCloudPct >= 65 && (humidityPct >= 78 || dewSpread <= 3.5)) {
                severity = Math.max(severity, FOG_MODERATE);
            } else if (lowCloudPct >= 45 && humidityPct >= 80) {
                severity = Math.max(severity, FOG_MIST);
            }
        }

        // Rule 4: Daytime direct-solar attenuation check (sunlight physically blocked by fog/smog-fog)
        if (isDaytime && coolSeasonAir && calmOrLightWind && shortwaveRadiationWm2 > 20.0) {
            double directRatio = directRadiationWm2 / Math.max(1.0, shortwaveRadiationWm2);
            if (directRadiationWm2 < 85.0 && directRatio < 0.35
                    && (lowCloudPct >= 50 || humidityPct >= 76 || highPollutantHaze)) {
                severity = Math.max(severity, (lowCloudPct >= 75 || humidityPct >= 84) ? FOG_DENSE : FOG_MODERATE);
            } else if (directRadiationWm2 < 140.0 && directRatio < 0.45
                    && (humidityPct >= 74 || highPollutantHaze)) {
                severity = Math.max(severity, FOG_MIST);
            }
        }

        // Rule 5: Winter smog-fog / haze trapping (high AQI >= 145 + cool humid calm air)
        if (highPollutantHaze && tempC <= 23.0 && humidityPct >= 75 && windKmh <= 12.0) {
            severity = Math.max(severity, (humidityPct >= 85 || dewSpread <= 2.5) ? FOG_MODERATE : FOG_MIST);
        }

        return severity;
    }

    private static void refineDailyAndSunshineOutlook(@NonNull WeatherSnapshot s, boolean stationConfirmedFog) {
        String todayIso = (s.daily != null && !s.daily.isEmpty()) ? s.daily.get(0).isoDate : null;

        // Inspect today's remaining / next-24h hourly curve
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
                    if (hour >= 7 && hour <= 16) {
                        daytimeEvaluatedHours++;
                        hourlySunMinutesToday += Math.max(0.0, hp.sunshineMinutes);
                        if (hp.fogSeverity >= FOG_MODERATE) {
                            middayFogHours++;
                            fogEndHour = Math.max(fogEndHour, hour);
                        } else if (hp.fogSeverity == FOG_MIST && hour <= 11) {
                            fogEndHour = Math.max(fogEndHour, hour);
                        }
                    } else if (hour >= 4 && hour <= 6 && hp.fogSeverity >= FOG_MODERATE) {
                        fogEndHour = Math.max(fogEndHour, hour);
                    }
                }
            }
        }

        if (fogEndHour >= 15) {
            s.fogClearHour = 24; // Persists into late afternoon / all day
        } else if (fogEndHour >= 6) {
            s.fogClearHour = fogEndHour + 1;
        } else if (s.fogSeverity >= FOG_MODERATE) {
            s.fogClearHour = 24;
        } else {
            s.fogClearHour = -1;
        }

        // Compute realistic today sunshine hours & % of daylight
        if (s.todayDaylightHours <= 0.0) {
            s.todayDaylightHours = 10.7; // Approximate Bangladesh daylight fallback
        }
        if (s.daily != null && !s.daily.isEmpty()) {
            WeatherSnapshot.DailyPoint today = s.daily.get(0);
            today.fogSeverity = Math.max(today.fogSeverity, maxHourlyFogToday);
            if (today.weatherCode < 51 && (s.fogSeverity >= FOG_MODERATE || middayFogHours >= 3)) {
                today.weatherCode = (s.fogSeverity >= FOG_DENSE || middayFogHours >= 5) ? 48 : 45;
            }
            // If active fog was detected/confirmed by stations or physics, cap inflated NWP sunshine hours
            double effectiveSunH = s.todaySunshineHours;
            if (daytimeEvaluatedHours >= 3) {
                double remainingSunH = hourlySunMinutesToday / 60.0;
                if (stationConfirmedFog || s.fogSeverity >= FOG_MODERATE) {
                    effectiveSunH = Math.min(effectiveSunH, Math.max(0.5, remainingSunH + 1.0));
                }
            }
            if (s.fogSeverity >= FOG_DENSE && s.dayTime) {
                effectiveSunH = Math.min(effectiveSunH, 2.5);
            } else if (s.fogSeverity == FOG_MODERATE && s.dayTime) {
                effectiveSunH = Math.min(effectiveSunH, 4.5);
            }
            s.todaySunshineHours = round1(Math.max(0.0, Math.min(s.todayDaylightHours, effectiveSunH)));
            s.todaySunshinePercent = (int) Math.round((s.todaySunshineHours / Math.max(1.0, s.todayDaylightHours)) * 100.0);
            s.todaySunshinePercent = Math.max(0, Math.min(100, s.todaySunshinePercent));
            today.sunshineHours = s.todaySunshineHours;
            today.sunshinePercent = s.todaySunshinePercent;
        } else if (s.todaySunshinePercent < 0) {
            int estPct = s.fogSeverity >= FOG_DENSE ? 15
                    : (s.fogSeverity == FOG_MODERATE ? 35
                    : Math.max(10, 100 - s.cloudCover));
            s.todaySunshinePercent = estPct;
            s.todaySunshineHours = round1(s.todayDaylightHours * estPct / 100.0);
        }

        // Also update multi-day forecast items (day 1..2 covered by 48h hourly data) for fog accuracy
        if (s.daily != null && s.hourly != null) {
            for (int d = 1; d < Math.min(3, s.daily.size()); d++) {
                WeatherSnapshot.DailyPoint dp = s.daily.get(d);
                if (dp.isoDate == null) continue;
                int dayFogHours = 0;
                int maxDayFog = FOG_NONE;
                for (WeatherSnapshot.HourlyPoint hp : s.hourly) {
                    if (hp.isoTime != null && hp.isoTime.startsWith(dp.isoDate)) {
                        int hr = parseHour(hp.isoTime);
                        if (hr >= 5 && hr <= 15 && hp.fogSeverity >= FOG_MODERATE) {
                            dayFogHours++;
                            maxDayFog = Math.max(maxDayFog, hp.fogSeverity);
                        }
                    }
                }
                dp.fogSeverity = Math.max(dp.fogSeverity, maxDayFog);
                if (dp.weatherCode < 51 && dayFogHours >= 4) {
                    dp.weatherCode = maxDayFog >= FOG_DENSE ? 48 : 45;
                }
            }
        }

        // Build crisp, honest bilingual sunshine & fog outlook string used across Summary + AI
        buildSunshineOutlookStrings(s);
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
                s.sunshineOutlookBn = "কুয়াশা ও নিচু মেঘের কারণে রোদ ম্লান থাকতে পারে, উজ্জ্বল রোদের সম্ভাবনা কম";
                s.sunshineOutlookEn = "Fog and low stratus may keep sunlight muted with limited sunny breaks";
            }
        } else if (s.fogSeverity == FOG_MIST || s.cloudCoverLow >= 65 || s.cloudCover >= 75) {
            s.sunshineOutlookBn = "হালকা কুয়াশা বা মেঘের কারণে রোদ কিছুটা ম্লান ও বিরতি দিয়ে উঠতে পারে";
            s.sunshineOutlookEn = "Mist or low cloud cover may keep sunshine hazy and intermittent";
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
