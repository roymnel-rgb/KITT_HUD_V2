package com.kitt.hud.viewmodel

import android.app.Application
import android.content.Intent
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.kitt.hud.KittCockpitApplication
import com.kitt.hud.data.local.FuelEntryEntity
import com.kitt.hud.data.local.FuelPriceRecordEntity
import com.kitt.hud.data.local.JourneyEntity
import com.kitt.hud.data.local.JourneyPointEntity
import com.kitt.hud.data.model.ActiveJourneyState
import com.kitt.hud.data.model.CockpitDestination
import com.kitt.hud.data.model.CockpitSettings
import com.kitt.hud.data.model.CompassState
import com.kitt.hud.data.model.DriveDisplayState
import com.kitt.hud.data.model.GaugeMode
import com.kitt.hud.data.model.GpsState
import com.kitt.hud.data.model.JourneyRecordingDiagnostics
import com.kitt.hud.data.model.LaneVisionState
import com.kitt.hud.data.model.NavProvider
import com.kitt.hud.data.model.NavState
import com.kitt.hud.data.model.NavigationDiagnostics
import com.kitt.hud.data.model.ObdConnectionState
import com.kitt.hud.data.model.ObdDiagnostics
import com.kitt.hud.data.model.ObdTelemetrySlot
import com.kitt.hud.data.model.PairedObdDevice
import com.kitt.hud.data.model.RefuelDetectionPrompt
import com.kitt.hud.data.model.SpeedSource
import com.kitt.hud.data.model.SpeedUnit
import com.kitt.hud.data.model.SystemWatchState
import com.kitt.hud.data.model.VehicleTelemetry
import com.kitt.hud.data.model.VoiceState
import com.kitt.hud.engine.economy.FuelEconomyRepository
import com.kitt.hud.engine.economy.FuelEconomySummary
import com.kitt.hud.engine.memory.JourneyAnalyticsAndExport
import com.kitt.hud.engine.memory.JourneySummaryBundle
import com.kitt.hud.engine.memory.RecordedVideoClip
import com.kitt.hud.engine.nav.NavigationFinancialGuardian
import com.kitt.hud.engine.nav.NavigationStateEngine
import com.kitt.hud.engine.nav.JourneyCalculationEngine
import com.kitt.hud.engine.obd.SpeedAndTelemetrySelector
import com.kitt.hud.engine.vision.LaneDetectionEngine
import com.kitt.hud.engine.voice.KittSpeechRecognizer
import com.kitt.hud.engine.voice.VoiceCommandAction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import kotlin.math.roundToInt

