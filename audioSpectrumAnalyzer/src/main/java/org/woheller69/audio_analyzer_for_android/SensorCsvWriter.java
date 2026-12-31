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

import android.content.Context;
import android.os.Environment;
import android.util.Log;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Records raw timestamped sensor samples as CSV.
 * Uses the app-specific external directory so Android 10+ scoped storage works
 * without a broad storage permission.
 */
class SensorCsvWriter {
    private static final String TAG = "SensorCsvWriter";
    private final Context context;
    private File outPath;
    private BufferedWriter writer;
    private long samplesWritten;
    private long startNs = -1;
    private double sampleRateHz = 1;

    SensorCsvWriter(Context context) {
        this.context = context.getApplicationContext();
    }

    boolean start(String kind, String channel, String sensorName, String units, double hintHz) {
        File dir = context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS);
        if (dir == null) {
            dir = context.getFilesDir();
        }
        if (!dir.exists() && !dir.mkdirs()) {
            Log.e(TAG, "Failed to make directory: " + dir);
            return false;
        }
        String nowStr = new SimpleDateFormat("yyyy-MM-dd_HH'h'mm'm'ss.SSS's'", Locale.US).format(new Date());
        outPath = new File(dir, kind.toLowerCase(Locale.US) + "_" + nowStr + ".csv");
        sampleRateHz = hintHz > 0 ? hintHz : 1;
        try {
            writer = new BufferedWriter(new FileWriter(outPath));
            writer.write("# " + AppVersion.full() + "\n");
            writer.write("# uncalibrated " + kind + " log\n");
            writer.write("# selected units after processing: " + units + "\n");
            writer.write("# raw v0/v1/v2: accel m/s^2, gyro rad/s, barometer hPa\n");
            writer.write("# timestamps: elapsed realtime nanoseconds\n");
            writer.write("# channel=" + channel + " sensor=" + sensorName
                    + " hint_hz=" + String.format(Locale.US, "%.3f", hintHz) + "\n");
            writer.write("timestamp_ns,elapsed_s,v0,v1,v2,selected,channel\n");
            samplesWritten = 0;
            startNs = -1;
            return true;
        } catch (IOException e) {
            Log.w(TAG, "start(): Error writing " + outPath, e);
            writer = null;
            return false;
        }
    }

    synchronized void push(long timestampNs, float v0, float v1, float v2, double selected, String channel) {
        if (writer == null) {
            return;
        }
        if (startNs < 0) {
            startNs = timestampNs;
        }
        double elapsed = (timestampNs - startNs) * 1e-9;
        try {
            writer.write(String.format(Locale.US, "%d,%.9f,%.8f,%.8f,%.8f,%.8f,%s\n",
                    timestampNs, elapsed, v0, v1, v2, selected, channel));
            samplesWritten++;
            if ((samplesWritten & 0x3f) == 0) {
                writer.flush();
            }
        } catch (IOException e) {
            Log.w(TAG, "push(): Error writing " + outPath, e);
            writer = null;
        }
    }

    synchronized void stop() {
        if (writer == null) {
            return;
        }
        try {
            writer.flush();
            writer.close();
        } catch (IOException e) {
            Log.w(TAG, "stop(): Error closing " + outPath, e);
        }
        writer = null;
    }

    double secondsWritten() {
        if (sampleRateHz <= 0) {
            return 0;
        }
        return samplesWritten / sampleRateHz;
    }

    void setSampleRateHz(double hz) {
        if (hz > 0) {
            sampleRateHz = hz;
        }
    }

    long samplesWritten() {
        return samplesWritten;
    }

    String getPath() {
        return outPath == null ? "" : outPath.getAbsolutePath();
    }

    String getDir() {
        return outPath == null ? "" : String.valueOf(outPath.getParent());
    }
}
