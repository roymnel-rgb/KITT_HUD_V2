package com.kitt.hud.engine.nav

import android.content.Intent
import android.net.Uri
import com.kitt.hud.data.model.ManeuverType
import com.kitt.hud.data.model.NavProvider
import com.kitt.hud.data.model.NavigationReading
import com.kitt.hud.data.model.RouteLaneItem
import java.util.Locale

/**
 * Pure Kotlin representation of an Android navigation notification payload so both
 * live NotificationListenerService events and automated JVM unit tests execute identical parsing.
 */
data class NavNotificationPayload(
    val packageName: String,
    val title: String? = null,
    val text: String? = null,
    val subText: String? = null,
    val bigText: String? = null,
    val infoText: String? = null,
    val textLines: List<String> = emptyList(),
    val isOngoing: Boolean = true,
    val timestampMs: Long = System.currentTimeMillis(),
    val isNavigationCategory: Boolean = false
)

/**
 * Modular navigation-provider interface supporting Google Maps (default) and Waze (optional)
 * with zero paid SDKs or undocumented endpoints.
 */
interface NavigationProviderAdapter {
    val provider: NavProvider
    val packageName: String
    fun buildLaunchIntent(destinationQuery: String): Intent
    fun buildFallbackWebIntent(destinationQuery: String): Intent
    fun parseNotification(payload: NavNotificationPayload): NavigationReading?
}

object NavigationProviderRegistry {
    val googleMaps: NavigationProviderAdapter = GoogleMapsNavigationProvider
    val waze: NavigationProviderAdapter = WazeNavigationProvider

    val all: List<NavigationProviderAdapter> = listOf(googleMaps, waze)

    fun forProvider(provider: NavProvider): NavigationProviderAdapter = when (provider) {
        NavProvider.GOOGLE_MAPS -> googleMaps
        NavProvider.WAZE -> waze
    }

    fun forPackage(packageName: String): NavigationProviderAdapter? =
        all.firstOrNull { it.packageName.equals(packageName, ignoreCase = true) }
}

/**
 * Shared deterministic text extraction helpers for navigation notifications.
 * Strictly never invents missing fields: absent values remain empty or null.
 */
object NavNotificationParsingUtils {

    private val DISTANCE_REGEX = Regex(
        """\b(\d+(?:\.\d+)?)\s*(ft|feet|mi|miles|m|meters|km|yd|yds)\b""",
        RegexOption.IGNORE_CASE
    )
    private val REMAINING_TIME_REGEX = Regex(
        """\b(?:(\d+)\s*(?:hr|hrs|h)\s*)?(\d+)\s*(?:min|mins|m)\b""",
        RegexOption.IGNORE_CASE
    )
    private val HOURS_ONLY_REGEX = Regex(
        """\b(\d+)\s*(?:hr|hrs)\b""",
        RegexOption.IGNORE_CASE
    )
    private val ETA_REGEX = Regex(
        """(?:ETA\s*)?(\d{1,2}:\d{2}\s*(?:AM|PM)?)\s*(?:ETA)?""",
        RegexOption.IGNORE_CASE
    )
    private val LEADING_DISTANCE_REGEX = Regex(
        """^\s*\d+(?:\.\d+)?\s*(?:ft|feet|mi|miles|m|meters|km|yd|yds)\s*(?:[-–•·:]|\bin\b)?\s*""",
        RegexOption.IGNORE_CASE
    )
    private val THEN_CLAUSE_REGEX = Regex(
        """(?:then|after\s+that|followed\s+by)\s+(.+)""",
        RegexOption.IGNORE_CASE
    )

