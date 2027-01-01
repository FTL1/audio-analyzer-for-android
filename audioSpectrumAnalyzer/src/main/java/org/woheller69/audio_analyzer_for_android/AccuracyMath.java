/* Copyright 2026 Clay Lambert / FTL1 fork contributors
 *
 * TDOA multilateration covariance / Cramer-Rao style accuracy.
 */
package org.woheller69.audio_analyzer_for_android;

/**
 * Expected source-localization accuracy from geometry, timing, position,
 * and channel quality. Pure Java for unit tests and the leader phone.
 */
public final class AccuracyMath {
    private AccuracyMath() {}

    public static final class Estimate {
        public double sigmaXM;
        public double sigmaYM;
        public double rho;
        public double expectedM;
        public double semiMajor1M;
        public double semiMinor1M;
        public double semiMajor95M;
        public double semiMinor95M;
        public double angleDeg;
        public String note = "";
    }

    public static final class Device {
        public double x, y;
        public double timingSigmaSec;
        public double positionSigmaM;
        public double snr;
        public double coherence;
    }

    /** Timing sigma inflated when SNR or coherence is poor. */
    public static double effectiveTimingSigma(Device d, double freqHz) {
        double snr = Math.max(d.snr, 1.0);
        double coh = Math.max(0.05, Math.min(1.0, d.coherence <= 0 ? 0.5 : d.coherence));
        double fromSnr = 1.0 / (2.0 * Math.PI * Math.max(freqHz, 1.0) * Math.sqrt(2.0 * snr) * coh);
        return Math.sqrt(d.timingSigmaSec * d.timingSigmaSec + fromSnr * fromSnr);
    }

    public static Estimate estimate(Device[] devices, double sourceX, double sourceY, double speed, double freqHz) {
        Estimate out = new Estimate();
        if (devices == null || devices.length < 3) {
            out.expectedM = Double.POSITIVE_INFINITY;
            out.note = "Need at least 3 devices for a 2D covariance.";
            return out;
        }
        int m = devices.length - 1;
        double[][] h = new double[m][2];
        double[] sigma = new double[devices.length];
        for (int i = 0; i < devices.length; i++) {
            sigma[i] = effectiveTimingSigma(devices[i], freqHz);
            // Position uncertainty projected into range, converted to time.
            double rangeSigma = devices[i].positionSigmaM / Math.max(speed, 1.0);
            sigma[i] = Math.sqrt(sigma[i] * sigma[i] + rangeSigma * rangeSigma);
        }
        double r0 = Math.hypot(sourceX - devices[0].x, sourceY - devices[0].y);
        if (r0 < 0.2) r0 = 0.2;
        for (int i = 1; i < devices.length; i++) {
            double ri = Math.hypot(sourceX - devices[i].x, sourceY - devices[i].y);
            if (ri < 0.2) ri = 0.2;
            h[i - 1][0] = ((sourceX - devices[i].x) / ri - (sourceX - devices[0].x) / r0) / speed;
            h[i - 1][1] = ((sourceY - devices[i].y) / ri - (sourceY - devices[0].y) / r0) / speed;
        }
        // R_ij = sigma_i^2 + sigma_0^2 on diagonal for tdoa vs ref, cov = sigma_0^2 off diagonal.
        double[][] r = new double[m][m];
        for (int i = 0; i < m; i++) {
            for (int j = 0; j < m; j++) {
                r[i][j] = sigma[0] * sigma[0];
                if (i == j) r[i][j] += sigma[i + 1] * sigma[i + 1];
            }
        }
        double[][] rinv = invert(r);
        if (rinv == null) {
            out.expectedM = Double.POSITIVE_INFINITY;
            out.note = "Timing covariance was singular.";
            return out;
        }
        // Fisher = H^T Rinv H
        double f00 = 0, f01 = 0, f11 = 0;
        for (int i = 0; i < m; i++) {
            double rh0 = rinv[i][0] * h[0][0];
            // compute H^T Rinv H properly
        }
        double[][] htR = new double[2][m];
        for (int a = 0; a < 2; a++) {
            for (int j = 0; j < m; j++) {
                double s = 0;
                for (int i = 0; i < m; i++) s += h[i][a] * rinv[i][j];
                htR[a][j] = s;
            }
        }
        for (int j = 0; j < m; j++) {
            f00 += htR[0][j] * h[j][0];
            f01 += htR[0][j] * h[j][1];
            f11 += htR[1][j] * h[j][1];
        }
        double det = f00 * f11 - f01 * f01;
        if (det <= 1e-18) {
            out.expectedM = Double.POSITIVE_INFINITY;
            out.note = "Geometry is degenerate.";
            return out;
        }
        double c00 = f11 / det;
        double c11 = f00 / det;
        double c01 = -f01 / det;
        out.sigmaXM = Math.sqrt(Math.max(0, c00));
        out.sigmaYM = Math.sqrt(Math.max(0, c11));
        out.rho = (out.sigmaXM > 0 && out.sigmaYM > 0) ? c01 / (out.sigmaXM * out.sigmaYM) : 0;
        out.expectedM = Math.sqrt(Math.max(0, c00 + c11));
        double trace = c00 + c11;
        double disc = Math.sqrt(Math.max(0, (c00 - c11) * (c00 - c11) + 4 * c01 * c01));
        double l1 = 0.5 * (trace + disc);
        double l2 = 0.5 * (trace - disc);
        out.semiMajor1M = Math.sqrt(Math.max(0, l1));
        out.semiMinor1M = Math.sqrt(Math.max(0, l2));
        double k95 = Math.sqrt(5.991); // chi-square 2 dof, 95%
        out.semiMajor95M = out.semiMajor1M * k95;
        out.semiMinor95M = out.semiMinor1M * k95;
        out.angleDeg = Math.toDegrees(0.5 * Math.atan2(2 * c01, c00 - c11));
        out.note = "Cramer-Rao covariance of TDOA multilateration.";
        return out;
    }

