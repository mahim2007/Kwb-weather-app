package com.example.ui.common;

import org.junit.Test;

import java.util.TimeZone;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class AppTelemetryLivenessTest {

    private static final long LIVE_WINDOW_MS = 150_000L;

    @Test
    public void activeDeviceWithinServerWindowIsLive() {
        long serverNow = 1_800_000_000_000L;
        assertTrue(AppTelemetryManager.isDeviceLiveNow(true, false, serverNow - 45_000L, serverNow, LIVE_WINDOW_MS));
    }

    @Test
    public void exitedDeviceWithOnlineFalseIsNotLive() {
        long serverNow = 1_800_000_000_000L;
        assertFalse(AppTelemetryManager.isDeviceLiveNow(false, false, serverNow - 5_000L, serverNow, LIVE_WINDOW_MS));
    }

    @Test
    public void forceClosedStaleDeviceDropsOffEvenIfOnlineFlagRemainedTrue() {
        long serverNow = 1_800_000_000_000L;
        // Swiped-away device closed without writing online=false 4 minutes ago -> must NOT stay stuck online
        assertFalse(AppTelemetryManager.isDeviceLiveNow(true, false, serverNow - (4 * 60_000L), serverNow, LIVE_WINDOW_MS));
    }

    @Test
    public void pendingLocalWriteFromActiveDeviceCountsAsLive() {
        long serverNow = 1_800_000_000_000L;
        assertTrue(AppTelemetryManager.isDeviceLiveNow(true, true, 0L, serverNow, LIVE_WINDOW_MS));
        assertFalse(AppTelemetryManager.isDeviceLiveNow(false, true, 0L, serverNow, LIVE_WINDOW_MS));
    }

    @Test
    public void missingServerTimestampWithoutPendingWriteIsNotLive() {
        long serverNow = 1_800_000_000_000L;
        assertFalse(AppTelemetryManager.isDeviceLiveNow(true, false, 0L, serverNow, LIVE_WINDOW_MS));
    }

    @Test
    public void anchoredServerClockBeatsSkewedPhoneClockAndStaleDevices() {
        long trueServerNow = 1_800_000_000_000L;
        long staleOtherDeviceMs = trueServerNow - (10 * 60_000L); // closed 10 mins ago
        long skewedPhoneClock = trueServerNow - (5 * 60 * 60_000L); // phone clock 5 hours slow

        long resolved = AppTelemetryManager.resolveAuthoritativeServerNowMs(
                trueServerNow,
                100_000L,
                120_000L, // 20s monotonic advance
                staleOtherDeviceMs,
                0L,
                skewedPhoneClock
        );
        assertEquals(trueServerNow + 20_000L, resolved);
        assertFalse(AppTelemetryManager.isDeviceLiveNow(true, false, staleOtherDeviceMs, resolved, LIVE_WINDOW_MS));
    }

    @Test
    public void fallbackBeforeFirstClockSyncDoesNotLetStaleDocMasqueradeAsNow() {
        long trueNow = 1_800_000_000_000L;
        long tenHoursAgo = trueNow - (10 * 60 * 60_000L);

        long resolved = AppTelemetryManager.resolveAuthoritativeServerNowMs(
                0L, 0L, 50_000L, tenHoursAgo, 0L, trueNow);
        assertEquals(trueNow, resolved);
        assertFalse(AppTelemetryManager.isDeviceLiveNow(true, false, tenHoursAgo, resolved, LIVE_WINDOW_MS));
    }

    @Test
    public void startOfDayUsesServerClockInBangladeshTimeZone() {
        // 2026-12-31 18:30:00 UTC == 2027-01-01 00:30:00 Asia/Dhaka (UTC+6)
        long refMs = 1_798_741_800_000L;
        long startDhaka = AppTelemetryManager.computeStartOfDayMillis(refMs, TimeZone.getTimeZone("Asia/Dhaka"));
        assertEquals(30 * 60_000L, refMs - startDhaka);
    }
}
