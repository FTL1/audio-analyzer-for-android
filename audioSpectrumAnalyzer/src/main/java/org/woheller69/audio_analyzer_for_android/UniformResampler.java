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
 * Linear interpolator that converts irregular timestamped samples onto a
 * uniform time grid. Android sensor timestamps are not evenly spaced, so the
 * FFT must not treat successive events as if they were.
 */
public class UniformResampler {
    private double rateHz;
    private double nextOutTime = Double.NaN;
    private double tPrev = Double.NaN;
    private double vPrev;
    private long emitted;

    UniformResampler(double rateHz) {
        setRate(rateHz);
    }

    void setRate(double rateHz) {
        if (rateHz <= 0) {
            throw new IllegalArgumentException("rateHz must be positive");
        }
        this.rateHz = rateHz;
        this.nextOutTime = Double.NaN;
        this.tPrev = Double.NaN;
        this.emitted = 0;
    }

    double getRateHz() {
        return rateHz;
    }

    long getEmitted() {
        return emitted;
    }

    /**
     * Push one raw sample. Writes zero or more uniform samples into dest.
     * @return number of samples written
     */
    int push(double tSec, double value, double[] dest, int destOff, int destMax) {
        if (destMax <= 0) {
            return 0;
        }
        if (Double.isNaN(tPrev)) {
            tPrev = tSec;
            vPrev = value;
            nextOutTime = tSec;
            return 0;
        }
        if (tSec <= tPrev) {
            return 0;
        }
        int n = 0;
        double dtOut = 1.0 / rateHz;
        double span = tSec - tPrev;
        while (nextOutTime <= tSec && n < destMax) {
            double alpha = (nextOutTime - tPrev) / span;
            if (alpha < 0) alpha = 0;
            if (alpha > 1) alpha = 1;
            dest[destOff + n] = vPrev + alpha * (value - vPrev);
            n++;
            emitted++;
            nextOutTime += dtOut;
        }
        tPrev = tSec;
        vPrev = value;
        return n;
    }
}
