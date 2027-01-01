package org.woheller69.audio_analyzer_for_android;

import android.annotation.SuppressLint;
import android.content.Context;
import android.media.AudioDeviceInfo;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.media.MicrophoneInfo;
import android.os.Build;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Tries AudioRecord mic configurations and records a short clap capture. */
public final class MicChannelProbe {
    private MicChannelProbe() {}

    public static final class Attempt {
        public String name;
        public boolean ok;
        public String detail;
        public int channels;
        public int sampleRate;
        public int source;
        public boolean indexMask;
        public int mask;
    }

    public static String inventory(Context context) {
        StringBuilder sb = new StringBuilder();
        sb.append(ProbeBands.MIC_MAP);
        sb.append("AAudio/Oboe is not in this project. Probe uses AudioRecord only.\n\n");
        AudioManager am = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
        if (am == null) return sb.append("AudioManager missing\n").toString();
        if (Build.VERSION.SDK_INT >= 23) {
            sb.append("Input devices\n");
            for (AudioDeviceInfo d : am.getDevices(AudioManager.GET_DEVICES_INPUTS)) {
                sb.append(String.format(Locale.US, "  id=%d type=%d name=%s\n", d.getId(), d.getType(), d.getProductName()));
                sb.append("    channelCounts=").append(join(d.getChannelCounts())).append('\n');
                sb.append("    channelMasks=").append(join(d.getChannelMasks())).append('\n');
                sb.append("    channelIndexMasks=").append(join(d.getChannelIndexMasks())).append('\n');
                sb.append("    sampleRates=").append(join(d.getSampleRates())).append('\n');
                if (Build.VERSION.SDK_INT >= 28) sb.append("    address=").append(d.getAddress()).append('\n');
            }
        } else {
            sb.append("Device listing needs Android 6 or later.\n");
        }
        if (Build.VERSION.SDK_INT >= 28) {
            sb.append("\nMicrophones\n");
            try {
                List<MicrophoneInfo> mics = am.getMicrophones();
                for (MicrophoneInfo m : mics) {
                    MicrophoneInfo.Coordinate3F p = m.getPosition();
                    MicrophoneInfo.Coordinate3F o = m.getOrientation();
                    sb.append(String.format(Locale.US,
                            "  id=%d addr=%s loc=%d dir=%d sens=%.2f\n    pos=%.3f,%.3f,%.3f orient=%.3f,%.3f,%.3f\n",
                            m.getId(), m.getAddress(), m.getLocation(), m.getDirectionality(), m.getSensitivity(),
                            p.x, p.y, p.z, o.x, o.y, o.z));
                    sb.append("    freq=").append(m.getFrequencyResponse()).append('\n');
                    sb.append("    map=").append(m.getChannelMapping()).append('\n');
                }
                if (mics.isEmpty()) sb.append("  none reported\n");
            } catch (Exception e) {
                sb.append("  getMicrophones failed: ").append(e.getMessage()).append('\n');
            }
        } else {
            sb.append("\nMicrophoneInfo needs Android 9 or later.\n");
        }
        return sb.toString();
    }

    public interface Progress {
        void onAttempt(int index, int total, String name);
    }

    @SuppressLint("MissingPermission")
    public static List<Attempt> runAttempts() {
        return runAttempts(null);
    }

    @SuppressLint("MissingPermission")
    public static List<Attempt> runAttempts(Progress progress) {
        List<Attempt> out = new ArrayList<>();
        int[] sources = {
                MediaRecorder.AudioSource.MIC,
                MediaRecorder.AudioSource.CAMCORDER,
                MediaRecorder.AudioSource.VOICE_RECOGNITION
        };
        if (Build.VERSION.SDK_INT >= 24) {
            sources = new int[] {
                    MediaRecorder.AudioSource.MIC,
                    MediaRecorder.AudioSource.CAMCORDER,
                    MediaRecorder.AudioSource.UNPROCESSED,
                    MediaRecorder.AudioSource.VOICE_RECOGNITION
            };
        }
        int[] posMasks = {
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.CHANNEL_IN_STEREO
        };
        int[] indexMasks = {0x1, 0x3, 0x7, 0xF};
        int total = sources.length * (posMasks.length + 1 + (Build.VERSION.SDK_INT >= 23 ? indexMasks.length : 0));
        int index = 0;
        for (int src : sources) {
            for (int mask : posMasks) {
                if (progress != null) progress.onAttempt(++index, total, sourceName(src) + " position 0x" + Integer.toHexString(mask));
                out.add(tryPosition(src, mask));
            }
            if (progress != null) progress.onAttempt(++index, total, sourceName(src) + " front-back");
            out.add(tryFrontBack(src));
            if (Build.VERSION.SDK_INT >= 23) {
                for (int mask : indexMasks) {
                    if (progress != null) progress.onAttempt(++index, total, sourceName(src) + " index 0x" + Integer.toHexString(mask));
                    out.add(tryIndex(src, mask));
                }
            }
        }
        return out;
    }

