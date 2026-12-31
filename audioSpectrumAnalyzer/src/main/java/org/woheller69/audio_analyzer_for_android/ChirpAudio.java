package org.woheller69.audio_analyzer_for_android;

import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.AudioTrack;
import android.media.MediaRecorder;
import android.os.SystemClock;

/**
 * Emits and records the ranging chirp. Two-way timestamps are filled by the session protocol.
 */
class ChirpAudio {
    static final int FS = 48000;

    static short[] chirpPcm() {
        double[] x = SyncMath.chirp(FS / 20, FS, 1800, 4200); // 50 ms
        short[] pcm = new short[x.length];
        for (int i = 0; i < x.length; i++) pcm[i] = (short) (x[i] * 20000);
        return pcm;
    }

    static long playChirp() {
        short[] pcm = chirpPcm();
        AudioTrack track = new AudioTrack(AudioManager.STREAM_MUSIC, FS,
                AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT,
                pcm.length * 2, AudioTrack.MODE_STATIC);
        track.write(pcm, 0, pcm.length);
        long t = SystemClock.elapsedRealtimeNanos();
        track.play();
        try { Thread.sleep(80); } catch (InterruptedException ignored) {}
        track.release();
        return t;
    }

    static final class Heard {
        long elapsedNs;
        boolean found;
    }

    static Heard listen(int millis) {
        Heard h = new Heard();
        int min = AudioRecord.getMinBufferSize(FS, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        AudioRecord rec = new AudioRecord(MediaRecorder.AudioSource.UNPROCESSED, FS,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, Math.max(min, FS));
        if (rec.getState() != AudioRecord.STATE_INITIALIZED) {
            rec.release();
            rec = new AudioRecord(MediaRecorder.AudioSource.MIC, FS,
                    AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, Math.max(min, FS));
        }
        int n = FS * millis / 1000;
        short[] buf = new short[n];
        long start = SystemClock.elapsedRealtimeNanos();
        rec.startRecording();
        int got = 0;
        while (got < n) {
            int r = rec.read(buf, got, n - got);
            if (r <= 0) break;
            got += r;
        }
        rec.stop();
        rec.release();
        double[] x = new double[got];
        for (int i = 0; i < got; i++) x[i] = buf[i] / 32768.0;
        double[] chirp = SyncMath.chirp(FS / 20, FS, 1800, 4200);
        int best = 0;
        double bestV = 0;
        int step = 8;
        for (int off = 0; off + chirp.length < got; off += step) {
            double s = 0;
            for (int i = 0; i < chirp.length; i += 4) s += x[off + i] * chirp[i];
            if (s > bestV) { bestV = s; best = off; }
        }
        h.found = bestV > 2;
        h.elapsedNs = start + (long) (best * 1e9 / FS);
        return h;
    }
}
