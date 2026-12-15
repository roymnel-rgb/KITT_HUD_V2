package com.kitt.hud.engine.route

import com.kitt.hud.data.model.ManeuverType

/** One lane of the road at a maneuver. [directions] are the ways the lane may be used. */
data class LaneInfo(
    val directions: List<ManeuverType>,
    /** True when taking this lane leads to the next maneuver of the route. */
    val recommended: Boolean
)

data class RouteManeuver(
    val type: ManeuverType,
    val valhallaType: Int,
    val instruction: String,
    val streetName: String,
    val lengthM: Double,
    val timeSec: Double,
    /** Index into [Route.shape] where this maneuver begins / ends. */
    val beginShapeIndex: Int,
    val endShapeIndex: Int,
    val roundaboutExit: Int? = null,
    /** Lanes of the road approaching this maneuver, if the map data carries them. */
    val lanes: List<LaneInfo> = emptyList()
)

data class Route(
    val shape: List<LatLng>,
    val maneuvers: List<RouteManeuver>,
    val lengthM: Double,
    val timeSec: Double,
    val destinationName: String = ""
) {
    /** cumulativeM[i] = distance along the route from shape[0] to shape[i]. */
    val cumulativeM: DoubleArray = DoubleArray(shape.size).also { c ->
        for (i in 1 until shape.size) c[i] = c[i - 1] + GeoMath.distanceM(shape[i - 1], shape[i])
    }
    val totalShapeM: Double get() = if (cumulativeM.isEmpty()) 0.0 else cumulativeM.last()
}

/** A road edge from trace_attributes, reduced to what lane guidance needs. */
data class EdgeLaneData(
    val beginShapeIndex: Int,
    val endShapeIndex: Int,
    val laneCount: Int?,
    val turnLanes: List<TurnLane>,
    val speedLimitKmh: Int?
)

/** One entry of Valhalla's `turn_lanes`. [directionsMask] uses Valhalla's lane bitmask. */
data class TurnLane(val directionsMask: Int, val valid: Boolean, val active: Boolean)