    public static Attempt findConfig(List<Attempt> attempts, int source, int mask) {
        if (attempts == null) return null;
        for (Attempt a : attempts) {
            if (a.ok && a.source == source && a.indexMask && a.mask == mask && a.channels >= 2) return a;
        }
        return null;
    }

    public static Attempt clapConfig(List<Attempt> attempts, int source) {
        Attempt a = findConfig(attempts, source, 0xF);
        if (a != null) return a;
        return findConfig(attempts, source, 0x7);
    }

    public static Attempt best(List<Attempt> attempts) {
        Attempt best = null;
        for (Attempt a : attempts) {
            if (!a.ok) continue;
            if (best == null || a.channels > best.channels) best = a;
            else if (a.channels == best.channels && a.detail != null && a.detail.contains("distinct")
                    && (best.detail == null || !best.detail.contains("distinct"))) best = a;
        }
        return best;
    }

    @SuppressLint("MissingPermission")
    public static short[] record(Attempt cfg, int millis) throws Exception {
        AudioRecord rec = open(cfg);
        if (rec == null) throw new Exception("could not reopen " + cfg.name);
        int frames = Math.max(1, cfg.sampleRate * millis / 1000);
        short[] buf = new short[frames * Math.max(1, cfg.channels)];
        rec.startRecording();
        int got = 0;
        long deadline = System.currentTimeMillis() + millis + 1500L;
        while (got < buf.length && System.currentTimeMillis() < deadline) {
            int n = rec.read(buf, got, buf.length - got);
            if (n <= 0) break;
            got += n;
        }
        rec.stop();
        rec.release();
        if (got < buf.length) {
            short[] cut = new short[got];
            System.arraycopy(buf, 0, cut, 0, got);
            return cut;
        }
        return buf;
    }

    public static String clapReport(Attempt cfg, short[] pcm) {
        int ch = Math.max(1, cfg.channels);
        int frames = pcm.length / ch;
        StringBuilder sb = new StringBuilder();
        sb.append(String.format(Locale.US, "Clap capture %s  channels=%d  rate=%d  frames=%d\n",
                cfg.name, ch, cfg.sampleRate, frames));
        if (ch < 2) {
            sb.append("Only one channel. No pairwise delay.\n");
            return sb.toString();
        }
        double[] ref = MicProbeMath.toDouble(pcm, 0, ch, frames);
        for (int c = 1; c < ch; c++) {
            double[] other = MicProbeMath.toDouble(pcm, c, ch, frames);
            double delay = MicProbeMath.delaySeconds(ref, other, cfg.sampleRate);
            sb.append(String.format(Locale.US,
                    "  ch0 vs ch%d  delay %.1f us  path %.1f mm\n",
                    c, MicProbeMath.delayMicros(delay), MicProbeMath.pathMm(delay)));
        }
        return sb.toString();
    }

    public static String toJson(String inventory, List<Attempt> attempts, String clap) {
        try {
            JSONObject root = new JSONObject();
            root.put("appVersion", AppVersion.full());
            root.put("inventory", inventory);
            JSONArray arr = new JSONArray();
            for (Attempt a : attempts) {
                JSONObject o = new JSONObject();
                o.put("name", a.name);
                o.put("ok", a.ok);
                o.put("channels", a.channels);
                o.put("sampleRate", a.sampleRate);
                o.put("detail", a.detail);
                arr.put(o);
            }
            root.put("attempts", arr);
            root.put("clap", clap == null ? "" : clap);
            root.put("micMap", ProbeBands.MIC_MAP);
            root.put("report", clap == null ? "" : clap);
            return root.toString(2);
        } catch (Exception e) {
            return "{\"error\":\"" + e.getMessage() + "\"}";
        }
    }

    @SuppressLint("MissingPermission")
    private static Attempt tryPosition(int source, int mask) {
        Attempt a = new Attempt();
        a.source = source;
        a.mask = mask;
        a.name = sourceName(source) + " position 0x" + Integer.toHexString(mask);
        int rate = 48000;
        int min = AudioRecord.getMinBufferSize(rate, mask, AudioFormat.ENCODING_PCM_16BIT);
        if (min <= 0) {
            rate = 16000;
            min = AudioRecord.getMinBufferSize(rate, mask, AudioFormat.ENCODING_PCM_16BIT);
        }
        if (min <= 0) {
            a.detail = "buffer size rejected";
            return a;
        }
        AudioRecord rec = null;
        try {
            rec = new AudioRecord(source, rate, mask, AudioFormat.ENCODING_PCM_16BIT, min * 2);
            return finish(a, rec);
        } catch (Exception e) {
            a.detail = e.getMessage();
            return a;
        } finally {
            if (rec != null) rec.release();
        }
    }

