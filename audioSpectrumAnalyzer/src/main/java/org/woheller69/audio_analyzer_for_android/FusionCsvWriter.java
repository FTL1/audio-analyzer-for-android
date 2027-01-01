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
import java.util.List;
import java.util.Locale;

class FusionCsvWriter {
    private static final String TAG = "FusionCsvWriter";
    private final Context context;
    private File rawPath;
    private File famPath;
    private BufferedWriter raw;
    private long startNs = -1;
    private long samples;

    FusionCsvWriter(Context context) {
        this.context = context.getApplicationContext();
    }

    boolean start() {
        File dir = context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS);
        if (dir == null) dir = context.getFilesDir();
        if (!dir.exists() && !dir.mkdirs()) return false;
        String now = new SimpleDateFormat("yyyy-MM-dd_HH'h'mm'm'ss.SSS's'", Locale.US).format(new Date());
        rawPath = new File(dir, "fusion_raw_" + now + ".csv");
        famPath = new File(dir, "fusion_families_" + now + ".csv");
        try {
            raw = new BufferedWriter(new FileWriter(rawPath));
            raw.write("# " + AppVersion.full() + "\n");
            raw.write("# uncalibrated multi-sensor fusion log; timestamps elapsedRealtimeNanos\n");
            raw.write("# mic below ~20 Hz is weak on Android\n");
            raw.write("timestamp_ns,elapsed_s");
            for (int i = 0; i < MultiChannelCapture.N_CH; i++) {
                raw.write("," + MultiChannelCapture.NAMES[i]);
            }
            raw.write("\n");
            samples = 0;
            startNs = -1;
            return true;
        } catch (IOException e) {
            Log.w(TAG, "start failed", e);
            raw = null;
            return false;
        }
    }

    synchronized void push(long timestampNs, double[] values) {
        if (raw == null) return;
        if (startNs < 0) startNs = timestampNs;
        try {
            raw.write(String.format(Locale.US, "%d,%.9f", timestampNs, (timestampNs - startNs) * 1e-9));
            for (int i = 0; i < MultiChannelCapture.N_CH; i++) {
                raw.write(String.format(Locale.US, ",%.8f", values[i]));
            }
            raw.write("\n");
            samples++;
            if ((samples & 0x3f) == 0) raw.flush();
        } catch (IOException e) {
            Log.w(TAG, "push failed", e);
            raw = null;
        }
    }

    synchronized void writeFamilies(List<FusionMath.HarmonicFamily> families) {
        if (famPath == null) return;
        try {
            BufferedWriter w = new BufferedWriter(new FileWriter(famPath));
            w.write("# " + AppVersion.full() + "\n");
            w.write("fundamental_hz,harmonics_hz,sensors,mean_coherence,artefact_tbd,confidence,badge,uncertainty_hz,zone\n");
            if (families != null) {
                for (FusionMath.HarmonicFamily fam : families) {
                    StringBuilder harm = new StringBuilder();
                    for (int i = 0; i < fam.harmonicsHz.length; i++) {
                        if (i > 0) harm.append(' ');
                        harm.append(String.format(Locale.US, "%.3f", fam.harmonicsHz[i]));
                    }
                    StringBuilder sens = new StringBuilder();
                    for (int c = 0; c < fam.seenBy.length && c < MultiChannelCapture.NAMES.length; c++) {
                        if (!fam.seenBy[c]) continue;
                        if (sens.length() > 0) sens.append(' ');
                        sens.append(MultiChannelCapture.NAMES[c]);
                    }
                    w.write(String.format(Locale.US, "%.4f,%s,%s,%.3f,%s,%.3f,%s,%.4f,%s\n",
                            fam.fundamentalHz, harm, sens, fam.meanCoherence,
                            fam.artefactFlag == null ? "" : fam.artefactFlag.replace(',', ';'),
                            fam.confidence, fam.badge == null ? "" : fam.badge, fam.uncertaintyHz,
                            fam.zone == null ? "" : fam.zone.replace(',', ';')));
                }
            }
            w.close();
        } catch (IOException e) {
            Log.w(TAG, "families write failed", e);
        }
    }

    synchronized void stop() {
        if (raw != null) {
            try { raw.flush(); raw.close(); } catch (IOException ignored) {}
            raw = null;
        }
    }

    double secondsWritten(double rateHz) {
        return rateHz > 0 ? samples / rateHz : 0;
    }

    String getDir() {
        return rawPath == null ? "" : String.valueOf(rawPath.getParent());
    }
}
