package com.kitt.hud.engine.nav

import android.content.Context
import com.kitt.hud.data.model.FinancialGuardianState
import com.kitt.hud.data.model.GpsState
import com.kitt.hud.data.model.ManeuverType
import com.kitt.hud.data.model.NavProvider
import com.kitt.hud.data.model.NavState
import com.kitt.hud.data.model.NavigationDiagnostics
import com.kitt.hud.data.model.NavigationReading
import com.kitt.hud.data.model.RouteLaneItem
import com.kitt.hud.data.model.SpeedUnit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Centralized AR Navigation state controller supporting:
 * - Live Google Maps & optional Waze notifications via [NavigationNotificationListenerService]
 * - Modular [NavigationProviderAdapter] deep-link destination handoff (Google Maps default, Waze optional)
 * - Direct on-device GPS distance/ETA/bearing calculation when destination coordinates are set
 * - Strict zero-fabrication policy: missing fields stay "---" / "--:--" / null / emptyList()
 */
class NavigationStateEngine {

    private val _navState = MutableStateFlow(NavState())
    val navState: StateFlow<NavState> = _navState.asStateFlow()

    private val _navDiagnostics = MutableStateFlow(NavigationDiagnostics())
    val navDiagnostics: StateFlow<NavigationDiagnostics> = _navDiagnostics.asStateFlow()

    @Volatile
    private var notificationAccessGranted: Boolean = false

    @Volatile
    private var listenerServiceConnected: Boolean = false

    @Volatile
    private var activeProviderPackage: String? = null

    @Volatile
    private var rawNotificationCount: Long = 0L

    @Volatile
    private var guardianState: FinancialGuardianState = NavigationFinancialGuardian.evaluate(
        storedYearMonth = "",
        storedMonthlyCount = 0,
        sdkRequestedEnabled = false,
        sdkApiKeyConfigured = false
    )

    fun updateFinancialGuardianState(state: FinancialGuardianState) {
        guardianState = state
        syncDiagnostics(_navState.value, lastError = _navDiagnostics.value.lastError)
    }

    fun onNotificationListenerStatusChanged(accessGranted: Boolean, connected: Boolean) {
        notificationAccessGranted = accessGranted
        listenerServiceConnected = connected
        syncDiagnostics(_navState.value, lastError = _navDiagnostics.value.lastError)
    }

    fun refreshNotificationAccessStatus(context: Context) {
        notificationAccessGranted = NavigationNotificationListenerService.isNotificationAccessEnabled(context)
        syncDiagnostics(_navState.value, lastError = _navDiagnostics.value.lastError)
    }

    fun onNotificationPayloadReceived(
        payload: NavNotificationPayload,
        adapter: NavigationProviderAdapter = NavigationProviderRegistry.forPackage(payload.packageName)
            ?: NavigationProviderRegistry.googleMaps
    ): Boolean {
        rawNotificationCount++
        val parsed = adapter.parseNotification(payload) ?: return false
        activeProviderPackage = payload.packageName
        applyNavigationReading(parsed)
        return true
    }

    fun onMergedNotificationReading(packageName: String, reading: NavigationReading) {
        rawNotificationCount++
        activeProviderPackage = packageName
        applyNavigationReading(reading)
    }

    fun onProviderNotificationRemoved(packageName: String) {
        if (activeProviderPackage.equals(packageName, ignoreCase = true)) {
            activeProviderPackage = null
            // Only clear if the active state originated from notification listener (preserve manual GPS route)
            val src = _navState.value.sourceLabel
            if (src == "GOOGLE MAPS" || src == "WAZE") {
                clearRoute()
            }
        }
    }

    fun setDestination(
        destinationName: String,
        streetName: String = destinationName,
        lat: Double? = null,
        lng: Double? = null,
        maneuver: ManeuverType = ManeuverType.STRAIGHT,
        laneGuidance: List<String> = emptyList(),
        provider: NavProvider = NavProvider.GOOGLE_MAPS
    ) {
        val cleanDest = destinationName.trim()
        val cleanStreet = streetName.trim().ifEmpty { cleanDest }
        val now = System.currentTimeMillis()
        val updated = NavState(
            isActive = true,
            destinationName = cleanDest,
            destinationLat = lat,
            destinationLng = lng,
            maneuver = maneuver,
            followingManeuver = null,
            followingInstruction = "",
            currentStreet = cleanStreet,
            nextInstruction = if (cleanDest.isNotEmpty()) "Proceed toward $cleanDest" else "",
            etaText = "--:--",
            remainingTimeText = "---",
            remainingDistanceText = "---",
            nextTurnDistanceText = "---",
            isDistanceExperimental = false,
            provider = provider,
            sourceLabel = if (lat != null && lng != null) "GPS ROUTE" else "${provider.label} HANDOFF",
            laneGuidance = laneGuidance,
            routeLaneRecommendations = emptyList(),
            lastUpdatedMs = now
        )
        _navState.value = updated
        syncDiagnostics(updated, lastError = null)
    }

