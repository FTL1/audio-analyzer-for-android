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

import java.util.Locale;

/**
 * Frequency zones, confidence badges, uncertainty, and artefact tags.
 * Pure Java so unit tests can run without a device.
 */
public final class ConfidenceMath {
    private ConfidenceMath() {}

    public static final class Rates {
        public double baroHz = 25;
        public double accelHz = 200;
        public double gyroHz = 200;
        public double magHz = 50;
        public double micHz = 16000;
        public double lightHz = 10;
        public double jitterSec = 0.001;
        public int fftLen = 1024;
        public double gridHz = 200;
    }

    public static final class Zone {
        public final String name;
        public final double f0;
        public final double f1;
        public final String sensors;
        public Zone(String name, double f0, double f1, String sensors) {
            this.name = name;
            this.f0 = f0;
            this.f1 = f1;
            this.sensors = sensors;
        }
    }

    public static final class Score {
        public double confidence;
        public String badge;
        public double uncertaintyHz;
        public String zone;
        public String artefact;
    }

    public static Zone[] zones(Rates r) {
        double baroNy = Math.max(0.5, r.baroHz / 2.0);
        double imuNy = Math.max(r.accelHz, r.gyroHz) / 2.0;
        double micNy = r.micHz / 2.0;
        double z1 = Math.min(1.0, baroNy);
        double z2 = 20.0;
        double z3 = Math.max(z2, imuNy);
        return new Zone[] {
                new Zone("sub-1 Hz", 0.0, z1, "baro+accel"),
                new Zone("1-20 Hz", z1, z2, "baro/accel/gyro/mag; mic weak"),
                new Zone("20 Hz-IMU Nyquist", z2, z3, "mic+accel+gyro overlap"),
                new Zone("above IMU Nyquist", z3, Math.min(Math.max(z3, micNy), 20000), "mic only"),
                new Zone("20-30 kHz low confidence", 20000, Math.max(20000, Math.min(micNy, 30000)), "phone mic low confidence")
        };
    }

    public static String zoneFor(double freqHz, Rates r) {
        for (Zone z : zones(r)) {
            if (freqHz >= z.f0 && freqHz < z.f1) return z.name;
        }
        return "out of range";
    }

    public static double frequencyResolutionHz(Rates r) {
        double fs = r.gridHz > 0 ? r.gridHz : r.accelHz;
        int n = Math.max(2, r.fftLen);
        return fs / n;
    }

    public static double uncertaintyHz(double freqHz, Rates r) {
        double res = frequencyResolutionHz(r);
        double interp = 0.15 * res;
        double jitter = Math.abs(freqHz) * Math.max(0.0, r.jitterSec) * Math.max(r.gridHz, 1.0) * 0.01;
        return res + interp + jitter;
    }

    public static Score score(int sensorsSeeing, double meanCoherence, double snrDb,
                              double freqHz, Rates r, boolean magSeesMains, boolean lightSeesFlicker) {
        Score s = new Score();
        double see = Math.min(1.0, sensorsSeeing / 3.0);
        double coh = clamp01(meanCoherence);
        double snr = clamp01(snrDb / 20.0);
        double res = frequencyResolutionHz(r);
        double resTerm = res <= 0.5 ? 1.0 : clamp01(0.5 / res);
        double jitTerm = r.jitterSec <= 0.002 ? 1.0 : clamp01(0.002 / r.jitterSec);
        s.confidence = 0.34 * see + 0.28 * coh + 0.20 * snr + 0.10 * resTerm + 0.08 * jitTerm;
        if (sensorsSeeing >= 3 && coh >= 0.7 && snrDb >= 8) {
            s.confidence = Math.max(s.confidence, 0.75);
        }
        if (sensorsSeeing <= 1) {
            s.confidence = Math.min(s.confidence, 0.44);
        }
        if (s.confidence >= 0.70) s.badge = "high";
        else if (s.confidence >= 0.45) s.badge = "medium";
        else s.badge = "low";
        s.uncertaintyHz = uncertaintyHz(freqHz, r);
        s.zone = zoneFor(freqHz, r);
        s.artefact = artefactTag(freqHz, magSeesMains, lightSeesFlicker);
        return s;
    }

    public static String artefactTag(double freqHz, boolean magSeesMains, boolean lightSeesFlicker) {
        StringBuilder sb = new StringBuilder();
        boolean mains = nearMultiple(freqHz, 50.0) || nearMultiple(freqHz, 60.0);
        boolean flicker = nearMultiple(freqHz, 100.0) || nearMultiple(freqHz, 120.0);
        if (mains && magSeesMains) {
            sb.append("magnetometer supports mains/motor field");
        } else if (mains) {
            sb.append("TBD heuristic: possible mains multiple");
        }
        if (flicker && lightSeesFlicker) {
            if (sb.length() > 0) sb.append("; ");
            sb.append("light sensor supports 2x mains flicker");
        } else if (flicker) {
            if (sb.length() > 0) sb.append("; ");
            sb.append("TBD heuristic: possible lighting flicker");
        }
        if (freqHz >= 140 && freqHz <= 220) {
            if (sb.length() > 0) sb.append("; ");
            sb.append("TBD heuristic: possible fan/motor");
        }
        return sb.toString();
    }

    public static boolean nearMultiple(double freqHz, double base) {
        if (base <= 0) return false;
        int k = Math.max(1, (int) Math.round(freqHz / base));
        return Math.abs(freqHz - k * base) < 0.8;
    }

    public static String formatScore(Score s) {
        return String.format(Locale.US, "%s  conf=%.2f  ±%.3f Hz  zone=%s%s",
                s.badge, s.confidence, s.uncertaintyHz, s.zone,
                s.artefact == null || s.artefact.isEmpty() ? "" : "  [" + s.artefact + "]");
    }

    private static double clamp01(double x) {
        if (x < 0) return 0;
        if (x > 1) return 1;
        return x;
    }
}
