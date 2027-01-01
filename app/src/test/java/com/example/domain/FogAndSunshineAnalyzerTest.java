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
