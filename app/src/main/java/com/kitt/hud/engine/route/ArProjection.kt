package com.kitt.hud.engine.route

import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan

/** A projected AR marker. [x]/[y] are pixels in the displayed (cropped) view. */
data class ArScreenPoint(val x: Float, val y: Float, val distanceM: Double, val scale: Float)

/**
 * Offline AR fallback: projects route points onto the camera image using only GPS position,
 * compass heading and device pitch. Used when ARCore Geospatial (VPS) is unavailable or has not
 * localised yet, so the route arrows still appear without any network.
 *
 * Camera frame: +x right, +y up, +z forward. Ground markers sit [cameraHeightM] below the lens.
 * The phone mount hides the right edge of the image, so the view shows only the left
 * 1/[cropZoom] of the full camera frame, stretched to the screen (left-anchored crop-zoom).
 */
class ArProjector(
    private val viewWidthPx: Float,
    private val viewHeightPx: Float,
    private val hFovDeg: Double = 65.0,
    private val vFovDeg: Double = 50.0,
    private val cameraHeightM: Double = 1.2,
    private val cropZoom: Double = 1.0
) {
    fun project(
        camera: LatLng,
        cameraHeadingDeg: Double,
        cameraPitchDeg: Double,
        point: LatLng,
        pointHeightM: Double = 0.0
    ): ArScreenPoint? {
        val dist = GeoMath.distanceM(camera, point)
        val yaw = Math.toRadians(GeoMath.angleDiffDeg(cameraHeadingDeg, GeoMath.bearingDeg(camera, point)))
        val right = dist * sin(yaw)
        val forward = dist * cos(yaw)
        val up = pointHeightM - cameraHeightM

        val pitch = Math.toRadians(cameraPitchDeg) // positive = camera tilted up
        val zc = forward * cos(pitch) + up * sin(pitch)
        val yc = up * cos(pitch) - forward * sin(pitch)
        if (zc < 0.5) return null

        val u = 0.5 + (right / zc) / (2 * tan(Math.toRadians(hFovDeg / 2)))   // 0..1 over full frame
        val v = 0.5 - (yc / zc) / (2 * tan(Math.toRadians(vFovDeg / 2)))      // 0..1 over full frame
        val uCropped = u * cropZoom                                            // left-anchored crop
        val vCropped = 0.5 + (v - 0.5) * cropZoom
        if (uCropped < -0.1 || uCropped > 1.1 || vCropped < -0.1 || vCropped > 1.1) return null

        val scale = (cropZoom * (12.0 / (dist + 12.0)) * 3.0).toFloat().coerceIn(0.15f, 1.5f)
        return ArScreenPoint((uCropped * viewWidthPx).toFloat(), (vCropped * viewHeightPx).toFloat(), dist, scale)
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

    /** Position and local bearing at [distanceM] along the route. */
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
        return p to GeoMath.bearingDeg(a, b)
    }
}
