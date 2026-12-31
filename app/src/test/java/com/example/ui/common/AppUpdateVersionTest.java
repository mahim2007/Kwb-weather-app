package com.example.ui.common;

import com.example.data.model.CloudModels;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class AppUpdateVersionTest {

    @Test
    public void compareVersionNames_handlesNumericAndPrefixSegments() {
        assertTrue(AppUpdateManager.compareVersionNames("1.0", "1.1") < 0);
        assertTrue(AppUpdateManager.compareVersionNames("1.9", "1.10") < 0);
        assertTrue(AppUpdateManager.compareVersionNames("v1.0", "1.1.0") < 0);
        assertEquals(0, AppUpdateManager.compareVersionNames("v1.1", "1.1"));
        assertEquals(0, AppUpdateManager.compareVersionNames("1.1", "1.1.0"));
        assertTrue(AppUpdateManager.compareVersionNames("2.0", "1.9") > 0);
    }

    @Test
    public void isMandatoryUpdate_triggersOnVersionCodeOrVersionName() {
        CloudModels.AppReleaseConfig cfg = new CloudModels.AppReleaseConfig();
        cfg.latestVersionCode = 2;
        cfg.minRequiredVersionCode = 2;
        cfg.latestVersionName = "1.1";
        cfg.forceUpdate = true;

        // Old v1.0 (code 1) must be forced to update
        assertTrue(AppUpdateManager.isNewerRelease(cfg, 1, "1.0"));
        assertTrue(AppUpdateManager.isMandatoryUpdate(cfg, 1, "1.0"));

        // New v1.1 (code 2) must NOT be forced to update
        assertFalse(AppUpdateManager.isNewerRelease(cfg, 2, "1.1"));
        assertFalse(AppUpdateManager.isMandatoryUpdate(cfg, 2, "1.1"));

        // Even if an admin forgets to bump code in the future (code=2, name="1.2", force=true),
        // v1.1 (code 2) will now still detect the newer semantic version name
        CloudModels.AppReleaseConfig nameOnlyCfg = new CloudModels.AppReleaseConfig();
        nameOnlyCfg.latestVersionCode = 2;
        nameOnlyCfg.minRequiredVersionCode = 2;
        nameOnlyCfg.latestVersionName = "1.2";
        nameOnlyCfg.forceUpdate = true;

        assertTrue(AppUpdateManager.isNewerRelease(nameOnlyCfg, 2, "1.1"));
        assertTrue(AppUpdateManager.isMandatoryUpdate(nameOnlyCfg, 2, "1.1"));
    }

    @Test
    public void isMandatoryUpdate_optionalWhenForceFalseAndAboveMin() {
        CloudModels.AppReleaseConfig cfg = new CloudModels.AppReleaseConfig();
        cfg.latestVersionCode = 3;
        cfg.minRequiredVersionCode = 2;
        cfg.latestVersionName = "1.2";
        cfg.forceUpdate = false;

        assertTrue(AppUpdateManager.isNewerRelease(cfg, 2, "1.1"));
        assertFalse(AppUpdateManager.isMandatoryUpdate(cfg, 2, "1.1"));
        assertTrue(AppUpdateManager.isMandatoryUpdate(cfg, 1, "1.0"));
    }
}
