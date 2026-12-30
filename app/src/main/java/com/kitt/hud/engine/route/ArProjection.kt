package com.kitt.hud.engine.route

import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan

/** A projected AR marker. [x]/[y] are pixels in the displayed view. */
data class ArScreenPoint(val x: Float, val y: Float, val distanceM: Double, val scale: Float)

/**
 * The part of the full camera frame that is actually shown: digital/hardware zoom centred on the
 * frame, then the asymmetric mount-obstruction crop (e.g. 8% off the right edge) removed.
 * Coordinates are fractions of the full frame: u left->right, v top->bottom.
 */
data class ViewWindow(val u0: Double, val u1: Double, val v0: Double, val v1: Double) {
    val width: Double get() = u1 - u0
    val height: Double get() = v1 - v0

    companion object {
        fun from(zoom: Float, cropLeft: Float, cropRight: Float, cropTop: Float, cropBottom: Float): ViewWindow {
            val z = zoom.coerceAtLeast(1f).toDouble()
            val w0 = 1.0 / z
            val cl = cropLeft.coerceIn(0f, 0.42f)
            val cr = cropRight.coerceIn(0f, 0.42f)
            val ct = cropTop.coerceIn(0f, 0.42f)
            val cb = cropBottom.coerceIn(0f, 0.42f)
            return ViewWindow(
                0.5 - w0 / 2 + cl * w0, 0.5 + w0 / 2 - cr * w0,
                0.5 - w0 / 2 + ct * w0, 0.5 + w0 / 2 - cb * w0
            )
        }
    }
}

/**
 * Offline AR projection: places route points on the camera image using only GPS position,
 * compass heading, device pitch and roll. Used by the sensor-AR mode and whenever ARCore
 * Geospatial is unavailable, so route arrows still show with no network.
 *
 * Camera frame: +x right, +y up, +z forward. Ground markers sit [cameraHeightM] below the lens.
 * [hFovDeg]/[vFovDeg] describe the full frame at 1x; zoom and mount crop come from [window].
 */
class ArProjector(
    private val viewWidthPx: Float,
    private val viewHeightPx: Float,
    private val hFovDeg: Double = 70.0,
    private val vFovDeg: Double = 43.0,
    private val cameraHeightM: Double = 1.2,
    private val window: ViewWindow = ViewWindow(0.0, 1.0, 0.0, 1.0)
) {
    fun project(
        camera: LatLng,
        cameraHeadingDeg: Double,
        cameraPitchDeg: Double,
        point: LatLng,
        pointHeightM: Double = 0.0,
        cameraRollDeg: Double = 0.0
    ): ArScreenPoint? {
        val dist = GeoMath.distanceM(camera, point)
        val yaw = Math.toRadians(GeoMath.angleDiffDeg(cameraHeadingDeg, GeoMath.bearingDeg(camera, point)))
        val rightW = dist * sin(yaw)
        val forwardW = dist * cos(yaw)
        val upW = pointHeightM - cameraHeightM

        val pitch = Math.toRadians(cameraPitchDeg) // positive = camera tilted up
        val zc = forwardW * cos(pitch) + upW * sin(pitch)
        val yPitched = upW * cos(pitch) - forwardW * sin(pitch)
        if (zc < 0.5) return null

        val roll = Math.toRadians(cameraRollDeg) // positive = camera right side tilted up
        val xc = rightW * cos(roll) + yPitched * sin(roll)
        val yc = -rightW * sin(roll) + yPitched * cos(roll)

        val uFull = 0.5 + (xc / zc) / (2 * tan(Math.toRadians(hFovDeg / 2)))
        val vFull = 0.5 - (yc / zc) / (2 * tan(Math.toRadians(vFovDeg / 2)))
        val u = (uFull - window.u0) / window.width
        val v = (vFull - window.v0) / window.height
        // Wide bounds: near road paint legitimately extends past the frame edges and the
        // canvas clips it. Tight bounds made whole chevrons/ribbon segments vanish as soon
        // as one vertex left the frame, which looked like the overlay drifting away.
        if (u < -0.7 || u > 1.7 || v < -0.7 || v > 1.7) return null

        val scale = ((1.0 / window.width) * (12.0 / (dist + 12.0)) * 3.0).toFloat().coerceIn(0.15f, 1.5f)
        return ArScreenPoint((u * viewWidthPx).toFloat(), (v * viewHeightPx).toFloat(), dist, scale)
    }
}

/** Chooses where to draw route chevrons: evenly spaced along the route ahead of the vehicle. */
object ArRoutePlanner {

    data class ChevronPose(val position: LatLng, val bearingDeg: Double, val distanceAheadM: Double)

    fun chevronsAhead(route: Route, progressM: Double, spacingM: Double = 8.0, maxAheadM: Double = 90.0, minAheadM: Double = 6.0): List<ChevronPose> {
        val out = ArrayList<ChevronPose>()
        var d = minAheadM
        while (d <= maxAheadM) {
            val target = progressM + d
            if (target > route.totalShapeM) break
            pointAt(route, target)?.let { out.add(ChevronPose(it.first, it.second, d)) }
            d += spacingM
        }
        return out
    }

    private fun rawPointAt(route: Route, distanceM: Double): LatLng? {
        val c = route.cumulativeM
        if (c.size < 2 || distanceM < 0 || distanceM > c.last()) return null
        var i = 0
        while (i < c.size - 2 && c[i + 1] < distanceM) i++
        val segLen = c[i + 1] - c[i]
        val t = if (segLen <= 1e-6) 0.0 else (distanceM - c[i]) / segLen
        val a = route.shape[i]
        val b = route.shape[i + 1]
        return LatLng(a.lat + (b.lat - a.lat) * t, a.lng + (b.lng - a.lng) * t)
    }

