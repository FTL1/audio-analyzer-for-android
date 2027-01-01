package org.woheller69.audio_analyzer_for_android;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class ProbeBandsTest {
    @Test
    public void bandsCoverTenthHertzThrough24k() {
        List<ProbeBands.Band> bands = ProbeBands.analysisBands();
        assertEquals(0.1, bands.get(0).loHz, 1e-9);
        assertEquals(24000, bands.get(bands.size() - 1).hiHz, 1.0);
        boolean third = false;
        for (ProbeBands.Band b : bands) if (b.label.startsWith("1/3")) third = true;
        assertTrue(third);
    }

    @Test
    public void toneLandsInItsBand() {
        int fs = 48000;
        double[] x = new double[fs];
        for (int i = 0; i < x.length; i++) x[i] = 1000 * Math.sin(2 * Math.PI * 1000 * i / fs);
        double inBand = ProbeBands.bandRms(x, fs, 800, 1250);
        double outBand = ProbeBands.bandRms(x, fs, 20, 40);
        assertTrue(inBand > outBand * 5);
    }

    @Test
    public void liftCorrectionRestoresPressure() {
        int n = 1600;
        double fs = 200;
        double[] p = new double[n];
        double[] ax = new double[n];
        double[] ay = new double[n];
        double[] az = new double[n];
        double[] gx = new double[n];
        double[] gy = new double[n];
        double[] gz = new double[n];
        double rhoG = BaroMotion.paPerMetre(101325, 15);
        for (int i = 0; i < n; i++) {
            double t = i / fs;
            // 1 Hz vertical motion, 2 cm amplitude.
            double h = 0.02 * Math.sin(2 * Math.PI * 1.0 * t);
            double a = -0.02 * Math.pow(2 * Math.PI * 1.0, 2) * Math.sin(2 * Math.PI * 1.0 * t);
            p[i] = 101325 - rhoG * h;
            az[i] = BaroMotion.G + a;
            gz[i] = BaroMotion.G;
        }
        double[] corrected = BaroMotion.correctSeries(p, ax, ay, az, gx, gy, gz, fs, 15);
        double rawSpan = span(p, 600, n - 100);
        double corSpan = span(corrected, 600, n - 100);
        assertTrue("corrected span " + corSpan + " raw " + rawSpan, corSpan < rawSpan * 0.7);
    }

    @Test
    public void gainErrorIsFractional() {
        assertEquals(0.0, BaroMotion.gainError(11.8, 11.8), 1e-9);
        assertEquals(0.1, BaroMotion.gainError(12.98, 11.8), 1e-3);
    }

    private static double span(double[] x, int a, int b) {
        double lo = x[a], hi = x[a];
        for (int i = a; i < b; i++) {
            lo = Math.min(lo, x[i]);
            hi = Math.max(hi, x[i]);
        }
        return hi - lo;
    }
}
