package com.example.data.remote;

import com.example.data.model.WeatherApiModels;
import com.example.data.model.WeatherSnapshot;
import com.example.domain.WeatherFormatter;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import okhttp3.OkHttpClient;
import okhttp3.logging.HttpLoggingInterceptor;
import retrofit2.Response;
import retrofit2.Retrofit;
import retrofit2.converter.gson.GsonConverterFactory;

/**
 * Concrete WeatherProvider implementation backed by Open-Meteo (Forecast, Air Quality,
 * Geocoding, Historical Archive) and RainViewer (live precipitation radar tiles).
 */
public class OpenMeteoProvider implements WeatherProvider {

    public static final String FORECAST_BASE_URL = "https://api.open-meteo.com/";
    public static final String AQI_BASE_URL = "https://air-quality-api.open-meteo.com/";
    public static final String GEOCODING_BASE_URL = "https://geocoding-api.open-meteo.com/";
    public static final String ARCHIVE_BASE_URL = "https://archive-api.open-meteo.com/";
    public static final String RAINVIEWER_BASE_URL = "https://api.rainviewer.com/";

    private static final String CURRENT_PARAMS =
            "temperature_2m,relative_humidity_2m,dew_point_2m,apparent_temperature,is_day,precipitation," +
            "weather_code,cloud_cover,cloud_cover_low,shortwave_radiation,direct_radiation," +
            "pressure_msl,wind_speed_10m,wind_direction_10m,wind_gusts_10m";

    private static final String HOURLY_PARAMS =
            "temperature_2m,relative_humidity_2m,dew_point_2m,precipitation_probability," +
            "precipitation,weather_code,visibility,wind_speed_10m,wind_direction_10m,uv_index," +
            "cloud_cover,cloud_cover_low,shortwave_radiation,direct_radiation,sunshine_duration";

    private static final String DAILY_PARAMS =
            "weather_code,temperature_2m_max,temperature_2m_min,sunrise,sunset," +
            "daylight_duration,sunshine_duration,uv_index_max," +
            "precipitation_sum,precipitation_probability_max,wind_speed_10m_max";

    private static final String AQI_PARAMS = "us_aqi,european_aqi,pm2_5,pm10,ozone,nitrogen_dioxide";

    private final OpenMeteoServices.ForecastApi forecastApi;
    private final OpenMeteoServices.AirQualityApi airQualityApi;
    private final OpenMeteoServices.GeocodingApi geocodingApi;
    private final OpenMeteoServices.HistoricalApi historicalApi;
    private final OpenMeteoServices.RainViewerApi rainViewerApi;

    private final AtomicLong lastSuccessMillis = new AtomicLong(0L);
    private final AtomicInteger errorCount = new AtomicInteger(0);
    private volatile String lastError = "None";

    private final java.util.concurrent.ExecutorService parallelPool =
            java.util.concurrent.Executors.newFixedThreadPool(2);

    public OpenMeteoProvider() {
        HttpLoggingInterceptor logging = new HttpLoggingInterceptor();
        logging.setLevel(HttpLoggingInterceptor.Level.BASIC);

        OkHttpClient client = new OkHttpClient.Builder()
                .connectTimeout(8, TimeUnit.SECONDS)
                .readTimeout(10, TimeUnit.SECONDS)
                .writeTimeout(8, TimeUnit.SECONDS)
                .retryOnConnectionFailure(true)
                .addInterceptor(chain -> chain.proceed(
                        chain.request().newBuilder()
                                .header("Cache-Control", "no-cache")
                                .build()))
                .addInterceptor(logging)
                .build();

        forecastApi = createRetrofit(FORECAST_BASE_URL, client).create(OpenMeteoServices.ForecastApi.class);
        airQualityApi = createRetrofit(AQI_BASE_URL, client).create(OpenMeteoServices.AirQualityApi.class);
        geocodingApi = createRetrofit(GEOCODING_BASE_URL, client).create(OpenMeteoServices.GeocodingApi.class);
        historicalApi = createRetrofit(ARCHIVE_BASE_URL, client).create(OpenMeteoServices.HistoricalApi.class);
        rainViewerApi = createRetrofit(RAINVIEWER_BASE_URL, client).create(OpenMeteoServices.RainViewerApi.class);
    }

    private Retrofit createRetrofit(String baseUrl, OkHttpClient client) {
        return new Retrofit.Builder()
                .baseUrl(baseUrl)
                .client(client)
                .addConverterFactory(GsonConverterFactory.create())
                .build();
    }

    @Override
    public String getProviderName() {
        return "Open-Meteo (ECMWF / GFS)";
    }

    @Override
    public String getEndpointUrl() {
        return FORECAST_BASE_URL + "v1/forecast";
    }

