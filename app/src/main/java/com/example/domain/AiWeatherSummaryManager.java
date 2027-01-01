package com.example.domain;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.example.data.ai.KaktaruaAiClient;
import com.example.data.model.WeatherSnapshot;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Smart Weather-Change Cached AI Summary Manager for Home Screen's
 * "আজকের আবহাওয়া সারসংক্ষেপ" (Today's Weather Summary).
 *
 * Pre-loads a rich, natural AI-analyzed weather summary covering sky, temperature,
 * fog/visibility, wind, dust/AQI, rain probability, and sun/UV automatically—with
 * zero button clicks required.
 *
 * Caching & Cost-Control Rules:
 * - Computes a semantic weather fingerprint (2°C temp bucket, weather category,
 *   rain probability band, wind band, visibility/fog band, AQI/dust band, UV band, day-part).
 * - If the weather fingerprint is unchanged and cache age < 4 hours -> returns cached AI text
 *   immediately with ZERO network calls.
 * - Cooldown protection: if cached entry for the same location & language is < 15 minutes old
 *   and neither weather category nor rain band changed -> serves cached AI text without re-calling AI.
 * - In-flight deduplication: concurrent calls (e.g. tab switch / onResume) attach to the
 *   existing stream instead of firing duplicate requests.
 * - Offline / error fallback: gracefully keeps rich local WeatherSummaryEngine summary.
 */
public final class AiWeatherSummaryManager {

    private static final String PREFS_NAME = "kaktarua_ai_summary_cache";
    private static final String CACHE_VERSION_PREFIX = "v4_fogsun|";
    private static final long SAME_FINGERPRINT_TTL_MS = 4L * 60L * 60L * 1000L; // 4 hours
    private static final long COOLDOWN_MS = 15L * 60L * 1000L; // 15 minutes
    private static final long SUMMARY_WATCHDOG_MS = 26_000L;
    private static final Handler MAIN_HANDLER = new Handler(Looper.getMainLooper());

    private static final Object LOCK = new Object();
    private static final Map<String, List<SummaryCallback>> IN_FLIGHT = new HashMap<>();

    public interface SummaryCallback {
        void onLoading(boolean loading);
        void onSummaryReady(@NonNull String summaryText, boolean fromAi);
    }

    private AiWeatherSummaryManager() {}

    /**
     * Returns any previously saved AI summary for this location & language (even if slightly stale)
     * so the Home card can show rich AI text immediately with zero flash while checking freshness.
     */
    @Nullable
    public static String getLastCachedAiSummary(@NonNull Context context,
                                                @Nullable WeatherSnapshot snapshot,
                                                boolean isBn) {
        if (snapshot == null) return null;
        String locKey = buildLocationKey(snapshot, isBn);
        CachedEntry entry = readCache(context.getApplicationContext(), locKey);
        if (entry != null && isCompleteSummary(entry.text)
                && entry.fingerprint != null && entry.fingerprint.startsWith(CACHE_VERSION_PREFIX)) {
            if (System.currentTimeMillis() - entry.timestampMs < 6L * 60L * 60L * 1000L) {
                return entry.text;
            }
        }
        return null;
    }

    /**
     * Builds a unique key identifying location + language so UI can discard stale callbacks.
     */
    @NonNull
    public static String buildLocationKey(@NonNull WeatherSnapshot s, boolean isBn) {
        String loc = s.locationName != null ? s.locationName.trim().toLowerCase(Locale.ROOT) : "unknown";
        return loc + "_" + (isBn ? "bn" : "en");
    }

    /**
     * Automatically resolves Today's Weather Summary using smart weather-change caching.
     * Delivers cached AI text instantly if weather hasn't meaningfully changed; otherwise
     * fetches a complete AI analysis (never displaying or caching half-finished sentences).
     */
    public static void loadSummary(@NonNull Context context,
                                   @NonNull WeatherSnapshot snapshot,
                                   boolean isBn,
                                   @NonNull SummaryCallback callback) {
        Context appCtx = context.getApplicationContext();
        String locKey = buildLocationKey(snapshot, isBn);
        WeatherFingerprint fp = computeFingerprint(snapshot, isBn);
        CachedEntry cached = readCache(appCtx, locKey);
        long now = System.currentTimeMillis();

        // 1. Exact weather fingerprint match within 4-hour TTL -> 0 network requests!
        if (cached != null && fp.fullKey.equals(cached.fingerprint)
                && (now - cached.timestampMs) < SAME_FINGERPRINT_TTL_MS
                && isCompleteSummary(cached.text)) {
            MAIN_HANDLER.post(() -> {
                callback.onLoading(false);
                callback.onSummaryReady(cached.text, true);
            });
            return;
        }

        // 2. Cooldown protection (< 15 min) if core weather condition & rain band haven't shifted
        if (cached != null && cached.fingerprint != null
                && cached.fingerprint.startsWith(CACHE_VERSION_PREFIX)
                && (now - cached.timestampMs) < COOLDOWN_MS
                && fp.coreKey.equals(cached.coreKey)
                && isCompleteSummary(cached.text)) {
            MAIN_HANDLER.post(() -> {
                callback.onLoading(false);
                callback.onSummaryReady(cached.text, true);
            });
            return;
        }

        // 3. Deduplicate concurrent in-flight requests for the same location + fingerprint
        String flightKey = locKey + "|" + fp.fullKey;
        boolean shouldStartRequest = false;
        synchronized (LOCK) {
            List<SummaryCallback> listeners = IN_FLIGHT.get(flightKey);
            if (listeners == null) {
                listeners = new ArrayList<>();
                listeners.add(callback);
                IN_FLIGHT.put(flightKey, listeners);
                shouldStartRequest = true;
            } else {
                listeners.add(callback);
            }
        }

        MAIN_HANDLER.post(() -> callback.onLoading(true));

        if (!shouldStartRequest) {
            return;
        }

        String sysPrompt = buildSystemPrompt(isBn);
        String userPrompt = buildUserPrompt(snapshot, isBn);
        requestCompleteSummaryWithRetry(appCtx, snapshot, isBn, locKey, fp, cached, flightKey, sysPrompt, userPrompt, 0);
    }

    private static void requestCompleteSummaryWithRetry(@NonNull Context appCtx,
                                                        @NonNull WeatherSnapshot snapshot,
                                                        boolean isBn,
                                                        @NonNull String locKey,
                                                        @NonNull WeatherFingerprint fp,
                                                        @Nullable CachedEntry cached,
                                                        @NonNull String flightKey,
                                                        @NonNull String sysPrompt,
                                                        @NonNull String userPrompt,
                                                        int attempt) {
        final java.util.concurrent.atomic.AtomicBoolean settled = new java.util.concurrent.atomic.AtomicBoolean(false);
        final Runnable watchdog = () -> {
            if (settled.compareAndSet(false, true)) {
                deliverFallback(snapshot, isBn, cached, flightKey);
            }
        };
        MAIN_HANDLER.postDelayed(watchdog, SUMMARY_WATCHDOG_MS);

        KaktaruaAiClient.generateWeatherSummaryAuto(appCtx, sysPrompt, userPrompt, isBn, new KaktaruaAiClient.StreamCallback() {
            @Override
            public void onChunk(String partialFullText) {
                // Intentionally wait for the full validated response before updating the Home card
                // so a network drop or mid-stream truncation can NEVER leave a broken sentence on screen.
            }

            @Override
            public void onComplete(String fullText) {
                if (!settled.compareAndSet(false, true)) return;
                MAIN_HANDLER.removeCallbacks(watchdog);

                String cleaned = sanitizeSummaryText(fullText);
                if (isCompleteSummary(cleaned)) {
                    writeCache(appCtx, locKey, fp.fullKey, fp.coreKey, cleaned, System.currentTimeMillis());
                    deliverSuccess(cleaned, true, flightKey);
                    return;
                }

                // If truncated mid-sentence, retry once cleanly before salvaging or falling back
                if (attempt < 1) {
                    requestCompleteSummaryWithRetry(appCtx, snapshot, isBn, locKey, fp, cached, flightKey,
                            sysPrompt, userPrompt, attempt + 1);
                    return;
                }

                String salvaged = salvageCompleteSentences(cleaned);
                if (isCompleteSummary(salvaged)) {
                    writeCache(appCtx, locKey, fp.fullKey, fp.coreKey, salvaged, System.currentTimeMillis());
                    deliverSuccess(salvaged, true, flightKey);
                } else {
                    deliverFallback(snapshot, isBn, cached, flightKey);
                }
            }

            @Override
            public void onError(String userMessage) {
                if (!settled.compareAndSet(false, true)) return;
                MAIN_HANDLER.removeCallbacks(watchdog);

                if (attempt < 1) {
                    requestCompleteSummaryWithRetry(appCtx, snapshot, isBn, locKey, fp, cached, flightKey,
                            sysPrompt, userPrompt, attempt + 1);
                    return;
                }
                deliverFallback(snapshot, isBn, cached, flightKey);
            }
        });
    }

    private static void deliverSuccess(@NonNull String text, boolean fromAi, @NonNull String flightKey) {
        List<SummaryCallback> snapshotListeners = copyListeners(flightKey, true);
        MAIN_HANDLER.post(() -> {
            for (SummaryCallback cb : snapshotListeners) {
                cb.onLoading(false);
                cb.onSummaryReady(text, fromAi);
            }
        });
    }

    private static void deliverFallback(@NonNull WeatherSnapshot snapshot,
                                        boolean isBn,
                                        @Nullable CachedEntry cached,
                                        @NonNull String flightKey) {
        boolean hasValidCache = cached != null
                && cached.fingerprint != null
                && cached.fingerprint.startsWith(CACHE_VERSION_PREFIX)
                && isCompleteSummary(cached.text)
                && (System.currentTimeMillis() - cached.timestampMs) < 6L * 60L * 60L * 1000L;
        String fallback = hasValidCache
                ? cached.text
                : WeatherSummaryEngine.generateTodaySummary(snapshot, isBn);
        deliverSuccess(fallback, hasValidCache, flightKey);
    }

    private static boolean isCompleteSummary(@Nullable String text) {
        if (text == null) return false;
        String trimmed = text.trim();
        if (trimmed.length() < 35) return false;
        char last = trimmed.charAt(trimmed.length() - 1);
        return last == '।' || last == '.' || last == '!' || last == '?';
    }

    @NonNull
    private static String salvageCompleteSentences(@Nullable String text) {
        if (text == null) return "";
        String trimmed = text.trim();
        int lastEnd = -1;
        for (int i = trimmed.length() - 1; i >= 0; i--) {
            char c = trimmed.charAt(i);
            if (c == '।' || c == '!' || c == '?') {
                lastEnd = i;
                break;
            }
            if (c == '.') {
                // Avoid cutting inside decimal numbers like 17.3°C
                boolean prevDigit = i > 0 && Character.isDigit(trimmed.charAt(i - 1));
                boolean nextDigit = (i + 1) < trimmed.length() && Character.isDigit(trimmed.charAt(i + 1));
                if (!(prevDigit && nextDigit)) {
                    lastEnd = i;
                    break;
                }
            }
        }
        if (lastEnd >= 45) {
            return trimmed.substring(0, lastEnd + 1).trim();
        }
        return "";
    }

    private static List<SummaryCallback> copyListeners(String flightKey, boolean remove) {
        synchronized (LOCK) {
            List<SummaryCallback> list = remove ? IN_FLIGHT.remove(flightKey) : IN_FLIGHT.get(flightKey);
            return list != null ? new ArrayList<>(list) : new ArrayList<>();
        }
    }

    // =========================================================================
    // WEATHER FINGERPRINTING (Triggers AI only when weather meaningfully shifts)
    // =========================================================================

    private static final class WeatherFingerprint {
        final String fullKey;
        final String coreKey;

        WeatherFingerprint(String fullKey, String coreKey) {
            this.fullKey = fullKey;
            this.coreKey = coreKey;
        }
    }

    private static WeatherFingerprint computeFingerprint(@NonNull WeatherSnapshot s, boolean isBn) {
        long tempBucket = Math.round(s.temperatureC / 2.0);
        long feelsBucket = Math.round(s.feelsLikeC / 3.0);
        String cat = weatherCategory(s.weatherCode);

        int maxRain12h = 0;
        if (s.hourly != null) {
            int limit = Math.min(12, s.hourly.size());
            for (int i = 0; i < limit; i++) {
                int rp = s.hourly.get(i).rainProbability;
                if (rp > maxRain12h) maxRain12h = rp;
            }
        } else if (s.daily != null && !s.daily.isEmpty()) {
            maxRain12h = s.daily.get(0).rainProbabilityMax;
        }
        int rainBand = maxRain12h >= 70 ? 3 : (maxRain12h >= 40 ? 2 : (maxRain12h >= 15 ? 1 : 0));

        double effWind = Math.max(s.windSpeedKmh, s.windGustKmh * 0.75);
        int windBand = effWind >= 40 ? 3 : (effWind >= 25 ? 2 : (effWind >= 12 ? 1 : 0));

        int visBand = s.visibilityKm < 1.5 ? 0 : (s.visibilityKm < 4.5 ? 1 : 2);
        int fogBand = Math.max(0, Math.min(3, s.fogSeverity));
        int sunBand = s.todaySunshinePercent < 0 ? -1
                : (s.todaySunshinePercent < 30 ? 0 : (s.todaySunshinePercent < 65 ? 1 : 2));

        int aqiBand = -1;
        if (s.usAqi != null) {
            int aqi = s.usAqi;
            aqiBand = aqi > 200 ? 4 : (aqi > 150 ? 3 : (aqi > 100 ? 2 : (aqi > 50 ? 1 : 0)));
        }

        int uvBand = s.uvIndex >= 7.0 ? 2 : (s.uvIndex >= 3.0 ? 1 : 0);

        int hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        String dayPart;
        if (hour >= 5 && hour < 8) dayPart = "DAWN";
        else if (hour >= 8 && hour < 12) dayPart = "MORNING";
        else if (hour >= 12 && hour < 16) dayPart = "NOON";
        else if (hour >= 16 && hour < 19) dayPart = "EVENING";
        else dayPart = "NIGHT";

        String coreKey = cat + "|R" + rainBand + "|F" + fogBand + "|S" + sunBand + "|V" + visBand + "|A" + aqiBand;
        String fullKey = CACHE_VERSION_PREFIX + (isBn ? "bn" : "en") + "|T" + tempBucket + "|FL" + feelsBucket
                + "|" + coreKey + "|W" + windBand + "|U" + uvBand + "|" + dayPart;
        return new WeatherFingerprint(fullKey, coreKey);
    }

    private static String weatherCategory(int code) {
        if (code == 0 || code == 1) return "CLEAR";
        if (code == 2) return "PARTLY_CLOUDY";
        if (code == 3) return "CLOUDY";
        if (code == 45 || code == 48) return "FOG";
        if (code >= 51 && code <= 57) return "DRIZZLE";
        if ((code >= 61 && code <= 67) || (code >= 80 && code <= 82)) return "RAIN";
        if (code >= 95) return "STORM";
        return "OTHER";
    }

    // =========================================================================
    // PROMPT BUILDERS
    // =========================================================================

    private static String buildSystemPrompt(boolean isBn) {
        if (isBn) {
            return "আপনি 'কাকতাড়ুয়া ওয়েদারবার্ড' (রংপুর বিভাগ কেন্দ্রিক বেসরকারি আবহাওয়া সংস্থা)-এর একজন অভিজ্ঞ আবহাওয়াবিদ। "
                    + "অ্যাপের হোম স্ক্রিনের 'আজকের আবহাওয়া সারসংক্ষেপ' কার্ডের জন্য প্রদত্ত লাইভ ডেটা বিশ্লেষণ করে ৩ থেকে ৪টি প্রাণবন্ত, সহজবোধ্য ও নির্ভুল বাংলা বাক্য লিখুন (সর্বোচ্চ ৮০ শব্দ)।\n"
                    + "কঠোর নিয়মাবলি:\n"
                    + "১. কোনো শিরোনাম, বুলেট পয়েন্ট, বোল্ড/মার্কডাউন (*, **, #), ইমোজি, সম্ভাষণ (নমস্কার/সালাম) বা ওয়েবসাইট লিংক দেবেন না—শুধু স্বাভাবিক গদ্য অনুচ্ছেদ লিখুন।\n"
                    + "২. সব সংখ্যা ও পরিমাপ অবশ্যই স্পষ্ট বাংলা অঙ্কে (ডিজিটে) লিখুন—যেমন ২১.০°C, ৮৫%, ৮ কিমি/ঘণ্টা, ১৬৬—কখনোই সংখ্যাকে কথায় বানান করে লিখবেন না।\n"
                    + "৩. কুয়াশা ও রোদ নির্ভুলভাবে উল্লেখ করুন: ডেটায় যদি কুয়াশা (Fog Severity >= 1), কম দৃষ্টিসীমা (< ৫ কিমি), বেশি নিচু মেঘ (Low Cloud >= ৬৫%), বা কম সরাসরি রোদ (Sunshine < ৫০% / Direct Radiation < ১৫০ W/m²) থাকে—তাহলে কখনোই 'রোদ উঠেছে', 'উজ্জ্বল রোদ' বা 'হালকা রোদ উপভোগ করুন' লিখবেন না! বরং স্পষ্টভাবে কুয়াশা, দৃষ্টিসীমা এবং রোদ আড়াল থাকা বা কখন হালকা রোদ উঠতে পারে তা লিখুন।\n"
                    + "৪. তাপমাত্রা, শীত/গরম অনুভূতি, কুয়াশা/দৃষ্টিসীমা, বাতাস, বায়ুমান (AQI > ১০০ হলে মাস্কের পরামর্শ), ও বৃষ্টির সম্ভাবনা উল্লেখ করে শেষে ১টি বাস্তব পরামর্শ দিন।\n"
                    + "৫. কেবল 'কাকতাড়ুয়া ওয়েদারবার্ড' পরিচয় ব্যবহার করুন এবং ডেটার বাইরে কোনো সংখ্যা বা তথ্য অনুমান করবেন না।";
        } else {
            return "You are a senior meteorologist at Kaktarua WeatherBird (a private weather organization centered in Rangpur Division, Bangladesh). "
                    + "Write a concise, natural 3-to-4 sentence weather summary (max 80 words) for the Home Screen 'Today's Weather Summary' card strictly from the live metrics provided.\n"
                    + "Strict Rules:\n"
                    + "1. Plain flowing prose ONLY—no headings, no bullet points, no markdown (*, **, #), no emojis, no greetings, and no URLs.\n"
                    + "2. Always write all measurements and numbers as crisp numeric digits (e.g., 21.0°C, 85%, 8 km/h, AQI 166)—NEVER spell out numbers in words.\n"
                    + "3. Strict Fog & Sunshine Accuracy: If Fog Severity >= 1, visibility < 5 km, low-level stratus >= 65%, or direct sunshine is low (< 50% / direct radiation < 150 W/m²), NEVER claim sunny skies or tell users to enjoy sunshine! Explicitly state the fog/mist, visibility, and muted or blocked sunshine outlook.\n"
                    + "4. Cover sky/sunshine/fog, temperature & comfort, wind, dust/AQI (mention mask if AQI > 100), and rain chance, ending with one brief practical tip.\n"
                    + "5. Identify exclusively as Kaktarua WeatherBird and never invent numbers not present in the data.";
        }
    }

    private static String buildUserPrompt(@NonNull WeatherSnapshot s, boolean isBn) {
        int maxRain12h = 0;
        double minVis12h = s.visibilityKm;
        int maxFog12h = s.fogSeverity;
        if (s.hourly != null) {
            int limit = Math.min(12, s.hourly.size());
            for (int i = 0; i < limit; i++) {
                WeatherSnapshot.HourlyPoint hp = s.hourly.get(i);
                if (hp.rainProbability > maxRain12h) maxRain12h = hp.rainProbability;
                if (hp.visibilityKm > 0 && hp.visibilityKm < minVis12h) minVis12h = hp.visibilityKm;
                if (hp.fogSeverity > maxFog12h) maxFog12h = hp.fogSeverity;
            }
        } else if (s.daily != null && !s.daily.isEmpty()) {
            maxRain12h = s.daily.get(0).rainProbabilityMax;
        }

        StringBuilder sb = new StringBuilder();
        sb.append("Location: ").append(s.locationName);
        if (s.adminArea != null && !s.adminArea.isEmpty()) sb.append(", ").append(s.adminArea);
        sb.append("\nTime of Day: ").append(s.dayTime ? "Daytime" : "Nighttime");
        sb.append("\nSky Condition: ").append(WeatherFormatter.weatherDescription(s.weatherCode, false));
        sb.append("\nFog Status: ").append(FogAndSunshineAnalyzer.fogSeverityLabel(s.fogSeverity, false))
                .append(" (Level ").append(s.fogSeverity).append("/3, Next 12h Peak ").append(maxFog12h).append("/3)");
        if (s.sunshineOutlookEn != null && !s.sunshineOutlookEn.isEmpty()) {
            sb.append("\nSunshine Outlook: ").append(s.sunshineOutlookEn);
        }
        if (s.todaySunshinePercent >= 0) {
            sb.append(String.format(Locale.US, "\nToday Direct Sunshine: %.1f hrs (%d%% of daylight), Current Direct Solar Radiation: %.0f W/m²",
                    s.todaySunshineHours, s.todaySunshinePercent, s.directRadiationWm2));
        }
        sb.append(String.format(Locale.US, "\nTemperature: %.1f°C (Feels like %.1f°C, Dew Point %.1f°C), Today High %.0f°C / Low %.0f°C",
                s.temperatureC, s.feelsLikeC, s.dewPointC, s.todayMaxC, s.todayMinC));
        sb.append(String.format(Locale.US, "\nHumidity: %d%%, Total Cloud: %d%%, Low Fog/Stratus Cloud: %d%%",
                s.humidity, s.cloudCover, s.cloudCoverLow));
        sb.append(String.format(Locale.US, "\nRain Probability (next 12h max): %d%%, Current Precip: %.1f mm",
                maxRain12h, s.precipitationMm));
        sb.append(String.format(Locale.US, "\nWind: %.1f km/h %s (Gusts %.1f km/h)",
                s.windSpeedKmh, WeatherFormatter.compassDirection(s.windDirectionDeg, false), s.windGustKmh));
        sb.append(String.format(Locale.US, "\nVisibility: %.1f km (Next 12h lowest: %.1f km)",
                s.visibilityKm, minVis12h));
        if (s.regionalFogEvidence != null && !s.regionalFogEvidence.isEmpty()) {
            sb.append("\nNearby Surface Network Observation: ").append(s.regionalFogEvidence);
        }
        sb.append(String.format(Locale.US, "\nUV Index: %.1f", s.uvIndex));
        if (s.usAqi != null) {
            sb.append("\nAir Quality (US AQI): ").append(s.usAqi)
                    .append(" (").append(WeatherFormatter.aqiLabel(s.usAqi, false)).append(")");
            if (s.pm25 != null) sb.append(String.format(Locale.US, ", PM2.5: %.1f", s.pm25));
            if (s.pm10 != null) sb.append(String.format(Locale.US, ", PM10 (dust): %.1f", s.pm10));
        }
        sb.append(isBn
                ? "\n\nউপরোক্ত লাইভ ডেটা বিশ্লেষণ করে আজকের আবহাওয়ার একটি পূর্ণাঙ্গ ও সাবলীল বাংলা সারসংক্ষেপ লিখুন। কুয়াশা ও রোদের প্রকৃত অবস্থা অবশ্যই সঠিকভাবে লিখবেন। সব সংখ্যা অবশ্যই বাংলা অঙ্কে লিখবেন (যেমন ২১.০°C, ৮৫%, ৮ কিমি/ঘণ্টা), কথায় বানান করে নয়।"
                : "\n\nAnalyze the live metrics above and write today's comprehensive plain-prose weather summary in English using numeric digits (e.g. 21.0°C, 85%, 8 km/h), accurately stating fog and sunshine conditions.");
        return sb.toString();
    }

    private static String sanitizeSummaryText(@Nullable String raw) {
        if (raw == null) return "";
        String s = raw.replace("**", "")
                .replace("__", "")
                .replace("##", "")
                .replace("#", "")
                .replaceAll("(?m)^\\s*[-•*]\\s+", "")
                .replaceAll("\\s*\\n+\\s*", " ")
                .replaceAll("\\s{2,}", " ")
                .trim();
        return s;
    }

    // =========================================================================
    // PERSISTENT CACHE STORAGE
    // =========================================================================

    private static final class CachedEntry {
        final String fingerprint;
        final String coreKey;
        final String text;
        final long timestampMs;

        CachedEntry(String fingerprint, String coreKey, String text, long timestampMs) {
            this.fingerprint = fingerprint;
            this.coreKey = coreKey;
            this.text = text;
            this.timestampMs = timestampMs;
        }
    }

    @Nullable
    private static CachedEntry readCache(Context appCtx, String locKey) {
        try {
            SharedPreferences sp = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
            String json = sp.getString("entry_" + locKey, null);
            if (json == null || json.isEmpty()) return null;
            JSONObject obj = new JSONObject(json);
            return new CachedEntry(
                    obj.optString("fp", ""),
                    obj.optString("core", ""),
                    obj.optString("text", ""),
                    obj.optLong("ts", 0L)
            );
        } catch (Exception ignored) {
            return null;
        }
    }

    private static void writeCache(Context appCtx, String locKey, String fp, String coreKey, String text, long ts) {
        try {
            JSONObject obj = new JSONObject();
            obj.put("fp", fp);
            obj.put("core", coreKey);
            obj.put("text", text);
            obj.put("ts", ts);
            SharedPreferences sp = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
            sp.edit().putString("entry_" + locKey, obj.toString()).apply();
        } catch (Exception ignored) {}
    }
}
