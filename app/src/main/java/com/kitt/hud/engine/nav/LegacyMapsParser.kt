package com.kitt.hud.engine.nav

internal data class LegacyNavigationReading(val eta: String = "--:--", val time: String = "--", val distance: String = "--", val instruction: String = "", val active: Boolean = false, val laneHint: String = "", val estimatedDistanceMetres: Int? = null, val nextTurnDistance: String = "--")

internal fun parseLegacyNavigation(title: String, text: List<String>, navigationCategory: Boolean): LegacyNavigationReading? {
    val duration = Regex("""(?i)\b(?:\d+\s*(?:hours?|hrs?|h)\b(?:\s*\d+\s*(?:minutes?|mins?|m)\b)?|\d+\s*(?:minutes?|mins?)\b)""")
    val distance = Regex("""(?i)\b\d+(?:[.,]\d+)?\s*(?:miles?|mi|kilometers?|km|feet|ft|meters?|metres?|m)\b""")
    val eta = Regex("""(?i)\b(?:[01]?\d|2[0-3]):[0-5]\d(?:\s*[ap]\.?m\.?)?""")
    val fields = (text + title).map { it.replace('\u00a0', ' ').replace('\u202f', ' ') }.distinct()
    val blob = fields.joinToString("\n")
    val arrival = Regex("""(?i)(?:arriv(?:e|al|es)(?:\s+(?:at|by))?|eta)\s*[: ]\s*(${eta.pattern.removePrefix("(?i)")})""").find(blob)?.groupValues?.get(1) ?: eta.find(blob)?.value
    val time = duration.find(blob)?.value ?: Regex("""(?i)\b(\d+\s*m)\s*[·•,|()–—-]+\s*\d+(?:[.,]\d+)?\s*(?:mi|miles?|km|kilometers?)\b""").find(blob)?.groupValues?.get(1) ?: Regex("""(?i)\b(?:remaining\s+time|time\s+left|duration)\s*[:=]\s*(\d+\s*m)\b""").find(blob)?.groupValues?.get(1)
    val d = distance.pattern.removePrefix("(?i)")
    val explicit = Regex("""(?i)(?:remaining(?:\s*distance)?|distance\s*left|to destination)\s*[: ]\s*($d)|($d)\s*(?:remaining|left|to destination)""").find(blob)?.groupValues?.drop(1)?.firstOrNull { it.isNotBlank() }
    val paired = Regex("""(?i)${duration.pattern.removePrefix("(?i)")}\s*[(·•,]\s*($d)""").find(blob)?.groupValues?.get(1)
    val summary = fields.firstOrNull { duration.containsMatchIn(it) && !Regex("""(?i)\b(turn|exit|keep|merge)\b""").containsMatchIn(it) }
    val routeUnits = Regex("""(?i)\b\d+(?:[.,]\d+)?\s*(?:miles?|mi|kilometers?|km)\b""")
    val reversePair = Regex("""(?i)(${routeUnits.pattern.removePrefix("(?i)")})\s*[·•,|()–—-]+\s*${duration.pattern.removePrefix("(?i)")}""").find(blob)?.groupValues?.get(1)
    val arrivalSummary = fields.filter { eta.containsMatchIn(it) && !Regex("""(?i)\b(turn|exit|keep|merge|head|continue|in)\b""").containsMatchIn(it) }
        .flatMap { routeUnits.findAll(it).map { m -> m.value }.toList() }.distinct().singleOrNull()
    val compactPair = Regex("""(?i)\b\d+\s*m\s*[·•,|()–—-]+\s*(\d+(?:[.,]\d+)?\s*(?:mi|miles?|km|kilometers?))\b""").find(blob)?.groupValues?.get(1)
    val routeDistance = explicit ?: paired ?: compactPair ?: reversePair ?: summary?.let { distance.findAll(it).map { m -> m.value }.distinct().toList().singleOrNull() } ?: arrivalSummary
    if (!navigationCategory && (arrival == null && (time == null || routeDistance == null))) return null
    val hint = fields.firstOrNull { Regex("""(?i)\b(?:use|stay in|keep to|take)\b.*\blanes?\b""").containsMatchIn(it) }.orEmpty()
    val maneuver = """(?:turn|keep|merge|take|exit|bear|make a u-turn|enter|at the roundabout)"""
    val nextDistance = Regex("""(?i)\bin\s+($d)\s*[,·:–—-]?\s*$maneuver\b""").find(blob)?.groupValues?.get(1)
        ?: Regex("""(?i)\b$maneuver\b[^\n]*?\bin\s+($d)""").find(blob)?.groupValues?.get(1)
        ?: Regex("""(?i)^\s*($d)\s*[,·:–—-]?\s*$maneuver\b""").find(title)?.groupValues?.get(1)
        ?: Regex("""(?i)(?:distance to next (?:turn|maneuver)|next (?:turn|maneuver) distance)\s*[:=]\s*($d)""").find(blob)?.groupValues?.get(1)
    return LegacyNavigationReading(arrival ?: "--:--", time ?: "--", routeDistance ?: "--", title, true, laneHint = hint, nextTurnDistance = nextDistance ?: "--")
}

