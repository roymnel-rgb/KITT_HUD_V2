package com.kitt.hud.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.hardware.GeomagneticField
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.core.CameraSelector
import androidx.camera.view.PreviewView
import androidx.camera.video.Recorder
import androidx.camera.video.VideoCapture
import com.kitt.hud.data.model.ActiveJourneyState
import com.kitt.hud.engine.vision.DashcamRecorder
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.Map
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.File
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.kitt.hud.data.model.CockpitSettings
import com.kitt.hud.data.model.DriveDisplayState
import com.kitt.hud.data.model.GpsState
import com.kitt.hud.data.model.NavState
import com.kitt.hud.data.model.SpeedUnit
import com.kitt.hud.engine.ar.ArCoreFrameResult
import com.kitt.hud.engine.ar.ArFallbackPolicy
import com.kitt.hud.engine.ar.ArSource
import com.kitt.hud.engine.ar.SigningCheck
import com.kitt.hud.ui.components.ArDiagnostics
import com.kitt.hud.ui.components.ArDiagnosticsPanel
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import com.kitt.hud.engine.ar.ArCoreSupport
import com.kitt.hud.engine.ar.DevicePose
import com.kitt.hud.engine.ar.DevicePoseSensor
import com.kitt.hud.engine.ar.GeospatialArView
import com.kitt.hud.engine.ar.SensorHeadingCorrector
import com.kitt.hud.engine.route.ArRoutePlanner
import com.kitt.hud.engine.route.LatLng
import com.kitt.hud.engine.route.NavSession
import com.kitt.hud.engine.route.NavStateMapper
import com.kitt.hud.engine.route.NavStatus
import com.kitt.hud.engine.route.ViewWindow
import com.kitt.hud.engine.search.Place
import com.kitt.hud.engine.search.PlaceHistory
import com.kitt.hud.engine.search.PlaceSearchRepository
import com.kitt.hud.engine.vision.CameraCoordinateMapper
import com.kitt.hud.engine.vision.CameraCropConfig
import com.kitt.hud.ui.components.ArManeuverBadge
import com.kitt.hud.ui.components.ArMarkerCanvas
import com.kitt.hud.ui.components.ArReferenceCards
import com.kitt.hud.ui.components.ArHudStrip
import com.kitt.hud.ui.components.NavSearchPanel
import com.kitt.hud.ui.components.SensorArOverlay
import kotlin.math.floor
import kotlin.math.roundToInt

private val NavCyan = Color(0xFF38C8FF)
private val NavPanel = Color(0xE6070B10)

/**
 * NAVIGATION: an AR-style Google Maps. Search any address, street or place, preview the route,
 * then drive with route chevrons painted on the live camera view. Routing is fully on-device
 * (Valhalla). AR uses ARCore Geospatial when available and falls back to a sensor-based
 * projection otherwise, so it still works with no network and no ARCore.
 */
