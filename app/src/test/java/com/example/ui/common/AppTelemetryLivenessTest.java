package com.example.ui.common;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class AppTelemetryLivenessTest {

    private static final long LIVE_WINDOW_MS = 3 * 60_000L;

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
        // Older APK closed without writing online=false 4 minutes ago -> must NOT stay stuck online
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
}
