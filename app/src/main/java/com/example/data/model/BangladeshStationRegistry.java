package com.example.data.model;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Verified 95-endpoint meteorological station registry covering Bangladesh and its immediate
 * transboundary basin:
 *  - 55 Bangladesh synoptic observation stations (inBangladesh = true, isMetar = false)
 *  - 8 Bangladesh airport real-time 30-60 min METAR stations (inBangladesh = true, isMetar = true)
 *  - 24 bordering regional synoptic stations (inBangladesh = false, isMetar = false)
 *  - 8 bordering regional airport METAR stations (inBangladesh = false, isMetar = true)
 *
 * National extremes (highest/lowest in Bangladesh) strictly use inBangladesh == true stations,
 * while bordering stations provide spatial calibration exclusively for Bangladesh border districts
 * that have no domestic station within 35 km.
 */
public final class BangladeshStationRegistry {

    public static final class StationInfo {
        public final String stationId;
        public final String nameEn;
        public final String nameBn;
        public final String districtEn;
        public final String districtBn;
        public final String divisionEn;
        public final double lat;
        public final double lon;
        public final boolean inBangladesh;
        public final boolean isMetar;

        public StationInfo(String stationId, String nameEn, String nameBn,
                           String districtEn, String districtBn, String divisionEn,
                           double lat, double lon) {
            this(stationId, nameEn, nameBn, districtEn, districtBn, divisionEn, lat, lon, true, false);
        }

        public StationInfo(String stationId, String nameEn, String nameBn,
                           String districtEn, String districtBn, String divisionEn,
                           double lat, double lon, boolean inBangladesh, boolean isMetar) {
            this.stationId = stationId;
            this.nameEn = nameEn;
            this.nameBn = nameBn;
            this.districtEn = districtEn;
            this.districtBn = districtBn;
            this.divisionEn = divisionEn;
            this.lat = lat;
            this.lon = lon;
            this.inBangladesh = inBangladesh;
            this.isMetar = isMetar;
        }

        public String getDisplayName(boolean isBn) {
            return isBn ? nameBn : nameEn;
        }

        public String getDistrictDisplayName(boolean isBn) {
            return isBn ? districtBn : districtEn;
        }

        /**
         * Returns concise card title: e.g. "তেঁতুলিয়া (পঞ্চগড়)" when station name differs from
         * district name, or simply "ঢাকা" when they match.
         */
        public String getCardTitle(boolean isBn) {
            String st = getDisplayName(isBn);
            String dist = getDistrictDisplayName(isBn);
            if (dist == null || dist.isEmpty() || st.equalsIgnoreCase(dist) || st.contains(dist)) {
                return st;
            }
            return st + " (" + dist + ")";
        }

        public BangladeshDirectory.Place toPlace() {
            return new BangladeshDirectory.Place(
                    getCardTitle(false),
                    getCardTitle(true),
                    divisionEn,
                    "STATION",
                    lat,
                    lon
            );
        }
    }

    private static final List<StationInfo> ALL_STATIONS = new ArrayList<>();
    private static final List<StationInfo> BANGLADESH_STATIONS = new ArrayList<>();
    private static final List<String> METAR_ICAOS = new ArrayList<>();
    private static final Set<String> BORDER_SYNOP_IDS = new HashSet<>();
    private static final Map<String, StationInfo> BY_ID = new HashMap<>();

