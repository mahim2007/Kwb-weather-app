package com.example.data.ai;

import android.content.Context;
import android.graphics.Bitmap;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.example.BuildConfig;
import com.example.data.model.WeatherSnapshot;
import com.example.domain.WeatherFormatter;
import com.google.android.gms.tasks.Tasks;
import com.google.firebase.ai.FirebaseAI;
import com.google.firebase.ai.GenerativeModel;
import com.google.firebase.ai.java.ChatFutures;
import com.google.firebase.ai.java.GenerativeModelFutures;
import com.google.firebase.ai.type.Content;
import com.google.firebase.ai.type.GenerateContentResponse;
import com.google.firebase.ai.type.GenerationConfig;
import com.google.firebase.ai.type.GenerativeBackend;
import com.google.firebase.ai.type.QuotaExceededException;
import com.google.firebase.ai.type.RequestTimeoutException;
import com.google.firebase.ai.type.ServerException;
import com.google.firebase.ai.type.ThinkingConfig;
import com.google.firebase.ai.type.ThinkingLevel;
import com.google.firebase.appcheck.FirebaseAppCheck;

import org.reactivestreams.Publisher;
import org.reactivestreams.Subscriber;
import org.reactivestreams.Subscription;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 100% keyless Gemini AI Agent powered exclusively by Firebase AI Logic + Firebase App Check.
 * Zero Gemini API keys are stored or bundled in the APK.
 * - Primary model: gemini-4-hydrogen with ThinkingLevel.LOW (25s timeout)
 * - Fallback model: gemini-3.5-flash-lite with ThinkingLevel.MINIMAL (35s timeout)
 * - Protected by AiQuotaManager (daily per-device credit limit + 4s cooldown + automatic refund on failure).
 */
public final class KaktaruaAiClient {

    private static final String TAG = "KaktaruaAiClient";
    private static final String PRIMARY_MODEL = "gemini-4-hydrogen";
    private static final String FALLBACK_MODEL = "gemini-3.5-flash-lite";
    private static final long PRIMARY_TIMEOUT_MS = 45_000L;
    private static final long FALLBACK_TIMEOUT_MS = 55_000L;
    private static final int MAX_IMAGE_DIM_PX = 768;
    private static final int MAX_HISTORY_TURNS = 6;

    public interface StreamCallback {
        default void onUploadProgress(int percent) {}
        default void onUploadComplete() {}
        void onChunk(String partialFullText);
        void onComplete(String fullText);
        void onError(String userMessage);
    }

    public static class ChatTurn {
        public final String role; // "user" or "model"
        public final String text;
        @Nullable public final Bitmap image;

        public ChatTurn(String role, String text, @Nullable Bitmap image) {
            this.role = role;
            this.text = text != null ? text : "";
            this.image = image;
        }
    }

    private static final ExecutorService WORKER = Executors.newCachedThreadPool();
    private static final ScheduledExecutorService TIMER = Executors.newScheduledThreadPool(2);
    private static volatile Handler mainHandler;

    private static void postMain(@NonNull Runnable r) {
        Handler h = mainHandler;
        if (h == null) {
            h = new Handler(Looper.getMainLooper());
            mainHandler = h;
        }
        h.post(r);
    }

    private KaktaruaAiClient() {}

    // =========================================================================
    // PUBLIC API (QUOTA-PROTECTED & 100% KEYLESS FIREBASE AI LOGIC)
    // =========================================================================

