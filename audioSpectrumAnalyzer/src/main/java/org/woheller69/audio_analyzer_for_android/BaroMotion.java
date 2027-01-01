package org.woheller69.audio_analyzer_for_android;

/**
 * Removes the hydrostatic pressure change caused by vertical phone motion.
 * dh is positive upward. A lift lowers measured pressure, so the correction
 * adds rho*g*dh back. The subtracted hydrostatic term is -rho*g*dh.
 */
public final class BaroMotion {
    public static final double G = 9.80665;
    public static final double R_DRY = 287.05;
    public static final double FALLBACK_PA_PER_M = 11.8;

    private BaroMotion() {}

    public static double airDensity(double pressurePa, double tempC) {
        if (pressurePa < 1000 || tempC < -80 || tempC > 80) return FALLBACK_PA_PER_M / G;
        return pressurePa / (R_DRY * (273.15 + tempC));
    }

    public static double paPerMetre(double pressurePa, double tempC) {
        return airDensity(pressurePa, tempC) * G;
    }

    public static final class Stream {
        private double gx, gy, gz = G;
        private double tempC = 15;
        private double pressurePa = 101325;
        private boolean haveGravity;
        private final java.util.ArrayList<Double> vert = new java.util.ArrayList<>();
        private final java.util.ArrayList<Long> times = new java.util.ArrayList<>();
        public double lastHeightM;
        public double lastCorrectionPa;
        private long lastFftNs;

        public void setGravity(float x, float y, float z) {
            gx = x;
            gy = y;
            gz = z;
            haveGravity = true;
        }

        public void setTemperatureC(float c) {
            if (c > -80 && c < 80) tempC = c;
        }

        public void setPressurePa(double pa) {
            if (pa > 1000) pressurePa = pa;
        }

        public void onAccel(long tsNs, float ax, float ay, float az) {
            double nx = gx, ny = gy, nz = gz;
            double norm = Math.sqrt(nx * nx + ny * ny + nz * nz);
            if (!haveGravity || norm < 1) {
                nx = ax;
                ny = ay;
                nz = az;
                norm = Math.sqrt(nx * nx + ny * ny + nz * nz);
            }
            if (norm < 1) return;
            double vertical = (ax * nx + ay * ny + az * nz) / norm - norm;
            vert.add(vertical);
            times.add(tsNs);
            while (times.size() > 2 && tsNs - times.get(0) > 12_000_000_000L) {
                times.remove(0);
                vert.remove(0);
            }
        }

        /** Corrected pressure in pascals. */
        public double correct(double rawPa) {
            setPressurePa(rawPa);
            long now = times.isEmpty() ? 0 : times.get(times.size() - 1);
            if (vert.size() >= 32 && now - lastFftNs > 250_000_000L) {
                lastFftNs = now;
                double[] a = new double[vert.size()];
                double[] t = new double[vert.size()];
                for (int i = 0; i < a.length; i++) {
                    a[i] = vert.get(i);
                    t[i] = times.get(i) * 1e-9;
                }
                double fs = (a.length - 1) / Math.max(1e-3, t[t.length - 1] - t[0]);
                double[] uniform = ProbeBands.resample(a, t, Math.max(20, fs));
                double[] h = displacement(uniform, Math.max(20, fs));
                lastHeightM = h[h.length - 1];
                lastCorrectionPa = paPerMetre(pressurePa, tempC) * lastHeightM;
            }
            return rawPa + lastCorrectionPa;
        }
    }

    public static double[] correctSeries(double[] pressurePa, double[] ax, double[] ay, double[] az,
                                         double[] gravX, double[] gravY, double[] gravZ,
                                         double fs, double tempC) {
        int n = pressurePa.length;
        double[] vertical = new double[n];
        for (int i = 0; i < n; i++) {
            double nx = gravX == null ? ax[i] : gravX[i];
            double ny = gravY == null ? ay[i] : gravY[i];
            double nz = gravZ == null ? az[i] : gravZ[i];
            double norm = Math.sqrt(nx * nx + ny * ny + nz * nz);
            if (norm < 1) norm = G;
            vertical[i] = (ax[i] * nx + ay[i] * ny + az[i] * nz) / norm - norm;
        }
        double[] h = displacement(vertical, fs);
        double rhoG = paPerMetre(mean(pressurePa), tempC);
        double[] out = new double[n];
        for (int i = 0; i < n; i++) out[i] = pressurePa[i] + rhoG * h[i];
        return out;
    }

    /** Band-limited double integration, 0.1-20 Hz. Positive height is upward. */
    public static double[] displacement(double[] accel, double fs) {
        int n = accel.length;
        double[] out = new double[n];
        if (n < 8 || fs <= 0) return out;
        int nfft = FusionMath.nextPow2(n);
        double fsFft = fs;
        double[] src = accel;
        if (nfft != n) {
            double[] t = new double[n];
            for (int i = 0; i < n; i++) t[i] = i / fs;
            src = ProbeBands.resample(accel, t, (nfft - 1) / ((n - 1) / fs));
            fsFft = (nfft - 1) / ((n - 1) / fs);
            if (src.length != nfft) {
                double[] fit = new double[nfft];
                for (int i = 0; i < nfft; i++) fit[i] = src[Math.min(src.length - 1, i)];
                src = fit;
            }
        }
        double[] re = new double[nfft];
        double[] im = new double[nfft];
        double mean = 0;
        for (int i = 0; i < nfft; i++) mean += src[i];
        mean /= nfft;
        for (int i = 0; i < nfft; i++) re[i] = src[i] - mean;
        FusionMath.fft(re, im);
        for (int k = 0; k < nfft; k++) {
            double f = k <= nfft / 2 ? k * fsFft / nfft : (k - nfft) * fsFft / nfft;
            double af = Math.abs(f);
            if (af < 0.1 || af > 20.0) {
                re[k] = 0;
                im[k] = 0;
            } else {
                double scale = -1.0 / Math.pow(2 * Math.PI * f, 2);
                re[k] *= scale;
                im[k] *= scale;
            }
        }
        for (int i = 0; i < nfft; i++) im[i] = -im[i];
        FusionMath.fft(re, im);
        double[] recovered = new double[nfft];
        for (int i = 0; i < nfft; i++) recovered[i] = re[i] / nfft;
        if (nfft == n) return recovered;
        for (int i = 0; i < n; i++) {
            double x = i * (nfft - 1) / (double) (n - 1);
            int j = Math.min(nfft - 2, (int) x);
            double u = x - j;
            out[i] = recovered[j] * (1 - u) + recovered[j + 1] * u;
        }
        return out;
    }

    private static double mean(double[] x) {
        double s = 0;
        for (double v : x) s += v;
        return x.length == 0 ? 0 : s / x.length;
    }

    public static double gainError(double measuredStepPa, double expectedStepPa) {
        if (Math.abs(expectedStepPa) < 1e-6) return Double.NaN;
        return measuredStepPa / expectedStepPa - 1.0;
    }
}