    static {
        // =====================================================================
        // 1. BANGLADESH SYNOPTIC STATIONS (55 verified WMO block-41 stations)
        // =====================================================================

        // Rangpur Division
        addBdSynop("41850", "Tetulia", "তেঁতুলিয়া", "Panchagarh", "পঞ্চগড়", "Rangpur", 26.4910, 88.3489);
        addBdSynop("41851", "Dimla", "ডিমলা", "Nilphamari", "নীলফামারী", "Rangpur", 26.1333, 88.9333);
        addBdSynop("41856", "Rajarhat", "রাজারহাট", "Kurigram", "কুড়িগ্রাম", "Rangpur", 25.8000, 89.5500);
        addBdSynop("41858", "Saidpur", "সৈয়দপুর", "Nilphamari", "নীলফামারী", "Rangpur", 25.7500, 88.9167);
        addBdSynop("41859", "Rangpur", "রংপুর", "Rangpur", "রংপুর", "Rangpur", 25.7333, 89.2333);
        addBdSynop("41863", "Dinajpur", "দিনাজপুর", "Dinajpur", "দিনাজপুর", "Rangpur", 25.6500, 88.6833);

        // Rajshahi Division
        addBdSynop("41881", "Badalgachhi", "বদলগাছী", "Naogaon", "নওগাঁ", "Rajshahi", 24.9667, 88.9000);
        addBdSynop("41883", "Bogura", "বগুড়া", "Bogura", "বগুড়া", "Rajshahi", 24.8500, 89.3667);
        addBdSynop("41895", "Rajshahi", "রাজশাহী", "Rajshahi", "রাজশাহী", "Rajshahi", 24.3667, 88.7000);
        addBdSynop("41897", "Tarash", "তাড়াশ", "Sirajganj", "সিরাজগঞ্জ", "Rajshahi", 24.4333, 89.3667);
        addBdSynop("41898", "Sirajganj", "সিরাজগঞ্জ", "Sirajganj", "সিরাজগঞ্জ", "Rajshahi", 24.4500, 89.7000);
        addBdSynop("41907", "Ishwardi", "ঈশ্বরদী", "Pabna", "পাবনা", "Rajshahi", 24.1500, 89.0500);

        // Mymensingh Division
        addBdSynop("41884", "Jamalpur", "জামালপুর", "Jamalpur", "জামালপুর", "Mymensingh", 24.9167, 89.9500);
        addBdSynop("41886", "Mymensingh", "ময়মনসিংহ", "Mymensingh", "ময়মনসিংহ", "Mymensingh", 24.7167, 90.4333);
        addBdSynop("41888", "Netrokona", "নেত্রকোণা", "Netrokona", "নেত্রকোণা", "Mymensingh", 24.8710, 90.7279);

        // Sylhet Division
        addBdSynop("41891", "Sylhet", "সিলেট", "Sylhet", "সিলেট", "Sylhet", 24.9000, 91.8833);
        addBdSynop("41915", "Sreemangal", "শ্রীমঙ্গল", "Moulvibazar", "মৌলভীবাজার", "Sylhet", 24.3000, 91.7333);

        // Dhaka Division
        addBdSynop("41902", "Nikli", "নিকলী", "Kishoreganj", "কিশোরগঞ্জ", "Dhaka", 24.3167, 90.9333);
        addBdSynop("41909", "Tangail", "টাঙ্গাইল", "Tangail", "টাঙ্গাইল", "Dhaka", 24.2500, 89.9333);
        addBdSynop("41917", "Tejgaon", "তেজগাঁও", "Dhaka", "ঢাকা", "Dhaka", 23.7790, 90.3830);
        addBdSynop("41922", "Kurmitola", "কুর্মিটোলা", "Dhaka", "ঢাকা", "Dhaka", 23.8433, 90.3978);
        addBdSynop("41923", "Dhaka", "ঢাকা", "Dhaka", "ঢাকা", "Dhaka", 23.7790, 90.3830);
        addBdSynop("41929", "Faridpur", "ফরিদপুর", "Faridpur", "ফরিদপুর", "Dhaka", 23.6000, 89.8500);
        addBdSynop("41938", "Gopalganj", "গোপালগঞ্জ", "Gopalganj", "গোপালগঞ্জ", "Dhaka", 23.0051, 89.8266);
        addBdSynop("41939", "Madaripur", "মাদারীপুর", "Madaripur", "মাদারীপুর", "Dhaka", 23.1667, 90.1833);

        // Khulna Division
        addBdSynop("41926", "Chuadanga", "চুয়াডাঙ্গা", "Chuadanga", "চুয়াডাঙ্গা", "Khulna", 23.6500, 88.8167);
        addBdSynop("41927", "Kumarkhali", "কুমারখালী", "Kushtia", "কুষ্টিয়া", "Khulna", 23.8667, 89.2500);
        addBdSynop("41936", "Jashore", "যশোর", "Jashore", "যশোর", "Khulna", 23.1840, 89.1610);
        addBdSynop("41946", "Satkhira", "সাতক্ষীরা", "Satkhira", "সাতক্ষীরা", "Khulna", 22.7167, 89.0833);
        addBdSynop("41947", "Khulna", "খুলনা", "Khulna", "খুলনা", "Khulna", 22.7833, 89.5333);
        addBdSynop("41958", "Mongla", "মোংলা", "Bagerhat", "বাগেরহাট", "Khulna", 22.4872, 89.6075);

        // Barishal Division
        addBdSynop("41950", "Barishal", "বরিশাল", "Barishal", "বরিশাল", "Barishal", 22.7500, 90.3667);
        addBdSynop("41951", "Bhola", "ভোলা", "Bhola", "ভোলা", "Barishal", 22.6833, 90.6500);
        addBdSynop("41960", "Patuakhali", "পটুয়াখালী", "Patuakhali", "পটুয়াখালী", "Barishal", 22.3333, 90.3333);
        addBdSynop("41961", "Khepupara Coastal", "খেপুপাড়া", "Patuakhali", "পটুয়াখালী", "Barishal", 21.9833, 90.2333);
        addBdSynop("41984", "Khepupara", "খেপুপাড়া", "Patuakhali", "পটুয়াখালী", "Barishal", 21.9833, 90.2333);

        // Chattogram Division
        addBdSynop("41933", "Cumilla", "কুমিল্লা", "Cumilla", "কুমিল্লা", "Chattogram", 23.4333, 91.1833);
        addBdSynop("41940", "Chattogram City", "চট্টগ্রাম", "Chattogram", "চট্টগ্রাম", "Chattogram", 22.3500, 91.8167);
        addBdSynop("41941", "Chandpur", "চাঁদপুর", "Chandpur", "চাঁদপুর", "Chattogram", 23.2667, 90.7000);
        addBdSynop("41943", "Feni", "ফেনী", "Feni", "ফেনী", "Chattogram", 23.0333, 91.4167);
        addBdSynop("41944", "Dighinala", "দীঘিনালা", "Khagrachhari", "খাগড়াছড়ি", "Chattogram", 23.2500, 92.0667);
        addBdSynop("41945", "Sandwip Coastal", "সন্দ্বীপ", "Chattogram", "চট্টগ্রাম", "Chattogram", 22.4833, 91.4333);
        addBdSynop("41953", "Maijdicourt", "মাইজদীকোর্ট", "Noakhali", "নোয়াখালী", "Chattogram", 22.8667, 91.1000);
        addBdSynop("41955", "Saint Martin", "সেন্টমার্টিন", "Cox's Bazar", "কক্সবাজার", "Chattogram", 20.6270, 92.3220);
        addBdSynop("41963", "Hatiya", "হাতিয়া", "Noakhali", "নোয়াখালী", "Chattogram", 22.4333, 91.1000);
        addBdSynop("41964", "Sandwip", "সন্দ্বীপ", "Chattogram", "চট্টগ্রাম", "Chattogram", 22.4833, 91.4333);
        addBdSynop("41965", "Sitakunda", "সীতাকুণ্ড", "Chattogram", "চট্টগ্রাম", "Chattogram", 22.5833, 91.7000);
        addBdSynop("41966", "Rangamati", "রাঙ্গামাটি", "Rangamati", "রাঙ্গামাটি", "Chattogram", 22.5333, 92.2000);
        addBdSynop("41967", "Kaptai", "কাপ্তাই", "Rangamati", "রাঙ্গামাটি", "Chattogram", 22.4950, 92.2260);
        addBdSynop("41977", "Ambagan", "আমবাগান", "Chattogram", "চট্টগ্রাম", "Chattogram", 22.3500, 91.8167);
        addBdSynop("41978", "Patenga", "পতেঙ্গা", "Chattogram", "চট্টগ্রাম", "Chattogram", 22.2500, 91.8130);
        addBdSynop("41980", "Bandarban", "বান্দরবান", "Bandarban", "বান্দরবান", "Chattogram", 22.1953, 92.2184);
        addBdSynop("41989", "Kutubdia", "কুতুবদিয়া", "Cox's Bazar", "কক্সবাজার", "Chattogram", 21.8167, 91.8500);
        addBdSynop("41992", "Cox's Bazar", "কক্সবাজার", "Cox's Bazar", "কক্সবাজার", "Chattogram", 21.4520, 91.9640);
        addBdSynop("41998", "Teknaf", "টেকনাফ", "Cox's Bazar", "কক্সবাজার", "Chattogram", 20.8667, 92.3000);

        // =====================================================================
        // 2. BANGLADESH AIRPORT LIVE METAR STATIONS (8 stations, 30-60 min updates)
        // =====================================================================
        addBdMetar("VGHS", "Dhaka", "ঢাকা", "Dhaka", "ঢাকা", "Dhaka", 23.8428, 90.4006);
        addBdMetar("VGEG", "Chattogram", "চট্টগ্রাম", "Chattogram", "চট্টগ্রাম", "Chattogram", 22.2494, 91.8131);
        addBdMetar("VGSY", "Sylhet", "সিলেট", "Sylhet", "সিলেট", "Sylhet", 24.9636, 91.8647);
        addBdMetar("VGRJ", "Rajshahi", "রাজশাহী", "Rajshahi", "রাজশাহী", "Rajshahi", 24.4369, 88.6164);
        addBdMetar("VGJR", "Jashore", "যশোর", "Jashore", "যশোর", "Khulna", 23.1836, 89.1606);
        addBdMetar("VGBR", "Barishal", "বরিশাল", "Barishal", "বরিশাল", "Barishal", 22.8008, 90.3011);
        addBdMetar("VGCB", "Cox's Bazar", "কক্সবাজার", "Cox's Bazar", "কক্সবাজার", "Chattogram", 21.4519, 91.9639);
        addBdMetar("VGSD", "Saidpur", "সৈয়দপুর", "Nilphamari", "নীলফামারী", "Rangpur", 25.7592, 88.9089);

        // =====================================================================
        // 3. BORDERING REGIONAL SYNOPTIC STATIONS (24 stations, spatial fallback only)
        // =====================================================================
        addBorderSynop("42398", "Siliguri", 26.7167, 88.4333);
        addBorderSynop("42399", "Jalpaiguri", 26.5333, 88.7167);
        addBorderSynop("42403", "Cooch Behar", 26.3333, 89.4667);
        addBorderSynop("42404", "Dhubri", 26.0167, 89.9833);
        addBorderSynop("42406", "Rupsi", 26.1333, 89.9000);
        addBorderSynop("42407", "Goalpara", 26.1833, 90.6333);
        addBorderSynop("42410", "Guwahati", 26.1000, 91.5833);
        addBorderSynop("42503", "Malda", 25.0333, 88.1333);
        addBorderSynop("42515", "Cherrapunji", 25.2500, 91.7333);
        addBorderSynop("42516", "Shillong", 25.5667, 91.8833);
        addBorderSynop("42527", "Kohima", 25.6667, 94.1000);
        addBorderSynop("42603", "Berhampore", 24.1333, 88.2667);
        addBorderSynop("42619", "Silchar", 24.8167, 92.8000);
        addBorderSynop("42623", "Imphal", 24.7667, 93.9000);
        addBorderSynop("42706", "Bankura", 23.2333, 87.0667);
        addBorderSynop("42709", "Sriniketan", 23.6500, 87.7000);
        addBorderSynop("42711", "Krishnanagar", 23.4000, 88.5167);
        addBorderSynop("42714", "Bagati", 22.9833, 88.3667);
        addBorderSynop("42724", "Agartala", 23.8833, 91.2500);
        addBorderSynop("42726", "Aizawl", 23.8333, 92.6200);
        addBorderSynop("42807", "Kolkata Alipore", 22.5333, 88.3333);
        addBorderSynop("42809", "Kolkata Dum Dum", 22.6500, 88.4500);
        addBorderSynop("42811", "Diamond Harbour", 22.1833, 88.2000);
        addBorderSynop("42812", "Canning", 22.3167, 88.6667);

        // =====================================================================
        // 4. BORDERING REGIONAL AIRPORT METAR STATIONS (8 stations, spatial fallback only)
        // =====================================================================
        addBorderMetar("VECC", "Kolkata", 22.6581, 88.4464);
        addBorderMetar("VEAT", "Agartala", 23.8900, 91.2422);
        addBorderMetar("VEKU", "Silchar", 24.9131, 92.9786);
        addBorderMetar("VEGT", "Guwahati", 26.1061, 91.5858);
        addBorderMetar("VEBD", "Bagdogra", 26.6811, 88.3286);
        addBorderMetar("VECO", "Cooch Behar", 26.3306, 89.4672);
        addBorderMetar("VELP", "Lengpui", 23.8384, 92.6204);
        addBorderMetar("VEIM", "Imphal", 24.7600, 93.8967);
    }