    /**
     * Multi-turn streaming chat grounded in live Open-Meteo weather snapshot.
     * Supports optional Sky Scan image in the latest or prior user turns.
     */
    public static void streamChat(@NonNull Context context,
                                  @NonNull List<ChatTurn> priorTurns,
                                  @NonNull String userMessage,
                                  @Nullable Bitmap userImage,
                                  @Nullable WeatherSnapshot primarySnapshot,
                                  @Nullable WeatherSnapshot extraMentionedSnapshot,
                                  boolean isBn,
                                  @NonNull StreamCallback callback) {
        Context appCtx = context.getApplicationContext();
        AiQuotaManager.tryAcquireRequestAsync(appCtx, isBn, gate -> {
            if (!gate.allowed) {
                String err = gate.message != null ? gate.message : (isBn ? "দৈনিক AI লিমিট শেষ হয়েছে।" : "Daily AI limit reached.");
                postMain(() -> callback.onError(err));
                return;
            }

            WORKER.execute(() -> {
                String systemPrompt = buildChatSystemPrompt(primarySnapshot, extraMentionedSnapshot, isBn);
                String cleanedMessage = AiQuotaManager.sanitizePrompt(userMessage);
                String promptText = cleanedMessage.isEmpty()
                        ? (isBn ? "আকাশের এই ছবিটি বিশ্লেষণ করুন।" : "Please analyze this sky photo.")
                        : cleanedMessage;

                // Use low-latency multimodal model directly so photo & text chats begin streaming
                // within a few seconds after upload without 20-35s hidden thinking delays.
                boolean preferFast = true;
                if (CloudflareProxyAiClient.isConfigured()) {
                    CloudflareProxyAiClient.streamRequest(
                            appCtx, systemPrompt, priorTurns, promptText, userImage,
                            preferFast, true, isBn, callback);
                    return;
                }

                List<Content> history = new ArrayList<>();
                int startIdx = Math.max(0, priorTurns.size() - MAX_HISTORY_TURNS);
                for (int i = startIdx; i < priorTurns.size(); i++) {
                    ChatTurn t = priorTurns.get(i);
                    if (t.text.trim().isEmpty()) continue;
                    Content.Builder b = new Content.Builder().setRole(t.role);
                    b.addText(t.text);
                    history.add(b.build());
                }

                Content.Builder latest = new Content.Builder().setRole("user");
                latest.addText(promptText);
                if (userImage != null) {
                    latest.addImage(prepareBitmap(userImage));
                }
                Content latestContent = latest.build();

                executeStreamingWithFailover(appCtx, systemPrompt, history, latestContent, preferFast, isBn, callback);
            });
        });
    }

    /**
     * Multimodal Weather Image Analysis (used for BAF Live Radar #6 and Sky Scan).
     */
    public static void analyzeWeatherImage(@NonNull Context context,
                                           @NonNull Bitmap image,
                                           @NonNull String systemPrompt,
                                           @NonNull String userPrompt,
                                           boolean isBn,
                                           @NonNull StreamCallback callback) {
        Context appCtx = context.getApplicationContext();
        AiQuotaManager.tryAcquireRequestAsync(appCtx, isBn, gate -> {
            if (!gate.allowed) {
                String err = gate.message != null ? gate.message : (isBn ? "দৈনিক AI লিমিট শেষ হয়েছে।" : "Daily AI limit reached.");
                postMain(() -> callback.onError(err));
                return;
            }

            WORKER.execute(() -> {
                if (CloudflareProxyAiClient.isConfigured()) {
                    CloudflareProxyAiClient.streamRequest(
                            appCtx, systemPrompt, Collections.emptyList(), userPrompt, image,
                            false, true, isBn, callback);
                    return;
                }
                Bitmap prepared = prepareBitmap(image);
                Content content = new Content.Builder()
                        .setRole("user")
                        .addImage(prepared)
                        .addText(userPrompt)
                        .build();
                executeStreamingWithFailover(appCtx, systemPrompt, Collections.emptyList(), content, false, isBn, callback);
            });
        });
    }

    /**
     * Single-turn grounded text generation (used for Crop AI Advisor & Card AI Summary).
     */
    public static void generateGroundedStream(@NonNull Context context,
                                              @NonNull String systemPrompt,
                                              @NonNull String userPrompt,
                                              boolean isBn,
                                              @NonNull StreamCallback callback) {
        Context appCtx = context.getApplicationContext();
        AiQuotaManager.tryAcquireRequestAsync(appCtx, isBn, gate -> {
            if (!gate.allowed) {
                String err = gate.message != null ? gate.message : (isBn ? "দৈনিক AI লিমিট শেষ হয়েছে।" : "Daily AI limit reached.");
                postMain(() -> callback.onError(err));
                return;
            }

            WORKER.execute(() -> {
                if (CloudflareProxyAiClient.isConfigured()) {
                    CloudflareProxyAiClient.streamRequest(
                            appCtx, systemPrompt, Collections.emptyList(), userPrompt, null,
                            true, true, isBn, callback);
                    return;
                }
                Content content = new Content.Builder()
                        .setRole("user")
                        .addText(userPrompt)
                        .build();
                executeStreamingWithFailover(appCtx, systemPrompt, Collections.emptyList(), content, true, isBn, callback);
            });
        });
    }

