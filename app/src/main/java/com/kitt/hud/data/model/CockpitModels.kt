package com.kitt.hud.data.model

enum class CockpitDestination(val route: String, val label: String) {
    DRIVE("drive", "DRIVE"),
    NAVIGATION("navigation", "NAVIGATION"),
    LINK("link", "K.I.T.T. LINK"),
    ECONOMY("economy", "ECONOMY"),
    MEMORY("memory", "MEMORY"),
    WATCH("watch", "WATCH"),
    SETTINGS("settings", "SETTINGS")
}

enum class NavProvider(val id: String, val label: String) {
    GOOGLE_MAPS("google_maps", "GOOGLE MAPS"),
    WAZE("waze", "WAZE")
}

enum class NavigationBillingTier(val label: String) {
    FREE_FALLBACK_INTENT_AND_LISTENER("FREE NAV FALLBACK"),
    GOOGLE_NAV_SDK_FREE_TIER("NAV SDK (FREE TIER)")
}

data class FinancialGuardianState(
    val yearMonth: String = "",
    val monthlyDestinationsUsed: Int = 0,
    val monthlyHardLimit: Int = 998,
    val remainingQuota: Int = 998,
    val limitReached: Boolean = false,
    val sdkEnabledByUser: Boolean = false,
    val sdkKeyConfigured: Boolean = false,
    val activeTier: NavigationBillingTier = NavigationBillingTier.FREE_FALLBACK_INTENT_AND_LISTENER,
    val statusSummary: String = "Free Navigation Fallback active (0/998)"
)

enum class SpeedUnit(val label: String, val distanceLabel: String) {
    MPH("MPH", "MI"),
    KMH("KM/H", "KM")
}

enum class GaugeMode(val label: String) {
    DIGITAL("DIGITAL"),
    ANALOGUE("ANALOGUE")
}

enum class SpeedSource(val label: String) {
    OBD_II("OBD-II"),
    GPS("GPS FALLBACK"),
    NONE("NO SIGNAL")
}

enum class ObdConnectionState(val label: String) {
    DISCONNECTED("OFFLINE"),
    SCANNING("SCANNING"),
    CONNECTING("BT LINKING"),
    INITIALIZING("ELM INIT"),
    ECU_PROBING("ECU PROBE"),
    CONNECTED("OBD-II ONLINE"),
    RECONNECTING("RECONNECTING"),
    ERROR("LINK FAULT")
}

enum class VoltageSource(val label: String) {
    CONTROL_MODULE("CTRL V"),
    BATTERY("BATT V"),
    NONE("VOLT")
}

enum class BoostMode(val label: String, val unit: String) {
    TURBO_BOOST_PSI("BOOST", "PSI"),
    MANIFOLD_KPA("MAP", "kPa"),
    NONE("BOOST/MAP", "")
}

enum class TurquoiseDisplayMode(val label: String) {
    TRIP_DISTANCE("TRIP DIST"),
    ESTIMATED_RANGE("EST RANGE"),
    JOURNEY_DURATION("DURATION"),
    COMPASS_HEADING("COMPASS");

    fun next(): TurquoiseDisplayMode {
        val all = entries
        return all[(ordinal + 1) % all.size]
    }
}

/**
 * Six configurable OBD-II instrument slots beneath the rev counter.
 * Default 2-column x 3-row arrangement:
 * Row 0: COOLANT_TEMP | FUEL_LEVEL
 * Row 1: INTAKE_AIR_TEMP | CONTROL_VOLTAGE
 * Row 2: TURBO_BOOST | ENGINE_LOAD
 */
enum class ObdTelemetrySlot(val shortLabel: String, val pidCode: String) {
    COOLANT_TEMP("COOLANT", "0105"),
    FUEL_LEVEL("FUEL LEVEL", "012F"),
    INTAKE_AIR_TEMP("INTAKE AIR", "010F"),
    CONTROL_VOLTAGE("CTRL VOLT", "0142"),
    TURBO_BOOST("TURBO BOOST", "010B-0133"),
    ENGINE_LOAD("ENG LOAD", "0104"),
    THROTTLE_POS("THROTTLE", "0111"),
    MANIFOLD_PRESSURE("MAP ABS", "010B"),
    ENGINE_OIL_TEMP("OIL TEMP", "015C");

    companion object {
        val DEFAULT_SIX: List<ObdTelemetrySlot> = listOf(
            COOLANT_TEMP,
            FUEL_LEVEL,
            INTAKE_AIR_TEMP,
            CONTROL_VOLTAGE,
            TURBO_BOOST,
            ENGINE_LOAD
        )
    }
}

enum class VoiceVerbosity(val label: String) {
    CRITICAL_ONLY("CRITICAL"),
    STANDARD("STANDARD"),
    FULL("FULL")
}