    fun parseManeuverKeyword(text: String): ManeuverType {
        val lower = text.lowercase(Locale.US)
        return when {
            lower.contains("u-turn") || lower.contains("uturn") || lower.contains("make a u") -> ManeuverType.U_TURN
            lower.contains("roundabout") || lower.contains("traffic circle") || lower.contains("rotary") -> ManeuverType.ROUNDABOUT
            lower.contains("exit left") || (lower.contains("exit") && lower.contains("left")) -> ManeuverType.EXIT_LEFT
            lower.contains("exit right") || lower.contains("take exit") || lower.contains("exit ") -> ManeuverType.EXIT_RIGHT
            lower.contains("fork left") || (lower.contains("fork") && lower.contains("left")) -> ManeuverType.FORK_LEFT
            lower.contains("fork right") || (lower.contains("fork") && lower.contains("right")) -> ManeuverType.FORK_RIGHT
            lower.contains("sharp left") -> ManeuverType.SHARP_LEFT
            lower.contains("sharp right") -> ManeuverType.SHARP_RIGHT
            lower.contains("slight left") || lower.contains("keep left") || lower.contains("bear left") -> ManeuverType.SLIGHT_LEFT
            lower.contains("slight right") || lower.contains("keep right") || lower.contains("bear right") -> ManeuverType.SLIGHT_RIGHT
            lower.contains("merge") -> ManeuverType.MERGE
            lower.contains("left") -> ManeuverType.TURN_LEFT
            lower.contains("right") -> ManeuverType.TURN_RIGHT
            lower.contains("arrive") || lower.contains("destination") -> ManeuverType.DESTINATION
            else -> ManeuverType.STRAIGHT
        }
    }

    fun hasExplicitManeuverKeyword(text: String): Boolean {
        val lower = text.lowercase(Locale.US)
        return listOf(
            "left", "right", "u-turn", "uturn", "roundabout", "rotary",
            "exit", "fork", "merge", "straight", "continue", "head ", "keep ", "bear ", "arrive", "destination"
        ).any { lower.contains(it) }
    }

    fun normalizeDistance(match: MatchResult): String {
        val num = match.groupValues[1]
        val rawUnit = match.groupValues[2].lowercase(Locale.US)
        val unit = when (rawUnit) {
            "ft", "feet" -> "FT"
            "mi", "miles" -> "MI"
            "m", "meters" -> "M"
            "km" -> "KM"
            "yd", "yds" -> "YD"
            else -> rawUnit.uppercase(Locale.US)
        }
        return "$num $unit"
    }

    fun extractFirstDistance(text: String): String {
        val match = DISTANCE_REGEX.find(text) ?: return ""
        return normalizeDistance(match)
    }

    fun extractRemainingTime(text: String): String {
        val hm = REMAINING_TIME_REGEX.find(text)
        if (hm != null) {
            val hrs = hm.groupValues[1]
            val mins = hm.groupValues[2]
            return if (hrs.isNotBlank()) "$hrs hr $mins min" else "$mins min"
        }
        val hOnly = HOURS_ONLY_REGEX.find(text)
        if (hOnly != null) {
            return "${hOnly.groupValues[1]} hr"
        }
        return ""
    }

    fun extractEta(text: String): String {
        val match = ETA_REGEX.find(text) ?: return ""
        return match.groupValues[1].trim().uppercase(Locale.US)
    }

    fun stripLeadingDistance(text: String): String {
        return text.replace(LEADING_DISTANCE_REGEX, "").trim()
    }

    /**
     * Extracts a genuine secondary/following maneuver ONLY if explicitly stated
     * (e.g., "then turn left onto Maple St" or a dedicated secondary line).
     */
    fun extractFollowingManeuver(
        primaryText: String,
        secondaryLines: List<String>
    ): Pair<ManeuverType?, String> {
        val inlineThen = THEN_CLAUSE_REGEX.find(primaryText)
        if (inlineThen != null) {
            val clause = inlineThen.groupValues[1].trim()
            if (clause.isNotBlank() && hasExplicitManeuverKeyword(clause)) {
                return parseManeuverKeyword(clause) to clause
            }
        }
        for (line in secondaryLines) {
            val trimmed = line.trim()
            val lower = trimmed.lowercase(Locale.US)
            if (lower.startsWith("then ") || lower.startsWith("next:") || lower.startsWith("next ")) {
                val cleaned = trimmed.replace(Regex("^(?:then|next:?)\\s+", RegexOption.IGNORE_CASE), "").trim()
                if (cleaned.isNotBlank() && hasExplicitManeuverKeyword(cleaned)) {
                    return parseManeuverKeyword(cleaned) to cleaned
                }
            }
        }
        return null to ""
    }