    /**
     * Auto-loaded Home Screen "Today's Weather Summary" AI generator.
     * Protected by AiWeatherSummaryManager weather-fingerprint caching & cooldowns so it only
     * runs when weather actually changes, without consuming the user's 20/day chat quota.
     */
    public static void generateWeatherSummaryAuto(@NonNull Context context,
                                                  @NonNull String systemPrompt,
                                                  @NonNull String userPrompt,
                                                  boolean isBn,
                                                  @NonNull StreamCallback callback) {
        Context appCtx = context.getApplicationContext();
        WORKER.execute(() -> {
            if (CloudflareProxyAiClient.isConfigured()) {
                CloudflareProxyAiClient.streamRequest(
                        appCtx, systemPrompt, Collections.emptyList(), userPrompt, null,
                        true, false, isBn, callback);
                return;
            }
            AppCheckHelper.ensureInitialized(appCtx);
            Content content = new Content.Builder()
                    .setRole("user")
                    .addText(userPrompt)
                    .build();
            executeStreamingWithoutQuota(appCtx, systemPrompt, content, isBn, callback);
        });
    }

    private static void executeStreamingWithoutQuota(@NonNull Context appCtx,
                                                     String systemPrompt,
                                                     Content latestContent,
                                                     boolean isBn,
                                                     StreamCallback callback) {
        runModelStream(appCtx, false, systemPrompt, Collections.emptyList(), latestContent, isBn, new StreamAttemptListener() {
            @Override
            public void onChunk(String accumulated) {
                postMain(() -> callback.onChunk(accumulated));
            }

            @Override
            public void onSuccess(String fullText) {
                postMain(() -> callback.onComplete(fullText));
            }

            @Override
            public void onFailure(Throwable err, boolean hadAnyChunk) {
                Log.w(TAG, "Auto weather summary AI failed", err);
                postMain(() -> callback.onError(formatReadableError(err, isBn, null)));
            }
        });
    }

    // =========================================================================
    // FAILOVER STREAMING ENGINE (25s Primary -> 35s Fallback on transient error)
    // =========================================================================

    private static void executeStreamingWithFailover(@NonNull Context appCtx,
                                                     String systemPrompt,
                                                     List<Content> history,
                                                     Content latestContent,
                                                     boolean preferFastModel,
                                                     boolean isBn,
                                                     StreamCallback callback) {
        executeStreamingWithFailover(appCtx, systemPrompt, history, latestContent, preferFastModel, isBn, callback, true);
    }

    private static void executeStreamingWithFailover(@NonNull Context appCtx,
                                                     String systemPrompt,
                                                     List<Content> history,
                                                     Content latestContent,
                                                     boolean preferFastModel,
                                                     boolean isBn,
                                                     StreamCallback callback,
                                                     boolean allowAppCheckRefreshRetry) {
        AppCheckHelper.ensureInitialized(appCtx);
        boolean firstUseFlagship = !preferFastModel;
        boolean secondUseFlagship = preferFastModel;
        runModelStream(appCtx, firstUseFlagship, systemPrompt, history, latestContent, isBn, new StreamAttemptListener() {
            @Override
            public void onChunk(String accumulated) {
                postMain(() -> callback.onChunk(accumulated));
            }

            @Override
            public void onSuccess(String fullText) {
                postMain(() -> callback.onComplete(fullText));
            }

            @Override
            public void onFailure(Throwable err, boolean hadAnyChunk) {
                Log.e(TAG, "First model attempt failed", err);
                if (!hadAnyChunk && allowAppCheckRefreshRetry && isAppCheckError(err)) {
                    WORKER.execute(() -> {
                        String diagError = tryForceRefreshAppCheckToken();
                        if (diagError == null) {
                            Log.i(TAG, "Forced App Check token refresh succeeded; retrying AI request.");
                            executeStreamingWithFailover(appCtx, systemPrompt, history, latestContent, preferFastModel, isBn, callback, false);
                        } else {
                            AiQuotaManager.refundCredit(appCtx);
                            String msg = formatReadableError(err, isBn, diagError);
                            postMain(() -> callback.onError(msg));
                        }
                    });
                    return;
                }
                if (!hadAnyChunk && isTransientFailure(err)) {
                    runModelStream(appCtx, secondUseFlagship, systemPrompt, history, latestContent, isBn, new StreamAttemptListener() {
                        @Override
                        public void onChunk(String accumulated) {
                            postMain(() -> callback.onChunk(accumulated));
                        }

                        @Override
                        public void onSuccess(String fullText) {
                            postMain(() -> callback.onComplete(fullText));
                        }

                        @Override
                        public void onFailure(Throwable fallbackErr, boolean fallbackHadChunk) {
                            Log.e(TAG, "Fallback model attempt failed", fallbackErr);
                            if (!fallbackHadChunk) {
                                AiQuotaManager.refundCredit(appCtx);
                            }
                            String msg = formatReadableError(fallbackErr, isBn, null);
                            postMain(() -> callback.onError(msg));
                        }
                    });
                } else {
                    if (!hadAnyChunk) {
                        AiQuotaManager.refundCredit(appCtx);
                    }
                    String msg = formatReadableError(err, isBn, null);
                    postMain(() -> callback.onError(msg));
                }
            }
        });
    }