    public static final class Bearing {
        public double bearingDeg;
        public double sigma1Deg;
        public double sigma95Deg;
        public boolean farFieldOnly;
    }

    public static final class Tone {
        public double sigmaHz;
        public double sigmaHzOneDevice;
        public int combinedSensors;
    }

    public static final class Detection {
        public String band;
        public double freqHz;
        public double pd;
        public double pfa;
        public double score;
    }

    public static Bearing bearing(Device[] devices, double sourceX, double sourceY, Estimate pos) {
        Bearing b = new Bearing();
        double cx = 0, cy = 0, aperture = 0;
        for (Device d : devices) { cx += d.x; cy += d.y; }
        cx /= devices.length; cy /= devices.length;
        for (Device d : devices) aperture = Math.max(aperture, Math.hypot(d.x - cx, d.y - cy));
        double dx = sourceX - cx, dy = sourceY - cy;
        double range = Math.hypot(dx, dy);
        b.bearingDeg = Math.toDegrees(Math.atan2(dy, dx));
        double cross = crossRangeSigma(pos, dx / Math.max(range, 0.5), dy / Math.max(range, 0.5));
        b.sigma1Deg = Math.toDegrees(Math.atan2(cross, Math.max(range, 0.5)));
        b.sigma95Deg = 1.96 * b.sigma1Deg;
        b.farFieldOnly = range > 8 * Math.max(aperture, 1) || (pos != null && pos.expectedM > 0.5 * range);
        return b;
    }

    private static double crossRangeSigma(Estimate pos, double ux, double uy) {
        if (pos == null || !Double.isFinite(pos.sigmaXM)) return 1e3;
        // Unit vector perpendicular to the line of sight.
        double px = -uy, py = ux;
        double var = px * px * pos.sigmaXM * pos.sigmaXM + py * py * pos.sigmaYM * pos.sigmaYM
                + 2 * px * py * pos.rho * pos.sigmaXM * pos.sigmaYM;
        return Math.sqrt(Math.max(var, 0));
    }

    /** Frequency CRLB for a tone, tightened by combining independent device/sensor looks. */
    public static Tone tone(double freqHz, double sampleRateHz, int window, double snr, int devices, int sensorsEach) {
        Tone t = new Tone();
        int n = Math.max(window, 16);
        double snrLin = Math.max(snr, 1.0);
        // Approximate CRLB for a single complex tone in noise.
        double sigma1 = sampleRateHz / (Math.PI * n * Math.sqrt(Math.max(snrLin * n / 6.0, 1e-6)));
        int combined = Math.max(1, devices) * Math.max(1, sensorsEach);
        t.sigmaHzOneDevice = sigma1;
        t.combinedSensors = combined;
        t.sigmaHz = sigma1 / Math.sqrt(combined);
        return t;
    }

