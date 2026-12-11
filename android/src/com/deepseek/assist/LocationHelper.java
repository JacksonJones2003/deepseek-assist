package com.deepseek.assist;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.location.Address;
import android.location.Geocoder;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Bundle;
import android.os.Build;
import android.os.Looper;
import android.util.Log;

import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** One-shot device location plus a coarse place name (no Play Services needed). */
public final class LocationHelper {
    public static final class Fix {
        public double lat;
        public double lon;
        public String place;

        public String describe() {
            String base = String.format(Locale.US, "%.4f, %.4f", lat, lon);
            return place == null ? base : base + " (" + place + ")";
        }

        public String label() {
            return place == null ? String.format(Locale.US, "%.3f, %.3f", lat, lon) : place;
        }
    }

    public static boolean hasPermission(Context c) {
        return c.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
                || c.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    /**
     * Location callbacks are delivered on this thread, never the main one: get() blocks while it
     * waits, and when it was called from the main thread the callbacks could never run, so every
     * lookup timed out (~22 s) and came back empty.
     */
    private static final android.os.HandlerThread THREAD = new android.os.HandlerThread("location");
    private static final android.os.Handler HANDLER;

    static {
        THREAD.start();
        HANDLER = new android.os.Handler(THREAD.getLooper());
    }

    public static Fix get(Context c) {
        if (!hasPermission(c)) return cached(c);
        LocationManager lm = (LocationManager) c.getSystemService(Context.LOCATION_SERVICE);
        if (lm == null) return cached(c);

        Location best = null;
        String[] providers = Build.VERSION.SDK_INT >= 31
                ? new String[]{LocationManager.FUSED_PROVIDER, LocationManager.GPS_PROVIDER,
                        LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER}
                : new String[]{LocationManager.GPS_PROVIDER,
                        LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER};
        for (String provider : providers) {
            try {
                Location l = lm.getLastKnownLocation(provider);
                if (l != null && (best == null || l.getTime() > best.getTime())) best = l;
            } catch (Throwable ignored) {
            }
        }
        if (best == null || System.currentTimeMillis() - best.getTime() > 30 * 60 * 1000L) {
            Location fresh = current(c, lm);
            if (fresh != null) best = fresh;
        }
        Log.i("LocationHelper", "fix=" + (best == null ? "null" : best.getProvider()
                + " age=" + ((System.currentTimeMillis() - best.getTime()) / 60000) + "min"));
        if (best == null) return cached(c);

        Fix fix = new Fix();
        fix.lat = best.getLatitude();
        fix.lon = best.getLongitude();
        fix.place = reverse(c, fix.lat, fix.lon);
        if (fix.place == null) {
            Fix old = cached(c);
            // Same area as last time (within ~5 km): reuse its name if geocoding failed now.
            if (old != null && Math.abs(old.lat - fix.lat) < 0.05 && Math.abs(old.lon - fix.lon) < 0.05) {
                fix.place = old.place;
            }
        }
        remember(c, fix);
        return fix;
    }

    /** Last good fix, kept so weather still works when no fresh location can be had. */
    private static Fix cached(Context c) {
        android.content.SharedPreferences sp =
                c.getSharedPreferences("location", Context.MODE_PRIVATE);
        if (!sp.contains("lat")) return null;
        Fix fix = new Fix();
        fix.lat = Double.longBitsToDouble(sp.getLong("lat", 0));
        fix.lon = Double.longBitsToDouble(sp.getLong("lon", 0));
        fix.place = sp.getString("place", null);
        Log.i("LocationHelper", "using last saved location");
        return fix;
    }

    private static void remember(Context c, Fix fix) {
        c.getSharedPreferences("location", Context.MODE_PRIVATE).edit()
                .putLong("lat", Double.doubleToLongBits(fix.lat))
                .putLong("lon", Double.doubleToLongBits(fix.lon))
                .putString("place", fix.place)
                .apply();
    }

    private static Location current(Context c, LocationManager lm) {
        if (Build.VERSION.SDK_INT >= 30) {
            String[] providers = Build.VERSION.SDK_INT >= 31
                    ? new String[]{LocationManager.FUSED_PROVIDER, LocationManager.NETWORK_PROVIDER,
                            LocationManager.GPS_PROVIDER}
                    : new String[]{LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER};
            for (String provider : providers) {
                try {
                    if (!lm.isProviderEnabled(provider)) continue;
                    final CountDownLatch latch = new CountDownLatch(1);
                    final Location[] out = new Location[1];
                    lm.getCurrentLocation(provider, null, HANDLER::post, location -> {
                        out[0] = location;
                        latch.countDown();
                    });
                    latch.await(8, TimeUnit.SECONDS);
                    if (out[0] != null) return out[0];
                } catch (Throwable ignored) {
                }
            }
        }
        return requestOnce(lm);
    }

    private static Location requestOnce(LocationManager lm) {
        String provider = null;
        try {
            if (lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                provider = LocationManager.NETWORK_PROVIDER;
            } else if (lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                provider = LocationManager.GPS_PROVIDER;
            }
        } catch (Throwable ignored) {
        }
        if (provider == null) return null;

        final CountDownLatch latch = new CountDownLatch(1);
        final Location[] out = new Location[1];
        LocationListener listener = new LocationListener() {
            @Override
            public void onLocationChanged(Location location) {
                out[0] = location;
                latch.countDown();
            }

            @Override
            public void onStatusChanged(String provider, int status, Bundle extras) {
            }

            @Override
            public void onProviderEnabled(String provider) {
            }

            @Override
            public void onProviderDisabled(String provider) {
            }
        };
        try {
            lm.requestSingleUpdate(provider, listener, THREAD.getLooper());
            latch.await(6, TimeUnit.SECONDS);
        } catch (Throwable ignored) {
        } finally {
            try {
                lm.removeUpdates(listener);
            } catch (Throwable ignored) {
            }
        }
        return out[0];
    }

    private static String reverse(Context c, double lat, double lon) {
        try {
            if (!Geocoder.isPresent()) return null;
            List<Address> list = new Geocoder(c, Locale.getDefault()).getFromLocation(lat, lon, 1);
            if (list == null || list.isEmpty()) return null;
            Address a = list.get(0);
            StringBuilder sb = new StringBuilder();
            if (a.getLocality() != null) {
                sb.append(a.getLocality());
            } else if (a.getSubAdminArea() != null) {
                sb.append(a.getSubAdminArea());
            }
            if (a.getAdminArea() != null) {
                if (sb.length() > 0) sb.append(", ");
                sb.append(a.getAdminArea());
            }
            if (a.getCountryName() != null) {
                if (sb.length() > 0) sb.append(", ");
                sb.append(a.getCountryName());
            }
            return sb.length() == 0 ? null : sb.toString();
        } catch (Throwable t) {
            return null;
        }
    }
}
