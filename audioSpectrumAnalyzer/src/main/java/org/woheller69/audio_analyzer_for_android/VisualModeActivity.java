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
import android.annotation.SuppressLint;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ImageFormat;
import android.graphics.Paint;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.CaptureResult;
import android.hardware.camera2.TotalCaptureResult;
import android.os.Build;
import android.media.Image;
import android.media.ImageReader;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.HandlerThread;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.ByteBuffer;
import java.util.Collections;
import java.util.Locale;

/**
 * Visual mode: strobe and Eulerian motion magnification.
 * Independent of triangulation. Off until the user opens this screen and grants camera.
 */
public class VisualModeActivity extends AppCompatActivity {
    private static final int REQ = 71;
    private static final int DW = 64;
    private static final int DH = 48;
    private static final int HIST = 48;

    private TextView status;
    private EditText freqBox, offsetBox, gainBox;
    private ImageView view;
    private TraceView trace;
    private HandlerThread thread;
    private Handler handler;
    private CameraDevice camera;
    private CameraCaptureSession session;
    private ImageReader reader;
    private String cameraId;
    private volatile boolean strobing;
    private Thread strobeThread;
    private double maxTorchHz = 0;
    private final double[][] hist = new double[HIST][DW * DH];
    private int histCount;
    private final double[] roiTrace = new double[128];
    private int roiCount;
    private Bitmap shown;
    private volatile boolean saveNext;
    private volatile boolean rolling;
    private long rollingSkewNs;
    private final double[] lineTrace = new double[256];
    private int lineCount;
    private double rollingHz;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        status = new TextView(this);
        status.setTextColor(Color.WHITE);
        status.setPadding(16, 16, 16, 8);
        status.setText("Visual mode is off until you start the camera. Battery and heat rise while the camera and torch run.");
        root.addView(status);
        freqBox = field("30", "object frequency Hz");
        offsetBox = field("-0.5", "strobe offset Hz");
        gainBox = field("8", "magnification gain");
        root.addView(freqBox);
        root.addView(offsetBox);
        root.addView(gainBox);
        LinearLayout row = new LinearLayout(this);
        row.addView(btn("Start camera", v -> requestCamera()));
        row.addView(btn("Strobe", v -> toggleStrobe()));
        row.addView(btn("Rolling", v -> toggleRolling()));
        row.addView(btn("Save", v -> saveNext = true));
        root.addView(row);
        view = new ImageView(this);
        root.addView(view, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 480));
        trace = new TraceView();
        root.addView(trace, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 180));
        setContentView(root);
        AppVersion.attach(this);
    }

    private EditText field(String value, String hint) {
        EditText e = new EditText(this);
        e.setText(value);
        e.setHint(hint);
        e.setTextColor(Color.WHITE);
        e.setHintTextColor(Color.GRAY);
        return e;
    }

    private Button btn(String t, View.OnClickListener c) {
        Button b = new Button(this);
        b.setText(t);
        b.setOnClickListener(c);
        return b;
    }

    private void requestCamera() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, new String[]{Manifest.permission.CAMERA}, REQ);
        } else {
            startCamera();
        }
    }

    @SuppressLint("MissingPermission")
    private void startCamera() {
        stopCamera();
        try {
            CameraManager mgr = (CameraManager) getSystemService(CAMERA_SERVICE);
            cameraId = mgr.getCameraIdList()[0];
            rollingSkewNs = 0;
            thread = new HandlerThread("visual");
            thread.start();
            handler = new Handler(thread.getLooper());
            reader = ImageReader.newInstance(320, 240, ImageFormat.YUV_420_888, 3);
            reader.setOnImageAvailableListener(this::onImage, handler);
            mgr.openCamera(cameraId, new CameraDevice.StateCallback() {
                @Override public void onOpened(CameraDevice device) {
                    camera = device;
                    try {
                        device.createCaptureSession(Collections.singletonList(reader.getSurface()),
                                new CameraCaptureSession.StateCallback() {
                                    @Override public void onConfigured(CameraCaptureSession s) {
                                        session = s;
                                        try {
                                            CaptureRequest.Builder b = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
                                            b.addTarget(reader.getSurface());
                                            s.setRepeatingRequest(b.build(), new CameraCaptureSession.CaptureCallback() {
                                                @Override
                                                public void onCaptureCompleted(CameraCaptureSession session, CaptureRequest request, TotalCaptureResult result) {
                                                    if (Build.VERSION.SDK_INT >= 21) {
                                                        Long skew = result.get(CaptureResult.SENSOR_ROLLING_SHUTTER_SKEW);
                                                        if (skew != null) rollingSkewNs = skew;
                                                    }
                                                }
                                            }, handler);
                                        } catch (Exception ignored) {}
                                    }
                                    @Override public void onConfigureFailed(CameraCaptureSession s) {}
                                }, handler);
                    } catch (Exception ignored) {}
                }
                @Override public void onDisconnected(CameraDevice device) { device.close(); }
                @Override public void onError(CameraDevice device, int error) { device.close(); }
            }, handler);
            measureTorch();
        } catch (Exception e) {
            status.setText("Camera failed: " + e.getMessage());
        }
    }

    private void measureTorch() {
        new Thread(() -> {
            try {
                CameraManager mgr = (CameraManager) getSystemService(CAMERA_SERVICE);
                long t0 = System.nanoTime();
                int n = 8;
                for (int i = 0; i < n; i++) {
                    mgr.setTorchMode(cameraId, true);
                    mgr.setTorchMode(cameraId, false);
                }
                double sec = (System.nanoTime() - t0) / 1e9;
                maxTorchHz = sec > 0 ? n / sec : 0;
                runOnUiThread(() -> status.setText(String.format(Locale.US,
                        "Torch full on/off cycles measured about %.1f Hz. Faster strobe requests will be limited. Camera and torch use extra battery and can heat the phone.",
                        maxTorchHz)));
            } catch (Exception e) {
                maxTorchHz = 5;
                runOnUiThread(() -> status.setText("Could not measure torch rate; assuming a low limit. " + e.getMessage()));
            }
        }, "torch-cal").start();
    }

    private void toggleRolling() {
        rolling = !rolling;
        status.setText(rolling
                ? "Experimental rolling-shutter mode on. Per-line intensity is used for high-frequency vibration and flicker."
                : "Rolling-shutter mode off.");
    }

    private void toggleStrobe() {
        if (strobing) {
            strobing = false;
            return;
        }
        double objectHz = parse(freqBox, 30);
        double offset = parse(offsetBox, -0.5);
        double strobe = VisualMath.strobeHz(objectHz, offset);
        if (maxTorchHz > 0 && !VisualMath.torchCanFollow(strobe, maxTorchHz)) {
            status.setText(String.format(Locale.US,
                    "Requested strobe %.2f Hz exceeds measured torch rate %.1f Hz. Strobe limited to the torch rate; slow-motion effect will be wrong.",
                    strobe, maxTorchHz));
            strobe = Math.max(0.5, maxTorchHz);
        }
        final double useHz = strobe;
        strobing = true;
        strobeThread = new Thread(() -> {
            CameraManager mgr = (CameraManager) getSystemService(CAMERA_SERVICE);
            boolean on = false;
            long halfNs = (long) (VisualMath.halfPeriodMs(useHz) * 1e6);
            while (strobing) {
                try {
                    on = !on;
                    mgr.setTorchMode(cameraId, on);
                    long waitMs = Math.max(1, halfNs / 1_000_000L);
                    Thread.sleep(waitMs);
                } catch (Exception e) {
                    break;
                }
            }
            try { mgr.setTorchMode(cameraId, false); } catch (Exception ignored) {}
        }, "strobe");
        strobeThread.start();
        status.setText(String.format(Locale.US, "Strobe %.2f Hz, apparent motion %.2f Hz.",
                useHz, VisualMath.apparentHz(objectHz, useHz)));
    }

    private double parse(EditText e, double fallback) {
        try { return Double.parseDouble(e.getText().toString()); }
        catch (Exception ex) { return fallback; }
    }

    private void onImage(ImageReader r) {
        Image img = r.acquireLatestImage();
        if (img == null) return;
        try {
            ByteBuffer y = img.getPlanes()[0].getBuffer();
            int w = img.getWidth();
            int h = img.getHeight();
            int stride = img.getPlanes()[0].getRowStride();
            double[] frame = new double[DW * DH];
            double roi = 0;
            int roiN = 0;
            for (int yy = 0; yy < DH; yy++) {
                int sy = yy * h / DH;
                for (int xx = 0; xx < DW; xx++) {
                    int sx = xx * w / DW;
                    int v = y.get(sy * stride + sx) & 0xff;
                    frame[yy * DW + xx] = v;
                    if (xx > DW / 3 && xx < 2 * DW / 3 && yy > DH / 3 && yy < 2 * DH / 3) {
                        roi += v;
                        roiN++;
                    }
                }
            }
            hist[histCount % HIST] = frame;
            histCount++;
            double mean = roiN > 0 ? roi / roiN : 0;
            roiTrace[roiCount % roiTrace.length] = mean;
            roiCount++;
            if (rolling) {
                y.rewind();
                byte[] plane = new byte[y.remaining()];
                y.get(plane);
                double[] rows = RollingShutterMath.rowMeans(plane, w, h, stride, w / 3, 2 * w / 3);
                double lineHz = RollingShutterMath.lineRateHz(30, h, rollingSkewNs);
                rollingHz = RollingShutterMath.dominantHz(rows, lineHz);
                for (int i = 0; i < rows.length; i++) {
                    lineTrace[lineCount % lineTrace.length] = rows[i];
                    lineCount++;
                }
                final double shownHz = rollingHz;
                final long skew = rollingSkewNs;
                runOnUiThread(() -> status.setText(String.format(Locale.US,
                        "Experimental rolling shutter. Line rate about %.0f Hz, skew %d ns, dominant %.1f Hz.",
                        lineHz, skew, shownHz)));
            }
            if (histCount >= 8) renderMagnified();
            if (saveNext && shown != null) {
                saveNext = false;
                saveClip(shown);
            }
        } finally {
            img.close();
        }
    }

    private void renderMagnified() {
        int n = Math.min(histCount, HIST);
        double fs = 30;
        double freq = parse(freqBox, 30);
        double gain = parse(gainBox, 8);
        int[] px = new int[DW * DH];
        double[] series = new double[n];
        int newest = (histCount - 1) % HIST;
        for (int p = 0; p < DW * DH; p++) {
            for (int i = 0; i < n; i++) {
                int idx = (histCount - n + i) % HIST;
                series[i] = hist[idx][p];
            }
            double[] bp = series.clone();
            VisualMath.bandpassInPlace(bp, fs, freq, 4);
            int base = (int) hist[newest][p];
            px[p] = VisualMath.magnify(base, bp[n - 1], gain);
        }
        Bitmap bmp = Bitmap.createBitmap(DW, DH, Bitmap.Config.ARGB_8888);
        for (int yy = 0; yy < DH; yy++) {
            for (int xx = 0; xx < DW; xx++) {
                int v = px[yy * DW + xx];
                bmp.setPixel(xx, yy, Color.rgb(v, v, v));
            }
        }
        shown = Bitmap.createScaledBitmap(bmp, DW * 6, DH * 6, false);
        runOnUiThread(() -> {
            view.setImageBitmap(shown);
            trace.invalidate();
        });
    }

    private void saveClip(Bitmap bmp) {
        try {
            File dir = getExternalFilesDir(Environment.DIRECTORY_PICTURES);
            File f = new File(dir, "visual_" + System.currentTimeMillis() + ".png");
            FileOutputStream out = new FileOutputStream(f);
            bmp.compress(Bitmap.CompressFormat.PNG, 90, out);
            out.close();
            // Also save the ROI trace next to the frame.
            File t = new File(dir, f.getName().replace(".png", "_roi.csv"));
            java.io.FileWriter w = new java.io.FileWriter(t);
            w.write("# " + AppVersion.full() + "\n");
            int n = Math.min(roiCount, roiTrace.length);
            for (int i = 0; i < n; i++) w.write(roiTrace[i] + "\n");
            w.close();
            runOnUiThread(() -> Toast.makeText(this, "Saved " + f.getAbsolutePath(), Toast.LENGTH_LONG).show());
        } catch (Exception e) {
            runOnUiThread(() -> Toast.makeText(this, e.getMessage(), Toast.LENGTH_LONG).show());
        }
    }

    private void stopCamera() {
        strobing = false;
        try { if (session != null) session.close(); } catch (Exception ignored) {}
        try { if (camera != null) camera.close(); } catch (Exception ignored) {}
        try { if (reader != null) reader.close(); } catch (Exception ignored) {}
        if (thread != null) thread.quitSafely();
        session = null;
        camera = null;
        reader = null;
    }

    @Override protected void onDestroy() {
        stopCamera();
        super.onDestroy();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ && grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            startCamera();
        }
    }

    private class TraceView extends View {
        TraceView() { super(VisualModeActivity.this); setBackgroundColor(Color.BLACK); }
        @Override protected void onDraw(Canvas canvas) {
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setColor(Color.GREEN);
            int n = Math.min(roiCount, roiTrace.length);
            if (n < 2) {
                p.setColor(Color.WHITE);
                canvas.drawText("ROI vibration trace", 12, 24, p);
                return;
            }
            double min = roiTrace[0], max = roiTrace[0];
            for (int i = 0; i < n; i++) {
                min = Math.min(min, roiTrace[i]);
                max = Math.max(max, roiTrace[i]);
            }
            double span = Math.max(1, max - min);
            for (int i = 1; i < n; i++) {
                float x0 = (i - 1) * getWidth() / (float) (n - 1);
                float x1 = i * getWidth() / (float) (n - 1);
                float y0 = (float) (getHeight() - (roiTrace[i - 1] - min) / span * (getHeight() - 8));
                float y1 = (float) (getHeight() - (roiTrace[i] - min) / span * (getHeight() - 8));
                canvas.drawLine(x0, y0, x1, y1, p);
            }
        }
    }
}
