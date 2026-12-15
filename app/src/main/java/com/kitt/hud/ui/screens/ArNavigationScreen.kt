package com.kitt.hud.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.os.SystemClock
import android.util.Size as AndroidSize
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.AudioStats
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.material3.AlertDialog
import com.kitt.hud.engine.nav.MapsNotificationInspector
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.kitt.hud.data.model.ActiveJourneyState
import com.kitt.hud.data.model.CockpitSettings
import com.kitt.hud.data.model.CompassState
import com.kitt.hud.data.model.DriveDisplayState
import com.kitt.hud.data.model.GpsState
import com.kitt.hud.data.model.LaneVisionState
import com.kitt.hud.data.model.NavProvider
import com.kitt.hud.data.model.NavState
import com.kitt.hud.data.model.NavigationDiagnostics
import com.kitt.hud.data.model.ObdDiagnostics
import com.kitt.hud.data.model.SystemWatchState
import com.kitt.hud.data.model.VoiceState
import com.kitt.hud.engine.memory.RecordedVideoClip
import com.kitt.hud.engine.nav.NavigationNotificationListenerService
import com.kitt.hud.engine.vision.CameraCoordinateMapper
import com.kitt.hud.engine.vision.CameraCropConfig
import com.kitt.hud.engine.vision.LaneDetectionEngine
import com.kitt.hud.ui.components.ArBottomInstrumentStrip
import com.kitt.hud.ui.components.ArNavTopHeader
import com.kitt.hud.ui.components.ArPerspectiveLaneCard
import com.kitt.hud.ui.components.ArPrimaryManeuverCard
import com.kitt.hud.ui.components.ArRoadLaneOverlayCanvas
import com.kitt.hud.ui.components.DestinationEntryMode
import com.kitt.hud.ui.theme.LocalKittColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Unified HUD_VERSION_7.2 AR NAVIGATION screen.
 * Combines full-screen 2.1x CameraX road preview, asymmetric mount-obstruction calibration,
 * on-device hybrid lane detection, live Google Maps / optional Waze turn-by-turn guidance,
 * dedicated stationary Destination Entry Mode, raw dashcam recording, offline clip testing,
 * and centralized real-time OBD-II/GPS instrumentation.
 */