    /**
     * Extracts route-specific lane recommendations ONLY when genuine lane symbols or
     * explicit lane guidance text appear in the navigation notification.
     * Never infers route lanes from camera data or turn direction alone.
     */
    fun extractRouteLaneGuidance(allText: String): Pair<List<String>, List<RouteLaneItem>> {
        val arrows = mutableListOf<String>()
        val items = mutableListOf<RouteLaneItem>()

        // 1. Direct unicode lane arrows if present in notification
        val arrowSymbols = mapOf(
            '↰' to ManeuverType.TURN_LEFT,
            '↱' to ManeuverType.TURN_RIGHT,
            '↖' to ManeuverType.SLIGHT_LEFT,
            '↗' to ManeuverType.SLIGHT_RIGHT,
            '↑' to ManeuverType.STRAIGHT,
            '←' to ManeuverType.TURN_LEFT,
            '→' to ManeuverType.TURN_RIGHT,
            '↶' to ManeuverType.U_TURN
        )
        val foundArrows = allText.filter { it in arrowSymbols.keys }
        if (foundArrows.isNotEmpty()) {
            foundArrows.forEach { ch ->
                val type = arrowSymbols[ch] ?: ManeuverType.STRAIGHT
                arrows.add(ch.toString())
                items.add(
                    RouteLaneItem(
                        directions = listOf(type),
                        isRecommended = true,
                        label = ch.toString()
                    )
                )
            }
            return arrows to items
        }

        // 2. Explicit textual lane guidance from Maps (e.g. "Use the right 2 lanes to turn right" or "Use right 2 lanes")
        val lower = allText.lowercase(Locale.US)
        val hasExplicitLanePhrase = (Regex("""\buse\s+(?:the\s+)?(?:left|right|middle|center)\b""").containsMatchIn(lower) && lower.contains("lane")) ||
            (lower.contains("use the ") && lower.contains("lane")) ||
            lower.contains("keep in left lane") ||
            lower.contains("keep in right lane")

        if (!hasExplicitLanePhrase) {
            return emptyList<String>() to emptyList()
        }

        val twoLanes = lower.contains("2 lanes") || lower.contains("two lanes")
        return when {
            lower.contains("left") -> {
                val built = if (twoLanes) {
                    listOf(
                        RouteLaneItem(listOf(ManeuverType.TURN_LEFT), true, "↰"),
                        RouteLaneItem(listOf(ManeuverType.TURN_LEFT), true, "↰"),
                        RouteLaneItem(listOf(ManeuverType.STRAIGHT), false, "↑")
                    )
                } else {
                    listOf(
                        RouteLaneItem(listOf(ManeuverType.TURN_LEFT), true, "↰"),
                        RouteLaneItem(listOf(ManeuverType.STRAIGHT), false, "↑"),
                        RouteLaneItem(listOf(ManeuverType.STRAIGHT), false, "↑")
                    )
                }
                built.filter { it.isRecommended }.map { it.label } to built
            }
            lower.contains("right") -> {
                val built = if (twoLanes) {
                    listOf(
                        RouteLaneItem(listOf(ManeuverType.STRAIGHT), false, "↑"),
                        RouteLaneItem(listOf(ManeuverType.TURN_RIGHT), true, "↱"),
                        RouteLaneItem(listOf(ManeuverType.TURN_RIGHT), true, "↱")
                    )
                } else {
                    listOf(
                        RouteLaneItem(listOf(ManeuverType.STRAIGHT), false, "↑"),
                        RouteLaneItem(listOf(ManeuverType.STRAIGHT), false, "↑"),
                        RouteLaneItem(listOf(ManeuverType.TURN_RIGHT), true, "↱")
                    )
                }
                built.filter { it.isRecommended }.map { it.label } to built
            }
            lower.contains("middle") || lower.contains("center") -> {
                val built = listOf(
                    RouteLaneItem(listOf(ManeuverType.STRAIGHT), false, "↑"),
                    RouteLaneItem(listOf(ManeuverType.STRAIGHT), true, "↑"),
                    RouteLaneItem(listOf(ManeuverType.STRAIGHT), false, "↑")
                )
                listOf("↑") to built
            }
            else -> emptyList<String>() to emptyList()
        }
    }
}

/**
 * Default Navigation Provider: Google Maps (`com.google.android.apps.maps`).
 * Reuses proven notification parsing patterns for Android 12–16 Google Maps ongoing navigation cards.
 */
object GoogleMapsNavigationProvider : NavigationProviderAdapter {
    const val PACKAGE_NAME: String = "com.google.android.apps.maps"
    override val provider: NavProvider = NavProvider.GOOGLE_MAPS
    override val packageName: String = PACKAGE_NAME

