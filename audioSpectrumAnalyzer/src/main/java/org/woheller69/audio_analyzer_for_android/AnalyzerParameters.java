/* Copyright 2017 Eddy Xiao <bewantbe@gmail.com>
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

import android.content.res.Resources;
import android.media.MediaRecorder;
import android.util.Log;

/**
 * Basic properties of Analyzer.
 */

class AnalyzerParameters {
    final int RECORDER_AGC_OFF = MediaRecorder.AudioSource.VOICE_RECOGNITION;
    int audioSourceId = RECORDER_AGC_OFF;
    int sampleRate = 16000;
    int fftLen = 2048;
    int hopLen = 1024;
    int zeroPadFac = 1;
    double overlapPercent = 50;  // = (1 - hopLen/fftLen) * 100%
    String wndFuncName;
    int nFFTAverage = 2;
    boolean isAWeighting = false;
    String weighting = "Z";
    final int BYTE_OF_SAMPLE = 2;
    final double SAMPLE_VALUE_MAX = 32767.0;   // Maximum signal value
    double spectrogramDuration = 4.0;

    double[] micGainDB = null;  // should have fftLen/2+1 elements, i.e. include DC.
    String calibName = null;

    static final String INPUT_MICROPHONE = "microphone";
    static final String INPUT_ACCELEROMETER = "accelerometer";
    static final String INPUT_GYROSCOPE = "gyroscope";
    static final String INPUT_BAROMETER = "barometer";
    static final String INPUT_FUSION = "fusion";
    static final String INPUT_MAGNETOMETER = "magnetometer";
    static final String INPUT_LIGHT = "light";
    static final String INPUT_TEMPERATURE = "temperature";

    String inputSource = INPUT_MICROPHONE;
    boolean[] fusionChannels = defaultFusionChannels();
    String fusionPairA = "accel_z";
    String fusionPairB = "baro";
    String fusionCancelMode = "ls";
    String fusionView = "overlay";
    String sensorAxis = "z";
    String accelGravityMode = "linear";
    double measuredRateHz = 0;
    double nyquistHz = 0;
    String sensorUnit = "";
    String dbRefLabel = "dBFS";
    String sensorName = "";
    boolean rateLimitedTo200Hz = false;
    boolean fusionTempCompensate = false;
    boolean fusionUsbMic = false;
    boolean fusionCamera = false;
    boolean fusionShake = false;
    int shakePort = 8888;
    String liveSensorStatus = "";

    boolean isSensorInput() {
        return INPUT_ACCELEROMETER.equals(inputSource)
                || INPUT_GYROSCOPE.equals(inputSource)
                || INPUT_BAROMETER.equals(inputSource)
                || INPUT_MAGNETOMETER.equals(inputSource)
                || INPUT_LIGHT.equals(inputSource)
                || INPUT_TEMPERATURE.equals(inputSource);
    }

    boolean isFusionInput() {
        return INPUT_FUSION.equals(inputSource);
    }

    boolean needsMicrophone() {
        if (INPUT_MICROPHONE.equals(inputSource)) return true;
        if (!isFusionInput() || fusionChannels == null) return false;
        return fusionChannels.length > 0 && (fusionChannels[0]
                || (fusionChannels.length > 24 && fusionChannels[24])
                || (fusionChannels.length > 25 && fusionChannels[25]));
    }

    static boolean[] defaultFusionChannels() {
        boolean[] e = new boolean[MultiChannelCapture.N_CH];
        e[0] = true;  // mic
        e[3] = true;  // accel z
        e[7] = true;  // gyro z
        e[9] = true;  // baro
        return e;
    }

    int fusionChannelIndex(String name) {
        for (int i = 0; i < MultiChannelCapture.NAMES.length; i++) {
            if (MultiChannelCapture.NAMES[i].equals(name)) return i;
        }
        return 3;
    }

    SensorSampler.Kind sensorKind() {
        if (INPUT_GYROSCOPE.equals(inputSource)) return SensorSampler.Kind.GYROSCOPE;
        if (INPUT_BAROMETER.equals(inputSource)) return SensorSampler.Kind.BAROMETER;
        if (INPUT_MAGNETOMETER.equals(inputSource)) return SensorSampler.Kind.MAGNETOMETER;
        if (INPUT_LIGHT.equals(inputSource)) return SensorSampler.Kind.LIGHT;
        if (INPUT_TEMPERATURE.equals(inputSource)) return SensorSampler.Kind.TEMPERATURE;
        return SensorSampler.Kind.ACCELEROMETER;
    }

    static int recommendFftLen(double rateHz) {
        double target = Math.max(64, rateHz * 10.0); // ~10 s window for sub-Hz bins
        int fft = 64;
        while (fft < target && fft < 32768) {
            fft *= 2;
        }
        return fft;
    }

    AnalyzerParameters(Resources res) {
        getAudioSourceNameFromIdPrepare(res);
    }

    String[] audioSourceNames;
    int[] audioSourceIDs;
    private void getAudioSourceNameFromIdPrepare(Resources res) {
        audioSourceNames   = res.getStringArray(R.array.audio_source);
        String[] sasid = res.getStringArray(R.array.audio_source_id);
        audioSourceIDs = new int[audioSourceNames.length];
        for (int i = 0; i < audioSourceNames.length; i++) {
            audioSourceIDs[i] = Integer.parseInt(sasid[i]);
        }
    }

    // Get audio source name from its ID
    // Tell me if there is better way to do it.
    String getAudioSourceNameFromId(int id) {
        for (int i = 0; i < audioSourceNames.length; i++) {
            if (audioSourceIDs[i] == id) {
                return audioSourceNames[i];
            }
        }
        Log.i("AnalyzerParameters", "getAudioSourceName(): non-standard entry.");
        return ((Integer)(id)).toString();
    }

    String getAudioSourceName() {
        return getAudioSourceNameFromId(audioSourceId);
    }
}
