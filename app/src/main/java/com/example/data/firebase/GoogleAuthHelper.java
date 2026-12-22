package com.example.data.firebase;

import android.app.Activity;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.credentials.ClearCredentialStateRequest;
import androidx.credentials.Credential;
import androidx.credentials.CredentialManager;
import androidx.credentials.CredentialManagerCallback;
import androidx.credentials.CustomCredential;
import androidx.credentials.GetCredentialRequest;
import androidx.credentials.GetCredentialResponse;
import androidx.credentials.exceptions.ClearCredentialException;
import androidx.credentials.exceptions.GetCredentialCancellationException;
import androidx.credentials.exceptions.GetCredentialException;

import com.example.R;
import com.example.data.ai.AiChatHistoryRepository;
import com.example.data.ai.AiQuotaManager;
import com.google.android.libraries.identity.googleid.GetGoogleIdOption;
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption;
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential;
import com.google.firebase.auth.AuthCredential;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.auth.GoogleAuthProvider;

import java.util.concurrent.Executors;

/**
 * Pure Java Google Sign-In helper using Jetpack Credential Manager.
 * Enforces one credential option per GetCredentialRequest (API 36 safety),
 * uses R.string.default_web_client_id generated from google-services.json,
 * and handles GetCredentialCancellationException cleanly.
 */
public final class GoogleAuthHelper {

    public interface AuthCallback {
        void onSuccess(FirebaseUser user);
        void onCancelled();
        void onError(String message);
    }

    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private GoogleAuthHelper() {}

    /**
     * Interactive sign-in triggered by a visible "Sign in with Google" button.
     */
    public static void signInInteractive(Activity activity, AuthCallback callback) {
        String clientId;
        try {
            clientId = activity.getString(R.string.default_web_client_id);
        } catch (Exception e) {
            callback.onError("Google Sign-In configuration missing (default_web_client_id).");
            return;
        }

        CredentialManager credentialManager = CredentialManager.create(activity);
        GetSignInWithGoogleOption option = new GetSignInWithGoogleOption.Builder(clientId).build();
        GetCredentialRequest request = new GetCredentialRequest.Builder()
                .addCredentialOption(option)
                .build();

        credentialManager.getCredentialAsync(
                activity,
                request,
                null,
                Executors.newSingleThreadExecutor(),
                new CredentialManagerCallback<GetCredentialResponse, GetCredentialException>() {
                    @Override
                    public void onResult(GetCredentialResponse result) {
                        handleCredentialResponse(activity.getApplicationContext(), result, callback);
                    }

                    @Override
                    public void onError(@NonNull GetCredentialException e) {
                        if (e instanceof GetCredentialCancellationException) {
                            Log.w("Auth", "Google Sign-In flow cancelled or dismissed: " + e.getMessage(), e);
                            MAIN.post(callback::onCancelled);
                        } else {
                            Log.e("Auth", "Google Sign-In failed", e);
                            String msg = e.getLocalizedMessage() != null ? e.getLocalizedMessage() : "Google Sign-In failed";
                            MAIN.post(() -> callback.onError(msg));
                        }
                    }
                }
        );
    }

    /**
     * Silent auto sign-in for returning authorized accounts on startup.
     */
    public static void attemptSilentSignIn(Activity activity, Runnable onSuccess, Runnable onUnauthenticated) {
        if (FirebaseAuth.getInstance().getCurrentUser() != null) {
            AiQuotaManager.syncFromCloud(activity.getApplicationContext(), null);
            onSuccess.run();
            return;
        }
        String clientId;
        try {
            clientId = activity.getString(R.string.default_web_client_id);
        } catch (Exception e) {
            onUnauthenticated.run();
            return;
        }

        CredentialManager credentialManager = CredentialManager.create(activity);
        GetGoogleIdOption googleIdOption = new GetGoogleIdOption.Builder()
                .setFilterByAuthorizedAccounts(true)
                .setServerClientId(clientId)
                .setAutoSelectEnabled(true)
                .build();

        GetCredentialRequest request = new GetCredentialRequest.Builder()
                .addCredentialOption(googleIdOption)
                .build();

        credentialManager.getCredentialAsync(
                activity,
                request,
                null,
                Executors.newSingleThreadExecutor(),
                new CredentialManagerCallback<GetCredentialResponse, GetCredentialException>() {
                    @Override
                    public void onResult(GetCredentialResponse result) {
                        handleCredentialResponse(activity.getApplicationContext(), result, new AuthCallback() {
                            @Override public void onSuccess(FirebaseUser user) { onSuccess.run(); }
                            @Override public void onCancelled() { onUnauthenticated.run(); }
                            @Override public void onError(String message) { onUnauthenticated.run(); }
                        });
                    }

                    @Override
                    public void onError(@NonNull GetCredentialException e) {
                        MAIN.post(onUnauthenticated);
                    }
                }
        );
    }

    private static void handleCredentialResponse(Context appCtx, GetCredentialResponse result, AuthCallback callback) {
        Credential cred = result.getCredential();
        if (cred instanceof CustomCredential
                && GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL.equals(cred.getType())) {
            try {
                GoogleIdTokenCredential googleCred = GoogleIdTokenCredential.createFrom(cred.getData());
                AuthCredential firebaseCred = GoogleAuthProvider.getCredential(googleCred.getIdToken(), null);
                FirebaseAuth.getInstance().signInWithCredential(firebaseCred)
                        .addOnSuccessListener(authResult -> {
                            FirebaseUser user = authResult.getUser();
                            AiQuotaManager.onAccountChanged(appCtx);
                            MAIN.post(() -> {
                                if (user != null) callback.onSuccess(user);
                                else callback.onError("Authentication completed without user profile.");
                            });
                        })
                        .addOnFailureListener(e -> {
                            Log.e("Auth", "Firebase signInWithCredential failed", e);
                            MAIN.post(() -> callback.onError(e.getLocalizedMessage() != null ? e.getLocalizedMessage() : "Firebase sign-in failed"));
                        });
            } catch (Exception e) {
                Log.e("Auth", "Failed to parse Google ID token", e);
                MAIN.post(() -> callback.onError("Invalid Google credential response."));
            }
        } else {
            MAIN.post(() -> callback.onError("Unexpected credential type."));
        }
    }

    public static void signOut(Context context, Runnable onComplete) {
        Context appCtx = context.getApplicationContext();
        CredentialManager credentialManager = CredentialManager.create(context);
        credentialManager.clearCredentialStateAsync(
                new ClearCredentialStateRequest(),
                null,
                Executors.newSingleThreadExecutor(),
                new CredentialManagerCallback<Void, ClearCredentialException>() {
                    @Override
                    public void onResult(Void result) {
                        FirebaseAuth.getInstance().signOut();
                        AiQuotaManager.onAccountChanged(appCtx);
                        AiChatHistoryRepository.clearLocalCacheOnSignOut(appCtx);
                        MAIN.post(onComplete);
                    }

                    @Override
                    public void onError(@NonNull ClearCredentialException e) {
                        Log.w("Auth", "Failed to clear credential state: " + e.getMessage());
                        FirebaseAuth.getInstance().signOut();
                        AiQuotaManager.onAccountChanged(appCtx);
                        AiChatHistoryRepository.clearLocalCacheOnSignOut(appCtx);
                        MAIN.post(onComplete);
                    }
                }
        );
    }
}
