package com.example.util;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.example.data.model.BangladeshDirectory;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Canonical 64-district normalizer for Bangladesh.
 *
 * Consolidates geocoder variations ("Thakurgaon District", "Thakurgaon Zila", "ঠাকুরগাঁও জেলা"),
 * upazila names ("Pirganj", "Baliadangi", "Tetulia", "Saidpur"), and homonymous upazilas shared
 * across different districts (e.g., Pirganj in Thakurgaon vs Pirganj in Rangpur, Phulbari in
 * Dinajpur vs Kurigram, Kaliganj in Lalmonirhat/Gazipur/Jhenaidah/Satkhira, Kishoreganj in
 * Nilphamari vs Kishoreganj District) using GPS coordinates when available.
 */
public final class BangladeshDistrictNormalizer {

    public static final class NormalizedLocation {
        @NonNull public final String districtEn;
        @NonNull public final String districtBn;
        @NonNull public final String divisionEn;
        @NonNull public final String divisionBn;
        @NonNull public final String areaName;
        public final boolean knownDistrict;

        public NormalizedLocation(@NonNull String districtEn,
                                  @NonNull String districtBn,
                                  @NonNull String divisionEn,
                                  @NonNull String divisionBn,
                                  @NonNull String areaName,
                                  boolean knownDistrict) {
            this.districtEn = districtEn;
            this.districtBn = districtBn;
            this.divisionEn = divisionEn;
            this.divisionBn = divisionBn;
            this.areaName = areaName;
            this.knownDistrict = knownDistrict;
        }
    }

    private static final class Candidate {
        final String districtEn;
        final double lat;
        final double lon;

        Candidate(String districtEn, double lat, double lon) {
            this.districtEn = districtEn;
            this.lat = lat;
            this.lon = lon;
        }
    }

    private static final Map<String, BangladeshDirectory.Place> CANONICAL_BY_EN = new HashMap<>();
    private static final Map<String, String> ALIAS_TO_DISTRICT = new HashMap<>();
    private static final Map<String, String> UNIQUE_UPAZILA_TO_DISTRICT = new HashMap<>();
    private static final Map<String, Candidate[]> HOMONYM_TO_CANDIDATES = new HashMap<>();

