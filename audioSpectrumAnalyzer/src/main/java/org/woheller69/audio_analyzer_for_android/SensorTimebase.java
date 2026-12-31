package org.woheller69.audio_analyzer_for_android;

import android.os.SystemClock;

/**
 * Sensor timestamps follow the phyphox capture pattern: use the sensor event
 * timestamp, which Android defines as elapsedRealtimeNanos, rather than the
 * callback arrival time. If a device reports a different clock domain, rebase
 * onto elapsed realtime. phyphox is GPL-3.0; this class is an independent
 * implementation of that timing rule, with attribution in NOTICE.
 */
final class SensorTimebase {
    private long domainOffsetNs;
    private boolean checked;

    long toElapsedRealtimeNanos(long eventTimestampNs) {
        long now = SystemClock.elapsedRealtimeNanos();
        if (!checked) {
            long delta = now - eventTimestampNs;
            // More than 5 s apart means the event clock is not elapsed realtime.
            if (Math.abs(delta) > 5_000_000_000L) domainOffsetNs = delta;
            checked = true;
        }
        return eventTimestampNs + domainOffsetNs;
    }
}
