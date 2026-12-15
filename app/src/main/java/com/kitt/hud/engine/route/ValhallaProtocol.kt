package com.kitt.hud.engine.route

import com.kitt.hud.data.model.ManeuverType

/**
 * Builds Valhalla JSON requests and parses its JSON responses. Pure Kotlin so it can be tested
 * without a device; the native engine only has to move strings in and out ([ValhallaGateway]).
 */
object ValhallaProtocol {

    fun routeRequest(origin: LatLng, destination: LatLng, originHeadingDeg: Double? = null, language: String = "en-US", metric: Boolean = true): String {
        val from = linkedMapOf<String, Any?>("lat" to origin.lat, "lon" to origin.lng)
        if (originHeadingDeg != null) {
            from["heading"] = originHeadingDeg.toInt()
            from["heading_tolerance"] = 60
        }
        val req = linkedMapOf<String, Any?>(
            "locations" to listOf(
                from,
                linkedMapOf<String, Any?>("lat" to destination.lat, "lon" to destination.lng)
            ),
            "costing" to "auto",
            "directions_options" to linkedMapOf<String, Any?>(
                "units" to if (metric) "kilometers" else "miles",
                "language" to language
            )
        )
        return MiniJson.write(req)
    }

    /** Edge-walk over the already-computed route shape to obtain lane + speed-limit attributes. */
    fun traceAttributesRequest(shape: List<LatLng>): String {
        val req = linkedMapOf<String, Any?>(
            "encoded_polyline" to Polyline.encode(shape, 6),
            "costing" to "auto",
            "shape_match" to "edge_walk",
            "filters" to linkedMapOf<String, Any?>(
                "attributes" to listOf(
                    "edge.begin_shape_index", "edge.end_shape_index", "edge.lane_count",
                    "edge.turn_lanes", "edge.speed_limit", "edge.names"
                ),
                "action" to "include"
            )
        )
        return MiniJson.write(req)
    }

    fun parseRoute(responseJson: String, destinationName: String = ""): Route {
        val root = MiniJson.parse(responseJson).asObj() ?: error("Valhalla response is not an object")
        val trip = root["trip"].asObj() ?: error(root.str("error") ?: "No route in response")
        val shape = ArrayList<LatLng>()
        val maneuvers = ArrayList<RouteManeuver>()
        var totalLen = 0.0
        var totalTime = 0.0
        val miles = trip.str("units")?.startsWith("mi") == true
        for (legAny in trip["legs"].asList()) {
            val leg = legAny.asObj() ?: continue
            val legShape = Polyline.decode(leg.str("shape") ?: "", 6)
            // legs share the joining vertex: skip the duplicate on later legs
            val offset = if (shape.isEmpty()) 0 else shape.size - 1
            if (shape.isEmpty()) shape.addAll(legShape) else shape.addAll(legShape.drop(1))
            for (mAny in leg["maneuvers"].asList()) {
                val m = mAny.asObj() ?: continue
                val vType = m.int("type") ?: 0
                val lengthKm = (m.num("length") ?: 0.0) * if (miles) 1.609344 else 1.0
                maneuvers.add(
                    RouteManeuver(
                        type = mapManeuver(vType),
                        valhallaType = vType,
                        instruction = m.str("instruction") ?: "",
                        streetName = m["street_names"].asList().firstOrNull() as? String ?: "",
                        lengthM = lengthKm * 1000.0,
                        timeSec = m.num("time") ?: 0.0,
                        beginShapeIndex = (m.int("begin_shape_index") ?: 0) + offset,
                        endShapeIndex = (m.int("end_shape_index") ?: 0) + offset,
                        roundaboutExit = m.int("roundabout_exit_count")
                    )
                )
            }
            val sum = leg["summary"].asObj()
            totalLen += (sum?.num("length") ?: 0.0) * if (miles) 1.609344 else 1.0
            totalTime += sum?.num("time") ?: 0.0
        }
        require(shape.size >= 2) { "Route has no geometry" }
        return Route(shape, maneuvers, totalLen * 1000.0, totalTime, destinationName)
    }