    private static final long APP_CHECK_FORCE_REFRESH_COOLDOWN_MS = 90_000L;
    private static final AtomicLong lastAppCheckForceRefreshMs = new AtomicLong(0L);

    @Nullable
    private static String tryForceRefreshAppCheckToken() {
        try {
            // First try cached token (forceRefresh = false) to avoid triggering unnecessary
            // reCAPTCHA Enterprise attestation calls that cause "Too many attempts."
            Tasks.await(FirebaseAppCheck.getInstance().getAppCheckToken(false), 8, TimeUnit.SECONDS);
            return null;
        } catch (Exception cachedErr) {
            long now = System.currentTimeMillis();
            long prev = lastAppCheckForceRefreshMs.get();
            if ((now - prev) < APP_CHECK_FORCE_REFRESH_COOLDOWN_MS) {
                Throwable cause = cachedErr.getCause() != null ? cachedErr.getCause() : cachedErr;
                String detail = cause.getMessage() != null ? cause.getMessage() : cause.getClass().getSimpleName();
                Log.w(TAG, "Skipping forced App Check refresh during cooldown (" + AppCheckHelper.getActiveProviderName() + "): " + detail);
                return detail;
            }
            if (!lastAppCheckForceRefreshMs.compareAndSet(prev, now)) {
                Throwable cause = cachedErr.getCause() != null ? cachedErr.getCause() : cachedErr;
                return cause.getMessage() != null ? cause.getMessage() : cause.getClass().getSimpleName();
            }
            try {
                Tasks.await(FirebaseAppCheck.getInstance().getAppCheckToken(true), 10, TimeUnit.SECONDS);
                return null;
            } catch (Exception e) {
                Throwable cause = e.getCause() != null ? e.getCause() : e;
                String detail = cause.getMessage() != null ? cause.getMessage() : cause.getClass().getSimpleName();
                Log.e(TAG, "Forced App Check token refresh failed (" + AppCheckHelper.getActiveProviderName() + "): " + detail, cause);
                return detail;
            }
        }
    }

    private static boolean isAppCheckError(@Nullable Throwable err) {
        if (err == null) return false;
        String msg = err.getMessage() != null ? err.getMessage().toLowerCase(Locale.ROOT) : "";
        return msg.contains("app check") || msg.contains("attestation") || msg.contains("recaptcha");
    }

    private interface StreamAttemptListener {
        void onChunk(String accumulated);
        void onSuccess(String fullText);
        void onFailure(Throwable err, boolean hadAnyChunk);
    }