    static {
        for (BangladeshDirectory.Place p : BangladeshDirectory.getAllDistricts()) {
            CANONICAL_BY_EN.put(p.nameEn.toLowerCase(Locale.ROOT), p);
            ALIAS_TO_DISTRICT.put(normalizeKey(p.nameEn), p.nameEn);
            ALIAS_TO_DISTRICT.put(normalizeKey(p.nameBn), p.nameEn);
        }

        // Common English & Bengali spelling variants of the 64 districts
        putAlias("chittagong", "Chattogram");
        putAlias("comilla", "Cumilla");
        putAlias("jessore", "Jashore");
        putAlias("barisal", "Barishal");
        putAlias("bogra", "Bogura");
        putAlias("coxs bazar", "Cox's Bazar");
        putAlias("coxsbazar", "Cox's Bazar");
        putAlias("cox s bazar", "Cox's Bazar");
        putAlias("khagrachari", "Khagrachhari");
        putAlias("jhalakathi", "Jhalokati");
        putAlias("jhalokathi", "Jhalokati");
        putAlias("chapai nawabganj", "Chapainawabganj");
        putAlias("chapainawabgonj", "Chapainawabganj");
        putAlias("maulvibazar", "Moulvibazar");
        putAlias("moulovibazar", "Moulvibazar");
        putAlias("netrakona", "Netrokona");
        putAlias("munshigonj", "Munshiganj");
        putAlias("manikgonj", "Manikganj");
        putAlias("narayangonj", "Narayanganj");
        putAlias("narshingdi", "Narsingdi");
        putAlias("sirajgonj", "Sirajganj");
        putAlias("gopalgonj", "Gopalganj");
        putAlias("sunamgonj", "Sunamganj");
        putAlias("habigonj", "Habiganj");
        putAlias("nilfamari", "Nilphamari");
        putAlias("panchagar", "Panchagarh");
        putAlias("ponchogorh", "Panchagarh");
        putAlias("thakurgoan", "Thakurgaon");
        putAlias("gaibanda", "Gaibandha");
        putAlias("bbaria", "Brahmanbaria");
        putAlias("brahman baria", "Brahmanbaria");
        putAlias("laxmipur", "Lakshmipur");
        putAlias("chuadanga", "Chuadanga");
        putAlias("jhenaidaha", "Jhenaidah");
        putAlias("satkhira", "Satkhira");
        putAlias("narail", "Narail");
        putAlias("norail", "Narail");
        putAlias("shariatpur", "Shariatpur");
        putAlias("shariyatpur", "Shariatpur");
        putAlias("rajbari", "Rajbari");
        putAlias("mymensing", "Mymensingh");

        // --- HOMONYMOUS UPAZILAS / PLACES (SAME NAME IN DIFFERENT DISTRICTS) ---
        HOMONYM_TO_CANDIDATES.put("pirganj", new Candidate[]{
                new Candidate("Thakurgaon", 25.854, 88.365),
                new Candidate("Rangpur", 25.414, 89.318)
        });
        HOMONYM_TO_CANDIDATES.put("পীরগঞ্জ", HOMONYM_TO_CANDIDATES.get("pirganj"));

        HOMONYM_TO_CANDIDATES.put("phulbari", new Candidate[]{
                new Candidate("Dinajpur", 25.495, 88.953),
                new Candidate("Kurigram", 25.950, 89.560)
        });
        HOMONYM_TO_CANDIDATES.put("fulbari", HOMONYM_TO_CANDIDATES.get("phulbari"));
        HOMONYM_TO_CANDIDATES.put("ফুলবাড়ী", HOMONYM_TO_CANDIDATES.get("phulbari"));
        HOMONYM_TO_CANDIDATES.put("ফুলবাড়ী", HOMONYM_TO_CANDIDATES.get("phulbari"));

        HOMONYM_TO_CANDIDATES.put("kaliganj", new Candidate[]{
                new Candidate("Lalmonirhat", 25.983, 89.217),
                new Candidate("Gazipur", 23.925, 90.567),
                new Candidate("Jhenaidah", 23.410, 89.138),
                new Candidate("Satkhira", 22.450, 89.042)
        });
        HOMONYM_TO_CANDIDATES.put("kaligonj", HOMONYM_TO_CANDIDATES.get("kaliganj"));
        HOMONYM_TO_CANDIDATES.put("কালীগঞ্জ", HOMONYM_TO_CANDIDATES.get("kaliganj"));
        HOMONYM_TO_CANDIDATES.put("কালিগঞ্জ", HOMONYM_TO_CANDIDATES.get("kaliganj"));

        HOMONYM_TO_CANDIDATES.put("kishoreganj", new Candidate[]{
                new Candidate("Kishoreganj", 24.445, 90.777),
                new Candidate("Nilphamari", 25.910, 89.020)
        });
        HOMONYM_TO_CANDIDATES.put("kishoregonj", HOMONYM_TO_CANDIDATES.get("kishoreganj"));
        HOMONYM_TO_CANDIDATES.put("kishorganj", HOMONYM_TO_CANDIDATES.get("kishoreganj"));
        HOMONYM_TO_CANDIDATES.put("কিশোরগঞ্জ", HOMONYM_TO_CANDIDATES.get("kishoreganj"));

        HOMONYM_TO_CANDIDATES.put("nawabganj", new Candidate[]{
                new Candidate("Dinajpur", 25.417, 89.083),
                new Candidate("Dhaka", 23.660, 90.165),
                new Candidate("Chapainawabganj", 24.596, 88.277)
        });
        HOMONYM_TO_CANDIDATES.put("নবাবগঞ্জ", HOMONYM_TO_CANDIDATES.get("nawabganj"));

        HOMONYM_TO_CANDIDATES.put("mirpur", new Candidate[]{
                new Candidate("Dhaka", 23.806, 90.368),
                new Candidate("Kushtia", 23.933, 89.000)
        });
        HOMONYM_TO_CANDIDATES.put("মিরপুর", HOMONYM_TO_CANDIDATES.get("mirpur"));

        HOMONYM_TO_CANDIDATES.put("shibganj", new Candidate[]{
                new Candidate("Bogura", 25.008, 89.317),
                new Candidate("Chapainawabganj", 24.683, 88.167)
        });
        HOMONYM_TO_CANDIDATES.put("শিবগঞ্জ", HOMONYM_TO_CANDIDATES.get("shibganj"));

        HOMONYM_TO_CANDIDATES.put("durgapur", new Candidate[]{
                new Candidate("Netrokona", 25.125, 90.688),
                new Candidate("Rajshahi", 24.455, 88.767)
        });
        HOMONYM_TO_CANDIDATES.put("দুর্গাপুর", HOMONYM_TO_CANDIDATES.get("durgapur"));

        HOMONYM_TO_CANDIDATES.put("daulatpur", new Candidate[]{
                new Candidate("Kushtia", 24.000, 88.875),
                new Candidate("Manikganj", 23.958, 89.842),
                new Candidate("Khulna", 22.885, 89.520)
        });
        HOMONYM_TO_CANDIDATES.put("দৌলতপুর", HOMONYM_TO_CANDIDATES.get("daulatpur"));

        HOMONYM_TO_CANDIDATES.put("mohammadpur", new Candidate[]{
                new Candidate("Dhaka", 23.765, 90.358),
                new Candidate("Magura", 23.400, 89.608)
        });

        // --- ALL RANGPUR DIVISION UPAZILAS (EXPLICIT MAPPING) ---
        // Thakurgaon
        putUpazila("ranisankail", "Thakurgaon");
        putUpazila("ranishankail", "Thakurgaon");
        putUpazila("রানীশংকৈল", "Thakurgaon");
        putUpazila("baliadangi", "Thakurgaon");
        putUpazila("বালিয়াডাঙ্গী", "Thakurgaon");
        putUpazila("haripur", "Thakurgaon");
        putUpazila("হরিপুর", "Thakurgaon");

        // Panchagarh
        putUpazila("tetulia", "Panchagarh");
        putUpazila("tentulia", "Panchagarh");
        putUpazila("তেঁতুলিয়া", "Panchagarh");
        putUpazila("তেতুলিয়া", "Panchagarh");
        putUpazila("debiganj", "Panchagarh");
        putUpazila("দেবীগঞ্জ", "Panchagarh");
        putUpazila("boda", "Panchagarh");
        putUpazila("বোদা", "Panchagarh");
        putUpazila("atwari", "Panchagarh");
        putUpazila("আটোয়ারী", "Panchagarh");

        // Dinajpur
        putUpazila("birampur", "Dinajpur");
        putUpazila("বিরামপুর", "Dinajpur");
        putUpazila("birganj", "Dinajpur");
        putUpazila("বীরগঞ্জ", "Dinajpur");
        putUpazila("biral", "Dinajpur");
        putUpazila("birol", "Dinajpur");
        putUpazila("বিরল", "Dinajpur");
        putUpazila("bochaganj", "Dinajpur");
        putUpazila("বোচাগঞ্জ", "Dinajpur");
        putUpazila("setabganj", "Dinajpur");
        putUpazila("chirirbandar", "Dinajpur");
        putUpazila("চিরিরবন্দর", "Dinajpur");
        putUpazila("ghoraghat", "Dinajpur");
        putUpazila("ঘোড়াঘাট", "Dinajpur");
        putUpazila("hakimpur", "Dinajpur");
        putUpazila("হাকিমপুর", "Dinajpur");
        putUpazila("hili", "Dinajpur");
        putUpazila("kaharole", "Dinajpur");
        putUpazila("kaharol", "Dinajpur");
        putUpazila("কাহারোল", "Dinajpur");
        putUpazila("khansama", "Dinajpur");
        putUpazila("খানসামা", "Dinajpur");
        putUpazila("parbatipur", "Dinajpur");
        putUpazila("পার্বতীপুর", "Dinajpur");

        // Nilphamari
        putUpazila("saidpur", "Nilphamari");
        putUpazila("syedpur", "Nilphamari");
        putUpazila("সৈয়দপুর", "Nilphamari");
        putUpazila("domar", "Nilphamari");
        putUpazila("ডোমার", "Nilphamari");
        putUpazila("dimla", "Nilphamari");
        putUpazila("ডিমলা", "Nilphamari");
        putUpazila("jaldhaka", "Nilphamari");
        putUpazila("জলঢাকা", "Nilphamari");

        // Rangpur
        putUpazila("badarganj", "Rangpur");
        putUpazila("বদরগঞ্জ", "Rangpur");
        putUpazila("gangachara", "Rangpur");
        putUpazila("gangachhara", "Rangpur");
        putUpazila("গঙ্গাচড়া", "Rangpur");
        putUpazila("kaunia", "Rangpur");
        putUpazila("কাউনিয়া", "Rangpur");
        putUpazila("mithapukur", "Rangpur");
        putUpazila("মিঠাপুকুর", "Rangpur");
        putUpazila("pirgachha", "Rangpur");
        putUpazila("pirgacha", "Rangpur");
        putUpazila("পীরগাছা", "Rangpur");
        putUpazila("taraganj", "Rangpur");
        putUpazila("তারাগঞ্জ", "Rangpur");

        // Lalmonirhat
        putUpazila("aditmari", "Lalmonirhat");
        putUpazila("আদিতমারী", "Lalmonirhat");
        putUpazila("hatibandha", "Lalmonirhat");
        putUpazila("হাতীবান্ধা", "Lalmonirhat");
        putUpazila("patgram", "Lalmonirhat");
        putUpazila("পাটগ্রাম", "Lalmonirhat");

        // Kurigram
        putUpazila("bhurungamari", "Kurigram");
        putUpazila("ভুরুঙ্গামারী", "Kurigram");
        putUpazila("char rajibpur", "Kurigram");
        putUpazila("rajibpur", "Kurigram");
        putUpazila("chilmari", "Kurigram");
        putUpazila("চিলমারী", "Kurigram");
        putUpazila("nageshwari", "Kurigram");
        putUpazila("নাগেশ্বরী", "Kurigram");
        putUpazila("rajarhat", "Kurigram");
        putUpazila("রাজারহাট", "Kurigram");
        putUpazila("raomari", "Kurigram");
        putUpazila("rowmari", "Kurigram");
        putUpazila("রৌমারী", "Kurigram");
        putUpazila("ulipur", "Kurigram");
        putUpazila("উলিপুর", "Kurigram");

        // Gaibandha
        putUpazila("fulchhari", "Gaibandha");
        putUpazila("phulchhari", "Gaibandha");
        putUpazila("ফুলছড়ি", "Gaibandha");
        putUpazila("gobindaganj", "Gaibandha");
        putUpazila("গোবিন্দগঞ্জ", "Gaibandha");
        putUpazila("palashbari", "Gaibandha");
        putUpazila("পলাশবাড়ী", "Gaibandha");
        putUpazila("sadullapur", "Gaibandha");
        putUpazila("সাদুল্লাপুর", "Gaibandha");
        putUpazila("saghata", "Gaibandha");
        putUpazila("shaghata", "Gaibandha");
        putUpazila("সাঘাটা", "Gaibandha");
        putUpazila("sundarganj", "Gaibandha");
        putUpazila("সুন্দরগঞ্জ", "Gaibandha");

        // Common major Bangladesh upazilas / areas outside Rangpur Division
        putUpazila("savar", "Dhaka");
        putUpazila("uttara", "Dhaka");
        putUpazila("dhanmondi", "Dhaka");
        putUpazila("gulshan", "Dhaka");
        putUpazila("banani", "Dhaka");
        putUpazila("motijheel", "Dhaka");
        putUpazila("keraniganj", "Dhaka");
        putUpazila("ashulia", "Dhaka");
        putUpazila("tongi", "Gazipur");
        putUpazila("sreepur", "Gazipur");
        putUpazila("kaliakair", "Gazipur");
        putUpazila("siddhirganj", "Narayanganj");
        putUpazila("fatullah", "Narayanganj");
        putUpazila("teknaf", "Cox's Bazar");
        putUpazila("ukhiya", "Cox's Bazar");
        putUpazila("sitakunda", "Chattogram");
        putUpazila("hathazari", "Chattogram");
        putUpazila("patiya", "Chattogram");
        putUpazila("sreemangal", "Moulvibazar");
        putUpazila("ishwardi", "Pabna");
        putUpazila("mongla", "Bagerhat");
        putUpazila("kuakata", "Patuakhali");
        putUpazila("kalapara", "Patuakhali");
        putUpazila("benapole", "Jashore");
        putUpazila("bhairab", "Kishoreganj");
        putUpazila("akhaura", "Brahmanbaria");
        putUpazila("santahar", "Bogura");
        putUpazila("sherpur bogura", "Bogura");
    }

