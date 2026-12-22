package com.example.data.model;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Comprehensive offline-ready directory of Bangladesh Divisions, all 64 Districts,
 * key Upazilas, and major Bangladesh Railway stations with verified GPS coordinates
 * and bilingual English/Bengali names.
 */
public final class BangladeshDirectory {

    public static class Place {
        public final String nameEn;
        public final String nameBn;
        public final String divisionEn;
        public final String type; // DIVISION, DISTRICT, UPAZILA, RAILWAY
        public final double lat;
        public final double lon;

        public Place(String nameEn, String nameBn, String divisionEn, String type, double lat, double lon) {
            this.nameEn = nameEn;
            this.nameBn = nameBn;
            this.divisionEn = divisionEn;
            this.type = type;
            this.lat = lat;
            this.lon = lon;
        }

        public String getDisplayName(boolean isBn) {
            return isBn ? nameBn : nameEn;
        }
    }

    private static final List<Place> ALL_PLACES = new ArrayList<>();
    private static final List<Place> RAILWAY_STATIONS = new ArrayList<>();

    static {
        // --- DHAKA DIVISION (13 Districts) ---
        add("Dhaka", "ঢাকা", "Dhaka", "DISTRICT", 23.8103, 90.4125);
        add("Gazipur", "গাজীপুর", "Dhaka", "DISTRICT", 24.0023, 90.4264);
        add("Narayanganj", "নারায়ণগঞ্জ", "Dhaka", "DISTRICT", 23.6238, 90.5000);
        add("Narsingdi", "নরসিংদী", "Dhaka", "DISTRICT", 23.9322, 90.7154);
        add("Tangail", "টাঙ্গাইল", "Dhaka", "DISTRICT", 24.2513, 89.9167);
        add("Kishoreganj", "কিশোরগঞ্জ", "Dhaka", "DISTRICT", 24.4449, 90.7766);
        add("Manikganj", "মানিকগঞ্জ", "Dhaka", "DISTRICT", 23.8617, 90.0003);
        add("Munshiganj", "মুন্সীগঞ্জ", "Dhaka", "DISTRICT", 23.5422, 90.5305);
        add("Faridpur", "ফরিদপুর", "Dhaka", "DISTRICT", 23.6071, 89.8429);
        add("Gopalganj", "গোপালগঞ্জ", "Dhaka", "DISTRICT", 23.0051, 89.8266);
        add("Madaripur", "মাদারীপুর", "Dhaka", "DISTRICT", 23.1641, 90.1897);
        add("Rajbari", "রাজবাড়ী", "Dhaka", "DISTRICT", 23.7574, 89.6445);
        add("Shariatpur", "শরীয়তপুর", "Dhaka", "DISTRICT", 23.2423, 90.4348);
        add("Savar Upazila", "সাভার উপজেলা", "Dhaka", "UPAZILA", 23.8583, 90.2667);

        // --- CHATTOGRAM DIVISION (11 Districts) ---
        add("Chattogram", "চট্টগ্রাম", "Chattogram", "DISTRICT", 22.3569, 91.7832);
        add("Cox's Bazar", "কক্সবাজার", "Chattogram", "DISTRICT", 21.4272, 92.0058);
        add("Cumilla", "কুমিল্লা", "Chattogram", "DISTRICT", 23.4607, 91.1809);
        add("Brahmanbaria", "ব্রাহ্মণবাড়িয়া", "Chattogram", "DISTRICT", 23.9571, 91.1119);
        add("Chandpur", "চাঁদপুর", "Chattogram", "DISTRICT", 23.2333, 90.6713);
        add("Feni", "ফেনী", "Chattogram", "DISTRICT", 23.0159, 91.3976);
        add("Noakhali", "নোয়াখালী", "Chattogram", "DISTRICT", 22.8724, 91.0973);
        add("Lakshmipur", "লক্ষ্মীপুর", "Chattogram", "DISTRICT", 22.9447, 90.8282);
        add("Rangamati", "রাঙ্গামাটি", "Chattogram", "DISTRICT", 22.6533, 92.1789);
        add("Bandarban", "বান্দরবান", "Chattogram", "DISTRICT", 22.1953, 92.2184);
        add("Khagrachhari", "খাগড়াছড়ি", "Chattogram", "DISTRICT", 23.1193, 91.9847);
        add("Teknaf Upazila", "টেকনাফ উপজেলা", "Chattogram", "UPAZILA", 20.8624, 92.2994);
        add("Sitakunda Upazila", "সীতাকুণ্ড উপজেলা", "Chattogram", "UPAZILA", 22.6200, 91.6600);

        // --- SYLHET DIVISION (4 Districts) ---
        add("Sylhet", "সিলেট", "Sylhet", "DISTRICT", 24.8949, 91.8687);
        add("Moulvibazar", "মৌলভীবাজার", "Sylhet", "DISTRICT", 24.4829, 91.7774);
        add("Habiganj", "হবিগঞ্জ", "Sylhet", "DISTRICT", 24.3745, 91.4155);
        add("Sunamganj", "সুনামগঞ্জ", "Sylhet", "DISTRICT", 25.0658, 91.3950);
        add("Sreemangal Upazila", "শ্রীমঙ্গল উপজেলা", "Sylhet", "UPAZILA", 24.3065, 91.7296);

        // --- RAJSHAHI DIVISION (8 Districts) ---
        add("Rajshahi", "রাজশাহী", "Rajshahi", "DISTRICT", 24.3745, 88.6042);
        add("Bogura", "বগুড়া", "Rajshahi", "DISTRICT", 24.8465, 89.3776);
        add("Pabna", "পাবনা", "Rajshahi", "DISTRICT", 24.0064, 89.2372);
        add("Sirajganj", "সিরাজগঞ্জ", "Rajshahi", "DISTRICT", 24.4534, 89.7007);
        add("Natore", "নাটোর", "Rajshahi", "DISTRICT", 24.4206, 89.0003);
        add("Naogaon", "নওগাঁ", "Rajshahi", "DISTRICT", 24.7936, 88.9318);
        add("Chapainawabganj", "চাঁপাইনবাবগঞ্জ", "Rajshahi", "DISTRICT", 24.5965, 88.2775);
        add("Joypurhat", "জয়পুরহাট", "Rajshahi", "DISTRICT", 25.0968, 89.0227);
        add("Ishwardi Upazila", "ঈশ্বরদী উপজেলা", "Rajshahi", "UPAZILA", 24.1286, 89.0657);

        // --- KHULNA DIVISION (10 Districts) ---
        add("Khulna", "খুলনা", "Khulna", "DISTRICT", 22.8456, 89.5403);
        add("Jashore", "যশোর", "Khulna", "DISTRICT", 23.1634, 89.2182);
        add("Satkhira", "সাতক্ষীরা", "Khulna", "DISTRICT", 22.7185, 89.0705);
        add("Bagerhat", "বাগেরহাট", "Khulna", "DISTRICT", 22.6516, 89.7859);
        add("Kushtia", "কুষ্টিয়া", "Khulna", "DISTRICT", 23.9013, 89.1205);
        add("Jhenaidah", "ঝিনাইদহ", "Khulna", "DISTRICT", 23.5448, 89.1539);
        add("Chuadanga", "চুয়াডাঙ্গা", "Khulna", "DISTRICT", 23.6402, 88.8418);
        add("Magura", "মাগুরা", "Khulna", "DISTRICT", 23.4873, 89.4199);
        add("Meherpur", "মেহেরপুর", "Khulna", "DISTRICT", 23.7622, 88.6318);
        add("Narail", "নড়াইল", "Khulna", "DISTRICT", 23.1725, 89.5127);
        add("Mongla Upazila", "মোংলা উপজেলা", "Khulna", "UPAZILA", 22.4872, 89.6075);

        // --- BARISHAL DIVISION (6 Districts) ---
        add("Barishal", "বরিশাল", "Barishal", "DISTRICT", 22.7010, 90.3535);
        add("Patuakhali", "পটুয়াখালী", "Barishal", "DISTRICT", 22.3596, 90.3299);
        add("Bhola", "ভোলা", "Barishal", "DISTRICT", 22.6859, 90.6482);
        add("Barguna", "বরগুনা", "Barishal", "DISTRICT", 22.1592, 90.1256);
        add("Pirojpur", "পিরোজপুর", "Barishal", "DISTRICT", 22.5841, 89.9720);
        add("Jhalokati", "ঝালকাঠি", "Barishal", "DISTRICT", 22.6406, 90.1987);
        add("Kuakata / Kalapara", "কুয়াকাটা / কলাপাড়া", "Barishal", "UPAZILA", 21.8167, 90.1167);

        // --- RANGPUR DIVISION (8 Districts) ---
        add("Rangpur", "রংপুর", "Rangpur", "DISTRICT", 25.7439, 89.2752);
        add("Dinajpur", "দিনাজপুর", "Rangpur", "DISTRICT", 25.6217, 88.6355);
        add("Panchagarh", "পঞ্চগড়", "Rangpur", "DISTRICT", 26.3411, 88.5542);
        add("Thakurgaon", "ঠাকুরগাঁও", "Rangpur", "DISTRICT", 26.0337, 88.4617);
        add("Nilphamari", "নীলফামারী", "Rangpur", "DISTRICT", 25.9318, 88.8561);
        add("Kurigram", "কুড়িগ্রাম", "Rangpur", "DISTRICT", 25.8054, 89.6362);
        add("Lalmonirhat", "লালমনিরহাট", "Rangpur", "DISTRICT", 25.9165, 89.4532);
        add("Gaibandha", "গাইবান্ধা", "Rangpur", "DISTRICT", 25.3288, 89.5281);
        add("Tetulia Upazila", "তেঁতুলিয়া উপজেলা", "Rangpur", "UPAZILA", 26.4910, 88.3489);

        // --- MYMENSINGH DIVISION (4 Districts) ---
        add("Mymensingh", "ময়মনসিংহ", "Mymensingh", "DISTRICT", 24.7471, 90.4203);
        add("Jamalpur", "জামালপুর", "Mymensingh", "DISTRICT", 24.9375, 89.9378);
        add("Netrokona", "নেত্রকোণা", "Mymensingh", "DISTRICT", 24.8710, 90.7279);
        add("Sherpur", "শেরপুর", "Mymensingh", "DISTRICT", 25.0205, 90.0153);

        // --- MAJOR BANGLADESH RAILWAY STATIONS ---
        addRail("Kamalapur Railway Station (Dhaka)", "কমলাপুর রেলওয়ে স্টেশন (ঢাকা)", "Dhaka", 23.7324, 90.4264);
        addRail("Airport Railway Station (Dhaka)", "বিমানবন্দর রেলওয়ে স্টেশন (ঢাকা)", "Dhaka", 23.8513, 90.4087);
        addRail("Chattogram Railway Station", "চট্টগ্রাম রেলওয়ে স্টেশন", "Chattogram", 22.3340, 91.8322);
        addRail("Cox's Bazar Iconic Railway Station", "কক্সবাজার আইকনিক রেলওয়ে স্টেশন", "Chattogram", 21.4342, 92.0255);
        addRail("Sylhet Railway Station", "সিলেট রেলওয়ে স্টেশন", "Sylhet", 24.8817, 91.8673);
        addRail("Rajshahi Railway Station", "রাজশাহী রেলওয়ে স্টেশন", "Rajshahi", 24.3742, 88.6095);
        addRail("Khulna Railway Station", "খুলনা রেলওয়ে স্টেশন", "Khulna", 22.8206, 89.5579);
        addRail("Rangpur Railway Station", "রংপুর রেলওয়ে স্টেশন", "Rangpur", 25.7366, 89.2611);
        addRail("Dinajpur Railway Station", "দিনাজপুর রেলওয়ে স্টেশন", "Rangpur", 25.6279, 88.6368);
        addRail("Mymensingh Junction", "ময়মনসিংহ জংশন", "Mymensingh", 24.7540, 90.4084);
        addRail("Akhaura Junction", "আখাউড়া জংশন", "Chattogram", 23.8780, 91.2116);
        addRail("Bhairab Bazar Junction", "ভৈরব বাজার জংশন", "Dhaka", 24.0510, 90.9756);
        addRail("Ishwardi Junction", "ঈশ্বরদী জংশন", "Rajshahi", 24.1292, 89.0642);
        addRail("Santahar Junction", "সান্তাহার জংশন", "Rajshahi", 24.8037, 88.9949);
        addRail("Parbatipur Junction", "পার্বতীপুর জংশন", "Rangpur", 25.6619, 88.9195);
        addRail("Cumilla Railway Station", "কুমিল্লা রেলওয়ে স্টেশন", "Chattogram", 23.4573, 91.1774);
        addRail("Sreemangal Railway Station", "শ্রীমঙ্গল রেলওয়ে স্টেশন", "Sylhet", 24.3083, 91.7302);
        addRail("Panchagarh (Bir Muktijoddha Sirajul Islam)", "পঞ্চগড় রেলওয়ে স্টেশন", "Rangpur", 26.3228, 88.5567);
    }

