package org.woheller69.audio_analyzer_for_android;

import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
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
    private TextView status;
    private PressureChart chart;
    private SensorManager sensors;
    private final List<Float> pressure = new ArrayList<>();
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
        String[] steps = {
                "Noise floor",
                "Tone sweep 20 Hz to 24 kHz",
                "Slow-pressure test",
                "Barometer lift 1 m",
                "Clap timing",
                "Accelerometer gravity flip",
                "Gyro turn",
                "Compass figure-8"
        };
        String[] ids = {"noise", "sweep", "pressure", "lift", "clap", "gravity", "gyro", "figure8"};
        for (int i = 0; i < steps.length; i++) {
            LinearLayout row = Ui.card(this);
            row.addView(Ui.text(this, (i + 1) + "  " + steps[i], 15, Ui.TEXT, false));
            row.addView(Ui.text(this, "Tap to run this test alone", 12, Ui.MUTED, false));
            final String id = ids[i];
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
        page.addView(Ui.button(this, "Start lift zero", true));
        page.getChildAt(page.getChildCount() - 1).setOnClickListener(v -> {
            liftArmed = true;
            liftZero = null;
            liftSmooth = Double.NaN;
            pressure.clear();
            status.setText("Lift zeroed. Change is from this start.");
        });
        page.addView(Ui.button(this, "Full wizard", false));
        page.getChildAt(page.getChildCount() - 1).setOnClickListener(v ->
                startActivity(new Intent(this, MicProbeActivity.class)));
        page.addView(Ui.button(this, "Open calibration entry", false));
        page.getChildAt(page.getChildCount() - 1).setOnClickListener(v ->
                startActivity(new Intent(this, GuidedCalActivity.class)));
        page.addView(Ui.button(this, "Skip step (marks Partial)", false));
        page.getChildAt(page.getChildCount() - 1).setOnClickListener(v -> {
            getSharedPreferences("ui_v3", MODE_PRIVATE).edit().putBoolean("phonePartial", true).apply();
            status.setText("This phone is marked Partial.");
        });
        scroll.addView(page);
        root.addView(scroll);
        setContentView(root);
        AppVersion.attach(this);
    }

    @Override protected void onResume() {
        super.onResume();
        sensors = (SensorManager) getSystemService(SENSOR_SERVICE);
        if (sensors != null) {
            Sensor p = sensors.getDefaultSensor(Sensor.TYPE_PRESSURE);
            Sensor a = sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
            Sensor g = sensors.getDefaultSensor(Sensor.TYPE_GRAVITY);
            if (a != null) sensors.registerListener(this, a, SensorManager.SENSOR_DELAY_GAME);
            if (g != null) sensors.registerListener(this, g, SensorManager.SENSOR_DELAY_GAME);
            if (p != null) sensors.registerListener(this, p, SensorManager.SENSOR_DELAY_FASTEST);
            else status.setText("No barometer on this phone.");
        }
    }

    @Override protected void onPause() {
        if (sensors != null) sensors.unregisterListener(this);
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
        pressure.add((float) (liftSmooth - liftZero));
        if (pressure.size() > 120) pressure.remove(0);
        status.setText(String.format(Locale.US, "Change from zero %.1f Pa    expected 1 m step about %.1f Pa",
                liftSmooth - liftZero, BaroMotion.paPerMetre(liftSmooth, 15)));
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
