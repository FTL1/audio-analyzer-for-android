package org.woheller69.audio_analyzer_for_android;

import be.tarsos.dsp.AudioEvent;
import be.tarsos.dsp.filters.HighPass;
import be.tarsos.dsp.io.TarsosDSPAudioFormat;

/** TarsosDSP high-pass, used for the barometer weather trend. GPL-3.0. */
final class DspFilters {
    private DspFilters() {}

    static float[] highPass(float[] samples, float sampleRate, float cutoffHz) {
        HighPass hp = new HighPass(cutoffHz, sampleRate);
        TarsosDSPAudioFormat format = new TarsosDSPAudioFormat(sampleRate, 16, 1, true, false);
        AudioEvent event = new AudioEvent(format);
        event.setFloatBuffer(samples);
        hp.process(event);
        hp.processingFinished();
        return event.getFloatBuffer();
    }
}