    @Override
    public boolean isApiKeyRequired() {
        return false;
    }

    @Override
    public WeatherSnapshot fetchForecast(String locationName, String adminArea, String country, double lat, double lon) throws IOException {
        IOException lastEx = null;
        for (int attempt = 0; attempt < 2; attempt++) {
            java.util.concurrent.Future<WeatherApiModels.AirQualityResponse> aqiFuture = parallelPool.submit(() -> {
                try {
                    Response<WeatherApiModels.AirQualityResponse> aqiCall = airQualityApi
                            .getAirQuality(lat, lon, AQI_PARAMS, "auto")
                            .execute();
                    return aqiCall.isSuccessful() ? aqiCall.body() : null;
                } catch (Exception ignored) {
                    return null;
                }
            });
            try {
                Response<WeatherApiModels.OpenMeteoForecastResponse> resp = forecastApi
                        .getForecast(lat, lon, CURRENT_PARAMS, HOURLY_PARAMS, DAILY_PARAMS, 14, "auto")
                        .execute();

                if (!resp.isSuccessful() || resp.body() == null || resp.body().current == null) {
                    aqiFuture.cancel(true);
                    throw new IOException("Weather service unavailable (HTTP " + resp.code() + ")");
                }

                WeatherApiModels.AirQualityResponse aqiResp = null;
                try {
                    // AQI ran in parallel; wait briefly so refresh finishes quickly
                    aqiResp = aqiFuture.get(1200L, TimeUnit.MILLISECONDS);
                } catch (Exception ignored) {
                    aqiFuture.cancel(true);
                }

                WeatherSnapshot snapshot = mapToSnapshot(locationName, adminArea, country, lat, lon, resp.body(), aqiResp);
                lastSuccessMillis.set(System.currentTimeMillis());
                return snapshot;
            } catch (IOException ex) {
                aqiFuture.cancel(true);
                lastEx = ex;
                errorCount.incrementAndGet();
                lastError = ex.getMessage() != null ? ex.getMessage() : "Network error";
            }
        }
        throw lastEx != null ? lastEx : new IOException("Unable to fetch weather data");
    }

