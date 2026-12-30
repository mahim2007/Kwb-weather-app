package com.example.data.location;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.example.util.BangladeshDistrictNormalizer;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Locale;
import java.util.concurrent.TimeUnit;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/**
 * Polygon-accurate online reverse geocoding client for nationwide Bangladesh precision
 * (especially near district borders and while moving by train/bus).
 *
 * Primary HTTP source: OpenStreetMap Nominatim (polygon containment: state_district, county, town/suburb).
 * Secondary HTTP fallback: BigDataCloud client reverse geocoder (adminLevel 5 = District, 6 = Upazila).
 *
 * Strictly extracts District separately from Division so Division names NEVER leak into the District slot.
 */
public final class ReverseGeocodingClient {

    public static final class RemoteGeoResult {
        @NonNull public final String area;
        @NonNull public final String district;
        @NonNull public final String division;
        @NonNull public final String country;

        public RemoteGeoResult(@NonNull String area,
                               @NonNull String district,
                               @NonNull String division,
                               @NonNull String country) {
            this.area = area;
            this.district = district;
            this.division = division;
            this.country = country;
        }
    }

    private static final OkHttpClient CLIENT = new OkHttpClient.Builder()
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .build();

    private static final String USER_AGENT = "KaktaruaWeatherBird/1.0 (https://kaktarua.org)";

    private ReverseGeocodingClient() {}

    @Nullable
    public static RemoteGeoResult reverseGeocodeOnline(double lat, double lon) {
        RemoteGeoResult nominatim = queryNominatim(lat, lon);
        if (nominatim != null && (!nominatim.district.isEmpty() || !nominatim.area.isEmpty())) {
            return nominatim;
        }
        return queryBigDataCloud(lat, lon);
    }

    @Nullable
    private static RemoteGeoResult queryNominatim(double lat, double lon) {
        String url = String.format(Locale.US,
                "https://nominatim.openstreetmap.org/reverse?format=jsonv2&lat=%.6f&lon=%.6f&zoom=14&addressdetails=1&accept-language=en",
                lat, lon);
        Request req = new Request.Builder()
                .url(url)
                .header("User-Agent", USER_AGENT)
                .header("Accept", "application/json")
                .build();
        try (Response resp = CLIENT.newCall(req).execute()) {
            if (!resp.isSuccessful() || resp.body() == null) return null;
            String body = resp.body().string();
            JSONObject root = new JSONObject(body);
            JSONObject addr = root.optJSONObject("address");
            if (addr == null) return null;

            String country = addr.optString("country", "").trim();
            String countryCode = addr.optString("country_code", "").trim().toLowerCase(Locale.ROOT);
            boolean isBd = "bd".equals(countryCode) || "bangladesh".equalsIgnoreCase(country);

            String rawState = addr.optString("state", "").trim();
            String division = isBd ? BangladeshDistrictNormalizer.cleanDivisionName(rawState) : rawState;

            // OSM Bangladesh administrative hierarchy:
            // state = Division, state_district = District (Zila), county = Upazila/Thana, town/city/suburb/village = local area
            String district = "";
            String[] districtCandidates = {
                    addr.optString("state_district", ""),
                    addr.optString("district", ""),
                    addr.optString("county", ""),
                    addr.optString("city", "")
            };
            if (isBd) {
                for (String cand : districtCandidates) {
                    if (cand == null || cand.trim().isEmpty()) continue;
                    // Reject explicit Division strings ("Rangpur Division", etc.)
                    if (BangladeshDistrictNormalizer.isExplicitDivisionLabel(cand)) continue;
                    String canonical = BangladeshDistrictNormalizer.matchCanonicalDistrictName(cand);
                    if (!canonical.isEmpty()) {
                        district = canonical;
                        break;
                    }
                }
            } else {
                district = firstNonEmpty(
                        addr.optString("state_district", ""),
                        addr.optString("county", ""),
                        rawState
                );
            }

            // Pick the cleanest Upazila / Municipality / Town / Suburb / Village label for Area
            String[] areaCandidates = {
                    addr.optString("municipality", ""),
                    addr.optString("town", ""),
                    addr.optString("county", ""),
                    addr.optString("city_district", ""),
                    addr.optString("suburb", ""),
                    addr.optString("city", ""),
                    addr.optString("village", ""),
                    addr.optString("hamlet", ""),
                    addr.optString("neighbourhood", "")
            };

            String area = "";
            for (String cand : areaCandidates) {
                if (cand == null || cand.trim().isEmpty()) continue;
                if (BangladeshDistrictNormalizer.isGenericOrUnnamedRoad(cand)) continue;
                if (isBd && BangladeshDistrictNormalizer.isExplicitDivisionLabel(cand)) continue;
                String stripped = BangladeshDistrictNormalizer.stripLocationSuffix(cand);
                if (stripped.isEmpty() || BangladeshDistrictNormalizer.isGenericOrUnnamedRoad(stripped)) continue;
                // Prefer a distinct sub-area over repeating the district name when available
                if (!district.isEmpty() && stripped.equalsIgnoreCase(district)) {
                    if (area.isEmpty()) area = stripped;
                    continue;
                }
                area = stripped;
                break;
            }
            if (area.isEmpty()) {
                String fallbackName = BangladeshDistrictNormalizer.stripLocationSuffix(root.optString("name", ""));
                if (BangladeshDistrictNormalizer.isGenericOrUnnamedRoad(fallbackName)) {
                    fallbackName = "";
                }
                area = !district.isEmpty() ? district : fallbackName;
            }

            return new RemoteGeoResult(
                    area,
                    district,
                    division,
                    country.isEmpty() ? (isBd ? "Bangladesh" : "") : country
            );
        } catch (Exception ignored) {
            return null;
        }
    }

