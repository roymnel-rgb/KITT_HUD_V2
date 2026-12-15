package com.kitt.hud.engine.route

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Plain WGS84 coordinate. Kept free of Android types so it is unit-testable on the JVM. */
data class LatLng(val lat: Double, val lng: Double)

object GeoMath {
    private const val EARTH_RADIUS_M = 6_371_008.8

    fun distanceM(a: LatLng, b: LatLng): Double {
        val p1 = Math.toRadians(a.lat)
        val p2 = Math.toRadians(b.lat)
        val dp = p2 - p1
        val dl = Math.toRadians(b.lng - a.lng)
        val h = sin(dp / 2) * sin(dp / 2) + cos(p1) * cos(p2) * sin(dl / 2) * sin(dl / 2)
        return 2 * EARTH_RADIUS_M * atan2(sqrt(h), sqrt(1 - h))
    }

    /** Initial bearing a -> b in degrees, 0..360. */
    fun bearingDeg(a: LatLng, b: LatLng): Double {
        val p1 = Math.toRadians(a.lat)
        val p2 = Math.toRadians(b.lat)
        val dl = Math.toRadians(b.lng - a.lng)
        val y = sin(dl) * cos(p2)
        val x = cos(p1) * sin(p2) - sin(p1) * cos(p2) * cos(dl)
        return (Math.toDegrees(atan2(y, x)) + 360.0) % 360.0
    }

    /** Smallest signed difference to - from, in -180..180. */
    fun angleDiffDeg(from: Double, to: Double): Double {
        var d = (to - from) % 360.0
        if (d > 180) d -= 360
        if (d < -180) d += 360
        return d
    }

    fun absAngleDiffDeg(a: Double, b: Double): Double = abs(angleDiffDeg(a, b))

    fun destination(from: LatLng, bearingDeg: Double, distanceM: Double): LatLng {
        val ang = distanceM / EARTH_RADIUS_M
        val br = Math.toRadians(bearingDeg)
        val p1 = Math.toRadians(from.lat)
        val l1 = Math.toRadians(from.lng)
        val p2 = kotlin.math.asin(sin(p1) * cos(ang) + cos(p1) * sin(ang) * cos(br))
        val l2 = l1 + atan2(sin(br) * sin(ang) * cos(p1), cos(ang) - sin(p1) * sin(p2))
        return LatLng(Math.toDegrees(p2), ((Math.toDegrees(l2) + 540.0) % 360.0) - 180.0)
    }

    /** Result of projecting a point onto a segment. [t] is 0..1 along the segment. */
    data class Projection(val point: LatLng, val t: Double, val distanceM: Double)

    /** Projects [p] on segment a-b using a local equirectangular plane (fine for segments < few km). */
    fun projectOnSegment(p: LatLng, a: LatLng, b: LatLng): Projection {
        val latRef = Math.toRadians((a.lat + b.lat) / 2.0)
        val mx = 111_320.0 * cos(latRef)
        val my = 110_540.0
        val ax = 0.0
        val ay = 0.0
        val bx = (b.lng - a.lng) * mx
        val by = (b.lat - a.lat) * my
        val px = (p.lng - a.lng) * mx
        val py = (p.lat - a.lat) * my
        val len2 = bx * bx + by * by
        val t = if (len2 <= 1e-9) 0.0 else (((px - ax) * bx + (py - ay) * by) / len2).coerceIn(0.0, 1.0)
        val cx = ax + t * bx
        val cy = ay + t * by
        val dx = px - cx
        val dy = py - cy
        val point = LatLng(a.lat + cy / my, a.lng + cx / mx)
        return Projection(point, t, sqrt(dx * dx + dy * dy))
    }
}
