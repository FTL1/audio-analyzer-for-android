package org.woheller69.audio_analyzer_for_android;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Band levels, relative mic response, and mic-versus-barometer checks.
 * Levels are relative. They are not absolute SPL.
 */
public final class ProbeBands {
    public static final String MIC_MAP =
            "Hardcoded UNPROCESSED index 0xf mapping from probe run 2:\n"
                    + "  ch0 = Mic1 bottom\n"
                    + "  ch1 = Mic2 rear camera bar\n"
                    + "  ch2 = Mic3 top edge\n"
                    + "  ch3 = duplicate of ch0\n"
                    + "Built-in mics are 48 kHz only. All mic tests use UNPROCESSED.\n";

    private ProbeBands() {}

    public static final class Band {
        public final double loHz;
        public final double hiHz;
        public final String label;
        Band(double loHz, double hiHz, String label) {
            this.loHz = loHz;
            this.hiHz = hiHz;
            this.label = label;
        }
    }

    /** Log bands from 0.1 Hz to 20 Hz, then 1/3-octave bands from 20 Hz through 24 kHz. */
    public static List<Band> analysisBands() {
        List<Band> bands = new ArrayList<>();
        double[] edges = {0.1, 0.2, 0.5, 1, 2, 5, 10, 20};
        for (int i = 0; i < edges.length - 1; i++) {
            bands.add(new Band(edges[i], edges[i + 1],
                    String.format(Locale.US, "%.1f-%.1f Hz", edges[i], edges[i + 1])));
        }
        double f = 20.0;
        double ratio = Math.pow(2.0, 1.0 / 3.0);
        while (f < 24000) {
            double hi = Math.min(24000, f * ratio);
            bands.add(new Band(f, hi, String.format(Locale.US, "1/3 oct %.0f-%.0f Hz", f, hi)));
            f = hi;
        }
        return bands;
    }

    public static List<Band> infraBands() {
        List<Band> bands = new ArrayList<>();
        double[] edges = {0.1, 0.2, 0.5, 1, 2, 5, 10, 20};
        for (int i = 0; i < edges.length - 1; i++) {
            bands.add(new Band(edges[i], edges[i + 1],
                    String.format(Locale.US, "%.1f-%.1f Hz", edges[i], edges[i + 1])));
        }
        return bands;
    }

    public static double[] channel(short[] interleaved, int channel, int channels) {
        int ch = Math.max(1, channels);
        int frames = interleaved.length / ch;
        double[] out = new double[frames];
        for (int i = 0; i < frames; i++) out[i] = interleaved[i * ch + channel];
        return out;
    }

    /** Band RMS from a Welch spectrum. Low bands are measured after decimation. */
    public static double bandRms(double[] x, double fs, double loHz, double hiHz) {
        if (x == null || x.length < 16 || fs <= 0) return 0;
        if (hiHz <= 25 && fs > 200) {
            int factor = Math.max(2, (int) Math.round(fs / 100.0));
            return bandRms(decimate(x, factor), fs / factor, loHz, hiHz);
        }
        int nfft = FusionMath.nextPow2(Math.min(x.length, fs < 1000 ? 2048 : 8192));
        if (nfft > x.length) nfft = FusionMath.nextPow2(x.length) / 2;
        if (nfft < 16) nfft = 16;
        FusionMath.Spectrum sp = FusionMath.welchPower(x, fs, nfft);
        double power = 0;
        int n = 0;
        for (int k = 0; k < sp.freqHz.length; k++) {
            if (sp.freqHz[k] >= loHz && sp.freqHz[k] < hiHz) {
                power += sp.power[k];
                n++;
            }
        }
        if (n == 0) {
            int best = 0;
            double mid = 0.5 * (loHz + hiHz);
            for (int k = 1; k < sp.freqHz.length; k++) {
                if (Math.abs(sp.freqHz[k] - mid) < Math.abs(sp.freqHz[best] - mid)) best = k;
            }
            return Math.sqrt(Math.max(0, sp.power[best]));
        }
        return Math.sqrt(Math.max(0, power));
    }

    static double[] decimate(double[] x, int factor) {
        int n = x.length / factor;
        double[] out = new double[Math.max(1, n)];
        for (int i = 0; i < n; i++) {
            double sum = 0;
            for (int k = 0; k < factor; k++) sum += x[i * factor + k];
            out[i] = sum / factor;
        }
        return out;
    }

    public static double dbFs(double rms) {
        return 20.0 * Math.log10(Math.max(rms, 1e-9) / 32768.0);
    }

