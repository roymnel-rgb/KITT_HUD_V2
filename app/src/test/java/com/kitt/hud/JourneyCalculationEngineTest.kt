package com.kitt.hud

import com.kitt.hud.data.model.NavState
import com.kitt.hud.data.model.SpeedUnit
import com.kitt.hud.engine.nav.JourneyCalculationEngine
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Calendar

class JourneyCalculationEngineTest {
    private fun at(hour: Int, minute: Int) = Calendar.getInstance().apply {
        set(2026, Calendar.DECEMBER, 8, hour, minute, 0)
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    @Test fun midnightRollover() {
        assertEquals(15L, JourneyCalculationEngine.minutesUntil("12:05 AM", at(23, 50)))
    }

    @Test fun estimateUsesAverageAndPreservesActualDistance() {
        val engine = JourneyCalculationEngine()
        val raw = NavState(isActive = true, sourceLabel = "GOOGLE MAPS", etaText = "4:15 PM")
        val now = at(16, 0)
        var result = raw
        repeat(10) { result = engine.calculate(raw, 96.56064, SpeedUnit.MPH, now + it * 1000L) }
        assertEquals("15 min", result.remainingTimeText)
        assertEquals("~15.0 MI", result.remainingDistanceText)
        assertEquals(true, result.isDistanceExperimental)
        val actual = engine.calculate(raw.copy(remainingDistanceText = "12 MI"), 96.56064, SpeedUnit.MPH, now + 10000)
        assertEquals("12 MI", actual.remainingDistanceText)
    }
}
