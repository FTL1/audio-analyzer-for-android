package org.woheller69.audio_analyzer_for_android;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.os.Bundle;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import java.io.File;
import java.io.FileWriter;
import java.util.List;

/** Diagnostic screen: how many mic channels a normal app can open, and clap delays. */
public class MicProbeActivity extends AppCompatActivity {
    private static final int REQ = 91;
    private TextView report;
    private String text = "";
    private String json = "";
    private MicChannelProbe.Attempt best;
    private List<MicChannelProbe.Attempt> attempts;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setTitle("Mic channel probe");
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.BLACK);
        LinearLayout row = new LinearLayout(this);
        row.addView(btn("Run probe", v -> startProbe()));
        row.addView(btn("Clap test", v -> startClap()));
        row.addView(btn("Share report", v -> share()));
        root.addView(row);
        report = new TextView(this);
        report.setTextColor(Color.WHITE);
        report.setTextIsSelectable(true);
        report.setPadding(16, 16, 16, 16);
        report.setText("Grant microphone access, then run the probe. For the clap test, clap once near a known mic after tapping Clap test.");
        ScrollView scroll = new ScrollView(this);
        scroll.addView(report);
        root.addView(scroll);
        setContentView(root);
    }

    private Button btn(String t, android.view.View.OnClickListener c) {
        Button b = new Button(this);
        b.setText(t);
        b.setOnClickListener(c);
        return b;
    }

    private boolean micOk() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            return true;
        }
        ActivityCompat.requestPermissions(this, new String[]{Manifest.permission.RECORD_AUDIO}, REQ);
        return false;
    }

    private void startProbe() {
        if (!micOk()) return;
        report.setText("Probing capture configurations...");
        new Thread(() -> {
            String inv = MicChannelProbe.inventory(this);
            attempts = MicChannelProbe.runAttempts();
            best = MicChannelProbe.best(attempts);
            StringBuilder sb = new StringBuilder(inv);
            sb.append("\nCapture attempts\n");
            for (MicChannelProbe.Attempt a : attempts) {
                sb.append(a.ok ? "OK  " : "FAIL  ").append(a.name).append("  ").append(a.detail).append('\n');
            }
            if (best != null) sb.append("\nBest multi-channel config: ").append(best.name)
                    .append(" channels=").append(best.channels).append('\n');
            text = sb.toString();
            json = MicChannelProbe.toJson(inv, attempts, "");
            runOnUiThread(() -> report.setText(text));
        }, "mic-probe").start();
    }

    private void startClap() {
        if (!micOk()) return;
        if (best == null) {
            Toast.makeText(this, "Run the probe first.", Toast.LENGTH_LONG).show();
            return;
        }
        report.setText("Recording 3 seconds. Clap once now.");
        new Thread(() -> {
            try {
                short[] pcm = MicChannelProbe.record(best, 3000);
                String clap = MicChannelProbe.clapReport(best, pcm);
                text = text + "\n" + clap;
                json = MicChannelProbe.toJson(MicChannelProbe.inventory(this), attempts, clap);
                runOnUiThread(() -> report.setText(text));
            } catch (Exception e) {
                runOnUiThread(() -> report.setText("Clap test failed: " + e.getMessage()));
            }
        }, "mic-clap").start();
    }

    private void share() {
        if (text.length() == 0) {
            Toast.makeText(this, "Run the probe first.", Toast.LENGTH_LONG).show();
            return;
        }
        try {
            File dir = getExternalFilesDir(null);
            File txt = new File(dir, "mic-channel-probe.txt");
            File js = new File(dir, "mic-channel-probe.json");
            FileWriter w = new FileWriter(txt);
            w.write(text);
            w.close();
            w = new FileWriter(js);
            w.write(json);
            w.close();
            Intent send = new Intent(Intent.ACTION_SEND);
            send.setType("text/plain");
            send.putExtra(Intent.EXTRA_SUBJECT, "Mic channel probe");
            send.putExtra(Intent.EXTRA_TEXT, text + "\n\nJSON\n" + json);
            startActivity(Intent.createChooser(send, "Share mic probe report"));
        } catch (Exception e) {
            Toast.makeText(this, e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }
}
