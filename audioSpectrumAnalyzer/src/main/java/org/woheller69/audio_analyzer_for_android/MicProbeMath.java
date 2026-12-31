package org.woheller69.audio_analyzer_for_android;

/**
 * Channel comparison and clap-delay helpers for the mic probe.
 * Delay uses the existing SyncMath GCC-PHAT estimator.
 */
public final class MicProbeMath {
    public static final double SPEED_M_S = 343.0;

    private MicProbeMath() {}

    public static double rms(short[] x, int offset, int stride, int frames) {
        if (frames <= 0) return 0;
        double sum = 0;
        for (int i = 0; i < frames; i++) {
            double v = x[offset + i * stride];
            sum += v * v;
        }
        return Math.sqrt(sum / frames);
    }

    public static double correlation(short[] x, int a, int b, int channels, int frames) {
        double ma = 0, mb = 0;
        for (int i = 0; i < frames; i++) {
            ma += x[i * channels + a];
            mb += x[i * channels + b];
        }
        ma /= Math.max(1, frames);
        mb /= Math.max(1, frames);
        double num = 0, da = 0, db = 0;
        for (int i = 0; i < frames; i++) {
            double va = x[i * channels + a] - ma;
            double vb = x[i * channels + b] - mb;
            num += va * vb;
            da += va * va;
            db += vb * vb;
        }
        double den = Math.sqrt(da * db);
        return den < 1e-9 ? 0 : num / den;
    }

    public static boolean looksDuplicated(double corr, double rmsA, double rmsB) {
        double hi = Math.max(rmsA, rmsB);
        double lo = Math.min(rmsA, rmsB);
        double ratio = hi < 1e-6 ? 1 : lo / hi;
        return corr >= 0.98 && ratio >= 0.95;
    }

    public static double[] toDouble(short[] interleaved, int channel, int channels, int frames) {
        double[] out = new double[frames];
        for (int i = 0; i < frames; i++) out[i] = interleaved[i * channels + channel];
        return out;
    }

    /** Positive delay means other arrives after ref. */
    public static double delaySeconds(double[] ref, double[] other, double fs) {
        return SyncMath.tdoaSeconds(ref, other, fs);
    }

    public static double delayMicros(double delaySec) {
        return delaySec * 1e6;
    }

    public static double pathMm(double delaySec) {
        return delaySec * SPEED_M_S * 1000.0;
    }
}
