package com.example.domain;

import com.example.data.ai.KaktaruaAiClient;
import com.example.data.model.WeatherSnapshot;
import com.example.data.remote.SynopObservationClient;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Unit tests verifying nationwide boundary-layer fog detection, fractional METAR visibility
 * parsing, multi-station fog fusion, honest sunshine outlooks, and Kaktarua AI context enrichment.
 */
public class FogAndSunshineAnalyzerTest {

    @Test
    public void shallowWinterLowStratusFogOverridesMisleadingClearSkyCode() {
        WeatherSnapshot s = buildWinterMiddaySnapshot();
        s.weatherCode = 0; // Global NWP erroneously claims Clear Sky
        s.temperatureC = 20.5;
        s.dewPointC = 17.8;
        s.humidity = 84;
        s.windSpeedKmh = 8.0;
        s.cloudCover = 30;
        s.cloudCoverLow = 88;
        s.directRadiationWm2 = 55.0;
        s.shortwaveRadiationWm2 = 210.0;
        s.visibilityKm = 10.0;
        s.usAqi = 166;
        s.dayTime = true;

        FogAndSunshineAnalyzer.analyzeAndRefine(s, null);

        assertTrue("Expected moderate or dense fog severity", s.fogSeverity >= FogAndSunshineAnalyzer.FOG_MODERATE);
        assertTrue("Expected WMO fog code 45 or 48", s.weatherCode == 45 || s.weatherCode == 48);
        assertTrue("Expected visibility capped under fog", s.visibilityKm <= 2.8);
        assertNotNull(s.sunshineOutlookBn);
        assertTrue("Bengali outlook must mention fog blocking sun", s.sunshineOutlookBn.contains("কুয়াশা"));
        assertFalse("Bengali outlook must never claim clear sunny sky", s.sunshineOutlookBn.contains("ভালো সম্ভাবনা"));

        String summaryBn = WeatherSummaryEngine.generateTodaySummary(s, true);
        assertTrue("Today summary must mention fog", summaryBn.contains("কুয়াশা") || summaryBn.contains("কুয়াশা"));
    }

    @Test
    public void regionalStationDenseFogOverridesOptimisticModelAndPropagatesNearTermHours() {
        WeatherSnapshot s = buildWinterMiddaySnapshot();
        s.weatherCode = 0;
        s.temperatureC = 21.0;
        s.dewPointC = 16.0;
        s.humidity = 72;
        s.cloudCover = 10;
        s.cloudCoverLow = 10;
        s.directRadiationWm2 = 340.0;
        s.shortwaveRadiationWm2 = 420.0;
        s.visibilityKm = 12.0;
        s.todaySunshineHours = 9.2;
        s.todayDaylightHours = 10.6;
        s.dayTime = true;

        SynopObservationClient.RegionalFogObservation regionalFog =
                new SynopObservationClient.RegionalFogObservation(
                        3,
                        2,
                        0,
                        true,
                        true,
                        false,
                        0.6,
                        100,
                        38.0,
                        100,
                        "Dinajpur(38km): Dense Fog vis=0.5km; Saidpur(55km): Fog vis=0.8km"
                );

        FogAndSunshineAnalyzer.analyzeAndRefine(s, regionalFog);

        assertEquals(FogAndSunshineAnalyzer.FOG_DENSE, s.fogSeverity);
        assertEquals(48, s.weatherCode);
        assertEquals(0.6, s.visibilityKm, 0.05);
        assertTrue("Dense daytime fog must cap sunshine hours", s.todaySunshineHours <= 2.6);
        assertTrue("Dense fog must propagate into immediate hourly slots",
                s.hourly.get(0).weatherCode == 48 && s.hourly.get(0).fogSeverity == FogAndSunshineAnalyzer.FOG_DENSE);
        assertTrue("Today daily forecast should reflect fog",
                s.daily.get(0).weatherCode == 48 || s.daily.get(0).weatherCode == 45);

        String aiContext = KaktaruaAiClient.formatSnapshotContext(s, "Active");
        assertTrue(aiContext.contains("FogStatus=DENSE_FOG"));
        assertTrue(aiContext.contains("LowCloud"));
        assertTrue(aiContext.contains("DirectSun="));
        assertTrue(aiContext.contains("SunOutlook="));
        assertTrue(aiContext.contains("RegionalGroundObs: Dinajpur(38km)"));
    }