enum class AdvisorySeverity {
    INFO,
    ADVISORY,
    WARNING,
    VERIFIED_FAULT
}

enum class ManeuverType {
    STRAIGHT,
    TURN_LEFT,
    TURN_RIGHT,
    SLIGHT_LEFT,
    SLIGHT_RIGHT,
    SHARP_LEFT,
    SHARP_RIGHT,
    U_TURN,
    MERGE,
    FORK_LEFT,
    FORK_RIGHT,
    EXIT_LEFT,
    EXIT_RIGHT,
    ROUNDABOUT,
    DESTINATION
}

data class RouteLaneItem(
    val directions: List<ManeuverType>,
    val isRecommended: Boolean,
    val label: String
)

data class PairedObdDevice(
    val name: String,
    val address: String,
    val isLikelyObd: Boolean
)

data class VehicleTelemetry(
    val obdSpeedKmh: Double? = null,
    val rpm: Int? = null,
    val fuelLevelPct: Double? = null,
    val coolantTempC: Double? = null,
    val intakeManifoldKpa: Double? = null,
    val barometricKpa: Double? = null,
    val controlModuleVoltage: Double? = null,
    val adapterBatteryVoltage: Double? = null,
    val engineLoadPct: Double? = null,
    val throttlePct: Double? = null,
    val intakeAirTempC: Double? = null,
    val engineOilTempC: Double? = null,
    val lastSpeedUpdateMs: Long = 0L,
    val lastRpmUpdateMs: Long = 0L,
    val lastAuxUpdateMs: Long = 0L,
    val lastCoolantUpdateMs: Long = 0L,
    val lastFuelUpdateMs: Long = 0L,
    val lastIntakeAirUpdateMs: Long = 0L,
    val lastOilTempUpdateMs: Long = 0L,
    val lastMapUpdateMs: Long = 0L,
    val lastBaroUpdateMs: Long = 0L,
    val lastVoltageUpdateMs: Long = 0L,
    val lastLoadUpdateMs: Long = 0L,
    val lastThrottleUpdateMs: Long = 0L
) {
    val voltageValue: Double?
        get() = controlModuleVoltage ?: adapterBatteryVoltage

    val voltageSource: VoltageSource
        get() = when {
            controlModuleVoltage != null -> VoltageSource.CONTROL_MODULE
            adapterBatteryVoltage != null -> VoltageSource.BATTERY
            else -> VoltageSource.NONE
        }

    val boostPsi: Double?
        get() {
            val map = intakeManifoldKpa ?: return null
            val baro = barometricKpa ?: return null
            return (map - baro) * 0.1450377
        }

    val boostBar: Double?
        get() {
            val map = intakeManifoldKpa ?: return null
            val baro = barometricKpa ?: return null
            return (map - baro) / 100.0
        }

    val boostMode: BoostMode
        get() = when {
            boostPsi != null -> BoostMode.TURBO_BOOST_PSI
            intakeManifoldKpa != null -> BoostMode.MANIFOLD_KPA
            else -> BoostMode.NONE
        }

    val boostDisplayValue: Double?
        get() = when (boostMode) {
            BoostMode.TURBO_BOOST_PSI -> boostPsi
            BoostMode.MANIFOLD_KPA -> intakeManifoldKpa
            BoostMode.NONE -> null
        }
}

data class ObdDiagnostics(
    val connectionState: ObdConnectionState = ObdConnectionState.DISCONNECTED,
    val bluetoothPermissionGranted: Boolean = false,
    val bluetoothConnected: Boolean = false,
    val elmInitialized: Boolean = false,
    val ecuResponding: Boolean = false,
    val deviceName: String? = null,
    val deviceAddress: String? = null,
    val elmVersion: String? = null,
    val protocolName: String? = null,
    val supportedPids: Set<String> = emptySet(),
    val fordExtendedPidsSupported: Set<String> = emptySet(),
    val avgLatencyMs: Long = 0L,
    val lastLatencyMs: Long = 0L,
    val pollingHz: Double = 0.0,
    val speedCommandActive: String = "010D",
    val rpmCommandActive: String = "010C",
    val autoReconnectEnabled: Boolean = true,
    val nextReconnectDelayMs: Long = 0L,
    val pollSuccessCount: Long = 0L,
    val pollErrorCount: Long = 0L,
    val reconnectAttempts: Int = 0,
    val lastError: String? = null,
    val readOnlyEnforced: Boolean = true,
    val lastResponseEpochMs: Long = 0L
) {
    val reliabilityPct: Int
        get() {
            val total = pollSuccessCount + pollErrorCount
            return if (total == 0L) 0 else ((pollSuccessCount * 100L) / total).toInt().coerceIn(0, 100)
        }
}

