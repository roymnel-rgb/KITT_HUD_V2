package com.kitt.hud

import com.kitt.hud.engine.route.ArProjector
import com.kitt.hud.engine.route.ArRoadPaint
import com.kitt.hud.engine.route.ArRoutePlanner
import com.kitt.hud.engine.route.GeoMath
import com.kitt.hud.engine.route.LatLng
import com.kitt.hud.engine.route.Route
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Plain blue route-line geometry: one continuous line centred on the route, no arrows. */
class ArRoadPaintTest {

    @Test
    fun routeLine_isPlainLineWidthCentredOnRoute() {
        val (left, right) = ArRoadPaint.ribbonEdgeOffsets()
        // Heading north: left edge is west (negative east), right edge east, both at the pose.
        val (leftE, leftN) = ArRoadPaint.toEastNorth(listOf(left), 0.0).first()
        val (rightE, rightN) = ArRoadPaint.toEastNorth(listOf(right), 0.0).first()
        assertEquals(-ArRoadPaint.RIBBON_HALF_WIDTH_M, leftE, 1e-9)
        assertEquals(ArRoadPaint.RIBBON_HALF_WIDTH_M, rightE, 1e-9)
        assertEquals(0.0, leftN, 1e-9)
        assertEquals(0.0, rightN, 1e-9)
        assertTrue("line is about a metre wide, not a full lane", rightE - leftE in 0.8..1.6)
    }

    @Test
    fun projection_nearOffFramePointStillProjectsForClipping() {
        // 50 deg right of heading: outside the frame, but the polygon must still be returned
        // (canvas clips it) instead of the whole marker vanishing.
        val cam = LatLng(40.0, -74.0)
        val proj = ArProjector(1000f, 500f)
        assertNotNull(proj.project(cam, 0.0, 0.0, GeoMath.destination(cam, 50.0, 30.0)))
    }

    @Test
    fun planner_followsRouteThroughRightTurn() {
        val start = LatLng(40.0, -74.0)
        val corner = GeoMath.destination(start, 0.0, 60.0)      // north 60 m
        val end = GeoMath.destination(corner, 90.0, 120.0)      // then east
        val route = Route(listOf(start, corner, end), emptyList(), 180.0, 60.0)
        val poses = ArRoutePlanner.chevronsAhead(route, 0.0, spacingM = 10.0, maxAheadM = 120.0, minAheadM = 10.0)
        assertTrue(poses.size >= 10)
        // After the corner, poses head east and sit east of the corner.
        val after = poses.filter { it.distanceAheadM > 80.0 }
        assertTrue(after.isNotEmpty())
        assertTrue(after.all { it.bearingDeg in 70.0..110.0 })
        assertTrue(after.all { it.position.lng > corner.lng })
        // At the corner the lookahead bearing already points into the turn.
        val atCorner = poses.first { it.distanceAheadM == 60.0 }
        assertTrue("bearing eases into turn, was ${atCorner.bearingDeg}", atCorner.bearingDeg > 45.0)
    }

    @Test
    fun planner_followsRouteThroughLeftTurn() {
        val start = LatLng(40.0, -74.0)
        val corner = GeoMath.destination(start, 0.0, 60.0)
        val end = GeoMath.destination(corner, 270.0, 120.0)    // then west
        val route = Route(listOf(start, corner, end), emptyList(), 180.0, 60.0)
        val poses = ArRoutePlanner.chevronsAhead(route, 0.0, spacingM = 10.0, maxAheadM = 120.0, minAheadM = 10.0)
        val after = poses.filter { it.distanceAheadM > 80.0 }
        assertTrue(after.all { it.bearingDeg in 250.0..290.0 })
        assertTrue(after.all { it.position.lng < corner.lng })
    }
}