    private BangladeshDistrictNormalizer() {}

    private static void putAlias(String alias, String canonicalDistrictEn) {
        ALIAS_TO_DISTRICT.put(normalizeKey(alias), canonicalDistrictEn);
    }

    private static void putUpazila(String upazila, String canonicalDistrictEn) {
        UNIQUE_UPAZILA_TO_DISTRICT.put(normalizeKey(upazila), canonicalDistrictEn);
    }

    /**
     * Strips verbose administrative suffixes returned by Android Geocoder
     * (e.g., "Thakurgaon District" -> "Thakurgaon", "Pirganj Upazila" -> "Pirganj").
     */
    @NonNull
    public static String stripLocationSuffix(@Nullable String raw) {
        if (raw == null) return "";
        String s = raw.trim();
        if (s.isEmpty()) return "";

        String[] suffixes = {
                " City Corporation", " Pourashava", " Municipality", " Sadar Upazila",
                " Upazila", " District", " Division", " Zilla", " Zila", " Thana",
                " Sadar", " City",
                " সিটি কর্পোরেশন", " পৌরসভা", " সদর উপজেলা", " উপজেলা",
                " জেলা", " বিভাগ", " থানা", " সদর"
        };

        boolean changed = true;
        while (changed) {
            changed = false;
            String lower = s.toLowerCase(Locale.ROOT);
            for (String suf : suffixes) {
                if (lower.endsWith(suf.toLowerCase(Locale.ROOT)) && s.length() > suf.length()) {
                    s = s.substring(0, s.length() - suf.length()).trim();
                    changed = true;
                    break;
                }
            }
        }
        return s;
    }

