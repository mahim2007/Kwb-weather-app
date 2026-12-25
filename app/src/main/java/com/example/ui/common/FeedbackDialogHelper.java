package com.example.ui.common;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;

import com.example.BuildConfig;
import com.example.R;
import com.example.data.firebase.FirestoreRepository;
import com.example.data.prefs.PreferencesManager;
import com.google.android.material.chip.ChipGroup;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.textfield.TextInputEditText;

/**
 * Reusable Material 3 In-App Bug Report & User Feedback dialog.
 * Captures category, message, and auto-attached device/OS/app diagnostics,
 * saving directly to Firestore (/feedback_reports) for signed-in users or via email fallback for guests.
 */
public final class FeedbackDialogHelper {

    private FeedbackDialogHelper() {}

    public static void show(@NonNull Context context) {
        PreferencesManager prefs = new PreferencesManager(context);
        boolean isBn = prefs.isBengali();
        String activeLoc = prefs.getActiveLocationName();

        View view = LayoutInflater.from(context).inflate(R.layout.dialog_feedback, null);
        ChipGroup chipGroup = view.findViewById(R.id.chip_group_feedback_cat);
        TextInputEditText etMsg = view.findViewById(R.id.et_feedback_message);
        TextView tvDiag = view.findViewById(R.id.tv_feedback_diagnostics);

        String diagText = "v" + BuildConfig.VERSION_NAME
                + " • Android " + Build.VERSION.RELEASE
                + " • " + Build.MANUFACTURER + " " + Build.MODEL
                + " • " + activeLoc;
        tvDiag.setText((isBn ? "অটো ডায়াগনস্টিকস: " : "Auto-attached diagnostics: ") + diagText);

        androidx.appcompat.app.AlertDialog dialog = new MaterialAlertDialogBuilder(context)
                .setTitle(R.string.feedback_dialog_title)
                .setView(view)
                .setNegativeButton(R.string.btn_cancel, null)
                .setPositiveButton(R.string.feedback_submit_btn, null)
                .create();

        dialog.setOnShowListener(d -> {
            android.widget.Button positive = dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE);
            positive.setOnClickListener(v -> {
                String text = etMsg.getText() != null ? etMsg.getText().toString().trim() : "";
                if (text.length() < 5) {
                    etMsg.setError(context.getString(R.string.feedback_too_short));
                    return;
                }
                int checkedId = chipGroup.getCheckedChipId();
                String category = "GENERAL";
                if (checkedId == R.id.chip_fb_bug) category = "BUG";
                else if (checkedId == R.id.chip_fb_data) category = "DATA_ACCURACY";
                else if (checkedId == R.id.chip_fb_feature) category = "FEATURE";

                FirestoreRepository repo = new FirestoreRepository(context);
                if (!repo.isSignedIn()) {
                    dialog.dismiss();
                    sendEmailFallback(context, category, text, diagText);
                    return;
                }

                positive.setEnabled(false);
                positive.setText(R.string.feedback_submitting);
                final String finalCategory = category;
                repo.submitUserFeedback(category, text, activeLoc, new FirestoreRepository.Callback<String>() {
                    @Override
                    public void onSuccess(String docId) {
                        dialog.dismiss();
                        Toast.makeText(context, R.string.feedback_sent_success, Toast.LENGTH_LONG).show();
                    }

                    @Override
                    public void onError(String message) {
                        positive.setEnabled(true);
                        positive.setText(R.string.feedback_submit_btn);
                        Toast.makeText(context, R.string.feedback_email_fallback_toast, Toast.LENGTH_SHORT).show();
                        dialog.dismiss();
                        sendEmailFallback(context, finalCategory, text, diagText);
                    }
                });
            });
        });

        dialog.show();
    }

    private static void sendEmailFallback(@NonNull Context context,
                                          @NonNull String category,
                                          @NonNull String message,
                                          @NonNull String diagnostics) {
        Intent email = new Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:info@kaktarua.org"));
        email.putExtra(Intent.EXTRA_SUBJECT, "[Kaktarua " + category + "] App Feedback");
        email.putExtra(Intent.EXTRA_TEXT, message + "\n\n---\nDiagnostics: " + diagnostics);
        try {
            context.startActivity(Intent.createChooser(email, context.getString(R.string.feedback_dialog_title)));
        } catch (Exception e) {
            Toast.makeText(context, "info@kaktarua.org", Toast.LENGTH_LONG).show();
        }
    }
}
