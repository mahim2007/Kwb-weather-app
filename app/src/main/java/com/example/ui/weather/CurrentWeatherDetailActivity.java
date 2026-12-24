package com.example.ui.weather;

import android.os.Bundle;

import androidx.appcompat.app.AppCompatActivity;

import com.example.R;
import com.example.data.model.WeatherSnapshot;
import com.example.data.prefs.PreferencesManager;
import com.example.databinding.ActivityWeatherDetailBinding;
import com.example.domain.WeatherFormatter;
import com.example.ui.common.UiInsetsHelper;

import java.util.Locale;

public class CurrentWeatherDetailActivity extends AppCompatActivity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        ActivityWeatherDetailBinding binding = ActivityWeatherDetailBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        UiInsetsHelper.enableAndApplyInsets(this, binding.rootLayout);

        binding.toolbar.setNavigationOnClickListener(v -> finish());

        PreferencesManager prefs = new PreferencesManager(this);
        boolean isBn = prefs.isBengali();
        WeatherSnapshot s = (WeatherSnapshot) getIntent().getSerializableExtra("snapshot");
        if (s == null) {
            finish();
            return;
        }

        // Hero Header (strictly branded, zero third-party source leakage)
        binding.imgDetailIcon.setImageResource(!s.dayTime && (s.weatherCode == 0 || s.weatherCode == 1)
                ? R.drawable.ic_weather_moon
                : WeatherFormatter.weatherIconRes(s.weatherCode));
        String loc = s.locationName != null ? s.locationName : "";
        String country = s.country != null && !s.country.isEmpty() && !loc.equalsIgnoreCase(s.country)
                ? (", " + s.country) : "";
        binding.tvDetailLocation.setText(loc + country);
        binding.tvDetailSummary.setText(WeatherFormatter.formatTemp(s.temperatureC, prefs)
                + " • " + WeatherFormatter.weatherDescription(s.weatherCode, isBn));
        binding.tvDetailSource.setText(getString(R.string.brand_powered_by)
                + " • " + getString(R.string.wb_updated_short, WeatherFormatter.formatClockTime(s.fetchedAtMillis, prefs)));

        // Atmospheric Bento Cells
        binding.tvDFeels.setText(WeatherFormatter.formatTemp(s.feelsLikeC, prefs));
        binding.tvDHilo.setText(WeatherFormatter.formatTempNumber(s.todayMaxC, prefs)
                + " / " + WeatherFormatter.formatTempNumber(s.todayMinC, prefs));
        binding.tvDHumidity.setText(s.humidity + "%");
        binding.tvDDew.setText(WeatherFormatter.formatTemp(s.dewPointC, prefs));
        binding.tvDWind.setText(WeatherFormatter.formatWind(s.windSpeedKmh, prefs)
                + " • " + WeatherFormatter.compassDirection(s.windDirectionDeg, isBn));
        binding.tvDGust.setText(WeatherFormatter.formatWind(s.windGustKmh, prefs));
        binding.tvDPressure.setText(WeatherFormatter.formatPressure(s.pressureHpa, prefs));
        binding.tvDVisibility.setText(String.format(Locale.US, "%.1f km", s.visibilityKm));
        binding.tvDUv.setText(String.format(Locale.US, "%.1f • %s", s.uvIndex, WeatherFormatter.uvCategoryLabel(s.uvIndex, isBn)));
        binding.tvDCloudRain.setText(s.cloudCover + "% • " + String.format(Locale.US, "%.1f mm", s.precipitationMm));

        // Sun & Moon Astronomy
        binding.tvDSunrise.setText(WeatherFormatter.formatIsoTime(s.sunrise, prefs));
        binding.tvDSunset.setText(WeatherFormatter.formatIsoTime(s.sunset, prefs));
        binding.tvDMoonrise.setText(WeatherFormatter.formatRawClock(s.moonrise, prefs));
        binding.tvDMoonset.setText(WeatherFormatter.formatRawClock(s.moonset, prefs));
        String phase = isBn ? s.moonPhaseNameBn : s.moonPhaseNameEn;
        binding.tvDMoonPhase.setText(phase != null && !phase.isEmpty() ? phase : "--");

        // Air Quality Breakdown
        String na = isBn ? "তথ্য নেই" : "N/A";
        binding.tvDAqiPill.setText(WeatherFormatter.aqiCompactLabel(s.usAqi, isBn));
        binding.tvDPm25.setText(s.pm25 != null ? String.format(Locale.US, "%.1f µg/m³", s.pm25) : na);
        binding.tvDPm10.setText(s.pm10 != null ? String.format(Locale.US, "%.1f µg/m³", s.pm10) : na);
        binding.tvDOzone.setText(s.ozone != null ? String.format(Locale.US, "%.1f µg/m³", s.ozone) : na);
        binding.tvDNo2.setText(s.no2 != null ? String.format(Locale.US, "%.1f µg/m³", s.no2) : na);
    }
}
