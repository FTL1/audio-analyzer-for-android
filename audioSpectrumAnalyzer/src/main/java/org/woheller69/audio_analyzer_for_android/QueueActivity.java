package org.woheller69.audio_analyzer_for_android;

import android.graphics.Color;
import android.os.Bundle;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.preference.PreferenceManager;

import java.util.List;

/** Visible store-and-forward queue. */
public class QueueActivity extends AppCompatActivity {
    private TextView status;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        status = new TextView(this);
        status.setTextColor(Color.WHITE);
        status.setPadding(16, 16, 16, 16);
        root.addView(status);
        Button retry = new Button(this);
        retry.setText("Forward now");
        retry.setOnClickListener(v -> forward());
        root.addView(retry);
        Button dash = new Button(this);
        dash.setText("Open dashboard URL");
        dash.setOnClickListener(v -> {
            String url = PreferenceManager.getDefaultSharedPreferences(this).getString("serverUrl", "");
            status.append("\nDashboard: " + (url.length() == 0 ? "set Server URL in Preferences" : url));
        });
        root.addView(dash);
        setContentView(root);
        AppVersion.attach(this);
        refresh();
    }

    private void forward() {
        new Thread(() -> {
            String s = UploadQueue.forward(this, PreferenceManager.getDefaultSharedPreferences(this).getString("leaderBundleUrl", ""));
            runOnUiThread(() -> {
                refresh();
                status.append("\n" + s);
            });
        }).start();
    }

    private void refresh() {
        List<UploadQueue.Item> items = UploadQueue.load(this);
        StringBuilder sb = new StringBuilder(UploadQueue.summary(items));
        sb.append("\nWi-Fi only and charging-only are in Preferences.\n");
        for (UploadQueue.Item it : items) {
            sb.append(it.bundleId).append("  ").append(it.state).append("  ")
                    .append(it.offset).append("  ").append(it.detail).append('\n');
        }
        status.setText(sb.toString());
    }
}
