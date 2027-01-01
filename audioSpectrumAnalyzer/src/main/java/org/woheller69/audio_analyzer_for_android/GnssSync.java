/* Copyright 2026 Clay Lambert / FTL1 fork contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *   http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package org.woheller69.audio_analyzer_for_android;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.Context;
import android.content.pm.PackageManager;
import android.location.GnssClock;
import android.location.GnssMeasurement;
import android.location.GnssMeasurementsEvent;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;

import androidx.core.app.ActivityCompat;

import java.util.ArrayList;
import java.util.List;

/**
 * AOSP GNSS time and position. No Play Services.
 * GPS time is mapped onto elapsedRealtimeNanos. Uncertainty is estimated
 * from clock bias uncertainty when the chipset reports it.
 */
class GnssSync implements LocationListener {
    private static final String TAG = "GnssSync";
    private final Context context;
    private LocationManager lm;
    private Location lastFix;
    private long gpsMinusElapsedNs;
    private double uncertaintyNs = 1e9;
    private boolean haveTime;
    private final List<double[]> rawRows = new ArrayList<>();
    private GnssMeasurementsEvent.Callback measCallback;
    private long lastMeasElapsedNs;
    private double measIntervalSec;
    private int measCount;

    GnssSync(Context context) {
        this.context = context.getApplicationContext();
    }

    @SuppressLint("MissingPermission")
    boolean start() {
        if (ActivityCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION)
                != PackageManager.PERMISSION_GRANTED) {
            return false;
        }
        lm = (LocationManager) context.getSystemService(Context.LOCATION_SERVICE);
        if (lm == null) return false;
        try {
            lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000, 0, this);
        } catch (Exception e) {
            Log.w(TAG, "GPS provider unavailable", e);
        }
        if (Build.VERSION.SDK_INT >= 24) {
            measCallback = new GnssMeasurementsEvent.Callback() {
                @Override
                public void onGnssMeasurementsReceived(GnssMeasurementsEvent event) {
                    onMeasurements(event);
                }
            };
            try {
                lm.registerGnssMeasurementsCallback(measCallback);
            } catch (Exception e) {
                Log.w(TAG, "GnssMeasurement unavailable", e);
            }
        }
        return true;
    }

    void stop() {
        if (lm == null) return;
        lm.removeUpdates(this);
        if (measCallback != null && Build.VERSION.SDK_INT >= 24) {
            lm.unregisterGnssMeasurementsCallback(measCallback);
        }
    }

    private void onMeasurements(GnssMeasurementsEvent event) {
        if (Build.VERSION.SDK_INT < 24) return;
        GnssClock clock = event.getClock();
        long elapsed = SystemClock.elapsedRealtimeNanos();
        if (lastMeasElapsedNs > 0) {
            double dt = (elapsed - lastMeasElapsedNs) * 1e-9;
            measIntervalSec = measCount == 0 ? dt : 0.8 * measIntervalSec + 0.2 * dt;
            measCount++;
        }
        lastMeasElapsedNs = elapsed;
        // FullBiasNanos is the difference between GPS time and local estimate when valid.
        if (clock.hasFullBiasNanos()) {
            long gpsNs = clock.getTimeNanos() - clock.getFullBiasNanos();
            // Map GPS time to elapsed realtime using the measurement clock.
            gpsMinusElapsedNs = gpsNs - elapsed;
            haveTime = true;
            if (Build.VERSION.SDK_INT >= 29 && clock.hasBiasUncertaintyNanos()) {
                uncertaintyNs = clock.getBiasUncertaintyNanos();
            } else {
                uncertaintyNs = 50_000; // 50 us fallback when the chipset omits uncertainty
            }
        }
        rawRows.clear();
        for (GnssMeasurement m : event.getMeasurements()) {
            double pr = m.getReceivedSvTimeNanos();
            double adr = m.getAccumulatedDeltaRangeMeters();
            double dop = m.getPseudorangeRateMetersPerSecond();
            rawRows.add(new double[] {m.getSvid(), pr, adr, dop, m.getAccumulatedDeltaRangeState()});
        }
    }

    @Override
    public void onLocationChanged(Location location) {
        lastFix = location;
        if (!haveTime && location != null) {
            // Coarse fallback: Location.getTime() is UTC, not GPS, but better than nothing.
            long utcNs = location.getTime() * 1_000_000L;
            gpsMinusElapsedNs = utcNs - SystemClock.elapsedRealtimeNanos();
            uncertaintyNs = Math.max(uncertaintyNs, 5_000_000); // 5 ms until raw clock locks
            haveTime = true;
        }
    }

    @Override public void onStatusChanged(String provider, int status, Bundle extras) {}
    @Override public void onProviderEnabled(String provider) {}
    @Override public void onProviderDisabled(String provider) {}

    boolean hasFix() { return lastFix != null; }
    Location getFix() { return lastFix; }
    boolean hasGpsTime() { return haveTime; }
    long gpsMinusElapsedNs() { return gpsMinusElapsedNs; }
    double uncertaintyNs() { return uncertaintyNs; }
    List<double[]> rawRows() { return rawRows; }

    boolean dutyCyclingLikely() {
        return measCount >= 3 && measIntervalSec > 1.5;
    }

    String dutyCycleNote() {
        if (dutyCyclingLikely()) {
            return String.format(java.util.Locale.US,
                    "GNSS measurements every %.1f s: duty cycling looks on. Enable Developer options > Force full GNSS measurements.",
                    measIntervalSec);
        }
        return "Enable Developer options > Force full GNSS measurements so raw measurements are not duty-cycled. AOSP has no direct duty-cycle flag; cadence is measured instead.";
    }

    static boolean locationEnabled(Context context) {
        try {
            int mode = Settings.Secure.getInt(context.getContentResolver(), Settings.Secure.LOCATION_MODE);
            return mode != Settings.Secure.LOCATION_MODE_OFF;
        } catch (Exception e) {
            return true;
        }
    }
}
