package org.woheller69.audio_analyzer_for_android;

import org.junit.Test;

import java.util.Random;

import static org.junit.Assert.assertTrue;

public class AccuracyMathTest {
    @Test
    public void accuracyImprovesWithWellPlacedDevices() {
        double c = 343;
        double f = 30;
        double sx = 3, sy = 4;
        AccuracyMath.Device[] three = devices(new double[][] {{0, 0}, {12, 0}, {0, 12}}, 0.001, 1.0);
        AccuracyMath.Device[] four = devices(new double[][] {{0, 0}, {12, 0}, {0, 12}, {12, 12}}, 0.001, 1.0);
        AccuracyMath.Device[] five = devices(new double[][] {{0, 0}, {12, 0}, {0, 12}, {12, 12}, {6, -6}}, 0.001, 1.0);
        double e3 = AccuracyMath.estimate(three, sx, sy, c, f).expectedM;
        double e4 = AccuracyMath.estimate(four, sx, sy, c, f).expectedM;
        double e5 = AccuracyMath.estimate(five, sx, sy, c, f).expectedM;
        System.out.printf("expected accuracy N=3 %.3f m, N=4 %.3f m, N=5 %.3f m%n", e3, e4, e5);
        assertTrue(e4 < e3);
        assertTrue(e5 < e4);
    }

    @Test
    public void estimateAgreesWithMonteCarlo() {
        double c = 343;
        double f = 30;
        double sx = 2.5, sy = 3.5;
        double timing = 0.001;
        AccuracyMath.Device[] dev = devices(new double[][] {{0, 0}, {10, 0}, {0, 10}, {10, 10}}, timing, 0.2);
        AccuracyMath.Estimate est = AccuracyMath.estimate(dev, sx, sy, c, f);
        Random rng = new Random(3);
        int trials = 400;
        double sum = 0;
        SyncMath.Vec2[] phones = new SyncMath.Vec2[dev.length];
        for (int i = 0; i < dev.length; i++) phones[i] = new SyncMath.Vec2(dev[i].x, dev[i].y);
        for (int t = 0; t < trials; t++) {
            double[] tdoa = new double[dev.length];
            double d0 = Math.hypot(sx - dev[0].x, sy - dev[0].y);
            double n0 = rng.nextGaussian() * timing;
            for (int i = 1; i < dev.length; i++) {
                double di = Math.hypot(sx - dev[i].x, sy - dev[i].y);
                tdoa[i] = (di - d0) / c + rng.nextGaussian() * timing - n0;
            }
            SyncMath.Fix fix = SyncMath.multilaterate(phones, tdoa, c);
            double err = Math.hypot(fix.xy.x - sx, fix.xy.y - sy);
            sum += err * err;
        }
        double rms = Math.sqrt(sum / trials);
        System.out.printf("CRLB expected %.3f m, Monte Carlo RMS %.3f m, 1-sigma ellipse %.3f x %.3f m, 95%% %.3f x %.3f m%n",
                est.expectedM, rms, est.semiMajor1M, est.semiMinor1M, est.semiMajor95M, est.semiMinor95M);
        assertTrue(rms > 0.3 * est.expectedM && rms < 3.0 * est.expectedM);
    }

