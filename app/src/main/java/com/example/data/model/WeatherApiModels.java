package com.example.data.model;

import com.google.gson.annotations.SerializedName;
import java.util.List;

/**
 * Retrofit + Gson DTO models for Open-Meteo Forecast, Air Quality, Geocoding,
 * Historical Archive, and RainViewer Radar APIs.
 */
public final class WeatherApiModels {

    private WeatherApiModels() {}

    public static class OpenMeteoForecastResponse {
        @SerializedName("latitude") public double latitude;
        @SerializedName("longitude") public double longitude;
        @SerializedName("timezone") public String timezone;
        @SerializedName("current") public CurrentData current;
        @SerializedName("hourly") public HourlyData hourly;
        @SerializedName("daily") public DailyData daily;
    }

    public static class CurrentData {
        @SerializedName("time") public String time;
        @SerializedName("temperature_2m") public double temperature2m;
        @SerializedName("relative_humidity_2m") public int relativeHumidity2m;
        @SerializedName("dew_point_2m") public Double dewPoint2m;
        @SerializedName("apparent_temperature") public double apparentTemperature;
        @SerializedName("is_day") public int isDay;
        @SerializedName("precipitation") public double precipitation;
        @SerializedName("weather_code") public int weatherCode;
        @SerializedName("cloud_cover") public int cloudCover;
        @SerializedName("cloud_cover_low") public Integer cloudCoverLow;
        @SerializedName("shortwave_radiation") public Double shortwaveRadiation;
        @SerializedName("direct_radiation") public Double directRadiation;
        @SerializedName("pressure_msl") public double pressureMsl;
        @SerializedName("wind_speed_10m") public double windSpeed10m;
        @SerializedName("wind_direction_10m") public int windDirection10m;
        @SerializedName("wind_gusts_10m") public double windGusts10m;
    }

    public static class HourlyData {
        @SerializedName("time") public List<String> time;
        @SerializedName("temperature_2m") public List<Double> temperature2m;
        @SerializedName("relative_humidity_2m") public List<Integer> relativeHumidity2m;
        @SerializedName("dew_point_2m") public List<Double> dewPoint2m;
        @SerializedName("precipitation_probability") public List<Integer> precipitationProbability;
        @SerializedName("precipitation") public List<Double> precipitation;
        @SerializedName("weather_code") public List<Integer> weatherCode;
        @SerializedName("visibility") public List<Double> visibility;
        @SerializedName("wind_speed_10m") public List<Double> windSpeed10m;
        @SerializedName("wind_direction_10m") public List<Integer> windDirection10m;
        @SerializedName("uv_index") public List<Double> uvIndex;
        @SerializedName("cloud_cover") public List<Integer> cloudCover;
        @SerializedName("cloud_cover_low") public List<Integer> cloudCoverLow;
        @SerializedName("shortwave_radiation") public List<Double> shortwaveRadiation;
        @SerializedName("direct_radiation") public List<Double> directRadiation;
        @SerializedName("sunshine_duration") public List<Double> sunshineDuration;
    }

    public static class DailyData {
        @SerializedName("time") public List<String> time;
        @SerializedName("weather_code") public List<Integer> weatherCode;
        @SerializedName("temperature_2m_max") public List<Double> temperature2mMax;
        @SerializedName("temperature_2m_min") public List<Double> temperature2mMin;
        @SerializedName("sunrise") public List<String> sunrise;
        @SerializedName("sunset") public List<String> sunset;
        @SerializedName("daylight_duration") public List<Double> daylightDuration;
        @SerializedName("sunshine_duration") public List<Double> sunshineDuration;
        @SerializedName("uv_index_max") public List<Double> uvIndexMax;
        @SerializedName("precipitation_sum") public List<Double> precipitationSum;
        @SerializedName("precipitation_probability_max") public List<Integer> precipitationProbabilityMax;
        @SerializedName("wind_speed_10m_max") public List<Double> windSpeed10mMax;
    }

    public static class AirQualityResponse {
        @SerializedName("current") public AirQualityCurrent current;
    }

    public static class AirQualityCurrent {
        @SerializedName("us_aqi") public Integer usAqi;
        @SerializedName("european_aqi") public Integer europeanAqi;
        @SerializedName("pm2_5") public Double pm25;
        @SerializedName("pm10") public Double pm10;
        @SerializedName("ozone") public Double ozone;
        @SerializedName("nitrogen_dioxide") public Double nitrogenDioxide;
    }

    public static class GeocodingResponse {
        @SerializedName("results") public List<GeocodingResult> results;
    }

    public static class GeocodingResult {
        @SerializedName("id") public long id;
        @SerializedName("name") public String name;
        @SerializedName("latitude") public double latitude;
        @SerializedName("longitude") public double longitude;
        @SerializedName("country") public String country;
        @SerializedName("country_code") public String countryCode;
        @SerializedName("admin1") public String admin1;
        @SerializedName("admin2") public String admin2;
        @SerializedName("admin3") public String admin3;
        @SerializedName("population") public Long population;
    }

    public static class HistoricalArchiveResponse {
        @SerializedName("daily") public ArchiveDaily daily;
    }

    public static class ArchiveDaily {
        @SerializedName("time") public List<String> time;
        @SerializedName("weather_code") public List<Integer> weatherCode;
        @SerializedName("temperature_2m_max") public List<Double> temperature2mMax;
        @SerializedName("temperature_2m_min") public List<Double> temperature2mMin;
        @SerializedName("precipitation_sum") public List<Double> precipitationSum;
        @SerializedName("wind_speed_10m_max") public List<Double> windSpeed10mMax;
    }

    public static class RainViewerResponse {
        @SerializedName("host") public String host;
        @SerializedName("radar") public RainViewerRadar radar;
    }

    public static class RainViewerRadar {
        @SerializedName("past") public List<RainViewerFrame> past;
        @SerializedName("nowcast") public List<RainViewerFrame> nowcast;
    }

    public static class RainViewerFrame {
        @SerializedName("time") public long time;
        @SerializedName("path") public String path;
    }
}
