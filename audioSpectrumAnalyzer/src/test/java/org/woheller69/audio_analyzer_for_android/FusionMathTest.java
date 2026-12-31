package org.woheller69.audio_analyzer_for_android;

import org.junit.Test;

import java.util.List;
import java.util.Random;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class FusionMathTest {
    @Test
    public void sharedToneAndHarmonicsHaveHighCoherenceAndOneFamily() {
        double fs = 200.0;
        int n = 4096;
        double[] a = new double[n];
        double[] b = new double[n];
        Random rng = new Random(7);
        for (int i = 0; i < n; i++) {
            double t = i / fs;
            double shared = 1.00 * Math.sin(2 * Math.PI * 7.0 * t)
                    + 0.55 * Math.sin(2 * Math.PI * 14.0 * t)
                    + 0.30 * Math.sin(2 * Math.PI * 21.0 * t);
            a[i] = shared + 0.12 * rng.nextGaussian();
            b[i] = 0.8 * shared + 0.12 * rng.nextGaussian();
        }

        int nfft = 1024;
        FusionMath.Spectrum sa = FusionMath.welchPower(a, fs, nfft);
        FusionMath.Spectrum sb = FusionMath.welchPower(b, fs, nfft);
        FusionMath.PairResult pair = FusionMath.pair(a, b, fs, nfft, false);

        double coh7 = coherenceNear(pair, sa.freqHz, 7.0);
        double coh14 = coherenceNear(pair, sa.freqHz, 14.0);
        double coh21 = coherenceNear(pair, sa.freqHz, 21.0);
        System.out.printf("coherence 7/14/21 Hz = %.3f / %.3f / %.3f%n", coh7, coh14, coh21);
        assertTrue("coherence at 7 Hz", coh7 > 0.70);
        assertTrue("coherence at 14 Hz", coh14 > 0.70);
        assertTrue("coherence at 21 Hz", coh21 > 0.60);

        double[][] channelDb = new double[][]{sa.db, sb.db};
        double[][] coh = new double[][]{pair.coherence, pair.coherence};
        double[] fused = FusionMath.fusedScoreDb(channelDb, coh);
        List<FusionMath.Peak> peaks = FusionMath.pickPeaks(fused, sa.freqHz, channelDb, coh, 3.0, 6.0);
        List<FusionMath.HarmonicFamily> families = FusionMath.groupHarmonics(peaks, 2, 0.04);

        FusionMath.HarmonicFamily match = null;
        for (FusionMath.HarmonicFamily fam : families) {
            if (Math.abs(fam.fundamentalHz - 7.0) < 0.4) {
                match = fam;
                break;
            }
        }
        assertTrue("expected a 7 Hz harmonic family, got " + families.size(), match != null);
        assertTrue("family should contain harmonics", match.harmonicsHz.length >= 3);
        boolean saw14 = false, saw21 = false;
        for (double f : match.harmonicsHz) {
            if (Math.abs(f - 14.0) < 0.5) saw14 = true;
            if (Math.abs(f - 21.0) < 0.6) saw21 = true;
        }
        assertTrue("14 Hz harmonic", saw14);
        assertTrue("21 Hz harmonic", saw21);
        System.out.println(FusionMath.formatFamily(match, new String[]{"A", "B"}));
    }

    @Test
    public void lmsAndDifferentialReduceCommonComponent() {
        double fs = 200.0;
        int n = 4096;
        double[] a = new double[n];
        double[] b = new double[n];
        Random rng = new Random(11);
        for (int i = 0; i < n; i++) {
            double t = i / fs;
            double common = Math.sin(2 * Math.PI * 7.0 * t);
            a[i] = common + 0.05 * rng.nextGaussian();
            b[i] = 0.7 * common + 0.05 * rng.nextGaussian();
        }
        FusionMath.PairResult ls = FusionMath.pair(a, b, fs, 1024, false);
        FusionMath.PairResult lms = FusionMath.pair(a, b, fs, 1024, true);
        System.out.printf("LS cancel = %.2f dB, LMS cancel = %.2f dB, scale=%.3f%n",
                ls.cancelDb, lms.cancelDb, ls.lsScale);
        assertTrue("LS differential should cancel > 10 dB, got " + ls.cancelDb, ls.cancelDb > 10.0);
        assertTrue("LMS should cancel > 10 dB, got " + lms.cancelDb, lms.cancelDb > 10.0);
        // A = 1.0 * common, B = 0.7 * common, so A ≈ 1.43 * B
        assertEquals(1.0 / 0.7, ls.lsScale, 0.08);
    }

    private static double coherenceNear(FusionMath.PairResult pair, double[] freq, double f0) {
        int best = 0;
        double dBest = Double.MAX_VALUE;
        for (int i = 0; i < freq.length; i++) {
            double d = Math.abs(freq[i] - f0);
            if (d < dBest) {
                dBest = d;
                best = i;
            }
        }
        return pair.coherence[best];
    }
}
