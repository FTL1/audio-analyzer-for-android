package org.woheller69.audio_analyzer_for_android;

/** Deterministic fake audio and sensor traces for tests. */
public final class FakeCapture {
    private FakeCapture() {}

    public static short[] pcm(String id, int sampleRate, int millis) {
        int n = Math.max(1, sampleRate * millis / 1000);
        short[] out = new short[n];
        for (int i = 0; i < n; i++) {
            double t = i / (double) sampleRate;
            double v;
            if ("clap".equals(id)) {
                v = (i > n / 3 && i < n / 3 + 40) ? 20000 : 40;
            } else if ("sweep".equals(id)) {
                double hz = 20 * Math.pow(1200, i / (double) n);
                v = 4000 * Math.sin(2 * Math.PI * hz * t);
            } else if ("pressure".equals(id)) {
                v = 800 * Math.sin(2 * Math.PI * 2 * t);
            } else {
                v = 30 * Math.sin(2 * Math.PI * 40 * t);
            }
            out[i] = (short) Math.max(-32767, Math.min(32767, Math.round(v)));
        }
        return out;
    }

    public static void drive(TestSession session, long elapsedMs) {
        if (session == null || !"Running".equals(session.state) || session.paused) return;
        double t = elapsedMs / 1000.0;
        if ("lift".equals(session.id) || "pressure".equals(session.id)) {
            double pa = 101325;
            if ("lift".equals(session.id) && elapsedMs > session.durationMs() / 3) pa = 101313.2;
            if ("pressure".equals(session.id)) pa = 101325 + 8 * Math.sin(t);
            session.onPressure(pa);
        } else if ("gravity".equals(session.id)) {
            session.onAccel(elapsedMs > session.durationMs() / 2 ? -9.81 : 9.81);
        } else if ("gyro".equals(session.id)) {
            session.onTurnRate(elapsedMs * 1_000_000L, Math.toRadians(80));
        } else if ("figure8".equals(session.id)) {
            session.onMag(40 + 12 * Math.sin(t * 2));
        } else {
            session.onSample();
        }
    }
}
