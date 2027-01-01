/* Copyright 2014 Eddy Xiao <bewantbe@gmail.com>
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
import android.content.pm.PackageManager;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.audiofx.AutomaticGainControl;
import android.os.Build;
import android.os.SystemClock;
import android.util.Log;

import androidx.core.app.ActivityCompat;

import java.util.Arrays;

/**
 * Read a snapshot of audio data at a regular interval, and compute the FFT
 * @author suhler@google.com
 *         bewantbe@gmail.com
 * Ref:
 *   https://developer.android.com/guide/topics/media/mediarecorder.html#example
 *   https://developer.android.com/reference/android/media/audiofx/AutomaticGainControl.html
 *
 * TODO:
 *   See also: High-Performance Audio
 *   https://developer.android.com/ndk/guides/audio/index.html
 *   https://developer.android.com/ndk/guides/audio/aaudio/aaudio.html
 */

class SamplingLoop extends Thread {
    private final String TAG = "SamplingLoop";
    private volatile boolean isRunning = true;
    private volatile boolean isPaused1 = false;
    private STFT stft;   // use with care
    private final AnalyzerParameters analyzerParam;

    private SineGenerator sineGen1;
    private SineGenerator sineGen2;
    private double[] spectrumDBcopy;   // XXX, transfers data from SamplingLoop to AnalyzerGraphic

    private final AnalyzerActivity activity;
    private volatile SensorSampler sensorSampler;

    volatile double wavSecRemain;
    volatile double wavSec = 0;

    SamplingLoop(AnalyzerActivity _activity, AnalyzerParameters _analyzerParam) {
        activity = _activity;
        analyzerParam = _analyzerParam;

        isPaused1 = ((SelectorText) activity.findViewById(R.id.run)).getValue().equals("stop");
        // Signal sources for testing
        double fq0 = Double.parseDouble(activity.getString(R.string.test_signal_1_freq1));
        double amp0 = Math.pow(10, 1 / 20.0 * Double.parseDouble(activity.getString(R.string.test_signal_1_db1)));
        double fq1 = Double.parseDouble(activity.getString(R.string.test_signal_2_freq1));
        double amp1 = Math.pow(10, 1 / 20.0 * Double.parseDouble(activity.getString(R.string.test_signal_2_db1)));
        double fq2 = Double.parseDouble(activity.getString(R.string.test_signal_2_freq2));
        double amp2 = Math.pow(10, 1 / 20.0 * Double.parseDouble(activity.getString(R.string.test_signal_2_db2)));
        if (analyzerParam.audioSourceId == 1000) {
            sineGen1 = new SineGenerator(fq0, analyzerParam.sampleRate, analyzerParam.SAMPLE_VALUE_MAX * amp0);
        } else {
            sineGen1 = new SineGenerator(fq1, analyzerParam.sampleRate, analyzerParam.SAMPLE_VALUE_MAX * amp1);
        }
        sineGen2 = new SineGenerator(fq2, analyzerParam.sampleRate, analyzerParam.SAMPLE_VALUE_MAX * amp2);
    }

