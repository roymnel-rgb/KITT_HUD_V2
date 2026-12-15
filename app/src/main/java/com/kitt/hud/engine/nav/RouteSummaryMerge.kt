package com.kitt.hud.engine.nav

import com.kitt.hud.data.model.NavigationReading

internal fun mergeRouteSummary(primary: NavigationReading, candidates: List<NavigationReading>): NavigationReading {
    fun valid(value: String) = value.isNotBlank() && value !in listOf("--", "---", "--:--")
    val compatible = candidates.filter {
        it.provider == primary.provider &&
            (!valid(primary.etaText) || !valid(it.etaText) || primary.etaText.equals(it.etaText, ignoreCase = true))
    }
    fun fill(value: String, field: (NavigationReading) -> String): String =
        if (valid(value)) value else compatible.map(field).firstOrNull { valid(it) } ?: value
    val distanceSource = (listOf(primary) + compatible).filter { valid(it.remainingDistanceText) }
        .minByOrNull { if (it.isDistanceExperimental) 1 else 0 }
    return primary.copy(
        etaText = fill(primary.etaText) { it.etaText },
        remainingTimeText = fill(primary.remainingTimeText) { it.remainingTimeText },
        remainingDistanceText = distanceSource?.remainingDistanceText ?: primary.remainingDistanceText,
        isDistanceExperimental = distanceSource?.isDistanceExperimental ?: primary.isDistanceExperimental
    )
}
