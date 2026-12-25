package com.example.util;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.example.data.model.WeatherSnapshot;
import com.example.data.prefs.PreferencesManager;
import com.example.domain.WeatherFormatter;

import java.util.Locale;
import java.util.UUID;

/**
 * Native Bengali & English voice read-aloud helper (Android TextToSpeech — zero permissions, works offline).
 * Designed especially for rural farmers and everyday users to hear live weather briefings and AI replies.
 */
public final class WeatherVoiceHelper {

    private static final String TAG = "WeatherVoiceHelper";
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    public interface VoiceStateListener {
        void onSpeakingChanged(boolean speaking);
        void onError(@NonNull String message);
    }

    private final Context appCtx;
    @Nullable private TextToSpeech tts;
    private boolean initialized = false;
    private boolean speaking = false;
    @Nullable private String pendingText;
    private boolean pendingIsBn = true;
    @Nullable private VoiceStateListener listener;

    public WeatherVoiceHelper(@NonNull Context context) {
        this.appCtx = context.getApplicationContext();
    }

    public boolean isSpeaking() {
        return speaking;
    }

    public void setListener(@Nullable VoiceStateListener listener) {
        this.listener = listener;
    }

    public void speak(@NonNull String rawText, boolean isBn) {
        String clean = sanitizeForSpeech(rawText, isBn);
        if (clean.isEmpty()) return;

        if (tts == null) {
            pendingText = clean;
            pendingIsBn = isBn;
            initTts();
            return;
        }
        if (!initialized) {
            pendingText = clean;
            pendingIsBn = isBn;
            return;
        }
        speakInternal(clean, isBn);
    }

    public void stop() {
        pendingText = null;
        if (tts != null) {
            try {
                tts.stop();
            } catch (Exception ignored) {
            }
        }
        notifySpeaking(false);
    }

    public void shutdown() {
        stop();
        if (tts != null) {
            try {
                tts.shutdown();
            } catch (Exception ignored) {
            }
            tts = null;
        }
        initialized = false;
        listener = null;
    }

