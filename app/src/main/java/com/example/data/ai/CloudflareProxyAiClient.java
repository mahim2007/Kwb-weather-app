package com.example.data.ai;

import android.content.Context;
import android.graphics.Bitmap;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.example.BuildConfig;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.InterruptedIOException;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

import okhttp3.Dns;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okio.BufferedSink;

/**
 * Streaming SSE client for Kaktarua's Cloudflare Worker AI Proxy (cloudflare-worker/worker.js).
 * - GEMINI_API_KEY stays 100% server-side in Cloudflare Secrets (never bundled in the APK).
 * - Automatically negotiates worker capabilities via cached GET / discovery:
 *     * Worker v2+: uses latest flagship gemini-4-hydrogen (ThinkingLevel.LOW) with automatic
 *       client-side & server-side failover to gemini-3.5-flash-lite (ThinkingLevel.MINIMAL).
 *     * Legacy v1 worker (pre-redeploy): automatically selects gemini-3.5-flash-lite so chat
 *       continues streaming in ~1s without timeouts until worker.js is redeployed.
 * - Uses IPv4-first DNS ordering, HTTP/2 keepalive pings, bounded callTimeouts, and adaptive
 *   multimodal image compression so image analysis succeeds quickly even on low-bandwidth 4G.
 * - Configured via AI Studio Secrets panel: MEGHDOOT_PROXY_URL and optional MEGHDOOT_PROXY_TOKEN.
 */
public final class CloudflareProxyAiClient {

    private static final String TAG = "CloudflareProxyAI";
    private static final String PLACEHOLDER_URL = "YOUR_CLOUDFLARE_WORKER_URL";
    private static final String PLACEHOLDER_TOKEN = "YOUR_APP_PROXY_TOKEN";

    private static final String MODEL_LATEST_PRIMARY = "gemini-4-hydrogen";
    private static final String MODEL_FAST_FALLBACK = "gemini-3.5-flash-lite";
    private static final MediaType JSON_MEDIA = MediaType.get("application/json; charset=utf-8");

    private static final int VISION_PRIMARY_MAX_DIM_PX = 576;
    private static final int VISION_PRIMARY_MAX_BYTES = 55 * 1024;
    private static final int VISION_RETRY_MAX_DIM_PX = 448;
    private static final int VISION_RETRY_MAX_BYTES = 38 * 1024;

    private static final long CAPABILITY_TTL_MS = 15 * 60 * 1000L;
    private static final long SOCKET_WARMUP_INTERVAL_MS = 45_000L;
    private static volatile long capabilityCheckedAt = 0L;
    private static volatile long lastWarmupAt = 0L;
    private static volatile boolean workerSupportsGemini4 = false;
    private static volatile boolean workerSupportsSynopEdge = false;

    private static final Handler MAIN_HANDLER = new Handler(Looper.getMainLooper());

    /**
     * Prioritizes IPv4 addresses ahead of IPv6 to prevent multi-minute dual-stack connection
     * stalls commonly seen on mobile 4G carriers connecting to Cloudflare edge IPs.
     */
    private static final Dns IPV4_FIRST_DNS = hostname -> {
        List<InetAddress> all = Dns.SYSTEM.lookup(hostname);
        List<InetAddress> ordered = new ArrayList<>(all.size());
        for (InetAddress addr : all) {
            if (addr instanceof Inet4Address) {
                ordered.add(addr);
            }
        }
        for (InetAddress addr : all) {
            if (!(addr instanceof Inet4Address)) {
                ordered.add(addr);
            }
        }
        return ordered;
    };

