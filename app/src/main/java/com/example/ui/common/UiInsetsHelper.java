package com.example.ui.common;

import android.app.Activity;
import android.view.View;

import androidx.activity.ComponentActivity;
import androidx.activity.EdgeToEdge;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

/**
 * Shared Edge-to-Edge WindowInsets helper for Material 3 Activities.
 */
public final class UiInsetsHelper {

    private UiInsetsHelper() {}

    public static void enableAndApplyInsets(ComponentActivity activity, View rootView) {
        EdgeToEdge.enable(activity);
        if (rootView != null) {
            ViewCompat.setOnApplyWindowInsetsListener(rootView, (v, insets) -> {
                Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
                v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
                return insets;
            });
        }
    }
}
