package org.woheller69.audio_analyzer_for_android;

import android.graphics.Color;
import android.os.Bundle;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import java.util.Locale;

/** Calibration mode with saved dated profiles. */
public class CalibrationActivity extends AppCompatActivity {
    private TextView status;
    private EditText refDb, measuredDb, heightM, tempC, gravity, turn, knownTurn, otherDb;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        ScrollView scroll = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(24, 24, 24, 24);
        status = label(CalibrationStore.badge(this));
        root.addView(status);
        root.addView(label("Enter a reference meter reading, or use 94 dB at 1 kHz. Profiles are saved with the date."));
        refDb = field("94");
        measuredDb = field("");
        heightM = field("1.0");
        tempC = field("20");
        gravity = field("");
        turn = field("");
        knownTurn = field("90");
        otherDb = field("");
        root.addView(label("Reference dB"));
        root.addView(refDb);
        root.addView(label("This phone measured dB"));
        root.addView(measuredDb);
        root.addView(btn("Save level calibration", v -> saveLevel()));
        root.addView(label("Barometer lift metres and air temperature C"));
        root.addView(heightM);
        root.addView(tempC);
        root.addView(btn("Save 1 m barometer check", v -> saveBaro()));
        root.addView(label("Accelerometer magnitude after gravity flip"));
        root.addView(gravity);
        root.addView(btn("Save gravity flip", v -> saveGravity()));
        root.addView(label("Gyro integrated turn and known turn degrees"));
        root.addView(turn);
        root.addView(knownTurn);
        root.addView(btn("Save gyro turn", v -> saveTurn()));
        root.addView(label("Other phone dB for mesh match"));
        root.addView(otherDb);
        root.addView(btn("Save phone match", v -> saveMatch()));
        root.addView(btn("Write calibration clips", v -> writeClips()));
        scroll.addView(root);
        setContentView(scroll);
        AppVersion.attach(this);
    }

    private TextView label(String t) {
        TextView v = new TextView(this);
        v.setText(t);
        v.setTextColor(Color.WHITE);
        v.setPadding(0, 12, 0, 4);
        return v;
    }

    private EditText field(String value) {
        EditText e = new EditText(this);
        e.setText(value);
        e.setTextColor(Color.WHITE);
        e.setHintTextColor(Color.GRAY);
        return e;
    }

    private Button btn(String t, android.view.View.OnClickListener c) {
        Button b = new Button(this);
        b.setText(t);
        b.setOnClickListener(c);
        return b;
    }

    private double num(EditText e, double fallback) {
        try { return Double.parseDouble(e.getText().toString().trim()); }
        catch (Exception ex) { return fallback; }
    }

    private void saveLevel() {
        double offset = CalibrationMath.levelOffsetDb(num(refDb, 94), num(measuredDb, 0));
        CalibrationStore.save(this, "level", offset, String.format(Locale.US, "level offset %.1f dB", offset));
        status.setText(CalibrationStore.badge(this));
    }

    private void saveBaro() {
        double expect = CalibrationMath.liftPa(num(heightM, 1), num(tempC, 20));
        CalibrationStore.save(this, "baro", expect, String.format(Locale.US, "expected lift %.1f Pa", expect));
        status.setText(CalibrationStore.badge(this) + String.format(Locale.US, "  expect %.1f Pa", expect));
    }

    private void saveGravity() {
        double err = CalibrationMath.gravityError(num(gravity, 9.80665), 9.80665);
        CalibrationStore.save(this, "accel", err, String.format(Locale.US, "gravity error %.3f m/s2", err));
        status.setText(CalibrationStore.badge(this));
    }

    private void saveTurn() {
        double err = CalibrationMath.turnErrorDeg(num(turn, 0), num(knownTurn, 90));
        CalibrationStore.save(this, "gyro", err, String.format(Locale.US, "turn error %.1f deg", err));
        status.setText(CalibrationStore.badge(this));
    }

    private void saveMatch() {
        double offset = CalibrationMath.matchOffsetDb(num(measuredDb, 0), num(otherDb, 0));
        CalibrationStore.save(this, "mesh", offset, String.format(Locale.US, "mesh offset %.1f dB", offset));
        status.setText(CalibrationStore.badge(this));
    }

    private void writeClips() {
        try {
            java.io.File dir = CalibrationClips.writeAll(this);
            Toast.makeText(this, "Wrote tone, pink noise, and sweep to " + dir.getAbsolutePath(), Toast.LENGTH_LONG).show();
        } catch (Exception e) {
            Toast.makeText(this, e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }
}