    /** Position and local (lookahead-smoothed) bearing at [distanceM] along the route. */
    fun pointAt(route: Route, distanceM: Double): Pair<LatLng, Double>? {
        val c = route.cumulativeM
        if (c.size < 2 || distanceM < 0 || distanceM > c.last()) return null
        var i = 0
        while (i < c.size - 2 && c[i + 1] < distanceM) i++
        val segLen = c[i + 1] - c[i]
        val t = if (segLen <= 1e-6) 0.0 else (distanceM - c[i]) / segLen
        val a = route.shape[i]
        val b = route.shape[i + 1]
        val p = LatLng(a.lat + (b.lat - a.lat) * t, a.lng + (b.lng - a.lng) * t)
        // Lookahead bearing (toward a point 4 m further along the route) so chevron/ribbon
        // orientation eases through bends instead of snapping at each polyline vertex.
        val aheadDist = (distanceM + 4.0).coerceAtMost(c.last())
        val ahead = if (aheadDist > distanceM + 0.5) rawPointAt(route, aheadDist) else null
        val bearing = if (ahead != null) GeoMath.bearingDeg(p, ahead) else GeoMath.bearingDeg(a, b)
        return p to bearing
    }
}

/** Chevron outline in metres, in the local (forward, right) frame; rotated to a bearing at draw time. */
object ArChevronShape {
    private val LOCAL = listOf(
        1.0 to 0.0, -0.6 to 1.4, -1.2 to 1.4, 0.2 to 0.0, -1.2 to -1.4, -0.6 to -1.4
    )

    /** East/north offsets (metres) of each outline vertex for a chevron pointing along [bearingDeg]. */
    fun offsetsEastNorth(bearingDeg: Double, scale: Double = 1.0): List<Pair<Double, Double>> {
        val b = Math.toRadians(bearingDeg)
        return LOCAL.map { (fwd, right) ->
            val f = fwd * scale
            val r = right * scale
            (f * sin(b) + r * cos(b)) to (f * cos(b) - r * sin(b))
        }
    }

    /** Geographic position of an east/north offset from [center] (small distances only). */
    fun offsetPoint(center: LatLng, eastM: Double, northM: Double): LatLng =
        LatLng(center.lat + northM / 110_540.0, center.lng + eastM / (111_320.0 * cos(Math.toRadians(center.lat))))
}

/** A chevron ready to draw: outline in screen pixels plus how far away it is. */
data class ArChevronScreen(val outline: List<Pair<Float, Float>>, val distanceM: Double)

/**
 * Reference-look road paint geometry, in metres in the local (forward, right) frame.
 * A wide royal-blue lane ribbon centred on the route, lighter direction triangles embedded
 * in it, and bold cyan chevrons running along its left edge (the "avoid" side in Roy's
 * reference image). All shapes are ground-plane polygons projected like the chevrons, so
 * perspective, curve-following and distance fade come from the projection itself.
 */
object ArRoadPaint {
    /** Half-width of the blue lane ribbon: a ~3.4 m lane. */
    const val RIBBON_HALF_WIDTH_M = 1.7
    /** Chevron centres sit this far left of the route centreline. */
    const val CHEVRON_LEFT_OFFSET_M = 2.9

    /** Ribbon edge corners at one route pose: (left, right). A segment joins two poses' edges. */
    fun ribbonEdgeOffsets(): List<Pair<Double, Double>> = listOf(
        0.0 to -RIBBON_HALF_WIDTH_M,
        0.0 to RIBBON_HALF_WIDTH_M
    )

    /** Embedded direction triangle: tip forward, wide base behind, centred in the ribbon. */
    fun triangleOffsets(): List<Pair<Double, Double>> = listOf(
        2.6 to 0.0, -0.6 to 1.05, -0.6 to -1.05
    )

    /**
     * Bold chevron as an upright billboard (east, north, height) metres, shifted to the
     * ribbon's left edge. The reference chevrons stand upright; ground-flat chevrons render
     * as thin slivers from dash height, which is why the old overlay looked weak.
     */
    fun chevronBillboard(bearingDeg: Double): List<Triple<Double, Double, Double>> {
        // (right, up) outline: tip at top, wings low, notch in the middle.
        val local = listOf(
            0.0 to 1.55, 1.55 to 0.15, 0.88 to 0.15,
            0.0 to 0.78, -0.88 to 0.15, -1.55 to 0.15
        )
        return local.map { (right, up) ->
            val (e, n) = toEastNorth(listOf(0.0 to (right - CHEVRON_LEFT_OFFSET_M)), bearingDeg).first()
            Triple(e, n, up)
        }
    }

    /** Rotate (forward, right) metre offsets to east/north for a route bearing. */
    fun toEastNorth(offsets: List<Pair<Double, Double>>, bearingDeg: Double): List<Pair<Double, Double>> {
        val b = Math.toRadians(bearingDeg)
        return offsets.map { (fwd, right) ->
            (fwd * sin(b) + right * cos(b)) to (fwd * cos(b) - right * sin(b))
        }
    }
}

/** One projected road-paint marker: chevron + ribbon segment + optional embedded triangle. */
data class ArMarkerScreen(
    val chevron: List<Pair<Float, Float>>,
    val ribbon: List<Pair<Float, Float>>,
    val triangle: List<Pair<Float, Float>>,
    val distanceM: Double
)
