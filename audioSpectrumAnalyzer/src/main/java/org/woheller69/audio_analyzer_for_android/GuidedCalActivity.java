package org.woheller69.audio_analyzer_for_android;

import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.Bundle;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

import java.util.Locale;

/** Guided calibration steps 5-8 with a live reading. Skip marks the phone Partial. */
public class GuidedCalActivity extends AppCompatActivity implements SensorEventListener {
    private int step = 5;
    private TextView title;
    private TextView live;
    private EditText entry;
    private SensorManager sensors;
    private float accelMag = Float.NaN;
    private float gyroZ;
    private double gyroTurn;
    private long lastGyroNs;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Ui.BG);
        root.setPadding(Ui.dp(this, 16), Ui.dp(this, 16), Ui.dp(this, 16), Ui.dp(this, 16));
        root.addView(Ui.text(this, "DEV " + AppVersion.full(), 12, 0xFFFFE2A0, true));
        title = Ui.text(this, "", 24, Ui.TEXT, false);
        live = Ui.text(this, "Waiting for sensor", 22, Ui.TEXT, true);
        entry = new EditText(this);
        entry.setTextColor(Ui.TEXT);
        root.addView(title);
        root.addView(live);
        root.addView(entry);
        Button save = Ui.button(this, "Save and continue", true);
        save.setOnClickListener(v -> saveStep());
        Button skip = Ui.button(this, "Skip step (marks Partial)", false);
        skip.setOnClickListener(v -> {
            getSharedPreferences("ui_v3", MODE_PRIVATE).edit().putBoolean("phonePartial", true).apply();
            next();
        });
        root.addView(save);
        root.addView(skip);
        setContentView(root);
        AppVersion.attach(this);
        showStep();
    }

    private void showStep() {
        if (step == 5) { title.setText("5  Level with reference meter"); entry.setHint("Reference dB"); }
        else if (step == 6) { title.setText("6  Phone-to-phone match"); entry.setHint("Other phone dB"); }
        else if (step == 7) { title.setText("7  Accelerometer gravity flip"); entry.setHint("Optional note"); }
        else if (step == 8) { title.setText("8  Gyro turn 90 degrees"); entry.setHint("Known turn degrees"); entry.setText("90"); }
        else { title.setText("Calibration steps finished"); live.setText(CalibrationStore.badge(this)); }
    }

    private void saveStep() {
        double typed = 0;
        try { typed = Double.parseDouble(entry.getText().toString().trim()); } catch (Exception ignored) {}
        if (step == 5) CalibrationStore.save(this, "level", typed, String.format(Locale.US, "reference %.1f dB", typed));
        if (step == 6) CalibrationStore.save(this, "mesh", typed, String.format(Locale.US, "other phone %.1f dB", typed));
        if (step == 7) CalibrationStore.save(this, "accel", accelMag, String.format(Locale.US, "gravity %.3f", accelMag));
        if (step == 8) CalibrationStore.save(this, "gyro", gyroTurn, String.format(Locale.US, "turn %.1f deg", gyroTurn));
        next();
    }

    private void next() {
        step++;
        gyroTurn = 0;
        showStep();
    }

    @Override protected void onResume() {
        super.onResume();
        sensors = (SensorManager) getSystemService(SENSOR_SERVICE);
        if (sensors == null) return;
        Sensor a = sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
        Sensor g = sensors.getDefaultSensor(Sensor.TYPE_GYROSCOPE);
        if (a != null) sensors.registerListener(this, a, SensorManager.SENSOR_DELAY_GAME);
        if (g != null) sensors.registerListener(this, g, SensorManager.SENSOR_DELAY_GAME);
    }

    @Override protected void onPause() {
        if (sensors != null) sensors.unregisterListener(this);
        super.onPause();
    }

    @Override public void onSensorChanged(SensorEvent event) {
        if (event.sensor.getType() == Sensor.TYPE_ACCELEROMETER) {
            accelMag = (float) Math.sqrt(event.values[0] * event.values[0] + event.values[1] * event.values[1] + event.values[2] * event.values[2]);
            if (step == 7) live.setText(String.format(Locale.US, "%.3f m/s2", accelMag));
        } else if (event.sensor.getType() == Sensor.TYPE_GYROSCOPE) {
            gyroZ = event.values[2];
            if (lastGyroNs > 0) gyroTurn += Math.toDegrees(gyroZ * (event.timestamp - lastGyroNs) * 1e-9);
            lastGyroNs = event.timestamp;
            if (step == 8) live.setText(String.format(Locale.US, "%.1f deg", gyroTurn));
        }
        if (step == 5 || step == 6) live.setText("Enter the meter reading. Live mic level stays on Live.");
    }

    @Override public void onAccuracyChanged(Sensor sensor, int accuracy) {}
}