    public static String noiseReport(short[] pcm, int channels, int sampleRate) {
        StringBuilder sb = new StringBuilder("Noise floor, about 10 s quiet, UNPROCESSED.\n");
        sb.append("Levels are dB re full scale, not absolute SPL.\n");
        int use = Math.min(3, channels);
        List<Band> bands = analysisBands();
        for (int c = 0; c < use; c++) {
            double[] x = channel(pcm, c, channels);
            sb.append("ch").append(c).append(' ').append(micName(c)).append('\n');
            for (Band b : bands) {
                if (b.loHz >= sampleRate * 0.5) break;
                double rms = bandRms(x, sampleRate, b.loHz, Math.min(b.hiHz, sampleRate * 0.49));
                sb.append(String.format(Locale.US, "  %s  %.1f dBFS\n", b.label, dbFs(rms)));
            }
        }
        return sb.toString();
    }

    public static String sweepReport(short[] pcm, int channels, int sampleRate, short[] noise, int noiseChannels) {
        StringBuilder sb = new StringBuilder("Sweep response, relative among ch0-ch2, not absolute SPL.\n");
        sb.append("The app accepts any loud broadband sweep. Play the 20 Hz-24 kHz log sweep from a computer speaker.\n");
        int use = Math.min(3, channels);
        List<Band> bands = analysisBands();
        double[][] level = new double[use][bands.size()];
        double[][] noiseDb = new double[use][bands.size()];
        for (int c = 0; c < use; c++) {
            double[] x = channel(pcm, c, channels);
            double[] n = noise == null ? null : channel(noise, c, Math.max(1, noiseChannels));
            for (int i = 0; i < bands.size(); i++) {
                Band b = bands.get(i);
                if (b.loHz >= sampleRate * 0.5) {
                    level[c][i] = Double.NaN;
                    continue;
                }
                level[c][i] = dbFs(bandRms(x, sampleRate, b.loHz, Math.min(b.hiHz, sampleRate * 0.49)));
                noiseDb[c][i] = n == null ? -120 : dbFs(bandRms(n, sampleRate, b.loHz, Math.min(b.hiHz, sampleRate * 0.49)));
            }
        }
        for (int i = 0; i < bands.size(); i++) {
            if (Double.isNaN(level[0][i])) break;
            double mean = 0;
            for (int c = 0; c < use; c++) mean += level[c][i];
            mean /= use;
            sb.append(bands.get(i).label);
            for (int c = 0; c < use; c++) {
                sb.append(String.format(Locale.US, "  ch%d %+.1f dB", c, level[c][i] - mean));
            }
            sb.append('\n');
        }
        for (int c = 0; c < use; c++) {
            double lowest = Double.NaN;
            for (int i = 0; i < bands.size(); i++) {
                if (Double.isNaN(level[c][i])) break;
                if (level[c][i] > noiseDb[c][i] + 6.0) {
                    lowest = bands.get(i).loHz;
                    break;
                }
            }
            sb.append(String.format(Locale.US, "ch%d lowest band above noise floor by 6 dB: %s\n",
                    c, Double.isNaN(lowest) ? "none" : String.format(Locale.US, "%.1f Hz", lowest)));
        }
        return sb.toString();
    }

    public static String micName(int channel) {
        if (channel == 0) return "Mic1 bottom";
        if (channel == 1) return "Mic2 rear camera bar";
        if (channel == 2) return "Mic3 top edge";
        if (channel == 3) return "duplicate of ch0";
        return "extra channel";
    }

    /** Resample by linear interpolation onto a uniform grid. */
    public static double[] resample(double[] x, double[] tSec, double fs) {
        if (x.length == 0 || tSec.length != x.length) return new double[0];
        double t0 = tSec[0];
        double t1 = tSec[tSec.length - 1];
        int n = Math.max(2, (int) Math.round((t1 - t0) * fs) + 1);
        double[] out = new double[n];
        int j = 0;
        for (int i = 0; i < n; i++) {
            double t = t0 + i / fs;
            while (j + 1 < tSec.length - 1 && tSec[j + 1] < t) j++;
            double ta = tSec[j];
            double tb = tSec[Math.min(j + 1, tSec.length - 1)];
            double a = x[j];
            double b = x[Math.min(j + 1, x.length - 1)];
            double u = tb > ta ? (t - ta) / (tb - ta) : 0;
            out[i] = a + u * (b - a);
        }
        return out;
    }

    public static double coherence(double[] a, double[] b, double fs, double loHz, double hiHz) {
        int n = Math.min(a.length, b.length);
        if (n < 32) return 0;
        int nfft = FusionMath.nextPow2(Math.min(n, 512));
        double[] aa = new double[n];
        double[] bb = new double[n];
        System.arraycopy(a, 0, aa, 0, n);
        System.arraycopy(b, 0, bb, 0, n);
        FusionMath.PairResult pair = FusionMath.pair(aa, bb, fs, nfft, false);
        double sum = 0;
        int count = 0;
        FusionMath.Spectrum sp = FusionMath.welchPower(aa, fs, nfft);
        for (int k = 0; k < pair.coherence.length && k < sp.freqHz.length; k++) {
            if (sp.freqHz[k] >= loHz && sp.freqHz[k] <= hiHz) {
                sum += pair.coherence[k];
                count++;
            }
        }
        return count == 0 ? 0 : sum / count;
    }
}