    private void SleepWithoutInterrupt(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            e.printStackTrace();
        }
    }

    private double baseTimeMs = SystemClock.uptimeMillis();

    private void LimitFrameRate(double updateMs) {
        // Limit the frame rate by wait `delay' ms.
        baseTimeMs += updateMs;
        long delay = (int) (baseTimeMs - SystemClock.uptimeMillis());
//      Log.i(TAG, "delay = " + delay);
        if (delay > 0) {
            try {
                Thread.sleep(delay);
            } catch (InterruptedException e) {
                Log.i(TAG, "Sleep interrupted");  // seems never reached
            }
        } else {
            baseTimeMs -= delay;  // get current time
            // Log.i(TAG, "time: cmp t="+Long.toString(SystemClock.uptimeMillis())
            //            + " v.s. t'=" + Long.toString(baseTimeMs));
        }
    }

    private double[] mdata;

    // Generate test data.
    private int readTestData(short[] a, int offsetInShorts, int sizeInShorts, int id) {
        if (mdata == null || mdata.length != sizeInShorts) {
            mdata = new double[sizeInShorts];
        }
        Arrays.fill(mdata, 0.0);
        switch (id - 1000) {
            case 1:
                sineGen2.getSamples(mdata);
                // No break, so values of mdata added.
            case 0:
                sineGen1.addSamples(mdata);
                for (int i = 0; i < sizeInShorts; i++) {
                    a[offsetInShorts + i] = (short) Math.round(mdata[i]);
                }
                break;
            case 2:
                for (int i = 0; i < sizeInShorts; i++) {
                    a[i] = (short) (analyzerParam.SAMPLE_VALUE_MAX * (2.0 * Math.random() - 1));
                }
                break;
            default:
                Log.w(TAG, "readTestData(): No this source id = " + analyzerParam.audioSourceId);
        }
        // Block this thread, so that behave as if read from real device.
        LimitFrameRate(1000.0 * sizeInShorts / analyzerParam.sampleRate);
        return sizeInShorts;
    }

    @Override
    public void run() {
        AudioRecord record;

        long tStart = SystemClock.uptimeMillis();
        try {
            activity.graphInit.join();  // TODO: Seems not working as intended....
        } catch (InterruptedException e) {
            Log.w(TAG, "run(): activity.graphInit.join() failed.");
        }
        long tEnd = SystemClock.uptimeMillis();
        if (tEnd - tStart < 500) {
            Log.i(TAG, "wait more.." + (500 - (tEnd - tStart)) + " ms");
            // Wait until previous instance of AudioRecord fully released.
            SleepWithoutInterrupt(500 - (tEnd - tStart));
        }

        if (analyzerParam.isFusionInput()) {
            runFusion();
            return;
        }
        if (analyzerParam.isSensorInput()) {
            runSensor();
            return;
        }

        int minBytes = AudioRecord.getMinBufferSize(analyzerParam.sampleRate, AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT);
        if (minBytes == AudioRecord.ERROR_BAD_VALUE) {
            Log.e(TAG, "SamplingLoop::run(): Invalid AudioRecord parameter.\n");
            return;
        }

        /*
          Develop -> Reference -> AudioRecord
             Data should be read from the audio hardware in chunks of sizes
             inferior to the total recording buffer size.
         */
        // Determine size of buffers for AudioRecord and AudioRecord::read()
        int readChunkSize = analyzerParam.hopLen;  // Every hopLen one fft result (overlapped analyze window)
        readChunkSize = Math.min(readChunkSize, 2048);  // read in a smaller chunk, hopefully smaller delay
        int bufferSampleSize = Math.max(minBytes / analyzerParam.BYTE_OF_SAMPLE, analyzerParam.fftLen / 2) * 2;
        // tolerate up to about 1 sec.
        bufferSampleSize = (int) Math.ceil(1.0 * analyzerParam.sampleRate / bufferSampleSize) * bufferSampleSize;

        // Use the mic with AGC turned off. e.g. VOICE_RECOGNITION for measurement
        // The buffer size here seems not relate to the delay.
        // So choose a larger size (~1sec) so that overrun is unlikely.
        try {
            if (analyzerParam.audioSourceId < 1000) {
                if (ActivityCompat.checkSelfPermission(activity, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                    // TODO: Consider calling
                    //    ActivityCompat#requestPermissions
                    // here to request the missing permissions, and then overriding
                    //   public void onRequestPermissionsResult(int requestCode, String[] permissions,
                    //                                          int[] grantResults)
                    // to handle the case where the user grants the permission. See the documentation
                    // for ActivityCompat#requestPermissions for more details.
                    return;
                }
                record = new AudioRecord(analyzerParam.audioSourceId, analyzerParam.sampleRate, AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT, analyzerParam.BYTE_OF_SAMPLE * bufferSampleSize);
            } else {
                record = new AudioRecord(analyzerParam.RECORDER_AGC_OFF, analyzerParam.sampleRate, AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT, analyzerParam.BYTE_OF_SAMPLE * bufferSampleSize);
            }
        } catch (IllegalArgumentException e) {
            Log.e(TAG, "Fail to initialize recorder.");
            activity.analyzerViews.notifyToast("Illegal recorder argument. (change source)");
            return;
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN) {
            // Check Auto-Gain-Control status.
            if (AutomaticGainControl.isAvailable()) {
                AutomaticGainControl agc = AutomaticGainControl.create(
                        record.getAudioSessionId());
                if (agc!=null && agc.getEnabled())
                    Log.i(TAG, "SamplingLoop::Run(): AGC: enabled.");
                else
                    Log.i(TAG, "SamplingLoop::Run(): AGC: disabled.");
            } else {
                Log.i(TAG, "SamplingLoop::Run(): AGC: not available.");
            }
        }

        Log.i(TAG, "SamplingLoop::Run(): Starting recorder... \n" +
                "  source          : " + analyzerParam.getAudioSourceName() + "\n" +
                String.format("  sample rate     : %d Hz (request %d Hz)\n", record.getSampleRate(), analyzerParam.sampleRate) +
                String.format("  min buffer size : %d samples, %d Bytes\n", minBytes / analyzerParam.BYTE_OF_SAMPLE, minBytes) +
                String.format("  buffer size     : %d samples, %d Bytes\n", bufferSampleSize, analyzerParam.BYTE_OF_SAMPLE*bufferSampleSize) +
                String.format("  read chunk size : %d samples, %d Bytes\n", readChunkSize, analyzerParam.BYTE_OF_SAMPLE*readChunkSize) +
                String.format("  FFT length      : %d\n", analyzerParam.fftLen) +
                String.format("  nFFTAverage     : %d\n", analyzerParam.nFFTAverage));
        analyzerParam.sampleRate = record.getSampleRate();

        if (android.os.Build.VERSION.SDK_INT >= 23) {
            android.media.AudioManager am = (android.media.AudioManager) activity.getSystemService(android.content.Context.AUDIO_SERVICE);
            if (am != null) {
                for (android.media.AudioDeviceInfo d : am.getDevices(android.media.AudioManager.GET_DEVICES_INPUTS)) {
                    int t = d.getType();
                    if (t == android.media.AudioDeviceInfo.TYPE_USB_DEVICE
                            || t == android.media.AudioDeviceInfo.TYPE_USB_HEADSET
                            || t == android.media.AudioDeviceInfo.TYPE_USB_ACCESSORY) {
                        record.setPreferredDevice(d);
                        break;
                    }
                }
            }
        }

        if (record.getState() == AudioRecord.STATE_UNINITIALIZED) {
            Log.e(TAG, "SamplingLoop::run(): Fail to initialize AudioRecord()");
            activity.analyzerViews.notifyToast("Fail to initialize recorder.");
            // If failed somehow, leave user a chance to change preference.
            return;
        }

        short[] audioSamples = new short[readChunkSize];
        int numOfReadShort;

        stft = new STFT(analyzerParam);
        stft.setWeighting(analyzerParam.weighting);
        if (spectrumDBcopy == null || spectrumDBcopy.length != analyzerParam.fftLen/2+1) {
            spectrumDBcopy = new double[analyzerParam.fftLen/2+1];
        }

        RecorderMonitor recorderMonitor = new RecorderMonitor(analyzerParam.sampleRate, bufferSampleSize, "SamplingLoop::run()");
        recorderMonitor.start();

//      FPSCounter fpsCounter = new FPSCounter("SamplingLoop::run()");

        WavWriter wavWriter = new WavWriter(analyzerParam.sampleRate);
        boolean bSaveWavLoop = activity.bSaveWav;  // change of bSaveWav during loop will only affect next enter.
        if (bSaveWavLoop) {
            wavWriter.start();
            wavSecRemain = wavWriter.secondsLeft();
            wavSec = 0;
            Log.i(TAG, "PCM write to file " + wavWriter.getPath());
        }

        // Start recording
        try {
            record.startRecording();
        } catch (IllegalStateException e) {
            Log.e(TAG, "Fail to start recording.");
            activity.analyzerViews.notifyToast("Fail to start recording.");
            return;
        }

        // Main loop
        // When running in this loop (including when paused), you can not change properties
        // related to recorder: e.g. audioSourceId, sampleRate, bufferSampleSize
        // TODO: allow change of FFT length on the fly.
        while (isRunning) {
            // Read data
            if (analyzerParam.audioSourceId >= 1000) {
                numOfReadShort = readTestData(audioSamples, 0, readChunkSize, analyzerParam.audioSourceId);
            } else {
                numOfReadShort = record.read(audioSamples, 0, readChunkSize);   // pulling
            }
            if ( recorderMonitor.updateState(numOfReadShort) ) {  // performed a check
                if (recorderMonitor.getLastCheckOverrun())
                    activity.analyzerViews.notifyOverrun();
                if (bSaveWavLoop)
                    wavSecRemain = wavWriter.secondsLeft();
            }
            if (bSaveWavLoop) {
                wavWriter.pushAudioShort(audioSamples, numOfReadShort);  // Maybe move this to another thread?
                wavSec = wavWriter.secondsWritten();
                activity.analyzerViews.updateRec(wavSec);
            }
            if (isPaused1) {
//          fpsCounter.inc();
                // keep reading data, for overrun checker and for write wav data
                continue;
            }

            stft.feedData(audioSamples, numOfReadShort);

            // If there is new spectrum data, do plot
            if (stft.nElemSpectrumAmp() >= analyzerParam.nFFTAverage) {
                // Update spectrum or spectrogram
                final double[] spectrumDB = stft.getSpectrumAmpDB();
                System.arraycopy(spectrumDB, 0, spectrumDBcopy, 0, spectrumDB.length);
                activity.analyzerViews.update(spectrumDBcopy);
//          fpsCounter.inc();

                stft.calculatePeak();
                activity.maxAmpFreq = stft.maxAmpFreq;
                activity.maxAmpDB = stft.maxAmpDB;

                // get RMS
                activity.dtRMS = stft.getRMS();
                activity.dtRMSFromFT = stft.getRMSFromFT();
            }
        }
        Log.i(TAG, "SamplingLoop::Run(): Actual sample rate: " + recorderMonitor.getSampleRate());
        Log.i(TAG, "SamplingLoop::Run(): Stopping and releasing recorder.");
        record.stop();
        record.release();
        if (bSaveWavLoop) {
            Log.i(TAG, "SamplingLoop::Run(): Ending saved wav.");
            wavWriter.stop();
            activity.analyzerViews.notifyWAVSaved(wavWriter.getDir());
        }
    }

    private void runSensor() {
        final SensorSampler.Kind kind = analyzerParam.sensorKind();
        final String channel = AnalyzerParameters.INPUT_BAROMETER.equals(analyzerParam.inputSource)
                ? "pressure" : analyzerParam.sensorAxis;

        final SensorCsvWriter csvWriter = new SensorCsvWriter(activity);
        final boolean bSaveCsvLoop = activity.bSaveWav;

        sensorSampler = new SensorSampler(activity, kind, analyzerParam.sensorAxis,
                analyzerParam.accelGravityMode, new SensorSampler.RawSampleListener() {
            @Override
            public void onRawSample(long timestampNs, float v0, float v1, float v2, double selected) {
                if (bSaveCsvLoop) {
                    csvWriter.push(timestampNs, v0, v1, v2, selected, channel);
                }
            }
        });

        if (!sensorSampler.start()) {
            activity.analyzerViews.notifyToast(sensorSampler.getFailReason());
            return;
        }
        if (bSaveCsvLoop) {
            csvWriter.start(analyzerParam.inputSource, channel, sensorSampler.getSensorName(),
                    sensorSampler.getUnitLabel(), sensorSampler.guessRateHz());
            wavSecRemain = 0;
            wavSec = 0;
        }

        long timeout = kind == SensorSampler.Kind.BAROMETER ? 4000 : 2000;
        if (!sensorSampler.waitForRateLock(timeout)) {
            activity.analyzerViews.notifyToast("Timed out waiting for " + analyzerParam.inputSource + " samples.");
            sensorSampler.stop();
            sensorSampler = null;
            if (bSaveCsvLoop) {
                csvWriter.stop();
            }
            return;
        }

        double measured = sensorSampler.getMeasuredRateHz();
        analyzerParam.measuredRateHz = measured;
        analyzerParam.nyquistHz = measured / 2.0;
        analyzerParam.sampleRate = Math.max(1, (int) Math.round(measured));
        analyzerParam.sensorUnit = sensorSampler.getUnitLabel();
        analyzerParam.dbRefLabel = sensorSampler.getDbReferenceLabel();
        analyzerParam.sensorName = sensorSampler.getSensorName();
        analyzerParam.rateLimitedTo200Hz = sensorSampler.isRateLimitedTo200Hz();
        analyzerParam.isAWeighting = false;
        analyzerParam.micGainDB = null;
        analyzerParam.calibName = null;

        double windowSec = analyzerParam.fftLen / Math.max(1.0, measured);
        if (windowSec < 4.0 || windowSec > 24.0) {
            analyzerParam.fftLen = AnalyzerParameters.recommendFftLen(measured);
            analyzerParam.hopLen = (int) (analyzerParam.fftLen * (1 - analyzerParam.overlapPercent / 100) + 0.5);
            if (analyzerParam.hopLen < 1) analyzerParam.hopLen = 1;
        }

        Log.i(TAG, "Sensor mode " + analyzerParam.inputSource
                + " sensor=" + analyzerParam.sensorName
                + " measuredRate=" + measured
                + " Hz nyquist=" + analyzerParam.nyquistHz
                + " minDelayUs=" + sensorSampler.getMinDelayUs()
                + " limited200=" + analyzerParam.rateLimitedTo200Hz);

        activity.onSensorRateReady(analyzerParam);

        stft = new STFT(analyzerParam);
        stft.setAWeighting(false);
        if (spectrumDBcopy == null || spectrumDBcopy.length != analyzerParam.fftLen / 2 + 1) {
            spectrumDBcopy = new double[analyzerParam.fftLen / 2 + 1];
        }

        if (bSaveCsvLoop) {
            csvWriter.setSampleRateHz(measured);
            Log.i(TAG, "CSV write to file " + csvWriter.getPath());
        }

        int readChunkSize = analyzerParam.hopLen;
        readChunkSize = Math.min(readChunkSize, Math.max(8, analyzerParam.sampleRate / 5));
        if (readChunkSize < 1) readChunkSize = 1;
        double[] samples = new double[readChunkSize];

        activity.analyzerViews.notifyToast(String.format(java.util.Locale.US,
                "%s %.1f Hz, Nyquist %.1f Hz, uncalibrated %s",
                analyzerParam.inputSource, measured, analyzerParam.nyquistHz, analyzerParam.sensorUnit));

        while (isRunning) {
            int n = sensorSampler.read(samples, readChunkSize);
            if (n < 0) {
                if (isRunning && sensorSampler.isFailed()) {
                    activity.analyzerViews.notifyToast(sensorSampler.getFailReason());
                }
                break;
            }
            if (bSaveCsvLoop) {
                wavSec = csvWriter.secondsWritten();
                wavSecRemain = 0;
                activity.analyzerViews.updateRec(wavSec);
            }
            if (isPaused1) {
                continue;
            }
            if (n > 0) {
                stft.feedData(samples, n);
            }
            if (stft.nElemSpectrumAmp() >= analyzerParam.nFFTAverage) {
                final double[] spectrumDB = stft.getSpectrumAmpDB();
                System.arraycopy(spectrumDB, 0, spectrumDBcopy, 0, spectrumDB.length);
                activity.analyzerViews.update(spectrumDBcopy);
                stft.calculatePeak();
                activity.maxAmpFreq = stft.maxAmpFreq;
                activity.maxAmpDB = stft.maxAmpDB;
                activity.dtRMS = stft.getRMS();
                activity.dtRMSFromFT = stft.getRMSFromFT();
            }
        }

        Log.i(TAG, "Sensor loop stopping. measuredRate=" + sensorSampler.getMeasuredRateHz());
        sensorSampler.stop();
        sensorSampler = null;
        if (bSaveCsvLoop) {
            csvWriter.stop();
            activity.analyzerViews.notifyCSVSaved(csvWriter.getPath());
        }
    }

    private volatile MultiChannelCapture fusionCapture;

    private void runFusion() {
        final boolean[] enabled = analyzerParam.fusionChannels != null
                ? analyzerParam.fusionChannels : AnalyzerParameters.defaultFusionChannels();
        final FusionCsvWriter csv = new FusionCsvWriter(activity);
        final boolean save = activity.bSaveWav;
        if (analyzerParam.fusionShake) {
            activity.analyzerViews.notifyToast(RaspberryShakeInput.TODO);
        }
        fusionCapture = new MultiChannelCapture(activity, enabled, analyzerParam.accelGravityMode,
                new MultiChannelCapture.RawListener() {
                    @Override
                    public void onAlignedSample(long elapsedNs, double[] values) {
                        if (save) csv.push(elapsedNs, values);
                    }
                }, analyzerParam.fusionTempCompensate, analyzerParam.fusionUsbMic, analyzerParam.fusionCamera);
        if (save) csv.start();
        if (!fusionCapture.start()) {
            activity.analyzerViews.notifyToast(fusionCapture.getFailReason());
            if (save) csv.stop();
            fusionCapture = null;
            return;
        }

        double fs = fusionCapture.getSharedRateHz();
        analyzerParam.measuredRateHz = fs;
        analyzerParam.nyquistHz = fs / 2.0;
        analyzerParam.sampleRate = Math.max(1, (int) Math.round(fs));
        analyzerParam.fftLen = 1024;
        analyzerParam.hopLen = 256;
        analyzerParam.dbRefLabel = "dB re channel noise floor";
        analyzerParam.sensorUnit = "fused";
        analyzerParam.isAWeighting = false;
        analyzerParam.micGainDB = null;
        activity.onSensorRateReady(analyzerParam);

        int win = Math.max(analyzerParam.fftLen, 1024);
        int hop = Math.max(64, win / 4);
        double[][] ring = new double[MultiChannelCapture.N_CH][win];
        double[][] chunk = new double[MultiChannelCapture.N_CH][hop];
        int filled = 0;
        spectrumDBcopy = new double[win / 2 + 1];

        activity.analyzerViews.notifyToast(String.format(java.util.Locale.US,
                "Fusion grid %.1f Hz, Nyquist %.1f Hz, UNCALIBRATED. Mic below ~20 Hz is weak.",
                fs, fs / 2.0));

        while (isRunning) {
            int n = fusionCapture.readGrid(chunk, hop);
            if (n < 0) break;
            if (n == 0) continue;
            if (isPaused1) continue;
            for (int c = 0; c < MultiChannelCapture.N_CH; c++) {
                System.arraycopy(ring[c], n, ring[c], 0, win - n);
                System.arraycopy(chunk[c], 0, ring[c], win - n, n);
            }
            filled += n;
            if (filled < win) continue;

            int nActive = 0;
            for (boolean e : enabled) if (e) nActive++;
            if (nActive == 0) continue;
            double[][] channelDb = new double[nActive][];
            double[][] channelWave = new double[nActive][];
            String[] labels = new String[nActive];
            int[] activeIdx = new int[nActive];
            int ai = 0;
            int nfft = FusionMath.nextPow2(Math.min(win, 1024));
            FusionMath.Spectrum first = null;
            for (int c = 0; c < MultiChannelCapture.N_CH; c++) {
                if (!enabled[c]) continue;
                FusionMath.Spectrum sp = FusionMath.welchPower(ring[c], fs, nfft);
                if (first == null) first = sp;
                channelDb[ai] = sp.db;
                channelWave[ai] = ring[c];
                labels[ai] = MultiChannelCapture.NAMES[c] + " (" + MultiChannelCapture.UNITS[c] + ")";
                activeIdx[ai] = c;
                ai++;
            }
            int pairA = analyzerParam.fusionChannelIndex(analyzerParam.fusionPairA);
            int pairB = analyzerParam.fusionChannelIndex(analyzerParam.fusionPairB);
            FusionMath.PairResult pair = FusionMath.pair(ring[pairA], ring[pairB], fs, nfft,
                    "lms".equals(analyzerParam.fusionCancelMode));
            double[][] coh = new double[nActive][];
            for (int i = 0; i < nActive; i++) {
                FusionMath.PairResult pc = FusionMath.pair(ring[activeIdx[0]], ring[activeIdx[i]], fs, nfft, false);
                coh[i] = pc.coherence;
            }
            double[] fused = FusionMath.fusedScoreDb(channelDb, coh);
            java.util.List<FusionMath.Peak> peaks = FusionMath.pickPeaks(fused, first.freqHz, channelDb, coh, 0.5, 6.0);
            java.util.List<FusionMath.HarmonicFamily> families = FusionMath.groupHarmonics(peaks, nActive, 0.04);
            ConfidenceMath.Rates rates = new ConfidenceMath.Rates();
            rates.gridHz = fs;
            rates.fftLen = nfft;
            double[] chRate = fusionCapture.getChannelRateHz();
            double[] chJit = fusionCapture.getChannelJitterSec();
            if (chRate[MultiChannelCapture.CH_BARO] > 0) rates.baroHz = chRate[MultiChannelCapture.CH_BARO];
            if (chRate[MultiChannelCapture.CH_AZ] > 0) rates.accelHz = chRate[MultiChannelCapture.CH_AZ];
            if (chRate[MultiChannelCapture.CH_GZ] > 0) rates.gyroHz = chRate[MultiChannelCapture.CH_GZ];
            if (chRate[MultiChannelCapture.CH_MZ] > 0) rates.magHz = chRate[MultiChannelCapture.CH_MZ];
            rates.micHz = 16000;
            double jit = 0;
            int jn = 0;
            for (int c = 0; c < chJit.length; c++) {
                if (enabled[c] && chJit[c] > 0) { jit += chJit[c]; jn++; }
            }
            rates.jitterSec = jn > 0 ? jit / jn : 0.001;
            boolean magOn = enabled[MultiChannelCapture.CH_MZ] || enabled[MultiChannelCapture.CH_MMAG];
            boolean lightOn = enabled[MultiChannelCapture.CH_LIGHT];
            for (FusionMath.HarmonicFamily fam : families) {
                int seeing = 0;
                for (boolean s : fam.seenBy) if (s) seeing++;
                boolean magSees = magOn && (nearPeak(channelDb, labels, "mag", fam.fundamentalHz, first.freqHz)
                        || nearPeak(channelDb, labels, "mag", 50, first.freqHz)
                        || nearPeak(channelDb, labels, "mag", 60, first.freqHz));
                boolean lightSees = lightOn && (nearPeak(channelDb, labels, "light", 100, first.freqHz)
                        || nearPeak(channelDb, labels, "light", 120, first.freqHz));
                ConfidenceMath.Score sc = ConfidenceMath.score(seeing, fam.meanCoherence, fam.relativeAmpDb.length > 0 ? fam.relativeAmpDb[0] : 0,
                        fam.fundamentalHz, rates, magSees, lightSees);
                fam.confidence = sc.confidence;
                fam.badge = sc.badge;
                fam.uncertaintyHz = sc.uncertaintyHz;
                fam.zone = sc.zone;
                if (sc.artefact != null && sc.artefact.length() > 0) fam.artefactFlag = sc.artefact;
            }
            StringBuilder live = new StringBuilder();
            live.append(fusionCapture.getMicInfo()).append('\n');
            live.append(fusionCapture.getLightNote()).append('\n');
            live.append(fusionCapture.getTempNote()).append('\n');
            for (int c = 0; c < MultiChannelCapture.N_CH; c++) {
                if (!enabled[c]) continue;
                live.append(String.format(java.util.Locale.US, "%s  %.1f Hz  jitter %.4f s  Nyquist %.1f Hz\n",
                        MultiChannelCapture.NAMES[c], chRate[c], chJit[c], chRate[c] / 2.0));
            }
            analyzerParam.liveSensorStatus = live.toString();
            SensorChannelPrefs.saveAchieved(activity, chRate);
            activity.fusionZones = ConfidenceMath.zones(rates);

            double[][] overlay = new double[nActive][];
            for (int i = 0; i < nActive; i++) {
                overlay[i] = FusionMath.dbAboveNoiseFloor(channelDb[i]);
            }
            double[] display = fused;
            if ("coherence".equals(analyzerParam.fusionView)) {
                display = new double[pair.coherence.length];
                for (int k = 0; k < display.length; k++) {
                    display[k] = 20.0 * Math.log10(Math.max(pair.coherence[k], 1e-6));
                }
            } else if ("differential".equals(analyzerParam.fusionView)) {
                double[] residual = "lms".equals(analyzerParam.fusionCancelMode) ? pair.lmsResidual : pair.differential;
                display = FusionMath.dbAboveNoiseFloor(FusionMath.welchPower(residual, fs, nfft).db);
            } else if ("overlay".equals(analyzerParam.fusionView) && overlay.length > 0) {
                display = fused;
            }

            if (spectrumDBcopy.length != display.length) {
                spectrumDBcopy = new double[display.length];
            }
            System.arraycopy(display, 0, spectrumDBcopy, 0, display.length);
            activity.setFusionOverlay(overlay, labels, fused, pair, families, fs);
            activity.analyzerViews.update(spectrumDBcopy);

            int peakBin = 1;
            for (int k = 2; k < fused.length; k++) {
                if (fused[k] > fused[peakBin]) peakBin = k;
            }
            activity.maxAmpFreq = first.freqHz[peakBin];
            activity.maxAmpDB = fused[peakBin];
            activity.dtRMSFromFT = Math.pow(10.0, fused[peakBin] / 20.0);
            if (save) {
                csv.writeFamilies(families);
                wavSec = csv.secondsWritten(fs);
                activity.analyzerViews.updateRec(wavSec);
            }
        }

        fusionCapture.stop();
        fusionCapture = null;
        if (save) {
            csv.stop();
            activity.analyzerViews.notifyCSVSaved(csv.getDir());
        }
    }

    private static boolean nearPeak(double[][] channelDb, String[] labels, String needle, double freq, double[] freqHz) {
        if (channelDb == null || labels == null || freqHz == null) return false;
        int bin = 0;
        double best = Double.MAX_VALUE;
        for (int i = 0; i < freqHz.length; i++) {
            double d = Math.abs(freqHz[i] - freq);
            if (d < best) { best = d; bin = i; }
        }
        for (int c = 0; c < labels.length && c < channelDb.length; c++) {
            if (labels[c] != null && labels[c].contains(needle)) {
                double[] rel = FusionMath.dbAboveNoiseFloor(channelDb[c]);
                if (bin < rel.length && rel[bin] >= 6.0) return true;
            }
        }
        return false;
    }

    void setAWeighting(boolean isAWeighting) {
        setWeighting(isAWeighting ? "A" : "Z");
    }

    void setWeighting(String weighting) {
        if (stft != null) {
            stft.setWeighting(weighting);
        }
    }

    void setPause(boolean pause) {
        this.isPaused1 = pause;
    }

    boolean getPause() {
        return this.isPaused1;
    }

    void finish() {
        isRunning = false;
        if (sensorSampler != null) {
            sensorSampler.stop();
        }
        if (fusionCapture != null) {
            fusionCapture.stop();
        }
        interrupt();
    }
}
