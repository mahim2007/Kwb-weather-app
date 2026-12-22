package com.example.ui.splash;

import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;

import androidx.activity.EdgeToEdge;
import androidx.appcompat.app.AppCompatActivity;

import com.example.data.ai.AppCheckHelper;
import com.example.data.prefs.PreferencesManager;
import com.example.databinding.ActivitySplashBinding;
import com.example.ui.main.MainActivity;
import com.example.ui.onboarding.OnboardingActivity;

public class SplashActivity extends AppCompatActivity {

    private ActivitySplashBinding binding;
    private final Handler navHandler = new Handler(Looper.getMainLooper());
    private Runnable pendingNavRunnable;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        EdgeToEdge.enable(this);
        super.onCreate(savedInstanceState);
        AppCheckHelper.configureAppCheck(this, getIntent());
        PreferencesManager prefs = new PreferencesManager(this);
        prefs.syncOrApplySavedLanguage(this);
        binding = ActivitySplashBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        binding.cardLogo.setAlpha(0f);
        binding.cardLogo.setScaleX(0.88f);
        binding.cardLogo.setScaleY(0.88f);
        binding.cardLogo.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(450).start();

        pendingNavRunnable = () -> {
            if (isFinishing() || isDestroyed()) return;
            Intent next = prefs.isOnboardingDone()
                    ? new Intent(this, MainActivity.class)
                    : new Intent(this, OnboardingActivity.class);
            AppCheckHelper.forwardDebugTokenExtra(getIntent(), next);
            startActivity(next);
            finish();
        };
        navHandler.postDelayed(pendingNavRunnable, 900);
    }

    @Override
    protected void onDestroy() {
        if (pendingNavRunnable != null) {
            navHandler.removeCallbacks(pendingNavRunnable);
            pendingNavRunnable = null;
        }
        super.onDestroy();
    }
}
