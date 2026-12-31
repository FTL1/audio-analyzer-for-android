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

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * Pure-Java multi-channel analysis: Welch spectra, coherence, phase,
 * cross-correlation, differential / LMS cancellation, fused detection,
 * and harmonic-family grouping. No Android dependencies.
 */
public final class FusionMath {
    private FusionMath() {}

    public static final class Spectrum {
        public final double[] freqHz;
        public final double[] power;
        public final double[] db;
        public Spectrum(double[] freqHz, double[] power, double[] db) {
            this.freqHz = freqHz;
            this.power = power;
            this.db = db;
        }
    }

    public static final class PairResult {
        public double[] coherence;
        public double[] phaseRad;
        public double bestLagSec;
        public double bestCorr;
        public double lsScale;
        public double[] differential;
        public double[] lmsResidual;
        public double cancelDb;
    }

    public static final class Peak {
        public double freqHz;
        public double fusedDb;
        public boolean[] seenBy;
        public double meanCoherence;
    }

    public static final class HarmonicFamily {
        public double fundamentalHz;
        public double[] harmonicsHz;
        public boolean[] seenBy;
        public double meanCoherence;
        public double[] relativeAmpDb;
        public String artefactFlag; // TBD heuristic, never certainty
        public double confidence;
        public String badge = "";
        public double uncertaintyHz;
        public String zone = "";
    }

    public static int nextPow2(int n) {
        int p = 1;
        while (p < n) p <<= 1;
        return p;
    }

    public static void fft(double[] re, double[] im) {
        int n = re.length;
        if (n != im.length || (n & (n - 1)) != 0) {
            throw new IllegalArgumentException("FFT length must be a power of two");
        }
        int j = 0;
        for (int i = 1; i < n; i++) {
            int bit = n >> 1;
            for (; (j & bit) != 0; bit >>= 1) {
                j ^= bit;
            }
            j ^= bit;
            if (i < j) {
                double tr = re[i]; re[i] = re[j]; re[j] = tr;
                double ti = im[i]; im[i] = im[j]; im[j] = ti;
            }
        }
        for (int len = 2; len <= n; len <<= 1) {
            double ang = -2.0 * Math.PI / len;
            double wlenRe = Math.cos(ang);
            double wlenIm = Math.sin(ang);
            for (int i = 0; i < n; i += len) {
                double wRe = 1.0, wIm = 0.0;
                for (int k = 0; k < len / 2; k++) {
                    int u = i + k;
                    int v = i + k + len / 2;
                    double tRe = wRe * re[v] - wIm * im[v];
                    double tIm = wRe * im[v] + wIm * re[v];
                    re[v] = re[u] - tRe;
                    im[v] = im[u] - tIm;
                    re[u] += tRe;
                    im[u] += tIm;
                    double nWRe = wRe * wlenRe - wIm * wlenIm;
                    wIm = wRe * wlenIm + wIm * wlenRe;
                    wRe = nWRe;
                }
            }
        }
    }

    public static double[] hann(int n) {
        double[] w = new double[n];
        for (int i = 0; i < n; i++) {
            w[i] = 0.5 * (1.0 - Math.cos(2.0 * Math.PI * i / (n - 1.0)));
        }
        return w;
    }

    public static Spectrum welchPower(double[] x, double fs, int nfft) {
        nfft = nextPow2(nfft);
        int hop = Math.max(1, nfft / 2);
        double[] win = hann(nfft);
        double winPow = 0;
        for (double v : win) winPow += v * v;
        int bins = nfft / 2 + 1;
        double[] p = new double[bins];
        int segs = 0;
        double[] re = new double[nfft];
        double[] im = new double[nfft];
        for (int start = 0; start + nfft <= x.length; start += hop) {
            Arrays.fill(im, 0.0);
            for (int i = 0; i < nfft; i++) {
                re[i] = x[start + i] * win[i];
            }
            fft(re, im);
            for (int k = 0; k < bins; k++) {
                double mag2 = re[k] * re[k] + im[k] * im[k];
                if (k > 0 && k < nfft / 2) mag2 *= 2.0;
                p[k] += mag2;
            }
            segs++;
        }
        if (segs == 0) {
            Arrays.fill(re, 0.0);
            Arrays.fill(im, 0.0);
            int n = Math.min(nfft, x.length);
            for (int i = 0; i < n; i++) re[i] = x[i] * win[i];
            fft(re, im);
            for (int k = 0; k < bins; k++) {
                p[k] = re[k] * re[k] + im[k] * im[k];
            }
            segs = 1;
        }
        double scale = 1.0 / (segs * fs * winPow);
        double[] freq = new double[bins];
        double[] db = new double[bins];
        for (int k = 0; k < bins; k++) {
            p[k] *= scale;
            freq[k] = k * fs / nfft;
            db[k] = 10.0 * Math.log10(Math.max(p[k], 1e-30));
        }
        return new Spectrum(freq, p, db);
    }

