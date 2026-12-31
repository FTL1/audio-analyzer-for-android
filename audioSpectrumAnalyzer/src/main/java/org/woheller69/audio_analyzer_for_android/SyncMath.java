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

/**
 * Multi-phone geometry, ranging, and localization. Pure Java for unit tests.
 * Carrier-phase RTK is not implemented here; see SyncMath.RTK_TODO.
 */
public final class SyncMath {
    public static final String RTK_TODO =
            "TODO: carrier-phase float RTK is not implemented. Baselines use double-differenced pseudorange with Doppler smoothing.";

    private SyncMath() {}

    public static final class Vec2 {
        public double x, y;
        public Vec2(double x, double y) { this.x = x; this.y = y; }
    }

    public static final class Ranging {
        public double distanceM;
        public double clockOffsetSec;
    }

    public static final class Fix {
        public Vec2 xy;
        public double uncertaintyM;
        public String confidence;
        public boolean hyperbolaOnly;
    }

    public static double wavelengthM(double freqHz, double speed) {
        if (freqHz <= 0) return Double.POSITIVE_INFINITY;
        return speed / freqHz;
    }

    /** green = useful spacing, amber = marginal, red = too close or beyond lambda/2. */
    public static String spacingColour(double distanceM, double freqHz, double speed) {
        double lam = wavelengthM(freqHz, speed);
        if (distanceM > lam / 2.0) return "red";
        if (distanceM < lam / 8.0) return "red";
        if (distanceM >= lam / 4.0 && distanceM <= lam / 2.0) return "green";
        return "amber";
    }

    public static double metresToFeet(double m) {
        return m * 3.280839895;
    }

    public static double[] latLonToLocalM(double lat, double lon, double lat0, double lon0) {
        double mPerDegLat = 111320.0;
        double mPerDegLon = 111320.0 * Math.cos(Math.toRadians(lat0));
        return new double[] {(lon - lon0) * mPerDegLon, (lat - lat0) * mPerDegLat};
    }

    public static double dist(Vec2 a, Vec2 b) {
        double dx = a.x - b.x, dy = a.y - b.y;
        return Math.sqrt(dx * dx + dy * dy);
    }

    /**
     * Two-way ranging. Times are local clocks.
     * A transmits at tA1, B receives at tB1, B transmits at tB2, A receives at tA2.
     * Distance uses the two-way flight; clock offset cancels.
     */
    public static Ranging twoWayRange(double tA1, double tB1, double tB2, double tA2, double speed) {
        Ranging r = new Ranging();
        double rttA = tA2 - tA1;
        double turnaroundB = tB2 - tB1;
        double flight = (rttA - turnaroundB) / 2.0;
        r.distanceM = flight * speed;
        // Offset: B clock minus A clock, estimated from one-way residuals.
        r.clockOffsetSec = ((tB1 - tA1) - (tA2 - tB2)) / 2.0;
        return r;
    }

    public static double[] chirp(int n, double fs, double f0, double f1) {
        double[] x = new double[n];
        for (int i = 0; i < n; i++) {
            double t = i / fs;
            double T = n / fs;
            double k = (f1 - f0) / T;
            x[i] = Math.sin(2 * Math.PI * (f0 * t + 0.5 * k * t * t));
        }
        return x;
    }

    public static int gccPhatLag(double[] a, double[] b) {
        return (int) Math.round(gccPhatLagFrac(a, b));
    }

    /** GCC-PHAT lag in samples, with parabolic interpolation around the peak. */
    public static double gccPhatLagFrac(double[] a, double[] b) {
        int n = 1;
        int need = a.length + b.length;
        while (n < need) n <<= 1;
        double[] reA = new double[n], imA = new double[n];
        double[] reB = new double[n], imB = new double[n];
        System.arraycopy(a, 0, reA, 0, a.length);
        System.arraycopy(b, 0, reB, 0, b.length);
        FusionMath.fft(reA, imA);
        FusionMath.fft(reB, imB);
        double[] re = new double[n], im = new double[n];
        for (int k = 0; k < n; k++) {
            double r = reA[k] * reB[k] + imA[k] * imB[k];
            double i = reA[k] * imB[k] - imA[k] * reB[k];
            double mag = Math.hypot(r, i);
            if (mag < 1e-12) mag = 1e-12;
            re[k] = r / mag;
            im[k] = i / mag;
        }
        for (int k = 0; k < n; k++) im[k] = -im[k];
        FusionMath.fft(re, im);
        int best = 0;
        double bestV = -1e300;
        for (int i = 0; i < n; i++) {
            if (re[i] > bestV) {
                bestV = re[i];
                best = i;
            }
        }
        int prev = (best - 1 + n) % n;
        int next = (best + 1) % n;
        double denom = re[prev] - 2 * re[best] + re[next];
        double delta = Math.abs(denom) < 1e-18 ? 0 : 0.5 * (re[prev] - re[next]) / denom;
        if (delta > 1) delta = 1;
        if (delta < -1) delta = -1;
        double lag = best + delta;
        if (lag > n / 2.0) lag -= n;
        return lag;
    }

