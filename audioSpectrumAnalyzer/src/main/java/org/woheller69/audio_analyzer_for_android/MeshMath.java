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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Cross-device sensor mesh. Each phone contributes every enabled channel.
 * Localization weights TDOA by SNR, cross-device coherence, and timing uncertainty.
 */
public final class MeshMath {
    private MeshMath() {}

    public static final class ChannelObs {
        public String deviceId;
        public String channel;
        public double[] samples;
        public double sampleRateHz;
        public double timingUncertaintySec;
    }

    public static final class DeviceScore {
        public String deviceId;
        public double fusedScore;
        public int sensorsSeeing;
    }

    public static final class MeshResult {
        public SyncMath.Fix fix;
        public double meshConfidence;
        public String badge;
        public int devicesSeeing;
        public int sensorsSeeing;
        public String contributors;
        public String legend;
        public List<DeviceScore> deviceScores = new ArrayList<>();
        public Map<String, Double> coherenceByChannel = new LinkedHashMap<>();
    }

    public static double speedOfSound(double tempC) {
        return 331.3 * Math.sqrt(1.0 + tempC / 273.15);
    }

    public static double bandSnr(double[] x, double fs, double freqHz) {
        if (x == null || x.length < 16 || fs <= 0) return 0;
        int n = FusionMath.nextPow2(Math.min(x.length, 1024));
        if (n > x.length) n /= 2;
        if (n < 16) return 0;
        double[] re = new double[n];
        double[] im = new double[n];
        for (int i = 0; i < n; i++) {
            double w = 0.5 - 0.5 * Math.cos(2 * Math.PI * i / (n - 1));
            re[i] = x[i] * w;
        }
        FusionMath.fft(re, im);
        int bin = (int) Math.round(freqHz * n / fs);
        if (bin < 1) bin = 1;
        if (bin >= n / 2) bin = n / 2 - 1;
        double sig = 0;
        for (int k = Math.max(1, bin - 1); k <= Math.min(n / 2 - 1, bin + 1); k++) {
            sig += re[k] * re[k] + im[k] * im[k];
        }
        double noise = 0;
        int nn = 0;
        for (int k = 1; k < n / 2; k++) {
            if (Math.abs(k - bin) <= 3) continue;
            noise += re[k] * re[k] + im[k] * im[k];
            nn++;
        }
        if (nn == 0 || noise <= 0) return 0;
        return sig / (noise / nn);
    }

    public static double coherence(double[] a, double[] b, double fs, double freqHz) {
        int n = Math.min(a.length, b.length);
        n = FusionMath.nextPow2(Math.min(n, 512));
        if (n > a.length || n > b.length) n /= 2;
        if (n < 16) return 0;
        double[] ar = new double[n], ai = new double[n];
        double[] br = new double[n], bi = new double[n];
        System.arraycopy(a, 0, ar, 0, n);
        System.arraycopy(b, 0, br, 0, n);
        FusionMath.fft(ar, ai);
        FusionMath.fft(br, bi);
        int bin = (int) Math.round(freqHz * n / fs);
        if (bin < 1) bin = 1;
        if (bin >= n / 2) return 0;
        double crossRe = 0, crossIm = 0, pa = 0, pb = 0;
        for (int k = Math.max(1, bin - 1); k <= Math.min(n / 2 - 1, bin + 1); k++) {
            crossRe += ar[k] * br[k] + ai[k] * bi[k];
            crossIm += ar[k] * bi[k] - ai[k] * br[k];
            pa += ar[k] * ar[k] + ai[k] * ai[k];
            pb += br[k] * br[k] + bi[k] * bi[k];
        }
        double den = pa * pb;
        if (den <= 0) return 0;
        return (crossRe * crossRe + crossIm * crossIm) / den;
    }

    public static double[] bandpass(double[] x, double fs, double freqHz, double halfWidthHz) {
        int n = FusionMath.nextPow2(x.length);
        double[] re = new double[n];
        double[] im = new double[n];
        System.arraycopy(x, 0, re, 0, x.length);
        FusionMath.fft(re, im);
        for (int k = 0; k < n; k++) {
            int kk = k <= n / 2 ? k : n - k;
            double f = kk * fs / n;
            if (Math.abs(f - freqHz) > halfWidthHz) {
                re[k] = 0;
                im[k] = 0;
            }
        }
        for (int k = 0; k < n; k++) im[k] = -im[k];
        FusionMath.fft(re, im);
        double[] y = new double[x.length];
        for (int i = 0; i < x.length; i++) y[i] = re[i] / n;
        return y;
    }

