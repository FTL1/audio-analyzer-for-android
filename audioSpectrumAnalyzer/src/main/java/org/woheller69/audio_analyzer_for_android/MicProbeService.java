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
            "Tap lightly with a fingernail directly on the phone edge, right next to the bottom mic opening by the USB-C port. Do not tap the towel or the table.",
            "Tap lightly with a fingernail directly on the top edge, right next to the top mic opening. Do not tap the towel or the table.",
            "Tap lightly with a fingernail directly on the camera bar, right next to the rear mic opening. Do not tap the towel or the table."
    };
    private static final int CLAP_LISTEN_MS = 1750;

    static volatile Listener listener;
    static volatile boolean active;
    static volatile String lastStatus = "";
    static volatile String lastBody = "";
    static volatile int lastProgress;
    static volatile boolean lastDone;
    static volatile boolean paused;
    static volatile boolean stopRequested;
    static volatile String lastText = "";
    static volatile String lastJson = "";

    private ProbeCue cue;
    private SensorManager sensors;
    private android.os.HandlerThread sensorThread;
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
        paused = false;
        stopRequested = false;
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
            StringBuilder detail = new StringBuilder();
            detail.append(ProbeBands.MIC_MAP);
            detail.append("service path: yes\n");
            detail.append("screen turned off during probe: ").append(screenOff ? "yes" : "no").append('\n');
            detail.append("DND or silent at start: ").append(dndNote).append('\n');
            detail.append("DND temporarily lifted: ").append(policy ? "yes" : "no").append('\n');
            detail.append(spoken ? "TTS engine available.\n" : "No TTS engine. Beep and vibration fallback.\n");
            if (unprocessed == null) {
                finishWith(inv, attempts, "UNPROCESSED index 0xf or 0x7 did not open.", detail.toString());
                return;
            }
            detail.append("Mic tests use ").append(unprocessed.name).append(" at ")
                    .append(unprocessed.sampleRate).append(" Hz.\n");
            detail.append(runClaps("UNPROCESSED", unprocessed));
            detail.append("Tap mapping removed. Clap timing maps the mics.\n");
            short[] noise = runNoise(unprocessed, detail);
            runSweep(unprocessed, noise, detail);
            runPressure(unprocessed, detail);
            runLift(detail);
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
                short[] pcm = listen(cfg, CLAP_LISTEN_MS);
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
        sb.append("Tap mapping is advisory. A fingernail tap is structure-borne, not airborne sound.\n");
        sb.append("The towel only stops table vibration. Tap the phone edge beside each mic opening.\n");
        for (int mic = 0; mic < MAP_WHERE.length; mic++) {
            cue.stepChange();
            cue.say("Keep the phone face down. The towel only stops table vibration. " + MAP_WHERE[mic]);
            publish("Mic tap " + (mic + 1), MAP_WHERE[mic], 80, false);
            countdown321();
            short[] pcm = null;
            for (int retry = 0; retry < 3 && pcm == null; retry++) {
                cue.clapNow();
                waitUnmuted();
                pcm = listen(cfg, CLAP_LISTEN_MS);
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

    private short[] runNoise(MicChannelProbe.Attempt cfg, StringBuilder detail) throws Exception {
        cue.stepChange();
        cue.say("Stay quiet for ten seconds. Noise floor measurement.");
        publish("Noise floor. Stay quiet for 10 seconds.", "", 70, false);
        countdown321();
        waitUnmuted();
        short[] pcm = MicChannelProbe.record(cfg, 10000);
        detail.append(ProbeBands.noiseReport(pcm, cfg.channels, cfg.sampleRate));
        return pcm;
    }

    private void runSweep(MicChannelProbe.Attempt cfg, short[] noise, StringBuilder detail) throws Exception {
        cue.stepChange();
        cue.say("Play the twenty hertz to twenty four kilohertz log sweep from a computer speaker. Start it when you hear the beep. Any loud broadband sweep is accepted.");
        publish("Play the log sweep from a computer speaker.", "", 76, false);
        Thread.sleep(8000);
        cue.clapNow();
        waitUnmuted();
        short[] pcm = MicChannelProbe.record(cfg, 22000);
        detail.append(ProbeBands.sweepReport(pcm, cfg.channels, cfg.sampleRate, noise, cfg.channels));
    }

    private void runPressure(MicChannelProbe.Attempt cfg, StringBuilder detail) throws Exception {
        cue.stepChange();
        cue.say("Slow pressure test. Close a door, or squeeze the phone in a sealed zip bag, for twenty seconds. Microphones and barometer record together.");
        publish("Slow pressure test. Door or sealed zip bag, 20 seconds.", "", 82, false);
        countdown321();
        waitUnmuted();
        ProbeCapture.Result cap = ProbeCapture.record(this, cfg, 20000);
        detail.append(pressureReport(cap));
    }

    private void runLift(StringBuilder detail) throws Exception {
        cue.stepChange();
        cue.say("One metre lift check. Use a tape measure. Hold the phone still.");
        publish("1 m lift check, three times.", "", 90, false);
        ProbeCapture.Result capStart = null;
        StringBuilder steps = new StringBuilder();
        double[] measured = new double[3];
        double pressurePa = 101325;
        double tempC = 15;
        for (int i = 0; i < 3; i++) {
            cue.say("Hold still.");
            ProbeCapture.Result low = recordBaroOnly(3000);
            cue.say("Lift exactly one metre. Then hold.");
            Thread.sleep(4000);
            cue.say("Hold for five seconds.");
            ProbeCapture.Result high = recordBaroOnly(5000);
            cue.say("Lower the phone and hold still.");
            Thread.sleep(3000);
            double pLow = mean(low.baroPa);
            double pHigh = mean(high.baroPa);
            measured[i] = pLow - pHigh;
            if (low.baroPa.length > 0) pressurePa = pLow;
            if (!Double.isNaN(low.tempC)) tempC = low.tempC;
            steps.append(String.format(java.util.Locale.US,
                    "  lift %d  low %.2f Pa  high %.2f Pa  step %.2f Pa  baro %.2f Hz\n",
                    i + 1, pLow, pHigh, measured[i], low.baroHz));
            if (capStart == null) capStart = low;
        }
        double expect = BaroMotion.paPerMetre(pressurePa, tempC);
        double med = MicProbeMath.median(measured);
        detail.append("1 m lift check, raw barometer, motion removal not applied to the intentional lift.\n");
        detail.append(steps);
        detail.append(String.format(java.util.Locale.US,
                "median step %.2f Pa  expected %.2f Pa  implied gain error %.1f percent\n",
                med, expect, 100.0 * BaroMotion.gainError(med, expect)));
        if (capStart != null) {
            detail.append(String.format(java.util.Locale.US,
                    "barometer sample rate during lift %.2f Hz  implied max frequency %.2f Hz\n",
                    capStart.baroHz, capStart.baroHz / 2.0));
        }
    }

    private ProbeCapture.Result recordBaroOnly(int millis) throws Exception {
        return ProbeCapture.recordSensors(this, millis);
    }

    private String pressureReport(ProbeCapture.Result cap) {
        StringBuilder sb = new StringBuilder("Slow pressure test, mics plus barometer.\n");
        sb.append(cap.sensorNote).append('\n');
        sb.append(String.format(java.util.Locale.US,
                "barometer samples %d  achieved rate %.2f Hz  implied max frequency %.2f Hz\n",
                cap.baroPa.length, cap.baroHz, cap.baroHz / 2.0));
        if (cap.baroPa.length < 16 || cap.pcm == null) {
            return sb.append("Not enough barometer samples.\n").toString();
        }
        double fs = Math.max(5.0, Math.min(50.0, cap.baroHz));
        double[] baro = ProbeBands.resample(cap.baroPa, cap.baroT, fs);
        double temp = Double.isNaN(cap.tempC) ? 15 : cap.tempC;
        double[] corrected = baro;
        if (cap.ax != null && cap.ax.length > 8 && cap.gx != null && cap.gx.length > 4) {
            double[] ax = ProbeBands.resample(cap.ax, cap.at, fs);
            double[] ay = ProbeBands.resample(cap.ay, cap.at, fs);
            double[] az = ProbeBands.resample(cap.az, cap.at, fs);
            double[] gx = ProbeBands.resample(cap.gx, cap.gt, fs);
            double[] gy = ProbeBands.resample(cap.gy, cap.gt, fs);
            double[] gz = ProbeBands.resample(cap.gz, cap.gt, fs);
            int n = baro.length;
            ax = fit(ax, n); ay = fit(ay, n); az = fit(az, n);
            gx = fit(gx, n); gy = fit(gy, n); gz = fit(gz, n);
            corrected = BaroMotion.correctSeries(baro, ax, ay, az, gx, gy, gz, fs, temp);
            double[] vert = new double[n];
            for (int i = 0; i < n; i++) vert[i] = az[i];
            double coh = ProbeBands.coherence(vert, baro, fs, 0.1, Math.min(20, fs / 2.0));
            sb.append(String.format(java.util.Locale.US,
                    "accel-vs-pressure coherence %.2f  %s\n",
                    coh, coh >= 0.6 ? "likely vibration or motion, not airborne sound" : "not flagged as vibration"));
            sb.append(String.format(java.util.Locale.US,
                    "motion removal used rho from barometer and temperature, %.2f Pa/m\n",
                    BaroMotion.paPerMetre(mean(baro), temp)));
        } else {
            sb.append("Motion removal skipped: accelerometer or gravity samples missing.\n");
        }
        int use = Math.min(3, cap.channels);
        for (ProbeBands.Band b : ProbeBands.infraBands()) {
            if (b.loHz >= fs / 2.0) break;
            double bp = ProbeBands.bandRms(corrected, fs, b.loHz, Math.min(b.hiHz, fs / 2.0));
            sb.append(b.label);
            for (int c = 0; c < use; c++) {
                double[] mic = micOnGrid(cap, c, fs, baro.length);
                double coh = ProbeBands.coherence(mic, corrected, fs, b.loHz, Math.min(b.hiHz, fs / 2.0));
                double mr = ProbeBands.bandRms(mic, fs, b.loHz, Math.min(b.hiHz, fs / 2.0));
                double ratio = bp < 1e-9 ? Double.NaN : mr / bp;
                sb.append(String.format(java.util.Locale.US, "  ch%d coh %.2f ratio %.3g", c, coh, ratio));
            }
            sb.append('\n');
        }
        sb.append("Mic versus barometer ratio is relative. Mic units are raw counts per pascal.\n");
        return sb.toString();
    }

    private static double[] micOnGrid(ProbeCapture.Result cap, int channel, double fs, int n) {
        double[] mic = ProbeBands.channel(cap.pcm, channel, cap.channels);
        // Average mic samples into the barometer grid.
        double[] out = new double[n];
        int frames = mic.length;
        for (int i = 0; i < n; i++) {
            int a = (int) ((long) i * frames / n);
            int b = (int) ((long) (i + 1) * frames / n);
            if (b <= a) b = Math.min(frames, a + 1);
            double sum = 0;
            for (int k = a; k < b && k < frames; k++) sum += mic[k];
            out[i] = sum / Math.max(1, b - a);
        }
        return out;
    }

    private static double[] fit(double[] x, int n) {
        double[] out = new double[n];
        if (x == null || x.length == 0) return out;
        for (int i = 0; i < n; i++) out[i] = x[Math.min(x.length - 1, i * x.length / n)];
        return out;
    }

    private static double mean(double[] x) {
        if (x == null || x.length == 0) return Double.NaN;
        double s = 0;
        for (double v : x) s += v;
        return s / x.length;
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
        while (paused && !stopRequested) Thread.sleep(50);
        if (stopRequested) throw new InterruptedException("stopped");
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
        wakeLock.acquire(45 * 60 * 1000L);
    }

    private void startAccel() {
        accelPeak = 0;
        accelBase = 9.8f;
        sensors = (SensorManager) getSystemService(SENSOR_SERVICE);
        if (sensors == null) return;
        Sensor a = sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
        sensorThread = new android.os.HandlerThread("probe-accel");
        sensorThread.start();
        if (a != null) sensors.registerListener(this, a, SensorManager.SENSOR_DELAY_GAME, new android.os.Handler(sensorThread.getLooper()));
    }

    private void stopAccel() {
        if (sensors != null) sensors.unregisterListener(this);
        if (sensorThread != null) sensorThread.quitSafely();
        sensorThread = null;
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
