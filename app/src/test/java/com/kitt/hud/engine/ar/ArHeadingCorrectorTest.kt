package com.kitt.hud.engine.ar

import com.kitt.hud.engine.route.ArRoutePlanner
import com.kitt.hud.engine.route.GeoMath
import com.kitt.hud.engine.route.LatLng
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ArHeadingCorrectorTest {
    private val start = LatLng(33.7490, -84.3880)

    /** Drives due north at 15 m/s while ARCore believes the travel direction is [rot] degrees clockwise of that. */
    private fun drive(c: ArHeadingCorrector, rot: Double, seconds: Int = 12) {
        for (i in 0..seconds * 2) {
            val tSec = i * 0.5
            val earth = GeoMath.destination(start, (0.0 + rot + 360) % 360, 15.0 * tSec)
            c.add((tSec * 1000).toLong(), earth, 0.0, 15.0)
        }
    }

    @Test fun findsTheRotation() {
        val c = ArHeadingCorrector()
        drive(c, 22.0)
        assertEquals(22.0, c.appliedDeg, 1.5)
        val d = ArHeadingCorrector()
        drive(d, -17.0)
        assertEquals(-17.0, d.appliedDeg, 1.5)
    }

    @Test fun goodLockIsLeftAlone() {
        val c = ArHeadingCorrector()
        drive(c, 1.0)
        assertEquals(0.0, c.appliedDeg, 0.0)
    }

    @Test fun slowOrTurningDrivingDoesNotUpdate() {
        val c = ArHeadingCorrector()
        for (i in 0..40) c.add(i * 500L, GeoMath.destination(start, 30.0, 2.0 * i), 0.0, 2.0)
        assertEquals(0.0, c.estimateDeg, 0.0)
        val t = ArHeadingCorrector()
        for (i in 0..40) t.add(i * 500L, GeoMath.destination(start, 30.0, 8.0 * i), (i * 5.0) % 360, 15.0)
        assertEquals(0.0, t.estimateDeg, 0.0)
    }

    @Test fun placementRotatesAboutTheCameraAndKeepsDistance() {
        val truth = start
        val earth = LatLng(start.lat + 0.00005, start.lng + 0.00005)
        val ahead = GeoMath.destination(truth, 0.0, 40.0)
        val out = ArHeadingCorrector.place(listOf(ArRoutePlanner.ChevronPose(ahead, 0.0, 40.0)), truth, earth, 20.0)[0]
        assertEquals(40.0, GeoMath.distanceM(earth, out.position), 0.5)
        assertEquals(20.0, GeoMath.bearingDeg(earth, out.position), 0.5)
        assertEquals(20.0, out.bearingDeg, 1e-6)
        assertTrue(out.distanceAheadM == 40.0)
    }
}