    fun parseEdges(traceJson: String): List<EdgeLaneData> {
        val root = MiniJson.parse(traceJson).asObj() ?: return emptyList()
        return root["edges"].asList().mapNotNull { e ->
            val edge = e.asObj() ?: return@mapNotNull null
            EdgeLaneData(
                beginShapeIndex = edge.int("begin_shape_index") ?: return@mapNotNull null,
                endShapeIndex = edge.int("end_shape_index") ?: return@mapNotNull null,
                laneCount = edge.int("lane_count"),
                turnLanes = edge["turn_lanes"].asList().mapNotNull { t ->
                    val tl = t.asObj() ?: return@mapNotNull null
                    TurnLane(tl.int("directions_mask") ?: 0, tl.bool("valid") ?: false, tl.bool("active") ?: false)
                },
                speedLimitKmh = edge.int("speed_limit")
            )
        }
    }

    /**
     * Attaches lane data to each maneuver: the lanes of the edge that ends where the maneuver
     * begins are the lanes the driver must be in to execute it.
     */
    fun attachLanes(route: Route, edges: List<EdgeLaneData>): Route {
        if (edges.isEmpty()) return route
        val updated = route.maneuvers.map { m ->
            val approach = edges.lastOrNull { it.endShapeIndex == m.beginShapeIndex && it.turnLanes.isNotEmpty() }
            if (approach == null) m else m.copy(lanes = approach.turnLanes.map { it.toLaneInfo() })
        }
        return route.copy(maneuvers = updated)
    }

    /** Speed limit of the edge covering [shapeIndex], if known. */
    fun speedLimitAt(edges: List<EdgeLaneData>, shapeIndex: Int): Int? =
        edges.firstOrNull { shapeIndex >= it.beginShapeIndex && shapeIndex < it.endShapeIndex }?.speedLimitKmh

    // Valhalla lane direction bitmask (baldr/turnlanes: kThrough=2 ... kMergeToRight=1024).
    private const val THROUGH = 2
    private const val SHARP_LEFT = 4
    private const val LEFT = 8
    private const val SLIGHT_LEFT = 16
    private const val SLIGHT_RIGHT = 32
    private const val RIGHT = 64
    private const val SHARP_RIGHT = 128
    private const val REVERSE = 256

    fun laneDirections(mask: Int): List<ManeuverType> {
        val out = ArrayList<ManeuverType>()
        if (mask and REVERSE != 0) out.add(ManeuverType.U_TURN)
        if (mask and SHARP_LEFT != 0) out.add(ManeuverType.SHARP_LEFT)
        if (mask and LEFT != 0) out.add(ManeuverType.TURN_LEFT)
        if (mask and SLIGHT_LEFT != 0) out.add(ManeuverType.SLIGHT_LEFT)
        if (mask and THROUGH != 0) out.add(ManeuverType.STRAIGHT)
        if (mask and SLIGHT_RIGHT != 0) out.add(ManeuverType.SLIGHT_RIGHT)
        if (mask and RIGHT != 0) out.add(ManeuverType.TURN_RIGHT)
        if (mask and SHARP_RIGHT != 0) out.add(ManeuverType.SHARP_RIGHT)
        if (out.isEmpty()) out.add(ManeuverType.STRAIGHT)
        return out
    }

    private fun TurnLane.toLaneInfo() = LaneInfo(laneDirections(directionsMask), recommended = active || valid)

    fun mapManeuver(t: Int): ManeuverType = when (t) {
        4, 5, 6 -> ManeuverType.DESTINATION
        9 -> ManeuverType.SLIGHT_RIGHT
        10, 2, 18, 23 -> ManeuverType.TURN_RIGHT
        11 -> ManeuverType.SHARP_RIGHT
        12, 13 -> ManeuverType.U_TURN
        14 -> ManeuverType.SHARP_LEFT
        15, 3, 19, 24 -> ManeuverType.TURN_LEFT
        16 -> ManeuverType.SLIGHT_LEFT
        20 -> ManeuverType.EXIT_RIGHT
        21 -> ManeuverType.EXIT_LEFT
        25, 37, 38 -> ManeuverType.MERGE
        26, 27 -> ManeuverType.ROUNDABOUT
        else -> ManeuverType.STRAIGHT
    }
}
