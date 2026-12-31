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

    /** Frame index of a clap, or -1 if none stands out from the background. */
    public static int findClapFrame(short[] interleaved, int channels, int sampleRate) {
        int ch = Math.max(1, channels);
        int frames = interleaved.length / ch;
        int win = Math.max(32, sampleRate / 100);
        int n = frames / win;
        if (n < 4) return -1;
        double[] energy = new double[n];
        for (int i = 0; i < n; i++) {
            double peak = 0;
            for (int c = 0; c < ch; c++) {
                peak = Math.max(peak, rms(interleaved, c + i * win * ch, ch, win));
            }
            energy[i] = peak;
        }
        double[] sorted = energy.clone();
        java.util.Arrays.sort(sorted);
        double median = sorted[n / 2];
        int best = 0;
        for (int i = 1; i < n; i++) if (energy[i] > energy[best]) best = i;
        if (energy[best] < Math.max(800, median * 6)) return -1;
        return best * win;
    }

    public static double median(double[] values) {
        if (values == null || values.length == 0) return Double.NaN;
        double[] s = values.clone();
        java.util.Arrays.sort(s);
        int n = s.length;
        return (n % 2 == 1) ? s[n / 2] : 0.5 * (s[n / 2 - 1] + s[n / 2]);
    }

    public static double mad(double[] values) {
        double med = median(values);
        double[] dev = new double[values.length];
        for (int i = 0; i < values.length; i++) dev[i] = Math.abs(values[i] - med);
        return median(dev);
    }

    /** Keep values within 3 MAD of the median. If MAD is 0, keep the median ties. */
    public static double[] rejectOutliers(double[] values) {
        if (values == null || values.length == 0) return new double[0];
        double med = median(values);
        double spread = mad(values);
        double limit = spread <= 1e-9 ? 1e-6 : 3.0 * spread;
        int n = 0;
        for (double v : values) if (Math.abs(v - med) <= limit) n++;
        double[] kept = new double[n];
        int k = 0;
        for (double v : values) if (Math.abs(v - med) <= limit) kept[k++] = v;
        return kept;
    }

    public static double stdev(double[] values) {
        if (values == null || values.length < 2) return 0;
        double mean = 0;
        for (double v : values) mean += v;
        mean /= values.length;
        double sum = 0;
        for (double v : values) sum += (v - mean) * (v - mean);
        return Math.sqrt(sum / (values.length - 1));
    }

    /** Time-domain lag limited to maxAbsSec. Positive means other arrives later. */
    public static double delaySecondsLimited(double[] ref, double[] other, double fs, double maxAbsSec) {
        int maxLag = Math.max(1, (int) Math.round(maxAbsSec * fs));
        int best = 0;
        double bestV = -1e300;
        for (int lag = -maxLag; lag <= maxLag; lag++) {
            double sum = 0;
            int n = 0;
            for (int i = 0; i < ref.length; i++) {
                int j = i + lag;
                if (j < 0 || j >= other.length) continue;
                sum += ref[i] * other[j];
                n++;
            }
            if (n > 0 && sum > bestV) {
                bestV = sum;
                best = lag;
            }
        }
        return best / fs;
    }

    public static int loudestChannel(short[] interleaved, int channels, int frames) {
        int best = 0;
        double bestR = -1;
        for (int c = 0; c < channels; c++) {
            double r = rms(interleaved, c, channels, frames);
            if (r > bestR) {
                bestR = r;
                best = c;
            }
        }
        return best;
    }

    public static int earliestChannel(short[] interleaved, int channels, int frames, double fs) {
        int best = 0;
        double bestOnset = Double.POSITIVE_INFINITY;
        for (int c = 0; c < channels; c++) {
            double thresh = Math.max(400, 4 * rms(interleaved, c, channels, Math.min(frames, (int) fs / 10)));
            int onset = frames;
            for (int i = 0; i < frames; i++) {
                if (Math.abs(interleaved[i * channels + c]) >= thresh) {
                    onset = i;
                    break;
                }
            }
            if (onset < bestOnset) {
                bestOnset = onset;
                best = c;
            }
        }
        return best;
    }

    public static short[] windowAround(short[] interleaved, int channels, int center, int sampleRate) {
        int ch = Math.max(1, channels);
        int frames = interleaved.length / ch;
        int half = Math.max(256, sampleRate / 20);
        int start = Math.max(0, center - half);
        int end = Math.min(frames, center + half);
        short[] out = new short[(end - start) * ch];
        System.arraycopy(interleaved, start * ch, out, 0, out.length);
        return out;
    }
}
