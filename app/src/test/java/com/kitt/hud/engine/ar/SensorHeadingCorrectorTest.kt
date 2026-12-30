package com.kitt.hud.engine.ar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SensorHeadingCorrectorTest {
    @Test fun learnsMountOffsetOnStraight() {
        val c = SensorHeadingCorrector()
        // Compass reads 350 while GPS course is 10: offset +20 (mount/magnet).
        repeat(6) { c.add(deviceHeadingDeg = 350.0, gpsBearingDeg = 10.0, speedMps = 12.0) }
        assertTrue(c.isLearned)
        assertEquals(20.0, c.correctionDeg, 1.0)
    }

    @Test fun freezesDuringTurn() {
        val c = SensorHeadingCorrector()
        repeat(6) { c.add(350.0, 10.0, 12.0) }
        val learned = c.correctionDeg
        // GPS course swings through a turn; estimate must not chase the lagging course.
        c.add(20.0, 30.0, 12.0); c.add(50.0, 60.0, 12.0); c.add(80.0, 90.0, 12.0)
        assertEquals(learned, c.correctionDeg, 0.001)
    }

    @Test fun doesNotLearnAtLowSpeedOrImplausibleOffset() {
        val slow = SensorHeadingCorrector()
        repeat(6) { slow.add(350.0, 10.0, 2.0) }
        assertFalse(slow.isLearned)
        val sideways = SensorHeadingCorrector()
        repeat(6) { sideways.add(90.0, 10.0, 12.0) }
        assertFalse(sideways.isLearned)
    }
}
