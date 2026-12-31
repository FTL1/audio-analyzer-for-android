package org.woheller69.audio_analyzer_for_android;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.view.MotionEvent;
import android.view.View;

/** Spectrum and 60 s waterfall sharing one frequency axis. */
public final class SpectrumPanel extends View {
    public interface PeakTap { void onPeak(double hz, double db); }

    private double[] freq = new double[0];
    private double[] db = new double[0];
    private final double[][] waterfall = new double[60][];
    private final long[] waterTime = new long[60];
    private int waterCount;
    private double f0 = 0.1;
    private double f1 = 20;
    private boolean logAxis = true;
    private boolean showWaterfall;
    private String bodyMode = "Off";
    private PeakTap tap;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

    public SpectrumPanel(Context context) {
        super(context);
        setBackgroundColor(0xFF101315);
    }

    public void setTap(PeakTap tap) { this.tap = tap; }

    public void setRange(double f0, double f1, boolean logAxis) {
        this.f0 = f0;
        this.f1 = f1;
        this.logAxis = logAxis;
        invalidate();
    }

    public void setWaterfall(boolean on) {
        showWaterfall = on;
        invalidate();
    }

    public void setBodyMode(String mode) {
        bodyMode = mode == null ? "Off" : mode;
    }

    public void setSpectrum(double[] freq, double[] db) {
        this.freq = freq;
        this.db = db;
        long now = System.currentTimeMillis();
        if (waterCount == 0 || now - waterTime[(waterCount - 1) % 60] >= 1000) {
            int slot = waterCount % 60;
            waterfall[slot] = db.clone();
            waterTime[slot] = now;
            waterCount++;
        }
        invalidate();
    }

    @Override protected void onDraw(Canvas c) {
        int w = getWidth();
        int h = getHeight();
        paint.setColor(0xFF9AA4AB);
        paint.setTextSize(22);
        c.drawText("dB, relative", 8, 24, paint);
        int top = 32;
        int waterH = showWaterfall ? 0 : Math.min(140, h / 3);
        int specH = h - top - waterH - 28;
        drawGrid(c, top, specH, w);
        drawTrace(c, freq, db, top, specH, w, 0xFFDCEFF6);
        if (!showWaterfall) drawWater(c, top + specH + 8, waterH, w);
        paint.setColor(0xFFBCC5CB);
        paint.setTextSize(20);
        c.drawText(formatHz(f0), 8, h - 6, paint);
        c.drawText(formatHz(f1), w - 90, h - 6, paint);
    }

    private void drawGrid(Canvas c, int top, int specH, int w) {
        paint.setColor(0xFF2C3338);
        for (int i = 0; i <= 4; i++) {
            float y = top + specH * i / 4f;
            c.drawLine(0, y, w, y, paint);
        }
        markBody(c, 0.2, 0.5, top, specH, w);
        markBody(c, 1.0, 2.0, top, specH, w);
        markBody(c, 8.0, 12.0, top, specH, w);
    }

    private void markBody(Canvas c, double a, double b, int top, int specH, int w) {
        if (b < f0 || a > f1) return;
        paint.setColor(0x33F2C66D);
        c.drawRect(xOf(a, w), top, xOf(b, w), top + specH, paint);
    }

    private void drawTrace(Canvas c, double[] freq, double[] db, int top, int specH, int w, int color) {
        if (freq == null || db == null || freq.length < 2) return;
        paint.setColor(color);
        paint.setStrokeWidth(2);
        float px = -1, py = -1;
        for (int i = 1; i < freq.length; i++) {
            if (freq[i] < f0 || freq[i] > f1) continue;
            double v = shown(freq[i], db[i]);
            float x = xOf(freq[i], w);
            float y = yOf(v, top, specH);
            if (px >= 0) c.drawLine(px, py, x, y, paint);
            px = x;
            py = y;
        }
    }

    private void drawWater(Canvas c, int top, int waterH, int w) {
        int rows = Math.min(60, waterCount);
        if (rows == 0 || freq.length == 0) return;
        int rowH = Math.max(1, waterH / 60);
        for (int r = 0; r < rows; r++) {
            int idx = (waterCount - 1 - r) % 60;
            if (idx < 0) idx += 60;
            double[] row = waterfall[idx];
            if (row == null) continue;
            for (int x = 0; x < w; x += 3) {
                double hz = hzOf(x, w);
                double v = shown(hz, sample(row, hz));
                paint.setColor(heat(v));
                c.drawRect(x, top + r * rowH, x + 3, top + (r + 1) * rowH, paint);
            }
        }
    }

    private double sample(double[] row, double hz) {
        if (freq.length == 0) return -120;
        int best = 1;
        for (int i = 1; i < freq.length && i < row.length; i++) {
            if (Math.abs(freq[i] - hz) < Math.abs(freq[best] - hz)) best = i;
        }
        return row[best];
    }

    private double shown(double hz, double db) {
        if ("Show only".equals(bodyMode) && !SourceNotes.bodyBand(hz)) return -120;
        if ("Remove".equals(bodyMode) && SourceNotes.bodyBand(hz)) return db - 18;
        return db;
    }

    private float xOf(double hz, int w) {
        double a = logAxis ? Math.log(Math.max(hz, 0.1)) : hz;
        double lo = logAxis ? Math.log(Math.max(f0, 0.1)) : f0;
        double hi = logAxis ? Math.log(f1) : f1;
        return (float) ((a - lo) / Math.max(1e-9, hi - lo) * w);
    }

    private double hzOf(int x, int w) {
        double lo = logAxis ? Math.log(Math.max(f0, 0.1)) : f0;
        double hi = logAxis ? Math.log(f1) : f1;
        double a = lo + (hi - lo) * x / Math.max(1, w);
        return logAxis ? Math.exp(a) : a;
    }

    private float yOf(double db, int top, int specH) {
        double u = (db + 120) / 120.0;
        if (u < 0) u = 0;
        if (u > 1) u = 1;
        return (float) (top + specH * (1 - u));
    }

    private int heat(double db) {
        double u = (db + 110) / 80.0;
        if (u < 0) u = 0;
        if (u > 1) u = 1;
        int r = (int) (20 + 220 * u);
        int g = (int) (10 + 180 * u * u);
        int b = (int) (40 + 40 * (1 - u));
        return Color.rgb(r, g, b);
    }

    private static String formatHz(double hz) {
        if (hz >= 1000) return String.format(java.util.Locale.US, "%.0f kHz", hz / 1000);
        if (hz >= 10) return String.format(java.util.Locale.US, "%.0f Hz", hz);
        return String.format(java.util.Locale.US, "%.1f Hz", hz);
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        if (e.getAction() == MotionEvent.ACTION_UP && tap != null && freq.length > 1) {
            double hz = hzOf((int) e.getX(), getWidth());
            int best = 1;
            for (int i = 1; i < freq.length; i++) {
                if (Math.abs(freq[i] - hz) < Math.abs(freq[best] - hz)) best = i;
            }
            tap.onPeak(freq[best], db[best]);
            return true;
        }
        return true;
    }
}