    @Test
    public void genuinelyClearSunnyAfternoonRemainsClearWithGoodSunshineOutlook() {
        WeatherSnapshot s = buildWinterMiddaySnapshot();
        s.weatherCode = 0;
        s.temperatureC = 25.0;
        s.dewPointC = 12.5;
        s.humidity = 46;
        s.windSpeedKmh = 10.0;
        s.cloudCover = 5;
        s.cloudCoverLow = 4;
        s.directRadiationWm2 = 540.0;
        s.shortwaveRadiationWm2 = 630.0;
        s.visibilityKm = 14.0;
        s.todaySunshineHours = 9.4;
        s.todayDaylightHours = 10.6;
        s.usAqi = 85;
        s.dayTime = true;

        FogAndSunshineAnalyzer.analyzeAndRefine(s, null);

        assertEquals(FogAndSunshineAnalyzer.FOG_NONE, s.fogSeverity);
        assertEquals(0, s.weatherCode);
        assertTrue(s.todaySunshinePercent >= 80);
        assertNotNull(s.sunshineOutlookBn);
        assertTrue("Clear sunny afternoon should allow sunshine outlook",
                s.sunshineOutlookBn.contains("রোদ ওঠার ভালো সম্ভাবনা"));
    }

    @Test
    public void fractionalMetarVisibilitiesParseAccuratelyWithoutThrowing() {
        assertEquals(0.4, SynopObservationClient.parseMetarVisibilityValueKm("1/4"), 0.05);
        assertEquals(0.8, SynopObservationClient.parseMetarVisibilityValueKm("1/2"), 0.05);
        assertEquals(1.2, SynopObservationClient.parseMetarVisibilityValueKm("3/4"), 0.05);
        assertEquals(2.4, SynopObservationClient.parseMetarVisibilityValueKm("1 1/2"), 0.05);
        assertEquals(1.6, SynopObservationClient.parseMetarVisibilityValueKm("1SM"), 0.05);
        assertEquals(16.1, SynopObservationClient.parseMetarVisibilityValueKm("10+"), 0.05);
        assertEquals(0.4, SynopObservationClient.parseMetarVisibilityValueKm("400"), 0.05);
        assertNull(SynopObservationClient.parseMetarVisibilityValueKm("invalid"));
    }

    @Test
    public void normalWinterDawnDewWithSunnyAfternoonDoesNotMakeWholeDayFoggy() {
        WeatherSnapshot s = buildWinterMiddaySnapshot();
        s.weatherCode = 0;
        s.temperatureC = 23.0;
        s.dewPointC = 14.0;
        s.humidity = 55;
        s.cloudCover = 10;
        s.cloudCoverLow = 10;
        s.directRadiationWm2 = 460.0;
        s.shortwaveRadiationWm2 = 540.0;
        s.visibilityKm = 12.0;
        s.dayTime = true;

        // Tomorrow (day 1): humid dawn 5-8 AM (dew on grass), then bright sunny 23°C afternoon
        WeatherSnapshot.DailyPoint tomorrow = new WeatherSnapshot.DailyPoint();
        tomorrow.isoDate = "2027-01-02";
        tomorrow.maxTempC = 23.0;
        tomorrow.minTempC = 13.0;
        tomorrow.weatherCode = 1;
        tomorrow.rainProbabilityMax = 0;
        tomorrow.sunshineHours = 8.4;
        tomorrow.sunshinePercent = 79;
        s.daily.add(tomorrow);

        for (int h = 5; h <= 16; h++) {
            WeatherSnapshot.HourlyPoint hp = new WeatherSnapshot.HourlyPoint();
            hp.isoTime = String.format("2027-01-02T%02d:00", h);
            boolean isDawn = h <= 8;
            hp.temperatureC = isDawn ? 13.5 : 22.5;
            hp.dewPointC = isDawn ? 12.0 : 13.5;
            hp.humidity = isDawn ? 90 : 55;
            hp.windSpeedKmh = 7.0;
            hp.cloudCover = isDawn ? 20 : 10;
            hp.cloudCoverLow = isDawn ? 20 : 5;
            hp.visibilityKm = isDawn ? 8.0 : 14.0;
            hp.weatherCode = 1;
            hp.sunshineMinutes = h >= 8 ? 55.0 : 0.0;
            hp.directRadiationWm2 = h >= 9 ? 450.0 : 40.0;
            hp.shortwaveRadiationWm2 = h >= 9 ? 530.0 : 80.0;
            s.hourly.add(hp);
        }

        FogAndSunshineAnalyzer.analyzeAndRefine(s, null);

        assertTrue("Sunny afternoon with dawn dew must show Clear/Mainly Clear, NOT fog",
                tomorrow.weatherCode == 0 || tomorrow.weatherCode == 1);
        assertEquals(FogAndSunshineAnalyzer.FOG_NONE, tomorrow.fogSeverity);
    }

