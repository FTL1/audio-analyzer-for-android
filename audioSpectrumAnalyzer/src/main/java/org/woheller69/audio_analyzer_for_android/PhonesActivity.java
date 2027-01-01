package org.woheller69.audio_analyzer_for_android;

import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.os.Bundle;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Phones and calibration, opened from Mesh. */
public class PhonesActivity extends AppCompatActivity implements SensorEventListener {
    private static final String[] STEPS = {
            "Noise floor", "Tone sweep 20 Hz to 24 kHz", "Slow-pressure test", "Barometer lift 1 m",
            "Clap timing", "Accelerometer gravity flip", "Gyro turn", "Compass figure-8"
    };
    private static final String[] IDS = {"noise", "sweep", "pressure", "lift", "clap", "gravity", "gyro", "figure8"};

    private TextView status;
    private PressureChart chart;
    private final TextView[] rowStatus = new TextView[IDS.length];
    private final List<Float> pressure = new ArrayList<>();
    private final SensorHub hub = new SensorHub();
    private final UiPulse uiPulse = new UiPulse(this::renderLift);
    private volatile float pendingDelta;
    private volatile double pendingExpect;
    private boolean liftArmed;
    private Double liftZero;
    private double liftSmooth = Double.NaN;
    private final BaroMotion.Stream liftMotion = new BaroMotion.Stream();

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Ui.BG);
        ScrollView scroll = new ScrollView(this);
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(Ui.dp(this, 12), Ui.dp(this, 8), Ui.dp(this, 12), Ui.dp(this, 8));
        page.addView(Ui.text(this, "Phones and calibration", 24, Ui.TEXT, false));
        boolean partial = getSharedPreferences("ui_v3", MODE_PRIVATE).getBoolean("phonePartial", false);
        boolean calibrated = CalibrationStore.isCalibrated(this);
        LinearLayout tile = Ui.card(this);
        tile.addView(Ui.text(this, "This phone", 16, Ui.TEXT, false));
        tile.addView(Ui.text(this, calibrated ? "Calibrated" : partial ? "Partial" : "Uncalibrated", 13, calibrated ? Ui.GREEN : Ui.AMBER, false));
        page.addView(tile);
        for (int i = 0; i < STEPS.length; i++) {
            LinearLayout row = Ui.card(this);
            row.addView(Ui.text(this, (i + 1) + "  " + STEPS[i], 15, Ui.TEXT, false));
            rowStatus[i] = Ui.text(this, rowLabel(IDS[i]), 12, Ui.MUTED, false);
            row.addView(rowStatus[i]);
            final String id = IDS[i];
            row.setClickable(true);
            row.setContentDescription("Run " + STEPS[i]);
            row.setOnClickListener(v -> {
                Intent intent = new Intent(this, SingleTestActivity.class);
                intent.putExtra("test", id);
                startActivity(intent);
            });
            page.addView(row);
        }
        status = Ui.text(this, "Lift readout stays blank until Start.", 13, Ui.MUTED, true);
        page.addView(status);
        chart = new PressureChart();
        chart.setLayoutParams(new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(this, 140)));
        page.addView(chart);
        page.addView(btn("Start lift zero", true, () -> {
            liftArmed = true;
            liftZero = null;
            liftSmooth = Double.NaN;
            pressure.clear();
            status.setText("Lift zeroed. Change is from this start.");
            hub.start(this, this, Sensor.TYPE_PRESSURE, Sensor.TYPE_ACCELEROMETER, Sensor.TYPE_GRAVITY);
        }));
        page.addView(btn("Full wizard", false, () -> startActivity(new Intent(this, MicProbeActivity.class))));
        page.addView(btn("Open calibration entry", false, () -> startActivity(new Intent(this, GuidedCalActivity.class))));
        page.addView(btn("Skip step (marks Partial)", false, () -> {
            getSharedPreferences("ui_v3", MODE_PRIVATE).edit().putBoolean("phonePartial", true).apply();
            status.setText("This phone is marked Partial.");
        }));
        scroll.addView(page);
        root.addView(scroll);
        setContentView(root);
        AppVersion.attach(this);
    }

    private android.widget.Button btn(String label, boolean primary, Runnable action) {
        android.widget.Button b = Ui.button(this, label, primary);
        b.setOnClickListener(v -> action.run());
        return b;
    }

    private String rowLabel(String id) {
        String st = getSharedPreferences("ui_v3", MODE_PRIVATE).getString("test_" + id, "Not run");
        String result = getSharedPreferences("ui_v3", MODE_PRIVATE).getString("result_" + id, "");
        if (result.isEmpty()) return st + "  ·  tap to run this test alone";
        return st + "  ·  " + result.replace('\n', ' ');
    }

    private void refreshRows() {
        for (int i = 0; i < IDS.length; i++) {
            if (rowStatus[i] != null) rowStatus[i].setText(rowLabel(IDS[i]));
        }
    }

    @Override protected void onResume() {
        super.onResume();
        refreshRows();
    }

    @Override protected void onPause() {
        hub.stop();
        uiPulse.cancel();
        liftArmed = false;
        super.onPause();
    }

    @Override public void onSensorChanged(SensorEvent event) {
        if (event.sensor.getType() == Sensor.TYPE_ACCELEROMETER) {
            liftMotion.onAccel(event.timestamp, event.values[0], event.values[1], event.values[2]);
            return;
        }
        if (event.sensor.getType() == Sensor.TYPE_GRAVITY) {
            liftMotion.setGravity(event.values[0], event.values[1], event.values[2]);
            return;
        }
        if (event.sensor.getType() != Sensor.TYPE_PRESSURE || !liftArmed) return;
        double pa = liftMotion.correct(event.values[0] * 100.0);
        if (Double.isNaN(liftSmooth)) liftSmooth = pa;
        else liftSmooth += 0.2 * (pa - liftSmooth);
        if (liftZero == null) liftZero = liftSmooth;
        pendingDelta = (float) (liftSmooth - liftZero);
        pendingExpect = BaroMotion.paPerMetre(liftSmooth, 15);
        uiPulse.request();
    }

    private void renderLift() {
        if (!liftArmed) return;
        pressure.add(pendingDelta);
        if (pressure.size() > 120) pressure.remove(0);
        status.setText(String.format(Locale.US, "Change from zero %.1f Pa    expected 1 m step about %.1f Pa",
                pendingDelta, pendingExpect));
        chart.set(pressure);
    }

    @Override public void onAccuracyChanged(Sensor sensor, int accuracy) {}

    private final class PressureChart extends View {
        private List<Float> data = new ArrayList<>();
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        PressureChart() { super(PhonesActivity.this); setBackgroundColor(Ui.SURFACE); }
        void set(List<Float> data) { this.data = new ArrayList<>(data); invalidate(); }
        @Override protected void onDraw(Canvas c) {
            if (data.size() < 2) return;
            float min = data.get(0), max = data.get(0);
            for (float v : data) { min = Math.min(min, v); max = Math.max(max, v); }
            if (max - min < 1) { max += 1; min -= 1; }
            paint.setColor(Ui.ACCENT);
            paint.setStrokeWidth(3);
            for (int i = 1; i < data.size(); i++) {
                float x0 = (i - 1) * getWidth() / (float) (data.size() - 1);
                float x1 = i * getWidth() / (float) (data.size() - 1);
                float y0 = getHeight() - (data.get(i - 1) - min) / (max - min) * getHeight();
                float y1 = getHeight() - (data.get(i) - min) / (max - min) * getHeight();
                c.drawLine(x0, y0, x1, y1, paint);
            }
        }
    }
}