    /**
     * Applies a centralized [NavigationReading] without fabricating any missing fields.
     */
    fun applyNavigationReading(reading: NavigationReading) {
        val current = _navState.value
        val updated = NavState(
            isActive = true,
            destinationName = reading.streetName.ifBlank {
                current.destinationName.ifBlank { reading.nextInstruction }
            },
            destinationLat = current.destinationLat,
            destinationLng = current.destinationLng,
            maneuver = reading.maneuver,
            followingManeuver = reading.followingManeuver,
            followingInstruction = reading.followingInstruction.trim(),
            currentStreet = reading.streetName.trim(),
            nextInstruction = reading.nextInstruction.trim(),
            etaText = reading.etaText.trim().ifEmpty { "--:--" },
            remainingTimeText = reading.remainingTimeText.trim().ifEmpty { "---" },
            remainingDistanceText = reading.remainingDistanceText.trim().ifEmpty { "---" },
            nextTurnDistanceText = reading.nextTurnDistanceText.trim().ifEmpty { "---" },
            isDistanceExperimental = reading.isDistanceExperimental,
            provider = reading.provider,
            sourceLabel = reading.sourceLabel.trim().ifEmpty { "GPS GUIDANCE" },
            laneGuidance = reading.laneGuidance.filter { it.isNotBlank() },
            routeLaneRecommendations = reading.routeLaneRecommendations,
            lastUpdatedMs = reading.timestampMs
        )
        _navState.value = updated
        syncDiagnostics(updated, lastError = null)
    }

    fun updateFromGps(gps: GpsState, unit: SpeedUnit) {
        val current = _navState.value
        if (!current.isActive) return
        // Do not overwrite live turn-by-turn notification guidance from Google Maps or Waze with raw GPS straight-line bearing
        if (current.sourceLabel == "GOOGLE MAPS" || current.sourceLabel == "WAZE") return
        val destLat = current.destinationLat ?: return
        val destLng = current.destinationLng ?: return
        val curLat = gps.latitude ?: return
        val curLng = gps.longitude ?: return

        val distanceMeters = haversineMeters(curLat, curLng, destLat, destLng)
        val bearingToDest = bearingDegrees(curLat, curLng, destLat, destLng)
        val maneuver = inferManeuverFromBearings(gps.bearingDeg, bearingToDest, distanceMeters)

        val distFormatted = if (unit == SpeedUnit.MPH) {
            val miles = distanceMeters / 1609.344
            if (miles < 0.2) "${(distanceMeters * 3.28084).toInt()} FT"
            else String.format(Locale.US, "%.1f MI", miles)
        } else {
            val km = distanceMeters / 1000.0
            if (km < 0.3) "${distanceMeters.toInt()} M"
            else String.format(Locale.US, "%.1f KM", km)
        }

        val effectiveSpeedMps = ((gps.speedKmh ?: 0.0) / 3.6).coerceAtLeast(13.4) // fallback 30 mph when stopped
        val remainingSec = (distanceMeters / effectiveSpeedMps).toLong().coerceAtLeast(0L)
        val mins = (remainingSec / 60L).toInt()
        val remTimeText = when {
            mins >= 60 -> "${mins / 60}h ${mins % 60}m"
            mins > 0 -> "$mins min"
            else -> "< 1 min"
        }

        val etaEpoch = System.currentTimeMillis() + remainingSec * 1000L
        val etaFmt = SimpleDateFormat("h:mm a", Locale.US).format(Date(etaEpoch))

        val updated = current.copy(
            maneuver = maneuver,
            etaText = etaFmt,
            remainingTimeText = remTimeText,
            remainingDistanceText = distFormatted,
            isDistanceExperimental = false,
            sourceLabel = "GPS ROUTE",
            lastUpdatedMs = System.currentTimeMillis()
        )
        _navState.value = updated
        syncDiagnostics(updated, lastError = null)
    }

    /**
     * Parses structured navigation guidance strings (maneuver, street, ETA, distance, next-turn distance, lanes).
     */
    fun applyStructuredGuidance(
        instruction: String,
        street: String,
        eta: String,
        remainingTime: String,
        remainingDistance: String,
        nextTurnDistance: String = "",
        isDistanceExperimental: Boolean = false,
        lanes: List<String> = emptyList(),
        routeLaneRecommendations: List<RouteLaneItem> = emptyList(),
        followingManeuver: ManeuverType? = null,
        followingInstruction: String = "",
        provider: NavProvider = NavProvider.GOOGLE_MAPS,
        sourceLabel: String = "STRUCTURED GUIDANCE"
    ) {
        applyNavigationReading(
            NavigationReading(
                streetName = street,
                nextInstruction = instruction,
                maneuver = parseManeuverKeyword(instruction),
                followingManeuver = followingManeuver,
                followingInstruction = followingInstruction,
                etaText = eta,
                remainingTimeText = remainingTime,
                remainingDistanceText = remainingDistance,
                nextTurnDistanceText = nextTurnDistance,
                isDistanceExperimental = isDistanceExperimental,
                laneGuidance = lanes,
                routeLaneRecommendations = routeLaneRecommendations,
                provider = provider,
                sourceLabel = sourceLabel,
                timestampMs = System.currentTimeMillis()
            )
        )
    }

