package com.kitt.hud.engine.ar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ArFallbackPolicyTest {
    private fun d(
        loc: Boolean = true, earth: String = "ENABLED", tracking: Boolean = true,
        h: Double? = 5.0, hd: Double? = 10.0, t: Long = 1000
    ) = ArFallbackPolicy.decide(loc, earth, tracking, h, hd, t)

    @Test fun goodGeospatialUsesGeospatial() {
        assertEquals(ArSource.GEOSPATIAL, d().source)
    }

    @Test fun missingLocationFallsBack() {
        val r = d(loc = false)
        assertEquals(ArSource.SENSOR_FALLBACK, r.source)
        assertTrue(r.reason.contains("LOCATION"))
    }

    @Test fun notAuthorizedFallsBackWithHint() {
        val r = d(earth = "ERROR_NOT_AUTHORIZED", tracking = false, h = null, hd = null)
        assertEquals(ArSource.SENSOR_FALLBACK, r.source)
        assertTrue(r.reason.contains("SHA-1"))
    }

    @Test fun quotaAndOldApkMapped() {
        assertTrue(d(earth = "ERROR_RESOURCE_EXHAUSTED").reason.contains("QUOTA"))
        assertTrue(d(earth = "ERROR_APK_VERSION_TOO_OLD").reason.contains("UPDATE"))
        assertTrue(d(earth = "ERROR_INTERNAL").reason.contains("ERROR_INTERNAL"))
    }

    @Test fun acquiringThenTimeout() {
        val early = d(tracking = false, h = null, hd = null, t = 5_000)
        val late = d(tracking = false, h = null, hd = null, t = 30_000)
        assertTrue(early.reason.contains("ACQUIRING"))
        assertTrue(late.reason.contains("NOT LOCKING"))
        assertEquals(ArSource.SENSOR_FALLBACK, early.source)
    }

    @Test fun poorAccuracyFallsBackAndRecovers() {
        assertEquals(ArSource.SENSOR_FALLBACK, d(h = 60.0).source)
        assertEquals(ArSource.SENSOR_FALLBACK, d(hd = 90.0).source)
        // 24 m / 39 deg used to count as "locked" and could paint the trail off-screen.
        assertEquals(ArSource.SENSOR_FALLBACK, d(h = 24.0, hd = 39.0).source)
        assertEquals(ArSource.GEOSPATIAL, d(h = 14.0, hd = 19.0).source)
    }

    @Test fun hysteresisKeepsGeospatialThroughAccuracyFlutter() {
        val prev = ArSource.GEOSPATIAL
        // Inside exit thresholds: stay, so arrows do not jump between sources.
        assertEquals(ArSource.GEOSPATIAL,
            ArFallbackPolicy.decide(true, "ENABLED", true, 20.0, 28.0, 1000, prev).source)
        // Beyond exit thresholds: fall back.
        assertEquals(ArSource.SENSOR_FALLBACK,
            ArFallbackPolicy.decide(true, "ENABLED", true, 30.0, 28.0, 1000, prev).source)
        assertEquals(ArSource.SENSOR_FALLBACK,
            ArFallbackPolicy.decide(true, "ENABLED", true, 20.0, 35.0, 1000, prev).source)
    }
}
