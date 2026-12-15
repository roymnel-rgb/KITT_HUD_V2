package com.kitt.hud

import com.kitt.hud.data.model.NavigationReading
import com.kitt.hud.data.model.NavProvider
import com.kitt.hud.engine.nav.mergeRouteSummary
import org.junit.Assert.assertEquals
import org.junit.Test

class RouteSummaryMergeTest {
    @Test fun compactSummaryRestoresJourneyMetrics() {
        val reading = com.kitt.hud.engine.nav.parseLegacyNavigation(
            "500 ft · Turn right", listOf("14 m • 8.6 mi • 4:42 PM"), true
        )!!
        assertEquals("14 m", reading.time)
        assertEquals("8.6 mi", reading.distance)
        assertEquals("500 ft", reading.nextTurnDistance)
    }
    @Test fun genuineDistanceWinsOverEstimate() {
        val primary = NavigationReading(provider = NavProvider.GOOGLE_MAPS,
            remainingDistanceText = "~8.0 MI", isDistanceExperimental = true)
        val summary = primary.copy(remainingDistanceText = "8.6 MI", isDistanceExperimental = false)
        val merged = mergeRouteSummary(primary, listOf(summary))
        assertEquals("8.6 MI", merged.remainingDistanceText)
        assertEquals(false, merged.isDistanceExperimental)
    }
    @Test fun estimateRetainsItsLabelWhenMerged() {
        val primary = NavigationReading(provider = NavProvider.GOOGLE_MAPS, remainingDistanceText = "")
        val summary = primary.copy(remainingDistanceText = "~8.0 MI", isDistanceExperimental = true)
        val merged = mergeRouteSummary(primary, listOf(summary))
        assertEquals("~8.0 MI", merged.remainingDistanceText)
        assertEquals(true, merged.isDistanceExperimental)
    }
    @Test fun fillsBothMissingFieldsWithoutReplacingManeuver() {
        val primary = NavigationReading(provider = NavProvider.GOOGLE_MAPS, etaText = "4:42 PM", nextTurnDistanceText = "500 FT", nextInstruction = "Turn right")
        val summary = primary.copy(remainingTimeText = "14 min", remainingDistanceText = "8.6 MI", nextTurnDistanceText = "", nextInstruction = "")
        val merged = mergeRouteSummary(primary, listOf(summary))
        assertEquals("14 min", merged.remainingTimeText)
        assertEquals("8.6 MI", merged.remainingDistanceText)
        assertEquals("500 FT", merged.nextTurnDistanceText)
        assertEquals("Turn right", merged.nextInstruction)
        assertEquals("4:42 PM", merged.etaText)
    }
    @Test fun rejectsConflictingEta() {
        val primary = NavigationReading(provider = NavProvider.GOOGLE_MAPS, etaText = "4:42 PM", remainingDistanceText = "")
        val other = primary.copy(etaText = "5:00 PM", remainingDistanceText = "20 MI")
        assertEquals("", mergeRouteSummary(primary, listOf(other)).remainingDistanceText)
    }
}