    // Shared base client with IPv4-first DNS, HTTP/2 ping keepalive, and explicit retry control
    // so stale mobile NAT sockets never stall silently for 3-5 minutes.
    private static final OkHttpClient TEXT_HTTP_CLIENT = new OkHttpClient.Builder()
            .dns(IPV4_FIRST_DNS)
            .connectTimeout(10, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .readTimeout(28, TimeUnit.SECONDS)
            .callTimeout(38, TimeUnit.SECONDS)
            .pingInterval(15, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false)
            .build();

    // Shares TEXT_HTTP_CLIENT's exact ConnectionPool & Dispatcher for warm socket reuse,
    // with a slightly wider upload/read budget tailored for multimodal photo analysis.
    private static final OkHttpClient VISION_HTTP_CLIENT = TEXT_HTTP_CLIENT.newBuilder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .writeTimeout(25, TimeUnit.SECONDS)
            .readTimeout(35, TimeUnit.SECONDS)
            .callTimeout(48, TimeUnit.SECONDS)
            .build();

    private static final OkHttpClient DISCOVERY_CLIENT = TEXT_HTTP_CLIENT.newBuilder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(6, TimeUnit.SECONDS)
            .callTimeout(8, TimeUnit.SECONDS)
            .build();

    private CloudflareProxyAiClient() {}

    public static boolean isConfigured() {
        String url = getNormalizedStreamEndpoint();
        return url != null && !url.isEmpty();
    }

    @Nullable
    public static String getProxyBaseUrl() {
        String raw = safeBuildConfigString(BuildConfig.MEGHDOOT_PROXY_URL);
        if (raw.isEmpty() || PLACEHOLDER_URL.equalsIgnoreCase(raw)) {
            return null;
        }
        if (!raw.startsWith("https://") && !raw.startsWith("http://")) {
            return null;
        }
        String trimmed = raw.endsWith("/") ? raw.substring(0, raw.length() - 1) : raw;
        if (trimmed.endsWith("/v1/stream")) {
            trimmed = trimmed.substring(0, trimmed.length() - "/v1/stream".length());
        }
        return trimmed;
    }

    @Nullable
    public static String getNormalizedStreamEndpoint() {
        String base = getProxyBaseUrl();
        return base != null ? (base + "/v1/stream") : null;
    }

    @Nullable
    public static String getSynopEdgeEndpointIfSupported() {
        String base = getProxyBaseUrl();
        if (base == null) return null;
        ensureCapabilitiesDiscovered(base);
        return workerSupportsSynopEdge ? (base + "/v1/synop") : null;
    }

    @NonNull
    public static String getProxyTokenForEdge() {
        return getProxyToken();
    }

    @NonNull
    private static String getProxyToken() {
        String raw = safeBuildConfigString(BuildConfig.MEGHDOOT_PROXY_TOKEN);
        if (raw.isEmpty() || PLACEHOLDER_TOKEN.equalsIgnoreCase(raw)) {
            return "";
        }
        return raw;
    }

    @NonNull
    private static String safeBuildConfigString(@Nullable String value) {
        if (value == null) return "";
        String s = value.trim();
        if (s.startsWith("\"") && s.endsWith("\"") && s.length() >= 2) {
            s = s.substring(1, s.length() - 1).trim();
        }
        return s;
    }

    private static final java.util.concurrent.ExecutorService WARMUP_EXECUTOR =
            java.util.concurrent.Executors.newSingleThreadExecutor();
    private static final java.util.concurrent.atomic.AtomicBoolean discoveryInFlight =
            new java.util.concurrent.atomic.AtomicBoolean(false);

    /**
     * Pre-warms the shared HTTP/2 TLS connection pool and caches Worker capabilities asynchronously
     * so the user's very first chat message skips DNS + TCP + TLS handshake (~300–600ms saved).
     */
    public static void warmUpAsync() {
        String baseUrl = getProxyBaseUrl();
        if (baseUrl == null) return;
        long now = System.currentTimeMillis();
        boolean capabilityFresh = capabilityCheckedAt > 0L && (now - capabilityCheckedAt) < CAPABILITY_TTL_MS;
        boolean socketFresh = lastWarmupAt > 0L && (now - lastWarmupAt) < SOCKET_WARMUP_INTERVAL_MS;
        if (capabilityFresh && socketFresh) {
            return;
        }
        if (discoveryInFlight.compareAndSet(false, true)) {
            WARMUP_EXECUTOR.execute(() -> {
                try {
                    fetchWorkerHealthAndWarmSocket(baseUrl);
                } finally {
                    discoveryInFlight.set(false);
                }
            });
        }
    }

    private static void ensureCapabilitiesDiscovered(@NonNull String baseUrl) {
        long now = System.currentTimeMillis();
        if (capabilityCheckedAt > 0L && (now - capabilityCheckedAt) < CAPABILITY_TTL_MS) {
            return;
        }
        fetchWorkerHealthAndWarmSocket(baseUrl);
    }

    private static void fetchWorkerHealthAndWarmSocket(@NonNull String baseUrl) {
        long now = System.currentTimeMillis();
        try {
            Request req = new Request.Builder()
                    .url(baseUrl + "/")
                    .get()
                    .build();
            try (Response resp = DISCOVERY_CLIENT.newCall(req).execute()) {
                lastWarmupAt = System.currentTimeMillis();
                if (resp.isSuccessful() && resp.body() != null) {
                    String json = resp.body().string();
                    JSONObject obj = new JSONObject(json);
                    int version = obj.optInt("version", 1);
                    boolean hasHydrogen = false;
                    JSONArray models = obj.optJSONArray("models");
                    if (models != null) {
                        for (int i = 0; i < models.length(); i++) {
                            if (MODEL_LATEST_PRIMARY.equals(models.optString(i))) {
                                hasHydrogen = true;
                                break;
                            }
                        }
                    }
                    workerSupportsGemini4 = (version >= 2) && hasHydrogen;
                    workerSupportsSynopEdge = obj.optBoolean("synopEdge", false);
                    capabilityCheckedAt = now;
                }
            }
        } catch (Exception ignored) {
            // Keep safe defaults until next check
        }
    }

    /**
     * Executes a streaming Gemini request through the Cloudflare Worker proxy on the caller's
     * background thread and posts UI callbacks onto the main thread.
     */
    public static void streamRequest(@NonNull Context appCtx,
                                     @NonNull String systemPrompt,
                                     @Nullable List<KaktaruaAiClient.ChatTurn> priorTurns,
                                     @NonNull String userText,
                                     @Nullable Bitmap userImage,
                                     boolean preferFastModel,
                                     boolean refundOnFailure,
                                     boolean isBn,
                                     @NonNull KaktaruaAiClient.StreamCallback callback) {
        String baseUrl = getProxyBaseUrl();
        String endpoint = getNormalizedStreamEndpoint();
        if (baseUrl == null || endpoint == null) {
            if (refundOnFailure) AiQuotaManager.refundCredit(appCtx);
            String msg = isBn
                    ? "Proxy সার্ভার URL সেট করা নেই। AI Studio Secrets-এ MEGHDOOT_PROXY_URL যোগ করুন।"
                    : "Proxy server URL is not configured. Please add MEGHDOOT_PROXY_URL in AI Studio Secrets.";
            MAIN_HANDLER.post(() -> callback.onError(msg));
            return;
        }

        // Never block the user's message on a synchronous GET / round-trip; refresh in background
        warmUpAsync();

        String targetModel = (!preferFastModel && workerSupportsGemini4)
                ? MODEL_LATEST_PRIMARY
                : MODEL_FAST_FALLBACK;
        String fallbackModel = MODEL_FAST_FALLBACK;

        boolean hasImage = userImage != null;
        AttemptOutcome firstOutcome = executeSingleStreamAttempt(
                endpoint, targetModel, systemPrompt, priorTurns, userText, userImage,
                false, isBn, callback, true);

        if (firstOutcome == AttemptOutcome.RETRYABLE_FAILURE) {
            // Evict potentially stale NAT/HTTP2 sockets before retrying with fast model + tighter image compression
            TEXT_HTTP_CLIENT.connectionPool().evictAll();
            Log.w(TAG, "Primary attempt (" + targetModel + ", hasImage=" + hasImage
                    + ") failed transiently; retrying on fresh socket with " + fallbackModel);
            AttemptOutcome retryOutcome = executeSingleStreamAttempt(
                    endpoint, fallbackModel, systemPrompt, priorTurns, userText, userImage,
                    true, isBn, callback, false);
            if (retryOutcome != AttemptOutcome.SUCCESS && refundOnFailure) {
                AiQuotaManager.refundCredit(appCtx);
            }
        } else if (firstOutcome == AttemptOutcome.TERMINAL_FAILURE && refundOnFailure) {
            AiQuotaManager.refundCredit(appCtx);
        }
    }

    private enum AttemptOutcome {
        SUCCESS,
        RETRYABLE_FAILURE,
        TERMINAL_FAILURE
    }

    /**
     * Executes a single streaming attempt.
     * When silentTransientFailure is true and a transient failure happens before any text chunk,
     * suppresses callback.onError and returns RETRYABLE_FAILURE so the caller can seamlessly retry
     * on a fresh socket with the fast fallback model.
     */
    private static AttemptOutcome executeSingleStreamAttempt(@NonNull String endpoint,
                                                             @NonNull String modelName,
                                                             @NonNull String systemPrompt,
                                                             @Nullable List<KaktaruaAiClient.ChatTurn> priorTurns,
                                                             @NonNull String userText,
                                                             @Nullable Bitmap userImage,
                                                             boolean compactRetry,
                                                             boolean isBn,
                                                             @NonNull KaktaruaAiClient.StreamCallback callback,
                                                             boolean silentTransientFailure) {
        boolean receivedAnyChunk = false;
        boolean hasImage = userImage != null;
        try {
            JSONObject payload = buildRequestPayload(
                    modelName, systemPrompt, priorTurns, userText, userImage, compactRetry);

            byte[] payloadBytes = payload.toString().getBytes(StandardCharsets.UTF_8);
            RequestBody requestBody;
            if (hasImage) {
                MAIN_HANDLER.post(() -> callback.onUploadProgress(5));
                requestBody = new ProgressRequestBody(payloadBytes, JSON_MEDIA, callback);
            } else {
                requestBody = RequestBody.create(payloadBytes, JSON_MEDIA);
            }

            Request.Builder reqBuilder = new Request.Builder()
                    .url(endpoint)
                    .post(requestBody)
                    .header("Content-Type", "application/json; charset=utf-8")
                    .header("Accept", "text/event-stream")
                    .header("X-Meghdoot-App", BuildConfig.APPLICATION_ID);

            String token = getProxyToken();
            if (!token.isEmpty()) {
                reqBuilder.header("X-Meghdoot-Token", token);
            }

            OkHttpClient activeClient = hasImage ? VISION_HTTP_CLIENT : TEXT_HTTP_CLIENT;
            try (Response response = activeClient.newCall(reqBuilder.build()).execute()) {
                int code = response.code();
                ResponseBody body = response.body();

                if (!response.isSuccessful() || body == null) {
                    String errBody = body != null ? body.string() : "";
                    Log.e(TAG, "Proxy HTTP " + code + " (" + modelName + "): " + errBody);
                    if (silentTransientFailure && isTransientStatus(code)) {
                        return AttemptOutcome.RETRYABLE_FAILURE;
                    }
                    String userMsg = formatHttpError(code, errBody, isBn);
                    MAIN_HANDLER.post(() -> callback.onError(userMsg));
                    return AttemptOutcome.TERMINAL_FAILURE;
                }

                StringBuilder fullText = new StringBuilder();
                String lastFinishReason = "";
                try (BufferedReader reader = new BufferedReader(
                        new InputStreamReader(body.byteStream(), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        String trimmed = line.trim();
                        if (trimmed.isEmpty() || !trimmed.startsWith("data:")) {
                            continue;
                        }
                        String data = trimmed.substring(5).trim();
                        if (data.isEmpty() || "[DONE]".equals(data)) {
                            continue;
                        }
                        String reason = extractFinishReasonFromSseJson(data);
                        if (reason != null && !reason.isEmpty()) {
                            lastFinishReason = reason;
                        }
                        String delta = extractTextFromSseJson(data);
                        if (delta != null && !delta.isEmpty()) {
                            receivedAnyChunk = true;
                            fullText.append(delta);
                            String snapshot = fullText.toString();
                            MAIN_HANDLER.post(() -> callback.onChunk(snapshot));
                        }
                    }
                } catch (Exception streamErr) {
                    Log.w(TAG, "Stream interrupted mid-reply (" + modelName + "): " + streamErr.getMessage());
                    String partial = fullText.toString().trim();
                    if (!partial.isEmpty()) {
                        String cleanedPartial = sanitizeTruncatedEnding(partial);
                        MAIN_HANDLER.post(() -> callback.onComplete(cleanedPartial));
                        return AttemptOutcome.SUCCESS;
                    }
                    throw streamErr;
                }

                String finalResult = fullText.toString().trim();
                if (finalResult.isEmpty()) {
                    if (silentTransientFailure) {
                        return AttemptOutcome.RETRYABLE_FAILURE;
                    }
                    String emptyMsg = isBn
                            ? "AI থেকে কোনো উত্তর পাওয়া যায়নি। অনুগ্রহ করে আবার চেষ্টা করুন।"
                            : "AI returned an empty response. Please try again.";
                    MAIN_HANDLER.post(() -> callback.onError(emptyMsg));
                    return AttemptOutcome.TERMINAL_FAILURE;
                }
                if ("MAX_TOKENS".equalsIgnoreCase(lastFinishReason)) {
                    Log.w(TAG, "AI reply hit MAX_TOKENS on " + modelName + "; cleaning trailing fragment.");
                    finalResult = sanitizeTruncatedEnding(finalResult);
                }
                final String delivered = finalResult;
                MAIN_HANDLER.post(() -> callback.onComplete(delivered));
                return AttemptOutcome.SUCCESS;
            }
        } catch (Exception e) {
            Log.e(TAG, "Cloudflare Proxy AI request failed (" + modelName + ", hasImage=" + hasImage + ")", e);
            if (silentTransientFailure && !receivedAnyChunk && isRetryableNetworkFailure(e)) {
                return AttemptOutcome.RETRYABLE_FAILURE;
            }
            String errMsg = formatNetworkError(e, isBn, hasImage);
            MAIN_HANDLER.post(() -> callback.onError(errMsg));
            return AttemptOutcome.TERMINAL_FAILURE;
        }
    }

    private static boolean isRetryableNetworkFailure(@NonNull Exception e) {
        // Don't waste time retrying when the device has no DNS / offline
        return !(e instanceof UnknownHostException);
    }

    private static boolean isTransientStatus(int code) {
        return code == 400 || code == 404 || code == 429 || code == 500 || code == 502 || code == 503 || code == 504;
    }

    private static JSONObject buildRequestPayload(@NonNull String modelName,
                                                  @NonNull String systemPrompt,
                                                  @Nullable List<KaktaruaAiClient.ChatTurn> priorTurns,
                                                  @NonNull String userText,
                                                  @Nullable Bitmap userImage,
                                                  boolean compactRetry) throws Exception {
        JSONObject root = new JSONObject();
        root.put("model", modelName);

        if (!systemPrompt.trim().isEmpty()) {
            JSONObject sysPart = new JSONObject().put("text", systemPrompt);
            JSONObject sysObj = new JSONObject().put("parts", new JSONArray().put(sysPart));
            root.put("systemInstruction", sysObj);
        }

        JSONArray contents = new JSONArray();
        if (priorTurns != null) {
            int maxHistory = userImage != null ? 2 : 6;
            int maxTurnChars = userImage != null ? 600 : 1800;
            int startIdx = Math.max(0, priorTurns.size() - maxHistory);
            for (int i = startIdx; i < priorTurns.size(); i++) {
                KaktaruaAiClient.ChatTurn turn = priorTurns.get(i);
                if (turn.text == null || turn.text.trim().isEmpty()) continue;
                String turnText = turn.text.trim();
                if (turnText.length() > maxTurnChars) {
                    turnText = turnText.substring(0, maxTurnChars) + "...";
                }
                JSONArray parts = new JSONArray().put(new JSONObject().put("text", turnText));
                contents.put(new JSONObject()
                        .put("role", "model".equals(turn.role) ? "model" : "user")
                        .put("parts", parts));
            }
        }

        JSONArray latestParts = new JSONArray();
        if (userImage != null) {
            int maxDim = compactRetry ? VISION_RETRY_MAX_DIM_PX : VISION_PRIMARY_MAX_DIM_PX;
            int maxBytes = compactRetry ? VISION_RETRY_MAX_BYTES : VISION_PRIMARY_MAX_BYTES;
            String base64 = compressVisionBitmapToBase64(userImage, maxDim, maxBytes);
            JSONObject inlineData = new JSONObject()
                    .put("mimeType", "image/jpeg")
                    .put("data", base64);
            latestParts.put(new JSONObject().put("inlineData", inlineData));
        }
        latestParts.put(new JSONObject().put("text", userText));

        contents.put(new JSONObject()
                .put("role", "user")
                .put("parts", latestParts));

        root.put("contents", contents);

        JSONObject genConfig = new JSONObject();
        genConfig.put("maxOutputTokens", userImage == null ? 3072 : 3584);
        genConfig.put("temperature", 0.25);
        String thinkingLevel = MODEL_FAST_FALLBACK.equals(modelName) ? "MINIMAL" : "LOW";
        genConfig.put("thinkingConfig", new JSONObject().put("thinkingLevel", thinkingLevel));
        root.put("generationConfig", genConfig);

        return root;
    }

    /**
     * Adaptively scales and JPEG-compresses a user photo so Base64 upload payloads remain under
     * ~75-115 KB—preserving clear visual fidelity for fog/cloud/radar inspection while uploading
     * reliably in 2-4 seconds even on slow 24 KB/s rural 4G links.
     */
    @NonNull
    private static String compressVisionBitmapToBase64(@NonNull Bitmap src, int maxDimPx, int maxRawBytes) {
        Bitmap prepared = KaktaruaAiClient.prepareBitmap(src, maxDimPx);
        try {
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            int[] qualities = {72, 58, 46, 36};
            byte[] jpegBytes = null;
            for (int q : qualities) {
                baos.reset();
                prepared.compress(Bitmap.CompressFormat.JPEG, q, baos);
                jpegBytes = baos.toByteArray();
                if (jpegBytes.length <= maxRawBytes) {
                    break;
                }
            }
            return Base64.encodeToString(jpegBytes != null ? jpegBytes : new byte[0], Base64.NO_WRAP);
        } finally {
            if (prepared != src && !prepared.isRecycled()) {
                prepared.recycle();
            }
        }
    }

    @Nullable
    private static String extractFinishReasonFromSseJson(@NonNull String jsonStr) {
        try {
            JSONObject obj = new JSONObject(jsonStr);
            JSONArray candidates = obj.optJSONArray("candidates");
            if (candidates == null || candidates.length() == 0) return null;
            JSONObject first = candidates.optJSONObject(0);
            if (first == null) return null;
            String reason = first.optString("finishReason", "");
            return reason.isEmpty() ? null : reason;
        } catch (Exception ignored) {
            return null;
        }
    }

    /**
     * Cleans up dangling unclosed parentheses or broken trailing words if an upstream stream
     * ended prematurely due to MAX_TOKENS or sudden socket EOF.
     */
    @NonNull
    private static String sanitizeTruncatedEnding(@NonNull String raw) {
        String s = raw.trim();
        int lastOpenParen = s.lastIndexOf('(');
        int lastCloseParen = s.lastIndexOf(')');
        if (lastOpenParen > lastCloseParen && lastOpenParen > 12) {
            s = s.substring(0, lastOpenParen).trim();
        }
        if (s.endsWith(",") || s.endsWith(":") || s.endsWith("-") || s.endsWith("—")) {
            s = s.substring(0, s.length() - 1).trim();
        }
        if (!s.isEmpty()) {
            char last = s.charAt(s.length() - 1);
            if (last != '।' && last != '.' && last != '!' && last != '?' && last != ')') {
                s = s + "।";
            }
        }
        return s;
    }

    @Nullable
    private static String extractTextFromSseJson(@NonNull String jsonStr) {
        try {
            JSONObject obj = new JSONObject(jsonStr);
            JSONArray candidates = obj.optJSONArray("candidates");
            if (candidates == null || candidates.length() == 0) return null;
            JSONObject first = candidates.optJSONObject(0);
            if (first == null) return null;
            JSONObject content = first.optJSONObject("content");
            if (content == null) return null;
            JSONArray parts = content.optJSONArray("parts");
            if (parts == null) return null;

            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < parts.length(); i++) {
                JSONObject part = parts.optJSONObject(i);
                if (part == null) continue;
                if (part.optBoolean("thought", false)) continue;
                String text = part.optString("text", "");
                if (!text.isEmpty()) {
                    sb.append(text);
                }
            }
            return sb.length() > 0 ? sb.toString() : null;
        } catch (Exception ignored) {
            return null;
        }
    }

    private static String formatHttpError(int statusCode, @Nullable String rawBody, boolean isBn) {
        String serverMsg = extractServerErrorMessage(rawBody);
        if (statusCode == 401) {
            return isBn
                    ? "Proxy সার্ভার অথেনটিকেশন মেলেনি (401)। Cloudflare Worker-এর APP_PROXY_TOKEN ও AI Studio Secrets-এর MEGHDOOT_PROXY_TOKEN একই আছে কিনা পরীক্ষা করুন।"
                    : "Proxy authentication mismatch (401). Please ensure APP_PROXY_TOKEN in Cloudflare Worker matches MEGHDOOT_PROXY_TOKEN in AI Studio Secrets.";
        }
        if (statusCode == 403) {
            return isBn
                    ? "Proxy সার্ভারে অ্যাক্সেস অনুমোদিত নয় (403)।" + (serverMsg.isEmpty() ? "" : " (" + serverMsg + ")")
                    : "Proxy access denied (403)." + (serverMsg.isEmpty() ? "" : " (" + serverMsg + ")");
        }
        if (statusCode == 429) {
            return isBn
                    ? "এই মুহূর্তে অনেক বেশি অনুরোধ চলছে (429)। কয়েক সেকেন্ড পর আবার চেষ্টা করুন।"
                    : "Too many requests right now (429). Please try again in a few seconds.";
        }
        if (statusCode == 503) {
            return isBn
                    ? "AI সার্ভার সাময়িকভাবে ব্যস্ত বা কনফিগার অসম্পূর্ণ (503)।" + (serverMsg.isEmpty() ? "" : " (" + serverMsg + ")")
                    : "AI proxy temporarily unavailable (503)." + (serverMsg.isEmpty() ? "" : " (" + serverMsg + ")");
        }
        String suffix = serverMsg.isEmpty() ? ("HTTP " + statusCode) : ("HTTP " + statusCode + ": " + serverMsg);
        return (isBn ? "AI Proxy সংযোগ সমস্যা: " : "AI Proxy error: ") + suffix;
    }

    private static String formatNetworkError(@NonNull Exception e, boolean isBn, boolean hasImage) {
        String raw = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
        String lower = raw.toLowerCase(Locale.ROOT);
        if (e instanceof SocketTimeoutException
                || e instanceof InterruptedIOException
                || lower.contains("timeout")
                || lower.contains("timed out")
                || lower.contains("canceled")) {
            if (hasImage) {
                return isBn
                        ? "ছবি বিশ্লেষণ করতে সার্ভার থেকে উত্তর আসতে সময় বেশি লাগছে। নেটওয়ার্ক স্থিতিশীল থাকলে আবার চেষ্টা করুন।"
                        : "Image analysis timed out while waiting for the server. Please try again on a steady connection.";
            }
            return isBn
                    ? "AI সার্ভার থেকে উত্তর আসতে সময় বেশি লাগছে। অনুগ্রহ করে আবার চেষ্টা করুন।"
                    : "AI response timed out. Please try again.";
        }
        if (e instanceof UnknownHostException || lower.contains("unable to resolve host")) {
            return isBn
                    ? "ইন্টারনেট সংযোগ পাওয়া যাচ্ছে না। সংযোগ পরীক্ষা করে আবার চেষ্টা করুন।"
                    : "No internet connection. Please check your network and try again.";
        }
        if (e instanceof EOFException
                || e instanceof IOException
                || lower.contains("reset")
                || lower.contains("broken pipe")
                || lower.contains("failed to connect")
                || lower.contains("closed")) {
            if (hasImage) {
                return isBn
                        ? "ছবি আপলোডের সময় সার্ভার সংযোগ বিচ্ছিন্ন হয়েছে। অনুগ্রহ করে আবার চেষ্টা করুন।"
                        : "Connection dropped while uploading the photo. Please try again.";
            }
            return isBn
                    ? "AI সার্ভারের সাথে সংযোগ বিচ্ছিন্ন হয়েছে। অনুগ্রহ করে আবার চেষ্টা করুন।"
                    : "Connection to the AI server was interrupted. Please try again.";
        }
        return (isBn ? "AI সংযোগ সমস্যা: " : "AI connection error: ") + raw;
    }

    private static String extractServerErrorMessage(@Nullable String rawBody) {
        if (rawBody == null || rawBody.trim().isEmpty()) return "";
        try {
            JSONObject obj = new JSONObject(rawBody);
            String err = obj.optString("error", "");
            if (!err.isEmpty()) return err;
            JSONObject nested = obj.optJSONObject("error");
            if (nested != null) {
                return nested.optString("message", "");
            }
        } catch (Exception ignored) {}
        String cleaned = rawBody.trim();
        return cleaned.length() > 140 ? cleaned.substring(0, 140) + "..." : cleaned;
    }

    /**
     * Streams UTF-8 JSON bytes in 4 KB chunks so photo uploads report smooth real-time byte
     * upload progress (0-100%) to the UI and immediately signal onUploadComplete() once flushed.
     */
    private static final class ProgressRequestBody extends RequestBody {
        private static final int CHUNK_SIZE = 4096;
        private final byte[] content;
        private final MediaType mediaType;
        private final KaktaruaAiClient.StreamCallback callback;

        ProgressRequestBody(@NonNull byte[] content,
                            @NonNull MediaType mediaType,
                            @NonNull KaktaruaAiClient.StreamCallback callback) {
            this.content = content;
            this.mediaType = mediaType;
            this.callback = callback;
        }

        @Override
        public MediaType contentType() {
            return mediaType;
        }

        @Override
        public long contentLength() {
            return content.length;
        }

        @Override
        public void writeTo(@NonNull BufferedSink sink) throws IOException {
            int total = content.length;
            if (total <= 0) {
                MAIN_HANDLER.post(callback::onUploadComplete);
                return;
            }
            int offset = 0;
            int lastPostedPct = 0;
            long lastPostMs = 0L;
            while (offset < total) {
                int count = Math.min(CHUNK_SIZE, total - offset);
                sink.write(content, offset, count);
                sink.flush();
                offset += count;

                int pct = Math.min(100, (int) ((offset * 100L) / total));
                long now = System.currentTimeMillis();
                if (pct == 100 || (pct - lastPostedPct >= 5 && now - lastPostMs >= 90L)) {
                    lastPostedPct = pct;
                    lastPostMs = now;
                    final int deliveredPct = pct;
                    MAIN_HANDLER.post(() -> callback.onUploadProgress(deliveredPct));
                }
            }
            MAIN_HANDLER.post(callback::onUploadComplete);
        }
    }
}
