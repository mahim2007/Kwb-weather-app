package com.example.ui.special;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;

import com.example.databinding.ActivityEmergencyGuideBinding;
import com.example.ui.common.UiInsetsHelper;

/**
 * 100% Offline Disaster Survival Guide & 1-Tap Bangladesh National Emergency Helplines.
 * Uses zero-permission Intent.ACTION_DIAL so users can instantly reach 999, 1090, 16123, 333, and 16163
 * even during total internet blackouts during cyclones or severe storms.
 */
public class EmergencyGuideActivity extends AppCompatActivity {

    private ActivityEmergencyGuideBinding binding;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityEmergencyGuideBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        UiInsetsHelper.enableAndApplyInsets(this, binding.rootLayout);

        binding.toolbar.setNavigationOnClickListener(v -> finish());

        // 1-Tap Dialers (zero CALL_PHONE permission required)
        binding.rowCall999.setOnClickListener(v -> openDialer("999"));
        binding.rowCall1090.setOnClickListener(v -> openDialer("1090"));
        binding.rowCall16123.setOnClickListener(v -> openDialer("16123"));
        binding.rowCall333.setOnClickListener(v -> openDialer("333"));
        binding.rowCall16163.setOnClickListener(v -> openDialer("16163"));

        // Expand/collapse survival checklists cleanly
        binding.cardGuideLightning.setOnClickListener(v -> toggleVisibility(binding.tvGuideLightningBody));
        binding.cardGuideCyclone.setOnClickListener(v -> toggleVisibility(binding.tvGuideCycloneBody));
        binding.cardGuideFlood.setOnClickListener(v -> toggleVisibility(binding.tvGuideFloodBody));
        binding.cardGuideHeatCold.setOnClickListener(v -> toggleVisibility(binding.tvGuideHeatColdBody));
    }

    private void openDialer(@NonNull String number) {
        Intent dial = new Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + number));
        startActivity(dial);
    }

    private void toggleVisibility(@NonNull View target) {
        target.setVisibility(target.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE);
    }
}