@OptIn(ExperimentalCoroutinesApi::class)
class CockpitViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as KittCockpitApplication
    private val settingsRepo = app.settingsRepository
    private val obdEngine = app.obdLinkEngine
    private val gpsCompassEngine = app.gpsAndCompassEngine
    private val watchEngine = app.systemWatchEngine
    private val voiceEngine = app.voiceEngine
    private val navEngine = app.navigationEngine
    private val journeyRepo = app.journeyRepository
    private val journeyController = app.journeyRecordingController
    private val fuelRepo = app.fuelEconomyRepository

    val laneDetectionEngine: LaneDetectionEngine = app.laneDetectionEngine

    private val speechRecognizer = KittSpeechRecognizer(
        context = application.applicationContext,
        onListeningChanged = { active, rms, transcript ->
            voiceEngine.updateListeningStatus(active, rms, transcript)
        },
        onCommandRecognized = { action, transcript ->
            handleVoiceCommand(action, transcript)
        }
    )

    val settings: StateFlow<CockpitSettings> = settingsRepo.settingsFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, CockpitSettings())

    val telemetry: StateFlow<VehicleTelemetry> = obdEngine.telemetry
    val obdDiagnostics: StateFlow<ObdDiagnostics> = obdEngine.diagnostics
    val pairedDevices: StateFlow<List<PairedObdDevice>> = obdEngine.pairedDevices
    val hasBtPermission: StateFlow<Boolean> = obdEngine.bluetoothPermissionGranted
    val gpsState: StateFlow<GpsState> = gpsCompassEngine.gpsState
    val compassState: StateFlow<CompassState> = gpsCompassEngine.compassState
    val voiceState: StateFlow<VoiceState> = voiceEngine.voiceState
    private val journeyCalculator = JourneyCalculationEngine()
    private val journeyTick = MutableStateFlow(System.currentTimeMillis())
    val offlineNavigation = app.googleNavigation
    val navSession: StateFlow<com.kitt.hud.engine.route.NavSession> = offlineNavigation.session
    val placeSearch = app.placeSearch
    val placeHistory = app.placeHistory

    val navState: StateFlow<NavState> = combine(navEngine.navState, offlineNavigation.navState, journeyTick) { notifRaw, offline, now ->
        // The on-device Valhalla trip, when running, takes priority over the notification-based fallback.
        val raw = if (offline.isActive) offline else notifRaw
        val cfg = settings.value
        val tel = telemetry.value
        val gps = gpsState.value
        val speed = tel.obdSpeedKmh?.takeIf {
            now - tel.lastSpeedUpdateMs in 0L..2500L
        } ?: gps.speedKmh?.takeIf {
            gps.hasFix && now - gps.lastFixEpochMs in 0L..3000L
        }
        journeyCalculator.calculate(raw, speed, cfg.speedUnit, now)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, NavState())
    val navDiagnostics: StateFlow<NavigationDiagnostics> = navEngine.navDiagnostics

    val journeys: StateFlow<List<JourneyEntity>> = journeyRepo.allJourneys
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val journeySummaries: StateFlow<JourneySummaryBundle> = journeys
        .map { list -> JourneyAnalyticsAndExport.computeJourneySummaries(list) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), JourneySummaryBundle())

    private val _selectedJourneyId = MutableStateFlow<Long?>(null)
    val selectedJourneyId: StateFlow<Long?> = _selectedJourneyId.asStateFlow()

    val selectedJourneyPoints: StateFlow<List<JourneyPointEntity>> = _selectedJourneyId
        .flatMapLatest { id ->
            if (id != null) journeyRepo.observePointsForJourney(id) else flowOf(emptyList())
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val fuelEntries: StateFlow<List<FuelEntryEntity>> = fuelRepo.fuelEntries
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val fuelPriceHistory: StateFlow<List<FuelPriceRecordEntity>> = fuelRepo.priceHistory
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val fuelSummary: StateFlow<FuelEconomySummary> = combine(fuelEntries, fuelPriceHistory) { entries, prices ->
        FuelEconomyRepository.computeSummary(entries, prices)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), FuelEconomySummary())

    private val _currentDestination = MutableStateFlow(CockpitDestination.DRIVE)
    val currentDestination: StateFlow<CockpitDestination> = _currentDestination.asStateFlow()

    private val _laneVisionState = MutableStateFlow(LaneVisionState())
    val laneVisionState: StateFlow<LaneVisionState> = _laneVisionState.asStateFlow()

    private val _watchState = MutableStateFlow(SystemWatchState())
    val watchState: StateFlow<SystemWatchState> = _watchState.asStateFlow()

    val activeJourney: StateFlow<ActiveJourneyState> = journeyController.activeJourney
    val journeyDiagnostics: StateFlow<JourneyRecordingDiagnostics> = journeyController.diagnostics

    private val _recordedVideos = MutableStateFlow<List<RecordedVideoClip>>(emptyList())
    val recordedVideos: StateFlow<List<RecordedVideoClip>> = _recordedVideos.asStateFlow()

    private val _refuelPrompt = MutableStateFlow<RefuelDetectionPrompt?>(null)
    val refuelPrompt: StateFlow<RefuelDetectionPrompt?> = _refuelPrompt.asStateFlow()

    private val _cameraHealthy = MutableStateFlow(true)
    private val _sessionTrip = MutableStateFlow(0.0 to 0L) // (distanceMiles, durationSec)

    private val tripMetricsFlow = combine(activeJourney, _sessionTrip) { journey, session ->
        if (journey.isRecordingJourney) {
            journey.distanceMiles to journey.elapsedSec
        } else {
            session
        }
    }

    val driveDisplay: StateFlow<DriveDisplayState> = combine(
        telemetry,
        gpsState,
        settings,
        fuelSummary,
        tripMetricsFlow
    ) { tel, gps, cfg, fuelSum, trip ->
        computeDriveDisplayState(
            telemetry = tel,
            gps = gps,
            settings = cfg,
            measuredAverageMpg = fuelSum.averageMpg,
            tripDistanceMiles = trip.first,
            tripDurationSec = trip.second
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, DriveDisplayState())

    private val sessionStartTimeMs = System.currentTimeMillis()
    private var lastSessionLat: Double? = null
    private var lastSessionLng: Double? = null
    private var previousObdState: ObdConnectionState = ObdConnectionState.DISCONNECTED
    private var lastValidFuelPct: Double? = null
    private var videoSegmentCounter = 1
    private var userManuallyDisconnected = false

    init {
        refreshVideos()
        startTelemetryOrchestrator()
        // Feed every GPS fix to the on-device Valhalla trip tracker (no-op when no trip is running)
        viewModelScope.launch {
            gpsState.collect { gps ->
                offlineNavigation.metric = settings.value.speedUnit == SpeedUnit.KMH
                val lat = gps.latitude
                val lng = gps.longitude
                if (gps.hasFix && lat != null && lng != null) {
                    offlineNavigation.onLocation(
                        com.kitt.hud.engine.route.LatLng(lat, lng),
                        (gps.accuracyMeters ?: 8f).toDouble(),
                        gps.bearingDeg?.toDouble()
                    )
                }
            }
        }
        // Auto-connect to the remembered Veepeak / OBD-II scanner & keep Financial Guardian synced with DataStore settings
        viewModelScope.launch {
            settings.collect { cfg ->
                navEngine.updateFinancialGuardianState(
                    NavigationFinancialGuardian.evaluate(
                        storedYearMonth = cfg.navSdkQuotaYearMonth,
                        storedMonthlyCount = cfg.navSdkMonthlyCount,
                        sdkRequestedEnabled = cfg.navSdkEnabled,
                        sdkApiKeyConfigured = false
                    )
                )
                if (!userManuallyDisconnected &&
                    obdEngine.hasBluetoothConnectPermission() &&
                    obdDiagnostics.value.connectionState == ObdConnectionState.DISCONNECTED
                ) {
                    attemptAutoConnectRememberedObd()
                }
            }
        }
    }

    fun startSensors() {
        gpsCompassEngine.start()
        refreshPairedObdDevices()
        attemptAutoConnectRememberedObd()
        refreshNavNotificationAccess()
    }

    fun onPermissionsUpdated() {
        gpsCompassEngine.start()
        obdEngine.refreshPermissionState()
        refreshPairedObdDevices()
        attemptAutoConnectRememberedObd()
        refreshNavNotificationAccess()
    }

    fun stopSensors() {
        gpsCompassEngine.stop()
        // Stop scanning for an adapter while the app is in the background (battery). A live OBD session
        // keeps running, and the search restarts from startSensors() when the app returns.
        obdEngine.stopAutoConnect()
    }

    fun hasBtConnectPermission(): Boolean = obdEngine.refreshPermissionState()

    fun refreshPairedObdDevices() {
        obdEngine.refreshPairedDevices()
    }

    /**
     * Called on launch, when permissions arrive, and whenever the app returns to the foreground.
     * Starts the engine's adapter search: remembered adapter, then paired OBD dongles, then a Bluetooth
     * scan for an unpaired one. Whatever is found is saved as the remembered adapter and connected.
     */
    fun attemptAutoConnectRememberedObd() {
        if (userManuallyDisconnected) return
        if (!obdEngine.refreshPermissionState()) return
        val state = obdDiagnostics.value.connectionState
        if (state != ObdConnectionState.DISCONNECTED && state != ObdConnectionState.ERROR) return
        viewModelScope.launch {
            // Wait for the stored settings instead of reading the StateFlow, which still holds
            // defaults for a moment after launch (the remembered adapter would look blank).
            val cfg = settingsRepo.settingsFlow.first()
            if (userManuallyDisconnected) return@launch
            obdEngine.startAutoConnect(
                rememberedAddress = cfg.lastObdAddress.ifBlank { null },
                rememberedName = cfg.lastObdName.ifBlank { null }
            ) { device -> autoConnectObdDevice(device) }
        }
    }

    /**
     * Quick Connect / Manual Reconnect: immediately cancels any backoff delay and reconnects
     * to the remembered OBD-II scanner, or auto-selects the first paired Veepeak/OBD adapter.
     */
    fun quickConnectObd() {
        reconnectObd()
    }

    fun reconnectObd() {
        userManuallyDisconnected = false
        if (!obdEngine.refreshPermissionState()) return
        val cfg = settings.value
        if (cfg.lastObdAddress.isNotBlank()) {
            obdEngine.reconnect(cfg.lastObdAddress, cfg.lastObdName.ifBlank { null })
            return
        }
        val paired = obdEngine.refreshPairedDevices()
        val candidate = paired.firstOrNull { it.isLikelyObd } ?: paired.firstOrNull()
        if (candidate != null) {
            connectObdDevice(candidate)
        }
    }

    /** Launch-time pick: remembers the adapter and connects without restarting a session already underway. */
    private fun autoConnectObdDevice(device: PairedObdDevice) {
        userManuallyDisconnected = false
        viewModelScope.launch {
            settingsRepo.updateSettings {
                it.copy(lastObdAddress = device.address, lastObdName = device.name)
            }
        }
        obdEngine.reconnect(device.address, device.name, force = false)
    }

    fun connectObdDevice(device: PairedObdDevice) {
        userManuallyDisconnected = false
        viewModelScope.launch {
            settingsRepo.updateSettings {
                it.copy(lastObdAddress = device.address, lastObdName = device.name)
            }
        }
        obdEngine.reconnect(device.address, device.name)
    }

    fun disconnectObd() {
        userManuallyDisconnected = true
        obdEngine.disconnect()
    }

    fun navigateTo(destination: CockpitDestination) {
        _currentDestination.value = destination
    }

    fun updateSettings(transform: (CockpitSettings) -> CockpitSettings) {
        viewModelScope.launch {
            settingsRepo.updateSettings(transform)
        }
    }

    fun toggleGaugeMode() {
        updateSettings {
            it.copy(
                gaugeMode = if (it.gaugeMode == GaugeMode.DIGITAL) GaugeMode.ANALOGUE else GaugeMode.DIGITAL
            )
        }
    }

    fun toggleSpeedUnit() {
        updateSettings {
            it.copy(
                speedUnit = if (it.speedUnit == SpeedUnit.MPH) SpeedUnit.KMH else SpeedUnit.MPH
            )
        }
    }

    fun toggleMute() {
        updateSettings { it.copy(voiceMuted = !it.voiceMuted) }
    }

    fun cycleTurquoiseDisplayMode() {
        updateSettings { it.copy(turquoiseDisplayMode = it.turquoiseDisplayMode.next()) }
    }

    fun updateTelemetrySlot(index: Int, slot: ObdTelemetrySlot) {
        if (index !in 0..5) return
        updateSettings { cfg ->
            val current = if (cfg.telemetrySlots.size == 6) cfg.telemetrySlots.toMutableList()
            else ObdTelemetrySlot.DEFAULT_SIX.toMutableList()
            current[index] = slot
            cfg.copy(telemetrySlots = current)
        }
    }

    fun resetTelemetrySlots() {
        updateSettings { it.copy(telemetrySlots = ObdTelemetrySlot.DEFAULT_SIX) }
    }

    /**
     * Orange AUTO CRUISE button: navigation shortcut only (zero vehicle control).
     * Resumes active route if one is set, or opens unified AR NAVIGATION.
     */
    fun onAutoCruisePressed() {
        val currentNav = navState.value
        if (currentNav.isActive && currentNav.destinationName.isNotBlank()) {
            launchNavigation(currentNav.destinationName, settings.value.preferredNavProvider)
        }
        _currentDestination.value = CockpitDestination.NAVIGATION
    }

    /**
     * Yellow NORMAL CRUISE button: returns to standard Digital K.I.T.T. DRIVE cockpit.
     */
    fun onNormalCruisePressed() {
        if (settings.value.gaugeMode != GaugeMode.DIGITAL) {
            updateSettings { it.copy(gaugeMode = GaugeMode.DIGITAL) }
        }
        _currentDestination.value = CockpitDestination.DRIVE
    }

    /**
     * Blue PURSUIT button: opens K.I.T.T. LINK advanced OBD-II telemetry & diagnostics.
     */
    fun onPursuitPressed() {
        _currentDestination.value = CockpitDestination.LINK
    }

    fun testVoiceAnnouncement() {
        val cfg = settings.value
        val obdStatus = if (obdDiagnostics.value.connectionState == ObdConnectionState.CONNECTED) {
            "Vehicle communication is active."
        } else {
            "Vehicle communication is standing by."
        }
        voiceEngine.speakAnnouncement(
            eventKey = "voice_test",
            spokenText = "All systems operational. $obdStatus",
            settings = cfg.copy(voiceMuted = false),
            critical = true,
            ignoreCooldown = true
        )
    }

    fun startVoiceRecognition() {
        speechRecognizer.startListening()
    }

    fun updateLaneVisionState(state: LaneVisionState) {
        _laneVisionState.value = state
    }

    fun setCameraHealthy(healthy: Boolean) {
        _cameraHealthy.value = healthy
    }

    fun setPreferredNavProvider(provider: NavProvider) {
        updateSettings { it.copy(preferredNavProvider = provider) }
    }

    fun refreshNavNotificationAccess() {
        navEngine.refreshNotificationAccessStatus(getApplication())
    }

    fun setNavDestination(name: String, street: String, lat: Double?, lng: Double?) {
        navEngine.setDestination(
            destinationName = name,
            streetName = street,
            lat = lat,
            lng = lng,
            provider = settings.value.preferredNavProvider
        )
        navEngine.updateFromGps(gpsState.value, settings.value.speedUnit)
        voiceEngine.speakAnnouncement(
            eventKey = "nav_route_received",
            spokenText = "Navigation route received.",
            settings = settings.value
        )
    }

    fun launchNavigation(query: String, provider: NavProvider = settings.value.preferredNavProvider) {
        val cfg = settings.value
        val decision = NavigationFinancialGuardian.authorizeDestinationDispatch(
            storedYearMonth = cfg.navSdkQuotaYearMonth,
            storedMonthlyCount = cfg.navSdkMonthlyCount,
            sdkRequestedEnabled = cfg.navSdkEnabled,
            sdkApiKeyConfigured = false,
            preferredProvider = provider
        )
        navEngine.updateFinancialGuardianState(decision.guardianState)
        if (decision.nextYearMonth != cfg.navSdkQuotaYearMonth ||
            decision.nextMonthlyCount != cfg.navSdkMonthlyCount
        ) {
            updateSettings {
                it.copy(
                    navSdkQuotaYearMonth = decision.nextYearMonth,
                    navSdkMonthlyCount = decision.nextMonthlyCount
                )
            }
        }
        // Free navigation fallback (Google Maps / Waze deep-link + notification listener) guarantees $0 cost
        navEngine.launchNavigation(getApplication(), query, decision.fallbackProvider)
    }

    fun launchGoogleMaps(query: String) {
        launchNavigation(query, NavProvider.GOOGLE_MAPS)
    }

    fun clearNavRoute() {
        navEngine.clearRoute()
        offlineNavigation.stop()
    }

    /** Computes an offline route from the current GPS position and shows the preview. */
    fun previewOfflineRoute(place: com.kitt.hud.engine.search.Place) {
        val gps = gpsState.value
        offlineNavigation.metric = settings.value.speedUnit == SpeedUnit.KMH
        placeHistory.addRecent(place)
        offlineNavigation.preview(place)
    }

    /**
     * Share-from-Google-Maps handoff: Roy shares a place from Maps to KITT HUD 7.
     * Resolves the shared link to coordinates (or looks the name/address up with the
     * existing search), then opens the AR navigation preview for that destination so
     * one START tap begins Navigation SDK guidance with the full AR visuals.
     */
    fun handleSharedDestination(sharedText: String) {
        if (sharedText.isBlank()) return
        _currentDestination.value = CockpitDestination.NAVIGATION
        viewModelScope.launch {
            val place = withContext(Dispatchers.IO) {
                val parsed = com.kitt.hud.engine.search.MapsShareResolver.resolve(sharedText)
                    ?: return@withContext null
                if (parsed.hasCoords) {
                    com.kitt.hud.engine.search.Place(
                        name = parsed.name ?: "Shared destination",
                        subtitle = "From Google Maps",
                        lat = parsed.lat!!,
                        lng = parsed.lng!!
                    )
                } else {
                    val query = parsed.query ?: parsed.name ?: return@withContext null
                    val gps = gpsState.value
                    val near = if (gps.latitude != null && gps.longitude != null) {
                        com.kitt.hud.engine.route.LatLng(gps.latitude, gps.longitude)
                    } else null
                    val google = placeSearch.google
                    val fromGoogle = if (google != null && google.isReady) {
                        (google.lookup(query, near) as? com.kitt.hud.engine.search.GoogleResult.Found)
                            ?.places?.firstOrNull()
                    } else null
                    fromGoogle ?: (placeSearch.search(query, near)
                        as? com.kitt.hud.engine.search.SearchResult.Found)?.places?.firstOrNull()
                }
            }
            if (place != null) previewOfflineRoute(place)
        }
    }

    fun startOfflineNavigation() = offlineNavigation.start()

    fun stopOfflineNavigation() = offlineNavigation.stop()

    fun logFuelFillUp(
        gallons: Double,
        pricePerGallon: Double,
        expectedUpsidePerGal: Double,
        tripMiles: Double?,
        autoDetected: Boolean
    ) {
        val cfg = settings.value
        viewModelScope.launch {
            fuelRepo.logFillUp(
                stationName = cfg.defaultStationName,
                stationAddress = cfg.defaultStationAddress,
                fuelGrade = cfg.defaultFuelGrade,
                gallons = gallons,
                pricePerGallon = pricePerGallon,
                expectedCashbackPerGallon = expectedUpsidePerGal,
                tripMiles = tripMiles,
                autoDetected = autoDetected
            )
        }
    }

    fun logObservedFuelPrice(pricePerGallon: Double) {
        val cfg = settings.value
        viewModelScope.launch {
            fuelRepo.recordObservedPrice(cfg.defaultStationName, cfg.defaultFuelGrade, pricePerGallon)
        }
    }

    fun confirmUpsideCashback(entry: FuelEntryEntity, confirmedTotal: Double) {
        viewModelScope.launch {
            fuelRepo.confirmCashback(entry, confirmedTotal)
        }
    }

    fun deleteFuelEntry(id: Long) {
        viewModelScope.launch { fuelRepo.deleteFuelEntry(id) }
    }

    fun dismissRefuelPrompt() {
        _refuelPrompt.value = null
    }

    fun selectJourney(id: Long?) {
        _selectedJourneyId.value = id
    }

    fun toggleAutoTripDetection() {
        updateSettings { it.copy(autoTripDetectionEnabled = !it.autoTripDetectionEnabled) }
    }

    fun toggleJourneyRecording() {
        if (activeJourney.value.isRecordingJourney) {
            stopJourneyRecording()
        } else {
            startJourneyRecording()
        }
    }

    fun startJourneyRecording() {
        viewModelScope.launch {
            val id = journeyController.startRecording(autoDetected = false)
            if (id != null) {
                _selectedJourneyId.value = id
                voiceEngine.speakAnnouncement(
                    eventKey = "journey_start",
                    spokenText = "Journey recording initiated.",
                    settings = settings.value
                )
            }
        }
    }

    fun stopJourneyRecording() {
        viewModelScope.launch {
            val completed = journeyController.stopRecording()
            if (completed != null) {
                _selectedJourneyId.value = completed.id
                android.widget.Toast.makeText(
                    getApplication<android.app.Application>(),
                    if (completed.routePointsCount < 2) "Trip saved • Too few GPS points to draw a route"
                    else "KITT MEMORY → JOURNEYS • ${completed.routePointsCount} GPS points saved",
                    android.widget.Toast.LENGTH_LONG
                ).show()
                voiceEngine.speakAnnouncement(
                    eventKey = "journey_stop",
                    spokenText = if (completed.routePointsCount < 2) "Trip saved with too few GPS points to plot a route." else "Trip saved in KITT Memory.",
                    settings = settings.value
                )
            }
        }
    }

    fun exportJourneyCsv(journey: JourneyEntity, onIntentReady: (Intent) -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            val points = journeyRepo.getPointsForJourney(journey.id)
            val file = journeyRepo.exportJourneyToCsvFile(journey, points)
            val intent = journeyRepo.createShareExportIntent(
                file = file,
                mimeType = "text/csv",
                subject = "K.I.T.T. Journey CSV Export (#${journey.id})"
            )
            if (intent != null) {
                withContext(Dispatchers.Main) { onIntentReady(intent) }
            }
        }
    }

    fun exportJourneyGpx(journey: JourneyEntity, onIntentReady: (Intent) -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            val points = journeyRepo.getPointsForJourney(journey.id)
            val file = journeyRepo.exportJourneyToGpxFile(journey, points)
            val intent = journeyRepo.createShareExportIntent(
                file = file,
                mimeType = "application/gpx+xml",
                subject = "K.I.T.T. Journey GPX Track (#${journey.id})"
            )
            if (intent != null) {
                withContext(Dispatchers.Main) { onIntentReady(intent) }
            }
        }
    }

    fun createNextVideoFile(): File {
        val file = journeyRepo.createSegmentedVideoFile(videoSegmentCounter)
        videoSegmentCounter++
        return file
    }

    fun onVideoRecordingChanged(recording: Boolean, filePath: String?) {
        journeyController.updateVideoState(recording, filePath)
        if (recording) {
            voiceEngine.speakAnnouncement(
                eventKey = "video_rec_start",
                spokenText = "Dashcam video recording started.",
                settings = settings.value
            )
        } else {
            refreshVideos()
        }
    }

    fun refreshVideos() {
        viewModelScope.launch(Dispatchers.IO) {
            _recordedVideos.value = journeyRepo.listRecordedVideos()
        }
    }

    fun deleteVideoFile(file: File) {
        viewModelScope.launch(Dispatchers.IO) {
            journeyRepo.deleteVideoFile(file)
            _recordedVideos.value = journeyRepo.listRecordedVideos()
        }
    }

    fun deleteJourney(id: Long) {
        if (_selectedJourneyId.value == id) {
            _selectedJourneyId.value = null
        }
        viewModelScope.launch { journeyRepo.deleteJourney(id) }
    }

    fun createShareVideoIntent(file: File): Intent? = journeyRepo.createShareVideoIntent(file)

    private fun handleVoiceCommand(action: VoiceCommandAction, transcript: String) {
        val cfg = settings.value
        when (action) {
            is VoiceCommandAction.Navigate -> {
                _currentDestination.value = action.destination
                voiceEngine.speakAnnouncement(
                    eventKey = "cmd_nav_${action.destination.route}",
                    spokenText = "Opening ${action.destination.label.lowercase(Locale.US)}.",
                    settings = cfg,
                    ignoreCooldown = true
                )
            }
            VoiceCommandAction.ToggleGaugeMode -> {
                toggleGaugeMode()
                val nextMode = if (cfg.gaugeMode == GaugeMode.DIGITAL) "analogue" else "digital"
                voiceEngine.speakAnnouncement("cmd_gauge", "Switching to $nextMode instruments.", cfg, ignoreCooldown = true)
            }
            VoiceCommandAction.SetMph -> {
                updateSettings { it.copy(speedUnit = SpeedUnit.MPH) }
                voiceEngine.speakAnnouncement("cmd_unit", "Speed units set to miles per hour.", cfg, ignoreCooldown = true)
            }
            VoiceCommandAction.SetKmh -> {
                updateSettings { it.copy(speedUnit = SpeedUnit.KMH) }
                voiceEngine.speakAnnouncement("cmd_unit", "Speed units set to kilometers per hour.", cfg, ignoreCooldown = true)
            }
            VoiceCommandAction.MuteVoice -> {
                updateSettings { it.copy(voiceMuted = true) }
            }
            VoiceCommandAction.UnmuteVoice -> {
                updateSettings { it.copy(voiceMuted = false) }
                voiceEngine.speakAnnouncement("cmd_unmute", "Voice systems online.", cfg.copy(voiceMuted = false), ignoreCooldown = true)
            }
            VoiceCommandAction.ToggleRecording -> {
                toggleJourneyRecording()
            }
            VoiceCommandAction.ConnectObd -> {
                val savedAddr = cfg.lastObdAddress
                if (savedAddr.isNotBlank()) {
                    obdEngine.connect(savedAddr, cfg.lastObdName.ifBlank { null })
                    voiceEngine.speakAnnouncement("cmd_obd", "Initiating vehicle communication link.", cfg, ignoreCooldown = true)
                } else {
                    _currentDestination.value = CockpitDestination.LINK
                    voiceEngine.speakAnnouncement("cmd_obd_select", "Select your OBD adapter in Link.", cfg, ignoreCooldown = true)
                }
            }
            VoiceCommandAction.RequestStatusReport -> {
                val obd = obdDiagnostics.value.connectionState
                val fuel = telemetry.value.fuelLevelPct?.let { "${it.roundToInt()} percent fuel" } ?: "fuel telemetry unavailable"
                val commText = if (obd == ObdConnectionState.CONNECTED) "Vehicle communication established" else "OBD offline"
                voiceEngine.speakAnnouncement(
                    eventKey = "cmd_status",
                    spokenText = "$commText. $fuel. Thermal status ${_watchState.value.thermalStatusLabel.lowercase(Locale.US)}.",
                    settings = cfg,
                    ignoreCooldown = true
                )
            }
            is VoiceCommandAction.Unknown -> {
                voiceEngine.speakAnnouncement(
                    eventKey = "cmd_unknown",
                    spokenText = "Command not recognized: $transcript.",
                    settings = cfg,
                    ignoreCooldown = true
                )
            }
        }
    }

    private fun startTelemetryOrchestrator() {
        viewModelScope.launch {
            while (isActive) {
                val tel = telemetry.value
                val diag = obdDiagnostics.value
                val gps = gpsState.value
                val cfg = settings.value

                // 1. Update K.I.T.T. WATCH health assessment
                val watch = watchEngine.evaluate(tel, diag, gps, cfg, _cameraHealthy.value)
                _watchState.value = watch

                // 2. Update K.I.T.T. NAV distance/ETA from live GPS
                navEngine.updateFromGps(gps, cfg.speedUnit)
                journeyTick.value = System.currentTimeMillis()

                // 3. Real state-change K.I.T.T. VOICE announcements
                if (diag.connectionState == ObdConnectionState.CONNECTED && previousObdState != ObdConnectionState.CONNECTED) {
                    voiceEngine.speakAnnouncement(
                        eventKey = "obd_connected",
                        spokenText = "Vehicle communication established.",
                        settings = cfg,
                        critical = true
                    )
                } else if (previousObdState == ObdConnectionState.CONNECTED && diag.connectionState != ObdConnectionState.CONNECTED) {
                    val msg = if (gps.hasFix) {
                        "Vehicle communication interrupted. Switching to GPS."
                    } else {
                        "Vehicle communication interrupted."
                    }
                    voiceEngine.speakAnnouncement(
                        eventKey = "obd_interrupted",
                        spokenText = msg,
                        settings = cfg,
                        critical = true
                    )
                }
                previousObdState = diag.connectionState

                // Low fuel voice alert
                tel.fuelLevelPct?.let { fuelPct ->
                    if (fuelPct <= cfg.lowFuelWarningPct) {
                        voiceEngine.speakAnnouncement(
                            eventKey = "low_fuel",
                            spokenText = "Fuel level is low.",
                            settings = cfg,
                            critical = true
                        )
                    }
                    // Automatic potential refueling detection (fuel jumps >= 12% while stationary/slow)
                    val prevFuel = lastValidFuelPct
                    val speedKmh = tel.obdSpeedKmh ?: gps.speedKmh ?: 0.0
                    if (prevFuel != null && (fuelPct - prevFuel) >= 12.0 && speedKmh < 8.0) {
                        val addedGal = ((fuelPct - prevFuel) / 100.0) * cfg.fuelTankCapacityGallons
                        _refuelPrompt.value = RefuelDetectionPrompt(
                            previousFuelPct = prevFuel,
                            newFuelPct = fuelPct,
                            estimatedGallonsAdded = addedGal,
                            detectedAtMs = System.currentTimeMillis()
                        )
                    }
                    lastValidFuelPct = fuelPct
                }

                // 4. Sync telemetry context, journey diagnostics & optional auto-trip detection with background controller
                journeyController.updateTelemetryContext(
                    telemetry = tel,
                    tankCapacityGal = cfg.fuelTankCapacityGallons,
                    measuredOrBaselineMpg = fuelSummary.value.averageMpg ?: cfg.baselineMpg
                )
                journeyController.refreshDiagnostics(gps, watch.freeStorageGb)
                journeyController.evaluateAutoTripTick(
                    effectiveSpeedKmh = tel.obdSpeedKmh ?: gps.speedKmh,
                    autoDetectionEnabled = cfg.autoTripDetectionEnabled
                )

                // 5. Passive session trip distance & duration tracker from genuine GPS/OBD movement only
                val nowMs = System.currentTimeMillis()
                val sessionSec = ((nowMs - sessionStartTimeMs) / 1000L).coerceAtLeast(0L)
                var sessionDist = _sessionTrip.value.first
                val curLat = gps.latitude
                val curLng = gps.longitude
                if (gps.hasFix && curLat != null && curLng != null) {
                    if (lastSessionLat != null && lastSessionLng != null) {
                        val deltaM = NavigationStateEngine.haversineMeters(lastSessionLat!!, lastSessionLng!!, curLat, curLng)
                        if (deltaM in 1.5..400.0) {
                            sessionDist += deltaM / 1609.344
                        }
                    }
                    lastSessionLat = curLat
                    lastSessionLng = curLng
                } else if (tel.obdSpeedKmh != null && tel.obdSpeedKmh > 1.0) {
                    // Integrate genuine OBD-II vehicle speed over 1-second tick when GPS fix is unavailable
                    sessionDist += (tel.obdSpeedKmh * 0.621371) / 3600.0
                }
                _sessionTrip.value = sessionDist to sessionSec

                delay(1000L)
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        speechRecognizer.stopListening()
        gpsCompassEngine.stop()
        obdEngine.shutdown()
        voiceEngine.release()
    }

    companion object {
        /**
         * Single centralized speed & telemetry selector delegating to SpeedAndTelemetrySelector:
         * - Fresh valid OBD-II speed (PID 010D) is primary, unmodified.
         * - Fresh GPS speed is strictly fallback when OBD-II is unavailable or stale.
         * - RPM originates exclusively from fresh valid OBD-II PID 010C (genuine 0 valid; stale/absent null).
         */
        fun computeDriveDisplayState(
            telemetry: VehicleTelemetry,
            gps: GpsState,
            settings: CockpitSettings,
            measuredAverageMpg: Double?,
            tripDistanceMiles: Double = 0.0,
            tripDurationSec: Long = 0L,
            nowMs: Long = System.currentTimeMillis()
        ): DriveDisplayState {
            return SpeedAndTelemetrySelector.selectSpeedAndDriveDisplay(
                telemetry = telemetry,
                gps = gps,
                settings = settings,
                measuredAverageMpg = measuredAverageMpg,
                nowMs = nowMs,
                tripDistanceMiles = tripDistanceMiles,
                tripDurationSec = tripDurationSec
            )
        }
    }
}
