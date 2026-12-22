package com.example.data.remote;

import com.example.data.model.WeatherApiModels;

import retrofit2.Call;
import retrofit2.http.GET;
import retrofit2.http.Query;

/**
 * Retrofit service interfaces for Open-Meteo Forecast, Air Quality, Geocoding,
 * Historical Archive, and RainViewer live radar APIs (all free, no API key required).
 */
public final class OpenMeteoServices {

    private OpenMeteoServices() {}

    public interface ForecastApi {
        @GET("v1/forecast")
        Call<WeatherApiModels.OpenMeteoForecastResponse> getForecast(
                @Query("latitude") double latitude,
                @Query("longitude") double longitude,
                @Query("current") String current,
                @Query("hourly") String hourly,
                @Query("daily") String daily,
                @Query("forecast_days") int forecastDays,
                @Query("timezone") String timezone
        );
    }

    public interface AirQualityApi {
        @GET("v1/air-quality")
        Call<WeatherApiModels.AirQualityResponse> getAirQuality(
                @Query("latitude") double latitude,
                @Query("longitude") double longitude,
                @Query("current") String current,
                @Query("timezone") String timezone
        );
    }

    public interface GeocodingApi {
        @GET("v1/search")
        Call<WeatherApiModels.GeocodingResponse> search(
                @Query("name") String name,
                @Query("count") int count,
                @Query("language") String language,
                @Query("format") String format
        );
    }

    public interface HistoricalApi {
        @GET("v1/archive")
        Call<WeatherApiModels.HistoricalArchiveResponse> getArchive(
                @Query("latitude") double latitude,
                @Query("longitude") double longitude,
                @Query("start_date") String startDate,
                @Query("end_date") String endDate,
                @Query("daily") String daily,
                @Query("timezone") String timezone
        );
    }

    public interface RainViewerApi {
        @GET("public/weather-maps.json")
        Call<WeatherApiModels.RainViewerResponse> getWeatherMaps();
    }
}
