package com.kitt.hud.engine

import com.kitt.hud.engine.economy.GasPriceTracker
import com.kitt.hud.engine.economy.PricePoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GasPriceTrackerTest {
    private val day = 86_400_000L
    private val now = 100 * day

    @Test fun emptyHistoryHasNoTrend() {
        val t = GasPriceTracker.analyze(emptyList(), now, 3.0, 0.2)
        assertNull(t.latest); assertNull(t.changeFromPrevious); assertFalse(t.belowAlertThreshold)
    }

    @Test fun computesChangeRangeNetAndAlert() {
        val pts = listOf(
            PricePoint(now - 50 * day, 3.80),
            PricePoint(now - 20 * day, 3.20),
            PricePoint(now - 10 * day, 3.10),
            PricePoint(now - 1 * day, 2.95)
        )
        val t = GasPriceTracker.analyze(pts, now, alertBelowPerGal = 3.00, upsidePerGal = 0.15)
        assertEquals(2.95, t.latest!!.pricePerGal, 1e-9)
        assertEquals(-0.15, t.changeFromPrevious!!, 1e-9)
        assertEquals(2.95, t.low30d!!, 1e-9)
        assertEquals(3.20, t.high30d!!, 1e-9) // 50-day-old $3.80 is outside the 30-day window
        assertEquals(2.80, t.netAfterUpside!!, 1e-9)
        assertTrue(t.belowAlertThreshold)
        assertEquals(4, t.sparkline.size)
    }

    @Test fun alertOffWhenThresholdZero() {
        val t = GasPriceTracker.analyze(listOf(PricePoint(now, 1.0)), now, 0.0, 0.0)
        assertFalse(t.belowAlertThreshold)
    }

    @Test fun ignoresNonPositivePrices() {
        val t = GasPriceTracker.analyze(listOf(PricePoint(now, 0.0), PricePoint(now - day, 3.0)), now, 0.0, 0.0)
        assertEquals(3.0, t.latest!!.pricePerGal, 1e-9)
    }
}
