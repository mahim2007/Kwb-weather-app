package com.example.data.model;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.example.data.location.BangladeshAdminDataStore;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Dynamic, self-updating directory of Bangladesh Divisions, all 64 Districts,
 * featured Upazilas, and major Bangladesh Railway stations.
 *
 * Backed by {@link BangladeshAdminDataStore}, which loads the bundled late-2026
 * seed dataset and silently refreshes from cloud config when newer versions are published.
 */
public final class BangladeshDirectory {

    public static class Place {
        public final String nameEn;
        public final String nameBn;
        public final String divisionEn;
        public final String districtEn;
        public final String type; // DIVISION, DISTRICT, UPAZILA, RAILWAY
        public final double lat;
        public final double lon;

        public Place(String nameEn, String nameBn, String divisionEn, String type, double lat, double lon) {
            this(nameEn, nameBn, divisionEn, type, lat, lon, "DISTRICT".equals(type) ? nameEn : "");
        }

        public Place(String nameEn,
                     String nameBn,
                     String divisionEn,
                     String type,
                     double lat,
                     double lon,
                     @Nullable String districtEn) {
            this.nameEn = nameEn != null ? nameEn : "";
            this.nameBn = nameBn != null ? nameBn : this.nameEn;
            this.divisionEn = divisionEn != null ? divisionEn : "";
            this.type = type != null ? type : "DISTRICT";
            this.lat = lat;
            this.lon = lon;
            if (districtEn != null && !districtEn.trim().isEmpty()) {
                this.districtEn = districtEn.trim();
            } else if ("DISTRICT".equals(this.type)) {
                this.districtEn = this.nameEn;
            } else {
                this.districtEn = "";
            }
        }

        public String getDisplayName(boolean isBn) {
            return isBn ? nameBn : nameEn;
        }
    }

    public static class DivisionInfo {
        public final String nameEn;
        public final String nameBn;

        public DivisionInfo(String nameEn, String nameBn) {
            this.nameEn = nameEn;
            this.nameBn = nameBn;
        }
    }

    private BangladeshDirectory() {}

    @NonNull
    public static List<Place> getAllBangladeshPlaces() {
        return new ArrayList<>(BangladeshAdminDataStore.getSnapshot().allPlaces);
    }

    @NonNull
    public static List<Place> getRailwayStations() {
        return new ArrayList<>(BangladeshAdminDataStore.getSnapshot().railwayStations);
    }

    @NonNull
    public static List<Place> search(@Nullable String query) {
        List<Place> all = BangladeshAdminDataStore.getSnapshot().allPlaces;
        if (query == null || query.trim().isEmpty()) {
            return new ArrayList<>(all);
        }
        String q = query.trim().toLowerCase(Locale.ROOT);
        List<Place> matches = new ArrayList<>();
        for (Place p : all) {
            if (p.nameEn.toLowerCase(Locale.ROOT).contains(q)
                    || p.nameBn.contains(q)
                    || p.districtEn.toLowerCase(Locale.ROOT).contains(q)
                    || p.divisionEn.toLowerCase(Locale.ROOT).contains(q)) {
                matches.add(p);
            }
        }
        return matches;
    }

    @NonNull
    public static List<DivisionInfo> getDivisions() {
        return new ArrayList<>(BangladeshAdminDataStore.getSnapshot().divisions);
    }

    @NonNull
    public static String getDivisionNameBn(@Nullable String divisionEn) {
        if (divisionEn == null || divisionEn.trim().isEmpty()) return "";
        for (DivisionInfo d : BangladeshAdminDataStore.getSnapshot().divisions) {
            if (d.nameEn.equalsIgnoreCase(divisionEn.trim())) return d.nameBn;
        }
        return divisionEn.trim();
    }

    @NonNull
    public static List<Place> getAllDistricts() {
        return new ArrayList<>(BangladeshAdminDataStore.getSnapshot().districts);
    }

    @NonNull
    public static List<Place> getDistrictsByDivision(@Nullable String divisionEn) {
        List<Place> districts = new ArrayList<>();
        if (divisionEn == null || divisionEn.trim().isEmpty()) return districts;
        for (Place p : BangladeshAdminDataStore.getSnapshot().districts) {
            if (p.divisionEn.equalsIgnoreCase(divisionEn.trim())) {
                districts.add(p);
            }
        }
        return districts;
    }

    @NonNull
    public static List<Place> getMajorMapAnchors() {
        List<Place> anchors = new ArrayList<>();
        List<Place> districts = BangladeshAdminDataStore.getSnapshot().districts;
        String[] keys = {"Dhaka", "Chattogram", "Sylhet", "Rajshahi", "Khulna", "Barishal", "Rangpur", "Mymensingh", "Cox's Bazar"};
        for (String k : keys) {
            for (Place p : districts) {
                if (p.nameEn.equalsIgnoreCase(k)) {
                    anchors.add(p);
                    break;
                }
            }
        }
        return anchors;
    }
}
