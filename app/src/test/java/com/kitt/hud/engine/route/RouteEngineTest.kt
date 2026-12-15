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

    private fun responseJson(): String = """
    {"trip":{"units":"kilometers","summary":{"length":0.33,"time":60},
     "legs":[{"shape":"${Polyline.encode(pts)}","summary":{"length":0.33,"time":60},
      "maneuvers":[
       {"type":1,"instruction":"Drive north on Main Street.","street_names":["Main Street"],"length":0.222,"time":40,"begin_shape_index":0,"end_shape_index":2},
       {"type":10,"instruction":"Turn right onto Oak Avenue.","street_names":["Oak Avenue"],"length":0.222,"time":20,"begin_shape_index":2,"end_shape_index":4},
       {"type":4,"instruction":"You have arrived.","street_names":[],"length":0,"time":0,"begin_shape_index":4,"end_shape_index":4}
      ]}]}}"""

    private val traceJson = """
    {"edges":[
      {"begin_shape_index":0,"end_shape_index":2,"lane_count":3,"speed_limit":50,
       "turn_lanes":[{"directions_mask":2,"valid":false,"active":false},{"directions_mask":66,"valid":true,"active":true},{"directions_mask":64,"valid":true,"active":false}]},
      {"begin_shape_index":2,"end_shape_index":4,"lane_count":1,"speed_limit":30,"turn_lanes":[]}
    ]}"""

    @Test fun polylineRoundTrip() {
        val decoded = Polyline.decode(Polyline.encode(pts))
        assertEquals(pts.size, decoded.size)
        pts.indices.forEach { assertTrue(GeoMath.distanceM(pts[it], decoded[it]) < 0.5) }
    }

    @Test fun parsesRouteAndManeuvers() {
        val r = ValhallaProtocol.parseRoute(responseJson(), "Home")
        assertEquals(5, r.shape.size)
        assertEquals(3, r.maneuvers.size)
        assertEquals(ManeuverType.TURN_RIGHT, r.maneuvers[1].type)
        assertEquals("Oak Avenue", r.maneuvers[1].streetName)
        assertEquals(330.0, r.lengthM, 0.1)
    }

    @Test fun attachesLanesToApproachingManeuver() {
        val r = ValhallaProtocol.attachLanes(ValhallaProtocol.parseRoute(responseJson()), ValhallaProtocol.parseEdges(traceJson))
        // lanes of edge ending at shape index 2 belong to the maneuver beginning at 2 (the right turn)
        val lanes = r.maneuvers[1].lanes
        assertEquals(3, lanes.size)
        assertEquals(listOf(ManeuverType.STRAIGHT), lanes[0].directions)
        assertEquals(listOf(ManeuverType.STRAIGHT, ManeuverType.TURN_RIGHT), lanes[1].directions)
        assertTrue(lanes[1].recommended)
        assertEquals(50, ValhallaProtocol.speedLimitAt(ValhallaProtocol.parseEdges(traceJson), 1))
    }

    @Test fun trackerFollowsRouteAndReportsNextTurn() {
        val r = ValhallaProtocol.parseRoute(responseJson())
        val t = RouteTracker(r)
        val p = t.update(LatLng(40.0005, -74.00001), 5.0, 0.0)
        assertEquals(0, p.maneuverIndex)
        assertEquals(167.0, p.distanceToManeuverM, 6.0)
        assertFalse(p.needsReroute)
        val p2 = t.update(LatLng(40.0020, -73.9995), 5.0, 90.0)
        assertEquals(1, p2.maneuverIndex)
    }

    @Test fun trackerFlagsRerouteOnlyAfterRepeatedBadFixes() {
        val t = RouteTracker(ValhallaProtocol.parseRoute(responseJson()))
        val off = LatLng(40.0010, -74.0010) // ~85 m west of the road
        assertFalse(t.update(off).needsReroute)
        assertFalse(t.update(off).needsReroute)
        assertTrue(t.update(off).needsReroute)
        assertFalse(t.update(LatLng(40.0010, -74.0000)).needsReroute)
    }

    @Test fun trackerDetectsArrival() {
        val t = RouteTracker(ValhallaProtocol.parseRoute(responseJson()))
        assertTrue(t.update(LatLng(40.0020, -73.9980)).arrived)
    }

    @Test fun routerReturnsFailureWithoutTiles() {
        val gw = object : ValhallaGateway {
            override val isReady = false
            override fun route(requestJson: String) = ""
            override fun traceAttributes(requestJson: String) = ""
        }
        assertTrue(OfflineRouter(gw).calculate(pts[0], pts[4]) is RouteResult.Failure)
    }

    @Test fun routerSurvivesLaneLookupFailure() {
        val gw = object : ValhallaGateway {
            override val isReady = true
            override fun route(requestJson: String) = responseJson()
            override fun traceAttributes(requestJson: String): String = error("no lanes")
        }
        val res = OfflineRouter(gw).calculate(pts[0], pts[4], "Home")
        assertTrue(res is RouteResult.Success)
    }

    @Test fun requestIsValidJsonWithHeading() {
        val json = ValhallaProtocol.routeRequest(pts[0], pts[4], 90.0)
        val obj = MiniJson.parse(json) as Map<*, *>
        assertEquals("auto", obj["costing"])
        assertTrue(json.contains("\"heading\":90"))
    }

    @Test fun navStateMapsDistancesAndLanes() {
        val r = ValhallaProtocol.attachLanes(ValhallaProtocol.parseRoute(responseJson(), "Home"), ValhallaProtocol.parseEdges(traceJson))
        val p = RouteTracker(r).update(LatLng(40.0005, -74.0), 5.0, 0.0)
        val s = NavStateMapper.toNavState(r, p, metric = true, nowMs = 0L)
        assertTrue(s.isActive)
        assertEquals(ManeuverType.TURN_RIGHT, s.maneuver)
        assertEquals(3, s.routeLaneRecommendations.size)
        assertEquals("150 M", s.nextTurnDistanceText)
        assertEquals("Home", s.destinationName)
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