    private val NON_NAV_PREFIXES = listOf(
        "rate ", "your review", "traffic nearby", "download offline",
        "location sharing", "timeline", "explore", "questions about", "photos you"
    )

    override fun buildLaunchIntent(destinationQuery: String): Intent {
        val encoded = Uri.encode(destinationQuery.trim())
        return Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=$encoded")).apply {
            setPackage(packageName)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    override fun buildFallbackWebIntent(destinationQuery: String): Intent {
        val encoded = Uri.encode(destinationQuery.trim())
        return Intent(
            Intent.ACTION_VIEW,
            Uri.parse("https://www.google.com/maps/dir/?api=1&destination=$encoded")
        ).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    override fun parseNotification(payload: NavNotificationPayload): NavigationReading? {
        if (!payload.packageName.equals(packageName, ignoreCase = true)) return null

        val title = payload.title?.trim().orEmpty()
        val text = payload.text?.trim().orEmpty()
        val subText = payload.subText?.trim().orEmpty()
        val bigText = payload.bigText?.trim().orEmpty()
        val infoText = payload.infoText?.trim().orEmpty()

        val combinedForFilter = (listOf(title, text, subText, bigText, infoText) + payload.textLines).joinToString(" ").lowercase(Locale.US)
        if (combinedForFilter.isBlank()) return null
        if (NON_NAV_PREFIXES.any { combinedForFilter.contains(it) }) return null

        // Typical Google Maps notification shapes:
        // Shape A: title = "500 ft · Turn right onto Bankhead Hwy" or "500 ft", text = "Bankhead Hwy" or "Turn right onto Bankhead Hwy", subText = "12 min · 8.4 mi · 4:35 PM ETA"
        // Shape B: title = "Bankhead Hwy", text = "500 ft • Turn right", subText = "12 min • 8.4 mi • ETA 4:35 PM"
        // Shape C: bigText contains multi-line "Turn right onto Bankhead Hwy\nThen turn left onto Maple St"
        val summaryCandidates = listOf(subText, infoText, text).filter {
            it.contains("min", ignoreCase = true) ||
                it.contains("hr", ignoreCase = true) ||
                it.contains("eta", ignoreCase = true) ||
                it.contains("·") || it.contains("•")
        }
        val summaryText = summaryCandidates.firstOrNull {
            NavNotificationParsingUtils.extractRemainingTime(it).isNotBlank() ||
                NavNotificationParsingUtils.extractEta(it).isNotBlank()
        }.orEmpty()

        val legacy = parseLegacyNavigation(title, listOf(text, subText, bigText, infoText) + payload.textLines, payload.isNavigationCategory || (payload.isOngoing && NavNotificationParsingUtils.hasExplicitManeuverKeyword(title)))
        val remainingTime = legacy?.time?.takeUnless { it == "--" }?.let { NavNotificationParsingUtils.extractRemainingTime(it).ifBlank { it } } ?: NavNotificationParsingUtils.extractRemainingTime(summaryText)
        val eta = legacy?.eta?.takeUnless { it == "--:--" } ?: NavNotificationParsingUtils.extractEta(summaryText)
        val remainingDistance = legacy?.distance?.takeUnless { it == "--" }?.let { NavNotificationParsingUtils.extractFirstDistance(it) }?.takeIf { it.isNotBlank() } ?: if (summaryText.isNotBlank()) {
            NavNotificationParsingUtils.extractFirstDistance(summaryText)
        } else ""

        // Primary turn instruction & next-turn distance (strictly distinct from summaryText!)
        val turnSource = when {
            title.isNotBlank() && title != summaryText -> title
            text.isNotBlank() && text != summaryText -> text
            else -> bigText.lineSequence().firstOrNull()?.trim().orEmpty()
        }
        val secondaryTurnSource = when {
            text.isNotBlank() && text != summaryText && text != turnSource -> text
            bigText.isNotBlank() && bigText != turnSource -> bigText.lineSequence().firstOrNull()?.trim().orEmpty()
            else -> ""
        }

        // Reject notifications that have neither a maneuver/distance nor summary ETA/time
        val hasNavSignal = NavNotificationParsingUtils.extractFirstDistance(turnSource).isNotBlank() ||
            NavNotificationParsingUtils.extractFirstDistance(secondaryTurnSource).isNotBlank() ||
            NavNotificationParsingUtils.hasExplicitManeuverKeyword("$turnSource $secondaryTurnSource") ||
            remainingTime.isNotBlank() ||
            eta.isNotBlank()
        if (!hasNavSignal && legacy == null) return null

        val nextTurnDistance = legacy?.nextTurnDistance?.takeUnless { it == "--" }?.let { NavNotificationParsingUtils.extractFirstDistance(it) }?.takeIf { it.isNotBlank() } ?: NavNotificationParsingUtils.extractFirstDistance(turnSource).ifBlank {
            NavNotificationParsingUtils.extractFirstDistance(secondaryTurnSource)
        }

        val cleanPrimary = NavNotificationParsingUtils.stripLeadingDistance(turnSource)
        val cleanSecondary = NavNotificationParsingUtils.stripLeadingDistance(secondaryTurnSource)

        val instructionLine = when {
            cleanPrimary.isNotBlank() && NavNotificationParsingUtils.hasExplicitManeuverKeyword(cleanPrimary) -> cleanPrimary
            cleanSecondary.isNotBlank() && NavNotificationParsingUtils.hasExplicitManeuverKeyword(cleanSecondary) -> cleanSecondary
            cleanPrimary.isNotBlank() -> cleanPrimary
            else -> cleanSecondary
        }

        val streetName = extractRoadName(instructionLine, cleanPrimary, cleanSecondary)
        val maneuver = when {
            NavNotificationParsingUtils.hasExplicitManeuverKeyword(instructionLine) ->
                NavNotificationParsingUtils.parseManeuverKeyword(instructionLine)
            NavNotificationParsingUtils.hasExplicitManeuverKeyword(cleanPrimary) ->
                NavNotificationParsingUtils.parseManeuverKeyword(cleanPrimary)
            else -> NavNotificationParsingUtils.parseManeuverKeyword(cleanSecondary)
        }

        val extraLines = buildList {
            if (secondaryTurnSource.isNotBlank() && secondaryTurnSource != instructionLine) {
                add(secondaryTurnSource)
            }
            if (bigText.isNotBlank()) {
                bigText.lineSequence().drop(1).map { it.trim() }.filter { it.isNotBlank() }.forEach(::add)
            }
            payload.textLines.map { it.trim() }.filter { it.isNotBlank() }.forEach(::add)
        }
        val (followingManeuver, followingInstruction) = NavNotificationParsingUtils.extractFollowingManeuver(
            primaryText = "$instructionLine $bigText",
            secondaryLines = extraLines
        )

        val allTextForLanes = (listOf(title, text, bigText, subText) + payload.textLines).joinToString(" ")
        val (laneArrows, laneItems) = NavNotificationParsingUtils.extractRouteLaneGuidance(allTextForLanes)

        return NavigationReading(
            streetName = streetName,
            nextInstruction = instructionLine,
            maneuver = maneuver,
            followingManeuver = followingManeuver,
            followingInstruction = followingInstruction,
            etaText = eta,
            remainingTimeText = remainingTime,
            remainingDistanceText = remainingDistance,
            nextTurnDistanceText = nextTurnDistance,
            isDistanceExperimental = false,
            laneGuidance = laneArrows,
            routeLaneRecommendations = laneItems,
            provider = NavProvider.GOOGLE_MAPS,
            sourceLabel = "GOOGLE MAPS",
            timestampMs = payload.timestampMs
        )
    }

    private fun extractRoadName(instruction: String, cleanPrimary: String, cleanSecondary: String): String {
        val ontoRegex = Regex("""(?:onto|toward|on)\s+(.+?)(?:\s+then\b|$)""", RegexOption.IGNORE_CASE)
        ontoRegex.find(instruction)?.groupValues?.getOrNull(1)?.trim()?.takeIf { it.isNotBlank() }?.let { return it }
        if (cleanSecondary.isNotBlank() && cleanSecondary != instruction && !NavNotificationParsingUtils.hasExplicitManeuverKeyword(cleanSecondary)) {
            return cleanSecondary
        }
        if (cleanPrimary.isNotBlank() && !NavNotificationParsingUtils.hasExplicitManeuverKeyword(cleanPrimary)) {
            return cleanPrimary
        }
        return instruction.substringBefore(" then ", instruction).trim()
    }
}

/**
 * Optional Navigation Provider: Waze (`com.waze`).
 * - Destination launch uses official Waze Deep Links (`https://waze.com/ul?q=...&navigate=yes`).
 * - Notification parsing conservatively extracts ONLY fields genuinely exposed by Waze Android
 *   notifications (instruction/street, distance, remaining time, ETA) and never fabricates
 *   secondary maneuvers or lane guidance when Waze omits them.
 */
object WazeNavigationProvider : NavigationProviderAdapter {
    const val PACKAGE_NAME: String = "com.waze"
    override val provider: NavProvider = NavProvider.WAZE
    override val packageName: String = PACKAGE_NAME

    private val NON_NAV_KEYWORDS = listOf(
        "drive to work", "time to leave", "carpool", "waze tip", "rate your", "report confirmed"
    )

    override fun buildLaunchIntent(destinationQuery: String): Intent {
        val encoded = Uri.encode(destinationQuery.trim())
        return Intent(Intent.ACTION_VIEW, Uri.parse("https://waze.com/ul?q=$encoded&navigate=yes")).apply {
            setPackage(packageName)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    override fun buildFallbackWebIntent(destinationQuery: String): Intent {
        val encoded = Uri.encode(destinationQuery.trim())
        return Intent(Intent.ACTION_VIEW, Uri.parse("https://waze.com/ul?q=$encoded&navigate=yes")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    override fun parseNotification(payload: NavNotificationPayload): NavigationReading? {
        if (!payload.packageName.equals(packageName, ignoreCase = true)) return null

        val title = payload.title?.trim().orEmpty()
        val text = payload.text?.trim().orEmpty()
        val subText = payload.subText?.trim().orEmpty()
        val bigText = payload.bigText?.trim().orEmpty()
        val combined = "$title $text $subText".lowercase(Locale.US)
        if (combined.isBlank()) return null
        if (NON_NAV_KEYWORDS.any { combined.contains(it) }) return null

        val summarySource = listOf(subText, text).firstOrNull {
            NavNotificationParsingUtils.extractRemainingTime(it).isNotBlank() ||
                NavNotificationParsingUtils.extractEta(it).isNotBlank()
        }.orEmpty()

        val remainingTime = NavNotificationParsingUtils.extractRemainingTime(summarySource)
        val eta = NavNotificationParsingUtils.extractEta(summarySource)
        val remainingDistance = if (summarySource.isNotBlank()) {
            NavNotificationParsingUtils.extractFirstDistance(summarySource)
        } else ""

        val primarySource = title.ifBlank { text }
        val nextTurnDistance = if (primarySource != summarySource) {
            NavNotificationParsingUtils.extractFirstDistance(primarySource)
        } else ""

        val hasSignal = NavNotificationParsingUtils.hasExplicitManeuverKeyword(primarySource) ||
            nextTurnDistance.isNotBlank() ||
            remainingTime.isNotBlank() ||
            eta.isNotBlank()
        if (!hasSignal) return null

        val cleanInstruction = NavNotificationParsingUtils.stripLeadingDistance(primarySource)
        val maneuver = NavNotificationParsingUtils.parseManeuverKeyword("$cleanInstruction $text")
        val ontoRegex = Regex("""(?:onto|on|toward)\s+(.+)$""", RegexOption.IGNORE_CASE)
        val street = ontoRegex.find(cleanInstruction)?.groupValues?.getOrNull(1)?.trim()
            ?.takeIf { it.isNotBlank() }
            ?: cleanInstruction

        // Waze notifications rarely expose following maneuvers or lane guidance; parse only if genuinely present
        val (followingManeuver, followingInstruction) = NavNotificationParsingUtils.extractFollowingManeuver(
            primaryText = "$cleanInstruction $bigText",
            secondaryLines = payload.textLines
        )
        val (laneArrows, laneItems) = NavNotificationParsingUtils.extractRouteLaneGuidance("$title $text $bigText")

        return NavigationReading(
            streetName = street,
            nextInstruction = cleanInstruction,
            maneuver = maneuver,
            followingManeuver = followingManeuver,
            followingInstruction = followingInstruction,
            etaText = eta,
            remainingTimeText = remainingTime,
            remainingDistanceText = remainingDistance,
            nextTurnDistanceText = nextTurnDistance,
            isDistanceExperimental = false,
            laneGuidance = laneArrows,
            routeLaneRecommendations = laneItems,
            provider = NavProvider.WAZE,
            sourceLabel = "WAZE",
            timestampMs = payload.timestampMs
        )
    }
}