@Composable
fun NavigationScreen(
    settings: CockpitSettings,
    driveDisplay: DriveDisplayState,
    gpsState: GpsState,
    navState: NavState,
    session: NavSession,
    searchRepo: PlaceSearchRepository,
    history: PlaceHistory,
    onPreviewRoute: (Place) -> Unit,
    onStartNavigation: () -> Unit,
    onStopNavigation: () -> Unit,
    onCameraHealthChanged: (Boolean) -> Unit,
    onOpenMenu: () -> Unit,
    activeJourney: ActiveJourneyState = ActiveJourneyState(),
    onToggleTrip: () -> Unit = {},
    onOpenTripMap: () -> Unit = {},
    onCreateVideoFile: () -> File = { File("") },
    onVideoRecordingChanged: (Boolean, String?) -> Unit = { _, _ -> },
    onSetArEngine: (String) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val view = LocalView.current

    var hasCamera by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
    }
    val cameraPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        hasCamera = it
        onCameraHealthChanged(it)
    }

    var hasLocation by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED)
    }
    val locationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { hasLocation = it }
    var showDiagnostics by remember { mutableStateOf(false) }

    var showSearch by remember { mutableStateOf(false) }
    // Typing an address is easier upright: flip to portrait while the search panel is open, then back to landscape.
    DisposableEffect(showSearch) {
        val activity = generateSequence(context) { (it as? android.content.ContextWrapper)?.baseContext }
            .filterIsInstance<android.app.Activity>().firstOrNull()
        if (showSearch) activity?.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        onDispose {
            activity?.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
    }

    // ---- AR engine selection: ARCore Geospatial when usable, else sensor projection ----
    val preferArCore = settings.arEngine != "SENSOR"
    var arCoreBroken by remember { mutableStateOf(false) }
    // Google Play Services for AR is a separate Play Store install; re-check whenever the user returns
    // (e.g. from the Play Store) and while Google is still working out the answer.
    var arAvailability by remember { mutableStateOf(ArCoreSupport.availability(context)) }
    val arCoreUsable = arAvailability == "SUPPORTED_INSTALLED"
    var arInstallPrompted by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    fun findActivity(): Activity? {
        var c: Context? = context
        while (c is ContextWrapper && c !is Activity) c = c.baseContext
        return c as? Activity
    }
    DisposableEffect(lifecycleOwner) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e ->
            if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) arAvailability = ArCoreSupport.availability(context)
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }
    LaunchedEffect(arAvailability) {
        if (arAvailability == "UNKNOWN_CHECKING" || arAvailability == "UNKNOWN_ERROR" || arAvailability == "UNKNOWN_TIMED_OUT") {
            kotlinx.coroutines.delay(1500)
            arAvailability = ArCoreSupport.availability(context)
        }
    }
    // First visit with ARCore missing or outdated: offer the Play Store install straight away.
    LaunchedEffect(arAvailability, hasCamera, preferArCore) {
        val needsInstall = arAvailability == "SUPPORTED_NOT_INSTALLED" || arAvailability == "SUPPORTED_APK_TOO_OLD"
        if (needsInstall && hasCamera && preferArCore && !arInstallPrompted) {
            arInstallPrompted = true
            findActivity()?.let { ArCoreSupport.requestInstall(it) }
        }
    }

    // ---- Dashcam: CameraX owns the camera while recording, so ARCore pauses (sensor AR continues) ----
    val dashcam = remember { DashcamRecorder(context) }
    val dashcamCropper = remember { com.kitt.hud.engine.vision.DashcamCropper(context) }
    val videoCapture = remember(settings.dashcamQuality) { dashcam.createVideoCapture(settings.dashcamQuality) }
    var dashcamOn by remember { mutableStateOf(false) }
    var cameraBound by remember { mutableStateOf(false) }
    var dashcamNote by remember { mutableStateOf("") }
    var micDenied by remember { mutableStateOf(false) }
    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        micDenied = !granted
        dashcamOn = true
    }
    // ARCore stays on while recording: the AR renderer records its own camera frames (cropped like the screen).
    val useArCore = hasCamera && preferArCore && arCoreUsable && !arCoreBroken
    val arRecorder = remember { com.kitt.hud.engine.ar.ArVideoRecorderController() }

    LaunchedEffect(useArCore) { if (useArCore) cameraBound = false }

    var arResult by remember { mutableStateOf(ArCoreFrameResult()) }
    val arReady = useArCore && arResult.sessionState == "RUNNING" && arResult.frames > 0

    // Record loop: one MP4 per segment so a crash or full storage never loses a whole drive.
    LaunchedEffect(dashcamOn, cameraBound, useArCore, arReady) {
        if (!dashcamOn) return@LaunchedEffect
        if (useArCore && !arReady) return@LaunchedEffect
        if (!useArCore && !cameraBound) return@LaunchedEffect
        val withAudio = settings.dashcamAudioEnabled && !micDenied &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        var firstSegment = true
        var arFile: java.io.File? = null
        try {
            while (isActive && useArCore) {
                val file = onCreateVideoFile()
                arFile = file
                arRecorder.start(file, withAudio)
                var waited = 0
                while (!arRecorder.isRecording && arRecorder.lastError == null && waited < 4000) { delay(100); waited += 100 }
                if (!arRecorder.isRecording) {
                    dashcamNote = "DASHCAM COULD NOT START: ${arRecorder.lastError ?: "AR NOT READY"}"
                    arRecorder.stop()
                    arFile = null
                    dashcamOn = false
                    break
                }
                if (firstSegment) onVideoRecordingChanged(true, file.absolutePath)
                firstSegment = false
                dashcamNote = if (withAudio) "" else "RECORDING WITHOUT AUDIO"
                delay(settings.dashcamSegmentMinutes.coerceIn(1, 30) * 60_000L)
                arRecorder.stop()
                var w = 0
                while (arRecorder.isRecording && w < 6000) { delay(100); w += 100 }
                onVideoRecordingChanged(false, file.absolutePath)
                arFile = null
                arRecorder.lastError?.let { dashcamNote = "CLIP PROBLEM: $it" }
                delay(300L)
            }
            while (isActive && !useArCore) {
                val file = onCreateVideoFile()
                val started = dashcam.start(videoCapture, file, withAudio) { code ->
                    onVideoRecordingChanged(false, file.absolutePath)
                    if (code != 0) dashcamNote = "DASHCAM STOPPED (CODE $code)"
                    else {
                        // Recorded video is the full camera image; trim it to what the screen showed (mount cropped out).
                        val cfg = CameraCropConfig(settings.cropLeft, settings.cropRight, settings.cropTop, settings.cropBottom, settings.cameraZoom)
                        val dm = context.resources.displayMetrics
                        val aspect = maxOf(dm.widthPixels, dm.heightPixels).toFloat() / minOf(dm.widthPixels, dm.heightPixels)
                        dashcamCropper.cropInPlace(file, cfg, aspect) { ok ->
                            if (!ok) dashcamNote = "CLIP SAVED UNCROPPED"
                        }
                    }
                }
                if (!started) { dashcamNote = "DASHCAM COULD NOT START"; dashcamOn = false; break }
                if (firstSegment) onVideoRecordingChanged(true, file.absolutePath)
                firstSegment = false
                dashcamNote = if (withAudio) "" else "RECORDING WITHOUT AUDIO"
                delay(settings.dashcamSegmentMinutes.coerceIn(1, 30) * 60_000L)
                dashcam.stop()
                delay(900L)
            }
        } finally {
            withContext(NonCancellable) {
                arRecorder.stop()
                var w = 0
                while (arRecorder.isRecording && w < 6000) { delay(100); w += 100 }
                arFile?.let { onVideoRecordingChanged(false, it.absolutePath) }
                dashcam.stop()
            }
        }
    }

    // Optionally start/stop the dashcam together with the trip logger (Settings).
    LaunchedEffect(activeJourney.isRecordingJourney) {
        if (settings.dashcamWithTrip) {
            if (activeJourney.isRecordingJourney && hasCamera) dashcamOn = true
            if (!activeJourney.isRecordingJourney) dashcamOn = false
        }
    }

    // After a trip ends, offer to open its route map.
    var wasRecordingTrip by remember { mutableStateOf(activeJourney.isRecordingJourney) }
    var tripJustSaved by remember { mutableStateOf(false) }
    LaunchedEffect(activeJourney.isRecordingJourney) {
        if (wasRecordingTrip && !activeJourney.isRecordingJourney) tripJustSaved = true
        if (activeJourney.isRecordingJourney) tripJustSaved = false
        wasRecordingTrip = activeJourney.isRecordingJourney
    }
    var nowMs by remember { mutableStateOf(System.currentTimeMillis()) }
    val arStartMs = remember(useArCore) { System.currentTimeMillis() }
    LaunchedEffect(useArCore) {
        while (useArCore) { nowMs = System.currentTimeMillis(); kotlinx.coroutines.delay(1000) }
    }
    // Geospatial drives the arrows only while authorised, tracking and accurate; otherwise GPS+compass+pitch.
    val prevArSource = remember { mutableStateOf<ArSource?>(null) }
    val arDecision = ArFallbackPolicy.decide(
        locationGranted = hasLocation,
        earthState = arResult.earthState,
        earthTracking = arResult.earthTracking,
        horizontalAccuracyM = arResult.horizontalAccuracyM,
        headingAccuracyDeg = arResult.headingAccuracyDeg,
        elapsedMs = nowMs - arStartMs,
        previous = prevArSource.value
    )
    SideEffect { prevArSource.value = arDecision.source }

    val window = remember(settings.cameraZoom, settings.cropLeft, settings.cropRight, settings.cropTop, settings.cropBottom) {
        ViewWindow.from(settings.cameraZoom, settings.cropLeft, settings.cropRight, settings.cropTop, settings.cropBottom)
    }

    // ---- Sensor pose (only needed when ARCore is not driving the camera) ----
    val poseState = remember { mutableStateOf<DevicePose?>(null) }
    val poseSensor = remember { DevicePoseSensor(context) { view.display?.rotation ?: 0 } }
    DisposableEffect(hasCamera) {
        if (hasCamera && poseSensor.isAvailable) {
            poseSensor.onPose = { poseState.value = it }
            poseSensor.start()
        }
        onDispose { poseSensor.stop(); poseSensor.onPose = null }
    }
    val gpsLatLng = if (gpsState.hasFix && gpsState.latitude != null && gpsState.longitude != null) {
        LatLng(gpsState.latitude, gpsState.longitude)
    } else null
    LaunchedEffect(gpsLatLng?.lat?.times(100)?.roundToInt(), gpsLatLng?.lng?.times(100)?.roundToInt()) {
        gpsLatLng?.let {
            poseSensor.declinationDeg = GeomagneticField(it.lat.toFloat(), it.lng.toFloat(), 0f, System.currentTimeMillis()).declination
        }
    }

    val route = session.route
    val showRoute = route != null && session.status in setOf(NavStatus.PREVIEW, NavStatus.NAVIGATING, NavStatus.REROUTING, NavStatus.ARRIVED)
    val progressM = session.progress?.progressM ?: 0.0
    val camPos = session.progress?.snapped ?: gpsLatLng
    // Sensor-AR heading correction: learn mount/magnetic offset vs GPS course on straights,
    // freeze it through turns. (ARCore mode has its own corrector inside the session.)
    val headingCorrector = remember { SensorHeadingCorrector() }
    var headingCorrectionDeg by remember { mutableStateOf(0.0) }
    LaunchedEffect(gpsState.lastFixEpochMs) {
        headingCorrector.add(
            deviceHeadingDeg = poseState.value?.headingDeg,
            gpsBearingDeg = gpsState.bearingDeg?.toDouble(),
            speedMps = gpsState.speedKmh?.let { it / 3.6 }
        )
        headingCorrectionDeg = headingCorrector.correctionDeg
    }
    // GPS fixes lag the car, worst in turns: extrapolate the sensor camera a touch forward.
    val sensorCamPos = run {
        val base = camPos
        val speedMps = gpsState.speedKmh?.let { it / 3.6 } ?: 0.0
        val bearing = gpsState.bearingDeg?.toDouble()
        if (base != null && bearing != null && speedMps > 3.0) {
            com.kitt.hud.engine.route.GeoMath.destination(base, bearing, (speedMps * 0.6).coerceAtMost(8.0))
        } else base
    }
    // Sensor mode re-plans every metre; ARCore mode only when the window moves 4 m (anchors are costly).
    val sensorTargets = remember(route, progressM.roundToInt(), showRoute) {
        if (showRoute && route != null) ArRoutePlanner.chevronsAhead(route, progressM, 5.0, 80.0, 8.0) else emptyList()
    }
    val arCoreTargets = remember(route, floor(progressM / 4.0), showRoute) {
        if (showRoute && route != null) ArRoutePlanner.chevronsAhead(route, floor(progressM / 4.0) * 4.0, 5.0, 75.0, 10.0) else emptyList()
    }

    Box(modifier = modifier.fillMaxSize().background(Color.Black).testTag("navigation_screen")) {

        // 1) Camera + AR layer
        if (!hasCamera) {
            Column(
                Modifier.fillMaxSize().padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text("CAMERA ACCESS NEEDED FOR AR NAVIGATION", color = Color.White, fontWeight = FontWeight.Bold)
                Text(
                    "GRANT CAMERA", color = NavCyan, fontWeight = FontWeight.ExtraBold,
                    modifier = Modifier.padding(top = 12.dp).clickable { cameraPermission.launch(Manifest.permission.CAMERA) }
                )
            }
        } else if (useArCore) {
            GeospatialArView(
                targets = arCoreTargets,
                window = window,
                onResult = {
                    arResult = it
                    // Only a dead session disables ARCore; authorization/tracking problems fall back live.
                    if (it.sessionState == "FAILED") arCoreBroken = true
                },
                modifier = Modifier.fillMaxSize().clipToBounds(),
                recorder = arRecorder,
                carPos = session.progress?.snapped ?: gpsLatLng,
                gpsBearingDeg = gpsState.bearingDeg?.toDouble(),
                gpsSpeedMps = gpsState.speedKmh?.let { it / 3.6 }
            )
            if (arDecision.source == ArSource.GEOSPATIAL) {
                ArMarkerCanvas(arResult.markers)
            } else {
                SensorArOverlay(poseState, sensorCamPos, sensorTargets, window, headingCorrectionDeg)
            }
        } else {
            val cropConfig = remember(settings.cropLeft, settings.cropRight, settings.cropTop, settings.cropBottom, settings.cameraZoom) {
                CameraCropConfig(settings.cropLeft, settings.cropRight, settings.cropTop, settings.cropBottom, settings.cameraZoom)
            }
            Box(Modifier.fillMaxSize().clipToBounds()) {
                AndroidView(
                    factory = { ctx ->
                        val previewView = PreviewView(ctx).apply { scaleType = PreviewView.ScaleType.FILL_CENTER }
                        val future = ProcessCameraProvider.getInstance(ctx)
                        future.addListener({
                            runCatching {
                                val provider = future.get()
                                val preview = Preview.Builder().build().also { it.surfaceProvider = previewView.surfaceProvider }
                                provider.unbindAll()
                                val cam = provider.bindToLifecycle(lifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, preview, videoCapture)
                                val z = cam.cameraInfo.zoomState.value
                                cam.cameraControl.setZoomRatio(
                                    CameraCoordinateMapper.clampZoomRatio(settings.cameraZoom, z?.minZoomRatio ?: 1f, z?.maxZoomRatio ?: 5f)
                                )
                                cameraBound = true
                                onCameraHealthChanged(true)
                            }.onFailure { cameraBound = false; onCameraHealthChanged(false) }
                        }, ContextCompat.getMainExecutor(ctx))
                        previewView
                    },
                    modifier = Modifier.fillMaxSize().graphicsLayer {
                        val tf = CameraCoordinateMapper.computePreviewTransform(size.width, size.height, cropConfig)
                        scaleX = tf.scaleX; scaleY = tf.scaleY
                        translationX = tf.translationX; translationY = tf.translationY
                    }
                )
                SensorArOverlay(poseState, sensorCamPos, sensorTargets, window, headingCorrectionDeg)
            }
        }

        // 2) Top bar: menu, search pill, AR status
        Row(
            Modifier.fillMaxWidth().padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            IconButton(
                onClick = onOpenMenu,
                modifier = Modifier.background(NavPanel, RoundedCornerShape(12.dp)).testTag("nav_menu_button")
            ) { Icon(Icons.Filled.Menu, contentDescription = "Menu", tint = Color.White) }

            Row(
                modifier = Modifier
                    .weight(1f)
                    .background(NavPanel, RoundedCornerShape(24.dp))
                    .border(BorderStroke(1.dp, NavCyan.copy(alpha = 0.5f)), RoundedCornerShape(24.dp))
                    .clickable { showSearch = true }
                    .padding(horizontal = 16.dp, vertical = 12.dp)
                    .testTag("nav_search_pill"),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Filled.Search, contentDescription = null, tint = NavCyan, modifier = Modifier.size(20.dp))
                Text(
                    text = session.destination?.name ?: "Search here",
                    color = if (session.destination != null) Color.White else Color(0xFF93A1AE),
                    fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = 10.dp)
                )
            }

            val arLabel = when {
                !hasCamera -> "NO CAMERA"
                dashcamOn && !useArCore -> "SENSOR AR (DASHCAM ACTIVE)"
                useArCore && arDecision.source == ArSource.GEOSPATIAL -> arResult.status
                useArCore -> "SENSOR AR · ${arDecision.reason}"
                preferArCore && (arAvailability == "SUPPORTED_NOT_INSTALLED" || arAvailability == "SUPPORTED_APK_TOO_OLD") ->
                    "SENSOR AR · TAP TO INSTALL GOOGLE AR"
                preferArCore && arAvailability.startsWith("UNSUPPORTED") -> "SENSOR AR (PHONE NOT ARCORE-CAPABLE)"
                preferArCore && !arCoreUsable -> "SENSOR AR (CHECKING ARCORE…)"
                preferArCore && arCoreBroken -> "SENSOR AR (ARCORE FAILED)"
                else -> "SENSOR AR"
            }
            Text(
                text = arLabel,
                color = if (useArCore && arDecision.source == ArSource.GEOSPATIAL && arResult.trackingGood) Color(0xFF3DFF8A) else Color(0xFFFFC857),
                fontSize = 10.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .background(NavPanel, RoundedCornerShape(10.dp))
                    .clickable {
                        if (preferArCore && (arAvailability == "SUPPORTED_NOT_INSTALLED" || arAvailability == "SUPPORTED_APK_TOO_OLD")) {
                            findActivity()?.let { ArCoreSupport.requestInstall(it) }
                        } else showDiagnostics = true
                    }
                    .padding(horizontal = 10.dp, vertical = 8.dp)
                    .testTag("nav_ar_engine_chip")
            )
        }

        // 2a) Reference-look HUD: destination/maneuver cards top-left, maneuver badge top-right.
        if (showRoute) {
            ArReferenceCards(
                navState = navState,
                modifier = Modifier.align(Alignment.TopStart).padding(top = 76.dp, start = 12.dp)
            )
            ArManeuverBadge(
                navState = navState,
                modifier = Modifier.align(Alignment.TopEnd).padding(top = 76.dp, end = 12.dp)
            )
        }

        // 3) Bottom area by trip state
        Column(
            Modifier.align(Alignment.BottomCenter).padding(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {

            if (route == null && session.message.isNotBlank() &&
                (session.status == NavStatus.PREVIEW || session.status == NavStatus.NAVIGATING)) {
                StatusChip(session.message, Color(0xFFFFC857))
            }
            when (session.status) {
                NavStatus.CALCULATING, NavStatus.REROUTING ->
                    StatusChip(session.message.ifBlank { "CALCULATING ROUTE" })
                NavStatus.ERROR -> StatusChip(session.message.ifBlank { "ROUTE FAILED" }, Color(0xFFFF6B6B))
                NavStatus.PREVIEW -> if (route != null) {
                    Row(
                        Modifier
                            .background(NavPanel, RoundedCornerShape(16.dp))
                            .border(BorderStroke(1.dp, NavCyan.copy(alpha = 0.55f)), RoundedCornerShape(16.dp))
                            .padding(horizontal = 18.dp, vertical = 12.dp)
                            .testTag("nav_route_preview"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(18.dp)
                    ) {
                        Column {
                            Text(
                                NavStateMapper.durationText(route.timeSec),
                                color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.ExtraBold
                            )
                            Text(
                                NavStateMapper.distanceText(route.lengthM, settings.speedUnit == SpeedUnit.KMH) + " · " + route.destinationName,
                                color = Color(0xFF93A1AE), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
                            )
                        }
                        PillButton("CANCEL", Color(0xFF1A2430), Color.White, "nav_cancel") { onStopNavigation() }
                        PillButton("START", NavCyan, Color.Black, "nav_start") { onStartNavigation() }
                    }
                }
                NavStatus.NAVIGATING -> Unit
                NavStatus.ARRIVED -> {
                    StatusChip("YOU HAVE ARRIVED")
                    PillButton("DONE", NavCyan, Color.Black, "nav_done") { onStopNavigation() }
                }
                NavStatus.IDLE -> Unit
            }
        }

        // 3a) Route readout while navigating sits at the TOP (over the sky) so the road at the bottom stays clear for AR arrows.
        if (session.status == NavStatus.NAVIGATING) {
            Column(
                Modifier.align(Alignment.TopCenter).padding(top = 84.dp, start = 12.dp, end = 96.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                    val kmh = settings.speedUnit == SpeedUnit.KMH
                    val limit = session.speedLimitKmh?.let { if (kmh) it else (it * 0.621371).roundToInt() }
                    if (useArCore && arDecision.source == ArSource.GEOSPATIAL && arResult.markers.isEmpty()) {
                        // Say why no arrows are drawn so the driver knows what to change.
                        val why = when {
                            arResult.targetCount == 0 -> "NO ROUTE LINE AHEAD TO DRAW"
                            arResult.anchorsTracking == 0 -> "ARROWS WAITING FOR LOCATION LOCK" +
                                (arResult.horizontalAccuracyM?.let { " (±%.0f m)".format(it) } ?: "")
                            else -> arResult.offscreenHint ?: "AIM AT THE ROAD AHEAD (${arResult.anchorsTracking} ARROWS OUT OF VIEW)"
                        }
                        StatusChip(why, Color(0xFFFFC857))
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        ArHudStrip(
                            navState = navState,
                            speedText = driveDisplay.speedDisplayValue?.toString() ?: "--",
                            speedUnit = settings.speedUnit.label,
                            speedLimit = limit
                        )
                        PillButton("END", Color(0xFFB3261E), Color.White, "nav_end") { onStopNavigation() }
                    }
                            }
        }

        // 3b) Trip + dashcam controls (right edge) and live trip readout
        Column(
            Modifier.align(Alignment.CenterEnd).padding(end = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            val tripOn = activeJourney.isRecordingJourney
            CircleControl(
                icon = if (tripOn) Icons.Filled.Stop else Icons.Filled.FiberManualRecord,
                label = if (tripOn) "STOP TRIP" else "REC TRIP",
                bg = if (tripOn) Color(0xFFB3261E) else Color(0xCC1A2430),
                tint = if (tripOn) Color.White else Color(0xFFFF4D4D),
                tag = "nav_trip_record"
            ) { onToggleTrip() }
            CircleControl(
                icon = if (dashcamOn) Icons.Filled.Stop else Icons.Filled.Videocam,
                label = if (dashcamOn) "STOP CAM" else "DASHCAM",
                bg = if (dashcamOn) Color(0xFFB3261E) else Color(0xCC1A2430),
                tint = if (dashcamOn) Color.White else NavCyan,
                tag = "nav_dashcam_toggle"
            ) {
                if (dashcamOn) dashcamOn = false
                else if (settings.dashcamAudioEnabled &&
                    ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED
                ) micPermission.launch(Manifest.permission.RECORD_AUDIO)
                else dashcamOn = true
            }
        }
        if (activeJourney.isRecordingJourney || dashcamOn || dashcamNote.isNotBlank() || tripJustSaved) {
            Column(
                Modifier.align(Alignment.TopCenter).padding(top = 72.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (activeJourney.isRecordingJourney) {
                    val kmh = settings.speedUnit == SpeedUnit.KMH
                    val dist = if (kmh) activeJourney.distanceMiles * 1.609344 else activeJourney.distanceMiles
                    val t = activeJourney.elapsedSec
                    StatusChip(
                        "● TRIP %d:%02d:%02d · %.1f %s".format(t / 3600, (t / 60) % 60, t % 60, dist, if (kmh) "KM" else "MI"),
                        Color(0xFFFF6B6B)
                    )
                }
                if (dashcamOn) StatusChip("● DASHCAM REC", Color(0xFFFF6B6B))
                if (dashcamNote.isNotBlank()) StatusChip(dashcamNote, Color(0xFFFFC857))
                if (tripJustSaved && !activeJourney.isRecordingJourney) {
                    Row(
                        Modifier
                            .background(NavPanel, RoundedCornerShape(12.dp))
                            .clickable { tripJustSaved = false; onOpenTripMap() }
                            .padding(horizontal = 16.dp, vertical = 10.dp)
                            .testTag("nav_view_trip_map"),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Filled.Map, contentDescription = null, tint = NavCyan, modifier = Modifier.size(18.dp))
                        Text("TRIP SAVED · VIEW ROUTE MAP", color = NavCyan, fontWeight = FontWeight.Bold, fontSize = 13.sp,
                            modifier = Modifier.padding(start = 8.dp))
                    }
                }
            }
        }

        // 4) Search overlay
        if (showSearch) {
            NavSearchPanel(
                near = gpsLatLng,
                repo = searchRepo,
                history = history,
                onPick = { place ->
                    showSearch = false
                    onPreviewRoute(place)
                },
                onClose = { showSearch = false }
            )
        }

        // Diagnostics overlay (opened from the AR chip)
        if (showDiagnostics) {
            val pose = poseState.value
            val installed = remember(showDiagnostics) { SigningCheck.installedSha1(context) }
            var installNote by remember { mutableStateOf<String?>(null) }
            ArDiagnosticsPanel(
                d = ArDiagnostics(
                    modeInUse = when {
                        !hasCamera -> "NONE (NO CAMERA)"
                        dashcamOn && !useArCore -> "SENSOR (DASHCAM ACTIVE)"
                        useArCore && arDecision.source == ArSource.GEOSPATIAL -> "GEOSPATIAL"
                        else -> "SENSOR (GPS + COMPASS + PITCH)"
                    },
                    preferredEngine = if (preferArCore) "ARCORE" else "SENSOR",
                    arCoreAvailability = arAvailability,
                    cameraGranted = hasCamera,
                    locationGranted = hasLocation,
                    sessionState = if (useArCore) arResult.sessionState else if (arCoreBroken) "FAILED" else "NOT RUNNING",
                    cameraTracking = arResult.cameraTracking,
                    earthState = arResult.earthState,
                    earthTracking = arResult.earthTracking,
                    horizontalAccuracyM = arResult.horizontalAccuracyM,
                    verticalAccuracyM = arResult.verticalAccuracyM,
                    headingAccuracyDeg = arResult.headingAccuracyDeg,
                    vps = arResult.vps,
                    fallbackReason = arDecision.reason,
                    error = arResult.error ?: installNote,
                    frames = arResult.frames,
                    targetCount = arResult.targetCount,
                    anchorsTracking = arResult.anchorsTracking,
                    chevronsVisible = arResult.markers.size,
                    headingCorrectionDeg = arResult.headingCorrectionDeg,
                    packageName = context.packageName,
                    registeredSha1 = SigningCheck.REGISTERED_SHA1,
                    installedSha1 = installed,
                    signingMatches = SigningCheck.matches(installed, SigningCheck.REGISTERED_SHA1),
                    sensorHeadingDeg = pose?.headingDeg?.toFloat(),
                    sensorPitchDeg = pose?.pitchDeg?.toFloat(),
                    sensorRollDeg = pose?.rollDeg?.toFloat()
                ),
                onToggleEngine = {
                    arCoreBroken = false
                    onSetArEngine(if (preferArCore) "SENSOR" else "ARCORE")
                },
                onInstallOrUpdate = {
                    if (!hasLocation) locationPermission.launch(Manifest.permission.ACCESS_FINE_LOCATION)
                    var c: Context? = context
                    while (c is ContextWrapper && c !is Activity) c = c.baseContext
                    val act = c as? Activity
                    installNote = if (act != null) "install: " + ArCoreSupport.requestInstall(act) else "no activity"
                },
                onClose = { showDiagnostics = false }
            )
        }
    }
}

@Composable
private fun StatusChip(text: String, color: Color = NavCyan) {
    Text(
        text, color = color, fontWeight = FontWeight.Bold, fontSize = 13.sp,
        modifier = Modifier.background(NavPanel, RoundedCornerShape(12.dp)).padding(horizontal = 16.dp, vertical = 10.dp)
    )
}

@Composable
private fun PillButton(label: String, bg: Color, fg: Color, tag: String, onClick: () -> Unit) {
    Text(
        label, color = fg, fontWeight = FontWeight.ExtraBold, fontSize = 15.sp,
        modifier = Modifier
            .background(bg, RoundedCornerShape(22.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 22.dp, vertical = 11.dp)
            .testTag(tag)
    )
}

@Composable
private fun CircleControl(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    bg: Color,
    tint: Color,
    tag: String,
    onClick: () -> Unit
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.testTag(tag).clickable(onClick = onClick)) {
        Box(
            Modifier.size(56.dp).background(bg, androidx.compose.foundation.shape.CircleShape)
                .border(1.dp, Color(0xFF3A4654), androidx.compose.foundation.shape.CircleShape),
            contentAlignment = Alignment.Center
        ) { Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(30.dp)) }
        Text(label, color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 3.dp))
    }
}
