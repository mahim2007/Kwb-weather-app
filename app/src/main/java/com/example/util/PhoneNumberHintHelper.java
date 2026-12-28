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
import com.google.android.gms.common.ConnectionResult;
import com.google.android.gms.common.GoogleApiAvailability;
import com.google.android.gms.common.api.ApiException;
import com.google.android.gms.common.api.CommonStatusCodes;

/**
 * Zero-permission helper for Google Play Services Phone Number Hint API.
 * Never requests READ_PHONE_STATE or READ_PHONE_NUMBERS — 100% Google Play Policy compliant.
 */
public final class PhoneNumberHintHelper {

    private static final String TAG = "PhoneNumberHintHelper";

    public enum UnavailableReason {
        /** Play Services confirmed no SIM MSISDN / verified device phone number is stored on this device. */
        NO_SIM_NUMBER_ON_DEVICE,
        /** Google Play Services is missing, disabled, or outdated. */
        PLAY_SERVICES_UNAVAILABLE,
        /** Transient error / interrupted launch; user can safely retry. */
        TRANSIENT_FAILURE
    }

    public interface LaunchCallback {
        void onLaunched();
        void onUnavailable(@NonNull UnavailableReason reason, @NonNull String detail);
    }

    private PhoneNumberHintHelper() {}

    public static void requestPhoneHint(
            @NonNull Activity activity,
            @NonNull ActivityResultLauncher<IntentSenderRequest> launcher,
            @NonNull LaunchCallback callback
    ) {
        if (activity.isFinishing() || activity.isDestroyed()) {
            return;
        }

        int playStatus = GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(activity);
        if (playStatus != ConnectionResult.SUCCESS) {
            Log.w(TAG, "Google Play Services unavailable for Phone Number Hint: status=" + playStatus);
            callback.onUnavailable(
                    UnavailableReason.PLAY_SERVICES_UNAVAILABLE,
                    "Google Play Services unavailable (code " + playStatus + ")"
            );
            return;
        }

        try {
            GetPhoneNumberHintIntentRequest request = GetPhoneNumberHintIntentRequest.builder().build();
            Identity.getSignInClient(activity)
                    .getPhoneNumberHintIntent(request)
                    .addOnSuccessListener(activity, pendingIntent -> {
                        if (activity.isFinishing() || activity.isDestroyed()) {
                            return;
                        }
                        if (pendingIntent == null) {
                            callback.onUnavailable(
                                    UnavailableReason.NO_SIM_NUMBER_ON_DEVICE,
                                    "Empty Phone Number Hint PendingIntent."
                            );
                            return;
                        }
                        try {
                            IntentSenderRequest senderRequest =
                                    new IntentSenderRequest.Builder(pendingIntent).build();
                            launcher.launch(senderRequest);
                            callback.onLaunched();
                        } catch (Exception e) {
                            Log.w(TAG, "Failed to launch Phone Number Hint IntentSender", e);
                            callback.onUnavailable(
                                    UnavailableReason.TRANSIENT_FAILURE,
                                    "Unable to launch SIM number picker."
                            );
                        }
                    })
                    .addOnFailureListener(activity, e -> {
                        if (activity.isFinishing() || activity.isDestroyed()) {
                            return;
                        }
                        Log.w(TAG, "Phone Number Hint unavailable: " + e.getMessage(), e);
                        UnavailableReason reason = classifyFailure(e);
                        String msg = e.getLocalizedMessage() != null
                                ? e.getLocalizedMessage()
                                : "No SIM phone number found on this device.";
                        callback.onUnavailable(reason, msg);
                    });
        } catch (Exception e) {
            Log.w(TAG, "Phone Number Hint initialization failed", e);
            callback.onUnavailable(
                    UnavailableReason.PLAY_SERVICES_UNAVAILABLE,
                    "Google Play Services Phone Hint unavailable."
            );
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
            return canonicalizeHintNumber(raw);
        } catch (Exception e) {
            Log.w(TAG, "Failed to extract phone number from hint intent", e);
            return null;
        }
    }

    @Nullable
    private static String canonicalizeHintNumber(@Nullable String raw) {
        String normalized = normalizePhoneNumber(raw);
        if (normalized == null) return null;
        if (normalized.matches("^01[3-9][0-9]{8}$")) {
            return "+88" + normalized;
        }
        if (normalized.matches("^8801[3-9][0-9]{8}$")) {
            return "+" + normalized;
        }
        if (normalized.matches("^\\+8801[3-9][0-9]{8}$")) {
            return normalized;
        }
        if (normalized.length() >= 8 && normalized.length() <= 24) {
            return normalized;
        }
        return null;
    }

