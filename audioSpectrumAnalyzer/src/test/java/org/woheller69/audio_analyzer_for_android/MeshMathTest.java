package org.woheller69.audio_analyzer_for_android;

import org.junit.Test;

import java.util.Random;

import static org.junit.Assert.assertTrue;

public class MeshMathTest {
    @Test
    public void multiSensorMeshBeatsMicOnly() {
        SyncMath.Vec2[] phones = {
                new SyncMath.Vec2(0, 0),
                new SyncMath.Vec2(8, 0),
                new SyncMath.Vec2(0, 8),
                new SyncMath.Vec2(8, 8)
        };
        String[] ids = {"p0", "p1", "p2", "p3"};
        SyncMath.Vec2 source = new SyncMath.Vec2(3.0, 4.5);
        double c = MeshMath.speedOfSound(20);
        double family = 30;
        double fs = 200;
        int n = 512;
        Random rng = new Random(7);

        MeshMath.ChannelObs[] mesh = new MeshMath.ChannelObs[phones.length * 3];
        MeshMath.ChannelObs[] mic = new MeshMath.ChannelObs[phones.length];
        int k = 0;
        for (int i = 0; i < phones.length; i++) {
            double delay = SyncMath.dist(phones[i], source) / c;
            mic[i] = obs(ids[i], "mic", tone(n, fs, family, delay, 0.08, 1.2, rng), fs, 0.004);
            mesh[k++] = mic[i];
            mesh[k++] = obs(ids[i], "baro", tone(n, fs, family, delay, 1.0, 0.05, rng), fs, 0.0004);
            mesh[k++] = obs(ids[i], "accel_z", tone(n, fs, family, delay, 0.9, 0.06, rng), fs, 0.0005);
        }

        MeshMath.MeshResult micOnly = MeshMath.localize(phones, ids, mic, family, c, true);
        MeshMath.MeshResult fused = MeshMath.localize(phones, ids, mesh, family, c, false);
        double micErr = SyncMath.dist(micOnly.fix.xy, source);
        double meshErr = SyncMath.dist(fused.fix.xy, source);
        System.out.printf("mic-only error %.2f m (%s); mesh error %.2f m (%s); sensors %d devices %d%n",
                micErr, micOnly.badge, meshErr, fused.badge, fused.sensorsSeeing, fused.devicesSeeing);
        System.out.println(fused.legend);
        assertTrue("mesh should use more than the mic", fused.sensorsSeeing >= 2);
        assertTrue("mesh localization should beat mic-only", meshErr < micErr);
        assertTrue(fused.devicesSeeing >= 3);
    }

    @Test
    public void strobeFrequencyAndTorchLimit() {
        double strobe = VisualMath.strobeHz(30.0, -0.4);
        double apparent = VisualMath.apparentHz(30.0, strobe);
        System.out.printf("strobe %.2f Hz, apparent %.2f Hz, half period %.2f ms%n",
                strobe, apparent, VisualMath.halfPeriodMs(strobe));
        assertTrue(Math.abs(strobe - 29.6) < 1e-9);
        assertTrue(Math.abs(apparent - 0.4) < 1e-9);
        assertTrue(VisualMath.torchCanFollow(20, 25));
        assertTrue(!VisualMath.torchCanFollow(60, 25));
    }

    private static MeshMath.ChannelObs obs(String id, String ch, double[] x, double fs, double unc) {
        MeshMath.ChannelObs o = new MeshMath.ChannelObs();
        o.deviceId = id;
        o.channel = ch;
        o.samples = x;
        o.sampleRateHz = fs;
        o.timingUncertaintySec = unc;
        return o;
    }

    private static double[] tone(int n, double fs, double f, double delaySec, double amp, double noise, Random rng) {
        double[] x = new double[n];
        for (int i = 0; i < n; i++) {
            double t = i / fs - delaySec;
            x[i] = amp * Math.sin(2 * Math.PI * f * t) + (rng.nextDouble() - 0.5) * noise;
        }
        return x;
    }
}
