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
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.ImageFormat;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.media.Image;
import android.media.ImageReader;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import android.util.Log;
import android.util.Range;
import android.util.Size;

import androidx.core.app.ActivityCompat;

import java.nio.ByteBuffer;
import java.util.Collections;

/**
 * Optional high-frame-rate camera vibration channel.
 * Uses frame-to-frame ROI intensity change as an uncalibrated pixel/intensity
 * proxy. Full optical-flow displacement is not implemented; intensity delta
 * is the vibration channel. Off by default.
 */
class CameraVibeCapture {
    interface Listener {
        void onCameraSample(long elapsedNs, double value);
    }

    private static final String TAG = "CameraVibeCapture";
    private final Context context;
    private final Listener listener;
    private HandlerThread thread;
    private CameraDevice camera;
    private CameraCaptureSession session;
    private ImageReader reader;
    private String failReason = "";
    private double prevMean = Double.NaN;
    private int fps = 30;
    // Default ROI: centre 40% of the frame. User ROI can be refined on device.
    private float roi = 0.4f;

    CameraVibeCapture(Context context, Listener listener) {
        this.context = context.getApplicationContext();
        this.listener = listener;
    }

    @SuppressLint("MissingPermission")
    boolean start() {
        if (ActivityCompat.checkSelfPermission(context, Manifest.permission.CAMERA)
                != PackageManager.PERMISSION_GRANTED) {
            failReason = "CAMERA permission required";
            return false;
        }
        CameraManager mgr = (CameraManager) context.getSystemService(Context.CAMERA_SERVICE);
        if (mgr == null) {
            failReason = "No CameraManager";
            return false;
        }
        try {
            String id = mgr.getCameraIdList()[0];
            CameraCharacteristics ch = mgr.getCameraCharacteristics(id);
            StreamConfigurationMap map = ch.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            Size size = new Size(320, 240);
            Range<Integer>[] fpsRanges = ch.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES);
            int best = 30;
            if (fpsRanges != null) {
                for (Range<Integer> r : fpsRanges) {
                    if (r.getUpper() > best) best = r.getUpper();
                }
            }
            fps = best;
            if (map != null) {
                Size[] sizes = map.getOutputSizes(ImageFormat.YUV_420_888);
                if (sizes != null && sizes.length > 0) {
                    size = sizes[sizes.length - 1];
                    for (Size s : sizes) {
                        if (s.getWidth() <= 640 && s.getWidth() >= size.getWidth()) size = s;
                    }
                }
            }
            thread = new HandlerThread("camera-vibe");
            thread.start();
            Handler handler = new Handler(thread.getLooper());
            reader = ImageReader.newInstance(size.getWidth(), size.getHeight(), ImageFormat.YUV_420_888, 3);
            reader.setOnImageAvailableListener(this::onImage, handler);
            final Range<Integer> fpsRange = new Range<>(Math.min(30, fps), fps);
            mgr.openCamera(id, new CameraDevice.StateCallback() {
                @Override
                public void onOpened(CameraDevice device) {
                    camera = device;
                    try {
                        device.createCaptureSession(Collections.singletonList(reader.getSurface()),
                                new CameraCaptureSession.StateCallback() {
                                    @Override
                                    public void onConfigured(CameraCaptureSession s) {
                                        session = s;
                                        try {
                                            CaptureRequest.Builder b = device.createCaptureRequest(CameraDevice.TEMPLATE_RECORD);
                                            b.addTarget(reader.getSurface());
                                            b.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, fpsRange);
                                            s.setRepeatingRequest(b.build(), null, handler);
                                        } catch (CameraAccessException e) {
                                            Log.w(TAG, "repeat failed", e);
                                        }
                                    }
                                    @Override public void onConfigureFailed(CameraCaptureSession s) {}
                                }, handler);
                    } catch (CameraAccessException e) {
                        Log.w(TAG, "session failed", e);
                    }
                }
                @Override public void onDisconnected(CameraDevice device) { device.close(); }
                @Override public void onError(CameraDevice device, int error) { device.close(); }
            }, handler);
            Log.i(TAG, "Camera vibe started, requested fps up to " + fps);
            return true;
        } catch (Exception e) {
            failReason = e.getMessage();
            stop();
            return false;
        }
    }

    private void onImage(ImageReader r) {
        Image img = r.acquireLatestImage();
        if (img == null) return;
        try {
            ByteBuffer y = img.getPlanes()[0].getBuffer();
            int w = img.getWidth();
            int h = img.getHeight();
            int x0 = (int) (w * (0.5f - roi / 2));
            int y0 = (int) (h * (0.5f - roi / 2));
            int x1 = (int) (w * (0.5f + roi / 2));
            int y1 = (int) (h * (0.5f + roi / 2));
            long sum = 0;
            int n = 0;
            int rowStride = img.getPlanes()[0].getRowStride();
            for (int yy = y0; yy < y1; yy += 2) {
                for (int xx = x0; xx < x1; xx += 2) {
                    int idx = yy * rowStride + xx;
                    if (idx >= 0 && idx < y.limit()) {
                        sum += y.get(idx) & 0xff;
                        n++;
                    }
                }
            }
            double mean = n > 0 ? sum / (double) n : 0;
            double delta = Double.isNaN(prevMean) ? 0 : mean - prevMean;
            prevMean = mean;
            long ts = img.getTimestamp() > 0 ? img.getTimestamp() : SystemClock.elapsedRealtimeNanos();
            if (listener != null) listener.onCameraSample(ts, delta);
        } finally {
            img.close();
        }
    }

    void stop() {
        try { if (session != null) session.close(); } catch (Exception ignored) {}
        try { if (camera != null) camera.close(); } catch (Exception ignored) {}
        try { if (reader != null) reader.close(); } catch (Exception ignored) {}
        if (thread != null) thread.quitSafely();
        session = null;
        camera = null;
        reader = null;
        thread = null;
    }

    String getFailReason() { return failReason; }
    int getFps() { return fps; }
}