    private WeatherSnapshot mapToSnapshot(String locationName,
                                          String adminArea,
                                          String country,
                                          double lat,
                                          double lon,
                                          WeatherApiModels.OpenMeteoForecastResponse body,
                                          WeatherApiModels.AirQualityResponse aqiResp) {
        WeatherSnapshot s = new WeatherSnapshot();
        s.locationName = locationName;
        s.adminArea = adminArea;
        s.country = country;
        s.latitude = lat;
        s.longitude = lon;
        s.timezone = body.timezone != null ? body.timezone : "Asia/Dhaka";
        s.providerName = "Kaktarua WeatherBird";
        s.fetchedAtMillis = System.currentTimeMillis();
        s.fromCache = false;
        s.stale = false;

        WeatherApiModels.CurrentData c = body.current;
        s.temperatureC = c.temperature2m;
        s.feelsLikeC = c.apparentTemperature;
        s.weatherCode = c.weatherCode;
        s.dayTime = c.isDay == 1;
        s.humidity = c.relativeHumidity2m;
        s.windSpeedKmh = c.windSpeed10m;
        s.windDirectionDeg = c.windDirection10m;
        s.windGustKmh = c.windGusts10m;
        s.pressureHpa = c.pressureMsl;
        s.cloudCover = c.cloudCover;
        s.cloudCoverLow = c.cloudCoverLow != null ? c.cloudCoverLow : 0;
        s.shortwaveRadiationWm2 = c.shortwaveRadiation != null ? c.shortwaveRadiation : 0.0;
        s.directRadiationWm2 = c.directRadiation != null ? c.directRadiation : 0.0;
        s.precipitationMm = c.precipitation;

        // Current hourly index match for visibility, dew point, low cloud, radiation, UV index
        int currentHourIdx = 0;
        if (body.hourly != null && body.hourly.time != null && c.time != null) {
            String prefix = c.time.length() >= 13 ? c.time.substring(0, 13) : c.time;
            for (int i = 0; i < body.hourly.time.size(); i++) {
                if (body.hourly.time.get(i).startsWith(prefix)) {
                    currentHourIdx = i;
                    break;
                }
            }
            s.visibilityKm = safeDouble(body.hourly.visibility, currentHourIdx, 10000.0) / 1000.0;
            s.dewPointC = c.dewPoint2m != null
                    ? c.dewPoint2m
                    : safeDouble(body.hourly.dewPoint2m, currentHourIdx, s.temperatureC - 4.0);
            s.uvIndex = safeDouble(body.hourly.uvIndex, currentHourIdx, 0.0);
            if (c.cloudCoverLow == null) {
                s.cloudCoverLow = safeInt(body.hourly.cloudCoverLow, currentHourIdx, 0);
            }
            if (c.shortwaveRadiation == null) {
                s.shortwaveRadiationWm2 = safeDouble(body.hourly.shortwaveRadiation, currentHourIdx, 0.0);
            }
            if (c.directRadiation == null) {
                s.directRadiationWm2 = safeDouble(body.hourly.directRadiation, currentHourIdx, 0.0);
            }

            int maxHours = Math.min(body.hourly.time.size(), currentHourIdx + 48);
            for (int i = currentHourIdx; i < maxHours; i++) {
                WeatherSnapshot.HourlyPoint hp = new WeatherSnapshot.HourlyPoint();
                hp.isoTime = body.hourly.time.get(i);
                hp.temperatureC = safeDouble(body.hourly.temperature2m, i, s.temperatureC);
                hp.dewPointC = safeDouble(body.hourly.dewPoint2m, i, hp.temperatureC - 4.0);
                hp.rainProbability = safeInt(body.hourly.precipitationProbability, i, 0);
                hp.precipitationMm = safeDouble(body.hourly.precipitation, i, 0.0);
                hp.windSpeedKmh = safeDouble(body.hourly.windSpeed10m, i, 0.0);
                hp.windDirectionDeg = safeInt(body.hourly.windDirection10m, i, 0);
                hp.humidity = safeInt(body.hourly.relativeHumidity2m, i, s.humidity);
                hp.uvIndex = safeDouble(body.hourly.uvIndex, i, 0.0);
                hp.cloudCover = safeInt(body.hourly.cloudCover, i, 0);
                hp.cloudCoverLow = safeInt(body.hourly.cloudCoverLow, i, 0);
                hp.shortwaveRadiationWm2 = safeDouble(body.hourly.shortwaveRadiation, i, 0.0);
                hp.directRadiationWm2 = safeDouble(body.hourly.directRadiation, i, 0.0);
                hp.sunshineMinutes = safeDouble(body.hourly.sunshineDuration, i, 0.0) / 60.0;
                hp.weatherCode = safeInt(body.hourly.weatherCode, i, 0);
                hp.visibilityKm = safeDouble(body.hourly.visibility, i, 10000.0) / 1000.0;
                s.hourly.add(hp);
            }
        }

        if (body.daily != null && body.daily.time != null && !body.daily.time.isEmpty()) {
            s.todayMaxC = safeDouble(body.daily.temperature2mMax, 0, s.temperatureC + 3);
            s.todayMinC = safeDouble(body.daily.temperature2mMin, 0, s.temperatureC - 3);
            s.sunrise = safeString(body.daily.sunrise, 0, "--:--");
            s.sunset = safeString(body.daily.sunset, 0, "--:--");
            double daylightSec0 = safeDouble(body.daily.daylightDuration, 0, 38520.0);
            double sunshineSec0 = safeDouble(body.daily.sunshineDuration, 0, -1.0);
            s.todayDaylightHours = Math.round((daylightSec0 / 3600.0) * 10.0) / 10.0;
            if (sunshineSec0 >= 0.0) {
                s.todaySunshineHours = Math.round((sunshineSec0 / 3600.0) * 10.0) / 10.0;
                s.todaySunshinePercent = (int) Math.round((sunshineSec0 / Math.max(1.0, daylightSec0)) * 100.0);
                s.todaySunshinePercent = Math.max(0, Math.min(100, s.todaySunshinePercent));
            }

            for (int i = 0; i < body.daily.time.size(); i++) {
                WeatherSnapshot.DailyPoint dp = new WeatherSnapshot.DailyPoint();
                dp.isoDate = body.daily.time.get(i);
                dp.weatherCode = safeInt(body.daily.weatherCode, i, 0);
                dp.maxTempC = safeDouble(body.daily.temperature2mMax, i, s.temperatureC);
                dp.minTempC = safeDouble(body.daily.temperature2mMin, i, s.temperatureC);
                dp.rainProbabilityMax = safeInt(body.daily.precipitationProbabilityMax, i, 0);
                dp.precipitationSumMm = safeDouble(body.daily.precipitationSum, i, 0.0);
                dp.windSpeedMaxKmh = safeDouble(body.daily.windSpeed10mMax, i, 0.0);
                dp.uvIndexMax = safeDouble(body.daily.uvIndexMax, i, 0.0);
                dp.avgHumidity = computeDailyAvgHumidity(body.hourly, dp.isoDate, s.humidity);
                double dDaySec = safeDouble(body.daily.daylightDuration, i, 38520.0);
                double dSunSec = safeDouble(body.daily.sunshineDuration, i, -1.0);
                if (dSunSec >= 0.0) {
                    dp.sunshineHours = Math.round((dSunSec / 3600.0) * 10.0) / 10.0;
                    dp.sunshinePercent = Math.max(0, Math.min(100,
                            (int) Math.round((dSunSec / Math.max(1.0, dDaySec)) * 100.0)));
                }
                dp.sunrise = safeString(body.daily.sunrise, i, "--:--");
                dp.sunset = safeString(body.daily.sunset, i, "--:--");
                dp.extendedUncertain = i >= 7;
                s.daily.add(dp);
            }
        }

        // Compute deterministic lunar phase, moonrise & moonset for today
        WeatherFormatter.LunarInfo lunar = WeatherFormatter.computeLunarInfo(System.currentTimeMillis());
        s.moonrise = lunar.moonrise;
        s.moonset = lunar.moonset;
        s.moonPhaseNameEn = lunar.phaseEn;
        s.moonPhaseNameBn = lunar.phaseBn;

        if (aqiResp != null && aqiResp.current != null) {
            s.usAqi = aqiResp.current.usAqi;
            s.pm25 = aqiResp.current.pm25;
            s.pm10 = aqiResp.current.pm10;
            s.ozone = aqiResp.current.ozone;
            s.no2 = aqiResp.current.nitrogenDioxide;
        }

        // Physical boundary-layer fog, visibility & sunshine analysis (before station fusion)
        com.example.domain.FogAndSunshineAnalyzer.analyzeAndRefine(s, null);
        return s;
    }

