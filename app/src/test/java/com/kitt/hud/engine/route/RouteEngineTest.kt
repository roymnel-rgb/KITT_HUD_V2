package com.kitt.hud.engine.route

import com.kitt.hud.data.model.ManeuverType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteEngineTest {

    // Straight road heading north then a right turn east; 0.001 deg lat ~ 111 m.
    private val pts = listOf(
        LatLng(40.0000, -74.0000), LatLng(40.0010, -74.0000), LatLng(40.0020, -74.0000),
        LatLng(40.0020, -73.9990), LatLng(40.0020, -73.9980)
    )

    private val route = com.kitt.hud.engine.gnav.GoogleNavigationController.polylineRoute(pts, 60.0, "Home")

    @Test fun polylineRoundTrip() {
        val decoded = Polyline.decode(Polyline.encode(pts))
        assertEquals(pts.size, decoded.size)
        pts.indices.forEach { assertTrue(GeoMath.distanceM(pts[it], decoded[it]) < 0.5) }
    }

    @Test fun googlePolylineBecomesTrackableRoute() {
        assertEquals(5, route.shape.size)
        assertEquals(330.0, route.lengthM, 1.0)
        assertEquals(ManeuverType.DESTINATION, route.maneuvers.single().type)
    }

    @Test fun trackerFollowsRouteAndReportsRemaining() {
        val t = RouteTracker(route)
        val p = t.update(LatLng(40.0005, -74.00001), 5.0, 0.0)
        assertEquals(0, p.maneuverIndex)
        assertEquals(275.0, p.remainingM, 10.0)
        assertFalse(p.needsReroute)
    }

    @Test fun trackerFlagsRerouteOnlyAfterRepeatedBadFixes() {
        val t = RouteTracker(route)
        val off = LatLng(40.0010, -74.0010) // ~85 m west of the road
        assertFalse(t.update(off).needsReroute)
        assertFalse(t.update(off).needsReroute)
        assertTrue(t.update(off).needsReroute)
        assertFalse(t.update(LatLng(40.0010, -74.0000)).needsReroute)
    }

    @Test fun trackerDetectsArrival() {
        assertTrue(RouteTracker(route).update(LatLng(40.0020, -73.9980)).arrived)
    }
}

class ArProjectionTest {
    private val cam = LatLng(40.0, -74.0)

    @Test fun pointAheadIsNearHorizontalCentre() {
        val proj = ArProjector(1000f, 500f)
        val p = proj.project(cam, 0.0, 0.0, GeoMath.destination(cam, 0.0, 30.0))!!
        assertEquals(500.0, p.x.toDouble(), 2.0)
        assertTrue(p.y > 250f) // ground is below the horizon
    }

    @Test fun pointOnTheRightAppearsRight() {
        val proj = ArProjector(1000f, 500f)
        val p = proj.project(cam, 0.0, 0.0, GeoMath.destination(cam, 20.0, 40.0))!!
        assertTrue(p.x > 500f)
    }

    @Test fun pointBehindIsHidden() {
        val proj = ArProjector(1000f, 500f)
        assertTrue(proj.project(cam, 0.0, 0.0, GeoMath.destination(cam, 180.0, 30.0)) == null)
    }

    @Test fun viewWindowCropsRightEdgeAndZoomsCentre() {
        val w = ViewWindow.from(2.0f, 0f, 0.08f, 0f, 0f)
        assertEquals(0.25, w.u0, 1e-9)
        assertEquals(0.75 - 0.08 * 0.5, w.u1, 1e-9)
        assertEquals(0.25, w.v0, 1e-9)
        assertEquals(0.75, w.v1, 1e-9)
    }

    @Test fun zoomMovesOffCentreTargetsFurtherOut() {
        val full = ArProjector(1000f, 500f)
        val zoomed = ArProjector(1000f, 500f, window = ViewWindow.from(2.0f, 0f, 0f, 0f, 0f))
        val target = GeoMath.destination(cam, 10.0, 60.0)
        val a = full.project(cam, 0.0, 0.0, target)!!
        val b = zoomed.project(cam, 0.0, 0.0, target)!!
        assertTrue(b.x - 500f > a.x - 500f)
    }

    @Test fun rollTiltsTheHorizon() {
        val proj = ArProjector(1000f, 500f)
        val target = GeoMath.destination(cam, 90.0, 50.0) // beside the camera, ahead-right
        val level = proj.project(cam, 75.0, 0.0, target, cameraHeightM2())!!
        val rolled = proj.project(cam, 75.0, 0.0, target, cameraHeightM2(), cameraRollDeg = 10.0)!!
        assertTrue(rolled.y > level.y) // camera right side up -> things on the right appear lower
    }

    private fun cameraHeightM2() = 1.2 // point at lens height so it sits on the horizon

    @Test fun chevronsAreSpacedAlongRoute() {
        val pts = listOf(LatLng(40.0, -74.0), LatLng(40.001, -74.0), LatLng(40.002, -74.0))
        val route = Route(pts, emptyList(), 222.0, 30.0)
        val ch = ArRoutePlanner.chevronsAhead(route, 0.0, spacingM = 10.0, maxAheadM = 50.0, minAheadM = 5.0)
        assertEquals(5, ch.size)
        assertEquals(5.0, ch[0].distanceAheadM, 0.01)
        assertEquals(0.0, ch[0].bearingDeg, 0.5)
    }
}
