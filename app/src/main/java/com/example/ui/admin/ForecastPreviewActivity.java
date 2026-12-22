package com.example.ui.admin;

import android.os.Bundle;

import androidx.appcompat.app.AppCompatActivity;

import com.example.R;
import com.example.data.model.CloudModels;
import com.example.databinding.ActivityForecastPreviewBinding;
import com.example.ui.common.UiInsetsHelper;

import java.util.Locale;

public class ForecastPreviewActivity extends AppCompatActivity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        ActivityForecastPreviewBinding binding = ActivityForecastPreviewBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        UiInsetsHelper.enableAndApplyInsets(this, binding.rootLayout);

        binding.toolbar.setNavigationOnClickListener(v -> finish());

        CloudModels.ManualForecast f = (CloudModels.ManualForecast) getIntent().getSerializableExtra("forecast");
        if (f == null) {
            finish();
            return;
        }

        binding.tvPrevBadge.setText(f.overrideAutomated
                ? getString(R.string.override_active_badge)
                : getString(R.string.meteorologist_forecast_badge));
        binding.tvPrevTitle.setText(f.title);
        binding.tvPrevMeta.setText(f.scopeType + " • " + f.targetLocation + " • Date: " + f.forecastDate);
        binding.tvPrevBody.setText(f.description);

        String metrics = String.format(Locale.US,
                "Condition: %s\nTemperature Range: %.0f°C – %.0f°C\nRain Probability: %d%% (Est. %.1f mm)\nWind Speed: %.0f km/h\nThunderstorm Probability: %d%%",
                f.weatherCondition, f.minTemp, f.maxTemp, f.rainProbability, f.rainfallEstimateMm, f.windSpeedKmh, f.thunderstormProbability);
        if (f.hazardsSummary != null && !f.hazardsSummary.isEmpty()) {
            metrics += "\nHazards: " + f.hazardsSummary;
        }
        if (f.overrideAutomated && f.overrideReason != null && !f.overrideReason.isEmpty()) {
            metrics += "\nOverride Rationale: " + f.overrideReason;
        }
        binding.tvPrevMetrics.setText(metrics);
    }
}
