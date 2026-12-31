package com.kitt.hud

import android.Manifest
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.kitt.hud.data.model.CockpitDestination
import com.kitt.hud.ui.components.KittUniversalMenuOverlay
import com.kitt.hud.ui.screens.NavigationScreen
import com.kitt.hud.ui.screens.DriveScreen
import com.kitt.hud.ui.screens.EconomyScreen
import com.kitt.hud.ui.screens.MemoryScreen
import com.kitt.hud.ui.screens.ObdLinkScreen
import com.kitt.hud.ui.screens.SettingsScreen
import com.kitt.hud.ui.screens.WatchScreen
import com.kitt.hud.ui.theme.KittHudTheme
import com.kitt.hud.ui.theme.LocalKittColors
import com.kitt.hud.viewmodel.CockpitViewModel

class MainActivity : ComponentActivity() {

    private val viewModel: CockpitViewModel by viewModels()

    override fun onDestroy() {
        (application as KittCockpitApplication).googleNavigation.attachActivity(null)
        super.onDestroy()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleSharedIntent(intent)
    }

    /** Share-from-Google-Maps: a place shared to KITT HUD 7 becomes the nav destination. */
    private fun handleSharedIntent(intent: Intent?) {
        if (intent == null) return
        val shared = when (intent.action) {
            Intent.ACTION_SEND -> intent.getStringExtra(Intent.EXTRA_TEXT)
                ?: intent.getStringExtra(Intent.EXTRA_SUBJECT)
            Intent.ACTION_VIEW -> intent.dataString
            else -> null
        }
        if (!shared.isNullOrBlank()) viewModel.handleSharedDestination(shared)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        (application as KittCockpitApplication).googleNavigation.attachActivity(this)
        handleSharedIntent(intent)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.BLACK),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.BLACK)
        )
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        setContent {
            var isPortraitEntryMode by remember { mutableStateOf(false) }
            KittHudTheme {
                KittCockpitRoot(
                    viewModel = viewModel,
                    isPortraitEntryMode = isPortraitEntryMode,
                    onSetPortraitEntryMode = { portrait ->
                        isPortraitEntryMode = portrait
                        requestedOrientation = if (portrait) {
                            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                        } else {
                            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                        }
                    }
                )
            }
        }
    }

    override fun onStart() {
        super.onStart()
        viewModel.startSensors()
    }

    override fun onStop() {
        super.onStop()
        viewModel.stopSensors()
    }
}

