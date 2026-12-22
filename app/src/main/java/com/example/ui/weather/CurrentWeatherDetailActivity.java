package com.example.ui.weather;

import android.os.Bundle;

import androidx.appcompat.app.AppCompatActivity;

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

        binding.tvDetailLocation.setText(s.locationName + ", " + s.country);
        binding.tvDetailSummary.setText(WeatherFormatter.formatTemp(s.temperatureC, prefs)
                + " • " + WeatherFormatter.weatherDescription(s.weatherCode, isBn));
        binding.tvDetailSource.setText("Source: " + s.providerName
                + " • Updated: " + WeatherFormatter.formatClockTime(s.fetchedAtMillis, prefs));

        String metrics = "Feels Like: " + WeatherFormatter.formatTemp(s.feelsLikeC, prefs)
                + "\nToday High / Low: " + WeatherFormatter.formatTemp(s.todayMaxC, prefs) + " / " + WeatherFormatter.formatTemp(s.todayMinC, prefs)
                + "\nHumidity: " + s.humidity + "%"
                + "\nDew Point: " + WeatherFormatter.formatTemp(s.dewPointC, prefs)
                + "\nWind Speed: " + WeatherFormatter.formatWind(s.windSpeedKmh, prefs) + " (" + WeatherFormatter.compassDirection(s.windDirectionDeg, isBn) + ", " + s.windDirectionDeg + "°)"
                + "\nWind Gusts: " + WeatherFormatter.formatWind(s.windGustKmh, prefs)
                + "\nAtmospheric Pressure: " + WeatherFormatter.formatPressure(s.pressureHpa, prefs)
                + "\nVisibility: " + String.format(Locale.US, "%.1f km", s.visibilityKm)
                + "\nUV Index: " + String.format(Locale.US, "%.1f", s.uvIndex)
                + "\nCloud Cover: " + s.cloudCover + "%"
                + "\nCurrent Precipitation: " + String.format(Locale.US, "%.1f mm", s.precipitationMm);
        binding.tvMetricsBody.setText(metrics);

        String astro = "Sunrise: " + WeatherFormatter.formatIsoTime(s.sunrise, prefs)
                + "\nSunset: " + WeatherFormatter.formatIsoTime(s.sunset, prefs)
                + "\nMoonrise (approx.): " + WeatherFormatter.formatRawClock(s.moonrise, prefs)
                + "\nMoonset (approx.): " + WeatherFormatter.formatRawClock(s.moonset, prefs)
                + "\nLunar Phase: " + (isBn ? s.moonPhaseNameBn : s.moonPhaseNameEn);
        binding.tvAstronomyBody.setText(astro);

        String aqi = "US AQI: " + WeatherFormatter.aqiLabel(s.usAqi, isBn)
                + "\nPM2.5: " + (s.pm25 != null ? String.format(Locale.US, "%.1f µg/m³", s.pm25) : "Unavailable")
                + "\nPM10: " + (s.pm10 != null ? String.format(Locale.US, "%.1f µg/m³", s.pm10) : "Unavailable")
                + "\nOzone (O₃): " + (s.ozone != null ? String.format(Locale.US, "%.1f µg/m³", s.ozone) : "Unavailable")
                + "\nNitrogen Dioxide (NO₂): " + (s.no2 != null ? String.format(Locale.US, "%.1f µg/m³", s.no2) : "Unavailable");
        binding.tvAqiBody.setText(aqi);
    }
}
