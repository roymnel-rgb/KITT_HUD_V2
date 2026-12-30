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
class AnalogueSideDialGearChecks { // TEMP disabled for CI bisect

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

    @Test
    fun parsesActualGearAndRatio() {
        // A=0x03 (gear + ratio supported), B low nibble = gear 7, ratio 1000/1000 = 1.000
        val reading = ObdProtocolParser.parseTransmissionGear("41 A4 03 07 03 E8")
        assertEquals(7, reading?.gear)
        assertEquals(1.0, reading?.ratio ?: -1.0, 0.0001)
        // Compact hex, gear 10, ratio 0.636 (Explorer 10th)
        val tenth = ObdProtocolParser.parseTransmissionGear("41A4030A027C")
        assertEquals(10, tenth?.gear)
        assertEquals(0.636, tenth?.ratio ?: -1.0, 0.0001)
        // Neutral/park = 0 is a real reading, not an error
        assertEquals(0, ObdProtocolParser.parseTransmissionGear("41A401000000")?.gear)
        // Ratio unsupported bit clear -> gear only
        val gearOnly = ObdProtocolParser.parseTransmissionGear("41A40103FFFF")
        assertEquals(3, gearOnly?.gear)
        assertNull(gearOnly?.ratio)
    }

    @Test
    fun unsupportedGearPidReturnsNull() {
        // A=0x00: neither gear nor ratio supported by this module
        assertNull(ObdProtocolParser.parseTransmissionGear("41A4000703E8"))
        assertNull(ObdProtocolParser.parseTransmissionGear("NO DATA"))
        assertNull(ObdProtocolParser.parseTransmissionGear(""))
        // Multi-ECU: first frame unsupported, second supports gear 4 -> second wins
        val multi = ObdProtocolParser.parseTransmissionGear("41A400000000\r41A4030406F0")
        assertEquals(4, multi?.gear)
    }

    @Test
    fun supportedBitmapChainReachesA4() {
        // 01A0 bitmap: bit7 = PID A1 (0x80), bit4 = PID A4 (0x10) -> 0x90 in first byte
        val supported = ObdProtocolParser.parseSupportedPids("41A090000000", "01A0")
        assertTrue("01A4" in supported)
        assertTrue("01A1" in supported)
    }

    @Test
    fun gearOnlyPolledWhenAdvertised() {
        val withGear = AdaptivePidScheduler(setOf("010B", "0104", "01A4"))
        val seen = (0 until 30).mapNotNull { withGear.nextAuxPid(it * 1000L) }.toSet()
        assertTrue("01A4" in seen)

        val withoutGear = AdaptivePidScheduler(setOf("010B", "0104"))
        val seenWithout = (0 until 30).mapNotNull { withoutGear.nextAuxPid(it * 1000L) }.toSet()
        assertTrue("01A4" !in seenWithout)
    }

    @Test
    fun applyParsedPidStoresGearAndPrunesWhenStale() {
        val (tel, ok) = Elm327SessionController.applyParsedPid(
            "01A4", "41A4030703E8", VehicleTelemetry(), nowMs = 100_000L
        )
        assertTrue(ok)
        assertEquals(7, tel.transmissionGear)
        assertEquals(1.0, tel.transmissionGearRatio ?: -1.0, 0.0001)

        val fresh = SpeedAndTelemetrySelector.pruneStaleTelemetry(tel, nowMs = 105_000L)
        assertEquals(7, fresh.transmissionGear)
        val stale = SpeedAndTelemetrySelector.pruneStaleTelemetry(tel, nowMs = 200_000L)
        assertNull(stale.transmissionGear)
        assertNull(stale.transmissionGearRatio)
    }

    @Test
    fun gearDisplayHonestFallback() {
        assertEquals("D" to "7", resolveGearDisplay(7).let { it.selector to it.indicatorText })
        assertEquals("D" to "10", resolveGearDisplay(10).let { it.selector to it.indicatorText })
        assertEquals("D" to "2", resolveGearDisplay(2).let { it.selector to it.indicatorText })
        // Gear 1 may be reverse: show the number, highlight nothing
        assertNull(resolveGearDisplay(1).selector)
        assertEquals("1", resolveGearDisplay(1).indicatorText)
        // Park/neutral and unknown: no highlight, "--"
        assertNull(resolveGearDisplay(0).selector)
        assertEquals("--", resolveGearDisplay(0).indicatorText)
        assertNull(resolveGearDisplay(null).selector)
        assertEquals("--", resolveGearDisplay(null).indicatorText)
        assertEquals("--", resolveGearDisplay(15).indicatorText)
    }
}
