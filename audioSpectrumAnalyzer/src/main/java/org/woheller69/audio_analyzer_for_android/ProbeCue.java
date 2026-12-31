package org.woheller69.audio_analyzer_for_android;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.os.Bundle;
import android.os.Build;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;

import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Spoken or beeped probe cues, plus vibration.
 * Detection stays muted until muteUntil, including a short tail after each cue.
 */
public final class ProbeCue {
    private final Context context;
    private TextToSpeech tts;
    private volatile boolean ttsReady;
    private volatile long muteUntilNs;
    private final Object speakLock = new Object();
    private CountDownLatch speakDone;

    public ProbeCue(Context context) {
        this.context = context.getApplicationContext();
    }

    public boolean startTts() {
        final CountDownLatch ready = new CountDownLatch(1);
        tts = new TextToSpeech(context, status -> {
            ttsReady = status == TextToSpeech.SUCCESS;
            if (ttsReady) {
                tts.setLanguage(Locale.US);
                if (Build.VERSION.SDK_INT >= 21) {
                    tts.setAudioAttributes(new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ALARM)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build());
                }
                tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                    @Override public void onStart(String utteranceId) {}
                    @Override public void onDone(String utteranceId) { finishSpeak(); }
                    @Override public void onError(String utteranceId) { finishSpeak(); }
                });
            }
            ready.countDown();
        });
        try { ready.await(3, TimeUnit.SECONDS); } catch (InterruptedException ignored) {}
        if (ttsReady && tts.getEngines() != null && tts.getEngines().isEmpty()) ttsReady = false;
        return ttsReady;
    }

    public boolean ttsAvailable() { return ttsReady; }

    public boolean volumeVeryLow() {
        AudioManager am = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
        if (am == null) return false;
        int max = am.getStreamMaxVolume(AudioManager.STREAM_ALARM);
        int now = am.getStreamVolume(AudioManager.STREAM_ALARM);
        return max > 0 && now * 5 < max;
    }

    public boolean muted() {
        return System.nanoTime() < muteUntilNs;
    }

    public void say(String text) {
        extendMute(400);
        if (ttsReady) {
            speakDone = new CountDownLatch(1);
            if (Build.VERSION.SDK_INT >= 21) {
                Bundle params = new Bundle();
                params.putInt(TextToSpeech.Engine.KEY_PARAM_STREAM, AudioManager.STREAM_ALARM);
                tts.speak(text, TextToSpeech.QUEUE_FLUSH, params, "probe");
            } else {
                tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "probe");
            }
            try { speakDone.await(12, TimeUnit.SECONDS); } catch (InterruptedException ignored) {}
        } else {
            beep(ToneGenerator.TONE_PROP_BEEP, 180);
        }
        extendMute(300);
    }

    public void clapNow() {
        vibrateClapNow();
        beep(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, 220);
        extendMute(300);
    }

    public void caught() {
        vibrateCaught();
        beep(ToneGenerator.TONE_PROP_ACK, 120);
        extendMute(300);
    }

    public void missed() {
        vibrateMissed();
        beep(ToneGenerator.TONE_PROP_NACK, 280);
        extendMute(300);
    }

    public void stepChange() {
        vibrateStep();
        beep(ToneGenerator.TONE_CDMA_PIP, 160);
        extendMute(300);
    }

    public void done() {
        vibrateDone();
        beep(ToneGenerator.TONE_CDMA_CONFIRM, 300);
        extendMute(300);
    }

    public void countdownBeep() {
        beep(ToneGenerator.TONE_PROP_BEEP2, 90);
        extendMute(300);
    }

    public void shutdown() {
        if (tts != null) {
            tts.stop();
            tts.shutdown();
            tts = null;
        }
        ttsReady = false;
    }

    private void finishSpeak() {
        CountDownLatch latch = speakDone;
        if (latch != null) latch.countDown();
    }

    private void beep(int tone, int ms) {
        ToneGenerator tg = null;
        try {
            tg = new ToneGenerator(AudioManager.STREAM_ALARM, 90);
            tg.startTone(tone, ms);
            Thread.sleep(ms + 40);
        } catch (Exception ignored) {
        } finally {
            if (tg != null) tg.release();
        }
    }

    private void extendMute(int tailMs) {
        long until = System.nanoTime() + tailMs * 1_000_000L;
        if (until > muteUntilNs) muteUntilNs = until;
    }

    private Vibrator vibrator() {
        return (Vibrator) context.getSystemService(Context.VIBRATOR_SERVICE);
    }

    private void vibrateClapNow() {
        Vibrator v = vibrator();
        if (v == null) return;
        if (Build.VERSION.SDK_INT >= 29) {
            v.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_CLICK));
        } else if (Build.VERSION.SDK_INT >= 26) {
            v.vibrate(VibrationEffect.createOneShot(40, VibrationEffect.DEFAULT_AMPLITUDE));
        } else {
            v.vibrate(40);
        }
        extendMute(200);
    }

    private void vibrateCaught() {
        pattern(new long[] {0, 30, 60, 30});
    }

    private void vibrateMissed() {
        pattern(new long[] {0, 220});
    }

    private void vibrateStep() {
        pattern(new long[] {0, 40, 80, 40, 80, 80});
    }

    private void vibrateDone() {
        pattern(new long[] {0, 60, 50, 60, 50, 180});
    }

    private void pattern(long[] timings) {
        Vibrator v = vibrator();
        if (v == null) return;
        long total = 0;
        for (long t : timings) total += t;
        if (Build.VERSION.SDK_INT >= 26) {
            v.vibrate(VibrationEffect.createWaveform(timings, -1));
        } else {
            v.vibrate(timings, -1);
        }
        extendMute((int) total + 300);
    }
}