    private static Attempt tryFrontBack(int source) {
        int mask = AudioFormat.CHANNEL_IN_FRONT | AudioFormat.CHANNEL_IN_BACK;
        Attempt a = tryPosition(source, mask);
        a.name = sourceName(source) + " front-back";
        return a;
    }

    @SuppressLint("MissingPermission")
    private static Attempt tryIndex(int source, int mask) {
        Attempt a = new Attempt();
        a.source = source;
        a.mask = mask;
        a.indexMask = true;
        a.name = sourceName(source) + " index 0x" + Integer.toHexString(mask);
        try {
            AudioFormat format = new AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(48000)
                    .setChannelIndexMask(mask)
                    .build();
            AudioRecord rec = new AudioRecord.Builder()
                    .setAudioSource(source)
                    .setAudioFormat(format)
                    .build();
            Attempt done = finish(a, rec);
            rec.release();
            return done;
        } catch (Exception e) {
            a.detail = e.getMessage();
            return a;
        }
    }

    private static Attempt finish(Attempt a, AudioRecord rec) {
        if (rec.getState() != AudioRecord.STATE_INITIALIZED) {
            a.detail = "not initialized";
            return a;
        }
        a.channels = rec.getChannelCount();
        a.sampleRate = rec.getSampleRate();
        int frames = Math.min(a.sampleRate / 5, 4096);
        short[] buf = new short[frames * Math.max(1, a.channels)];
        rec.startRecording();
        int got = rec.read(buf, 0, buf.length);
        rec.stop();
        if (got <= 0) {
            a.detail = "read failed " + got;
            return a;
        }
        int n = got / Math.max(1, a.channels);
        StringBuilder d = new StringBuilder();
        d.append(String.format(Locale.US, "ok channels=%d rate=%d", a.channels, a.sampleRate));
        boolean anyDistinct = false;
        for (int c = 0; c < a.channels; c++) {
            d.append(String.format(Locale.US, " rms%d=%.1f", c, MicProbeMath.rms(buf, c, a.channels, n)));
        }
        for (int i = 0; i < a.channels; i++) {
            for (int j = i + 1; j < a.channels; j++) {
                double corr = MicProbeMath.correlation(buf, i, j, a.channels, n);
                double ra = MicProbeMath.rms(buf, i, a.channels, n);
                double rb = MicProbeMath.rms(buf, j, a.channels, n);
                boolean dup = MicProbeMath.looksDuplicated(corr, ra, rb);
                if (!dup) anyDistinct = true;
                d.append(String.format(Locale.US, " corr%d%d=%.3f %s", i, j, corr, dup ? "duplicated" : "distinct"));
            }
        }
        if (a.channels >= 2) d.append(anyDistinct ? " distinct" : " duplicated");
        a.ok = true;
        a.detail = d.toString();
        return a;
    }

    @SuppressLint("MissingPermission")
    private static AudioRecord open(Attempt cfg) {
        try {
            if (cfg.indexMask && Build.VERSION.SDK_INT >= 23) {
                AudioFormat format = new AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(cfg.sampleRate)
                        .setChannelIndexMask(cfg.mask)
                        .build();
                AudioRecord rec = new AudioRecord.Builder()
                        .setAudioSource(cfg.source)
                        .setAudioFormat(format)
                        .build();
                return rec.getState() == AudioRecord.STATE_INITIALIZED ? rec : null;
            }
            int min = AudioRecord.getMinBufferSize(cfg.sampleRate, cfg.mask, AudioFormat.ENCODING_PCM_16BIT);
            AudioRecord rec = new AudioRecord(cfg.source, cfg.sampleRate, cfg.mask, AudioFormat.ENCODING_PCM_16BIT, Math.max(min, 2048) * 2);
            return rec.getState() == AudioRecord.STATE_INITIALIZED ? rec : null;
        } catch (Exception e) {
            return null;
        }
    }

    private static String sourceName(int src) {
        if (src == MediaRecorder.AudioSource.MIC) return "MIC";
        if (src == MediaRecorder.AudioSource.CAMCORDER) return "CAMCORDER";
        if (src == MediaRecorder.AudioSource.VOICE_RECOGNITION) return "VOICE_RECOGNITION";
        if (Build.VERSION.SDK_INT >= 24 && src == MediaRecorder.AudioSource.UNPROCESSED) return "UNPROCESSED";
        return "source" + src;
    }

    private static String join(int[] v) {
        if (v == null || v.length == 0) return "[]";
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < v.length; i++) {
            if (i > 0) sb.append(',');
            sb.append(v[i]);
        }
        return sb.append(']').toString();
    }
}