    @Test
    public void rainyAndThunderstormDaysAreNeverOverwrittenByFog() {
        WeatherSnapshot s = buildWinterMiddaySnapshot();
        s.weatherCode = 63; // Moderate rain
        s.humidity = 96;
        s.temperatureC = 21.0;
        s.dewPointC = 20.5;
        s.cloudCoverLow = 95;
        s.visibilityKm = 2.0;

        WeatherSnapshot.DailyPoint rainDay = new WeatherSnapshot.DailyPoint();
        rainDay.isoDate = "2027-01-03";
        rainDay.weatherCode = 63;
        rainDay.rainProbabilityMax = 80;
        rainDay.precipitationSumMm = 14.5;
        rainDay.sunshinePercent = 15;
        s.daily.add(rainDay);

        WeatherSnapshot.DailyPoint stormDay = new WeatherSnapshot.DailyPoint();
        stormDay.isoDate = "2027-01-04";
        stormDay.weatherCode = 95;
        stormDay.rainProbabilityMax = 90;
        stormDay.precipitationSumMm = 28.0;
        stormDay.sunshinePercent = 10;
        s.daily.add(stormDay);

        WeatherSnapshot.DailyPoint snowDay = new WeatherSnapshot.DailyPoint();
        snowDay.isoDate = "2027-01-05";
        snowDay.weatherCode = 73;
        snowDay.rainProbabilityMax = 75;
        snowDay.precipitationSumMm = 8.0;
        snowDay.sunshinePercent = 12;
        s.daily.add(snowDay);

        FogAndSunshineAnalyzer.analyzeAndRefine(s, null);

        assertEquals("Active rain code must be preserved", 63, s.weatherCode);
        assertEquals("Daily rain forecast must be preserved", 63, rainDay.weatherCode);
        assertEquals("Daily thunderstorm forecast must be preserved", 95, stormDay.weatherCode);
        assertEquals("Daily snow forecast must be preserved", 73, snowDay.weatherCode);
    }