    private void initTts() {
        try {
            tts = new TextToSpeech(appCtx, status -> {
                if (status == TextToSpeech.SUCCESS && tts != null) {
                    initialized = true;
                    tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                        @Override
                        public void onStart(String utteranceId) {
                            notifySpeaking(true);
                        }

                        @Override
                        public void onDone(String utteranceId) {
                            notifySpeaking(false);
                        }

                        @Override
                        public void onError(String utteranceId) {
                            notifySpeaking(false);
                        }
                    });
                    if (pendingText != null) {
                        String text = pendingText;
                        boolean bn = pendingIsBn;
                        pendingText = null;
                        speakInternal(text, bn);
                    }
                } else {
                    initialized = false;
                    notifySpeaking(false);
                    notifyError(pendingIsBn
                            ? "এই ফোনে বাংলা ভয়েস ইঞ্জিন পাওয়া যায়নি।"
                            : "Voice engine is unavailable on this device.");
                }
            });
        } catch (Exception e) {
            Log.w(TAG, "TTS init failed", e);
            notifySpeaking(false);
            notifyError(pendingIsBn
                    ? "ভয়েস চালু করা যায়নি।"
                    : "Unable to start voice playback.");
        }
    }

    private void speakInternal(@NonNull String text, boolean isBn) {
        if (tts == null) return;
        try {
            if (isBn) {
                int res = tts.setLanguage(new Locale("bn", "BD"));
                if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
                    res = tts.setLanguage(new Locale("bn", "IN"));
                }
                if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
                    tts.setLanguage(new Locale("bn"));
                }
                tts.setSpeechRate(0.95f);
            } else {
                int res = tts.setLanguage(Locale.US);
                if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
                    tts.setLanguage(Locale.getDefault());
                }
                tts.setSpeechRate(1.0f);
            }
            String utteranceId = "kaktarua_voice_" + UUID.randomUUID();
            notifySpeaking(true);
            int code = tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, utteranceId);
            if (code != TextToSpeech.SUCCESS) {
                notifySpeaking(false);
                notifyError(isBn
                        ? "ভয়েস প্লে করা যায়নি। ফোনের Speech Services চালু আছে কিনা দেখুন।"
                        : "Unable to play voice briefing on this device.");
            }
        } catch (Exception e) {
            Log.w(TAG, "TTS speak failed", e);
            notifySpeaking(false);
        }
    }

    private void notifySpeaking(boolean isSpeakingNow) {
        this.speaking = isSpeakingNow;
        VoiceStateListener l = this.listener;
        if (l != null) {
            MAIN.post(() -> l.onSpeakingChanged(isSpeakingNow));
        }
    }

    private void notifyError(@NonNull String msg) {
        VoiceStateListener l = this.listener;
        if (l != null) {
            MAIN.post(() -> l.onError(msg));
        }
    }

    /**
     * Builds a warm, natural spoken Bengali/English live weather briefing for farmers & general users.
     */
    @NonNull
    public static String buildSpokenWeatherBriefing(@NonNull WeatherSnapshot s, @NonNull PreferencesManager prefs) {
        boolean isBn = prefs.isBengali();
        String city = s.locationName != null ? s.locationName : (isBn ? "আপনার এলাকা" : "your area");
        String condition = WeatherFormatter.weatherDescription(s.weatherCode, isBn);
        long temp = Math.round("F".equals(prefs.getTempUnit()) ? (s.temperatureC * 9.0 / 5.0 + 32.0) : s.temperatureC);
        long maxT = Math.round("F".equals(prefs.getTempUnit()) ? (s.todayMaxC * 9.0 / 5.0 + 32.0) : s.todayMaxC);
        long minT = Math.round("F".equals(prefs.getTempUnit()) ? (s.todayMinC * 9.0 / 5.0 + 32.0) : s.todayMinC);
        int rainChance = (s.daily != null && !s.daily.isEmpty()) ? s.daily.get(0).rainProbabilityMax : 0;
        long windKmh = Math.round(s.windSpeedKmh);

        if (isBn) {
            String unitWord = "F".equals(prefs.getTempUnit()) ? "ডিগ্রি ফারেনহাইট" : "ডিগ্রি সেলসিয়াস";
            StringBuilder sb = new StringBuilder();
            sb.append("কাকতাড়ুয়া আবহাওয়া বার্তা। ")
                    .append(city).append(" এলাকায় এখন ").append(condition)
                    .append("। বর্তমান তাপমাত্রা ").append(temp).append(" ").append(unitWord)
                    .append("। আজ সর্বোচ্চ তাপমাত্রা ").append(maxT)
                    .append(" এবং সর্বনিম্ন ").append(minT).append(" ডিগ্রি হতে পারে। ")
                    .append("বাতাসের আর্দ্রতা ").append(s.humidity).append(" শতাংশ, এবং বাতাসের গতি ঘণ্টায় ")
                    .append(windKmh).append(" কিলোমিটার। ");
            if (rainChance >= 50) {
                sb.append("আজ বৃষ্টির সম্ভাবনা ").append(rainChance)
                        .append(" শতাংশ। বাইরে বের হলে ছাতা সাথে রাখুন এবং জমির কাটা ফসল নিরাপদ স্থানে রাখুন।");
            } else if (rainChance >= 25) {
                sb.append("আজ হালকা বৃষ্টির সম্ভাবনা ").append(rainChance).append(" শতাংশ।");
            } else {
                sb.append("আজ বৃষ্টির সম্ভাবনা কম। কৃষি ও দৈনন্দিন কাজের জন্য আবহাওয়া অনুকূলে রয়েছে।");
            }
            return sb.toString();
        } else {
            String unitWord = "F".equals(prefs.getTempUnit()) ? "degrees Fahrenheit" : "degrees Celsius";
            StringBuilder sb = new StringBuilder();
            sb.append("Kaktarua Weather update for ").append(city).append(". ")
                    .append("Currently ").append(condition)
                    .append(" at ").append(temp).append(" ").append(unitWord)
                    .append(". Today's high is ").append(maxT)
                    .append(" and low is ").append(minT)
                    .append(". Humidity is ").append(s.humidity)
                    .append(" percent with wind around ").append(windKmh).append(" kilometers per hour. ");
            if (rainChance >= 50) {
                sb.append("Rain probability is ").append(rainChance)
                        .append(" percent today, so carry an umbrella and protect harvested crops.");
            } else {
                sb.append("Rain chance is ").append(rainChance)
                        .append(" percent. Conditions look favorable for travel and fieldwork.");
            }
            return sb.toString();
        }
    }

    @NonNull
    public static String sanitizeForSpeech(@Nullable String raw) {
        return sanitizeForSpeech(raw, true);
    }

    @NonNull
    public static String sanitizeForSpeech(@Nullable String raw, boolean isBn) {
        if (raw == null) return "";
        String degC = isBn ? " ডিগ্রি সেলসিয়াস " : " degrees Celsius ";
        String degF = isBn ? " ডিগ্রি ফারেনহাইট " : " degrees Fahrenheit ";
        String cleaned = raw
                .replace("**", "")
                .replace("__", "")
                .replace("*", "")
                .replace("#", "")
                .replace("`", "")
                .replace("•", ", ")
                .replace("°C", degC)
                .replace("°F", degF)
                .replaceAll("\\s+", " ")
                .trim();
        if (cleaned.length() > 1600) {
            cleaned = cleaned.substring(0, 1600);
        }
        return cleaned;
    }
}
