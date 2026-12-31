package org.woheller69.audio_analyzer_for_android;

/* Standalone check for UniformResampler. */
public class UniformResamplerCheck {
    public static void main(String[] args) {
        checkRate(400.0, 5.0, 2.0);
        checkRate(25.0, 2.0, 4.0);  // barometer-like slow rate, 2 Hz tone
        System.out.println("UniformResamplerCheck OK");
    }

    static void checkRate(double fsTrue, double f0, double seconds) {
        UniformResampler r = new UniformResampler(fsTrue);
        double[] dest = new double[8];
        int total = 0;
        double t = 0;
        java.util.Random rng = new java.util.Random(1);
        int crossings = 0;
        double prev = 0;
        boolean havePrev = false;
        int raw = 0;
        while (t < seconds) {
            double jitter = (rng.nextDouble() - 0.5) * (0.3 / fsTrue);
            double ts = raw == 0 ? 0 : t + jitter;
            double v = Math.sin(2 * Math.PI * f0 * ts);
            int n = r.push(ts, v, dest, 0, dest.length);
            for (int i = 0; i < n; i++) {
                if (havePrev && prev <= 0 && dest[i] > 0) crossings++;
                prev = dest[i];
                havePrev = true;
            }
            total += n;
            t += 1.0 / fsTrue;
            raw++;
        }
        double duration = total / fsTrue;
        double freqEst = duration > 0 ? crossings / duration : 0;
        System.out.printf("fs=%.1f raw=%d uniform=%d duration=%.3f s freqEst=%.3f Hz target=%.3f%n",
                fsTrue, raw, total, duration, freqEst, f0);
        if (Math.abs(total / seconds - fsTrue) > Math.max(8, fsTrue * 0.05)) {
            throw new AssertionError("uniform count off: " + total + " at fs " + fsTrue);
        }
        if (Math.abs(freqEst - f0) > 0.4) {
            throw new AssertionError("resampled frequency off: " + freqEst);
        }
    }
}