    /**
     * Localize using every channel type that at least two devices see coherently.
     * phones[i] corresponds to deviceIds[i]. Reference device is index 0.
     */
    public static MeshResult localize(SyncMath.Vec2[] phones, String[] deviceIds,
                                      ChannelObs[] obs, double familyHz, double speed,
                                      boolean micOnly) {
        MeshResult out = new MeshResult();
        if (phones == null || phones.length < 2 || obs == null) {
            out.fix = new SyncMath.Fix();
            out.fix.confidence = "low";
            out.badge = "low";
            out.legend = "Need at least two phones.";
            return out;
        }
        Map<String, List<ChannelObs>> byChannel = new LinkedHashMap<>();
        for (ChannelObs o : obs) {
            if (o == null || o.samples == null) continue;
            if (micOnly && !"mic".equals(o.channel) && !"mic_r".equals(o.channel)) continue;
            if (!byChannel.containsKey(o.channel)) byChannel.put(o.channel, new ArrayList<ChannelObs>());
            byChannel.get(o.channel).add(o);
        }

        double[] tdoaSum = new double[phones.length];
        double[] weightSum = new double[phones.length];
        StringBuilder contrib = new StringBuilder();
        int devicesMask = 0;
        int sensorsSeeing = 0;

        for (Map.Entry<String, List<ChannelObs>> e : byChannel.entrySet()) {
            String channel = e.getKey();
            List<ChannelObs> list = e.getValue();
            ChannelObs ref = find(list, deviceIds[0]);
            if (ref == null) continue;
            double refSnr = bandSnr(ref.samples, ref.sampleRateHz, familyHz);
            double cohAcc = 0;
            int cohN = 0;
            boolean channelUsed = false;
            for (int i = 1; i < deviceIds.length; i++) {
                ChannelObs other = find(list, deviceIds[i]);
                if (other == null) continue;
                double snr = bandSnr(other.samples, other.sampleRateHz, familyHz);
                double coh = coherence(ref.samples, other.samples, ref.sampleRateHz, familyHz);
                cohAcc += coh;
                cohN++;
                if (snr < 4 || refSnr < 4 || coh < 0.25) continue;
                double[] a = bandpass(ref.samples, ref.sampleRateHz, familyHz, Math.max(2, familyHz * 0.15));
                double[] b = bandpass(other.samples, other.sampleRateHz, familyHz, Math.max(2, familyHz * 0.15));
                double lag = SyncMath.tdoaSeconds(a, b, ref.sampleRateHz);
                double timing = Math.max(1e-6, ref.timingUncertaintySec + other.timingUncertaintySec);
                double w = (Math.min(snr, refSnr) * coh) / timing;
                tdoaSum[i] += w * lag;
                weightSum[i] += w;
                channelUsed = true;
                devicesMask |= (1 << i) | 1;
                if (contrib.length() > 0) contrib.append(", ");
                contrib.append(deviceIds[i]).append('/').append(channel);
            }
            if (cohN > 0) out.coherenceByChannel.put(channel, cohAcc / cohN);
            if (channelUsed) {
                sensorsSeeing++;
                if (contrib.indexOf(deviceIds[0] + "/" + channel) < 0) {
                    if (contrib.length() > 0) contrib.append(", ");
                    contrib.append(deviceIds[0]).append('/').append(channel);
                }
            }
        }

        double[] tdoa = new double[phones.length];
        for (int i = 1; i < phones.length; i++) {
            tdoa[i] = weightSum[i] > 0 ? tdoaSum[i] / weightSum[i] : 0;
        }
        out.fix = SyncMath.multilaterate(phones, tdoa, speed);
        int devicesSeeing = Integer.bitCount(devicesMask);
        out.devicesSeeing = devicesSeeing;
        out.sensorsSeeing = sensorsSeeing;
        out.contributors = contrib.length() == 0 ? "none" : contrib.toString();
        double cover = phones.length == 0 ? 0 : devicesSeeing / (double) phones.length;
        out.meshConfidence = Math.max(0, Math.min(1, 0.45 * cover + 0.15 * Math.min(sensorsSeeing, 3) / 3.0
                + (out.fix.confidence.equals("high") ? 0.25 : out.fix.confidence.equals("medium") ? 0.12 : 0)));
        if (out.fix.hyperbolaOnly || devicesSeeing < 3 || sensorsSeeing == 0) {
            out.badge = "low";
            out.fix.confidence = "low";
        } else if (out.meshConfidence >= 0.7 && out.fix.uncertaintyM < 8) {
            out.badge = "high";
        } else if (out.meshConfidence >= 0.4) {
            out.badge = "medium";
        } else {
            out.badge = "low";
        }
        out.legend = String.format(Locale.US,
                "Mesh %s: %d devices, %d sensor types. Contributors: %s. Uncertainty %.1f m. Low confidence is a region, not a pinpoint.",
                out.badge, devicesSeeing, sensorsSeeing, out.contributors, out.fix.uncertaintyM);

        for (String id : deviceIds) {
            DeviceScore ds = new DeviceScore();
            ds.deviceId = id;
            double score = 0;
            int seen = 0;
            for (ChannelObs o : obs) {
                if (o == null || !id.equals(o.deviceId)) continue;
                if (micOnly && !"mic".equals(o.channel)) continue;
                double snr = bandSnr(o.samples, o.sampleRateHz, familyHz);
                if (snr >= 4) {
                    seen++;
                    score += Math.log10(snr);
                }
            }
            ds.sensorsSeeing = seen;
            ds.fusedScore = seen == 0 ? 0 : score / seen;
            out.deviceScores.add(ds);
        }
        return out;
    }

    private static ChannelObs find(List<ChannelObs> list, String id) {
        for (ChannelObs o : list) if (id.equals(o.deviceId)) return o;
        return null;
    }
}
