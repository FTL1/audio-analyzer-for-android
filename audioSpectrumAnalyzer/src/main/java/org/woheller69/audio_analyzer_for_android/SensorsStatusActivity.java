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

import android.content.Intent;
import android.hardware.Sensor;
import android.hardware.SensorManager;
import android.os.Bundle;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

import java.util.List;
import java.util.Locale;

public class SensorsStatusActivity extends AppCompatActivity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        Button probe = new Button(this);
        probe.setText("Mic channel probe");
        probe.setOnClickListener(v -> startActivity(new Intent(this, MicProbeActivity.class)));
        root.addView(probe);
        TextView tv = new TextView(this);
        tv.setPadding(24, 24, 24, 24);
        tv.setTextIsSelectable(true);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(tv);
        root.addView(scroll);
        setContentView(root);
        AppVersion.attach(this);
        setTitle("Sensors status");

        StringBuilder sb = new StringBuilder();
        sb.append("UNCALIBRATED sensor inventory\n");
        sb.append("Supported mic rates: ").append(MultiChannelCapture.supportedRatesText()).append(" Hz\n");
        sb.append("Highest mic rate pick: ").append(MultiChannelCapture.highestSupportedRate()).append(" Hz\n");
        sb.append(RaspberryShakeInput.TODO).append("\n\n");

        SensorManager sm = (SensorManager) getSystemService(SENSOR_SERVICE);
        if (sm != null) {
            List<Sensor> list = sm.getSensorList(Sensor.TYPE_ALL);
            for (Sensor s : list) {
                double maxHz = s.getMinDelay() > 0 ? 1e6 / s.getMinDelay() : 0;
                sb.append(String.format(Locale.US,
                        "%s\n  vendor=%s  type=%d  max=%.1f Hz  res=%.6g  range=%.6g  mode=%d\n",
                        s.getName(), s.getVendor(), s.getType(), maxHz,
                        s.getResolution(), s.getMaximumRange(), s.getReportingMode()));
            }
        }
        String live = getIntent().getStringExtra("live");
        if (live != null) {
            sb.append("\nLive fusion rates / jitter / Nyquist\n").append(live);
        } else {
            sb.append("\nStart Fusion mode, then reopen this screen for achieved rates.\n");
        }
        tv.setText(sb.toString());
    }
}
