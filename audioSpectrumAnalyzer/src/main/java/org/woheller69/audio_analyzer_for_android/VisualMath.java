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
 * Strobe timing and Eulerian-style motion magnification helpers.
 */
public final class VisualMath {
    private VisualMath() {}

    /** Strobe rate that makes a vibration at objectHz appear to run at |offsetHz|. */
    public static double strobeHz(double objectHz, double offsetHz) {
        if (objectHz <= 0) return 0;
        return Math.max(0.1, objectHz + offsetHz);
    }

    public static double apparentHz(double objectHz, double strobeHz) {
        return Math.abs(objectHz - strobeHz);
    }

    public static boolean torchCanFollow(double strobeHz, double maxTorchHz) {
        return strobeHz > 0 && strobeHz <= maxTorchHz + 1e-6;
    }

    public static double halfPeriodMs(double strobeHz) {
        if (strobeHz <= 0) return 1000;
        return 500.0 / strobeHz;
    }

    /**
     * First-order temporal band-pass around freqHz, applied independently.
     * Used per downscaled pixel for Eulerian magnification.
     */
    public static void bandpassInPlace(double[] series, double fs, double freqHz, double q) {
        if (series == null || series.length < 4 || fs <= 0 || freqHz <= 0) return;
        double w = 2 * Math.PI * freqHz / fs;
        double bw = w / Math.max(0.5, q);
        double alpha = Math.sin(bw) ; // simple resonator coefficient scale
        double cosw = Math.cos(w);
        double r = Math.exp(-bw);
        double y1 = 0, y2 = 0;
        for (int i = 0; i < series.length; i++) {
            double y = series[i] + 2 * r * cosw * y1 - r * r * y2;
            series[i] = alpha * (y - y2);
            y2 = y1;
            y1 = y;
        }
    }

    public static int magnify(int base, double motion, double gain) {
        int v = (int) Math.round(base + gain * motion);
        if (v < 0) return 0;
        if (v > 255) return 255;
        return v;
    }
}
