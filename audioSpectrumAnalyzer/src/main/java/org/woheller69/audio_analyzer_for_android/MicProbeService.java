package org.woheller69.audio_analyzer_for_android;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.media.AudioManager;
import android.media.MediaRecorder;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.IBinder;
import android.os.PowerManager;
import android.provider.MediaStore;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** Runs the mic probe while the screen may be off. */
public class MicProbeService extends Service implements SensorEventListener {
    public interface Listener {
        void onUpdate(String status, String body, int progress, boolean done, String text, String json);
    }

    private static final int CLAPS = 5;
    private static final String[] CLAP_WHERE = {
            "Stand about one metre off the bottom end, the USB-C end.",
            "Stand about one metre off the top end.",
            "Stand about one metre off the side."
    };
    private static final String[] MAP_WHERE = {
            "Tap lightly next to the bottom edge, the USB-C end.",
            "Tap lightly next to the top edge.",
            "Tap lightly on the back camera bar area, which faces up."
    };

    static volatile Listener listener;
    static volatile boolean active;
    static volatile String lastStatus = "";
    static volatile String lastBody = "";
    static volatile int lastProgress;
    static volatile boolean lastDone;
    static volatile String lastText = "";
    static volatile String lastJson = "";

    private ProbeCue cue;
    private SensorManager sensors;
    private volatile float accelPeak;
    private volatile float accelBase = 9.8f;
    private volatile float accelZ;
    private volatile boolean screenOff;
    private PowerManager.WakeLock wakeLock;
    private int savedFilter = -1;
    private boolean dndChanged;
    private final BroadcastReceiver screenRx = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (Intent.ACTION_SCREEN_OFF.equals(intent.getAction())) screenOff = true;
        }
    };

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (active) return START_STICKY;
        active = true;
        startInForeground();
        acquireWake();
        registerReceiver(screenRx, new IntentFilter(Intent.ACTION_SCREEN_OFF));
        new Thread(this::runFlow, "mic-probe-service").start();
        return START_STICKY;
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    private void runFlow() {
        String dndNote = dndState();
        boolean policy = false;
        try {
            cue = new ProbeCue(this);
            boolean spoken = cue.startTts();
            if (dndActive()) {
                cue.say("Do not disturb or silent mode is on. Probe sounds use the alarm stream.");
                policy = maybeLiftDnd();
            }
            if (cue.volumeVeryLow()) cue.say("Alarm volume is very low. Turn it up so you can hear the cues.");
            cue.say(spoken
                    ? "Place the phone screen down on a folded towel. You have eight seconds."
                    : "Place the phone screen down.");
            publish(spoken ? "Place phone screen-down. Waiting 8 seconds." : "No speech engine. Beep cues. Place phone screen-down.", "", 4, false);
            Thread.sleep(8000);
            waitFaceDown();
            publish("Listing microphones", "", 6, false);
            String inv = MicChannelProbe.inventory(this);
            List<MicChannelProbe.Attempt> attempts = MicChannelProbe.runAttempts((index, total, name) ->
                    publish("Testing " + name, "", total <= 0 ? 0 : 6 + (index * 30) / total, false));
            MicChannelProbe.Attempt unprocessed = MicChannelProbe.clapConfig(attempts, MediaRecorder.AudioSource.UNPROCESSED);
            MicChannelProbe.Attempt voice = MicChannelProbe.clapConfig(attempts, MediaRecorder.AudioSource.VOICE_RECOGNITION);
            StringBuilder detail = new StringBuilder();
            detail.append("service path: yes\n");
            detail.append("screen turned off during probe: ").append(screenOff ? "yes" : "no").append('\n');
            detail.append("DND or silent at start: ").append(dndNote).append('\n');
            detail.append("DND temporarily lifted: ").append(policy ? "yes" : "no").append('\n');
            detail.append(spoken ? "TTS engine available.\n" : "No TTS engine. Beep and vibration fallback.\n");
            if (unprocessed == null) {
                finishWith(inv, attempts, "UNPROCESSED index 0xf or 0x7 did not open.", detail.toString());
                return;
            }
            detail.append(runClaps("UNPROCESSED", unprocessed));
            detail.append(runMapping(unprocessed));
            if (voice != null) detail.append(runClaps("VOICE_RECOGNITION", voice));
            else detail.append("VOICE_RECOGNITION index 0xf or 0x7 did not open for comparison.\n");
            finishWith(inv, attempts, "Clap tests used " + unprocessed.name + ".\nA normal app opened "
                    + unprocessed.channels + " channels with that config.\n" + detail, detail.toString());
        } catch (Exception e) {
            publish("Probe failed: " + e.getMessage(), "", 0, true);
            stopSelf();
        } finally {
            restoreDnd();
        }
    }

    private String runClaps(String sourceLabel, MicChannelProbe.Attempt cfg) throws Exception {
        StringBuilder sb = new StringBuilder();
        sb.append("Clap source ").append(sourceLabel).append("  ").append(cfg.name)
                .append("  channels=").append(cfg.channels).append('\n');
        for (int pos = 0; pos < CLAP_WHERE.length; pos++) {
            cue.stepChange();
            cue.say(CLAP_WHERE[pos] + " Five claps.");
            publish(CLAP_WHERE[pos], CLAP_WHERE[pos], 40, false);
            countdown321();
            List<short[]> windows = new ArrayList<>();
            int tries = 0;
            while (windows.size() < CLAPS && tries < CLAPS * 4) {
                tries++;
                publish(sourceLabel + " clap " + (pos + 1) + "/3: " + windows.size() + " of " + CLAPS, "", 45 + pos * 8, false);
                cue.clapNow();
                waitUnmuted();
                short[] pcm = listen(cfg, 3500);
                if (pcm == null) {
                    cue.missed();
                    cue.say("Missed, clap again.");
                    continue;
                }
                windows.add(pcm);
                cue.caught();
                cue.say(windows.size() + " of five");
            }
            sb.append(pairSummary(cfg, CLAP_WHERE[pos], windows));
        }
        return sb.toString();
    }

    private String runMapping(MicChannelProbe.Attempt cfg) throws Exception {
        StringBuilder sb = new StringBuilder("Channel mapping on ").append(cfg.name).append('\n');
        for (int mic = 0; mic < MAP_WHERE.length; mic++) {
            cue.stepChange();
            cue.say("Keep the phone face down. " + MAP_WHERE[mic]);
            publish("Mic tap " + (mic + 1), MAP_WHERE[mic], 80, false);
            countdown321();
            short[] pcm = null;
            for (int retry = 0; retry < 3 && pcm == null; retry++) {
                cue.clapNow();
                waitUnmuted();
                pcm = listen(cfg, 3500);
                if (pcm == null) {
                    cue.missed();
                    cue.say("Missed, tap again.");
                }
            }
            if (pcm == null) {
                sb.append("Mic").append(mic + 1).append(" tap not captured.\n");
                continue;
            }
            int frames = pcm.length / Math.max(1, cfg.channels);
            sb.append(String.format(Locale.US, "Mic%d loudest ch%d, earliest ch%d\n", mic + 1,
                    MicProbeMath.loudestChannel(pcm, cfg.channels, frames),
                    MicProbeMath.earliestChannel(pcm, cfg.channels, frames, cfg.sampleRate)));
        }
        return sb.toString();
    }

    private String pairSummary(MicChannelProbe.Attempt cfg, String where, List<short[]> windows) {
        StringBuilder sb = new StringBuilder(where).append("  captured ").append(windows.size()).append('\n');
        if (windows.isEmpty()) return sb.append("  no usable claps\n").toString();
        int ch = cfg.channels;
        for (int c = 1; c < ch; c++) {
            double[] limited = new double[windows.size()];
            double[] wide = new double[windows.size()];
            for (int i = 0; i < windows.size(); i++) {
                short[] w = windows.get(i);
                int frames = w.length / ch;
                double[] ref = MicProbeMath.toDouble(w, 0, ch, frames);
                double[] other = MicProbeMath.toDouble(w, c, ch, frames);
                limited[i] = MicProbeMath.delayMicros(MicProbeMath.delaySecondsLimited(ref, other, cfg.sampleRate, 0.0006));
                wide[i] = MicProbeMath.delayMicros(MicProbeMath.delaySeconds(ref, other, cfg.sampleRate));
            }
            double[] kept = MicProbeMath.rejectOutliers(limited);
            sb.append(String.format(Locale.US,
                    "  ch0-ch%d limited median %.1f us (%.1f mm)  MAD %.1f us  kept %d/%d\n",
                    c, MicProbeMath.median(kept), MicProbeMath.pathMm(MicProbeMath.median(kept) / 1e6),
                    MicProbeMath.mad(kept), kept.length, limited.length));
            double wideMad = MicProbeMath.mad(wide);
            sb.append(String.format(Locale.US, "  ch0-ch%d wide median %.1f us  MAD %.1f us  %s\n",
                    c, MicProbeMath.median(wide), wideMad, wideMad < 200 ? "stable fixed offset" : "not stable"));
        }
        return sb.toString();
    }

    private short[] listen(MicChannelProbe.Attempt cfg, int millis) throws Exception {
        startAccel();
        short[] pcm = MicChannelProbe.record(cfg, millis);
        stopAccel();
        if (screenOff) { /* keep going; screen state is logged */ }
        if (accelPeak - accelBase > 1.8f) return null;
        int at = MicProbeMath.findClapFrame(pcm, cfg.channels, cfg.sampleRate);
        if (at < 0) return null;
        return MicProbeMath.windowAround(pcm, cfg.channels, at, cfg.sampleRate);
    }

    private void countdown321() throws InterruptedException {
        for (int n = 3; n >= 1; n--) {
            cue.say(Integer.toString(n));
            cue.countdownBeep();
        }
    }

    private void waitUnmuted() throws InterruptedException {
        while (cue != null && cue.muted()) Thread.sleep(20);
    }

    private void waitFaceDown() throws InterruptedException {
        startAccel();
        long deadline = System.currentTimeMillis() + 20000;
        while (System.currentTimeMillis() < deadline) {
            if (cue != null && cue.muted()) {
                Thread.sleep(50);
                continue;
            }
            if (accelZ < -7f && accelPeak - accelBase < 1.2f) {
                stopAccel();
                cue.say("Phone is face down and still.");
                return;
            }
            Thread.sleep(100);
        }
        stopAccel();
        cue.say("Continuing. Keep the phone face down and still.");
    }

    private void finishWith(String inv, List<MicChannelProbe.Attempt> attempts, String summary, String clap) {
        StringBuilder sb = new StringBuilder(AppVersion.header()).append(inv);
        sb.append("\nCapture attempts\n");
        if (attempts != null) {
            for (MicChannelProbe.Attempt a : attempts) {
                sb.append(a.ok ? "OK  " : "FAIL  ").append(a.name).append("  ").append(a.detail).append('\n');
            }
        }
        sb.append("screen turned off during probe: ").append(screenOff ? "yes" : "no").append('\n');
        sb.append('\n').append(summary);
        String text = sb.toString();
        String json = MicChannelProbe.toJson(inv, attempts, clap);
        String saved = saveReports(text, json);
        if (cue != null) {
            cue.done();
            cue.say("Done. Results saved.");
            cue.shutdown();
        }
        lastText = text;
        lastJson = json;
        publish("Done. Report saved to " + saved, summary + "\nSaved: " + saved, 100, true);
        stopSelf();
    }

    private void publish(String status, String body, int progress, boolean done) {
        lastStatus = status;
        if (body != null && body.length() > 0) lastBody = body;
        lastProgress = progress;
        lastDone = done;
        Listener l = listener;
        if (l != null) l.onUpdate(lastStatus, lastBody, progress, done, lastText, lastJson);
    }

    private String dndState() {
        AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
        String ringer = "unknown";
        if (am != null) {
            int mode = am.getRingerMode();
            ringer = mode == AudioManager.RINGER_MODE_SILENT ? "silent"
                    : mode == AudioManager.RINGER_MODE_VIBRATE ? "vibrate" : "normal";
        }
        String filter = "unknown";
        if (Build.VERSION.SDK_INT >= 23) {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) filter = String.valueOf(nm.getCurrentInterruptionFilter());
        }
        return "ringer " + ringer + ", interruption filter " + filter;
    }

    private boolean dndActive() {
        AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
        if (am != null && am.getRingerMode() != AudioManager.RINGER_MODE_NORMAL) return true;
        if (Build.VERSION.SDK_INT >= 23) {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            return nm != null && nm.getCurrentInterruptionFilter() != NotificationManager.INTERRUPTION_FILTER_ALL;
        }
        return false;
    }

    private boolean maybeLiftDnd() {
        if (Build.VERSION.SDK_INT < 23) return false;
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm == null || !nm.isNotificationPolicyAccessGranted()) return false;
        savedFilter = nm.getCurrentInterruptionFilter();
        nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALL);
        dndChanged = true;
        return true;
    }

    private void restoreDnd() {
        if (!dndChanged || Build.VERSION.SDK_INT < 23) return;
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null && nm.isNotificationPolicyAccessGranted() && savedFilter > 0) {
            nm.setInterruptionFilter(savedFilter);
        }
        dndChanged = false;
    }

    private void startInForeground() {
        String channel = "mic-probe";
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel ch = new NotificationChannel(channel, "Mic probe", NotificationManager.IMPORTANCE_LOW);
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.createNotificationChannel(ch);
        }
        Intent open = new Intent(this, MicProbeActivity.class);
        int flags = Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0;
        PendingIntent pi = PendingIntent.getActivity(this, 0, open, flags);
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, channel) : new Notification.Builder(this);
        Notification n = b.setContentTitle("Mic channel probe")
                .setContentText("Probe running")
                .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .setContentIntent(pi)
                .setOngoing(true)
                .build();
        if (Build.VERSION.SDK_INT >= 29) startForeground(91, n, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
        else startForeground(91, n);
    }

    private void acquireWake() {
        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        if (pm == null) return;
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "infraharmonic:micprobe");
        wakeLock.acquire(30 * 60 * 1000L);
    }

    private void startAccel() {
        accelPeak = 0;
        accelBase = 9.8f;
        sensors = (SensorManager) getSystemService(SENSOR_SERVICE);
        if (sensors == null) return;
        Sensor a = sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
        if (a != null) sensors.registerListener(this, a, SensorManager.SENSOR_DELAY_GAME);
    }

    private void stopAccel() {
        if (sensors != null) sensors.unregisterListener(this);
    }

    @Override
    public void onSensorChanged(SensorEvent event) {
        float mag = (float) Math.sqrt(event.values[0] * event.values[0]
                + event.values[1] * event.values[1] + event.values[2] * event.values[2]);
        accelZ = event.values[2];
        if (cue != null && cue.muted()) return;
        if (accelPeak == 0) accelBase = mag;
        if (mag > accelPeak) accelPeak = mag;
        float dip = accelBase - mag;
        if (dip > accelPeak - accelBase) accelPeak = accelBase + dip;
    }

    @Override public void onAccuracyChanged(Sensor sensor, int accuracy) {}

    private String saveReports(String text, String json) {
        String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date());
        String txtName = "mic-probe-" + stamp + ".txt";
        String jsonName = "mic-probe-" + stamp + ".json";
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                writeMedia(txtName, "text/plain", text);
                writeMedia(jsonName, "application/json", json);
                return "Documents/InfraharmonicDetector/" + txtName;
            }
            File dir = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS), "InfraharmonicDetector");
            if (!dir.exists() && !dir.mkdirs()) throw new Exception("mkdir");
            writeFile(new File(dir, txtName), text);
            writeFile(new File(dir, jsonName), json);
            return dir.getAbsolutePath() + "/" + txtName;
        } catch (Exception e) {
            return "save failed: " + e.getMessage();
        }
    }

    private void writeMedia(String name, String mime, String content) throws Exception {
        ContentValues values = new ContentValues();
        values.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
        values.put(MediaStore.MediaColumns.MIME_TYPE, mime);
        values.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOCUMENTS + "/InfraharmonicDetector");
        Uri uri = getContentResolver().insert(MediaStore.Files.getContentUri("external"), values);
        if (uri == null) throw new Exception("MediaStore insert failed");
        OutputStream out = getContentResolver().openOutputStream(uri);
        if (out == null) throw new Exception("open failed");
        out.write(content.getBytes("UTF-8"));
        out.close();
    }

    private static void writeFile(File file, String content) throws Exception {
        FileOutputStream out = new FileOutputStream(file);
        out.write(content.getBytes("UTF-8"));
        out.close();
    }

    @Override
    public void onDestroy() {
        active = false;
        try { unregisterReceiver(screenRx); } catch (Exception ignored) {}
        if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        restoreDnd();
        stopAccel();
        if (cue != null) cue.shutdown();
        super.onDestroy();
    }
}