data class GpsState(
    val hasFix: Boolean = false,
    val permissionGranted: Boolean = false,
    val providerEnabled: Boolean = false,
    val speedKmh: Double? = null,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val bearingDeg: Float? = null,
    val accuracyMeters: Float? = null,
    val lastFixEpochMs: Long = 0L
)

data class CompassState(
    val headingDeg: Float? = null,
    val cardinal: String = "---",
    val source: String = "STANDBY"
)

data class VoiceState(
    val isTtsReady: Boolean = false,
    val isSpeaking: Boolean = false,
    val amplitude: Float = 0f,
    val isListening: Boolean = false,
    val lastAnnouncement: String = "",
    val lastCommandTranscript: String = ""
)

data class LaneBoundary(
    val points: List<Pair<Float, Float>>, // normalized [0..1] x,y inside cropped preview
    val isYellow: Boolean,
    val isDashed: Boolean,
    val confidence: Float
)

data class LaneVisionState(
    val isAnalyzing: Boolean = false,
    val leftLane: LaneBoundary? = null,
    val rightLane: LaneBoundary? = null,
    val overallConfidence: Float = 0f,
    val lightingCondition: String = "STANDBY",
    val processingTimeMs: Long = 0L,
    val fps: Float = 0f,
    val frameCount: Long = 0L,
    val detectedLaneCount: Int = 0,
    val egoLaneIndex: Int = 0,
    val detectorBackend: String = "ON-DEVICE HYBRID CV",
    val leftMarkingType: String = "",
    val rightMarkingType: String = "",
    val lastValidFrameMs: Long = 0L,
    val isStale: Boolean = false,
    val isOfflineTesting: Boolean = false,
    val offlineSourceName: String? = null,
    val statusNote: String = "LANE DETECTION UNAVAILABLE"
)

data class NavigationReading(
    val streetName: String = "",
    val nextInstruction: String = "",
    val maneuver: ManeuverType = ManeuverType.STRAIGHT,
    val followingManeuver: ManeuverType? = null,
    val followingInstruction: String = "",
    val etaText: String = "",
    val remainingTimeText: String = "",
    val remainingDistanceText: String = "",
    val nextTurnDistanceText: String = "",
    val isDistanceExperimental: Boolean = false,
    val laneGuidance: List<String> = emptyList(),
    val routeLaneRecommendations: List<RouteLaneItem> = emptyList(),
    val provider: NavProvider = NavProvider.GOOGLE_MAPS,
    val sourceLabel: String = "GPS GUIDANCE",
    val timestampMs: Long = System.currentTimeMillis()
)

data class NavigationDiagnostics(
    val sourceMode: String = "NOTIFICATION LISTENER + GPS FALLBACK",
    val notificationAccessGranted: Boolean = false,
    val listenerServiceConnected: Boolean = false,
    val activeProviderPackage: String? = null,
    val rawNotificationCount: Long = 0L,
    val routeActive: Boolean = false,
    val lastUpdateEpochMs: Long = 0L,
    val extractedStreet: String = "---",
    val extractedInstruction: String = "---",
    val extractedEta: String = "--:--",
    val extractedRemainingTime: String = "---",
    val extractedRemainingDistance: String = "---",
    val extractedNextTurnDistance: String = "---",
    val guardianState: FinancialGuardianState = FinancialGuardianState(),
    val lastError: String? = null
)

data class NavState(
    val isActive: Boolean = false,
    val destinationName: String = "",
    val destinationLat: Double? = null,
    val destinationLng: Double? = null,
    val maneuver: ManeuverType = ManeuverType.STRAIGHT,
    val followingManeuver: ManeuverType? = null,
    val followingInstruction: String = "",
    val currentStreet: String = "",
    val nextInstruction: String = "",
    val etaText: String = "--:--",
    val remainingTimeText: String = "---",
    val remainingDistanceText: String = "---",
    val nextTurnDistanceText: String = "---",
    val isDistanceExperimental: Boolean = false,
    val provider: NavProvider = NavProvider.GOOGLE_MAPS,
    val sourceLabel: String = "STANDBY",
    val laneGuidance: List<String> = emptyList(),
    val routeLaneRecommendations: List<RouteLaneItem> = emptyList(),
    val lastUpdatedMs: Long = 0L
)

data class SystemAdvisory(
    val id: String,
    val title: String,
    val detail: String,
    val severity: AdvisorySeverity,
    val subsystem: String
)