    private static void add(String en, String bn, String div, String type, double lat, double lon) {
        ALL_PLACES.add(new Place(en, bn, div, type, lat, lon));
    }

    private static void addRail(String en, String bn, String div, double lat, double lon) {
        RAILWAY_STATIONS.add(new Place(en, bn, div, "RAILWAY", lat, lon));
    }

    public static List<Place> getAllBangladeshPlaces() {
        return new ArrayList<>(ALL_PLACES);
    }

    public static List<Place> getRailwayStations() {
        return new ArrayList<>(RAILWAY_STATIONS);
    }

    public static List<Place> search(String query) {
        if (query == null || query.trim().isEmpty()) {
            return getAllBangladeshPlaces();
        }
        String q = query.trim().toLowerCase(Locale.ROOT);
        List<Place> matches = new ArrayList<>();
        for (Place p : ALL_PLACES) {
            if (p.nameEn.toLowerCase(Locale.ROOT).contains(q)
                    || p.nameBn.contains(q)
                    || p.divisionEn.toLowerCase(Locale.ROOT).contains(q)) {
                matches.add(p);
            }
        }
        return matches;
    }

    public static class DivisionInfo {
        public final String nameEn;
        public final String nameBn;

        public DivisionInfo(String nameEn, String nameBn) {
            this.nameEn = nameEn;
            this.nameBn = nameBn;
        }
    }