    @Test
    public void bearingAndFrequencyAgreeWithMonteCarlo() {
        double c = 343, f = 30, sx = 40, sy = 30, timing = 0.0005;
        AccuracyMath.Device[] dev = devices(new double[][] {{0, 0}, {10, 0}, {0, 10}, {10, 10}}, timing, 0.2);
        AccuracyMath.Estimate est = AccuracyMath.estimate(dev, sx, sy, c, f);
        AccuracyMath.Bearing br = AccuracyMath.bearing(dev, sx, sy, est);
        Random rng = new Random(11);
        SyncMath.Vec2[] phones = new SyncMath.Vec2[dev.length];
        for (int i = 0; i < dev.length; i++) phones[i] = new SyncMath.Vec2(dev[i].x, dev[i].y);
        double sumB = 0;
        int trials = 300;
        double trueBearing = Math.toDegrees(Math.atan2(sy - 5, sx - 5));
        for (int t = 0; t < trials; t++) {
            double[] tdoa = new double[dev.length];
            double d0 = Math.hypot(sx - dev[0].x, sy - dev[0].y);
            double n0 = rng.nextGaussian() * timing;
            for (int i = 1; i < dev.length; i++) {
                double di = Math.hypot(sx - dev[i].x, sy - dev[i].y);
                tdoa[i] = (di - d0) / c + (rng.nextGaussian() * timing - n0);
            }
            SyncMath.Fix fix = SyncMath.multilaterate(phones, tdoa, c);
            double b = Math.toDegrees(Math.atan2(fix.xy.y - 5, fix.xy.x - 5));
            double e = b - trueBearing;
            sumB += e * e;
        }
        double rmsB = Math.sqrt(sumB / trials);

        double fs = 200, snr = 20, toneHz = 30.17;
        int n = 512;
        AccuracyMath.Tone tone1 = AccuracyMath.tone(toneHz, fs, n, snr, 1, 1);
        AccuracyMath.Tone tone4 = AccuracyMath.tone(f, fs, n, snr, 4, 2);
        double sumF = 0;
        for (int t = 0; t < trials; t++) {
            double[] x = new double[n];
            double noise = 1.0 / Math.sqrt(snr);
            for (int i = 0; i < n; i++) x[i] = Math.sin(2 * Math.PI * toneHz * i / fs) + rng.nextGaussian() * noise;
            double peak = peakHz(x, fs);
            double e = peak - toneHz;
            sumF += e * e;
        }
        double rmsF = Math.sqrt(sumF / trials);
        System.out.printf("bearing CRLB 1-sigma %.3f deg, Monte Carlo RMS %.3f deg, farField=%s%n",
                br.sigma1Deg, rmsB, br.farFieldOnly);
        System.out.printf("frequency CRLB one device %.6f Hz, combined 4x2 %.6f Hz, Monte Carlo RMS %.6f Hz%n",
                tone1.sigmaHz, tone4.sigmaHz, rmsF);
        assertTrue(tone4.sigmaHz < tone1.sigmaHz);
        assertTrue(rmsB > 0.2 * br.sigma1Deg && rmsB < 4.0 * br.sigma1Deg);
        assertTrue(rmsF > 0.1 * tone1.sigmaHzOneDevice && rmsF < 10.0 * tone1.sigmaHzOneDevice);
    }

    private static double peakHz(double[] x, double fs) {
        int n = x.length;
        double best = -1, bestF = 0;
        for (int k = 1; k < n / 2; k++) {
            double re = 0, im = 0;
            for (int i = 0; i < n; i++) {
                double a = 2 * Math.PI * k * i / n;
                re += x[i] * Math.cos(a);
                im -= x[i] * Math.sin(a);
            }
            double p = re * re + im * im;
            if (p > best) { best = p; bestF = k; }
        }
        int k = (int) bestF;
        double coarse = k * fs / n;
        double bestP = -1, bestHz = coarse;
        for (int s = -40; s <= 40; s++) {
            double hz = coarse + s * (fs / n) / 80.0;
            double re = 0, im = 0;
            for (int i = 0; i < n; i++) {
                double a = 2 * Math.PI * hz * i / fs;
                re += x[i] * Math.cos(a);
                im -= x[i] * Math.sin(a);
            }
            double p = re * re + im * im;
            if (p > bestP) { bestP = p; bestHz = hz; }
        }
        return bestHz;
    }

    private static double binPower(double[] x, int k) {
        int n = x.length;
        if (k < 1 || k >= n / 2) return 0;
        double re = 0, im = 0;
        for (int i = 0; i < n; i++) {
            double a = 2 * Math.PI * k * i / n;
            re += x[i] * Math.cos(a);
            im -= x[i] * Math.sin(a);
        }
        return re * re + im * im;
    }

    private static AccuracyMath.Device[] devices(double[][] xy, double timing, double pos) {
        AccuracyMath.Device[] d = new AccuracyMath.Device[xy.length];
        for (int i = 0; i < xy.length; i++) {
            d[i] = new AccuracyMath.Device();
            d[i].x = xy[i][0];
            d[i].y = xy[i][1];
            d[i].timingSigmaSec = timing;
            d[i].positionSigmaM = pos;
            d[i].snr = 40;
            d[i].coherence = 0.9;
        }
        return d;
    }
}