@Composable
fun KittCockpitRoot(
    viewModel: CockpitViewModel,
    isPortraitEntryMode: Boolean = false,
    onSetPortraitEntryMode: (Boolean) -> Unit = {}
) {
    val context = LocalContext.current
    val colors = LocalKittColors.current

    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val destination by viewModel.currentDestination.collectAsStateWithLifecycle()
    val driveDisplay by viewModel.driveDisplay.collectAsStateWithLifecycle()
    val telemetry by viewModel.telemetry.collectAsStateWithLifecycle()
    val obdDiagnostics by viewModel.obdDiagnostics.collectAsStateWithLifecycle()
    val pairedDevices by viewModel.pairedDevices.collectAsStateWithLifecycle()
    val hasBtPermission by viewModel.hasBtPermission.collectAsStateWithLifecycle()
    val gpsState by viewModel.gpsState.collectAsStateWithLifecycle()
    val compassState by viewModel.compassState.collectAsStateWithLifecycle()
    val voiceState by viewModel.voiceState.collectAsStateWithLifecycle()
    val navState by viewModel.navState.collectAsStateWithLifecycle()
    val navSession by viewModel.navSession.collectAsStateWithLifecycle()
    val navDiagnostics by viewModel.navDiagnostics.collectAsStateWithLifecycle()
    val laneState by viewModel.laneVisionState.collectAsStateWithLifecycle()
    val watchState by viewModel.watchState.collectAsStateWithLifecycle()
    val activeJourney by viewModel.activeJourney.collectAsStateWithLifecycle()
    val journeyDiagnostics by viewModel.journeyDiagnostics.collectAsStateWithLifecycle()
    val journeys by viewModel.journeys.collectAsStateWithLifecycle()
    val journeySummaries by viewModel.journeySummaries.collectAsStateWithLifecycle()
    val selectedJourneyId by viewModel.selectedJourneyId.collectAsStateWithLifecycle()
    val selectedJourneyPoints by viewModel.selectedJourneyPoints.collectAsStateWithLifecycle()
    val recordedVideos by viewModel.recordedVideos.collectAsStateWithLifecycle()
    val fuelEntries by viewModel.fuelEntries.collectAsStateWithLifecycle()
    val fuelPriceHistory by viewModel.fuelPriceHistory.collectAsStateWithLifecycle()
    val fuelSummary by viewModel.fuelSummary.collectAsStateWithLifecycle()
    val refuelPrompt by viewModel.refuelPrompt.collectAsStateWithLifecycle()

    var menuOpen by remember { mutableStateOf(false) }

    // Request foreground location + Android 12+ Bluetooth Classic permissions on launch so paired Veepeak VP11 can auto-connect
    val startupPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        viewModel.onPermissionsUpdated()
    }

    // Request microphone permission contextually when user taps K.I.T.T. Voice Recognition
    val audioPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            viewModel.startVoiceRecognition()
        }
    }

    fun tripMessage(message: String) {
        android.widget.Toast.makeText(context, message, android.widget.Toast.LENGTH_LONG).show()
    }

    fun beginTrip() {
        val manager = context.getSystemService(android.location.LocationManager::class.java)
        when {
            activeJourney.isRecordingJourney -> Unit
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED ->
                tripMessage("Allow precise location in App info → Permissions → Location, then tap TRIP.")
            manager?.isProviderEnabled(android.location.LocationManager.GPS_PROVIDER) != true ->
                tripMessage("Turn on phone Location, then tap TRIP again.")
            else -> viewModel.startJourneyRecording()
        }
    }

    val notifPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { beginTrip() }

    fun requestTripStart() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        else beginTrip()
    }

    val tripLocationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        viewModel.onPermissionsUpdated()
        if (grants[Manifest.permission.ACCESS_FINE_LOCATION] == true) requestTripStart()
        else tripMessage("Trip not started. Allow precise location for GPS recording.")
    }
    val toggleJourneyWithNotificationCheck: () -> Unit = {
        when {
            activeJourney.isRecordingJourney -> viewModel.stopJourneyRecording()
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED ->
                tripLocationLauncher.launch(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION))
            else -> requestTripStart()
        }
    }
    LaunchedEffect(journeyDiagnostics.lastError) {
        journeyDiagnostics.lastError?.let { tripMessage(it) }
    }

    LaunchedEffect(Unit) {
        val needed = mutableListOf<String>()
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            needed.add(Manifest.permission.ACCESS_FINE_LOCATION)
            needed.add(Manifest.permission.ACCESS_COARSE_LOCATION)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
                needed.add(Manifest.permission.BLUETOOTH_CONNECT)
            }
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_SCAN) != PackageManager.PERMISSION_GRANTED) {
                needed.add(Manifest.permission.BLUETOOTH_SCAN)
            }
        }
        if (needed.isNotEmpty()) {
            startupPermLauncher.launch(needed.toTypedArray())
        } else {
            viewModel.onPermissionsUpdated()
        }
    }

    // MEMORY rotates to portrait (Roy, 2026-12-31: journeys/route maps/videos as one
    // scrollable list); every other screen returns to landscape, except AR NAVIGATION
    // portrait entry mode which manages its own orientation.
    LaunchedEffect(destination) {
        when {
            destination == CockpitDestination.MEMORY -> onSetPortraitEntryMode(true)
            destination != CockpitDestination.NAVIGATION && isPortraitEntryMode ->
                onSetPortraitEntryMode(false)
        }
    }

    // Back navigation handling for secondary screens and universal drawer
    BackHandler(enabled = menuOpen || destination != CockpitDestination.DRIVE) {
        if (menuOpen) {
            menuOpen = false
        } else {
            if (isPortraitEntryMode) onSetPortraitEntryMode(false)
            viewModel.navigateTo(CockpitDestination.DRIVE)
        }
    }

    val triggerVoiceCommand = {
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            viewModel.startVoiceRecognition()
        } else {
            audioPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    val isVehicleMoving = (telemetry.obdSpeedKmh ?: gpsState.speedKmh ?: 0.0) > 6.0

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .windowInsetsPadding(WindowInsets.safeDrawing)
    ) {
        when (destination) {
            CockpitDestination.DRIVE -> DriveScreen(
                driveDisplay = driveDisplay,
                telemetry = telemetry,
                obdDiagnostics = obdDiagnostics,
                gpsState = gpsState,
                compassState = compassState,
                voiceState = voiceState,
                navState = navState,
                activeJourney = activeJourney,
                settings = settings,
                onOpenMenu = { menuOpen = true },
                onToggleGaugeMode = viewModel::toggleGaugeMode,
                onToggleSpeedUnit = viewModel::toggleSpeedUnit,
                onToggleMute = viewModel::toggleMute,
                onCycleTurquoiseMode = viewModel::cycleTurquoiseDisplayMode,
                onVoiceCommandTap = triggerVoiceCommand,
                onAutoCruiseTap = viewModel::onAutoCruisePressed,
                onNormalCruiseTap = viewModel::onNormalCruisePressed,
                onPursuitTap = viewModel::onPursuitPressed,
                onOpenObdLink = { viewModel.navigateTo(CockpitDestination.LINK) },
                onOpenNav = { viewModel.navigateTo(CockpitDestination.NAVIGATION) }
            )

            CockpitDestination.NAVIGATION -> NavigationScreen(
                settings = settings,
                driveDisplay = driveDisplay,
                gpsState = gpsState,
                navState = navState,
                session = navSession,
                searchRepo = viewModel.placeSearch,
                history = viewModel.placeHistory,
                onPreviewRoute = viewModel::previewOfflineRoute,
                onStartNavigation = viewModel::startOfflineNavigation,
                onStopNavigation = viewModel::stopOfflineNavigation,
                onCameraHealthChanged = viewModel::setCameraHealthy,
                onOpenMenu = { menuOpen = true },
                activeJourney = activeJourney,
                onToggleTrip = toggleJourneyWithNotificationCheck,
                onOpenTripMap = { viewModel.navigateTo(CockpitDestination.MEMORY) },
                onCreateVideoFile = viewModel::createNextVideoFile,
                onVideoRecordingChanged = viewModel::onVideoRecordingChanged,
                onSetArEngine = { engine -> viewModel.updateSettings { it.copy(arEngine = engine) } }
            )
            CockpitDestination.LINK -> ObdLinkScreen(
                diagnostics = obdDiagnostics,
                telemetry = telemetry,
                gpsState = gpsState,
                driveDisplay = driveDisplay,
                pairedDevices = pairedDevices,
                hasBtPermission = hasBtPermission,
                savedDeviceName = settings.lastObdName,
                savedDeviceAddress = settings.lastObdAddress,
                unit = settings.speedUnit,
                onRefreshDevices = viewModel::onPermissionsUpdated,
                onQuickConnect = viewModel::quickConnectObd,
                onConnectDevice = viewModel::connectObdDevice,
                onDisconnect = viewModel::disconnectObd,
                onReconnect = viewModel::reconnectObd,
                onOpenMenu = { menuOpen = true }
            )

            CockpitDestination.ECONOMY -> EconomyScreen(
                settings = settings,
                telemetry = telemetry,
                summary = fuelSummary,
                entries = fuelEntries,
                priceHistory = fuelPriceHistory,
                refuelPrompt = refuelPrompt,
                onLogFillUp = viewModel::logFuelFillUp,
                onLogObservedPrice = viewModel::logObservedFuelPrice,
                onConfirmCashback = viewModel::confirmUpsideCashback,
                onDeleteEntry = viewModel::deleteFuelEntry,
                onDismissRefuelPrompt = viewModel::dismissRefuelPrompt,
                onOpenMenu = { menuOpen = true }
            )

            CockpitDestination.MEMORY -> MemoryScreen(
                activeJourney = activeJourney,
                journeyDiagnostics = journeyDiagnostics,
                journeys = journeys,
                journeySummaries = journeySummaries,
                selectedJourneyId = selectedJourneyId,
                selectedJourneyPoints = selectedJourneyPoints,
                videos = recordedVideos,
                watchState = watchState,
                unit = settings.speedUnit,
                autoTripDetectionEnabled = settings.autoTripDetectionEnabled,
                onSelectJourney = viewModel::selectJourney,
                onToggleJourneyRecording = toggleJourneyWithNotificationCheck,
                onToggleAutoTripDetection = viewModel::toggleAutoTripDetection,
                onExportJourneyCsv = { journey ->
                    viewModel.exportJourneyCsv(journey) { intent ->
                        context.startActivity(Intent.createChooser(intent, "Share Journey CSV"))
                    }
                },
                onExportJourneyGpx = { journey ->
                    viewModel.exportJourneyGpx(journey) { intent ->
                        context.startActivity(Intent.createChooser(intent, "Share Journey GPX"))
                    }
                },
                onOpenVisionForVideo = { viewModel.navigateTo(CockpitDestination.NAVIGATION) },
                onShareVideo = { file ->
                    viewModel.createShareVideoIntent(file)?.let { intent ->
                        context.startActivity(Intent.createChooser(intent, "Share K.I.T.T. Video"))
                    }
                },
                onDeleteVideo = viewModel::deleteVideoFile,
                onDeleteJourney = viewModel::deleteJourney,
                onOpenMenu = { menuOpen = true }
            )

            CockpitDestination.WATCH -> WatchScreen(
                watchState = watchState,
                telemetry = telemetry,
                obdDiagnostics = obdDiagnostics,
                gpsState = gpsState,
                settings = settings,
                onOpenMenu = { menuOpen = true }
            )

            CockpitDestination.SETTINGS -> SettingsScreen(
                settings = settings,
                isVehicleMoving = isVehicleMoving,
                onUpdateSettings = viewModel::updateSettings,
                onUpdateTelemetrySlot = viewModel::updateTelemetrySlot,
                onResetTelemetrySlots = viewModel::resetTelemetrySlots,
                onTestVoice = viewModel::testVoiceAnnouncement,
                onOpenMenu = { menuOpen = true }
            )
        }

        if (menuOpen) {
            KittUniversalMenuOverlay(
                currentDestination = destination,
                settings = settings,
                onSelectDestination = { viewModel.navigateTo(it) },
                onToggleGaugeMode = viewModel::toggleGaugeMode,
                onToggleSpeedUnit = viewModel::toggleSpeedUnit,
                onToggleMute = viewModel::toggleMute,
                onDismiss = { menuOpen = false }
            )
        }
    }
}
