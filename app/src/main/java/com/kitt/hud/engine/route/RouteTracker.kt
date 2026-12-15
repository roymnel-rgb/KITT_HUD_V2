package com.kitt.hud.engine.route

/** Snapshot of where the vehicle is on the active route. */
data class RouteProgress(
    val snapped: LatLng,
    val offRouteM: Double,
    val progressM: Double,
    val remainingM: Double,
    val remainingSec: Double,
    val maneuverIndex: Int,
    val distanceToManeuverM: Double,
    val shapeIndex: Int,
    val bearingDeg: Double,
    val arrived: Boolean,
    val needsReroute: Boolean
)

/**
 * On-device map matching against the active route. Cheap enough to run on every GPS fix, so no
 * native call is needed while the driver stays on route. Off-route detection requires several
 * consecutive bad fixes so one noisy GPS sample does not trigger a reroute.
 */
class RouteTracker(
    val route: Route,
    private val offRouteThresholdM: Double = 35.0,
    private val offRouteFixesRequired: Int = 3,
    private val arrivalRadiusM: Double = 25.0
) {
    private var lastSegment = 0
    private var badFixes = 0

    fun update(position: LatLng, accuracyM: Double = 5.0, headingDeg: Double? = null): RouteProgress {
        val shape = route.shape
        val (seg, proj) = nearestSegment(position, headingDeg)
        lastSegment = seg
        val progress = route.cumulativeM[seg] + proj.t * (route.cumulativeM[seg + 1] - route.cumulativeM[seg])

        val threshold = offRouteThresholdM + accuracyM.coerceAtMost(40.0)
        if (proj.distanceM > threshold) badFixes++ else badFixes = 0

        val maneuverIdx = currentManeuver(seg)
        val m = route.maneuvers.getOrNull(maneuverIdx)
        val endShape = m?.endShapeIndex?.coerceIn(0, shape.size - 1) ?: (shape.size - 1)
        val toManeuver = (route.cumulativeM[endShape] - progress).coerceAtLeast(0.0)

        val remaining = (route.totalShapeM - progress).coerceAtLeast(0.0)
        val remainingSec = if (route.totalShapeM > 0) route.timeSec * (remaining / route.totalShapeM) else 0.0
        val arrived = GeoMath.distanceM(position, shape.last()) <= arrivalRadiusM ||
            (remaining <= arrivalRadiusM && proj.distanceM <= threshold)

        return RouteProgress(
            snapped = proj.point,
            offRouteM = proj.distanceM,
            progressM = progress,
            remainingM = remaining,
            remainingSec = remainingSec,
            maneuverIndex = maneuverIdx,
            distanceToManeuverM = toManeuver,
            shapeIndex = seg,
            bearingDeg = GeoMath.bearingDeg(shape[seg], shape[seg + 1]),
            arrived = arrived,
            needsReroute = badFixes >= offRouteFixesRequired && !arrived
        )
    }

    /** Which maneuver is the next one ahead: the first whose end lies beyond the matched segment. */
    private fun currentManeuver(segment: Int): Int {
        val ms = route.maneuvers
        for (i in ms.indices) {
            if (segment < ms[i].endShapeIndex) return i
        }
        return (ms.size - 1).coerceAtLeast(0)
    }

    /**
     * Searches a window ahead of the last match first (the car does not teleport), and falls
     * back to the whole route when nothing nearby is close enough, e.g. after a GPS gap.
     * Heading is used to reject the opposite carriageway when two segments are equally close.
     */
    private fun nearestSegment(p: LatLng, headingDeg: Double?): Pair<Int, GeoMath.Projection> {
        val last = route.shape.size - 2
        val from = (lastSegment - 3).coerceAtLeast(0)
        val to = (lastSegment + 60).coerceAtMost(last)
        val local = best(p, from, to, headingDeg)
        if (local.second.distanceM <= offRouteThresholdM) return local
        val global = best(p, 0, last, headingDeg)
        return if (global.second.distanceM < local.second.distanceM) global else local
    }

    private fun best(p: LatLng, from: Int, to: Int, headingDeg: Double?): Pair<Int, GeoMath.Projection> {
        var bestSeg = from
        var bestProj = GeoMath.projectOnSegment(p, route.shape[from], route.shape[from + 1])
        var bestScore = score(bestProj, from, headingDeg)
        for (i in from + 1..to) {
            val pr = GeoMath.projectOnSegment(p, route.shape[i], route.shape[i + 1])
            val sc = score(pr, i, headingDeg)
            if (sc < bestScore) { bestScore = sc; bestSeg = i; bestProj = pr }
        }
        return bestSeg to bestProj
    }

    private fun score(pr: GeoMath.Projection, seg: Int, headingDeg: Double?): Double {
        if (headingDeg == null) return pr.distanceM
        val segBearing = GeoMath.bearingDeg(route.shape[seg], route.shape[seg + 1])
        val diff = GeoMath.absAngleDiffDeg(segBearing, headingDeg)
        return pr.distanceM + if (diff > 100) 25.0 else 0.0
    }
}
