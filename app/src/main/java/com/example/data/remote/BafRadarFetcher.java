package com.example.data.remote;

import android.os.Handler;
import android.os.Looper;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * Fetches live radar imagery metadata directly from Bangladesh Air Force
 * Directorate of Meteorology (https://met.baf.mil.bd/Radar) using native OkHttp.
 * Supports both direct image endpoints and HTML pages embedding live radar images.
 */
public final class BafRadarFetcher {

    public static final String BAF_RADAR_URL = "https://met.baf.mil.bd/Radar";

    public static class RadarImageItem {
        public final String title;
        public final String imageUrl;

        public RadarImageItem(String title, String imageUrl) {
            this.title = title;
            this.imageUrl = imageUrl;
        }
    }

    public static class FetchResult {
        public final List<RadarImageItem> images;
        public final long fetchedAtMillis;

        public FetchResult(List<RadarImageItem> images, long fetchedAtMillis) {
            this.images = images;
            this.fetchedAtMillis = fetchedAtMillis;
        }
    }

    public interface Callback {
        void onSuccess(FetchResult result);
        void onError(String message);
    }

    private static final ExecutorService EXECUTOR = Executors.newSingleThreadExecutor();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final OkHttpClient CLIENT = new OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build();

    private static final Pattern IMG_TAG_PATTERN = Pattern.compile(
            "<img\\b[^>]*>", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern SRC_ATTR_PATTERN = Pattern.compile(
            "(?:src|data-src|data-original)\\s*=\\s*[\"']([^\"']+)[\"']", Pattern.CASE_INSENSITIVE);
    private static final Pattern ALT_ATTR_PATTERN = Pattern.compile(
            "(?:alt|title)\\s*=\\s*[\"']([^\"']+)[\"']", Pattern.CASE_INSENSITIVE);
    private static final Pattern RAW_IMG_URL_PATTERN = Pattern.compile(
            "[\"']((?:https?://|/)[^\"'\\s<>]+\\.(?:png|jpe?g|gif|webp)(?:\\?[^\"'\\s<>]*)?)[\"']",
            Pattern.CASE_INSENSITIVE);

    private BafRadarFetcher() {}

    public static void fetchLatestRadarImages(Callback callback) {
        EXECUTOR.execute(() -> {
            Request request = new Request.Builder()
                    .url(BAF_RADAR_URL)
                    .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0 Mobile Safari/537.36")
                    .header("Accept", "text/html,application/xhtml+xml,image/webp,image/apng,image/*,*/*;q=0.8")
                    .header("Cache-Control", "no-cache")
                    .build();

            try (Response response = CLIENT.newCall(request).execute()) {
                if (!response.isSuccessful()) {
                    String err = "BAF Radar server returned HTTP " + response.code() + ".";
                    MAIN.post(() -> callback.onError(err));
                    return;
                }

                HttpUrl finalUrl = response.request().url();
                String contentType = response.header("Content-Type", "");
                long now = System.currentTimeMillis();

                // Case 1: The endpoint directly serves a radar image
                if (contentType != null && contentType.toLowerCase(Locale.ROOT).startsWith("image/")) {
                    List<RadarImageItem> direct = Collections.singletonList(
                            new RadarImageItem("BAF Live Weather Radar", finalUrl.toString()));
                    MAIN.post(() -> callback.onSuccess(new FetchResult(direct, now)));
                    return;
                }

                // Case 2: Parse HTML response for radar image URLs
                ResponseBody body = response.body();
                String html = body != null ? body.string() : "";
                List<RadarImageItem> extracted = extractRadarImages(html, finalUrl);

                if (extracted.isEmpty()) {
                    MAIN.post(() -> callback.onError(
                            "No direct radar image frame was exposed by met.baf.mil.bd/Radar. You can open the portal in your browser."));
                } else {
                    MAIN.post(() -> callback.onSuccess(new FetchResult(extracted, now)));
                }
            } catch (IOException e) {
                String msg = e.getLocalizedMessage() != null ? e.getLocalizedMessage() : "Unable to reach met.baf.mil.bd/Radar";
                MAIN.post(() -> callback.onError(msg));
            }
        });
    }

    private static List<RadarImageItem> extractRadarImages(String html, HttpUrl baseUrl) {
        if (html == null || html.isEmpty()) return new ArrayList<>();

        Map<String, ScoredImage> candidates = new LinkedHashMap<>();

        Matcher imgMatcher = IMG_TAG_PATTERN.matcher(html);
        while (imgMatcher.find()) {
            String tag = imgMatcher.group();
            Matcher srcMatcher = SRC_ATTR_PATTERN.matcher(tag);
            if (!srcMatcher.find()) continue;
            String rawSrc = srcMatcher.group(1);
            if (rawSrc == null || rawSrc.trim().isEmpty() || rawSrc.startsWith("data:")) continue;

            HttpUrl resolved = baseUrl.resolve(rawSrc.trim());
            if (resolved == null) continue;
            String url = resolved.toString();

            String alt = "";
            Matcher altMatcher = ALT_ATTR_PATTERN.matcher(tag);
            if (altMatcher.find() && altMatcher.group(1) != null) {
                alt = altMatcher.group(1).trim();
            }

            int score = scoreCandidate(url, alt);
            if (score > 0 && !candidates.containsKey(url)) {
                String label = !alt.isEmpty() ? alt : deriveLabelFromUrl(url);
                candidates.put(url, new ScoredImage(label, url, score));
            }
        }

        Matcher rawMatcher = RAW_IMG_URL_PATTERN.matcher(html);
        while (rawMatcher.find()) {
            String rawSrc = rawMatcher.group(1);
            if (rawSrc == null || rawSrc.trim().isEmpty()) continue;
            HttpUrl resolved = baseUrl.resolve(rawSrc.trim());
            if (resolved == null) continue;
            String url = resolved.toString();

            int score = scoreCandidate(url, "");
            if (score >= 20 && !candidates.containsKey(url)) {
                candidates.put(url, new ScoredImage(deriveLabelFromUrl(url), url, score));
            }
        }

        List<ScoredImage> sorted = new ArrayList<>(candidates.values());
        sorted.sort((a, b) -> Integer.compare(b.score, a.score));

        List<RadarImageItem> result = new ArrayList<>();
        if (sorted.size() >= 6) {
            // Images 1-5 on met.baf.mil.bd/Radar are non-radar chrome; image #6 (index 5) is the live radar image.
            ScoredImage sixth = sorted.get(5);
            result.add(new RadarImageItem("BAF Live Weather Radar", sixth.url));
        } else if (!sorted.isEmpty()) {
            ScoredImage last = sorted.get(sorted.size() - 1);
            result.add(new RadarImageItem("BAF Live Weather Radar", last.url));
        }
        return result;
    }

    private static int scoreCandidate(String url, String alt) {
        String lower = (url + " " + alt).toLowerCase(Locale.ROOT);
        // Filter out non-radar UI chrome
        if (lower.contains("favicon") || lower.contains("logo") || lower.contains("icon")
                || lower.contains("mujib") || lower.contains("gov_bd") || lower.contains("flag")
                || lower.contains("spinner") || lower.contains("loader") || lower.contains("avatar")
                || lower.contains(".svg")) {
            return 0;
        }
        int score = 10;
        if (lower.contains("radar")) score += 60;
        if (lower.contains("ppi") || lower.contains("cappi") || lower.contains("maxz")
                || lower.contains("echo") || lower.contains("composite") || lower.contains("doppler")) score += 45;
        if (lower.contains("dhaka") || lower.contains("jashore") || lower.contains("jessore")
                || lower.contains("chattogram") || lower.contains("chittagong") || lower.contains("cox")
                || lower.contains("rangpur") || lower.contains("khepupara") || lower.contains("moulvibazar")
                || lower.contains("sylhet") || lower.contains("matior") || lower.contains("matiur")) score += 35;
        if (lower.contains("gif") || lower.contains("loop") || lower.contains("anim")) score += 20;
        if (lower.contains("weather") || lower.contains("met") || lower.contains("rain") || lower.contains("cloud")) score += 15;
        return score;
    }

    private static String deriveLabelFromUrl(String url) {
        String lower = url.toLowerCase(Locale.ROOT);
        if (lower.contains("dhaka")) return "BAF Radar — Dhaka";
        if (lower.contains("jashore") || lower.contains("jessore") || lower.contains("matiur")) return "BAF Radar — Jashore";
        if (lower.contains("chattogram") || lower.contains("chittagong")) return "BAF Radar — Chattogram";
        if (lower.contains("cox")) return "BAF Radar — Cox's Bazar";
        if (lower.contains("rangpur")) return "BAF Radar — Rangpur";
        if (lower.contains("khepupara")) return "BAF Radar — Khepupara";
        if (lower.contains("sylhet") || lower.contains("moulvibazar")) return "BAF Radar — Sylhet / Moulvibazar";
        if (lower.contains("composite")) return "BAF Radar — Bangladesh Composite";
        return "BAF Live Weather Radar";
    }

    private static class ScoredImage {
        final String title;
        final String url;
        final int score;

        ScoredImage(String title, String url, int score) {
            this.title = title;
            this.url = url;
            this.score = score;
        }
    }
}
