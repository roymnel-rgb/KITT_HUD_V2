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
import kotlin.math.abs

/** Reference-look road paint geometry: blue lane ribbon, embedded triangles, left-edge chevrons. */
class ArRoadPaintTest {

    @Test
    fun ribbonEdge_isLaneWidthCentredOnRoute() {
        val (left, right) = ArRoadPaint.ribbonEdgeOffsets()
        // Heading north: left edge is west (negative east), right edge east, both at the pose.
        val (leftE, leftN) = ArRoadPaint.toEastNorth(listOf(left), 0.0).first()
        val (rightE, rightN) = ArRoadPaint.toEastNorth(listOf(right), 0.0).first()
        assertEquals(-ArRoadPaint.RIBBON_HALF_WIDTH_M, leftE, 1e-9)
        assertEquals(ArRoadPaint.RIBBON_HALF_WIDTH_M, rightE, 1e-9)
        assertEquals(0.0, leftN, 1e-9)
        assertEquals(0.0, rightN, 1e-9)
        assertTrue("ribbon is a full lane wide", rightE - leftE >= 3.0)
    }

    @Test
    fun triangle_pointsForwardInsideRibbon() {
        val tri = ArRoadPaint.triangleOffsets()
        assertEquals(3, tri.size)
        val tip = tri.maxByOrNull { it.first }!!
        assertTrue("tip is forward of base", tip.first > 2.0)
        assertTrue("triangle fits inside ribbon", tri.all { abs(it.second) < ArRoadPaint.RIBBON_HALF_WIDTH_M })
    }

    @Test
    fun chevron_isBoldUprightAndLeftOfRibbon() {
        // Heading north: billboard vertices west of the ribbon, tip highest.
        val pts = ArRoadPaint.chevronBillboard(0.0)
        assertEquals(6, pts.size)
        val widthE = pts.maxOf { it.first } - pts.minOf { it.first }
        assertTrue("chevron is bold (>2.8 m wide), was $widthE", widthE > 2.8)
        assertTrue("chevron centre left of route", pts.map { it.first }.average() < -2.0)
        assertTrue("tip stands upright", pts.maxOf { it.third } > 1.4)
        assertTrue("wings near ground", pts.minOf { it.third } < 0.3)
    }

    @Test
    fun chevron_rotatesWithBearing() {
        // Heading east: left of route is north, so chevron centre should be north of centreline.
        val pts = ArRoadPaint.chevronBillboard(90.0)
        assertTrue("chevron centre north when heading east", pts.map { it.second }.average() > 2.0)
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
        // Just before the corner the lookahead bearing already eases toward the turn.
        val before = poses.first { it.distanceAheadM in 50.0..60.0 }
        assertTrue("bearing eases into turn, was ${before.bearingDeg}", before.bearingDeg > 5.0)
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