    public static double[] dbAboveNoiseFloor(double[] db) {
        double[] copy = db.clone();
        Arrays.sort(copy);
        double floor = copy[copy.length / 2];
        double[] out = new double[db.length];
        for (int i = 0; i < db.length; i++) {
            out[i] = db[i] - floor;
        }
        return out;
    }

    public static PairResult pair(double[] a, double[] b, double fs, int nfft, boolean useLms) {
        nfft = nextPow2(nfft);
        int hop = Math.max(1, nfft / 2);
        double[] win = hann(nfft);
        int bins = nfft / 2 + 1;
        double[] pxx = new double[bins];
        double[] pyy = new double[bins];
        double[] pxyRe = new double[bins];
        double[] pxyIm = new double[bins];
        int segs = 0;
        double[] reA = new double[nfft], imA = new double[nfft];
        double[] reB = new double[nfft], imB = new double[nfft];
        int n = Math.min(a.length, b.length);
        for (int start = 0; start + nfft <= n; start += hop) {
            Arrays.fill(imA, 0.0);
            Arrays.fill(imB, 0.0);
            for (int i = 0; i < nfft; i++) {
                reA[i] = a[start + i] * win[i];
                reB[i] = b[start + i] * win[i];
            }
            fft(reA, imA);
            fft(reB, imB);
            for (int k = 0; k < bins; k++) {
                pxx[k] += reA[k] * reA[k] + imA[k] * imA[k];
                pyy[k] += reB[k] * reB[k] + imB[k] * imB[k];
                pxyRe[k] += reA[k] * reB[k] + imA[k] * imB[k];
                pxyIm[k] += imA[k] * reB[k] - reA[k] * imB[k];
            }
            segs++;
        }
        PairResult r = new PairResult();
        r.coherence = new double[bins];
        r.phaseRad = new double[bins];
        if (segs == 0) segs = 1;
        for (int k = 0; k < bins; k++) {
            double den = pxx[k] * pyy[k];
            double num = pxyRe[k] * pxyRe[k] + pxyIm[k] * pxyIm[k];
            r.coherence[k] = den > 0 ? Math.min(1.0, num / den) : 0;
            r.phaseRad[k] = Math.atan2(pxyIm[k], pxyRe[k]);
        }

        int maxLag = Math.min(n / 4, (int) Math.round(fs)); // up to 1 s
        double best = -Double.MAX_VALUE;
        int bestLag = 0;
        double normA = 0, normB = 0;
        for (int i = 0; i < n; i++) {
            normA += a[i] * a[i];
            normB += b[i] * b[i];
        }
        double denom = Math.sqrt(Math.max(normA, 1e-30) * Math.max(normB, 1e-30));
        for (int lag = -maxLag; lag <= maxLag; lag++) {
            double s = 0;
            int i0 = Math.max(0, -lag);
            int i1 = Math.min(n, n - lag);
            for (int i = i0; i < i1; i++) {
                s += a[i] * b[i + lag];
            }
            double c = s / denom;
            if (c > best) {
                best = c;
                bestLag = lag;
            }
        }
        r.bestCorr = best;
        r.bestLagSec = bestLag / fs;

        double num = 0, den = 0;
        for (int i = 0; i < n; i++) {
            num += a[i] * b[i];
            den += b[i] * b[i];
        }
        r.lsScale = den > 0 ? num / den : 0;
        r.differential = new double[n];
        for (int i = 0; i < n; i++) {
            r.differential[i] = a[i] - r.lsScale * b[i];
        }

        r.lmsResidual = new double[n];
        double w = 0;
        double mu = 0.05;
        double varB = den / Math.max(1, n);
        if (varB > 0) mu = 0.1 / (varB + 1e-12);
        for (int i = 0; i < n; i++) {
            double yhat = w * b[i];
            double e = a[i] - yhat;
            r.lmsResidual[i] = e;
            w += mu * e * b[i];
        }
        double[] residual = useLms ? r.lmsResidual : r.differential;
        r.cancelDb = cancellationDb(a, residual);
        return r;
    }

