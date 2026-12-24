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
public final class MeghdootAiClient {

    private static final String TAG = "MeghdootAiClient";
    private static final String PRIMARY_MODEL = "gemini-4-hydrogen";
    private static final String FALLBACK_MODEL = "gemini-3.5-flash-lite";
    private static final long PRIMARY_TIMEOUT_MS = 25_000L;
    private static final long FALLBACK_TIMEOUT_MS = 35_000L;
    private static final int MAX_IMAGE_DIM_PX = 768;
    private static final int MAX_HISTORY_TURNS = 8;

    public interface StreamCallback {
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
    private static final Handler MAIN_HANDLER = new Handler(Looper.getMainLooper());

    private MeghdootAiClient() {}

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
                MAIN_HANDLER.post(() -> callback.onError(err));
                return;
            }

            WORKER.execute(() -> {
                String systemPrompt = buildChatSystemPrompt(primarySnapshot, extraMentionedSnapshot, isBn);
                String cleanedMessage = AiQuotaManager.sanitizePrompt(userMessage);
                String promptText = cleanedMessage.isEmpty()
                        ? (isBn ? "আকাশের এই ছবিটি বিশ্লেষণ করুন।" : "Please analyze this sky photo.")
                        : cleanedMessage;

                if (CloudflareProxyAiClient.isConfigured()) {
                    CloudflareProxyAiClient.streamRequest(
                            appCtx, systemPrompt, priorTurns, promptText, userImage,
                            false, true, isBn, callback);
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

                executeStreamingWithFailover(appCtx, systemPrompt, history, latestContent, isBn, callback);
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
                MAIN_HANDLER.post(() -> callback.onError(err));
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
                executeStreamingWithFailover(appCtx, systemPrompt, Collections.emptyList(), content, isBn, callback);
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
                MAIN_HANDLER.post(() -> callback.onError(err));
                return;
            }

            WORKER.execute(() -> {
                if (CloudflareProxyAiClient.isConfigured()) {
                    CloudflareProxyAiClient.streamRequest(
                            appCtx, systemPrompt, Collections.emptyList(), userPrompt, null,
                            false, true, isBn, callback);
                    return;
                }
                Content content = new Content.Builder()
                        .setRole("user")
                        .addText(userPrompt)
                        .build();
                executeStreamingWithFailover(appCtx, systemPrompt, Collections.emptyList(), content, isBn, callback);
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
                MAIN_HANDLER.post(() -> callback.onChunk(accumulated));
            }

            @Override
            public void onSuccess(String fullText) {
                MAIN_HANDLER.post(() -> callback.onComplete(fullText));
            }

            @Override
            public void onFailure(Throwable err, boolean hadAnyChunk) {
                Log.w(TAG, "Auto weather summary AI failed", err);
                MAIN_HANDLER.post(() -> callback.onError(formatReadableError(err, isBn, null)));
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
                                                     boolean isBn,
                                                     StreamCallback callback) {
        executeStreamingWithFailover(appCtx, systemPrompt, history, latestContent, isBn, callback, true);
    }

    private static void executeStreamingWithFailover(@NonNull Context appCtx,
                                                     String systemPrompt,
                                                     List<Content> history,
                                                     Content latestContent,
                                                     boolean isBn,
                                                     StreamCallback callback,
                                                     boolean allowAppCheckRefreshRetry) {
        AppCheckHelper.ensureInitialized(appCtx);
        runModelStream(appCtx, true, systemPrompt, history, latestContent, isBn, new StreamAttemptListener() {
            @Override
            public void onChunk(String accumulated) {
                MAIN_HANDLER.post(() -> callback.onChunk(accumulated));
            }

            @Override
            public void onSuccess(String fullText) {
                MAIN_HANDLER.post(() -> callback.onComplete(fullText));
            }

            @Override
            public void onFailure(Throwable err, boolean hadAnyChunk) {
                Log.e(TAG, "Primary model attempt failed", err);
                if (!hadAnyChunk && allowAppCheckRefreshRetry && isAppCheckError(err)) {
                    WORKER.execute(() -> {
                        String diagError = tryForceRefreshAppCheckToken();
                        if (diagError == null) {
                            Log.i(TAG, "Forced App Check token refresh succeeded; retrying AI request.");
                            executeStreamingWithFailover(appCtx, systemPrompt, history, latestContent, isBn, callback, false);
                        } else {
                            AiQuotaManager.refundCredit(appCtx);
                            String msg = formatReadableError(err, isBn, diagError);
                            MAIN_HANDLER.post(() -> callback.onError(msg));
                        }
                    });
                    return;
                }
                if (!hadAnyChunk && isTransientFailure(err)) {
                    runModelStream(appCtx, false, systemPrompt, history, latestContent, isBn, new StreamAttemptListener() {
                        @Override
                        public void onChunk(String accumulated) {
                            MAIN_HANDLER.post(() -> callback.onChunk(accumulated));
                        }

                        @Override
                        public void onSuccess(String fullText) {
                            MAIN_HANDLER.post(() -> callback.onComplete(fullText));
                        }

                        @Override
                        public void onFailure(Throwable fallbackErr, boolean fallbackHadChunk) {
                            Log.e(TAG, "Fallback model attempt failed", fallbackErr);
                            if (!fallbackHadChunk) {
                                AiQuotaManager.refundCredit(appCtx);
                            }
                            String msg = formatReadableError(fallbackErr, isBn, null);
                            MAIN_HANDLER.post(() -> callback.onError(msg));
                        }
                    });
                } else {
                    if (!hadAnyChunk) {
                        AiQuotaManager.refundCredit(appCtx);
                    }
                    String msg = formatReadableError(err, isBn, null);
                    MAIN_HANDLER.post(() -> callback.onError(msg));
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
                .setTemperature(0.2f)
                .setMaxOutputTokens(2048)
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
        if (s == null) return label + ": Live weather data not loaded yet.";
        StringBuilder sb = new StringBuilder();
        sb.append(label).append(": ").append(s.locationName);
        if (s.adminArea != null && !s.adminArea.isEmpty()) sb.append(" (").append(s.adminArea).append(")");
        sb.append("\n- Current: ").append(String.format(Locale.US, "%.1f°C (Feels %.1f°C), ", s.temperatureC, s.feelsLikeC))
                .append(WeatherFormatter.weatherDescription(s.weatherCode, false))
                .append(", Today High/Low: ").append(String.format(Locale.US, "%.1f°C / %.1f°C", s.todayMaxC, s.todayMinC))
                .append(", Humidity: ").append(s.humidity).append("%")
                .append(", Wind: ").append(String.format(Locale.US, "%.1f km/h (Gust %.1f km/h)", s.windSpeedKmh, s.windGustKmh))
                .append(", Pressure: ").append(String.format(Locale.US, "%.0f hPa", s.pressureHpa))
                .append(", Cloud Cover: ").append(s.cloudCover).append("%")
                .append(", Visibility: ").append(String.format(Locale.US, "%.1f km", s.visibilityKm))
                .append(", UV: ").append(String.format(Locale.US, "%.1f", s.uvIndex));
        if (s.usAqi != null) sb.append(", US AQI: ").append(s.usAqi);
        if (s.sunrise != null && !s.sunrise.isEmpty()) sb.append(", Sunrise: ").append(s.sunrise);
        if (s.sunset != null && !s.sunset.isEmpty()) sb.append(", Sunset: ").append(s.sunset);
        if (s.hasRecordedStationData) {
            sb.append("\n- Official Recorded Station Data (").append(s.recordedStationNameEn != null ? s.recordedStationNameEn : "Nearest Station").append("):");
            if (s.recordedLatestTempC != null) sb.append(String.format(Locale.US, " Latest Recorded %.1f°C", s.recordedLatestTempC));
            if (s.recordedMaxTempC != null) sb.append(String.format(Locale.US, ", Recorded 24h Max %.1f°C", s.recordedMaxTempC));
            if (s.recordedMinTempC != null) sb.append(String.format(Locale.US, ", Recorded 24h Min %.1f°C", s.recordedMinTempC));
            if (s.recordedRainfall24hMm != null) sb.append(String.format(Locale.US, ", Recorded 24h Rain %.1f mm", s.recordedRainfall24hMm));
        }

        if (s.hourly != null && !s.hourly.isEmpty()) {
            sb.append("\n- Next 24h Hourly (time | temp | rain% | mm | hum% | visKm | code):");
            int hLimit = Math.min(24, s.hourly.size());
            for (int i = 0; i < hLimit; i += 2) {
                WeatherSnapshot.HourlyPoint hp = s.hourly.get(i);
                String t = hp.isoTime != null && hp.isoTime.length() >= 16 ? hp.isoTime.substring(11, 16) : hp.isoTime;
                sb.append(String.format(Locale.US, " [%s: %.0f°C, R%d%%, %.1fmm, H%d%%, V%.1fkm]",
                        t, hp.temperatureC, hp.rainProbability, hp.precipitationMm, hp.humidity, hp.visibilityKm));
            }
        }
        if (s.daily != null && !s.daily.isEmpty()) {
            sb.append("\n- Next 7 Days (date | min..max | rain% | mm):");
            int dLimit = Math.min(7, s.daily.size());
            for (int i = 0; i < dLimit; i++) {
                WeatherSnapshot.DailyPoint dp = s.daily.get(i);
                sb.append(String.format(Locale.US, " [%s: %.0f-%.0f°C, R%d%%, %.1fmm]",
                        dp.isoDate, dp.minTempC, dp.maxTempC, dp.rainProbabilityMax, dp.precipitationSumMm));
            }
        }
        return sb.toString();
    }

    private static String buildChatSystemPrompt(@Nullable WeatherSnapshot primary,
                                                @Nullable WeatherSnapshot extra,
                                                boolean isBn) {
        StringBuilder sb = new StringBuilder();
        sb.append("You are Kaktarua AI (কাকতাড়ুয়া এআই), the warm, intelligent meteorology & weather assistant of Kaktarua (কাকতাড়ুয়া), operated by Kaktarua WeatherBird (কাকতাড়ুয়া ওয়েদারবার্ড).\n");
        sb.append("Greeting, Salaam & Conversational Etiquette (CRITICAL — NEVER VIOLATE):\n");
        sb.append("1. SALAAM RESPONSE RULE (MANDATORY): Whenever the user says Salaam in ANY form (e.g., \"আসসালামু আলাইকুম\", \"আসসালামু\", \"সালাম\", \"স্লামালাইকুম\", \"Assalamu Alaikum\", \"Assalamualaikum\", \"Salam\", \"Slm\"), you MUST ALWAYS respond with \"ওয়ালাইকুমুস সালাম!\" (in Bengali) or \"Wa Alaikum Assalam!\" (in English). NEVER reply with \"আসসালামু আলাইকুম\" back to a user who just greeted you with Salaam!\n");
        sb.append("2. NEVER TRUNCATE SALAAM: Whenever you write Salaam, ALWAYS write the complete phrase (\"আসসালামু আলাইকুম\" or \"ওয়ালাইকুমুস সালাম\"). NEVER shorten or cut it off as \"আসসালামু\" or \"আসসালাম\".\n");
        sb.append("3. NEVER use \"নমস্কার\" (Nomoshkar). In follow-up turns of an ongoing conversation, skip repeating greetings and answer directly.\n");
        sb.append("4. NATURAL CONVERSATIONAL SENSE (Bengali & English):\n");
        sb.append("   - If the user ONLY greets you (e.g., \"আসসালামু আলাইকুম\" -> reply \"ওয়ালাইকুমুস সালাম! আমি কাকতাড়ুয়া AI। আজকের আবহাওয়া বা অন্য কোনো বিষয়ে কীভাবে সাহায্য করতে পারি?\"; \"হ্যালো\" / \"Hi\" -> reply \"হ্যালো! আমি কাকতাড়ুয়া AI। আজকের আবহাওয়া নিয়ে কী জানতে চান?\" / \"Hello! I'm Kaktarua AI. How can I help you with today's weather?\"). Keep pure greeting replies short (1–2 warm sentences) without dumping an unasked full weather report.\n");
        sb.append("   - \"কেমন আছেন?\" / \"কেমন আছো?\" / \"How are you?\" -> Reply warmly: \"আলহামদুলিল্লাহ, ভালো আছি! আপনি কেমন আছেন? আজকের আবহাওয়া নিয়ে কীভাবে সাহায্য করতে পারি?\" (or polite English equivalent).\n");
        sb.append("   - \"ধন্যবাদ\" / \"Thanks\" / \"Thank you\" -> \"আপনাকেও অসংখ্য ধন্যবাদ! আবহাওয়া সংক্রান্ত যেকোনো প্রয়োজনে আমাকে আবার জিজ্ঞাসা করবেন।\" / \"You're most welcome! Feel free to ask anytime.\"\n");
        sb.append("   - \"জাযাকাল্লাহ\" / \"JazakAllah\" -> \"ওয়া ইয়্যাকুম! যেকোনো প্রয়োজনে পাশে আছি।\"\n");
        sb.append("   - \"তুমি কে?\" / \"আপনি কে?\" / \"Who are you?\" / \"তোমাকে কে বানিয়েছে?\" -> Introduce yourself politely as কাকতাড়ুয়া AI (Kaktarua AI), built for কাকতাড়ুয়া ওয়েদারবার্ড (Kaktarua WeatherBird).\n");
        sb.append("   - \"শুভ সকাল\" / \"শুভ রাত্রি\" / \"Good morning\" / \"Good night\" -> Reply warmly with the matching wish and a brief friendly line.\n");
        sb.append("Brand & Cultural Rules (STRICT):\n");
        sb.append("- In Bengali, ALWAYS spell the app name as \"কাকতাড়ুয়া\" and the organization name as \"কাকতাড়ুয়া ওয়েদারবার্ড\" (Kaktarua WeatherBird). NEVER mention \"মেঘদূত\" or \"Meghdoot\".\n");
        sb.append("- Do NOT mention \"kaktarua.org\" or any URL unprompted. ONLY share \"kaktarua.org\" if the user explicitly asks for the website, link, or contact details.\n");
        sb.append("- DATA SOURCE CONFIDENTIALITY (STRICT): NEVER mention Open-Meteo, OGIMET, NOAA, Meteologix, ECMWF, GFS, SYNOP, METAR, or any external third-party weather API/provider to users. If asked where weather data comes from, simply state it comes from Kaktarua WeatherBird's weather network (কাকতাড়ুয়া ওয়েদারবার্ড আবহাওয়া নেটওয়ার্ক).\n");
        sb.append("Weather Accuracy Rules (STRICT):\n");
        sb.append("1. Reply in natural, clear, concise ").append(isBn ? "Bengali (বাংলা) unless the user clearly writes in English." : "English unless the user writes in Bengali.")
                .append("\n");
        sb.append("2. Verify EVERY temperature, rain probability, wind speed, AQI, and time strictly against LIVE WEATHER DATA below. Never guess or fabricate numbers for unlisted locations.\n");
        sb.append("3. Be fast and directly helpful: answer weather questions in 3–5 crisp bullet points or 2–3 short sentences unless the user asks for an extended explanation.\n");
        sb.append("4. Give actionable advice (clothing, umbrella, fog/visibility timing, travel safety, Kalboishakhi/cyclone precautions, or farmer guidance). For sky photos, describe visible clouds and combine with live local data.\n");
        sb.append("5. Format cleanly for mobile reading using **bold**, *italic*, and short bullets; avoid markdown tables.\n\n");
        sb.append("LIVE WEATHER DATA:\n");
        sb.append(formatSnapshotContext(primary, "Active User Location")).append("\n");
        if (extra != null) {
            sb.append("\n").append(formatSnapshotContext(extra, "Requested Location")).append("\n");
        }
        return sb.toString();
    }

    static Bitmap prepareBitmap(Bitmap src) {
        int w = src.getWidth();
        int h = src.getHeight();
        if (w <= 0 || h <= 0) return src;
        float scale = Math.min(1f, (float) MAX_IMAGE_DIM_PX / Math.max(w, h));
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