    private static void runModelStream(@NonNull Context appCtx,
                                       boolean usePrimary,
                                       String systemPrompt,
                                       List<Content> history,
                                       Content latestContent,
                                       boolean isBn,
                                       StreamAttemptListener listener) {
        try {
            AppCheckHelper.ensureInitialized(appCtx);
            GenerativeModelFutures gm = createModelFutures(usePrimary, systemPrompt);
            Publisher<GenerateContentResponse> publisher;
            if (history != null && !history.isEmpty()) {
                ChatFutures chat = gm.startChat(history);
                publisher = chat.sendMessageStream(latestContent);
            } else {
                publisher = gm.generateContentStream(latestContent);
            }

            long timeoutMs = usePrimary ? PRIMARY_TIMEOUT_MS : FALLBACK_TIMEOUT_MS;
            AtomicBoolean settled = new AtomicBoolean(false);
            AtomicBoolean hasChunk = new AtomicBoolean(false);
            AtomicLong lastActivity = new AtomicLong(System.currentTimeMillis());
            AtomicReference<Subscription> subRef = new AtomicReference<>();
            StringBuilder buffer = new StringBuilder();

            ScheduledFuture<?> watchdog = TIMER.scheduleAtFixedRate(() -> {
                if (settled.get()) return;
                long idle = System.currentTimeMillis() - lastActivity.get();
                if (idle >= timeoutMs && settled.compareAndSet(false, true)) {
                    Subscription s = subRef.get();
                    if (s != null) {
                        try { s.cancel(); } catch (Exception ignored) {}
                    }
                    listener.onFailure(new TimeoutException("Model stream timed out after " + timeoutMs + "ms"),
                            hasChunk.get());
                }
            }, 1000L, 1000L, TimeUnit.MILLISECONDS);

            publisher.subscribe(new Subscriber<GenerateContentResponse>() {
                @Override
                public void onSubscribe(Subscription s) {
                    subRef.set(s);
                    if (settled.get()) {
                        s.cancel();
                    } else {
                        s.request(Long.MAX_VALUE);
                    }
                }

                @Override
                public void onNext(GenerateContentResponse response) {
                    if (settled.get()) return;
                    lastActivity.set(System.currentTimeMillis());
                    String chunk = response != null ? response.getText() : null;
                    if (chunk != null && !chunk.isEmpty()) {
                        hasChunk.set(true);
                        buffer.append(chunk);
                        listener.onChunk(buffer.toString());
                    }
                }

                @Override
                public void onError(Throwable t) {
                    watchdog.cancel(false);
                    if (settled.compareAndSet(false, true)) {
                        listener.onFailure(t, hasChunk.get());
                    }
                }

                @Override
                public void onComplete() {
                    watchdog.cancel(false);
                    if (settled.compareAndSet(false, true)) {
                        String finalResult = buffer.toString().trim();
                        if (finalResult.isEmpty()) {
                            listener.onFailure(
                                    new IllegalStateException(isBn ? "AI থেকে কোনো উত্তর পাওয়া যায়নি।" : "Empty response from AI."),
                                    false);
                        } else {
                            listener.onSuccess(finalResult);
                        }
                    }
                }
            });
        } catch (Throwable initErr) {
            listener.onFailure(initErr, false);
        }
    }

    private static GenerativeModelFutures createModelFutures(boolean usePrimary, String systemPrompt) {
        String modelName = usePrimary ? PRIMARY_MODEL : FALLBACK_MODEL;

        // gemini-4-hydrogen requires ThinkingLevel.LOW (MINIMAL throws HTTP 400);
        // gemini-3.5-flash-lite uses ThinkingLevel.MINIMAL for ultra-low latency.
        ThinkingConfig thinkingConfig = new ThinkingConfig.Builder()
                .setThinkingLevel(usePrimary ? ThinkingLevel.LOW : ThinkingLevel.MINIMAL)
                .build();

        GenerationConfig generationConfig = new GenerationConfig.Builder()
                .setThinkingConfig(thinkingConfig)
                .setTemperature(0.25f)
                .setMaxOutputTokens(usePrimary ? 3072 : 2048)
                .build();

        Content sysInstruction = new Content.Builder()
                .addText(systemPrompt)
                .build();

        GenerativeModel model = FirebaseAI.getInstance(GenerativeBackend.googleAI())
                .generativeModel(
                        modelName,
                        generationConfig,
                        Collections.emptyList(),
                        Collections.emptyList(),
                        null,
                        sysInstruction
                );

        return GenerativeModelFutures.from(model);
    }

    // =========================================================================
    // GROUNDING & CONTEXT BUILDERS
    // =========================================================================

