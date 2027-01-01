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

import android.Manifest;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.preference.PreferenceManager;

import java.util.Locale;

/**
 * Fusion channel picker and sensor list. Each supported input has a toggle.
 */
public class SensorPickerActivity extends AppCompatActivity {
    private static final int REQ_MIC = 41;
    private static final int REQ_CAM = 42;
    private LinearLayout list;
    private SensorChannelPrefs.Item pendingItem;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        SensorChannelPrefs.migrate(this);
        setTitle("Sensors");

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(16, 16, 16, 16);

        LinearLayout buttons = new LinearLayout(this);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        buttons.addView(quick("All on", new View.OnClickListener() {
            @Override public void onClick(View v) {
                SensorChannelPrefs.applyAll(SensorPickerActivity.this, prefs(), true);
                rebuild();
            }
        }));
        buttons.addView(quick("All off", new View.OnClickListener() {
            @Override public void onClick(View v) {
                SensorChannelPrefs.applyAll(SensorPickerActivity.this, prefs(), false);
                rebuild();
            }
        }));
        buttons.addView(quick("Recommended", new View.OnClickListener() {
            @Override public void onClick(View v) {
                SensorChannelPrefs.applyRecommended(prefs());
                rebuild();
            }
        }));
        root.addView(buttons);

        TextView hint = new TextView(this);
        hint.setText("UNCALIBRATED. Toggles choose Fusion channels. Unavailable inputs are greyed out. Tap a group to expand axes.");
        Button inventory = new Button(this);
        inventory.setText("Device sensor inventory");
        inventory.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                startActivity(new android.content.Intent(SensorPickerActivity.this, SensorsStatusActivity.class));
            }
        });
        hint.setPadding(0, 12, 0, 12);
        root.addView(hint);
        root.addView(inventory);

        ScrollView scroll = new ScrollView(this);
        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(list);
        root.addView(scroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        setContentView(root);
        AppVersion.attach(this);
        rebuild();
    }

    private SharedPreferences prefs() {
        return PreferenceManager.getDefaultSharedPreferences(this);
    }

    private Button quick(String label, View.OnClickListener click) {
        Button b = new Button(this);
        b.setText(label);
        b.setOnClickListener(click);
        return b;
    }

    private void rebuild() {
        list.removeAllViews();
        SharedPreferences p = prefs();
        for (final SensorChannelPrefs.Group g : SensorChannelPrefs.groups()) {
            final TextView header = new TextView(this);
            header.setText("▸  " + g.title);
            header.setTextSize(18);
            header.setPadding(0, 18, 0, 8);
            header.setTextColor(Color.WHITE);
            list.addView(header);

            final LinearLayout children = new LinearLayout(this);
            children.setOrientation(LinearLayout.VERTICAL);
            children.setVisibility(View.GONE);
            for (final SensorChannelPrefs.Item it : g.items) {
                children.addView(row(p, it));
            }
            list.addView(children);
            header.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    boolean open = children.getVisibility() != View.VISIBLE;
                    children.setVisibility(open ? View.VISIBLE : View.GONE);
                    header.setText((open ? "▾  " : "▸  ") + g.title);
                }
            });
        }
    }

    private View row(final SharedPreferences p, final SensorChannelPrefs.Item it) {
        SensorChannelPrefs.Availability av = SensorChannelPrefs.availability(this, it);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(24, 8, 8, 8);

        final Switch sw = new Switch(this);
        sw.setChecked(SensorChannelPrefs.isOn(p, it));
        sw.setEnabled(av.available && !it.stub);
        sw.setOnCheckedChangeListener(new android.widget.CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(android.widget.CompoundButton buttonView, boolean isChecked) {
                if (isChecked && "mic".equals(it.permission)
                        && ContextCompat.checkSelfPermission(SensorPickerActivity.this, Manifest.permission.RECORD_AUDIO)
                        != PackageManager.PERMISSION_GRANTED) {
                    pendingItem = it;
                    sw.setChecked(false);
                    ActivityCompat.requestPermissions(SensorPickerActivity.this,
                            new String[]{Manifest.permission.RECORD_AUDIO}, REQ_MIC);
                    return;
                }
                if (isChecked && "camera".equals(it.permission)
                        && ContextCompat.checkSelfPermission(SensorPickerActivity.this, Manifest.permission.CAMERA)
                        != PackageManager.PERMISSION_GRANTED) {
                    pendingItem = it;
                    sw.setChecked(false);
                    ActivityCompat.requestPermissions(SensorPickerActivity.this,
                            new String[]{Manifest.permission.CAMERA}, REQ_CAM);
                    return;
                }
                SensorChannelPrefs.setOn(p, it, isChecked);
            }
        });

        TextView text = new TextView(this);
        float achieved = SensorChannelPrefs.achieved(p, it);
        String rate = av.maxHz > 0 ? String.format(Locale.US, "max %.1f Hz", av.maxHz) : "max n/a";
        String got = achieved > 0 ? String.format(Locale.US, "  achieved %.1f Hz", achieved) : "  achieved —";
        String status = av.available ? "available" : ("unavailable: " + av.reason);
        if (av.available && av.reason != null && av.reason.length() > 0) status += " (" + av.reason + ")";
        text.setText(it.name + "\n" + status + "\n" + rate + got);
        text.setPadding(16, 0, 0, 0);
        if (!av.available) {
            text.setTextColor(Color.GRAY);
            sw.setAlpha(0.4f);
        } else {
            text.setTextColor(Color.WHITE);
        }

        row.addView(sw);
        row.addView(text);
        return row;
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        boolean ok = grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED;
        if (ok && pendingItem != null) {
            SensorChannelPrefs.setOn(prefs(), pendingItem, true);
        } else if (!ok) {
            Toast.makeText(this, "Permission denied; channel left off.", Toast.LENGTH_SHORT).show();
        }
        pendingItem = null;
        rebuild();
    }
}
