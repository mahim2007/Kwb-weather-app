package com.example.data.model;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;

/**
 * Unified weather snapshot combining current conditions, hourly forecast (up to 48h),
 * daily forecast (up to 14 days), air quality, astronomy, and cache freshness metadata.
 */
public class WeatherSnapshot implements Serializable {

    public String locationName;
    public String adminArea;
    public String country;
    public double latitude;
    public double longitude;
    public String timezone;
    public String providerName;
    public long fetchedAtMillis;
    public boolean fromCache;
    public boolean stale;

    // Current metrics
    public double temperatureC;
    public double feelsLikeC;
    public double todayMaxC;
    public double todayMinC;
    public int weatherCode;
    public boolean dayTime;
    public int humidity;
    public double windSpeedKmh;
    public int windDirectionDeg;
    public double windGustKmh;
    public double pressureHpa;
    public double visibilityKm;
    public double uvIndex;
    public double dewPointC;
    public int cloudCover;
    public int cloudCoverLow;
    public double shortwaveRadiationWm2;
    public double directRadiationWm2;
    public double precipitationMm;

    // Physical fog, visibility & sunshine analysis
    public int fogSeverity; // 0=none, 1=mist/haze, 2=moderate fog, 3=dense fog
    public int fogClearHour = -1; // -1=none, 0..23=expected clearing hour, 24=persists all day
    public double todaySunshineHours;
    public double todayDaylightHours;
    public int todaySunshinePercent = -1; // 0..100, -1 if unavailable
    public String sunshineOutlookEn;
    public String sunshineOutlookBn;
    public String regionalFogEvidence;

    // Astronomy
    public String sunrise;
    public String sunset;
    public String moonrise;
    public String moonset;
    public String moonPhaseNameEn;
    public String moonPhaseNameBn;

    // Air Quality (nullable if unavailable)
    public Integer usAqi;
    public Double pm25;
    public Double pm10;
    public Double ozone;
    public Double no2;

    // Recorded synoptic station observation (Bangladesh hybrid calibration)
    public boolean hasRecordedStationData;
    public String recordedStationNameEn;
    public String recordedStationNameBn;
    public double recordedStationDistanceKm;
    public Double recordedLatestTempC;
    public Double recordedMaxTempC;
    public Double recordedMinTempC;
    public Double recordedRainfall24hMm;
    public Double recordedVisibilityKm;
    public Integer recordedWeatherCode;
    public Integer recordedCloudCoverPct;
    public long recordedObsAtMillis;
    public long recordedMaxAtMillis;
    public long recordedMinAtMillis;

    public List<HourlyPoint> hourly = new ArrayList<>();
    public List<DailyPoint> daily = new ArrayList<>();

    public static class HourlyPoint implements Serializable {
        public String isoTime;
        public double temperatureC;
        public double dewPointC;
        public int rainProbability;
        public double precipitationMm;
        public double windSpeedKmh;
        public int windDirectionDeg;
        public int humidity;
        public double uvIndex;
        public int cloudCover;
        public int cloudCoverLow;
        public double shortwaveRadiationWm2;
        public double directRadiationWm2;
        public double sunshineMinutes;
        public int weatherCode;
        public double visibilityKm;
        public int fogSeverity; // 0..3
    }

    public static class DailyPoint implements Serializable {
        public String isoDate;
        public int weatherCode;
        public double maxTempC;
        public double minTempC;
        public int rainProbabilityMax;
        public double precipitationSumMm;
        public double windSpeedMaxKmh;
        public double uvIndexMax;
        public int avgHumidity;
        public double sunshineHours;
        public int sunshinePercent = -1;
        public int fogSeverity; // 0..3
        public String sunrise;
        public String sunset;
        public boolean extendedUncertain;
    }
}