    public static String formatSnapshotContext(@Nullable WeatherSnapshot s, String label) {
        if (s == null) return label + ": not loaded.";
        StringBuilder sb = new StringBuilder(720);
        String cleanLoc = com.example.util.BangladeshDistrictNormalizer.formatDisplayLocation(
                s.locationName, s.adminArea, s.country, s.latitude, s.longitude, false);
        if (cleanLoc.isEmpty()) {
            cleanLoc = s.adminArea != null && !s.adminArea.trim().isEmpty() ? s.adminArea.trim() : "Bangladesh";
        }
        sb.append(label).append(": ").append(cleanLoc);
        sb.append("\nNow: ").append(String.format(Locale.US, "%.1f°C (feels %.1f°C, DewPt %.1f°C), ",
                        s.temperatureC, s.feelsLikeC, s.dewPointC))
                .append(WeatherFormatter.weatherDescription(s.weatherCode, false))
                .append(String.format(Locale.US, ", Hi/Lo %.1f/%.1f°C, Hum %d%%, Wind %.0f(gust %.0f)km/h, %dhPa, Cloud %d%% (LowCloud %d%%), Vis %.1fkm, UV %.1f",
                        s.todayMaxC, s.todayMinC, s.humidity, s.windSpeedKmh, s.windGustKmh,
                        Math.round(s.pressureHpa), s.cloudCover, s.cloudCoverLow, s.visibilityKm, s.uvIndex));
        if (s.usAqi != null) sb.append(", AQI ").append(s.usAqi);
        if (s.sunrise != null && !s.sunrise.isEmpty()) sb.append(", Sun ").append(s.sunrise).append("-").append(s.sunset);

        sb.append("\nFogAndSun: FogStatus=")
                .append(com.example.domain.FogAndSunshineAnalyzer.fogSeverityLabel(s.fogSeverity, false));
        if (s.fogClearHour >= 6 && s.fogClearHour <= 23) {
            sb.append(" (may ease ~").append(s.fogClearHour).append(":00)");
        } else if (s.fogClearHour >= 24) {
            sb.append(" (persists late/all-day)");
        }
        if (s.dayTime || s.shortwaveRadiationWm2 > 0.0) {
            sb.append(String.format(Locale.US, ", DirectSun=%.0fW/m2 (Shortwave=%.0fW/m2)",
                    s.directRadiationWm2, s.shortwaveRadiationWm2));
        }
        if (s.todaySunshinePercent >= 0) {
            sb.append(String.format(Locale.US, ", SunshineToday=%.1fh (%d%% of daylight)",
                    s.todaySunshineHours, s.todaySunshinePercent));
        }
        if (s.sunshineOutlookEn != null && !s.sunshineOutlookEn.isEmpty()) {
            sb.append(", SunOutlook=").append(s.sunshineOutlookEn);
        }

        if (s.hasRecordedStationData) {
            sb.append("\nStation(").append(s.recordedStationNameEn != null ? s.recordedStationNameEn : "Nearest").append("):");
            if (s.recordedLatestTempC != null) sb.append(String.format(Locale.US, " %.1f°C", s.recordedLatestTempC));
            if (s.recordedMaxTempC != null) sb.append(String.format(Locale.US, " Max %.1f°C", s.recordedMaxTempC));
            if (s.recordedMinTempC != null) sb.append(String.format(Locale.US, " Min %.1f°C", s.recordedMinTempC));
            if (s.recordedRainfall24hMm != null) sb.append(String.format(Locale.US, " Rain %.1fmm", s.recordedRainfall24hMm));
            if (s.recordedVisibilityKm != null) sb.append(String.format(Locale.US, " Vis %.1fkm", s.recordedVisibilityKm));
            if (s.recordedCloudCoverPct != null) sb.append(" Cloud ").append(s.recordedCloudCoverPct).append("%");
            if (s.recordedWeatherCode != null) {
                sb.append(" Sky=").append(WeatherFormatter.weatherDescription(s.recordedWeatherCode, false));
            }
        }
        if (s.regionalFogEvidence != null && !s.regionalFogEvidence.isEmpty()) {
            sb.append("\nRegionalGroundObs: ").append(s.regionalFogEvidence);
        }

        if (s.hourly != null && !s.hourly.isEmpty()) {
            sb.append("\nNext18h:");
            int hLimit = Math.min(18, s.hourly.size());
            for (int i = 0; i < hLimit; i += 3) {
                WeatherSnapshot.HourlyPoint hp = s.hourly.get(i);
                String t = hp.isoTime != null && hp.isoTime.length() >= 16 ? hp.isoTime.substring(11, 16) : hp.isoTime;
                sb.append(String.format(Locale.US, " %s:%.0f°/R%d%%", t, hp.temperatureC, hp.rainProbability));
                if (hp.precipitationMm >= 0.2) sb.append(String.format(Locale.US, "/%.1fmm", hp.precipitationMm));
                if (hp.fogSeverity >= com.example.domain.FogAndSunshineAnalyzer.FOG_DENSE) {
                    sb.append("/DENSE_FOG");
                } else if (hp.fogSeverity == com.example.domain.FogAndSunshineAnalyzer.FOG_MODERATE) {
                    sb.append("/FOG");
                }
                if (hp.visibilityKm > 0.0 && hp.visibilityKm <= 4.0) {
                    sb.append(String.format(Locale.US, "/Vis%.1fkm", hp.visibilityKm));
                }
            }
        }
        if (s.daily != null && !s.daily.isEmpty()) {
            sb.append("\nNext5d:");
            int dLimit = Math.min(5, s.daily.size());
            for (int i = 0; i < dLimit; i++) {
                WeatherSnapshot.DailyPoint dp = s.daily.get(i);
                String dShort = dp.isoDate != null && dp.isoDate.length() >= 10 ? dp.isoDate.substring(5, 10) : dp.isoDate;
                sb.append(String.format(Locale.US, " %s:%.0f-%.0f°/R%d%%", dShort, dp.minTempC, dp.maxTempC, dp.rainProbabilityMax));
                if (dp.fogSeverity >= com.example.domain.FogAndSunshineAnalyzer.FOG_MODERATE) {
                    sb.append("/FOG");
                }
                if (dp.sunshinePercent >= 0) {
                    sb.append("/Sun").append(dp.sunshinePercent).append("%");
                }
            }
        }
        return sb.toString();
    }

