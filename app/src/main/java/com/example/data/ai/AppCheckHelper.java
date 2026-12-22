package com.example.data.ai;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.example.BuildConfig;
import com.example.R;
import com.google.firebase.FirebaseApp;
import com.google.firebase.appcheck.FirebaseAppCheck;
import com.google.firebase.appcheck.debug.DebugAppCheckProviderFactory;
import com.google.firebase.appcheck.recaptcha.RecaptchaAppCheckProviderFactory;

/**
 * Configures Firebase App Check before any Firebase AI Logic or backend calls.
 *
 * - Debug/Emulator harness launches (BuildConfig.DEBUG == true AND FIREBASE_APPCHECK_DEBUG_TOKEN
 *   injected via Intent extra or previously persisted from the harness): persists the debug token
 *   synchronously with .commit() and installs DebugAppCheckProviderFactory.
 * - Real-device installs (Release APK/AAB AND sideloaded Debug APK without a harness debug token):
 *   installs RecaptchaAppCheckProviderFactory using the provisioned recaptcha_site_key so genuine
 *   Android phones attest cleanly without failing on an unregistered random debug UUID.
 */
public final class AppCheckHelper {

    private static final String TAG = "AppCheckInit";
    public static final String DEBUG_TOKEN_EXTRA = "FIREBASE_APPCHECK_DEBUG_TOKEN";
    private static final String DEBUG_STORE_PREFIX = "com.google.firebase.appcheck.debug.store.";
    private static final String DEBUG_SECRET_KEY = "com.google.firebase.appcheck.debug.DEBUG_SECRET";
    private static final String META_PREFS = "kaktarua_appcheck_meta";
    private static final String KEY_HAS_INJECTED_DEBUG_TOKEN = "has_injected_debug_token";
    private static final String RECAPTCHA_SITE_KEY_RES = "recaptcha_site_key";

    private static volatile boolean sProviderInstalled = false;
    private static volatile String sActiveProvider = "NONE";

    private AppCheckHelper() {}

    public static synchronized void configureAppCheck(@NonNull Context context, @Nullable Intent intent) {
        try {
            Context appCtx = context.getApplicationContext();
            if (FirebaseApp.getApps(appCtx).isEmpty()) {
                FirebaseApp.initializeApp(appCtx);
            }

            if (BuildConfig.DEBUG) {
                String persistenceKey = FirebaseApp.getInstance().getPersistenceKey();
                SharedPreferences sdkPrefs = appCtx.getSharedPreferences(
                        DEBUG_STORE_PREFIX + persistenceKey,
                        Context.MODE_PRIVATE
                );
                SharedPreferences metaPrefs = appCtx.getSharedPreferences(META_PREFS, Context.MODE_PRIVATE);

                String debugToken = intent != null ? intent.getStringExtra(DEBUG_TOKEN_EXTRA) : null;
                boolean hasNewInjectedToken = debugToken != null && !debugToken.trim().isEmpty();

                if (hasNewInjectedToken) {
                    // CRITICAL: Synchronous commit() ensures the debug secret is persisted
                    // before DebugAppCheckProviderFactory reads it.
                    sdkPrefs.edit()
                            .putString(DEBUG_SECRET_KEY, debugToken.trim())
                            .commit();
                    metaPrefs.edit()
                            .putBoolean(KEY_HAS_INJECTED_DEBUG_TOKEN, true)
                            .commit();
                    Log.d(TAG, "App Check debug secret configured from launch intent.");
                }

                boolean hasHarnessDebugToken = hasNewInjectedToken
                        || (metaPrefs.getBoolean(KEY_HAS_INJECTED_DEBUG_TOKEN, false)
                        && sdkPrefs.getString(DEBUG_SECRET_KEY, null) != null);

                if (hasHarnessDebugToken) {
                    if (!sProviderInstalled || !"DEBUG".equals(sActiveProvider)) {
                        FirebaseAppCheck.getInstance().installAppCheckProviderFactory(
                                DebugAppCheckProviderFactory.getInstance()
                        );
                        sProviderInstalled = true;
                        sActiveProvider = "DEBUG";
                        Log.d(TAG, "DebugAppCheckProviderFactory installed.");
                    }
                    return;
                }

                // Sideloaded debug APK on a physical phone (no harness debug token):
                // Use real reCAPTCHA Enterprise attestation instead of an unregistered random debug UUID.
                if (!sProviderInstalled) {
                    if (installRecaptchaProvider(appCtx)) {
                        sProviderInstalled = true;
                        sActiveProvider = "RECAPTCHA";
                        return;
                    }
                    FirebaseAppCheck.getInstance().installAppCheckProviderFactory(
                            DebugAppCheckProviderFactory.getInstance()
                    );
                    sProviderInstalled = true;
                    sActiveProvider = "DEBUG_FALLBACK";
                    Log.w(TAG, "recaptcha_site_key unavailable; fell back to DebugAppCheckProviderFactory.");
                }
            } else {
                if (sProviderInstalled) return;
                if (installRecaptchaProvider(appCtx)) {
                    sProviderInstalled = true;
                    sActiveProvider = "RECAPTCHA";
                }
            }
        } catch (Exception e) {
            Log.e(TAG, "Failed to initialize Firebase App Check", e);
        }
    }

    public static void ensureInitialized(@NonNull Context context) {
        if (!sProviderInstalled) {
            configureAppCheck(context, null);
        }
    }

    public static String getActiveProviderName() {
        return sActiveProvider;
    }

    private static boolean installRecaptchaProvider(@NonNull Context context) {
        String siteKey = resolveRecaptchaSiteKey(context);
        if (siteKey == null || siteKey.trim().isEmpty()) {
            Log.e(TAG, "recaptcha_site_key string resource is missing or blank.");
            return false;
        }
        FirebaseAppCheck.getInstance().installAppCheckProviderFactory(
                RecaptchaAppCheckProviderFactory.getInstance(siteKey.trim())
        );
        Log.d(TAG, "RecaptchaAppCheckProviderFactory installed.");
        return true;
    }

    @Nullable
    private static String resolveRecaptchaSiteKey(@NonNull Context context) {
        try {
            int resId = context.getResources().getIdentifier(
                    RECAPTCHA_SITE_KEY_RES, "string", context.getPackageName());
            if (resId != 0) {
                String value = context.getString(resId);
                if (value != null && !value.trim().isEmpty()) {
                    return value.trim();
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "Failed dynamic lookup of recaptcha_site_key", e);
        }
        try {
            String direct = context.getString(R.string.recaptcha_site_key);
            if (direct != null && !direct.trim().isEmpty()) {
                return direct.trim();
            }
        } catch (Exception e) {
            Log.w(TAG, "Failed direct R.string.recaptcha_site_key lookup", e);
        }
        return null;
    }

    public static void forwardDebugTokenExtra(@Nullable Intent source, @Nullable Intent target) {
        if (source == null || target == null) return;
        String token = source.getStringExtra(DEBUG_TOKEN_EXTRA);
        if (token != null && !token.trim().isEmpty()) {
            target.putExtra(DEBUG_TOKEN_EXTRA, token);
        }
    }
}
