package com.example.util;

import android.app.Activity;
import android.content.Intent;
import android.util.Log;

import androidx.activity.result.ActivityResult;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.IntentSenderRequest;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.android.gms.auth.api.identity.GetPhoneNumberHintIntentRequest;
import com.google.android.gms.auth.api.identity.Identity;
import com.google.android.gms.common.api.ApiException;

/**
 * Zero-permission helper for Google Play Services Phone Number Hint API.
 * Never requests READ_PHONE_STATE or READ_PHONE_NUMBERS — 100% Google Play Policy compliant.
 */
public final class PhoneNumberHintHelper {

    private static final String TAG = "PhoneNumberHintHelper";

    public interface LaunchCallback {
        void onLaunched();
        /**
         * Called when Play Services cannot offer a SIM number hint (e.g. Wi-Fi tablet, no SIM,
         * or Play Services unavailable) vs transient failure.
         */
        void onUnavailable(boolean noSimOrUnsupported, @NonNull String reason);
    }

    private PhoneNumberHintHelper() {}

    public static void requestPhoneHint(
            @NonNull Activity activity,
            @NonNull ActivityResultLauncher<IntentSenderRequest> launcher,
            @NonNull LaunchCallback callback
    ) {
        try {
            GetPhoneNumberHintIntentRequest request = GetPhoneNumberHintIntentRequest.builder().build();
            Identity.getSignInClient(activity)
                    .getPhoneNumberHintIntent(request)
                    .addOnSuccessListener(pendingIntent -> {
                        try {
                            IntentSenderRequest senderRequest =
                                    new IntentSenderRequest.Builder(pendingIntent.getIntentSender()).build();
                            launcher.launch(senderRequest);
                            callback.onLaunched();
                        } catch (Exception e) {
                            Log.w(TAG, "Failed to launch Phone Number Hint IntentSender", e);
                            callback.onUnavailable(true, "Unable to launch SIM picker.");
                        }
                    })
                    .addOnFailureListener(e -> {
                        Log.w(TAG, "Phone Number Hint unavailable: " + e.getMessage(), e);
                        boolean noSimOrUnsupported = isNoSimOrUnsupported(e);
                        String msg = e.getLocalizedMessage() != null ? e.getLocalizedMessage() : "No SIM phone number found.";
                        callback.onUnavailable(noSimOrUnsupported, msg);
                    });
        } catch (Exception e) {
            Log.w(TAG, "Phone Number Hint initialization failed", e);
            callback.onUnavailable(true, "Google Play Services Phone Hint unavailable.");
        }
    }

    @Nullable
    public static String extractPhoneNumber(@NonNull Activity activity, @Nullable ActivityResult result) {
        if (result == null || result.getResultCode() != Activity.RESULT_OK) {
            return null;
        }
        Intent data = result.getData();
        if (data == null) return null;
        try {
            String raw = Identity.getSignInClient(activity).getPhoneNumberFromIntent(data);
            return normalizePhoneNumber(raw);
        } catch (Exception e) {
            Log.w(TAG, "Failed to extract phone number from hint intent", e);
            return null;
        }
    }

    @Nullable
    public static String normalizePhoneNumber(@Nullable String raw) {
        if (raw == null) return null;
        String cleaned = raw.trim().replaceAll("[\\s\\-()]", "");
        if (cleaned.isEmpty()) return null;
        // Preserve leading '+' if present, keep digits only otherwise
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < cleaned.length(); i++) {
            char c = cleaned.charAt(i);
            if (c == '+' && sb.length() == 0) {
                sb.append(c);
            } else if (Character.isDigit(c)) {
                sb.append(c);
            }
        }
        String normalized = sb.toString();
        if (normalized.length() < 6) return null;
        if (normalized.length() > 24) {
            normalized = normalized.substring(0, 24);
        }
        return normalized;
    }

    /**
     * Strictly validates a phone number entered ONLY when Google Play Services reports that no
     * SIM MSISDN is stored/verified on the device. Rejects dummy/short inputs and normalizes
     * Bangladesh numbers (01[3-9]XXXXXXXX) into canonical +8801XXXXXXXXX format.
     */
    @Nullable
    public static String validateFallbackPhoneNumber(@Nullable String raw) {
        String normalized = normalizePhoneNumber(raw);
        if (normalized == null) return null;

        // Bangladesh local 11-digit format: 01[3-9]XXXXXXXX -> +8801[3-9]XXXXXXXX
        if (normalized.matches("^01[3-9][0-9]{8}$")) {
            return "+88" + normalized;
        }
        // Bangladesh 8801[3-9]XXXXXXXX without '+' -> +8801[3-9]XXXXXXXX
        if (normalized.matches("^8801[3-9][0-9]{8}$")) {
            return "+" + normalized;
        }
        // Bangladesh canonical +8801[3-9]XXXXXXXX
        if (normalized.matches("^\\+8801[3-9][0-9]{8}$")) {
            return normalized;
        }
        // Valid international E.164 number (+ followed by 8 to 15 digits, first non-zero)
        if (normalized.matches("^\\+[1-9][0-9]{7,14}$")) {
            return normalized;
        }
        return null;
    }

    private static boolean isNoSimOrUnsupported(Exception e) {
        if (e instanceof ApiException) {
            int code = ((ApiException) e).getStatusCode();
            // 16 = CANCELED / "No phone number is found on this device"
            // 17 = API_NOT_CONNECTED, 10 = DEVELOPER_ERROR, 8 = INTERNAL_ERROR
            if (code == 16 || code == 17 || code == 10 || code == 8) {
                return true;
            }
        }
        String msg = e.getMessage();
        if (msg == null) return true;
        String lower = msg.toLowerCase();
        return lower.contains("no phone")
                || lower.contains("not found")
                || lower.contains("unavailable")
                || lower.contains("not supported")
                || lower.contains("16:");
    }
}