    private static String buildChatSystemPrompt(@Nullable WeatherSnapshot primary,
                                                @Nullable WeatherSnapshot extra,
                                                boolean isBn) {
        StringBuilder sb = new StringBuilder(1850);
        sb.append("You are Kaktarua (কাকতাড়ুয়া), the fast, accurate, friendly weather assistant of the Kaktarua WeatherBird app.\n");
        sb.append("RULES:\n");
        sb.append("- SALAAM: If user says Salaam (আসসালামু আলাইকুম/সালাম/Assalamu Alaikum/Salam), ALWAYS reply \"ওয়ালাইকুমুস সালাম!\" (or \"Wa Alaikum Assalam!\")—NEVER say আসসালামু আলাইকুম back, NEVER truncate Salaam to আসসালামু, NEVER say নমস্কার.\n");
        sb.append("- SMALL TALK: Pure greeting -> 1-2 short warm sentences without dumping weather. \"কেমন আছেন?\" -> \"আলহামদুলিল্লাহ, ভালো আছি! আপনি কেমন আছেন? আজকের আবহাওয়া নিয়ে কীভাবে সাহায্য করতে পারি?\". \"ধন্যবাদ\" -> warm welcome. \"জাযাকাল্লাহ\" -> \"ওয়া ইয়্যাকুম!\". Skip repeating greetings in follow-ups.\n");
        sb.append("- BRAND & IDENTITY: Always introduce yourself simply and naturally ONLY as \"কাকতাড়ুয়া\" (in Bengali) or \"Kaktarua\" (in English). Only say the full name \"কাকতাড়ুয়া ওয়েদারবার্ড\" (or \"Kaktarua WeatherBird\") if the user explicitly asks for your full name or app name. NEVER repeat your name twice or put it in parentheses such as \"কাকতাড়ুয়া (কাকতাড়ুয়া ওয়েদারবার্ড)\" or \"Kaktarua (Kaktarua WeatherBird)\". Only if user asks for links, share App Download: https://kwb.pro.bd and Website: https://kaktarua.org. NEVER name Open-Meteo, OGIMET, NOAA, ECMWF, GFS, SYNOP, or METAR (if asked data source, say \"কাকতাড়ুয়া ওয়েদারবার্ড আবহাওয়া নেটওয়ার্ক\").\n");
        sb.append("- FOG & SUNSHINE ACCURACY (CRITICAL): Always inspect FogStatus, Vis, LowCloud, DirectSun, SunshineToday, SunOutlook, and RegionalGroundObs in LIVE DATA. NEVER claim sunshine (e.g., \"রোদ উঠেছে\", \"হালকা রোদ উপভোগ করুন\", \"পরিষ্কার রোদেলা\") if FogStatus != NONE, Vis < 5km, LowCloud >= 65%, DirectSun < 150W/m2, or SunshineToday < 50%. When fog/mist/low-stratus is present—or whenever asked about fog, visibility, sunshine, or today's weather—honestly explain the fog density, visibility, and whether/when sun breaks are actually likely.\n");
        sb.append("- PHOTO GROUND-TRUTH (CRITICAL): When the user attaches a photo (outdoor fog, sky, clouds, rain, radar/satellite), ALWAYS examine what is ACTUALLY visible in the photo FIRST and treat it as authoritative real-world ground-truth. If the photo shows dense fog, thick haze, overcast sky, or no sunlight while model metrics look clearer, immediately acknowledge and confirm what is in the user's photo (NEVER contradict the user's photo or claim sunny sky!), briefly note that shallow ground-level winter fog can stay trapped under a clear upper sky, and provide practical visibility, travel, clothing, and air-quality advice.\n");
        sb.append("- WEATHER STYLE: Reply concisely and completely in ").append(isBn ? "Bengali (unless user writes English)" : "English (unless user writes Bengali)")
                .append(". Ground EVERY number strictly in LIVE DATA below (never fabricate). Use 2-4 crisp bullets or 2-3 short sentences with practical advice (umbrella, clothing, fog driving safety, farming) and **bold** highlights; no markdown tables. Always finish every sentence cleanly and close all parentheses before ending your reply.\n\n");
        sb.append("LIVE DATA:\n");
        sb.append(formatSnapshotContext(primary, "Active")).append("\n");
        if (extra != null) {
            sb.append(formatSnapshotContext(extra, "Requested")).append("\n");
        }
        return sb.toString();
    }

