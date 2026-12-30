package com.kitt.hud

import com.kitt.hud.data.model.VehicleTelemetry
import com.kitt.hud.engine.obd.AdaptivePidScheduler
import com.kitt.hud.engine.obd.Elm327SessionController
import com.kitt.hud.engine.obd.ObdProtocolParser
import com.kitt.hud.engine.obd.SpeedAndTelemetrySelector
import com.kitt.hud.ui.components.resolveGearDisplay
import com.kitt.hud.ui.components.sideDialArc
import com.kitt.hud.ui.components.sideDialNeedleAngle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Roy's analogue tweaks (2026-12-30): side-dial needles rest near the bottom and sweep up the
 * visible outer side (left clockwise, right counter-clockwise); gear comes from PID 01A4 with
 * an honest "--" fallback. Screen angles: 0=east, 90=south, 180=west, 270=north.
 */
class AnalogueSideDialGearTest {

    @Test
    fun leftDialRestsNearBottomAndSweepsClockwiseToTop() {
        val rest = sideDialNeedleAngle(isLeft = true, fraction = 0f)
        val mid = sideDialNeedleAngle(isLeft = true, fraction = 0.5f)
        val full = sideDialNeedleAngle(isLeft = true, fraction = 1f)
        assertTrue("rest near bottom (south=90)", rest in 90f..120f)
        assertTrue("mid on the visible left side (west=180)", mid in 165f..195f)
        assertTrue("full near top (north=270)", full in 240f..270f)
        assertTrue("clockwise = angle increases", rest < mid && mid < full)
        assertTrue(sideDialArc(isLeft = true).sweepDeg > 0f)
    }

    @Test
    fun rightDialRestsNearBottomAndSweepsCounterClockwiseToTop() {
        val rest = sideDialNeedleAngle(isLeft = false, fraction = 0f)
        val mid = sideDialNeedleAngle(isLeft = false, fraction = 0.5f)
        val full = sideDialNeedleAngle(isLeft = false, fraction = 1f)
        assertTrue("rest near bottom (south=90)", rest in 60f..90f)
        assertTrue("mid on the visible right side (east=0)", mid in -15f..15f)
        assertTrue("full near top (north=-90)", full in -90f..-60f)
        assertTrue("counter-clockwise = angle decreases", rest > mid && mid > full)
        assertTrue(sideDialArc(isLeft = false).sweepDeg < 0f)
    }

    @Test
    fun sideDialNeedleClampsOutsideScale() {
        assertEquals(
            sideDialNeedleAngle(true, 0f), sideDialNeedleAngle(true, -0.5f), 0.001f
        )
        assertEquals(
            sideDialNeedleAngle(false, 1f), sideDialNeedleAngle(false, 1.5f), 0.001f
        )
    }
}
