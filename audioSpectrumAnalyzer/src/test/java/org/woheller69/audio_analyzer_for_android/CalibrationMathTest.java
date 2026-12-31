package org.woheller69.audio_analyzer_for_android;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class CalibrationMathTest {
    @Test
    public void levelAndLiftAndFlip() {
        assertEquals(4.0, CalibrationMath.levelOffsetDb(94.0, 90.0), 1e-9);
        double pa = CalibrationMath.liftPa(1.0, 15.0);
        System.out.printf("1 m lift at 15 C = %.2f Pa%n", pa);
        assertEquals(11.8, pa, 0.05);
        assertEquals(0.05, CalibrationMath.gravityError(9.85665, 9.80665), 1e-6);
        assertEquals(-2.0, CalibrationMath.turnErrorDeg(88.0, 90.0), 1e-9);
        assertEquals(1.5, CalibrationMath.matchOffsetDb(70.0, 68.5), 1e-9);
    }
}