    @NonNull
    public static String cleanDivisionName(@Nullable String rawAdminArea) {
        if (rawAdminArea == null) return "";
        String cleaned = stripLocationSuffix(rawAdminArea);
        if (cleaned.isEmpty()) return "";
        for (BangladeshDirectory.DivisionInfo d : BangladeshDirectory.getDivisions()) {
            if (d.nameEn.equalsIgnoreCase(cleaned) || d.nameBn.equals(cleaned)) {
                return d.nameEn;
            }
        }
        String lower = cleaned.toLowerCase(Locale.ROOT);
        if (lower.contains("chittagong")) return "Chattogram";
        if (lower.contains("barisal")) return "Barishal";
        return cleaned;
    }

    /**
     * Resolves a user's locationName, adminArea, and optional GPS coordinates into a single
     * canonical Bangladesh district (1 of 64) + division + optional sub-area (upazila).
     */
    @NonNull
    public static NormalizedLocation resolve(@Nullable String rawLocationName,
                                             @Nullable String rawAdminArea,
                                             @Nullable Double latitude,
                                             @Nullable Double longitude) {
        String rawLoc = rawLocationName != null ? rawLocationName.trim() : "";
        String cleanLoc = stripLocationSuffix(rawLoc);
        String key = normalizeKey(cleanLoc);
        String cleanDiv = cleanDivisionName(rawAdminArea);

        boolean hasValidBdCoords = latitude != null && longitude != null
                && !Double.isNaN(latitude) && !Double.isNaN(longitude)
                && latitude >= 20.3 && latitude <= 26.8
                && longitude >= 87.8 && longitude <= 92.9;

        // 1. Check homonymous names FIRST (e.g., Pirganj -> Thakurgaon vs Rangpur, Kishoreganj -> Kishoreganj vs Nilphamari)
        if (!key.isEmpty() && HOMONYM_TO_CANDIDATES.containsKey(key)) {
            Candidate[] candidates = HOMONYM_TO_CANDIDATES.get(key);
            if (candidates != null && candidates.length > 0) {
                String pickedDistrict = disambiguateCandidates(candidates, cleanDiv, latitude, longitude, hasValidBdCoords);
                BangladeshDirectory.Place place = CANONICAL_BY_EN.get(pickedDistrict.toLowerCase(Locale.ROOT));
                if (place != null) {
                    String area = place.nameEn.equalsIgnoreCase(cleanLoc) ? "" : cleanLoc;
                    return buildFromPlace(place, area);
                }
            }
        }

        // 2. Direct district match (English, Bengali, or spelling alias)
        if (!key.isEmpty() && ALIAS_TO_DISTRICT.containsKey(key)) {
            String districtEn = ALIAS_TO_DISTRICT.get(key);
            BangladeshDirectory.Place place = districtEn != null
                    ? CANONICAL_BY_EN.get(districtEn.toLowerCase(Locale.ROOT)) : null;
            if (place != null) {
                return buildFromPlace(place, "");
            }
        }

        // 3. Unique upazila / locality mapping
        if (!key.isEmpty() && UNIQUE_UPAZILA_TO_DISTRICT.containsKey(key)) {
            String districtEn = UNIQUE_UPAZILA_TO_DISTRICT.get(key);
            BangladeshDirectory.Place place = districtEn != null
                    ? CANONICAL_BY_EN.get(districtEn.toLowerCase(Locale.ROOT)) : null;
            if (place != null) {
                String area = place.nameEn.equalsIgnoreCase(cleanLoc) ? "" : cleanLoc;
                return buildFromPlace(place, area);
            }
        }

        // 4. Composite string check (e.g., "Pirganj, Thakurgaon" or "Tetulia / Panchagarh")
        if (!cleanLoc.isEmpty() && (cleanLoc.contains(",") || cleanLoc.contains("/") || cleanLoc.contains("-"))) {
            String[] parts = cleanLoc.split("[,/\\-]");
            for (int i = parts.length - 1; i >= 0; i--) {
                String partClean = stripLocationSuffix(parts[i]);
                String partKey = normalizeKey(partClean);
                if (ALIAS_TO_DISTRICT.containsKey(partKey)) {
                    String districtEn = ALIAS_TO_DISTRICT.get(partKey);
                    BangladeshDirectory.Place place = districtEn != null
                            ? CANONICAL_BY_EN.get(districtEn.toLowerCase(Locale.ROOT)) : null;
                    if (place != null) {
                        String area = stripLocationSuffix(parts[0]);
                        if (area.equalsIgnoreCase(place.nameEn) || area.equals(place.nameBn)) area = "";
                        return buildFromPlace(place, area);
                    }
                }
            }
        }

        // 5. GPS nearest canonical Bangladesh district fallback (resolves any unlisted rural union/upazila)
        if (hasValidBdCoords) {
            BangladeshDirectory.Place nearest = findNearestDistrict(latitude, longitude);
            if (nearest != null) {
                String area = (!cleanLoc.isEmpty() && !cleanLoc.equalsIgnoreCase(nearest.nameEn)
                        && !cleanLoc.equals(nearest.nameBn) && !cleanLoc.contains("°"))
                        ? cleanLoc : "";
                return buildFromPlace(nearest, area);
            }
        }

        // 6. Unknown or non-Bangladesh fallback
        String fallbackDivBn = BangladeshDirectory.getDivisionNameBn(cleanDiv);
        return new NormalizedLocation(cleanLoc, cleanLoc, cleanDiv, fallbackDivBn, "", false);
    }

