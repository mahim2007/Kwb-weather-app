package com.example.data.firebase;

import android.util.Log;

import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.auth.UserInfo;
import com.google.firebase.firestore.FirebaseFirestoreException;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Mandatory structured JSON Firestore error logger conforming to
 * firebase-firestore-android observability guidelines.
 */
public final class FirestoreErrorHandler {

    public enum OperationType {
        CREATE("create"),
        UPDATE("update"),
        DELETE("delete"),
        LIST("list"),
        GET("get"),
        WRITE("write");

        public final String value;
        OperationType(String value) { this.value = value; }
    }

    private FirestoreErrorHandler() {}

    public static String handleFirestoreError(Throwable exception, OperationType operationType, String path) {
        Throwable rootError = exception;
        Throwable cursor = exception;
        while (cursor != null) {
            if (cursor instanceof FirebaseFirestoreException) {
                rootError = cursor;
                break;
            }
            cursor = cursor.getCause();
        }

        FirebaseUser currentUser = FirebaseAuth.getInstance().getCurrentUser();
        JSONArray providerArray = new JSONArray();
        if (currentUser != null) {
            for (UserInfo info : currentUser.getProviderData()) {
                try {
                    JSONObject p = new JSONObject();
                    p.put("providerId", info.getProviderId());
                    p.put("email", info.getEmail());
                    providerArray.put(p);
                } catch (Exception ignored) {}
            }
        }

        JSONObject errorInfo = new JSONObject();
        try {
            JSONObject authInfo = new JSONObject();
            authInfo.put("userId", currentUser != null ? currentUser.getUid() : JSONObject.NULL);
            authInfo.put("email", currentUser != null ? currentUser.getEmail() : JSONObject.NULL);
            authInfo.put("emailVerified", currentUser != null ? currentUser.isEmailVerified() : JSONObject.NULL);
            authInfo.put("tenantId", currentUser != null ? currentUser.getTenantId() : JSONObject.NULL);
            authInfo.put("providerInfo", providerArray);

            errorInfo.put("error", rootError != null && rootError.getMessage() != null
                    ? rootError.getMessage() : String.valueOf(rootError));
            errorInfo.put("operationType", operationType.value);
            errorInfo.put("path", path != null ? path : JSONObject.NULL);
            errorInfo.put("authInfo", authInfo);
        } catch (Exception ignored) {}

        String jsonString = errorInfo.toString();
        Log.e("FirestoreError", "Firestore Error: " + jsonString);
        return jsonString;
    }
}