    private static void addBdSynop(String id, String en, String bn, String distEn, String distBn,
                                   String divEn, double lat, double lon) {
        StationInfo info = new StationInfo(id, en, bn, distEn, distBn, divEn, lat, lon, true, false);
        ALL_STATIONS.add(info);
        BANGLADESH_STATIONS.add(info);
        BY_ID.put(id, info);
    }

    private static void addBdMetar(String icao, String en, String bn, String distEn, String distBn,
                                   String divEn, double lat, double lon) {
        String key = icao.toUpperCase(Locale.US);
        StationInfo info = new StationInfo(key, en, bn, distEn, distBn, divEn, lat, lon, true, true);
        ALL_STATIONS.add(info);
        BANGLADESH_STATIONS.add(info);
        METAR_ICAOS.add(key);
        BY_ID.put(key, info);
    }

    private static void addBorderSynop(String id, String en, double lat, double lon) {
        StationInfo info = new StationInfo(id, en, en, "", "", "Regional", lat, lon, false, false);
        ALL_STATIONS.add(info);
        BORDER_SYNOP_IDS.add(id);
        BY_ID.put(id, info);
    }

    private static void addBorderMetar(String icao, String en, double lat, double lon) {
        String key = icao.toUpperCase(Locale.US);
        StationInfo info = new StationInfo(key, en, en, "", "", "Regional", lat, lon, false, true);
        ALL_STATIONS.add(info);
        METAR_ICAOS.add(key);
        BY_ID.put(key, info);
    }

