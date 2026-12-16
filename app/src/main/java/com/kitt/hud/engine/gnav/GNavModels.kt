package com.kitt.hud.engine.gnav

import com.kitt.hud.data.model.ManeuverType
import com.kitt.hud.data.model.NavProvider
import com.kitt.hud.data.model.NavState
import com.kitt.hud.data.model.RouteLaneItem
import com.kitt.hud.engine.route.LatLng
import com.kitt.hud.engine.route.NavStateMapper

/** One lane of a Google guidance step, expressed with plain strings so this file needs no SDK. */
data class GNavLane(val directionNames: List<String>, val recommended: Boolean)

/**
 * A plain-Kotlin copy of what Google's Navigation SDK reports about the trip in progress
 * (taken from its turn-by-turn NavInfo feed, about once a second). Every number shown on the HUD comes
 * straight from here, so the HUD cannot disagree with Google's own guidance.
 */
data class GNavSnapshot(
    /** ENROUTE, REROUTING, STOPPED (or ARRIVED). */
    val state: String,
    val remainingSec: Double?,
    val remainingM: Double?,
    val stepDistanceM: Double?,
    val roadName: String,
    val maneuverName: String,
    val instruction: String = "",
    val lanes: List<GNavLane> = emptyList(),
    val followingManeuverName: String? = null,
    /** True when Google says the route polyline changed (reroute / traffic reroute). */
    val routeChanged: Boolean = false
)

object GoogleNavMapper {

    /** Maps Google's Maneuver enum constant names (and lane shape names) to the HUD's maneuver types. */
    fun maneuver(name: String?): ManeuverType {
        val n = (name ?: "").uppercase()
        return when {
            n.isEmpty() -> ManeuverType.STRAIGHT
            n.startsWith("DESTINATION") -> ManeuverType.DESTINATION
            n.contains("ROUNDABOUT") -> ManeuverType.ROUNDABOUT
            n.startsWith("OFF_RAMP") && n.contains("LEFT") -> ManeuverType.EXIT_LEFT
            n.startsWith("OFF_RAMP") -> ManeuverType.EXIT_RIGHT
            n.startsWith("ON_RAMP") -> ManeuverType.MERGE
            n.contains("U_TURN") -> ManeuverType.U_TURN
            n.contains("SHARP_LEFT") -> ManeuverType.SHARP_LEFT
            n.contains("SHARP_RIGHT") -> ManeuverType.SHARP_RIGHT
            n.contains("SLIGHT_LEFT") -> ManeuverType.SLIGHT_LEFT
            n.contains("SLIGHT_RIGHT") -> ManeuverType.SLIGHT_RIGHT
            n.contains("NORMAL_LEFT") -> ManeuverType.TURN_LEFT
            n.contains("NORMAL_RIGHT") -> ManeuverType.TURN_RIGHT
            n.startsWith("FORK") && n.contains("LEFT") -> ManeuverType.FORK_LEFT
            n.startsWith("FORK") && n.contains("RIGHT") -> ManeuverType.FORK_RIGHT
            n.startsWith("MERGE") || n.startsWith("ON_RAMP") -> ManeuverType.MERGE
            n.contains("KEEP_LEFT") -> ManeuverType.SLIGHT_LEFT
            n.contains("KEEP_RIGHT") -> ManeuverType.SLIGHT_RIGHT
            n.contains("TURN_LEFT") || n == "LEFT" -> ManeuverType.TURN_LEFT
            n.contains("TURN_RIGHT") || n == "RIGHT" -> ManeuverType.TURN_RIGHT
            else -> ManeuverType.STRAIGHT
        }
    }

    fun toNavState(
        s: GNavSnapshot,
        destinationName: String,
        destination: LatLng?,
        metric: Boolean,
        nowMs: Long
    ): NavState {
        if (s.state.equals("STOPPED", true)) return NavState()
        val turn = if (s.state.equals("ARRIVED", true)) ManeuverType.DESTINATION else maneuver(s.maneuverName)
        val lanes = s.lanes.map { l ->
            val dirs = l.directionNames.map { maneuver(it) }
            RouteLaneItem(dirs, l.recommended, dirs.firstOrNull()?.name ?: "")
        }
        val rem = s.remainingSec
        return NavState(
            isActive = true,
            destinationName = destinationName,
            destinationLat = destination?.lat ?: 0.0,
            destinationLng = destination?.lng ?: 0.0,
            maneuver = turn,
            followingManeuver = s.followingManeuverName?.let { maneuver(it) },
            currentStreet = s.roadName,
            nextInstruction = s.instruction,
            etaText = rem?.let { NavStateMapper.etaText(nowMs, it) } ?: "",
            remainingTimeText = rem?.let { NavStateMapper.durationText(it) } ?: "",
            remainingDistanceText = s.remainingM?.let { NavStateMapper.distanceText(it, metric) } ?: "",
            nextTurnDistanceText = s.stepDistanceM?.let { NavStateMapper.distanceText(it, metric) } ?: "",
            isDistanceExperimental = false,
            provider = NavProvider.GOOGLE_MAPS,
            sourceLabel = if (s.state.equals("REROUTING", true)) "GOOGLE · REROUTING" else "GOOGLE NAVIGATION",
            laneGuidance = lanes.map { it.label },
            routeLaneRecommendations = lanes,
            lastUpdatedMs = nowMs
        )
    }
}