    public static Detection detection(String band, double freqHz, double snr, int devices) {
        Detection d = new Detection();
        d.band = band;
        d.freqHz = freqHz;
        d.pfa = 0.01;
        double combined = Math.max(snr, 0) * Math.max(devices, 1);
        // Energy-detector style score: higher combined SNR raises Pd at fixed Pfa.
        d.pd = 1.0 - Math.exp(-combined / 12.0);
        if (d.pd > 0.999) d.pd = 0.999;
        d.score = d.pd * (1.0 - d.pfa);
        return d;
    }

    public static String bandName(double freqHz) {
        if (freqHz < 20) return "infrasound";
        if (freqHz < 200) return "low-audio";
        if (freqHz < 2000) return "mid-audio";
        return "high-audio";
    }

    public static final class Suggestion {
        public double x, y;
        public Estimate withNext;
        public Estimate withNext2;
    }

    /** Best next phone spot on a ring around the array, then a second spot given the first. */
    public static Suggestion suggest(Device[] devices, double sourceX, double sourceY, double speed, double freqHz) {
        Suggestion s = new Suggestion();
        Device proto = devices[devices.length - 1];
        double cx = 0, cy = 0;
        for (Device d : devices) { cx += d.x; cy += d.y; }
        cx /= devices.length; cy /= devices.length;
        double best = Double.POSITIVE_INFINITY;
        double bx = cx + 8, by = cy;
        for (int k = 0; k < 36; k++) {
            double ang = Math.toRadians(k * 10);
            for (double rad : new double[] {6, 10, 14}) {
                double x = cx + rad * Math.cos(ang);
                double y = cy + rad * Math.sin(ang);
                Device[] next = append(devices, copyAt(proto, x, y));
                Estimate e = estimate(next, sourceX, sourceY, speed, freqHz);
                if (e.expectedM < best) {
                    best = e.expectedM;
                    bx = x; by = y;
                    s.withNext = e;
                }
            }
        }
        s.x = bx; s.y = by;
        Device[] one = append(devices, copyAt(proto, bx, by));
        double best2 = Double.POSITIVE_INFINITY;
        double cx2 = bx, cy2 = by;
        for (int k = 0; k < 36; k++) {
            double ang = Math.toRadians(k * 10);
            double x = cx + 12 * Math.cos(ang);
            double y = cy + 12 * Math.sin(ang);
            Estimate e = estimate(append(one, copyAt(proto, x, y)), sourceX, sourceY, speed, freqHz);
            if (e.expectedM < best2) {
                best2 = e.expectedM;
                cx2 = x; cy2 = y;
                s.withNext2 = e;
            }
        }
        return s;
    }

    private static Device copyAt(Device p, double x, double y) {
        Device d = new Device();
        d.x = x; d.y = y;
        d.timingSigmaSec = p.timingSigmaSec;
        d.positionSigmaM = p.positionSigmaM;
        d.snr = p.snr;
        d.coherence = p.coherence;
        return d;
    }

    private static Device[] append(Device[] a, Device d) {
        Device[] n = new Device[a.length + 1];
        System.arraycopy(a, 0, n, 0, a.length);
        n[a.length] = d;
        return n;
    }

    private static double[][] invert(double[][] a) {
        int n = a.length;
        double[][] m = new double[n][2 * n];
        for (int i = 0; i < n; i++) {
            System.arraycopy(a[i], 0, m[i], 0, n);
            m[i][n + i] = 1;
        }
        for (int col = 0; col < n; col++) {
            int piv = col;
            for (int r = col + 1; r < n; r++) if (Math.abs(m[r][col]) > Math.abs(m[piv][col])) piv = r;
            if (Math.abs(m[piv][col]) < 1e-18) return null;
            double[] tmp = m[col]; m[col] = m[piv]; m[piv] = tmp;
            double div = m[col][col];
            for (int c = 0; c < 2 * n; c++) m[col][c] /= div;
            for (int r = 0; r < n; r++) {
                if (r == col) continue;
                double f = m[r][col];
                for (int c = 0; c < 2 * n; c++) m[r][c] -= f * m[col][c];
            }
        }
        double[][] inv = new double[n][n];
        for (int i = 0; i < n; i++) System.arraycopy(m[i], n, inv[i], 0, n);
        return inv;
    }
}