    @Nullable
    private static RemoteGeoResult queryBigDataCloud(double lat, double lon) {
        String url = String.format(Locale.US,
                "https://api.bigdatacloud.net/data/reverse-geocode-client?latitude=%.6f&longitude=%.6f&localityLanguage=en",
                lat, lon);
        Request req = new Request.Builder()
                .url(url)
                .header("User-Agent", USER_AGENT)
                .header("Accept", "application/json")
                .build();
        try (Response resp = CLIENT.newCall(req).execute()) {
            if (!resp.isSuccessful() || resp.body() == null) return null;
            String body = resp.body().string();
            JSONObject root = new JSONObject(body);

            String country = root.optString("countryName", "").trim();
            String countryCode = root.optString("countryCode", "").trim().toLowerCase(Locale.ROOT);
            boolean isBd = "bd".equals(countryCode) || "bangladesh".equalsIgnoreCase(country);

            String division = "";
            String district = "";
            String upazila = "";

            JSONObject locInfo = root.optJSONObject("localityInfo");
            JSONArray admins = locInfo != null ? locInfo.optJSONArray("administrative") : null;
            if (admins != null) {
                for (int i = 0; i < admins.length(); i++) {
                    JSONObject item = admins.optJSONObject(i);
                    if (item == null) continue;
                    int level = item.optInt("adminLevel", -1);
                    String name = item.optString("name", "").trim();
                    if (name.isEmpty()) continue;

                    if (isBd) {
                        if (level == 4 || BangladeshDistrictNormalizer.isExplicitDivisionLabel(name)) {
                            division = BangladeshDistrictNormalizer.cleanDivisionName(name);
                        } else if (level == 5) {
                            String canonical = BangladeshDistrictNormalizer.matchCanonicalDistrictName(name);
                            district = !canonical.isEmpty() ? canonical : BangladeshDistrictNormalizer.stripLocationSuffix(name);
                        } else if (level == 6 || level == 7) {
                            if (upazila.isEmpty() && !BangladeshDistrictNormalizer.isExplicitDivisionLabel(name)) {
                                upazila = BangladeshDistrictNormalizer.stripLocationSuffix(name);
                            }
                        }
                    } else {
                        if (level == 4) division = name;
                        else if (level == 6 && district.isEmpty()) district = name;
                    }
                }
            }

            if (isBd && district.isEmpty()) {
                // Scan administrative levels without explicit adminLevel=5 tag for any canonical district
                if (admins != null) {
                    for (int i = 0; i < admins.length(); i++) {
                        JSONObject item = admins.optJSONObject(i);
                        if (item == null) continue;
                        int level = item.optInt("adminLevel", -1);
                        String name = item.optString("name", "").trim();
                        if (level == 4 || BangladeshDistrictNormalizer.isExplicitDivisionLabel(name)) continue;
                        String canonical = BangladeshDistrictNormalizer.matchCanonicalDistrictName(name);
                        if (!canonical.isEmpty()) {
                            district = canonical;
                            break;
                        }
                    }
                }
            }

            String locality = BangladeshDistrictNormalizer.stripLocationSuffix(root.optString("locality", ""));
            String city = BangladeshDistrictNormalizer.stripLocationSuffix(root.optString("city", ""));
            String area = "";
            if (!upazila.isEmpty()
                    && !BangladeshDistrictNormalizer.isExplicitDivisionLabel(upazila)
                    && !BangladeshDistrictNormalizer.isGenericOrUnnamedRoad(upazila)) {
                area = upazila;
            } else if (!locality.isEmpty()
                    && !BangladeshDistrictNormalizer.isExplicitDivisionLabel(locality)
                    && !BangladeshDistrictNormalizer.isGenericOrUnnamedRoad(locality)) {
                area = locality;
            } else if (!city.isEmpty()
                    && !BangladeshDistrictNormalizer.isExplicitDivisionLabel(city)
                    && !BangladeshDistrictNormalizer.isGenericOrUnnamedRoad(city)) {
                area = city;
            } else {
                area = district;
            }

            if (area.isEmpty() && district.isEmpty()) return null;
            return new RemoteGeoResult(
                    area,
                    district,
                    division,
                    country.isEmpty() ? (isBd ? "Bangladesh" : "") : country
            );
        } catch (Exception ignored) {
            return null;
        }
    }

    @NonNull
    private static String firstNonEmpty(String... values) {
        for (String v : values) {
            if (v != null && !v.trim().isEmpty()) return v.trim();
        }
        return "";
    }
}
