package org.woheller69.audio_analyzer_for_android;

/**
 * Experimental rolling-shutter line trace. Custom: Camera2 exposes
 * SENSOR_ROLLING_SHUTTER_SKEW, but no maintained library extracts per-line
 * ROI intensity for vibration tones.
 */
public final class RollingShutterMath {
    private RollingShutterMath() {}

    /** Mean intensity of each row in an ROI. */
    public static double[] rowMeans(byte[] y, int width, int height, int rowStride, int x0, int x1) {
        double[] rows = new double[height];
        for (int r = 0; r < height; r++) {
            long sum = 0;
            int n = 0;
            for (int x = x0; x < x1 && x < width; x++) {
                int idx = r * rowStride + x;
                if (idx >= 0 && idx < y.length) {
                    sum += y[idx] & 0xff;
                    n++;
                }
            }
            rows[r] = n == 0 ? 0 : sum / (double) n;
        }
        return rows;
    }

    public static double lineRateHz(double frameRateHz, int rows, long skewNs) {
        if (skewNs <= 0) return frameRateHz * rows;
        return 1e9 / (skewNs / (double) Math.max(1, rows - 1));
    }

    public static double dominantHz(double[] trace, double sampleRateHz) {
        int n = trace.length;
        int best = 1;
        double bestP = -1;
        for (int k = 1; k < n / 2; k++) {
            double re = 0, im = 0;
            for (int i = 0; i < n; i++) {
                double a = 2 * Math.PI * k * i / n;
                re += trace[i] * Math.cos(a);
                im -= trace[i] * Math.sin(a);
            }
            double p = re * re + im * im;
            if (p > bestP) { bestP = p; best = k; }
        }
        return best * sampleRateHz / n;
    }
}