    fun clearRoute() {
        activeProviderPackage = null
        val cleared = NavState()
        _navState.value = cleared
        syncDiagnostics(cleared, lastError = null)
    }

    fun launchNavigation(
        context: Context,
        destinationQuery: String,
        provider: NavProvider = NavProvider.GOOGLE_MAPS
    ): Boolean {
        if (destinationQuery.isBlank()) return false
        val adapter = NavigationProviderRegistry.forProvider(provider)
        return runCatching {
            context.startActivity(adapter.buildLaunchIntent(destinationQuery))
            true
        }.getOrElse {
            runCatching {
                context.startActivity(adapter.buildFallbackWebIntent(destinationQuery))
                true
            }.getOrElse { err ->
                syncDiagnostics(_navState.value, lastError = "${provider.label} handoff failed: ${err.message}")
                false
            }
        }
    }

    fun launchGoogleMapsNavigation(context: Context, destinationQuery: String): Boolean {
        return launchNavigation(context, destinationQuery, NavProvider.GOOGLE_MAPS)
    }

    private fun syncDiagnostics(state: NavState, lastError: String?) {
        val mode = when {
            listenerServiceConnected -> "LIVE NOTIFICATION LISTENER (${activeProviderPackage ?: "LISTENING"})"
            notificationAccessGranted -> "NOTIFICATION ACCESS GRANTED (BINDING)"
            else -> "DIRECT GPS + DEEP-LINK HANDOFF (ENABLE NOTIF ACCESS FOR TURN-BY-TURN)"
        }
        _navDiagnostics.value = NavigationDiagnostics(
            sourceMode = mode,
            notificationAccessGranted = notificationAccessGranted,
            listenerServiceConnected = listenerServiceConnected,
            activeProviderPackage = activeProviderPackage,
            rawNotificationCount = rawNotificationCount,
            routeActive = state.isActive,
            lastUpdateEpochMs = state.lastUpdatedMs,
            extractedStreet = state.currentStreet.ifBlank { "---" },
            extractedInstruction = state.nextInstruction.ifBlank { "---" },
            extractedEta = state.etaText,
            extractedRemainingTime = state.remainingTimeText,
            extractedRemainingDistance = state.remainingDistanceText,
            extractedNextTurnDistance = state.nextTurnDistanceText,
            guardianState = guardianState,
            lastError = lastError
        )
    }

    companion object {
        fun parseManeuverKeyword(text: String): ManeuverType =
            NavNotificationParsingUtils.parseManeuverKeyword(text)

        fun haversineMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
            val r = 6_371_000.0
            val dLat = Math.toRadians(lat2 - lat1)
            val dLon = Math.toRadians(lon2 - lon1)
            val a = sin(dLat / 2) * sin(dLat / 2) +
                cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) *
                sin(dLon / 2) * sin(dLon / 2)
            val c = 2 * atan2(sqrt(a), sqrt(1 - a))
            return r * c
        }

        fun bearingDegrees(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Float {
            val phi1 = Math.toRadians(lat1)
            val phi2 = Math.toRadians(lat2)
            val dLon = Math.toRadians(lon2 - lon1)
            val y = sin(dLon) * cos(phi2)
            val x = cos(phi1) * sin(phi2) - sin(phi1) * cos(phi2) * cos(dLon)
            val deg = Math.toDegrees(atan2(y, x)).toFloat()
            return ((deg % 360f) + 360f) % 360f
        }

        private fun inferManeuverFromBearings(currentBearing: Float?, targetBearing: Float, distMeters: Double): ManeuverType {
            if (distMeters < 60.0) return ManeuverType.DESTINATION
            if (currentBearing == null) return ManeuverType.STRAIGHT
            var diff = (targetBearing - currentBearing + 540f) % 360f - 180f
            if (diff < -180f) diff += 360f
            return when {
                diff in -20f..20f -> ManeuverType.STRAIGHT
                diff in 20f..55f -> ManeuverType.SLIGHT_RIGHT
                diff in 55f..125f -> ManeuverType.TURN_RIGHT
                diff > 125f -> ManeuverType.SHARP_RIGHT
                diff in -55f..-20f -> ManeuverType.SLIGHT_LEFT
                diff in -125f..-55f -> ManeuverType.TURN_LEFT
                else -> ManeuverType.SHARP_LEFT
            }
        }
    }
}