    @Nullable
    public static String normalizePhoneNumber(@Nullable String raw) {
        if (raw == null) return null;
        String cleaned = raw.trim().replaceAll("[\\s\\-()]", "");
        if (cleaned.isEmpty()) return null;
        // Preserve leading '+' if present, keep digits only otherwise (also map Bengali digits if typed)
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < cleaned.length(); i++) {
            char c = cleaned.charAt(i);
            if (c == '+' && sb.length() == 0) {
                sb.append(c);
            } else if (c >= '0' && c <= '9') {
                sb.append(c);
            } else if (c >= '০' && c <= '৯') {
                sb.append((char) ('0' + (c - '০')));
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
     * Authoritative check for whether a persisted/hydrated phone number is genuinely valid.
     */
    public static boolean isValidStoredPhoneNumber(@Nullable String phone) {
        String normalized = normalizePhoneNumber(phone);
        if (normalized == null) return false;
        String digitsOnly = normalized.startsWith("+") ? normalized.substring(1) : normalized;
        if (digitsOnly.length() < 8 || digitsOnly.length() > 16) return false;
        return !isObviouslyFakeNumber(digitsOnly);
    }

    private static boolean isObviouslyFakeNumber(@NonNull String digitsOnly) {
        // Check last 8 subscriber digits for repeated single digit (e.g. 01700000000, 01711111111) or trivial sequence
        String tail = digitsOnly.length() >= 8 ? digitsOnly.substring(digitsOnly.length() - 8) : digitsOnly;
        if (tail.matches("^([0-9])\\1{7}$")) {
            return true;
        }
        return "12345678".equals(tail) || "87654321".equals(tail) || "01234567".equals(tail);
    }

    /**
     * Strictly validates a phone number entered when Google Play Services Phone Number Hint is
     * unavailable or cannot supply the user's active SIM on their device. Rejects dummy/short
     * inputs and normalizes Bangladesh numbers (01[3-9]XXXXXXXX) into canonical +8801XXXXXXXXX format.
     */
    @Nullable
    public static String validateFallbackPhoneNumber(@Nullable String raw) {
        String normalized = normalizePhoneNumber(raw);
        if (normalized == null) return null;

        // Bangladesh local 11-digit format: 01[3-9]XXXXXXXX -> +8801[3-9]XXXXXXXX
        if (normalized.matches("^01[3-9][0-9]{8}$")) {
            return isObviouslyFakeNumber(normalized) ? null : "+88" + normalized;
        }
        // Bangladesh 8801[3-9]XXXXXXXX without '+' -> +8801[3-9]XXXXXXXX
        if (normalized.matches("^8801[3-9][0-9]{8}$")) {
            return isObviouslyFakeNumber(normalized) ? null : "+" + normalized;
        }
        // Bangladesh canonical +8801[3-9]XXXXXXXX
        if (normalized.matches("^\\+8801[3-9][0-9]{8}$")) {
            return isObviouslyFakeNumber(normalized.substring(1)) ? null : normalized;
        }
        // Valid international E.164 number (+ followed by 8 to 15 digits, first non-zero)
        if (normalized.matches("^\\+[1-9][0-9]{7,14}$")) {
            return isObviouslyFakeNumber(normalized.substring(1)) ? null : normalized;
        }
        return null;
    }

    @NonNull
    private static UnavailableReason classifyFailure(@Nullable Exception e) {
        if (e == null) {
            return UnavailableReason.TRANSIENT_FAILURE;
        }
        String msg = e.getMessage();
        String lower = msg != null ? msg.toLowerCase() : "";

        // Play Services explicitly returns status 16 ("16: No phone number is found on this device.")
        // when the SIM EF_MSISDN slot is empty and no Play Services verified number exists.
        if (lower.contains("no phone") || lower.contains("not found") || lower.contains("no hint")) {
            return UnavailableReason.NO_SIM_NUMBER_ON_DEVICE;
        }

        if (e instanceof ApiException) {
            int code = ((ApiException) e).getStatusCode();
            if (code == CommonStatusCodes.CANCELED) {
                // Status 16 without "no phone" text can still mean empty SIM MSISDN on some OEMs
                return UnavailableReason.NO_SIM_NUMBER_ON_DEVICE;
            }
            if (code == CommonStatusCodes.API_NOT_CONNECTED
                    || code == CommonStatusCodes.DEVELOPER_ERROR
                    || code == CommonStatusCodes.SERVICE_VERSION_UPDATE_REQUIRED
                    || code == CommonStatusCodes.SERVICE_DISABLED) {
                return UnavailableReason.PLAY_SERVICES_UNAVAILABLE;
            }
            if (code == CommonStatusCodes.INTERNAL_ERROR
                    || code == CommonStatusCodes.TIMEOUT
                    || code == CommonStatusCodes.INTERRUPTED) {
                return UnavailableReason.TRANSIENT_FAILURE;
            }
        }

        if (lower.contains("unavailable") || lower.contains("not supported")) {
            return UnavailableReason.PLAY_SERVICES_UNAVAILABLE;
        }
        return UnavailableReason.NO_SIM_NUMBER_ON_DEVICE;
    }
}