@Composable
fun ArNavigationScreen(
    settings: CockpitSettings,
    driveDisplay: DriveDisplayState,
    laneState: LaneVisionState,
    navState: NavState,
    navDiagnostics: NavigationDiagnostics,
    obdDiagnostics: ObdDiagnostics,
    gpsState: GpsState,
    compassState: CompassState,
    voiceState: VoiceState,
    watchState: SystemWatchState,
    activeJourney: ActiveJourneyState,
    recordedVideos: List<RecordedVideoClip>,
    laneEngine: LaneDetectionEngine,
    isVehicleMoving: Boolean,
    isPortraitEntryMode: Boolean,
    onSetPortraitEntryMode: (Boolean) -> Unit,
    onLaneStateUpdated: (LaneVisionState) -> Unit,
    onCameraHealthChanged: (Boolean) -> Unit,
    onUpdateCropAndZoom: (left: Float, right: Float, top: Float, bottom: Float, zoom: Float) -> Unit,
    onSelectNavProvider: (NavProvider) -> Unit,
    onSetDestination: (name: String, street: String, lat: Double?, lng: Double?) -> Unit,
    onLaunchNavigation: (query: String, provider: NavProvider) -> Unit,
    onClearRoute: () -> Unit,
    onRefreshNotificationAccess: () -> Unit,
    onToggleSpeedUnit: () -> Unit,
    onVoiceCommandTap: () -> Unit,
    onOpenObdLink: () -> Unit,
    onCreateVideoFile: () -> File,
    onVideoRecordingChanged: (recording: Boolean, filePath: String?) -> Unit,
    onOpenMenu: () -> Unit,
    onToggleJourneyRecording: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val colors = LocalKittColors.current

    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        )
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasCameraPermission = granted
        onCameraHealthChanged(granted)
    }

    var isDestinationEntryMode by remember { mutableStateOf(false) }
    var destinationInput by remember(navState.destinationName) { mutableStateOf(navState.destinationName) }
    var showCalibrationPanel by remember { mutableStateOf(false) }
    var offlineClip by remember { mutableStateOf<RecordedVideoClip?>(null) }
    var offlineBitmap by remember { mutableStateOf<Bitmap?>(null) }

    var boundCamera by remember { mutableStateOf<Camera?>(null) }
    var videoCapture by remember { mutableStateOf<VideoCapture<Recorder>?>(null) }
    var activeRecording by remember { mutableStateOf<Recording?>(null) }
    val audioPrefs = remember { context.getSharedPreferences("dashcam", android.content.Context.MODE_PRIVATE) }
    var muted by remember { mutableStateOf(audioPrefs.getBoolean("muted", false)) }
    var audioTrack by remember { mutableStateOf(false) }
    var audioBlocked by remember { mutableStateOf(false) }
    var stopping by remember { mutableStateOf(false) }
    var micDenied by remember { mutableStateOf(false) }
    var askingForMic by remember { mutableStateOf(false) }

    fun notifyVideo(message: String) {
        android.widget.Toast.makeText(context, message, android.widget.Toast.LENGTH_SHORT).show()
    }

    fun hasMicPermission() = ContextCompat.checkSelfPermission(
        context, Manifest.permission.RECORD_AUDIO
    ) == PackageManager.PERMISSION_GRANTED

    fun setMuted(value: Boolean) {
        muted = value
        audioPrefs.edit().putBoolean("muted", value).apply()
    }

    fun stopClip() {
        val clip = activeRecording ?: return
        if (stopping) return
        stopping = true
        clip.stop() // Finalize owns cleanup. Do not let another clip start while the file is closing.
    }

    // Periodic staleness check so unreliable/stale lane overlays suppress promptly
    var nowElapsedMs by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(Unit) {
        onRefreshNotificationAccess()
        if (NavigationNotificationListenerService.isNotificationAccessEnabled(context)) {
            android.service.notification.NotificationListenerService.requestRebind(android.content.ComponentName(context, NavigationNotificationListenerService::class.java))
        }
        while (true) {
            delay(400L)
            nowElapsedMs = SystemClock.elapsedRealtime()
            onRefreshNotificationAccess()
        }
    }

    // Safety guard: automatically close calibration drawer if vehicle begins moving
    LaunchedEffect(isVehicleMoving) {
        if (isVehicleMoving && showCalibrationPanel) {
            showCalibrationPanel = false
        }
    }

    val analysisExecutor = remember { Executors.newSingleThreadExecutor() }
    DisposableEffect(Unit) {
        onDispose {
            stopClip()
            analysisExecutor.shutdown()
            laneEngine.resetTracker()
        }
    }

    // Apply requested zoom (default 2.1x) clamped against actual CameraX hardware zoom bounds
    LaunchedEffect(boundCamera, settings.cameraZoom) {
        val cam = boundCamera ?: return@LaunchedEffect
        runCatching {
            val zState = cam.cameraInfo.zoomState.value
            val minZ = zState?.minZoomRatio ?: 1.0f
            val maxZ = zState?.maxZoomRatio ?: 5.0f
            val target = CameraCoordinateMapper.clampZoomRatio(settings.cameraZoom, minZ, maxZ)
            cam.cameraControl.setZoomRatio(target)
        }
    }

    // Thermal / low-storage safeguard for raw video recording
    LaunchedEffect(watchState.thermalSevere, watchState.freeStorageGb) {
        val lowStorage = (watchState.freeStorageGb ?: 10.0) < 0.8
        if (activeRecording != null && (watchState.thermalSevere || lowStorage)) {
            stopClip()
            notifyVideo("Video stopped to protect storage or temperature.")
        }
    }

    // Offline recorded clip validation through the exact same LaneDetectionEngine & crop config
    LaunchedEffect(offlineClip, settings.cropLeft, settings.cropRight, settings.cropTop, settings.cropBottom) {
        val clip = offlineClip ?: return@LaunchedEffect
        laneEngine.resetTracker()
        withContext(Dispatchers.IO) {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(clip.file.absolutePath)
                val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                var posMs = 0L
                while (isActive && posMs <= durationMs) {
                    val frame = retriever.getFrameAtTime(posMs * 1000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                    if (frame != null) {
                        val analyzed = laneEngine.analyzeBitmapFrame(
                            bitmap = frame,
                            cropLeft = settings.cropLeft,
                            cropRight = settings.cropRight,
                            cropTop = settings.cropTop,
                            cropBottom = settings.cropBottom,
                            sourceName = clip.name
                        )
                        withContext(Dispatchers.Main) {
                            offlineBitmap = frame
                            onLaneStateUpdated(analyzed)
                        }
                    }
                    posMs += 400L
                    delay(180L)
                }
            } catch (_: Exception) {
                // Graceful stop on unreadable clip
            } finally {
                runCatching { retriever.release() }
            }
        }
    }

    // Dedicated Stationary Destination Entry Mode (temporarily hides AR HUD for clear typing)
    if (isDestinationEntryMode) {
        DestinationEntryMode(
            initialQuery = destinationInput,
            settings = settings,
            isVehicleMoving = isVehicleMoving,
            isPortraitMode = isPortraitEntryMode,
            onSetPortraitMode = onSetPortraitEntryMode,
            selectedProvider = settings.preferredNavProvider,
            onSelectProvider = onSelectNavProvider,
            guardianState = navDiagnostics.guardianState,
            onSubmitLaunchMaps = { address ->
                destinationInput = address
                isDestinationEntryMode = false
                onSetDestination(address, address, null, null)
                onLaunchNavigation(address, settings.preferredNavProvider)
            },
            onSubmitHudOnly = { address ->
                destinationInput = address
                isDestinationEntryMode = false
                onSetDestination(address, address, null, null)
            },
            onSelectDefaultStation = {
                val query = "${settings.defaultStationName}, ${settings.defaultStationAddress}"
                destinationInput = query
                isDestinationEntryMode = false
                onSetDestination(
                    settings.defaultStationName,
                    settings.defaultStationAddress,
                    33.5973,
                    -85.0766
                )
            },
            onCancel = { isDestinationEntryMode = false },
            modifier = modifier
        )
        return
    }

    val cropConfig = CameraCropConfig(
        cropLeft = settings.cropLeft,
        cropRight = settings.cropRight,
        cropTop = settings.cropTop,
        cropBottom = settings.cropBottom,
        zoomRatio = settings.cameraZoom
    )
    val isLaneReliable = LaneDetectionEngine.isLaneOverlayReliable(laneState, nowElapsedMs) &&
        laneState.leftLane != null && laneState.rightLane != null &&
        (offlineClip != null || (gpsState.hasFix && (gpsState.speedKmh ?: 0.0) > 5.0))

    fun cameraReady(): Boolean {
        val problem = when {
            offlineClip != null -> "Exit replay to record a video."
            videoCapture == null || boundCamera == null -> "Camera not ready. Check camera access."
            watchState.thermalSevere -> "Phone too warm to record video."
            (watchState.freeStorageGb ?: 10.0) < 0.8 -> "Free up storage before recording video."
            else -> return true
        }
        notifyVideo(problem)
        return false
    }

    @android.annotation.SuppressLint("MissingPermission")
    fun startClip() {
        if (activeRecording != null || !cameraReady()) return
        val capture = videoCapture ?: return
        val permitted = hasMicPermission()
        audioBlocked = false
        audioTrack = permitted
        if (!permitted && !muted) notifyVideo("Microphone unavailable. Recording silent video.")
        try {
            val outFile = onCreateVideoFile()
            val opts = FileOutputOptions.Builder(outFile).build()
            val pending = capture.output.prepareRecording(context, opts)
            if (permitted) pending.withAudioEnabled(muted)
            activeRecording = pending.start(ContextCompat.getMainExecutor(context)) { event ->
                when (event) {
                    is VideoRecordEvent.Start -> onVideoRecordingChanged(true, outFile.absolutePath)
                    is VideoRecordEvent.Status -> {
                        val state = event.recordingStats.audioStats.audioState
                        val blocked = state == AudioStats.AUDIO_STATE_SOURCE_SILENCED ||
                            state == AudioStats.AUDIO_STATE_SOURCE_ERROR ||
                            state == AudioStats.AUDIO_STATE_ENCODER_ERROR
                        if (blocked && !audioBlocked && !muted) notifyVideo("Dashcam audio interrupted.")
                        audioBlocked = blocked
                    }
                    is VideoRecordEvent.Finalize -> {
                        activeRecording = null
                        stopping = false
                        audioTrack = false
                        audioBlocked = false
                        if (event.hasError()) {
                            if (outFile.length() == 0L) outFile.delete()
                            notifyVideo("Video interrupted. Check KITT MEMORY → VIDEOS.")
                        }
                        onVideoRecordingChanged(false, outFile.takeIf { it.length() > 0L }?.absolutePath)
                    }
                }
            }
        } catch (error: RuntimeException) {
            audioTrack = false
            notifyVideo("Could not start recording. Check camera and microphone access.")
        }
    }

    val recordPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        micDenied = !granted
        askingForMic = false
        startClip()
    }
    val enablePermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        askingForMic = false
        micDenied = !granted
        if (granted) setMuted(false)
        else notifyVideo("Allow microphone access in App info → Permissions for dashcam audio.")
    }

    val toggleVideoRecording: () -> Unit = {
        when {
            activeRecording != null -> stopClip()
            askingForMic || !cameraReady() -> Unit
            !muted && !hasMicPermission() -> {
                askingForMic = true
                recordPermission.launch(Manifest.permission.RECORD_AUDIO)
            }
            else -> startClip()
        }
    }

    val toggleMic: () -> Unit = {
        val clip = activeRecording
        when {
            stopping || askingForMic -> Unit
            clip != null && !audioTrack -> notifyVideo("Stop this silent clip and enable the mic before the next video.")
            clip != null -> {
                val next = !muted
                runCatching { clip.mute(next) }
                    .onSuccess { setMuted(next) }
                    .onFailure { notifyVideo("Could not change microphone state.") }
            }
            (muted || micDenied) && !hasMicPermission() -> {
                askingForMic = true
                enablePermission.launch(Manifest.permission.RECORD_AUDIO)
            }
            else -> setMuted(!muted)
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.background)
            .testTag("ar_navigation_screen")
    ) {
        // 1. Full-screen 2.1x CameraX preview (or offline video test) + dynamic neon-green lane overlay
        if (offlineClip != null && offlineBitmap != null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clipToBounds()
            ) {
                Image(
                    bitmap = offlineBitmap!!.asImageBitmap(),
                    contentDescription = "Offline journey lane detection playback",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
                ArRoadLaneOverlayCanvas(
                    leftLane = laneState.leftLane,
                    rightLane = laneState.rightLane,
                    isReliable = isLaneReliable,
                    navState = navState,
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("vision_lane_overlay")
                )
            }
        } else if (hasCameraPermission) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clipToBounds()
            ) {
                AndroidView(
                    factory = { ctx ->
                        val previewView = PreviewView(ctx).apply {
                            scaleType = PreviewView.ScaleType.FILL_CENTER
                        }
                        val cameraProviderFuture = ProcessCameraProvider.getInstance(ctx)
                        cameraProviderFuture.addListener({
                            runCatching {
                                val provider = cameraProviderFuture.get()
                                val preview = Preview.Builder().build().also {
                                    it.surfaceProvider = previewView.surfaceProvider
                                }
                                val resSelector = ResolutionSelector.Builder()
                                    .setResolutionStrategy(
                                        ResolutionStrategy(
                                            AndroidSize(640, 360),
                                            ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER
                                        )
                                    )
                                    .build()
                                val analysis = ImageAnalysis.Builder()
                                    .setResolutionSelector(resSelector)
                                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                                    .build()
                                analysis.setAnalyzer(analysisExecutor) { imageProxy ->
                                    try {
                                        val result = laneEngine.analyzeCameraFrame(
                                            image = imageProxy,
                                            cropLeft = settings.cropLeft,
                                            cropRight = settings.cropRight,
                                            cropTop = settings.cropTop,
                                            cropBottom = settings.cropBottom
                                        )
                                        onLaneStateUpdated(result)
                                    } finally {
                                        imageProxy.close()
                                    }
                                }

                                val recorder = Recorder.Builder()
                                    .setQualitySelector(QualitySelector.from(Quality.HD))
                                    .build()
                                val vidCap = VideoCapture.withOutput(recorder)

                                provider.unbindAll()
                                val cam = provider.bindToLifecycle(
                                    lifecycleOwner,
                                    CameraSelector.DEFAULT_BACK_CAMERA,
                                    preview,
                                    analysis,
                                    vidCap
                                )
                                // Immediately apply calibrated zoom (default 2.1x) on camera open
                                val zState = cam.cameraInfo.zoomState.value
                                val clamped = CameraCoordinateMapper.clampZoomRatio(
                                    requestedZoom = settings.cameraZoom,
                                    minSupportedZoom = zState?.minZoomRatio ?: 1.0f,
                                    maxSupportedZoom = zState?.maxZoomRatio ?: 5.0f
                                )
                                cam.cameraControl.setZoomRatio(clamped)
                                videoCapture = vidCap
                                boundCamera = cam
                                onCameraHealthChanged(true)
                            }.onFailure {
                                onCameraHealthChanged(false)
                            }
                        }, ContextCompat.getMainExecutor(ctx))
                        previewView
                    },
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            val tf = CameraCoordinateMapper.computePreviewTransform(
                                viewportWidth = size.width,
                                viewportHeight = size.height,
                                config = cropConfig
                            )
                            scaleX = tf.scaleX
                            scaleY = tf.scaleY
                            translationX = tf.translationX
                            translationY = tf.translationY
                        }
                )

                ArRoadLaneOverlayCanvas(
                    leftLane = laneState.leftLane,
                    rightLane = laneState.rightLane,
                    isReliable = isLaneReliable,
                    navState = navState,
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("vision_lane_overlay")
                )
            }
        } else {
            // Clean Camera Permission Request Card (centered over pure black background)
            Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .background(colors.panelSurface, RoundedCornerShape(12.dp))
                    .border(1.dp, colors.panelBorderBright, RoundedCornerShape(12.dp))
                    .padding(18.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.Videocam,
                    contentDescription = "Camera permission required",
                    tint = colors.labelAmber,
                    modifier = Modifier.size(30.dp)
                )
                Text(
                    text = "AR NAVIGATION CAMERA ACCESS",
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.textPrimary
                )
                Text(
                    text = "100% on-device 2.1x road view, lane detection & raw dashcam recording.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textMuted
                )
                Button(
                    onClick = { permissionLauncher.launch(Manifest.permission.CAMERA) },
                    colors = ButtonDefaults.buttonColors(containerColor = colors.ledRed),
                    modifier = Modifier.testTag("vision_grant_camera_button")
                ) {
                    Text("ENABLE CAMERA", color = colors.textPrimary)
                }
            }
        }

        // 2. Top Header Bar
        ArNavTopHeader(
            voiceState = voiceState,
            gpsState = gpsState,
            obdDiagnostics = obdDiagnostics,
            navState = navState,
            isVehicleMoving = isVehicleMoving,
            isRecordingVideo = activeRecording != null || activeJourney.isRecordingVideo,
            micLabel = when {
                muted -> "MUTED"
                activeRecording != null && !audioTrack -> "NO MIC"
                micDenied && !hasMicPermission() -> "NO MIC"
                audioBlocked -> "SILENT"
                else -> "MIC ON"
            },
            onToggleMic = toggleMic,
            trip = activeJourney,
            onToggleJourneyRecording = onToggleJourneyRecording,
            showCalibrationPanel = showCalibrationPanel,
            onOpenMenu = onOpenMenu,
            onVoiceTap = {
                if (activeRecording != null && audioTrack) notifyVideo("Stop video before using voice commands.")
                else onVoiceCommandTap()
            },
            onOpenObdLink = onOpenObdLink,
            onOpenDestinationEntry = { stopClip(); isDestinationEntryMode = true },
            onToggleCalibration = {
                if (!isVehicleMoving || showCalibrationPanel) {
                    showCalibrationPanel = !showCalibrationPanel
                }
            },
            onToggleVideoRecord = toggleVideoRecording,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(horizontal = 4.dp, vertical = 2.dp)
        )

        if (!navDiagnostics.notificationAccessGranted && !isVehicleMoving) {
            Button(
                onClick = { NavigationNotificationListenerService.openNotificationAccessSettings(context) },
                modifier = Modifier.align(Alignment.Center).testTag("enable_google_maps_connection")
            ) { Text("ENABLE GOOGLE MAPS CONNECTION") }
        }

        // 3. Upper-Left Current & Following Maneuver Card
        ArPrimaryManeuverCard(
            navState = navState,
            isVehicleMoving = isVehicleMoving,
            onTapRouteControl = { stopClip(); isDestinationEntryMode = true },
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(start = 8.dp, top = 56.dp)
        )

        // 4. Upper-Right Perspective Lane Visualization Card
        ArPerspectiveLaneCard(
            laneState = laneState,
            navState = navState,
            watchState = watchState,
            isLaneReliable = isLaneReliable,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(end = 8.dp, top = 56.dp)
        )

        // 5. Parked-Only Calibration, Notification Listener & Route Diagnostics Drawer
        if (showCalibrationPanel) {
            ArCalibrationAndNavDrawer(
                settings = settings,
                navDiagnostics = navDiagnostics,
                recordedVideos = recordedVideos,
                offlineClip = offlineClip,
                onUpdateCropAndZoom = onUpdateCropAndZoom,
                onSelectProvider = onSelectNavProvider,
                onOpenNotificationSettings = {
                    NavigationNotificationListenerService.openNotificationAccessSettings(context)
                    onRefreshNotificationAccess()
                },
                onSelectOfflineClip = { clip -> stopClip(); offlineClip = clip },
                onExitOfflineReplay = {
                    offlineClip = null
                    offlineBitmap = null
                    laneEngine.resetTracker()
                },
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .padding(end = 10.dp)
            )
        }

        // 6. Bottom Instrument Strip (Speedometer + MPH/KMH + Time/Dist/ETA + Compass) + Safety Disclaimer
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(horizontal = 6.dp, vertical = 2.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            ArBottomInstrumentStrip(
                driveDisplay = driveDisplay,
                unit = settings.speedUnit,
                navState = navState,
                compassState = compassState,
                onToggleSpeedUnit = onToggleSpeedUnit
            )
            Text(
                text = "SUPPLEMENTARY VISUAL ASSISTANCE ONLY — NOT AUTONOMOUS DRIVING • CALIBRATE & ENTER DESTINATIONS WHILE PARKED",
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 8.5.sp),
                color = colors.labelAmber.copy(alpha = 0.85f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 6.dp)
            )
        }
    }
}