    public static double cancellationDb(double[] original, double[] residual) {
        double p0 = 0, p1 = 0;
        int n = Math.min(original.length, residual.length);
        for (int i = 0; i < n; i++) {
            p0 += original[i] * original[i];
            p1 += residual[i] * residual[i];
        }
        if (p1 <= 0) return 120;
        return 10.0 * Math.log10(Math.max(p0, 1e-30) / p1);
    }

    public static double[] fusedScoreDb(double[][] channelDb, double[][] coherenceToRef) {
        int ch = channelDb.length;
        int bins = channelDb[0].length;
        double[][] snr = new double[ch][bins];
        for (int c = 0; c < ch; c++) {
            snr[c] = dbAboveNoiseFloor(channelDb[c]);
        }
        double[] fused = new double[bins];
        for (int k = 0; k < bins; k++) {
            double logSum = 0;
            int used = 0;
            double cohSum = 0;
            int cohN = 0;
            for (int c = 0; c < ch; c++) {
                double snrLin = Math.pow(10.0, snr[c][k] / 10.0);
                logSum += Math.log(Math.max(snrLin, 1e-12));
                used++;
                if (coherenceToRef != null && c < coherenceToRef.length && coherenceToRef[c] != null) {
                    cohSum += coherenceToRef[c][k];
                    cohN++;
                }
            }
            double geo = Math.exp(logSum / Math.max(1, used));
            double coh = cohN > 0 ? cohSum / cohN : 1.0;
            double score = geo * (0.35 + 0.65 * coh);
            fused[k] = 10.0 * Math.log10(Math.max(score, 1e-12));
        }
        return fused;
    }

    public static List<Peak> pickPeaks(double[] fusedDb, double[] freqHz, double[][] channelDb,
                                       double[][] coherence, double minHz, double threshDb) {
        List<Peak> peaks = new ArrayList<>();
        for (int k = 2; k < fusedDb.length - 2; k++) {
            if (freqHz[k] < minHz) continue;
            if (fusedDb[k] < threshDb) continue;
            if (fusedDb[k] >= fusedDb[k - 1] && fusedDb[k] >= fusedDb[k + 1]
                    && fusedDb[k] > fusedDb[k - 2] && fusedDb[k] > fusedDb[k + 2]) {
                Peak p = new Peak();
                p.freqHz = freqHz[k];
                p.fusedDb = fusedDb[k];
                p.seenBy = new boolean[channelDb.length];
                double coh = 0;
                int cn = 0;
                for (int c = 0; c < channelDb.length; c++) {
                    double[] rel = dbAboveNoiseFloor(channelDb[c]);
                    p.seenBy[c] = rel[k] >= 6.0;
                    if (coherence != null && c < coherence.length && coherence[c] != null) {
                        coh += coherence[c][k];
                        cn++;
                    }
                }
                p.meanCoherence = cn > 0 ? coh / cn : 0;
                peaks.add(p);
            }
        }
        return peaks;
    }