    @Override
    public List<WeatherApiModels.GeocodingResult> searchLocations(String query, String language) throws IOException {
        Response<WeatherApiModels.GeocodingResponse> resp = geocodingApi
                .search(query, 15, language, "json")
                .execute();
        if (!resp.isSuccessful() || resp.body() == null || resp.body().results == null) {
            return Collections.emptyList();
        }
        return new ArrayList<>(resp.body().results);
    }

    @Override
    public WeatherApiModels.HistoricalArchiveResponse fetchHistoricalWeather(double lat, double lon, String startDate, String endDate) throws IOException {
        String daily = "weather_code,temperature_2m_max,temperature_2m_min,precipitation_sum,wind_speed_10m_max";
        Response<WeatherApiModels.HistoricalArchiveResponse> resp = historicalApi
                .getArchive(lat, lon, startDate, endDate, daily, "auto")
                .execute();
        if (!resp.isSuccessful() || resp.body() == null) {
            throw new IOException("Historical archive unavailable (HTTP " + resp.code() + ")");
        }
        return resp.body();
    }

    @Override
    public String fetchLatestRainViewerTileTemplate() throws IOException {
        Response<WeatherApiModels.RainViewerResponse> resp = rainViewerApi.getWeatherMaps().execute();
        if (!resp.isSuccessful() || resp.body() == null || resp.body().radar == null
                || resp.body().radar.past == null || resp.body().radar.past.isEmpty()) {
            throw new IOException("Live radar frames temporarily unavailable");
        }
        List<WeatherApiModels.RainViewerFrame> past = resp.body().radar.past;
        WeatherApiModels.RainViewerFrame latest = past.get(past.size() - 1);
        String host = resp.body().host != null ? resp.body().host : "https://tilecache.rainviewer.com";
        return host + latest.path + "/256/{z}/{x}/{y}/2/1_1.png";
    }

    @Override
    public ProviderHealth getHealthStatus() {
        return new ProviderHealth(
                getProviderName(),
                getEndpointUrl(),
                lastSuccessMillis.get(),
                errorCount.get(),
                lastError
        );
    }

    private double safeDouble(List<Double> list, int idx, double def) {
        if (list == null || idx < 0 || idx >= list.size() || list.get(idx) == null) return def;
        return list.get(idx);
    }

    private int safeInt(List<Integer> list, int idx, int def) {
        if (list == null || idx < 0 || idx >= list.size() || list.get(idx) == null) return def;
        return list.get(idx);
    }

    private String safeString(List<String> list, int idx, String def) {
        if (list == null || idx < 0 || idx >= list.size() || list.get(idx) == null) return def;
        return list.get(idx);
    }

    private int computeDailyAvgHumidity(WeatherApiModels.HourlyData hourly, String isoDate, int fallback) {
        if (hourly == null || hourly.time == null || hourly.relativeHumidity2m == null || isoDate == null) {
            return fallback;
        }
        int sum = 0;
        int count = 0;
        int limit = Math.min(hourly.time.size(), hourly.relativeHumidity2m.size());
        for (int i = 0; i < limit; i++) {
            String t = hourly.time.get(i);
            Integer h = hourly.relativeHumidity2m.get(i);
            if (t != null && t.startsWith(isoDate) && h != null) {
                sum += h;
                count++;
            }
        }
        return count > 0 ? Math.round((float) sum / count) : fallback;
    }
}