@Composable
private fun ArCalibrationAndNavDrawer(
    settings: CockpitSettings,
    navDiagnostics: NavigationDiagnostics,
    recordedVideos: List<RecordedVideoClip>,
    offlineClip: RecordedVideoClip?,
    onUpdateCropAndZoom: (left: Float, right: Float, top: Float, bottom: Float, zoom: Float) -> Unit,
    onSelectProvider: (NavProvider) -> Unit,
    onOpenNotificationSettings: () -> Unit,
    onSelectOfflineClip: (RecordedVideoClip) -> Unit,
    onExitOfflineReplay: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalKittColors.current

    Column(
        modifier = modifier
            .width(292.dp)
            .fillMaxHeight(0.68f)
            .background(colors.background.copy(alpha = 0.96f), RoundedCornerShape(10.dp))
            .border(1.5.dp, colors.labelAmber, RoundedCornerShape(10.dp))
            .padding(10.dp)
            .verticalScroll(rememberScrollState())
            .testTag("vision_calibration_panel"),
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Text(
            text = "CAMERA & MOUNT CALIBRATION",
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
            color = colors.labelAmber
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedButton(
                onClick = { onUpdateCropAndZoom(0f, 0.08f, 0f, 0f, CameraCoordinateMapper.DEFAULT_AR_ZOOM_RATIO) },
                modifier = Modifier
                    .weight(1f)
                    .testTag("ar_cal_preset_21x")
            ) {
                Text("2.1x RESET", style = MaterialTheme.typography.labelSmall, color = colors.ledGreen)
            }
            OutlinedButton(
                onClick = { onUpdateCropAndZoom(0f, 0.16f, 0f, 0.12f, CameraCoordinateMapper.DEFAULT_AR_ZOOM_RATIO) },
                modifier = Modifier
                    .weight(1f)
                    .testTag("ar_cal_preset_mount_clear")
            ) {
                Text("MOUNT CLEAR", style = MaterialTheme.typography.labelSmall, color = colors.labelAmber)
            }
        }

        ArCalSlider("ZOOM RATIO", settings.cameraZoom, 1.0f..4.0f, isZoom = true) { z ->
            onUpdateCropAndZoom(settings.cropLeft, settings.cropRight, settings.cropTop, settings.cropBottom, z)
        }
        ArCalSlider("CROP RIGHT (MOUNT)", settings.cropRight, 0f..0.40f) { v ->
            onUpdateCropAndZoom(settings.cropLeft, v, settings.cropTop, settings.cropBottom, settings.cameraZoom)
        }
        ArCalSlider("CROP LEFT", settings.cropLeft, 0f..0.40f) { v ->
            onUpdateCropAndZoom(v, settings.cropRight, settings.cropTop, settings.cropBottom, settings.cameraZoom)
        }
        ArCalSlider("CROP TOP", settings.cropTop, 0f..0.40f) { v ->
            onUpdateCropAndZoom(settings.cropLeft, settings.cropRight, v, settings.cropBottom, settings.cameraZoom)
        }
        ArCalSlider("CROP BOTTOM", settings.cropBottom, 0f..0.40f) { v ->
            onUpdateCropAndZoom(settings.cropLeft, settings.cropRight, settings.cropTop, v, settings.cameraZoom)
        }

        Spacer(modifier = Modifier.height(4.dp))

        // Navigation Provider & Notification Listener Access
        Text(
            text = "NAVIGATION PROVIDER & LIVE FEED",
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
            color = colors.labelAmber
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            NavProvider.entries.forEach { provider ->
                val selected = settings.preferredNavProvider == provider
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(36.dp)
                        .background(
                            if (selected) colors.ledGreenDim else colors.panelSurface,
                            RoundedCornerShape(6.dp)
                        )
                        .border(
                            1.dp,
                            if (selected) colors.ledGreen else colors.panelBorder,
                            RoundedCornerShape(6.dp)
                        )
                        .clickable { onSelectProvider(provider) }
                        .testTag("ar_cal_provider_${provider.id}"),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = provider.label,
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = if (selected) colors.ledGreen else colors.textMuted
                    )
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.panelSurface, RoundedCornerShape(8.dp))
                .border(1.dp, colors.panelBorder, RoundedCornerShape(8.dp))
                .padding(8.dp)
                .testTag("nav_diagnostics_panel"),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            val notifStatus = when {
                navDiagnostics.listenerServiceConnected -> "CONNECTED (LIVE MAPS/WAZE)"
                navDiagnostics.notificationAccessGranted -> "GRANTED (AWAITING ROUTE)"
                else -> "NOT ENABLED"
            }
            Text(
                text = "NOTIF LISTENER: $notifStatus",
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                color = if (navDiagnostics.notificationAccessGranted) colors.ledGreen else colors.ledAmber
            )
            Text(
                text = "TURN: ${navDiagnostics.extractedNextTurnDistance} • REM: ${navDiagnostics.extractedRemainingDistance} • TIME: ${navDiagnostics.extractedRemainingTime} • ETA: ${navDiagnostics.extractedEta}",
                style = MaterialTheme.typography.labelSmall,
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            var inspectorOpen by remember { mutableStateOf(false) }
            val inspectorReport by MapsNotificationInspector.report.collectAsState()
            val inspectorContext = LocalContext.current
            DisposableEffect(Unit) { onDispose { MapsNotificationInspector.clear() } }
            OutlinedButton(
                onClick = { MapsNotificationInspector.start(); inspectorOpen = true },
                modifier = Modifier.fillMaxWidth().testTag("maps_notification_inspector")
            ) { Text("MAPS NOTIFICATION INSPECTOR") }
            if (inspectorOpen) {
                AlertDialog(
                    onDismissRequest = { inspectorOpen = false; MapsNotificationInspector.clear() },
                    title = { Text("Maps notification inspector") },
                    text = {
                        Column(Modifier.height(220.dp).verticalScroll(rememberScrollState())) {
                            Text("Local only. Route and street details may be included. Review before sharing.")
                            Text(inspectorReport.ifBlank { "Waiting for next notification refresh (up to 3 seconds)..." })
                        }
                    },
                    confirmButton = {
                        Button(enabled = inspectorReport.isNotBlank(), onClick = {
                            val clipboard = inspectorContext.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                            clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Maps diagnostics", inspectorReport))
                            android.widget.Toast.makeText(inspectorContext, "Diagnostics copied", android.widget.Toast.LENGTH_SHORT).show()
                        }) { Text("COPY DIAGNOSTICS") }
                    },
                    dismissButton = {
                        OutlinedButton(onClick = { inspectorOpen = false; MapsNotificationInspector.clear() }) { Text("CLOSE") }
                    }
                )
            }
            val guardian = navDiagnostics.guardianState
            val guardianColor = when {
                guardian.limitReached -> colors.ledAmber
                guardian.monthlyDestinationsUsed >= com.kitt.hud.engine.nav.NavigationFinancialGuardian.WARNING_THRESHOLD_DESTINATIONS -> colors.labelAmber
                else -> colors.ledGreen
            }
            Text(
                text = "GUARDIAN: ${guardian.monthlyDestinationsUsed}/${guardian.monthlyHardLimit} • ${guardian.activeTier.label}",
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                color = guardianColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag("ar_nav_financial_guardian_status")
            )
            Text(
                text = guardian.statusSummary,
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.5.sp),
                color = colors.textMuted,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            OutlinedButton(
                onClick = onOpenNotificationSettings,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("ar_open_notif_access_button")
            ) {
                Icon(
                    imageVector = Icons.Filled.NotificationsActive,
                    contentDescription = "Open Notification Access Settings",
                    tint = colors.labelAmber,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = if (navDiagnostics.notificationAccessGranted) "NOTIFICATION ACCESS SETTINGS" else "ENABLE MAPS/WAZE ACCESS",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.labelAmber
                )
            }
        }

        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = "OFFLINE VIDEO REPLAY (${recordedVideos.size})",
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
            color = colors.labelAmber
        )
        if (offlineClip != null) {
            Button(
                onClick = onExitOfflineReplay,
                colors = ButtonDefaults.buttonColors(containerColor = colors.ledRed),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("RETURN TO LIVE CAMERA", color = colors.textPrimary)
            }
        } else if (recordedVideos.isEmpty()) {
            Text(
                text = "Record a raw clip to validate lane detection offline.",
                style = MaterialTheme.typography.labelSmall,
                color = colors.textMuted
            )
        } else {
            recordedVideos.take(3).forEach { clip ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.panelSurface, RoundedCornerShape(6.dp))
                        .border(1.dp, colors.panelBorder, RoundedCornerShape(6.dp))
                        .clickable { onSelectOfflineClip(clip) }
                        .padding(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = clip.name,
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Icon(
                        imageVector = Icons.Filled.PlayArrow,
                        contentDescription = "Replay clip offline",
                        tint = colors.ledGreen,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun ArCalSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    isZoom: Boolean = false,
    onChange: (Float) -> Unit
) {
    val colors = LocalKittColors.current
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(text = label, style = MaterialTheme.typography.labelSmall, color = colors.textPrimary)
            Text(
                text = if (isZoom) String.format(Locale.US, "%.2fx", value)
                else String.format(Locale.US, "%.0f%%", value * 100f),
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                color = colors.labelAmber
            )
        }
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onChange,
            valueRange = range,
            colors = SliderDefaults.colors(
                thumbColor = colors.ledRed,
                activeTrackColor = colors.labelAmber,
                inactiveTrackColor = colors.panelBorder
            )
        )
    }
}