    private BangladeshStationRegistry() {}

    @NonNull
    public static List<StationInfo> getAllStations() {
        return Collections.unmodifiableList(ALL_STATIONS);
    }

    @NonNull
    public static List<StationInfo> getBangladeshStations() {
        return Collections.unmodifiableList(BANGLADESH_STATIONS);
    }

    @NonNull
    public static String getAllMetarIcaoCsv() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < METAR_ICAOS.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append(METAR_ICAOS.get(i));
        }
        return sb.toString();
    }

    public static boolean isBorderSynopId(@Nullable String stationId) {
        if (stationId == null) return false;
        return BORDER_SYNOP_IDS.contains(stationId.trim());
    }

    @Nullable
    public static StationInfo findById(@Nullable String stationId) {
        if (stationId == null) return null;
        return BY_ID.get(stationId.trim().toUpperCase(Locale.US));
    }

    public static boolean isWithinBangladeshBounds(double lat, double lon) {
        return lat >= 20.3 && lat <= 26.8 && lon >= 87.8 && lon <= 92.9;
    }

    public static double distanceKm(double lat1, double lon1, double lat2, double lon2) {
        double r = 6371.0;
        double dLat = Math.toRadians(lat2 - lat1);
        double dLon = Math.toRadians(lon2 - lon1);
        double a = Math.sin(dLat / 2.0) * Math.sin(dLat / 2.0)
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2))
                * Math.sin(dLon / 2.0) * Math.sin(dLon / 2.0);
        double c = 2.0 * Math.atan2(Math.sqrt(a), Math.sqrt(1.0 - a));
        return r * c;
    }

    @Nullable
    public static StationInfo findNearest(double lat, double lon, double maxKm) {
        StationInfo best = null;
        double bestDist = Double.MAX_VALUE;
        for (StationInfo s : ALL_STATIONS) {
            double d = distanceKm(lat, lon, s.lat, s.lon);
            if (d <= maxKm && d < bestDist) {
                bestDist = d;
                best = s;
            }
        }
        return best;
    }

    /**
     * Checks if a given domestic station belongs to a Bangladesh district (case-insensitive).
     * Border regional stations never match Bangladesh districts directly.
     */
    public static boolean matchesDistrict(@NonNull StationInfo station, @Nullable String districtNameEn) {
        if (!station.inBangladesh) return false;
        if (districtNameEn == null || districtNameEn.trim().isEmpty()) return false;
        String q = districtNameEn.trim().toLowerCase(Locale.ROOT);
        return station.districtEn.toLowerCase(Locale.ROOT).equals(q)
                || station.nameEn.toLowerCase(Locale.ROOT).equals(q);
    }
}
