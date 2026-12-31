package org.woheller69.audio_analyzer_for_android;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class TestSessionTest {
    @Test
    public void liftStaysBlankUntilStartAndCompletes() {
        TestSession s = new TestSession("lift", true);
        assertEquals("Ready", s.state);
        assertTrue(s.result.isEmpty());
        s.start();
        for (long t = 0; t <= s.durationMs(); t += 100) FakeCapture.drive(s, t);
        s.tick(s.durationMs());
        assertTrue(s.done);
        assertEquals("Done", s.state);
        assertTrue(s.result.startsWith("Done."));
    }

    @Test
    public void pauseRestartStopAndEveryTest() {
        String[] ids = {"noise", "sweep", "pressure", "lift", "clap", "gravity", "gyro", "figure8"};
        for (String id : ids) {
            TestSession s = new TestSession(id, true);
            s.start();
            FakeCapture.drive(s, 100);
            s.pause();
            assertEquals("Paused", s.state);
            float held = s.ring;
            s.tick(400);
            assertEquals(held, s.ring, 0);
            s.pause();
            s.stop();
            assertEquals("Partial", s.state);
            s.start();
            for (long t = 0; t <= s.durationMs(); t += 100) FakeCapture.drive(s, t);
            s.tick(s.durationMs());
            assertTrue(id, s.done);
            assertEquals(id, "Done", s.state);
        }
        TestSession stop = new TestSession("noise", true);
        stop.start();
        stop.stop();
        assertEquals("Stopped", stop.state);
        assertFalse(stop.done);
    }
}
