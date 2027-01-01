package org.woheller69.audio_analyzer_for_android;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class MicProbeMathTest {
    @Test
    public void delayEstimatorRecoversSyntheticShift() {
        int fs = 48000;
        int n = 2048;
        int shift = 12; // 250 us at 48 kHz
        double[] ref = new double[n];
        double[] other = new double[n];
        for (int i = 0; i < n; i++) {
            double t = i / (double) fs;
            ref[i] = Math.sin(2 * Math.PI * 1800 * t) * Math.exp(-t * 40);
            int j = i - shift;
            other[i] = j >= 0 ? Math.sin(2 * Math.PI * 1800 * (j / (double) fs)) * Math.exp(-(j / (double) fs) * 40) : 0;
        }
        double delay = MicProbeMath.delaySeconds(ref, other, fs);
        double expect = shift / (double) fs;
        System.out.printf("synthetic delay %.1f us, expected %.1f us, path %.1f mm%n",
                MicProbeMath.delayMicros(delay), MicProbeMath.delayMicros(expect), MicProbeMath.pathMm(delay));
        assertEquals(expect, delay, 1.5 / fs);
        assertTrue(MicProbeMath.pathMm(delay) > 70 && MicProbeMath.pathMm(delay) < 100);
    }

    @Test
    public void identicalChannelsLookDuplicated() {
        short[] x = new short[200];
        for (int i = 0; i < 100; i++) {
            short v = (short) (1000 * Math.sin(i / 5.0));
            x[i * 2] = v;
            x[i * 2 + 1] = v;
        }
        double corr = MicProbeMath.correlation(x, 0, 1, 2, 100);
        double rms = MicProbeMath.rms(x, 0, 2, 100);
        assertTrue(MicProbeMath.looksDuplicated(corr, rms, rms));
    }

    @Test
    public void clapDetectorFindsSyntheticImpulse() {
        int fs = 48000;
        int frames = fs;
        short[] x = new short[frames];
        int at = fs / 2;
        for (int i = 0; i < 40; i++) x[at + i] = (short) (12000 * Math.sin(i));
        int found = MicProbeMath.findClapFrame(x, 1, fs);
        System.out.printf("clap found at frame %d, expected near %d%n", found, at);
        assertTrue(found >= 0);
        assertTrue(Math.abs(found - at) < fs / 50);
        short[] quiet = new short[frames];
        assertEquals(-1, MicProbeMath.findClapFrame(quiet, 1, fs));
    }

    @Test
    public void medianRejectsOutlierDelays() {
        double[] delays = {500, 510, 490, 505, 8000};
        double[] kept = MicProbeMath.rejectOutliers(delays);
        double med = MicProbeMath.median(kept);
        System.out.printf("kept %d of %d, median %.1f us, mad %.1f us%n",
                kept.length, delays.length, med, MicProbeMath.mad(kept));
        assertEquals(4, kept.length);
        assertEquals(502.5, med, 8.0);
        assertTrue(MicProbeMath.mad(kept) < 20);
    }
}