    private static String disambiguateCandidates(Candidate[] candidates,
                                                 String cleanDiv,
                                                 @Nullable Double lat,
                                                 @Nullable Double lon,
                                                 boolean hasValidBdCoords) {
        if (hasValidBdCoords && lat != null && lon != null) {
            Candidate best = candidates[0];
            double bestDistSq = Double.MAX_VALUE;
            for (Candidate c : candidates) {
                double dLat = c.lat - lat;
                double dLon = c.lon - lon;
                double distSq = dLat * dLat + dLon * dLon;
                if (distSq < bestDistSq) {
                    bestDistSq = distSq;
                    best = c;
                }
            }
            return best.districtEn;
        }
        // Without GPS coordinates, try matching by division if one candidate uniquely matches
        if (cleanDiv != null && !cleanDiv.isEmpty()) {
            for (Candidate c : candidates) {
                BangladeshDirectory.Place p = CANONICAL_BY_EN.get(c.districtEn.toLowerCase(Locale.ROOT));
                if (p != null && p.divisionEn.equalsIgnoreCase(cleanDiv)) {
                    return c.districtEn;
                }
            }
        }
        return candidates[0].districtEn;
    }

    @Nullable
    private static BangladeshDirectory.Place findNearestDistrict(double lat, double lon) {
        List<BangladeshDirectory.Place> districts = BangladeshDirectory.getAllDistricts();
        BangladeshDirectory.Place best = null;
        double bestDistSq = Double.MAX_VALUE;
        for (BangladeshDirectory.Place p : districts) {
            double dLat = p.lat - lat;
            double dLon = p.lon - lon;
            double distSq = dLat * dLat + dLon * dLon;
            if (distSq < bestDistSq) {
                bestDistSq = distSq;
                best = p;
            }
        }
        // Within ~1.0 deg (~110 km) of a district HQ
        return bestDistSq <= 1.0 ? best : null;
    }

    private static NormalizedLocation buildFromPlace(BangladeshDirectory.Place place, String area) {
        String divBn = BangladeshDirectory.getDivisionNameBn(place.divisionEn);
        return new NormalizedLocation(
                place.nameEn,
                place.nameBn,
                place.divisionEn,
                divBn,
                area != null ? area.trim() : "",
                true
        );
    }

    private static String normalizeKey(@Nullable String raw) {
        if (raw == null) return "";
        return raw.trim()
                .toLowerCase(Locale.ROOT)
                .replace("'", "")
                .replace("’", "")
                .replace(".", "")
                .replaceAll("\\s+", " ");
    }
}
