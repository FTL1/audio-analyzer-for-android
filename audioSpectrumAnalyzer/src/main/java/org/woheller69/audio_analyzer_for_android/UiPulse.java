package org.woheller69.audio_analyzer_for_android;

import android.os.Handler;
import android.os.Looper;

import java.util.concurrent.atomic.AtomicBoolean;

/** Coalesces background updates onto the main looper at about 20 Hz. */
public final class UiPulse {
    public static final long INTERVAL_MS = 50;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable deliver;
    private final AtomicBoolean scheduled = new AtomicBoolean();
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            scheduled.set(false);
            deliver.run();
        }
    };

    public UiPulse(Runnable deliver) {
        this.deliver = deliver;
    }

    public void request() {
        if (scheduled.compareAndSet(false, true)) main.postDelayed(tick, INTERVAL_MS);
    }

    public void cancel() {
        main.removeCallbacks(tick);
        scheduled.set(false);
    }
}