data class SystemWatchState(
    val batteryPct: Int? = null,
    val batteryTempC: Float? = null,
    val isCharging: Boolean = false,
    val thermalStatusLabel: String = "NOMINAL",
    val thermalSevere: Boolean = false,
    val freeStorageGb: Double? = null,
    val totalStorageGb: Double? = null,
    val cameraHealthy: Boolean = true,
    val advisories: List<SystemAdvisory> = emptyList()
)

data class ActiveJourneyState(
    val isRecordingJourney: Boolean = false,
    val isRecordingVideo: Boolean = false,
    val currentJourneyId: Long? = null,
    val startTimeMs: Long = 0L,
    val elapsedSec: Long = 0L,
    val movingTimeSec: Long = 0L,
    val stationaryTimeSec: Long = 0L,
    val distanceMiles: Double = 0.0,
    val maxSpeedMph: Double = 0.0,
    val avgSpeedMph: Double = 0.0,
    val estimatedFuelUsedGallons: Double? = null,
    val autoDetected: Boolean = false,
    val activeVideoSegmentIndex: Int = 0,
    val currentVideoFile: String? = null,
    val samplesLogged: Int = 0
)

data class JourneyRecordingDiagnostics(
    val gpsPermissionGranted: Boolean = false,
    val gpsProviderEnabled: Boolean = false,
    val hasGpsFix: Boolean = false,
    val lastAccuracyMeters: Float? = null,
    val serviceRunning: Boolean = false,
    val recordedPointsCount: Int = 0,
    val lastLocationTimestampMs: Long = 0L,
    val currentDistanceMiles: Double = 0.0,
    val localStorageStatus: String = "CHECKING",
    val lastError: String? = null,
    val recoveredJourneyCount: Int = 0
)

data class RefuelDetectionPrompt(
    val previousFuelPct: Double,
    val newFuelPct: Double,
    val estimatedGallonsAdded: Double,
    val detectedAtMs: Long
)

data class CockpitSettings(
    val speedUnit: SpeedUnit = SpeedUnit.MPH,
    val gaugeMode: GaugeMode = GaugeMode.DIGITAL,
    val maxRpm: Int = 7000,
    val redlineRpm: Int = 6500,
    val turquoiseDisplayMode: TurquoiseDisplayMode = TurquoiseDisplayMode.TRIP_DISTANCE,
    val telemetrySlots: List<ObdTelemetrySlot> = ObdTelemetrySlot.DEFAULT_SIX,
    val voiceMuted: Boolean = false,
    val voiceVolume: Float = 0.85f,
    val voiceVerbosity: VoiceVerbosity = VoiceVerbosity.STANDARD,
    val announcementCooldownSec: Int = 45,
    val cropLeft: Float = 0.0f,
    val cropRight: Float = 0.08f,
    val cropTop: Float = 0.0f,
    val cropBottom: Float = 0.0f,
    val cameraZoom: Float = 2.1f,
    val coolantWarningC: Float = 105f,
    val lowVoltageWarning: Float = 12.1f,
    val highVoltageWarning: Float = 15.0f,
    val lowFuelWarningPct: Float = 15f,
    val fuelTankCapacityGallons: Double = 17.9,
    val baselineMpg: Double = 23.0,
    val defaultStationName: String = "BP",
    val defaultStationAddress: String = "1979 US-27, Carrollton, Georgia 30116",
    val defaultFuelGrade: String = "Regular 87",
    val lastObdAddress: String = "",
    val lastObdName: String = "",
    val autoTripDetectionEnabled: Boolean = false,
    val preferredNavProvider: NavProvider = NavProvider.GOOGLE_MAPS,
    val navSdkEnabled: Boolean = false,
    val navSdkMonthlyCount: Int = 0,
    val navSdkQuotaYearMonth: String = "",
    val dashcamAudioEnabled: Boolean = true,
    val dashcamQuality: String = "HD",
    val dashcamSegmentMinutes: Int = 5,
    val dashcamWithTrip: Boolean = false,
    val arEngine: String = "ARCORE",
    val gasPriceAlertPerGal: Double = 0.0,
    /** User trim for OBD-II speed display only (1.0 = raw ECU). Dash speedometers
     *  commonly over-read by design; this lets the driver match the dash honestly.
     *  GPS speed is ground truth and is never calibrated. Range 0.90..1.10. */
    val speedCalibrationFactor: Double = 1.0
)

data class DriveDisplayState(
    val speedDisplayValue: Int? = null,
    val exactSpeedValue: Float? = null,
    val speedSource: SpeedSource = SpeedSource.NONE,
    val speedSampleEpochMs: Long = 0L,
    val rpmSampleEpochMs: Long = 0L,
    val ecuGpsDeltaKmh: Double? = null,
    val rpm: Int? = null,
    val estimatedRangeMiles: Double? = null,
    val tripDistanceMiles: Double = 0.0,
    val tripDurationSec: Long = 0L
)