    @Test
    public void openMeteoSingleHourDawnMistOnSunnyFutureDayIsNormalized() {
        WeatherSnapshot s = buildWinterMiddaySnapshot();
        WeatherSnapshot.DailyPoint sunnyWith5AmMist = new WeatherSnapshot.DailyPoint();
        sunnyWith5AmMist.isoDate = "2027-01-06";
        sunnyWith5AmMist.weatherCode = 45; // Open-Meteo max-code from 5 AM mist
        sunnyWith5AmMist.rainProbabilityMax = 0;
        sunnyWith5AmMist.sunshineHours = 8.8;
        sunnyWith5AmMist.sunshinePercent = 83;
        s.daily.add(sunnyWith5AmMist);

        WeatherSnapshot.DailyPoint trulyFoggyDay = new WeatherSnapshot.DailyPoint();
        trulyFoggyDay.isoDate = "2027-01-07";
        trulyFoggyDay.weatherCode = 45;
        trulyFoggyDay.rainProbabilityMax = 0;
        trulyFoggyDay.sunshineHours = 2.5;
        trulyFoggyDay.sunshinePercent = 24;
        s.daily.add(trulyFoggyDay);

        WeatherSnapshot.DailyPoint trulyOvercastDay = new WeatherSnapshot.DailyPoint();
        trulyOvercastDay.isoDate = "2027-01-08";
        trulyOvercastDay.weatherCode = 3;
        trulyOvercastDay.rainProbabilityMax = 10;
        trulyOvercastDay.sunshineHours = 2.0;
        trulyOvercastDay.sunshinePercent = 19;
        s.daily.add(trulyOvercastDay);

        WeatherSnapshot.DailyPoint sunnyWithMidnightCloud = new WeatherSnapshot.DailyPoint();
        sunnyWithMidnightCloud.isoDate = "2027-01-09";
        sunnyWithMidnightCloud.weatherCode = 3; // Midnight overcast, sunny daytime
        sunnyWithMidnightCloud.rainProbabilityMax = 0;
        sunnyWithMidnightCloud.sunshineHours = 9.0;
        sunnyWithMidnightCloud.sunshinePercent = 85;
        s.daily.add(sunnyWithMidnightCloud);

        FogAndSunshineAnalyzer.analyzeAndRefine(s, null);

        assertEquals("Sunny future day (83% sun) should normalize from 45 to Clear (0)",
                0, sunnyWith5AmMist.weatherCode);
        assertEquals("Truly foggy future day (24% sun) must remain Foggy (45)",
                45, trulyFoggyDay.weatherCode);
        assertEquals("Truly overcast future day (19% sun) must remain Overcast (3)",
                3, trulyOvercastDay.weatherCode);
        assertEquals("Sunny day with midnight cloud (85% sun) should normalize to Clear (0)",
                0, sunnyWithMidnightCloud.weatherCode);
    }

    @Test
    public void ordinaryOvercastCloudsStayCloudyNotFog() {
        int sev = FogAndSunshineAnalyzer.evaluateConditionFogSeverity(
                3, 10.0, 22.0, 16.5, 72, 10.0, 90, 75, 160.0, 240.0, true, 160);
        assertEquals("Ordinary overcast clouds must not be misclassified as fog",
                FogAndSunshineAnalyzer.FOG_NONE, sev);
    }

    private static WeatherSnapshot buildWinterMiddaySnapshot() {
        WeatherSnapshot s = new WeatherSnapshot();
        s.locationName = "Pirganj";
        s.adminArea = "Thakurgaon";
        s.country = "Bangladesh";
        s.latitude = 25.855;
        s.longitude = 88.365;
        s.todayMaxC = 22.0;
        s.todayMinC = 13.0;
        s.pressureHpa = 1016.0;
        s.uvIndex = 3.2;
        s.sunrise = "06:48";
        s.sunset = "17:24";

        List<WeatherSnapshot.HourlyPoint> hourly = new ArrayList<>();
        for (int h = 12; h <= 20; h++) {
            WeatherSnapshot.HourlyPoint hp = new WeatherSnapshot.HourlyPoint();
            hp.isoTime = String.format("2027-01-01T%02d:00", h);
            hp.temperatureC = 21.0 - (h - 12) * 0.6;
            hp.dewPointC = 17.5;
            hp.humidity = 80;
            hp.windSpeedKmh = 7.0;
            hp.cloudCover = 20;
            hp.cloudCoverLow = 20;
            hp.visibilityKm = 10.0;
            hp.weatherCode = 0;
            hp.sunshineMinutes = h <= 16 ? 50.0 : 0.0;
            hp.directRadiationWm2 = h <= 16 ? 280.0 : 0.0;
            hp.shortwaveRadiationWm2 = h <= 16 ? 340.0 : 0.0;
            hourly.add(hp);
        }
        s.hourly = hourly;

        List<WeatherSnapshot.DailyPoint> daily = new ArrayList<>();
        WeatherSnapshot.DailyPoint d0 = new WeatherSnapshot.DailyPoint();
        d0.isoDate = "2027-01-01";
        d0.maxTempC = 22.0;
        d0.minTempC = 13.0;
        d0.rainProbabilityMax = 0;
        d0.weatherCode = 0;
        d0.sunshineHours = 9.2;
        daily.add(d0);
        s.daily = daily;

        return s;
    }
}