    static Bitmap prepareBitmap(Bitmap src) {
        return prepareBitmap(src, MAX_IMAGE_DIM_PX);
    }

    static Bitmap prepareBitmap(Bitmap src, int maxDimPx) {
        int w = src.getWidth();
        int h = src.getHeight();
        if (w <= 0 || h <= 0 || maxDimPx <= 0) return src;
        float scale = Math.min(1f, (float) maxDimPx / Math.max(w, h));
        int tw = Math.max(1, Math.round(w * scale));
        int th = Math.max(1, Math.round(h * scale));
        if (scale < 0.99f) {
            return Bitmap.createScaledBitmap(src, tw, th, true);
        }
        return src;
    }

    private static boolean isTransientFailure(Throwable err) {
        if (err == null) return false;
        if (err instanceof RequestTimeoutException
                || err instanceof TimeoutException
                || err instanceof QuotaExceededException) {
            return true;
        }
        String msg = err.getMessage() != null ? err.getMessage().toLowerCase(Locale.ROOT) : "";
        if (msg.contains("400") || msg.contains("401") || msg.contains("403")
                || msg.contains("app check") || msg.contains("attestation")
                || msg.contains("permission") || msg.contains("invalid argument")) {
            return false;
        }
        if (err instanceof ServerException) {
            return msg.contains("429") || msg.contains("503") || msg.contains("504")
                    || msg.contains("unavailable") || msg.contains("overloaded")
                    || msg.contains("high demand") || msg.contains("resource exhausted")
                    || msg.contains("quota") || msg.contains("rate limit")
                    || msg.contains("deadline exceeded") || msg.isEmpty();
        }
        return msg.contains("429") || msg.contains("503") || msg.contains("504")
                || msg.contains("timeout") || msg.contains("timed out")
                || msg.contains("unavailable") || msg.contains("overloaded");
    }

    private static String formatReadableError(Throwable err, boolean isBn, @Nullable String appCheckDiag) {
        String raw = err != null && err.getMessage() != null ? err.getMessage() : "Unknown error";
        String lower = raw.toLowerCase(Locale.ROOT);
        if (lower.contains("app check") || lower.contains("403") || lower.contains("attestation") || lower.contains("recaptcha")) {
            String detailSource = (appCheckDiag != null && !appCheckDiag.trim().isEmpty()) ? appCheckDiag.trim() : raw;
            String shortDetail = detailSource.length() > 160 ? detailSource.substring(0, 160) + "..." : detailSource;
            return (isBn
                    ? "Firebase App Check যাচাইকরণ ব্যর্থ হয়েছে। ইন্টারনেট সংযোগ ও ফোনের সময় (Automatic Date & Time) পরীক্ষা করে আবার চেষ্টা করুন।"
                    : "Firebase App Check verification failed. Please check your internet connection and automatic device time, then try again.")
                    + "\n[" + AppCheckHelper.getActiveProviderName() + "] " + shortDetail;
        }
        if (err instanceof TimeoutException || err instanceof RequestTimeoutException || lower.contains("timed out")) {
            return isBn
                    ? "AI সার্ভার থেকে উত্তর আসতে সময় বেশি লাগছে। অনুগ্রহ করে আবার চেষ্টা করুন।"
                    : "AI response timed out. Please try again.";
        }
        if (err instanceof QuotaExceededException || lower.contains("429") || lower.contains("quota")) {
            return isBn
                    ? "এই মুহূর্তে অনেক বেশি অনুরোধ চলছে। কয়েক সেকেন্ড পর আবার চেষ্টা করুন।"
                    : "AI service is busy right now. Please try again in a few seconds.";
        }
        return (isBn ? "AI সংযোগ সমস্যা: " : "AI request failed: ") + raw;
    }
}
