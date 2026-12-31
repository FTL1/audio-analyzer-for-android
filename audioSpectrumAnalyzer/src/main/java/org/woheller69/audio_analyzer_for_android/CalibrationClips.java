package org.woheller69.audio_analyzer_for_android;

import android.content.Context;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Generated calibration clips: 1 kHz tone, pink noise, and a log sweep.
 * Written as WAV so they can be played on a reference speaker or shared.
 */
public final class CalibrationClips {
    private CalibrationClips() {}

    public static File writeAll(Context context) throws Exception {
        File dir = new File(context.getFilesDir(), "calibration_clips");
        if (!dir.exists() && !dir.mkdirs()) throw new Exception("clip dir");
        writeWav(new File(dir, "tone_1khz.wav"), tone(48000, 2.0, 1000));
        writeWav(new File(dir, "pink_noise.wav"), pink(48000, 4.0));
        writeWav(new File(dir, "log_sweep.wav"), sweep(48000, 4.0, 20, 20000));
        return dir;
    }

    static short[] tone(int fs, double sec, double hz) {
        int n = (int) (fs * sec);
        short[] x = new short[n];
        for (int i = 0; i < n; i++) {
            x[i] = (short) (0.4 * 32767 * Math.sin(2 * Math.PI * hz * i / fs));
        }
        return x;
    }

    static short[] pink(int fs, double sec) {
        int n = (int) (fs * sec);
        short[] x = new short[n];
        double b0 = 0, b1 = 0, b2 = 0, b3 = 0, b4 = 0, b5 = 0, b6 = 0;
        java.util.Random rng = new java.util.Random(1);
        for (int i = 0; i < n; i++) {
            double w = rng.nextGaussian();
            b0 = 0.99886 * b0 + w * 0.0555179;
            b1 = 0.99332 * b1 + w * 0.0750759;
            b2 = 0.96900 * b2 + w * 0.1538520;
            b3 = 0.86650 * b3 + w * 0.3104856;
            b4 = 0.55000 * b4 + w * 0.5329522;
            b5 = -0.7616 * b5 - w * 0.0168980;
            double p = b0 + b1 + b2 + b3 + b4 + b5 + b6 + w * 0.5362;
            b6 = w * 0.115926;
            x[i] = (short) Math.max(-32767, Math.min(32767, p * 1200));
        }
        return x;
    }

    static short[] sweep(int fs, double sec, double f0, double f1) {
        int n = (int) (fs * sec);
        short[] x = new short[n];
        double k = Math.log(f1 / f0);
        for (int i = 0; i < n; i++) {
            double t = i / (double) fs;
            double phase = 2 * Math.PI * f0 * sec / k * (Math.exp(t / sec * k) - 1);
            x[i] = (short) (0.4 * 32767 * Math.sin(phase));
        }
        return x;
    }

    static void writeWav(File file, short[] pcm) throws Exception {
        int data = pcm.length * 2;
        ByteBuffer hdr = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN);
        hdr.put("RIFF".getBytes("US-ASCII"));
        hdr.putInt(36 + data);
        hdr.put("WAVE".getBytes("US-ASCII"));
        hdr.put("fmt ".getBytes("US-ASCII"));
        hdr.putInt(16);
        hdr.putShort((short) 1);
        hdr.putShort((short) 1);
        hdr.putInt(48000);
        hdr.putInt(48000 * 2);
        hdr.putShort((short) 2);
        hdr.putShort((short) 16);
        hdr.put("data".getBytes("US-ASCII"));
        hdr.putInt(data);
        FileOutputStream out = new FileOutputStream(file);
        out.write(hdr.array());
        ByteBuffer body = ByteBuffer.allocate(data).order(ByteOrder.LITTLE_ENDIAN);
        for (short s : pcm) body.putShort(s);
        out.write(body.array());
        out.close();
    }
}