    public static List<HarmonicFamily> groupHarmonics(List<Peak> peaks, int nChannels, double tolFrac) {
        List<Peak> remaining = new ArrayList<>(peaks);
        Collections.sort(remaining, new Comparator<Peak>() {
            @Override
            public int compare(Peak a, Peak b) {
                return Double.compare(a.freqHz, b.freqHz);
            }
        });
        List<HarmonicFamily> families = new ArrayList<>();
        boolean[] used = new boolean[remaining.size()];
        for (int i = 0; i < remaining.size(); i++) {
            if (used[i]) continue;
            Peak seed = remaining.get(i);
            double f0 = seed.freqHz;
            // Prefer a sub-harmonic if a lower peak sits near f0/2 or f0/3.
            for (int d = 2; d <= 3; d++) {
                double cand = seed.freqHz / d;
                for (int j = 0; j < i; j++) {
                    if (Math.abs(remaining.get(j).freqHz - cand) <= Math.max(0.15, tolFrac * cand)) {
                        f0 = remaining.get(j).freqHz;
                    }
                }
            }
            List<Integer> members = new ArrayList<>();
            for (int j = 0; j < remaining.size(); j++) {
                if (used[j]) continue;
                double f = remaining.get(j).freqHz;
                double ratio = f / f0;
                int k = (int) Math.round(ratio);
                if (k >= 1 && Math.abs(f - k * f0) <= Math.max(0.2, tolFrac * f)) {
                    members.add(j);
                }
            }
            if (members.size() < 2 && seed.fusedDb < 12) {
                continue;
            }
            HarmonicFamily fam = new HarmonicFamily();
            fam.fundamentalHz = f0;
            fam.harmonicsHz = new double[members.size()];
            fam.relativeAmpDb = new double[members.size()];
            fam.seenBy = new boolean[nChannels];
            double coh = 0;
            for (int m = 0; m < members.size(); m++) {
                Peak p = remaining.get(members.get(m));
                used[members.get(m)] = true;
                fam.harmonicsHz[m] = p.freqHz;
                fam.relativeAmpDb[m] = p.fusedDb;
                coh += p.meanCoherence;
                for (int c = 0; c < nChannels; c++) {
                    fam.seenBy[c] |= p.seenBy[c];
                }
            }
            fam.meanCoherence = members.isEmpty() ? 0 : coh / members.size();
            fam.artefactFlag = artefactHeuristic(f0);
            families.add(fam);
        }
        return families;
    }

    public static String artefactHeuristic(double f0) {
        for (int k = 1; k <= 8; k++) {
            if (Math.abs(f0 - 50.0 * k) < 0.8) {
                return "TBD heuristic: possible 50 Hz mains multiple";
            }
            if (Math.abs(f0 - 60.0 * k) < 0.8) {
                return "TBD heuristic: possible 60 Hz mains multiple";
            }
        }
        if (f0 >= 140 && f0 <= 220) {
            return "TBD heuristic: possible device vibration motor / fan";
        }
        return "";
    }

    public static String formatFamily(HarmonicFamily fam, String[] channelNames) {
        StringBuilder sb = new StringBuilder();
        sb.append(String.format(Locale.US, "f0=%.2f Hz  %s  conf=%.2f  ±%.3f Hz  zone=%s  coh=%.2f  harm=",
                fam.fundamentalHz, fam.badge == null ? "" : fam.badge, fam.confidence, fam.uncertaintyHz,
                fam.zone == null ? "" : fam.zone, fam.meanCoherence));
        for (int i = 0; i < fam.harmonicsHz.length; i++) {
            if (i > 0) sb.append(',');
            sb.append(String.format(Locale.US, "%.2f", fam.harmonicsHz[i]));
        }
        sb.append("  sensors=");
        boolean first = true;
        for (int c = 0; c < fam.seenBy.length; c++) {
            if (!fam.seenBy[c]) continue;
            if (!first) sb.append(',');
            sb.append(channelNames != null && c < channelNames.length ? channelNames[c] : ("ch" + c));
            first = false;
        }
        if (fam.artefactFlag != null && fam.artefactFlag.length() > 0) {
            sb.append("  [").append(fam.artefactFlag).append(']');
        }
        return sb.toString();
    }

    /** Windowed-sinc low-pass then integer decimation. */
    public static double[] decimate(double[] x, int factor, double cutoffFrac) {
        if (factor <= 1) return x.clone();
        int taps = 63;
        double[] h = new double[taps];
        int mid = taps / 2;
        double fc = cutoffFrac; // cycles/sample, e.g. 0.45/factor
        double sum = 0;
        for (int i = 0; i < taps; i++) {
            int n = i - mid;
            double sinc = n == 0 ? 2 * fc : Math.sin(2 * Math.PI * fc * n) / (Math.PI * n);
            double win = 0.54 - 0.46 * Math.cos(2 * Math.PI * i / (taps - 1));
            h[i] = sinc * win;
            sum += h[i];
        }
        for (int i = 0; i < taps; i++) h[i] /= sum;
        int outLen = x.length / factor;
        double[] y = new double[outLen];
        for (int i = 0; i < outLen; i++) {
            int center = i * factor;
            double acc = 0;
            for (int k = 0; k < taps; k++) {
                int idx = center + k - mid;
                if (idx >= 0 && idx < x.length) acc += h[k] * x[idx];
            }
            y[i] = acc;
        }
        return y;
    }
}
