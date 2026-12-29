package com.example.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import com.example.data.location.BangladeshAdminDataStore;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

/**
 * Verifies nationwide Bangladesh reverse-geocoding normalization, strict District-over-Division
 * formatting, border-safe verified District preservation, and dynamic seed JSON loading.
 */
@RunWith(RobolectricTestRunner.class)
@Config(application = android.app.Application.class)
public class BangladeshLocationLogicTest {

    @Before
    public void setUp() {
        BangladeshAdminDataStore.initialize(RuntimeEnvironment.getApplication());
    }

    @Test
    public void seedDatasetLoadsAll8DivisionsAnd64DistrictsDynamically() {
        BangladeshAdminDataStore.Snapshot snap = BangladeshAdminDataStore.getSnapshot();
        assertNotNull(snap);
        assertEquals(8, snap.divisions.size());
        assertEquals(64, snap.districts.size());
        assertTrue("Expected nationwide upazila coverage", snap.uniqueUpazilaToDistrict.size() >= 400);
        assertTrue("Expected homonym disambiguation entries", snap.homonymToCandidates.containsKey("pirganj"));
        assertTrue("Expected homonym disambiguation entries", snap.homonymToCandidates.containsKey("phulbari"));
        assertTrue("Expected homonym disambiguation entries", snap.homonymToCandidates.containsKey("kaliganj"));
    }

    @Test
    public void divisionNamesAreNeverShownInsteadOfDistrict() {
        // Legacy cached prefs might contain "Rangpur Division" or bare "Rangpur" for a Thakurgaon upazila
        String en1 = BangladeshDistrictNormalizer.formatDisplayLocation(
                "Baliadangi", "Rangpur Division", "Bangladesh", 26.10, 88.28, false);
        assertEquals("Baliadangi, Thakurgaon", en1);

        String bn1 = BangladeshDistrictNormalizer.formatDisplayLocation(
                "Baliadangi", "Rangpur", "Bangladesh", 26.10, 88.28, true);
        assertEquals("Baliadangi, ঠাকুরগাঁও", bn1);

        // Upazila in Chattogram Division (Cox's Bazar District) must show Cox's Bazar, NOT Chattogram
        String en2 = BangladeshDistrictNormalizer.formatDisplayLocation(
                "Teknaf", "Chattogram Division", "Bangladesh", 20.86, 92.30, false);
        assertEquals("Teknaf, Cox's Bazar", en2);

        // Upazila in Sylhet Division (Moulvibazar District) must show Moulvibazar, NOT Sylhet
        String bn2 = BangladeshDistrictNormalizer.formatDisplayLocation(
                "Sreemangal", "Sylhet Division", "Bangladesh", 24.30, 91.73, true);
        assertEquals("শ্রীমঙ্গল, মৌলভীবাজার", bn2);

        // District itself -> "[District], Bangladesh" / "[জেলা], বাংলাদেশ"
        String bn3 = BangladeshDistrictNormalizer.formatDisplayLocation(
                "Thakurgaon", "Rangpur Division", "Bangladesh", 26.03, 88.46, true);
        assertEquals("ঠাকুরগাঁও, বাংলাদেশ", bn3);

        // Explicit division strings are rejected from canonical district matching
        assertTrue(BangladeshDistrictNormalizer.isExplicitDivisionLabel("Rangpur Division"));
        assertTrue(BangladeshDistrictNormalizer.isExplicitDivisionLabel("রংপুর বিভাগ"));
        assertEquals("", BangladeshDistrictNormalizer.matchCanonicalDistrictName("Rangpur Division"));
        assertEquals("Rangpur", BangladeshDistrictNormalizer.matchCanonicalDistrictName("Rangpur District"));
    }

    @Test
    public void homonymsAndBorderVerifiedDistrictsResolveAccurately() {
        // Homonym: Pirganj in Thakurgaon vs Pirganj in Rangpur disambiguated by GPS coordinates
        BangladeshDistrictNormalizer.NormalizedLocation pirganjThakurgaon =
                BangladeshDistrictNormalizer.resolve("Pirganj", "Rangpur Division", 25.854, 88.365);
        assertEquals("Thakurgaon", pirganjThakurgaon.districtEn);
        assertEquals("Pirganj", pirganjThakurgaon.areaName);

        BangladeshDistrictNormalizer.NormalizedLocation pirganjRangpur =
                BangladeshDistrictNormalizer.resolve("Pirganj", "Rangpur Division", 25.414, 89.318);
        assertEquals("Rangpur", pirganjRangpur.districtEn);
        assertEquals("Pirganj", pirganjRangpur.areaName);

        // Border scenario: an unlisted rural station/village right near a district border
        // whose polygon-verified District from Geocoder/Nominatim is "Thakurgaon" (even if closer to Panchagarh HQ!)
        BangladeshDistrictNormalizer.NormalizedLocation borderLoc =
                BangladeshDistrictNormalizer.resolve("Ruhia", "Thakurgaon", 26.20, 88.50, true, false);
        assertTrue(borderLoc.knownDistrict);
        assertEquals("Thakurgaon", borderLoc.districtEn);
        assertEquals("Ruhia", borderLoc.areaName);

        // Verified District that happens to share its name with its Division (e.g., Savar in Dhaka District)
        BangladeshDistrictNormalizer.NormalizedLocation savarDhaka =
                BangladeshDistrictNormalizer.resolve("Savar", "Dhaka", 23.858, 90.267, true, false);
        assertEquals("Dhaka", savarDhaka.districtEn);
        assertEquals("Savar, Dhaka", BangladeshDistrictNormalizer.formatDisplayLocation(
                "Savar", "Dhaka", "Bangladesh", 23.858, 90.267, false));

        // Non-Bangladesh location stays intact
        assertFalse(BangladeshDistrictNormalizer.isInsideBangladeshBounds(51.5074, -0.1278));
        assertEquals("London, United Kingdom", BangladeshDistrictNormalizer.formatDisplayLocation(
                "London", "England", "United Kingdom", 51.5074, -0.1278, false));
    }
}
