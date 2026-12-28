package com.example.ui.profile;

import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;

import com.example.BuildConfig;
import com.example.R;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

/**
 * Displays the Developer Profile modal card ("ডেভেলপার পরিচিতি") for Md Mahim
 * inside the Profile tab's Management & Preferences section.
 */
public final class DeveloperProfileDialogHelper {

    private static final String DEVELOPER_FACEBOOK_URL = "https://facebook.com/m.mahim2007";

    private DeveloperProfileDialogHelper() {}

    public static void show(@NonNull Context context) {
        View view = LayoutInflater.from(context).inflate(R.layout.dialog_developer_profile, null);

        TextView tvVersionPill = view.findViewById(R.id.tv_dev_version_pill);
        MaterialButton btnFacebook = view.findViewById(R.id.btn_dev_facebook);
        MaterialButton btnClose = view.findViewById(R.id.btn_dev_close);

        tvVersionPill.setText("WeatherBird v" + BuildConfig.VERSION_NAME);

        AlertDialog dialog = new MaterialAlertDialogBuilder(context)
                .setView(view)
                .setCancelable(true)
                .create();

        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        }

        btnFacebook.setOnClickListener(v -> {
            try {
                Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(DEVELOPER_FACEBOOK_URL));
                context.startActivity(intent);
            } catch (Exception e) {
                Toast.makeText(context, DEVELOPER_FACEBOOK_URL, Toast.LENGTH_SHORT).show();
            }
        });

        btnClose.setOnClickListener(v -> dialog.dismiss());
        dialog.show();
    }
}
