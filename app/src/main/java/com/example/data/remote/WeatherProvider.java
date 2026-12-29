package com.example.data.remote;

import com.example.data.model.WeatherApiModels;
import com.example.data.model.WeatherSnapshot;

import java.io.IOException;
import java.util.List;

/**
 * Provider abstraction layer allowing Kaktarua WeatherBird to support Open-Meteo today
 * and plug in additional weather data providers cleanly via configuration.
 */
public interface WeatherProvider {

    String getProviderName();

    String getEndpointUrl();

    boolean isApiKeyRequired();

    WeatherSnapshot fetchForecast(String locationName, String adminArea, String country, double lat, double lon) throws IOException;

    List<WeatherApiModels.GeocodingResult> searchLocations(String query, String language) throws IOException;

    WeatherApiModels.HistoricalArchiveResponse fetchHistoricalWeather(double lat, double lon, String startDate, String endDate) throws IOException;

    String fetchLatestRainViewerTileTemplate() throws IOException;

    ProviderHealth getHealthStatus();

    class ProviderHealth {
        public final String providerName;
        public final String endpoint;
        public final long lastSuccessMillis;
        public final int errorCount;
        public final String lastError;

        public ProviderHealth(String providerName, String endpoint, long lastSuccessMillis, int errorCount, String lastError) {
            this.providerName = providerName;
            this.endpoint = endpoint;
            this.lastSuccessMillis = lastSuccessMillis;
            this.errorCount = errorCount;
            this.lastError = lastError;
        }
    }
}
