package com.example.util;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.Context;
import android.content.pm.PackageManager;
import android.location.Address;
import android.location.Geocoder;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import com.example.data.location.BangladeshAdminDataStore;
import com.example.data.location.ReverseGeocodingClient;
import com.example.data.model.BangladeshDirectory;
import com.google.android.gms.location.CurrentLocationRequest;
import com.google.android.gms.location.FusedLocationProviderClient;
import com.google.android.gms.location.Granularity;
import com.google.android.gms.location.LocationCallback;
import com.google.android.gms.location.LocationRequest;
import com.google.android.gms.location.LocationResult;
import com.google.android.gms.location.LocationServices;
import com.google.android.gms.location.Priority;
import com.google.android.gms.tasks.CancellationTokenSource;

import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * High-accuracy GPS + live polygon-aware reverse geocoder for nationwide Bangladesh precision.
 *
 * Improvements over naive centroid/cache approaches:
 * - Tightened GPS freshness (rejects stale >15s or >50m cached fixes; requests PRIORITY_HIGH_ACCURACY
 *   when fine location is granted; guards against coarse cell-tower jumps near district borders).
 * - Live Geocoding First: extracts District strictly from Android Geocoder's subAdminArea
 *   (filtering out Division names from adminArea) and falls back to live polygon HTTP reverse
 *   geocoding (OSM Nominatim + BigDataCloud) whenever online.
 * - Dynamic Offline Fallback: uses the self-updating BangladeshAdminDataStore ONLY when offline
 *   or when all live geocoders fail.
 * - Movement-aware refresh helper ({@link #fetchLocationIfMoved}) so users traveling across
 *   upazila/district borders automatically receive updated locations.
 */
public final class DeviceLocationHelper {

    public static final class ResolvedLocation {
        public final String name;      // Area/Upazila name (or District if Area == District)
        public final String adminArea; // Authoritative District name (NEVER Division for Bangladesh)
        public final String country;
        public final double latitude;
        public final double longitude;

        public ResolvedLocation(String name, String adminArea, String country, double latitude, double longitude) {
            this.name = name;
            this.adminArea = adminArea;
            this.country = country;
            this.latitude = latitude;
            this.longitude = longitude;
        }
    }

    public interface Callback {
        void onLocationResolved(@NonNull ResolvedLocation location);
        void onError(@NonNull String message, boolean locationServicesDisabled);
    }

    public interface MovementCallback {
        void onMovedAndResolved(@NonNull ResolvedLocation newLocation, float distanceMovedMeters);
        void onUnchangedOrSkipped();
    }

    private static final long ACTIVE_FIX_TIMEOUT_MS = 12_000L;
    private static final long CACHED_FIX_MAX_AGE_MS = 15_000L;
    private static final float CACHED_FIX_MAX_ACCURACY_M = 50f;
    private static final float COARSE_JUMP_GUARD_M = 350f;
    private static final long COARSE_FIX_DEFER_MS = 3_000L;
    private static final ExecutorService GEO_EXECUTOR = Executors.newSingleThreadExecutor();
    private static final Handler MAIN_HANDLER = new Handler(Looper.getMainLooper());

    private DeviceLocationHelper() {}

    public static boolean hasLocationPermission(@NonNull Context context) {
        return ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION)
                == PackageManager.PERMISSION_GRANTED
                || ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION)
                == PackageManager.PERMISSION_GRANTED;
    }

    public static boolean isLocationEnabled(@NonNull Context context) {
        LocationManager lm = (LocationManager) context.getSystemService(Context.LOCATION_SERVICE);
        if (lm == null) return false;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            return lm.isLocationEnabled();
        }
        try {
            return lm.isProviderEnabled(LocationManager.GPS_PROVIDER)
                    || lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER);
        } catch (Exception e) {
            return true;
        }
    }

    public static float distanceMeters(double lat1, double lon1, double lat2, double lon2) {
        float[] results = new float[1];
        Location.distanceBetween(lat1, lon1, lat2, lon2, results);
        return results[0];
    }

    /**
     * Silently checks the user's fresh GPS coordinates and ONLY runs reverse geocoding & delivers
     * a callback if the user has moved at least {@code minDistanceMeters} (e.g., 800m) from
     * {@code currentLat}/{@code currentLon}. Prevents stale locations when traveling across borders.
     */
    @SuppressLint("MissingPermission")
    public static void fetchLocationIfMoved(@NonNull Context context,
                                            boolean isBn,
                                            double currentLat,
                                            double currentLon,
                                            float minDistanceMeters,
                                            @NonNull MovementCallback callback) {
        Context appCtx = context.getApplicationContext();
        if (!hasLocationPermission(appCtx) || !isLocationEnabled(appCtx)) {
            MAIN_HANDLER.post(callback::onUnchangedOrSkipped);
            return;
        }

        boolean hasFine = ContextCompat.checkSelfPermission(appCtx, Manifest.permission.ACCESS_FINE_LOCATION)
                == PackageManager.PERMISSION_GRANTED;
        FusedLocationProviderClient fused = LocationServices.getFusedLocationProviderClient(appCtx);
        CancellationTokenSource cts = new CancellationTokenSource();

        CurrentLocationRequest req = new CurrentLocationRequest.Builder()
                .setPriority(hasFine ? Priority.PRIORITY_HIGH_ACCURACY : Priority.PRIORITY_BALANCED_POWER_ACCURACY)
                .setGranularity(Granularity.GRANULARITY_PERMISSION_LEVEL)
                .setMaxUpdateAgeMillis(10_000L)
                .setDurationMillis(7_000L)
                .build();

        try {
            fused.getCurrentLocation(req, cts.getToken())
                    .addOnSuccessListener(loc -> {
                        if (loc == null) {
                            callback.onUnchangedOrSkipped();
                            return;
                        }
                        // Ignore ultra-coarse cell-tower fixes (> 600m) for movement triggers to prevent border jitter
                        if (hasFine && loc.hasAccuracy() && loc.getAccuracy() > 600f) {
                            callback.onUnchangedOrSkipped();
                            return;
                        }
                        float moved = distanceMeters(currentLat, currentLon, loc.getLatitude(), loc.getLongitude());
                        if (moved < minDistanceMeters) {
                            callback.onUnchangedOrSkipped();
                            return;
                        }
                        reverseGeocodeAndDeliver(appCtx, loc, new Callback() {
                            @Override
                            public void onLocationResolved(@NonNull ResolvedLocation location) {
                                callback.onMovedAndResolved(location, moved);
                            }

                            @Override
                            public void onError(@NonNull String message, boolean locationServicesDisabled) {
                                callback.onUnchangedOrSkipped();
                            }
                        });
                    })
                    .addOnFailureListener(err -> callback.onUnchangedOrSkipped());
        } catch (Exception e) {
            callback.onUnchangedOrSkipped();
        }
    }

    @SuppressLint("MissingPermission")
    public static void fetchCurrentLocation(@NonNull Context context,
                                            boolean isBn,
                                            @NonNull Callback callback) {
        Context appCtx = context.getApplicationContext();
        BangladeshAdminDataStore.initialize(appCtx);

        if (!hasLocationPermission(appCtx)) {
            MAIN_HANDLER.post(() -> callback.onError(
                    isBn ? "লোকেশন অনুমতি পাওয়া যায়নি।" : "Location permission not granted.", false));
            return;
        }

        if (!isLocationEnabled(appCtx)) {
            MAIN_HANDLER.post(() -> callback.onError(
                    isBn ? "ফোনের লোকেশন (GPS) বন্ধ আছে। অনুগ্রহ করে লোকেশন চালু করুন।"
                            : "Device Location (GPS) is turned off. Please enable Location services.",
                    true));
            return;
        }

        final AtomicBoolean settled = new AtomicBoolean(false);
        final AtomicReference<Location> deferredCoarseFix = new AtomicReference<>(null);
        final CancellationTokenSource cts = new CancellationTokenSource();
        final FusedLocationProviderClient fused = LocationServices.getFusedLocationProviderClient(appCtx);
        final LocationManager lm = (LocationManager) appCtx.getSystemService(Context.LOCATION_SERVICE);

        final LocationCallback[] fusedCallbackHolder = new LocationCallback[1];
        final LocationListener[] lmListenerHolder = new LocationListener[1];
        final Runnable[] coarsePromoteHolder = new Runnable[1];

        final boolean hasFine = ContextCompat.checkSelfPermission(appCtx, Manifest.permission.ACCESS_FINE_LOCATION)
                == PackageManager.PERMISSION_GRANTED;

        Runnable cleanup = () -> {
            try { cts.cancel(); } catch (Exception ignored) {}
            if (coarsePromoteHolder[0] != null) {
                MAIN_HANDLER.removeCallbacks(coarsePromoteHolder[0]);
            }
            if (fusedCallbackHolder[0] != null) {
                try { fused.removeLocationUpdates(fusedCallbackHolder[0]); } catch (Exception ignored) {}
            }
            if (lm != null && lmListenerHolder[0] != null) {
                try { lm.removeUpdates(lmListenerHolder[0]); } catch (Exception ignored) {}
            }
        };

        Runnable deliverError = () -> {
            if (settled.compareAndSet(false, true)) {
                cleanup.run();
                Location bestFallback = deferredCoarseFix.get();
                if (bestFallback == null) {
                    bestFallback = getBestLastKnownLocation(lm);
                }
                if (bestFallback != null) {
                    reverseGeocodeAndDeliver(appCtx, bestFallback, callback);
                } else {
                    MAIN_HANDLER.post(() -> callback.onError(
                            isBn ? "এই মুহূর্তে লোকেশন পাওয়া যায়নি। খোলা জায়গায় গিয়ে আবার চেষ্টা করুন।"
                                    : "Could not lock onto your location right now. Please try again.",
                            false));
                }
            }
        };

        MAIN_HANDLER.postDelayed(deliverError, ACTIVE_FIX_TIMEOUT_MS);

        java.util.function.Consumer<Location> onFixReceived = loc -> {
            if (loc == null || settled.get()) return;

            // Near district borders or while moving by train, an instant coarse cell-tower fix
            // (>350m accuracy) can point to a neighboring district. Hold it briefly for 3s to give
            // GPS/high-accuracy Fused a chance to lock onto the exact side of the border.
            boolean isCoarseNetworkFix = hasFine
                    && loc.hasAccuracy()
                    && loc.getAccuracy() > COARSE_JUMP_GUARD_M
                    && !LocationManager.GPS_PROVIDER.equals(loc.getProvider());

            if (isCoarseNetworkFix) {
                Location prev = deferredCoarseFix.get();
                if (prev == null || loc.getAccuracy() < prev.getAccuracy()) {
                    deferredCoarseFix.set(loc);
                }
                if (coarsePromoteHolder[0] == null) {
                    coarsePromoteHolder[0] = () -> {
                        Location fallback = deferredCoarseFix.get();
                        if (fallback != null && settled.compareAndSet(false, true)) {
                            MAIN_HANDLER.removeCallbacks(deliverError);
                            cleanup.run();
                            reverseGeocodeAndDeliver(appCtx, fallback, callback);
                        }
                    };
                    MAIN_HANDLER.postDelayed(coarsePromoteHolder[0], COARSE_FIX_DEFER_MS);
                }
                return;
            }

            if (settled.compareAndSet(false, true)) {
                MAIN_HANDLER.removeCallbacks(deliverError);
                cleanup.run();
                reverseGeocodeAndDeliver(appCtx, loc, callback);
            }
        };

        // 1. Only accept a super-fresh (< 15s) AND sharp (<= 50m) cached fix for instant lock
        try {
            fused.getLastLocation().addOnSuccessListener(last -> {
                if (last != null) {
                    long ageMs = System.currentTimeMillis() - last.getTime();
                    if (ageMs >= 0 && ageMs < CACHED_FIX_MAX_AGE_MS
                            && last.hasAccuracy() && last.getAccuracy() <= CACHED_FIX_MAX_ACCURACY_M) {
                        onFixReceived.accept(last);
                    }
                }
            });
        } catch (Exception ignored) {}

        // 2. Active single-shot Fused CurrentLocation with HIGH_ACCURACY when fine permission granted
        int primaryPriority = hasFine
                ? Priority.PRIORITY_HIGH_ACCURACY
                : Priority.PRIORITY_BALANCED_POWER_ACCURACY;

        try {
            CurrentLocationRequest req = new CurrentLocationRequest.Builder()
                    .setPriority(primaryPriority)
                    .setGranularity(Granularity.GRANULARITY_PERMISSION_LEVEL)
                    .setMaxUpdateAgeMillis(10_000L)
                    .setDurationMillis(8_000L)
                    .build();

            fused.getCurrentLocation(req, cts.getToken())
                    .addOnSuccessListener(loc -> {
                        if (loc != null) {
                            onFixReceived.accept(loc);
                        } else if (!settled.get()) {
                            requestActiveFusedUpdate(fused, hasFine, fusedCallbackHolder, onFixReceived);
                        }
                    })
                    .addOnFailureListener(err -> {
                        if (!settled.get()) {
                            requestActiveFusedUpdate(fused, hasFine, fusedCallbackHolder, onFixReceived);
                        }
                    });
        } catch (Exception e) {
            requestActiveFusedUpdate(fused, hasFine, fusedCallbackHolder, onFixReceived);
        }

        // 3. Parallel native Android LocationManager (GPS + NETWORK) for MIUI/HyperOS reliability
        if (lm != null) {
            LocationListener listener = new LocationListener() {
                @Override
                public void onLocationChanged(@NonNull Location location) {
                    onFixReceived.accept(location);
                }

                @Override public void onStatusChanged(String provider, int status, Bundle extras) {}
                @Override public void onProviderEnabled(@NonNull String provider) {}
                @Override public void onProviderDisabled(@NonNull String provider) {}
            };
            lmListenerHolder[0] = listener;

            try {
                if (hasFine && lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                    lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 500L, 0f, listener, Looper.getMainLooper());
                }
            } catch (Exception ignored) {}

            try {
                if (lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                    lm.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 500L, 0f, listener, Looper.getMainLooper());
                }
            } catch (Exception ignored) {}
        }
    }

    @SuppressLint("MissingPermission")
    private static void requestActiveFusedUpdate(FusedLocationProviderClient fused,
                                                 boolean hasFine,
                                                 LocationCallback[] holder,
                                                 java.util.function.Consumer<Location> onFix) {
        try {
            LocationRequest req = new LocationRequest.Builder(
                    hasFine ? Priority.PRIORITY_HIGH_ACCURACY : Priority.PRIORITY_BALANCED_POWER_ACCURACY,
                    1000L)
                    .setMinUpdateIntervalMillis(500L)
                    .setMaxUpdates(2)
                    .build();

            LocationCallback cb = new LocationCallback() {
                @Override
                public void onLocationResult(@NonNull LocationResult result) {
                    Location loc = result.getLastLocation();
                    if (loc != null) {
                        onFix.accept(loc);
                    }
                }
            };
            holder[0] = cb;
            fused.requestLocationUpdates(req, cb, Looper.getMainLooper());
        } catch (Exception ignored) {}
    }

    @SuppressLint("MissingPermission")
    @Nullable
    private static Location getBestLastKnownLocation(@Nullable LocationManager lm) {
        if (lm == null) return null;
        Location best = null;
        List<String> providers = lm.getProviders(true);
        if (providers == null) return null;
        for (String p : providers) {
            try {
                Location l = lm.getLastKnownLocation(p);
                if (l == null) continue;
                if (best == null || l.getTime() > best.getTime()) {
                    best = l;
                }
            } catch (Exception ignored) {}
        }
        return best;
    }

    private static void reverseGeocodeAndDeliver(@NonNull Context appCtx,
                                                 @NonNull Location loc,
                                                 @NonNull Callback callback) {
        double lat = loc.getLatitude();
        double lon = loc.getLongitude();

        GEO_EXECUTOR.execute(() -> {
            BangladeshAdminDataStore.initialize(appCtx);
            boolean insideBd = BangladeshDistrictNormalizer.isInsideBangladeshBounds(lat, lon);
            boolean isOnline = NetworkStatusHelper.isOnline(appCtx);

            String area = "";
            String verifiedDistrict = "";
            String nonBdAdmin = "";
            String country = insideBd ? "Bangladesh" : "";

            // --- TIER 1: Android Geocoder (Live Polygon Geocoding via Google Play Services) ---
            // Strictly separate subAdminArea (District) from adminArea (Division in Bangladesh)!
            try {
                Geocoder geocoder = new Geocoder(appCtx, Locale.ENGLISH);
                List<Address> list = geocoder.getFromLocation(lat, lon, 5);
                if (list != null && !list.isEmpty()) {
                    for (Address a : list) {
                        if (a == null) continue;
                        if (country.isEmpty() && a.getCountryName() != null && !a.getCountryName().trim().isEmpty()) {
                            country = a.getCountryName().trim();
                        }
                        boolean addrIsBd = insideBd
                                || "BD".equalsIgnoreCase(a.getCountryCode())
                                || "Bangladesh".equalsIgnoreCase(a.getCountryName());

                        // Authoritative District comes from subAdminArea (NEVER adminArea!)
                        if (addrIsBd && verifiedDistrict.isEmpty() && a.getSubAdminArea() != null) {
                            String sub = a.getSubAdminArea().trim();
                            if (!BangladeshDistrictNormalizer.isExplicitDivisionLabel(sub)) {
                                String matchedDist = BangladeshDistrictNormalizer.matchCanonicalDistrictName(sub);
                                if (!matchedDist.isEmpty()) {
                                    verifiedDistrict = matchedDist;
                                }
                            }
                        } else if (!addrIsBd && nonBdAdmin.isEmpty()) {
                            if (a.getSubAdminArea() != null && !a.getSubAdminArea().trim().isEmpty()) {
                                nonBdAdmin = a.getSubAdminArea().trim();
                            } else if (a.getAdminArea() != null && !a.getAdminArea().trim().isEmpty()) {
                                nonBdAdmin = a.getAdminArea().trim();
                            }
                        }

                        // Extract cleanest Area/Upazila (skip plus codes, postal codes, and Division labels)
                        if (area.isEmpty()) {
                            area = extractCleanAreaFromAddress(a, addrIsBd);
                        }
                    }
                }
            } catch (Exception ignored) {}

            boolean isBd = insideBd || "Bangladesh".equalsIgnoreCase(country);

            // --- TIER 2: Live Polygon Online Reverse Geocoding (OSM Nominatim + BigDataCloud) ---
            // Runs whenever online and Android Geocoder did not yield a polygon-verified District
            // or a clean sub-area. Guarantees exact border containment without centroid distortion.
            boolean needsOnlinePolygon = isOnline && (
                    (isBd && verifiedDistrict.isEmpty())
                            || area.isEmpty()
                            || BangladeshDistrictNormalizer.isGenericOrUnnamedRoad(area)
                            || (isBd && area.equalsIgnoreCase(verifiedDistrict))
            );

            if (needsOnlinePolygon) {
                ReverseGeocodingClient.RemoteGeoResult remote = ReverseGeocodingClient.reverseGeocodeOnline(lat, lon);
                if (remote != null) {
                    if (!remote.country.isEmpty()) {
                        country = remote.country;
                        isBd = insideBd || "Bangladesh".equalsIgnoreCase(country);
                    }
                    if (isBd) {
                        if (!remote.district.isEmpty() && !BangladeshDistrictNormalizer.isExplicitDivisionLabel(remote.district)) {
                            String matchedRemoteDist = BangladeshDistrictNormalizer.matchCanonicalDistrictName(remote.district);
                            if (!matchedRemoteDist.isEmpty()) {
                                verifiedDistrict = matchedRemoteDist;
                            }
                        }
                        if (!remote.area.isEmpty()
                                && !BangladeshDistrictNormalizer.isExplicitDivisionLabel(remote.area)
                                && !BangladeshDistrictNormalizer.isGenericOrUnnamedRoad(remote.area)
                                && (area.isEmpty()
                                || BangladeshDistrictNormalizer.isGenericOrUnnamedRoad(area)
                                || area.equalsIgnoreCase(verifiedDistrict))) {
                            area = remote.area;
                        }
                    } else {
                        if ((area.isEmpty() || BangladeshDistrictNormalizer.isGenericOrUnnamedRoad(area))
                                && !remote.area.isEmpty()
                                && !BangladeshDistrictNormalizer.isGenericOrUnnamedRoad(remote.area)) {
                            area = remote.area;
                        }
                        if (nonBdAdmin.isEmpty() && !remote.district.isEmpty()) nonBdAdmin = remote.district;
                    }
                }
            }

            if (BangladeshDistrictNormalizer.isGenericOrUnnamedRoad(area)) {
                area = "";
            }

            // --- TIER 3: Normalize & Dynamic Offline Fallback (ONLY when live geocoding gave no District) ---
            String finalName;
            String finalAdmin;
            String finalCountry = country.isEmpty() ? (isBd ? "Bangladesh" : "") : country;

            if (isBd) {
                if (!verifiedDistrict.isEmpty()) {
                    // Live polygon-verified District: NEVER fall back to straight-line centroid!
                    BangladeshDistrictNormalizer.NormalizedLocation norm = BangladeshDistrictNormalizer.resolve(
                            area, verifiedDistrict, lat, lon, true, false);
                    finalAdmin = norm.districtEn;
                    finalName = !norm.areaName.isEmpty() ? norm.areaName : norm.districtEn;
                } else {
                    // Offline or both live geocoders unavailable -> dynamic BangladeshAdminDataStore fallback
                    BangladeshDistrictNormalizer.NormalizedLocation norm = BangladeshDistrictNormalizer.resolve(
                            area, "", lat, lon, false, true);
                    if (norm.knownDistrict) {
                        finalAdmin = norm.districtEn;
                        finalName = !norm.areaName.isEmpty() ? norm.areaName : norm.districtEn;
                    } else {
                        finalAdmin = "";
                        finalName = !area.isEmpty() ? area : String.format(Locale.US, "%.2f°, %.2f°", lat, lon);
                    }
                }
                finalCountry = "Bangladesh";
            } else {
                finalName = !area.isEmpty() ? area : String.format(Locale.US, "%.2f°, %.2f°", lat, lon);
                finalAdmin = nonBdAdmin;
            }

            ResolvedLocation resolved = new ResolvedLocation(finalName, finalAdmin, finalCountry, lat, lon);
            MAIN_HANDLER.post(() -> callback.onLocationResolved(resolved));
        });
    }

    @NonNull
    private static String extractCleanAreaFromAddress(@NonNull Address a, boolean isBd) {
        // Strictly prioritize real administrative locality/subLocality (Upazila/Town/Thana) first.
        String[] primaryCandidates = {
                a.getLocality(),
                a.getSubLocality()
        };
        for (String raw : primaryCandidates) {
            String clean = sanitizeAreaCandidate(raw, isBd);
            if (!clean.isEmpty()) return clean;
        }

        // Only consider featureName if it is NOT a road/thoroughfare label or generic road name.
        String feature = a.getFeatureName();
        if (feature != null) {
            String trimmed = feature.trim();
            String thoroughfare = a.getThoroughfare() != null ? a.getThoroughfare().trim() : "";
            String subThoroughfare = a.getSubThoroughfare() != null ? a.getSubThoroughfare().trim() : "";
            boolean isThoroughfareEcho = (!thoroughfare.isEmpty() && trimmed.equalsIgnoreCase(thoroughfare))
                    || (!subThoroughfare.isEmpty() && trimmed.equalsIgnoreCase(subThoroughfare));
            if (!isThoroughfareEcho && !looksLikeRoadName(trimmed)) {
                String clean = sanitizeAreaCandidate(trimmed, isBd);
                if (!clean.isEmpty()) return clean;
            }
        }
        return "";
    }

    @NonNull
    private static String sanitizeAreaCandidate(@Nullable String raw, boolean isBd) {
        if (raw == null) return "";
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) return "";
        if (isPlusCodeOrNumericNoise(trimmed)) return "";
        if (BangladeshDistrictNormalizer.isGenericOrUnnamedRoad(trimmed)) return "";
        if (isBd && BangladeshDistrictNormalizer.isExplicitDivisionLabel(trimmed)) return "";
        String stripped = BangladeshDistrictNormalizer.stripLocationSuffix(trimmed);
        if (stripped.isEmpty()
                || isPlusCodeOrNumericNoise(stripped)
                || BangladeshDistrictNormalizer.isGenericOrUnnamedRoad(stripped)) {
            return "";
        }
        if (isBd && BangladeshDistrictNormalizer.isExplicitDivisionLabel(stripped)) return "";
        return stripped;
    }

    private static boolean looksLikeRoadName(@NonNull String s) {
        String lower = s.toLowerCase(Locale.ROOT);
        return lower.contains(" road") || lower.endsWith(" rd")
                || lower.contains(" rasta") || lower.contains(" highway")
                || lower.contains(" street") || lower.contains(" lane")
                || lower.contains(" avenue") || lower.contains(" bypass")
                || lower.contains(" expressway") || lower.contains(" sorok")
                || lower.contains(" sarak")
                || lower.contains("রাস্তা") || lower.contains("সড়ক")
                || lower.contains("সড়ক") || lower.contains("মহাসড়ক")
                || lower.contains("মহাসড়ক");
    }

    private static boolean isPlusCodeOrNumericNoise(@NonNull String s) {
        if (BangladeshDistrictNormalizer.isGenericOrUnnamedRoad(s)) return true;
        if (s.contains("+")) return true;
        boolean allDigitsAndPunct = true;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (Character.isLetter(c)) {
                allDigitsAndPunct = false;
                break;
            }
        }
        return allDigitsAndPunct;
    }
}