    public static double tdoaSeconds(double[] ref, double[] other, double fs) {
        return gccPhatLagFrac(ref, other) / fs;
    }

    /**
     * 2D multilateration from TDOA relative to phone 0.
     * tdoaSec[i] is arrival_i - arrival_0, already clock-corrected.
     */
    public static Fix multilaterate(Vec2[] phones, double[] tdoaSec, double speed) {
        Fix fix = new Fix();
        if (phones == null || phones.length < 2) {
            fix.confidence = "low";
            fix.uncertaintyM = Double.POSITIVE_INFINITY;
            return fix;
        }
        if (phones.length == 2) {
            fix.hyperbolaOnly = true;
            fix.xy = new Vec2((phones[0].x + phones[1].x) / 2, (phones[0].y + phones[1].y) / 2);
            fix.uncertaintyM = Math.abs(tdoaSec[1] * speed);
            fix.confidence = "low";
            return fix;
        }
        // Grid search over a box around the phones, then a local refine.
        double minX = phones[0].x, maxX = phones[0].x, minY = phones[0].y, maxY = phones[0].y;
        for (Vec2 p : phones) {
            minX = Math.min(minX, p.x); maxX = Math.max(maxX, p.x);
            minY = Math.min(minY, p.y); maxY = Math.max(maxY, p.y);
        }
        double pad = 40;
        minX -= pad; maxX += pad; minY -= pad; maxY += pad;
        double best = Double.POSITIVE_INFINITY;
        Vec2 bestP = new Vec2((minX + maxX) / 2, (minY + maxY) / 2);
        for (int ix = 0; ix <= 80; ix++) {
            for (int iy = 0; iy <= 80; iy++) {
                double x = minX + (maxX - minX) * ix / 80.0;
                double y = minY + (maxY - minY) * iy / 80.0;
                double err = tdoaResidual(phones, tdoaSec, speed, x, y);
                if (err < best) {
                    best = err;
                    bestP = new Vec2(x, y);
                }
            }
        }
        double step = 0.25;
        for (int k = 0; k < 24; k++) {
            boolean moved = false;
            double[][] dirs = {{step, 0}, {-step, 0}, {0, step}, {0, -step}};
            for (double[] d : dirs) {
                double err = tdoaResidual(phones, tdoaSec, speed, bestP.x + d[0], bestP.y + d[1]);
                if (err < best) {
                    best = err;
                    bestP = new Vec2(bestP.x + d[0], bestP.y + d[1]);
                    moved = true;
                }
            }
            if (!moved) step *= 0.5;
        }
        fix.xy = bestP;
        fix.uncertaintyM = Math.max(0.5, Math.sqrt(best) * speed);
        if (fix.uncertaintyM < 3) fix.confidence = "high";
        else if (fix.uncertaintyM < 12) fix.confidence = "medium";
        else fix.confidence = "low";
        return fix;
    }

    static double tdoaResidual(Vec2[] phones, double[] tdoaSec, double speed, double x, double y) {
        double d0 = Math.hypot(x - phones[0].x, y - phones[0].y);
        double s = 0;
        for (int i = 1; i < phones.length; i++) {
            double di = Math.hypot(x - phones[i].x, y - phones[i].y);
            double pred = (di - d0) / speed;
            double e = pred - tdoaSec[i];
            s += e * e;
        }
        return s;
    }

    /**
     * Double-differenced pseudorange baseline length.
     * prA/prB are pseudoranges to the same satellites; satRangeA/satRangeB are
     * geometric ranges from a coarse fix. Returns baseline metres.
     */
    public static double doubleDiffBaseline(double[] prA, double[] prB, double[] geomA, double[] geomB) {
        if (prA.length < 2) return Double.NaN;
        double sum = 0;
        int n = 0;
        for (int i = 1; i < prA.length; i++) {
            double dd = (prA[i] - prA[0]) - (prB[i] - prB[0]);
            double gd = (geomA[i] - geomA[0]) - (geomB[i] - geomB[0]);
            sum += Math.abs(dd - gd);
            n++;
        }
        return n == 0 ? Double.NaN : sum / n;
    }

    public static long gpsTimeNanos(long elapsedRealtimeNs, long gpsMinusElapsedNs) {
        return elapsedRealtimeNs + gpsMinusElapsedNs;
    }
}