    private static final List<DivisionInfo> DIVISIONS = new ArrayList<>();
    static {
        DIVISIONS.add(new DivisionInfo("Dhaka", "ঢাকা"));
        DIVISIONS.add(new DivisionInfo("Chattogram", "চট্টগ্রাম"));
        DIVISIONS.add(new DivisionInfo("Rajshahi", "রাজশাহী"));
        DIVISIONS.add(new DivisionInfo("Khulna", "খুলনা"));
        DIVISIONS.add(new DivisionInfo("Barishal", "বরিশাল"));
        DIVISIONS.add(new DivisionInfo("Sylhet", "সিলেট"));
        DIVISIONS.add(new DivisionInfo("Rangpur", "রংপুর"));
        DIVISIONS.add(new DivisionInfo("Mymensingh", "ময়মনসিংহ"));
    }

    public static List<DivisionInfo> getDivisions() {
        return new ArrayList<>(DIVISIONS);
    }

    public static String getDivisionNameBn(String divisionEn) {
        if (divisionEn == null) return "";
        for (DivisionInfo d : DIVISIONS) {
            if (d.nameEn.equalsIgnoreCase(divisionEn)) return d.nameBn;
        }
        return divisionEn;
    }

    public static List<Place> getAllDistricts() {
        List<Place> districts = new ArrayList<>();
        for (Place p : ALL_PLACES) {
            if ("DISTRICT".equals(p.type)) {
                districts.add(p);
            }
        }
        return districts;
    }

    public static List<Place> getDistrictsByDivision(String divisionEn) {
        List<Place> districts = new ArrayList<>();
        if (divisionEn == null) return districts;
        for (Place p : ALL_PLACES) {
            if ("DISTRICT".equals(p.type) && p.divisionEn.equalsIgnoreCase(divisionEn)) {
                districts.add(p);
            }
        }
        return districts;
    }

    public static List<Place> getMajorMapAnchors() {
        List<Place> anchors = new ArrayList<>();
        String[] keys = {"Dhaka", "Chattogram", "Sylhet", "Rajshahi", "Khulna", "Barishal", "Rangpur", "Mymensingh", "Cox's Bazar"};
        for (String k : keys) {
            for (Place p : ALL_PLACES) {
                if (p.nameEn.equals(k)) {
                    anchors.add(p);
                    break;
                }
            }
        }
        return anchors;
    }
}
