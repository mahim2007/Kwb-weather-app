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

/**
 * Reliable multi-tier GPS / Network / Fused location resolver that works both indoors
 * (Wi-Fi + Cell) and outdoors (GPS satellites) across Xiaomi/MIUI, Samsung, Pixel, etc.
 *
 * Never relies solely on FusedLocationProviderClient.getLastLocation() (which is frequently
 * null on fresh boot or aggressive battery-saving ROMs even when phone Location is ON).
 */
public final class DeviceLocationHelper {

    public static final class ResolvedLocation {
        public final String name;
        public final String adminArea;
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

    private static final long ACTIVE_FIX_TIMEOUT_MS = 12_000L;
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

    @SuppressLint("MissingPermission")
    public static void fetchCurrentLocation(@NonNull Context context,
                                            boolean isBn,
                                            @NonNull Callback callback) {
        Context appCtx = context.getApplicationContext();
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
        final CancellationTokenSource cts = new CancellationTokenSource();
        final FusedLocationProviderClient fused = LocationServices.getFusedLocationProviderClient(appCtx);
        final LocationManager lm = (LocationManager) appCtx.getSystemService(Context.LOCATION_SERVICE);

        final LocationCallback[] fusedCallbackHolder = new LocationCallback[1];
        final LocationListener[] lmListenerHolder = new LocationListener[1];

        Runnable cleanup = () -> {
            try { cts.cancel(); } catch (Exception ignored) {}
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
                Location fallback = getBestLastKnownLocation(lm);
                if (fallback != null) {
                    reverseGeocodeAndDeliver(appCtx, fallback, callback);
                } else {
                    MAIN_HANDLER.post(() -> callback.onError(
                            isBn ? "এই মুহূর্তে লোকেশন পাওয়া যায়নি। খোলা জায়গায় গিয়ে আবার চেষ্টা করুন।"
                                    : "Could not lock onto your location right now. Please try again.",
                            false));
                }
            }
        };

        // Timeout guard: if active fix takes too long, use any last-known fix or report cleanly
        MAIN_HANDLER.postDelayed(deliverError, ACTIVE_FIX_TIMEOUT_MS);

        java.util.function.Consumer<Location> onFixReceived = loc -> {
            if (loc == null) return;
            if (settled.compareAndSet(false, true)) {
                MAIN_HANDLER.removeCallbacks(deliverError);
                cleanup.run();
                reverseGeocodeAndDeliver(appCtx, loc, callback);
            }
        };

        // 1. Check if a very fresh (< 2 min) Fused last location already exists for instant lock
        try {
            fused.getLastLocation().addOnSuccessListener(last -> {
                if (last != null) {
                    long ageMs = System.currentTimeMillis() - last.getTime();
                    if (ageMs >= 0 && ageMs < 120_000L && last.getAccuracy() <= 250f) {
                        onFixReceived.accept(last);
                    }
                }
            });
        } catch (Exception ignored) {}

        // 2. Active single-shot Fused CurrentLocation (Balanced Power works rapidly indoors & outdoors)
        boolean hasFine = ContextCompat.checkSelfPermission(appCtx, Manifest.permission.ACCESS_FINE_LOCATION)
                == PackageManager.PERMISSION_GRANTED;
        int primaryPriority = hasFine
                ? Priority.PRIORITY_BALANCED_POWER_ACCURACY
                : Priority.PRIORITY_LOW_POWER;

        try {
            CurrentLocationRequest req = new CurrentLocationRequest.Builder()
                    .setPriority(primaryPriority)
                    .setGranularity(Granularity.GRANULARITY_PERMISSION_LEVEL)
                    .setMaxUpdateAgeMillis(60_000L)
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

        // 3. Parallel native Android LocationManager fallback (NETWORK + GPS) in case Google Play Services
        // Fused provider is throttled or slow on MIUI/HyperOS devices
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
                if (lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                    lm.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 500L, 0f, listener, Looper.getMainLooper());
                }
            } catch (Exception ignored) {}

            try {
                if (hasFine && lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                    lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 500L, 0f, listener, Looper.getMainLooper());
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
            String name = "";
            String admin = "";
            String country = "Bangladesh";
            try {
                Geocoder geocoder = new Geocoder(appCtx, Locale.ENGLISH);
                List<Address> list = geocoder.getFromLocation(lat, lon, 1);
                if (list != null && !list.isEmpty()) {
                    Address a = list.get(0);
                    if (a.getLocality() != null && !a.getLocality().trim().isEmpty()) {
                        name = BangladeshDistrictNormalizer.stripLocationSuffix(a.getLocality().trim());
                    } else if (a.getSubAdminArea() != null && !a.getSubAdminArea().trim().isEmpty()) {
                        name = BangladeshDistrictNormalizer.stripLocationSuffix(a.getSubAdminArea().trim());
                    } else if (a.getSubLocality() != null && !a.getSubLocality().trim().isEmpty()) {
                        name = BangladeshDistrictNormalizer.stripLocationSuffix(a.getSubLocality().trim());
                    }
                    if (a.getAdminArea() != null) {
                        String rawAdmin = a.getAdminArea().trim();
                        String cleanDiv = BangladeshDistrictNormalizer.cleanDivisionName(rawAdmin);
                        admin = !cleanDiv.isEmpty() ? cleanDiv : rawAdmin;
                    }
                    if (a.getCountryName() != null && !a.getCountryName().trim().isEmpty()) {
                        country = a.getCountryName().trim();
                    }
                }
            } catch (Exception ignored) {}

            // Offline / Geocoder fallback: match nearest place in Bangladesh directory if within ~55 km
            if (name.isEmpty()) {
                BangladeshDirectory.Place nearest = findNearestBangladeshPlace(lat, lon);
                if (nearest != null) {
                    name = nearest.nameEn;
                    admin = nearest.divisionEn + " Division";
                    country = "Bangladesh";
                } else {
                    name = String.format(Locale.US, "%.2f°, %.2f°", lat, lon);
                }
            }

            ResolvedLocation resolved = new ResolvedLocation(name, admin, country, lat, lon);
            MAIN_HANDLER.post(() -> callback.onLocationResolved(resolved));
        });
    }

    @Nullable
    private static BangladeshDirectory.Place findNearestBangladeshPlace(double lat, double lon) {
        BangladeshDirectory.Place best = null;
        double bestDistSq = Double.MAX_VALUE;
        for (BangladeshDirectory.Place p : BangladeshDirectory.getAllBangladeshPlaces()) {
            double dLat = p.lat - lat;
            double dLon = p.lon - lon;
            double distSq = dLat * dLat + dLon * dLon;
            if (distSq < bestDistSq) {
                bestDistSq = distSq;
                best = p;
            }
        }
        // ~0.5 deg ≈ 55 km threshold
        return bestDistSq <= 0.25 ? best : null;
    }
}
