package com.example.util;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.example.data.location.BangladeshAdminDataStore;
import com.example.data.model.BangladeshDirectory;

import java.util.List;
import java.util.Locale;

/**
 * Dynamic nationwide normalizer and location formatter for all 64 Bangladesh districts
 * and their upazilas/municipalities/thanas.
 *
 * Key guarantees:
 * 1. Powered by {@link BangladeshAdminDataStore} (versioned JSON seed + silent background cloud sync)
 *    with zero hardcoded district/upazila tables.
 * 2. Strictly prioritizes authoritative District names over Division names, and filters out
 *    all 8 Bangladesh Division labels from secondary display slots unless genuinely the District.
 * 3. Formats Bangladesh locations consistently as "[Area/Upazila], [District]"
 *    (or "[District], Bangladesh" / "[জেলা], বাংলাদেশ" when Area == District).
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

    private BangladeshDistrictNormalizer() {}

    public static boolean isInsideBangladeshBounds(@Nullable Double lat, @Nullable Double lon) {
        return lat != null && lon != null
                && !Double.isNaN(lat) && !Double.isNaN(lon)
                && lat >= 20.3 && lat <= 26.8
                && lon >= 87.8 && lon <= 92.9;
    }

    /**
     * Returns true when a raw label explicitly denotes an administrative Division
     * (e.g., "Rangpur Division", "Dhaka Division", "রংপুর বিভাগ").
     * Such labels must NEVER be placed into the District slot.
     */
    public static boolean isExplicitDivisionLabel(@Nullable String raw) {
        if (raw == null) return false;
        String lower = raw.trim().toLowerCase(Locale.ROOT);
        return lower.contains("division") || lower.contains("বিভাগ");
    }

    /**
     * Returns true when a label matches any of Bangladesh's 8 Division names
     * (English, Bengali, or common spelling aliases, with or without "Division"/"বিভাগ").
     */
    public static boolean isBangladeshDivisionName(@Nullable String raw) {
        if (raw == null || raw.trim().isEmpty()) return false;
        if (isExplicitDivisionLabel(raw)) return true;
        String key = normalizeKey(stripLocationSuffix(raw));
        if (key.isEmpty()) return false;
        return BangladeshAdminDataStore.getSnapshot().divisionNormalizedKeys.contains(key);
    }

    /**
     * Returns true when a raw geocoder label is a placeholder/unnamed road, generic road type,
     * highway code, Open Location Plus Code, raw coordinates, or numeric noise rather than a
     * real administrative area/upazila/town.
     */
    public static boolean isGenericOrUnnamedRoad(@Nullable String raw) {
        if (raw == null) return false;
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) return false;

        // Reject Open Location / Plus Codes (e.g., "2M5R+9X") and coordinate strings
        if (trimmed.contains("+") || trimmed.contains("°")) return true;

        // Reject pure digits / punctuation (postal codes, house numbers, raw numeric coords)
        boolean hasLetter = false;
        for (int i = 0; i < trimmed.length(); i++) {
            if (Character.isLetter(trimmed.charAt(i))) {
                hasLetter = true;
                break;
            }
        }
        if (!hasLetter) return true;

        String lower = trimmed.toLowerCase(Locale.ROOT)
                .replaceAll("[\\-_.,/()]+", " ")
                .replaceAll("\\s+", " ")
                .trim();

        // Reject unnamed road phrases across English, Romanized Bengali, and Bengali script
        if (lower.contains("unnamed")
                || lower.contains("nambihin")
                || lower.contains("namihin")
                || lower.contains("nam bihin")
                || lower.contains("namhin")
                || lower.contains("unknown road")
                || lower.contains("no name")
                || lower.contains("নামবিহীন")
                || lower.contains("নামবিহিন")
                || lower.contains("নামিহিন")
                || lower.contains("নামহীন")
                || lower.contains("অজানা রাস্তা")
                || lower.contains("অজানা সড়ক")
                || lower.contains("অজানা সড়ক")) {
            return true;
        }

        // Reject standalone generic thoroughfare labels
        switch (lower) {
            case "road":
            case "rd":
            case "rasta":
            case "sorok":
            case "sarak":
            case "highway":
            case "hwy":
            case "street":
            case "st":
            case "lane":
            case "avenue":
            case "ave":
            case "expressway":
            case "bypass":
            case "link road":
            case "main road":
            case "feedar road":
            case "feeder road":
            case "national highway":
            case "regional highway":
            case "bridge":
            case "culvert":
            case "none":
            case "null":
            case "unknown":
            case "রাস্তা":
            case "সড়ক":
            case "সড়ক":
            case "মহাসড়ক":
            case "মহাসড়ক":
            case "গলি":
            case "বাইপাস":
            case "হাইওয়ে":
            case "হাইওয়ে":
                return true;
            default:
                break;
        }

        // Reject Bangladesh / international highway route codes (e.g., "N5", "R587", "Z5008", "AH2")
        if (trimmed.matches("^[A-Za-z]{1,2}[-\\s]?\\d{1,5}[A-Za-z]?$")) {
            return true;
        }

        return false;
    }

    /**
     * Matches a raw string against canonical Bangladesh district names (EN/BN/aliases).
     * Explicitly rejects Division labels such as "Rangpur Division" or "রংপুর বিভাগ".
     */
    @NonNull
    public static String matchCanonicalDistrictName(@Nullable String raw) {
        if (raw == null || raw.trim().isEmpty()) return "";
        if (isExplicitDivisionLabel(raw)) return "";
        String key = normalizeKey(stripLocationSuffix(raw));
        if (key.isEmpty()) return "";
        BangladeshAdminDataStore.Snapshot snap = BangladeshAdminDataStore.getSnapshot();
        String match = snap.districtAliasToEn.get(key);
        return match != null ? match : "";
    }

    @NonNull
    public static String getDistrictNameBn(@Nullable String districtEn) {
        if (districtEn == null || districtEn.trim().isEmpty()) return "";
        BangladeshAdminDataStore.Snapshot snap = BangladeshAdminDataStore.getSnapshot();
        BangladeshDirectory.Place p = snap.canonicalDistrictByLowerEn.get(districtEn.trim().toLowerCase(Locale.ROOT));
        return p != null ? p.nameBn : districtEn.trim();
    }

    /**
     * Strips verbose administrative suffixes returned by Android Geocoder / OSM / BigDataCloud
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
        String key = normalizeKey(cleaned);
        BangladeshAdminDataStore.Snapshot snap = BangladeshAdminDataStore.getSnapshot();
        String canonicalDiv = snap.divisionAliasToEn.get(key);
        if (canonicalDiv != null) return canonicalDiv;

        // If rawAdminArea is actually a canonical District, resolve its parent Division
        String canonicalDist = snap.districtAliasToEn.get(key);
        if (canonicalDist != null) {
            BangladeshDirectory.Place p = snap.canonicalDistrictByLowerEn.get(canonicalDist.toLowerCase(Locale.ROOT));
            if (p != null && !p.divisionEn.isEmpty()) {
                return p.divisionEn;
            }
        }
        return cleaned;
    }

    /**
     * Resolves a location label, adminArea (District or legacy Division), and optional GPS
     * coordinates into a canonical Bangladesh district + division + optional sub-area.
     */
    @NonNull
    public static NormalizedLocation resolve(@Nullable String rawLocationName,
                                             @Nullable String rawAdminArea,
                                             @Nullable Double latitude,
                                             @Nullable Double longitude) {
        return resolve(rawLocationName, rawAdminArea, latitude, longitude, false, true);
    }

    /**
     * Full resolution overload allowing callers with polygon-verified live District results
     * (e.g., Android Geocoder subAdminArea or OSM Nominatim state_district) to mark
     * {@code adminIsVerifiedDistrict = true} and control offline centroid fallback.
     */
    @NonNull
    public static NormalizedLocation resolve(@Nullable String rawLocationName,
                                             @Nullable String rawAdminArea,
                                             @Nullable Double latitude,
                                             @Nullable Double longitude,
                                             boolean adminIsVerifiedDistrict,
                                             boolean allowCentroidFallback) {
        BangladeshAdminDataStore.Snapshot snap = BangladeshAdminDataStore.getSnapshot();

        String rawLoc = rawLocationName != null ? rawLocationName.trim() : "";
        String cleanLoc = (isExplicitDivisionLabel(rawLoc) || isGenericOrUnnamedRoad(rawLoc))
                ? "" : stripLocationSuffix(rawLoc);
        if (isGenericOrUnnamedRoad(cleanLoc)) {
            cleanLoc = "";
        }
        String key = normalizeKey(cleanLoc);

        boolean adminIsExplicitDiv = isExplicitDivisionLabel(rawAdminArea);
        String adminDistrictCandidate = adminIsExplicitDiv ? "" : matchCanonicalDistrictName(rawAdminArea);
        String cleanDiv = cleanDivisionName(rawAdminArea);
        boolean hasValidBdCoords = isInsideBangladeshBounds(latitude, longitude);

        // 0. If caller already has a polygon-verified live District from Geocoder/Nominatim/BigDataCloud,
        // trust it immediately and NEVER override it with straight-line centroid approximation.
        if (adminIsVerifiedDistrict && !adminDistrictCandidate.isEmpty()) {
            BangladeshDirectory.Place verifiedPlace = snap.canonicalDistrictByLowerEn
                    .get(adminDistrictCandidate.toLowerCase(Locale.ROOT));
            if (verifiedPlace != null) {
                String area = cleanAreaRelativeToDistrict(cleanLoc, verifiedPlace);
                return buildFromPlace(verifiedPlace, area);
            }
        }

        // 1. Check homonymous upazilas/places FIRST (e.g., Pirganj -> Thakurgaon vs Rangpur,
        //    Phulbari -> Dinajpur vs Kurigram, Kaliganj -> 4 districts, Kishoreganj -> Kishoreganj vs Nilphamari)
        if (!key.isEmpty() && snap.homonymToCandidates.containsKey(key)) {
            List<BangladeshAdminDataStore.HomonymCandidate> candidates = snap.homonymToCandidates.get(key);
            if (candidates != null && !candidates.isEmpty()) {
                String pickedDistrict = disambiguateCandidates(
                        snap, candidates, adminDistrictCandidate, cleanDiv, latitude, longitude, hasValidBdCoords);
                BangladeshDirectory.Place place = snap.canonicalDistrictByLowerEn
                        .get(pickedDistrict.toLowerCase(Locale.ROOT));
                if (place != null) {
                    String area = cleanAreaRelativeToDistrict(cleanLoc, place);
                    return buildFromPlace(place, area);
                }
            }
        }

        // 2. Direct district match on rawLocationName (English, Bengali, or spelling alias)
        if (!key.isEmpty() && snap.districtAliasToEn.containsKey(key)) {
            String districtEn = snap.districtAliasToEn.get(key);
            BangladeshDirectory.Place place = districtEn != null
                    ? snap.canonicalDistrictByLowerEn.get(districtEn.toLowerCase(Locale.ROOT)) : null;
            if (place != null) {
                return buildFromPlace(place, "");
            }
        }

        // 3. Unique upazila / locality mapping across all 64 districts from dynamic dataset
        if (!key.isEmpty() && snap.uniqueUpazilaToDistrict.containsKey(key)) {
            String districtEn = snap.uniqueUpazilaToDistrict.get(key);
            BangladeshDirectory.Place place = districtEn != null
                    ? snap.canonicalDistrictByLowerEn.get(districtEn.toLowerCase(Locale.ROOT)) : null;
            if (place != null) {
                String area = cleanAreaRelativeToDistrict(cleanLoc, place);
                return buildFromPlace(place, area);
            }
        }

        // 4. Composite string check (e.g., "Pirganj, Thakurgaon" or "Tetulia / Panchagarh"),
        //    strictly skipping explicit Division tokens like "Rangpur Division"
        if (!cleanLoc.isEmpty() && (cleanLoc.contains(",") || cleanLoc.contains("/") || cleanLoc.contains("-"))) {
            String[] parts = cleanLoc.split("[,/\\-]");
            for (int i = parts.length - 1; i >= 0; i--) {
                String rawPart = parts[i].trim();
                if (isExplicitDivisionLabel(rawPart)) continue;
                String partClean = stripLocationSuffix(rawPart);
                String partKey = normalizeKey(partClean);
                if (snap.districtAliasToEn.containsKey(partKey)) {
                    String districtEn = snap.districtAliasToEn.get(partKey);
                    BangladeshDirectory.Place place = districtEn != null
                            ? snap.canonicalDistrictByLowerEn.get(districtEn.toLowerCase(Locale.ROOT)) : null;
                    if (place != null) {
                        String firstPart = stripLocationSuffix(parts[0]);
                        String area = cleanAreaRelativeToDistrict(firstPart, place);
                        return buildFromPlace(place, area);
                    }
                }
            }
        }

        // 5. Authoritative District in rawAdminArea (e.g., unlisted union/village with known District)
        if (!adminDistrictCandidate.isEmpty()) {
            BangladeshDirectory.Place adminPlace = snap.canonicalDistrictByLowerEn
                    .get(adminDistrictCandidate.toLowerCase(Locale.ROOT));
            if (adminPlace != null) {
                // Guard against legacy cached bare Division names (e.g., old prefs stored "Rangpur"
                // when the user was actually in a Thakurgaon village 100 km away).
                boolean isDivisionHomonym = isBangladeshDivisionName(adminDistrictCandidate);
                boolean trustedAdmin = !isDivisionHomonym || !hasValidBdCoords || !allowCentroidFallback
                        || isPlausiblyNearDistrict(adminPlace, latitude, longitude);
                if (trustedAdmin) {
                    String area = cleanAreaRelativeToDistrict(cleanLoc, adminPlace);
                    return buildFromPlace(adminPlace, area);
                }
            }
        }

        // 6. Offline fallback ONLY: GPS nearest canonical Bangladesh district
        //    (only reached when offline or when live geocoders could not determine a District)
        if (allowCentroidFallback && hasValidBdCoords) {
            BangladeshDirectory.Place nearest = findNearestDistrict(snap, latitude, longitude);
            if (nearest != null) {
                String area = cleanAreaRelativeToDistrict(cleanLoc, nearest);
                return buildFromPlace(nearest, area);
            }
        }

        // 7. Unknown or non-Bangladesh fallback
        String fallbackDivBn = BangladeshDirectory.getDivisionNameBn(cleanDiv);
        return new NormalizedLocation(cleanLoc, cleanLoc, cleanDiv, fallbackDivBn, "", false);
    }

    /**
     * Formats any location cleanly for UI display across Home, Widgets, Search, Saved Locations, and Sharing.
     *
     * Rules for Bangladesh:
     * - ALWAYS formats as "[Area/Upazila], [District]" (e.g., "Pirganj, Thakurgaon" / "পীরগঞ্জ, ঠাকুরগাঁও")
     * - When Area is empty or equals District, formats as "[District], Bangladesh" / "[জেলা], বাংলাদেশ"
     * - NEVER displays any of the 8 Division names in the secondary slot unless confirmed as the District.
     */
    @NonNull
    public static String formatDisplayLocation(@Nullable String locationName,
                                               @Nullable String adminArea,
                                               @Nullable String country,
                                               @Nullable Double lat,
                                               @Nullable Double lon,
                                               boolean isBn) {
        String rawCity = locationName != null ? locationName.trim() : "";
        String rawCountry = country != null ? country.trim() : "";

        boolean isBangladesh = rawCountry.isEmpty()
                || "Bangladesh".equalsIgnoreCase(rawCountry)
                || "বাংলাদেশ".equals(rawCountry)
                || "BD".equalsIgnoreCase(rawCountry)
                || isInsideBangladeshBounds(lat, lon);

        if (isBangladesh) {
            NormalizedLocation norm = resolve(rawCity, adminArea, lat, lon, false, true);
            if (norm.knownDistrict) {
                String districtLabel = isBn ? norm.districtBn : norm.districtEn;
                String areaLabel = resolveLocalizedAreaLabel(norm.areaName, norm, isBn);
                if (areaLabel.isEmpty()
                        || areaLabel.equalsIgnoreCase(norm.districtEn)
                        || areaLabel.equals(norm.districtBn)
                        || isExplicitDivisionLabel(areaLabel)) {
                    return districtLabel + ", " + (isBn ? "বাংলাদেশ" : "Bangladesh");
                }
                return areaLabel + ", " + districtLabel;
            }
        }

        String cleanCity = isGenericOrUnnamedRoad(rawCity) ? "" : stripLocationSuffix(rawCity);
        if (isGenericOrUnnamedRoad(cleanCity)) cleanCity = "";
        if (cleanCity.isEmpty() && !isGenericOrUnnamedRoad(rawCity)) cleanCity = rawCity;
        if (rawCountry.isEmpty()) return cleanCity;
        if ("Bangladesh".equalsIgnoreCase(rawCountry) && isBn) {
            return cleanCity.isEmpty() ? "বাংলাদেশ" : (cleanCity + ", বাংলাদেশ");
        }
        if (cleanCity.isEmpty()) return rawCountry;
        return cleanCity.equalsIgnoreCase(rawCountry) ? cleanCity : (cleanCity + ", " + rawCountry);
    }

    @NonNull
    private static String resolveLocalizedAreaLabel(@NonNull String rawArea,
                                                    @NonNull NormalizedLocation norm,
                                                    boolean isBn) {
        if (rawArea.isEmpty() || isGenericOrUnnamedRoad(rawArea)) return "";
        String clean = stripLocationSuffix(rawArea);
        if (clean.isEmpty() || clean.contains("°")
                || isExplicitDivisionLabel(clean)
                || isGenericOrUnnamedRoad(clean)) {
            return "";
        }
        if (clean.equalsIgnoreCase(norm.districtEn) || clean.equals(norm.districtBn)) return "";

        // If the area is in our dynamic featured upazilas/places list, localize EN<->BN cleanly
        BangladeshAdminDataStore.Snapshot snap = BangladeshAdminDataStore.getSnapshot();
        String key = normalizeKey(clean);
        for (BangladeshDirectory.Place p : snap.allPlaces) {
            if (!"UPAZILA".equals(p.type)) continue;
            String pEnClean = stripLocationSuffix(p.nameEn);
            String pBnClean = stripLocationSuffix(p.nameBn);
            if (normalizeKey(pEnClean).equals(key) || normalizeKey(pBnClean).equals(key)) {
                if (p.districtEn.isEmpty() || p.districtEn.equalsIgnoreCase(norm.districtEn)) {
                    return isBn ? pBnClean : pEnClean;
                }
            }
        }
        return clean;
    }

    @NonNull
    private static String cleanAreaRelativeToDistrict(@NonNull String cleanLoc,
                                                      @NonNull BangladeshDirectory.Place district) {
        if (cleanLoc.isEmpty() || cleanLoc.contains("°")
                || isExplicitDivisionLabel(cleanLoc)
                || isGenericOrUnnamedRoad(cleanLoc)) {
            return "";
        }
        if (cleanLoc.equalsIgnoreCase(district.nameEn) || cleanLoc.equals(district.nameBn)) {
            return "";
        }
        // If cleanLoc was a spelling alias of the same district (e.g., "Chittagong" vs "Chattogram")
        String matched = matchCanonicalDistrictName(cleanLoc);
        if (!matched.isEmpty() && matched.equalsIgnoreCase(district.nameEn)) {
            return "";
        }
        return cleanLoc;
    }

    private static boolean isPlausiblyNearDistrict(@NonNull BangladeshDirectory.Place district,
                                                   @Nullable Double lat,
                                                   @Nullable Double lon) {
        if (lat == null || lon == null) return true;
        double dLat = district.lat - lat;
        double dLon = district.lon - lon;
        // ~0.48 deg (~53 km) radius around district HQ
        return (dLat * dLat + dLon * dLon) <= 0.23;
    }

    private static String disambiguateCandidates(BangladeshAdminDataStore.Snapshot snap,
                                                 List<BangladeshAdminDataStore.HomonymCandidate> candidates,
                                                 String adminDistrictCandidate,
                                                 String cleanDiv,
                                                 @Nullable Double lat,
                                                 @Nullable Double lon,
                                                 boolean hasValidBdCoords) {
        // 1. If rawAdminArea names a non-division-homonym District matching one candidate, use it directly
        if (adminDistrictCandidate != null && !adminDistrictCandidate.isEmpty()
                && !isBangladeshDivisionName(adminDistrictCandidate)) {
            for (BangladeshAdminDataStore.HomonymCandidate c : candidates) {
                if (c.districtEn.equalsIgnoreCase(adminDistrictCandidate)) {
                    return c.districtEn;
                }
            }
        }

        // 2. GPS coordinates disambiguate homonyms accurately (e.g., Pirganj in Thakurgaon vs Rangpur)
        if (hasValidBdCoords && lat != null && lon != null) {
            BangladeshAdminDataStore.HomonymCandidate best = candidates.get(0);
            double bestDistSq = Double.MAX_VALUE;
            for (BangladeshAdminDataStore.HomonymCandidate c : candidates) {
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

        // 3. Without GPS coordinates, match exact adminDistrictCandidate (even if division-homonym)
        if (adminDistrictCandidate != null && !adminDistrictCandidate.isEmpty()) {
            for (BangladeshAdminDataStore.HomonymCandidate c : candidates) {
                if (c.districtEn.equalsIgnoreCase(adminDistrictCandidate)) {
                    return c.districtEn;
                }
            }
        }

        // 4. Match by Division hint if unique
        if (cleanDiv != null && !cleanDiv.isEmpty()) {
            for (BangladeshAdminDataStore.HomonymCandidate c : candidates) {
                BangladeshDirectory.Place p = snap.canonicalDistrictByLowerEn.get(c.districtEn.toLowerCase(Locale.ROOT));
                if (p != null && p.divisionEn.equalsIgnoreCase(cleanDiv)) {
                    return c.districtEn;
                }
            }
        }
        return candidates.get(0).districtEn;
    }

    @Nullable
    private static BangladeshDirectory.Place findNearestDistrict(BangladeshAdminDataStore.Snapshot snap,
                                                                 double lat,
                                                                 double lon) {
        BangladeshDirectory.Place best = null;
        double bestDistSq = Double.MAX_VALUE;
        for (BangladeshDirectory.Place p : snap.districts) {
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
        return BangladeshAdminDataStore.normalizeKey(raw);
    }
}
