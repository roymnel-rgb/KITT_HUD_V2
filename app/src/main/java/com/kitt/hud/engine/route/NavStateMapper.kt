package com.kitt.hud.engine.route

import com.kitt.hud.data.model.ManeuverType
import com.kitt.hud.data.model.NavProvider
import com.kitt.hud.data.model.NavState
import com.kitt.hud.data.model.RouteLaneItem
import java.util.Calendar
import java.util.Locale

/** Converts route progress into the [NavState] the existing HUD screens already render. */
object NavStateMapper {

    fun toNavState(route: Route, progress: RouteProgress, metric: Boolean, nowMs: Long): NavState {
        val m = route.maneuvers.getOrNull(progress.maneuverIndex)
        // The displayed maneuver is the one at the END of the current stretch, i.e. the next turn.
        val next = route.maneuvers.getOrNull(progress.maneuverIndex + 1)
        val turn = next ?: m
        val turnType = if (progress.arrived) ManeuverType.DESTINATION else (turn?.type ?: ManeuverType.STRAIGHT)
        val following = route.maneuvers.getOrNull(progress.maneuverIndex + 2)?.type
        val lanes = (turn?.lanes ?: emptyList()).map { l ->
            RouteLaneItem(l.directions, l.recommended, l.directions.firstOrNull()?.name ?: "")
        }
        return NavState(
            isActive = true,
            destinationName = route.destinationName,
            destinationLat = route.shape.last().lat,
            destinationLng = route.shape.last().lng,
            maneuver = turnType,
            followingManeuver = following,
            followingInstruction = route.maneuvers.getOrNull(progress.maneuverIndex + 2)?.instruction ?: "",
            currentStreet = m?.streetName ?: "",
            nextInstruction = turn?.instruction ?: "",
            etaText = etaText(nowMs, progress.remainingSec),
            remainingTimeText = durationText(progress.remainingSec),
            remainingDistanceText = distanceText(progress.remainingM, metric),
            nextTurnDistanceText = distanceText(progress.distanceToManeuverM, metric),
            isDistanceExperimental = false,
            provider = NavProvider.GOOGLE_MAPS,
            sourceLabel = "OFFLINE VALHALLA",
            laneGuidance = lanes.map { it.label },
            routeLaneRecommendations = lanes,
            lastUpdatedMs = nowMs
        )
    }

    fun distanceText(meters: Double, metric: Boolean): String {
        return if (metric) {
            if (meters < 950) "${roundTo(meters, if (meters < 100) 10 else 50)} M"
            else String.format(Locale.US, "%.1f KM", meters / 1000.0)
        } else {
            val feet = meters * 3.28084
            if (feet < 1000) "${roundTo(feet, if (feet < 200) 10 else 50)} FT"
            else String.format(Locale.US, "%.1f MI", meters / 1609.344)
        }
    }

    fun durationText(sec: Double): String {
        val min = Math.round(sec / 60.0).toInt()
        return if (min < 60) "$min MIN" else "${min / 60} H ${min % 60} MIN"
    }

    fun etaText(nowMs: Long, remainingSec: Double): String {
        val cal = Calendar.getInstance().apply { timeInMillis = nowMs + (remainingSec * 1000).toLong() }
        return String.format(Locale.US, "%02d:%02d", cal.get(Calendar.HOUR_OF_DAY), cal.get(Calendar.MINUTE))
    }

    private fun roundTo(v: Double, step: Int): Int = (Math.round(v / step) * step).toInt().coerceAtLeast(0)
}
