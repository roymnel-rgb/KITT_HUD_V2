package com.kitt.hud.engine.ar

import android.content.Context
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import android.os.Handler
import android.os.Looper
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.google.ar.core.Anchor
import com.google.ar.core.ArCoreApk
import com.google.ar.core.Config
import com.google.ar.core.Coordinates2d
import com.google.ar.core.Session
import com.google.ar.core.TrackingState
import com.kitt.hud.engine.route.ArMarkerScreen
import com.kitt.hud.engine.route.ArRoadPaint
import com.kitt.hud.engine.route.ArRoutePlanner
import com.kitt.hud.engine.route.ViewWindow
import java.nio.ByteBuffer
import kotlin.math.abs
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

/** What the ARCore Geospatial session reports each frame. */
data class ArCoreFrameResult(
    val markers: List<ArMarkerScreen> = emptyList(),
    val trackingGood: Boolean = false,
    val status: String = "STARTING AR",
    val horizontalAccuracyM: Double? = null,
    val headingAccuracyDeg: Double? = null,
    val verticalAccuracyM: Double? = null,
    /** Session lifecycle: STARTING, RUNNING, FAILED. */
    val sessionState: String = "STARTING",
    /** ARCore camera tracking: TRACKING, PAUSED, STOPPED, NONE. */
    val cameraTracking: String = "NONE",
    /** Earth.EarthState name (ENABLED, ERROR_NOT_AUTHORIZED, ...) or NONE before the first frame. */
    val earthState: String = "NONE",
    /** True when Earth is TRACKING a geospatial pose. */
    val earthTracking: Boolean = false,
    /** VPS coverage at the current location (AVAILABLE, UNAVAILABLE, ERROR_NOT_AUTHORIZED, ...). */
    val vps: String = "UNKNOWN",
    val error: String? = null,
    val frames: Long = 0,
    /** How many chevron positions the app asked for, how many ARCore anchors are tracking, how many are on screen. */
    val targetCount: Int = 0,
    val anchorsTracking: Int = 0,
    /** When anchored arrows are off-screen: where the route is relative to where the camera points. */
    val offscreenHint: String? = null,
    /** Degrees ARCore's heading was found to be off from GPS course while driving straight (applied). */
    val headingCorrectionDeg: Double = 0.0
)

object ArCoreSupport {
    /** True when Google Play Services for AR is installed and the device supports ARCore. */
    fun isUsable(context: Context): Boolean =
        runCatching { ArCoreApk.getInstance().checkAvailability(context) == ArCoreApk.Availability.SUPPORTED_INSTALLED }
            .getOrDefault(false)

    /** ARCore availability enum name (SUPPORTED_INSTALLED, SUPPORTED_APK_TOO_OLD, ...) for diagnostics. */
    fun availability(context: Context): String =
        runCatching { ArCoreApk.getInstance().checkAvailability(context).name }.getOrElse { "ERROR_${it.javaClass.simpleName}" }

    /**
     * Prompts Google Play to install or update Google Play Services for AR. Returns a short result string.
     * If ARCore's own install flow fails, falls back to opening the Play Store page for it.
     */
    fun requestInstall(activity: android.app.Activity): String {
        val avail = runCatching { ArCoreApk.getInstance().checkAvailability(activity) }.getOrNull()
        if (avail == ArCoreApk.Availability.SUPPORTED_INSTALLED) return "ALREADY INSTALLED"
        if (avail == ArCoreApk.Availability.UNSUPPORTED_DEVICE_NOT_CAPABLE) return "PHONE NOT ARCORE-CAPABLE"
        return runCatching {
            ArCoreApk.getInstance().requestInstall(activity, true).name
        }.getOrElse { e ->
            val opened = openPlayStore(activity)
            "ERROR_${e.javaClass.simpleName}" + (e.message?.let { " ($it)" } ?: "") +
                if (opened) " - OPENED PLAY STORE, INSTALL 'GOOGLE PLAY SERVICES FOR AR'" else " - INSTALL 'GOOGLE PLAY SERVICES FOR AR' FROM PLAY STORE"
        }
    }

    private fun openPlayStore(activity: android.app.Activity): Boolean = runCatching {
        activity.startActivity(
            android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("market://details?id=com.google.ar.core"))
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        true
    }.getOrDefault(false)
}

/**
 * Full-screen ARCore camera feed with Geospatial anchors. ARCore owns the camera: it renders the
 * background (with the mount-obstruction crop-zoom [window] applied) and anchors every route
 * chevron to real latitude/longitude, so arrows stay glued to the road as VPS/visual tracking
 * corrects drift. Perspective outlines are reported through [onResult] for Compose to draw.
 */
@Composable
fun GeospatialArView(
    targets: List<ArRoutePlanner.ChevronPose>,
    window: ViewWindow,
    onResult: (ArCoreFrameResult) -> Unit,
    modifier: Modifier = Modifier,
    recorder: ArVideoRecorderController? = null,
    carPos: com.kitt.hud.engine.route.LatLng? = null,
    gpsBearingDeg: Double? = null,
    gpsSpeedMps: Double? = null
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val resultSink by rememberUpdatedState(onResult)
    val main = Handler(Looper.getMainLooper())

    val renderer = androidx.compose.runtime.remember {
        GeospatialRenderer(context) { r -> main.post { resultSink(r) } }
    }
    renderer.window = window
    renderer.recorder = recorder
    renderer.carPos = carPos
    renderer.gpsBearingDeg = gpsBearingDeg
    renderer.gpsSpeedMps = gpsSpeedMps
    renderer.setTargets(targets)

    val glView = androidx.compose.runtime.remember {
        GLSurfaceView(context).apply {
            preserveEGLContextOnPause = true
            setEGLContextClientVersion(2)
            setEGLConfigChooser(8, 8, 8, 8, 16, 0)
            setRenderer(renderer)
            renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
            setWillNotDraw(false)
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> { renderer.resume(); glView.onResume() }
                Lifecycle.Event.ON_PAUSE -> { glView.onPause(); renderer.pause() }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            renderer.resume(); glView.onResume()
        }
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            glView.onPause()
            renderer.close()
        }
    }

    AndroidView(factory = { glView }, modifier = modifier)
}

private class GeospatialRenderer(
    private val context: Context,
    private val emit: (ArCoreFrameResult) -> Unit
) : GLSurfaceView.Renderer {

    @Volatile var window: ViewWindow = ViewWindow(0.0, 1.0, 0.0, 1.0)
    @Volatile var recorder: ArVideoRecorderController? = null
    @Volatile var carPos: com.kitt.hud.engine.route.LatLng? = null
    @Volatile var gpsBearingDeg: Double? = null
    @Volatile var gpsSpeedMps: Double? = null
    private val corrector = ArHeadingCorrector()
    private var appliedCorrection = 0.0
    private var encoder: ArEncoder? = null
    @Volatile private var targets: List<ArRoutePlanner.ChevronPose> = emptyList()
    @Volatile private var targetsVersion = 0
    private var appliedVersion = -1
    private var lastRebuildKey: Pair<Int, Long>? = null

    private var session: Session? = null
    private var sessionFailed = false
    private var resumed = false
    private var viewWidth = 1
    private var viewHeight = 1
    private var geometryDirty = true

    @Volatile private var vps = "UNKNOWN"
    private var lastVpsCheckMs = 0L
    private var frameCount = 0L

    private val anchors = ArrayList<Pair<Anchor, ArRoutePlanner.ChevronPose>>()
    private val bg = BackgroundQuad()
    private val view = FloatArray(16)
    private val proj = FloatArray(16)
    private val vp = FloatArray(16)
    private val out4 = FloatArray(4)

    fun setTargets(list: List<ArRoutePlanner.ChevronPose>) {
        // Rebuild anchors only when the route window moved a few metres, not every recomposition.
        val first = list.firstOrNull()
        val key = (list.size) to (first?.let { Math.round(it.position.lat * 1e5) * 31 + Math.round(it.position.lng * 1e5) } ?: 0L)
        if (key == lastRebuildKey) return
        lastRebuildKey = key
        targets = list
        targetsVersion++
    }

    @Synchronized fun resume() {
        resumed = true
        if (session == null && !sessionFailed) createSession()
        try {
            session?.resume()
        } catch (e: Exception) {
            sessionFailed = true
            emit(ArCoreFrameResult(status = "AR CAMERA UNAVAILABLE", sessionState = "FAILED",
                error = "resume: ${e.javaClass.simpleName} ${e.message ?: ""}".trim()))
        }
    }

    private fun finishRecording() {
        val enc = encoder ?: return
        encoder = null
        val rec = recorder
        val err = enc.finish()
        if (rec != null) {
            rec.lastError = err
            if (err == null) rec.segmentsSaved++
            rec.isRecording = false
            rec.stopRequested = false
        }
    }

    private fun handleRecording(frame: com.google.ar.core.Frame) {
        val rec = recorder
        val enc = encoder
        if (rec == null) { if (enc != null) finishRecording(); return }
        if (enc == null) {
            val req = rec.pending
            if (req != null && !rec.stopRequested) {
                rec.pending = null
                try {
                    encoder = ArEncoder(req.file, req.withAudio, viewWidth, viewHeight)
                    rec.isRecording = true
                } catch (e: Exception) {
                    rec.lastError = "record start: ${e.javaClass.simpleName} ${e.message ?: ""}".trim()
                    rec.isRecording = false
                    runCatching { req.file.delete() }
                }
            }
        } else if (rec.stopRequested) {
            finishRecording()
        } else {
            try {
                enc.drawFrame(frame.timestamp) { bg.draw(frame, window) }
            } catch (e: Exception) {
                finishRecording()
                rec.lastError = "record: ${e.javaClass.simpleName} ${e.message ?: ""}".trim()
            }
        }
    }

    @Synchronized fun pause() {
        finishRecording()
        resumed = false
        runCatching { session?.pause() }
    }

    @Synchronized fun close() {
        finishRecording()
        resumed = false
        anchors.forEach { runCatching { it.first.detach() } }
        anchors.clear()
        runCatching { session?.close() }
        session = null
    }

    private fun createSession() {
        try {
            val s = Session(context)
            val cfg = Config(s)
            if (!s.isGeospatialModeSupported(Config.GeospatialMode.ENABLED)) {
                sessionFailed = true
                emit(ArCoreFrameResult(status = "GEOSPATIAL NOT SUPPORTED", sessionState = "FAILED",
                    error = "Geospatial mode not supported on this device"))
                s.close()
                return
            }
            cfg.geospatialMode = Config.GeospatialMode.ENABLED
            cfg.focusMode = Config.FocusMode.AUTO
            cfg.updateMode = Config.UpdateMode.LATEST_CAMERA_IMAGE
            s.configure(cfg)
            session = s
        } catch (e: Exception) {
            sessionFailed = true
            emit(ArCoreFrameResult(status = "AR UNAVAILABLE: ${e.javaClass.simpleName}", sessionState = "FAILED",
                error = "${e.javaClass.simpleName}: ${e.message ?: ""}".trim()))
        }
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES20.glClearColor(0f, 0f, 0f, 1f)
        bg.create()
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        viewWidth = width
        viewHeight = height
        GLES20.glViewport(0, 0, width, height)
        geometryDirty = true
    }

    override fun onDrawFrame(gl: GL10?) {
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
        val s: Session
        synchronized(this) {
            if (!resumed) return
            s = session ?: return
        }
        if (geometryDirty) {
            val rotation = (context.getSystemService(Context.WINDOW_SERVICE) as WindowManager).defaultDisplay.rotation
            s.setDisplayGeometry(rotation, viewWidth, viewHeight)
            geometryDirty = false
        }
        s.setCameraTextureName(bg.textureId)
        val frame = try { s.update() } catch (e: Exception) { return }
        bg.draw(frame, window)
        handleRecording(frame)

        frameCount++
        val camera = frame.camera
        val camState = camera.trackingState
        val earth = s.earth
        val earthState = earth?.earthState?.name ?: "NONE"
        val earthTracking = earth != null && earth.trackingState == TrackingState.TRACKING
        val pose = if (earthTracking) earth!!.cameraGeospatialPose else null

        if (pose != null) maybeCheckVps(s, pose.latitude, pose.longitude)

        var hint: String? = null
        fun result(status: String, markers: List<ArMarkerScreen> = emptyList(), good: Boolean = false) =
            ArCoreFrameResult(
                markers = markers,
                trackingGood = good,
                status = status,
                horizontalAccuracyM = pose?.horizontalAccuracy,
                headingAccuracyDeg = pose?.headingAccuracy,
                verticalAccuracyM = pose?.verticalAccuracy,
                sessionState = "RUNNING",
                cameraTracking = camState.name,
                earthState = earthState,
                earthTracking = earthTracking,
                vps = vps,
                error = if (earthState.startsWith("ERROR")) earthState else null,
                frames = frameCount,
                targetCount = targets.size,
                anchorsTracking = anchors.count { it.first.trackingState == TrackingState.TRACKING },
                offscreenHint = hint,
                headingCorrectionDeg = corrector.appliedDeg
            )

        if (camState != TrackingState.TRACKING) {
            emit(result("AR TRACKING: MOVE PHONE SLOWLY"))
            return
        }
        if (earth == null || pose == null) {
            emit(result("ACQUIRING GEOSPATIAL POSE"))
            return
        }

        corrector.add(
            System.currentTimeMillis(),
            com.kitt.hud.engine.route.LatLng(pose.latitude, pose.longitude),
            gpsBearingDeg, gpsSpeedMps
        )
        val corr = corrector.appliedDeg
        if (abs(corr - appliedCorrection) > 3.0) appliedVersion = -1

        if (appliedVersion != targetsVersion) {
            anchors.forEach { runCatching { it.first.detach() } }
            anchors.clear()
            // Chevrons sit on the road surface, roughly camera height below the phone.
            val groundAlt = pose.altitude - CAMERA_HEIGHT_M
            val truth = carPos
            val placed = if (truth != null) {
                ArHeadingCorrector.place(targets, truth, com.kitt.hud.engine.route.LatLng(pose.latitude, pose.longitude), corr)
            } else targets
            appliedCorrection = corr
            for (t in placed) {
                runCatching {
                    anchors.add(earth.createAnchor(t.position.lat, t.position.lng, groundAlt, 0f, 0f, 0f, 1f) to t)
                }
            }
            appliedVersion = targetsVersion
        }

        camera.getViewMatrix(view, 0)
        camera.getProjectionMatrix(proj, 0, 0.1f, 200f)
        Matrix.multiplyMM(vp, 0, proj, 0, view, 0)
        val w = window
        val markers = ArrayList<ArMarkerScreen>(anchors.size)
        // Project a ground polygon (east/north metre offsets) around one anchor; empty if any
        // vertex is behind the camera. Anchor local frame is East-Up-South, so north is -Z.
        fun projectOffsets(anchor: Anchor, offsets: List<Pair<Double, Double>>): List<Pair<Float, Float>> {
            val ap = anchor.pose
            val pts = ArrayList<Pair<Float, Float>>(offsets.size)
            for ((east, north) in offsets) {
                val world = ap.transformPoint(floatArrayOf(east.toFloat(), 0f, (-north).toFloat()))
                pts.add(projectToView(world, w) ?: return emptyList())
            }
            return pts
        }
        for (i in anchors.indices) {
            val (anchor, target) = anchors[i]
            if (anchor.trackingState != TrackingState.TRACKING) continue
            val chevron = run {
                val ap = anchor.pose
                val pts = ArrayList<Pair<Float, Float>>(6)
                var ok = true
                for ((east, north, up) in ArRoadPaint.chevronBillboard(target.bearingDeg)) {
                    val world = ap.transformPoint(floatArrayOf(east.toFloat(), up.toFloat(), (-north).toFloat()))
                    val pt = projectToView(world, w)
                    if (pt == null) { ok = false; break }
                    pts.add(pt)
                }
                if (ok) pts else emptyList()
            }
            val nearEdge = projectOffsets(
                anchor, ArRoadPaint.toEastNorth(ArRoadPaint.ribbonEdgeOffsets(), target.bearingDeg)
            )
            val far = anchors.getOrNull(i + 1)
            val ribbon = if (far != null && far.first.trackingState == TrackingState.TRACKING && nearEdge.size == 2) {
                val farEdge = projectOffsets(
                    far.first, ArRoadPaint.toEastNorth(ArRoadPaint.ribbonEdgeOffsets(), far.second.bearingDeg)
                )
                if (farEdge.size == 2) listOf(nearEdge[0], nearEdge[1], farEdge[1], farEdge[0]) else emptyList()
            } else emptyList()
            val triangle = if (i % 2 == 0) {
                projectOffsets(anchor, ArRoadPaint.toEastNorth(ArRoadPaint.triangleOffsets(), target.bearingDeg))
            } else emptyList()
            if (chevron.isNotEmpty() || ribbon.isNotEmpty()) {
                markers.add(ArMarkerScreen(chevron, ribbon, triangle, target.distanceAheadM))
            }
        }
        if (markers.isEmpty()) hint = offscreenHint(anchors)
        val locked = pose.headingAccuracy < 25.0 && pose.horizontalAccuracy < 10.0
        emit(
            result(
                status = if (locked) "AR GEOSPATIAL LOCKED" else "AR GEOSPATIAL REFINING",
                markers = markers,
                good = pose.horizontalAccuracy < 15.0
            )
        )
    }

    /** Describes where the route lies relative to the camera, using an anchor about 30 m ahead. */
    private fun offscreenHint(list: List<Pair<Anchor, ArRoutePlanner.ChevronPose>>): String? {
        val tracked = list.filter { it.first.trackingState == TrackingState.TRACKING }
        val pick = tracked.minByOrNull { Math.abs(it.second.distanceAheadM - 30.0) } ?: return null
        val t = pick.first.pose.translation
        val v = floatArrayOf(t[0], t[1], t[2], 1f)
        val cam = FloatArray(4)
        Matrix.multiplyMV(cam, 0, view, 0, v, 0)
        // Camera looks down -Z, +X is right, +Y is up.
        val forward = -cam[2]
        val h = Math.toDegrees(Math.atan2(cam[0].toDouble(), forward.toDouble()))
        val vert = Math.toDegrees(Math.atan2(cam[1].toDouble(), Math.abs(forward).toDouble().coerceAtLeast(0.01)))
        return when {
            forward <= 0f || Math.abs(h) > 100 -> "ROUTE IS BEHIND YOU - POINT THE PHONE ALONG THE ROUTE"
            h > 30 -> "ROUTE IS %.0f° TO THE RIGHT".format(h)
            h < -30 -> "ROUTE IS %.0f° TO THE LEFT".format(-h)
            vert < -8 -> "ARROWS ARE %.0f° BELOW THE PICTURE - LESS ZOOM OR CROP".format(-vert)
            vert > 8 -> "ARROWS ARE %.0f° ABOVE THE PICTURE".format(vert)
            else -> "ARROWS ARE JUST OFF THE EDGE - ${"%.0f".format(h)}° SIDEWAYS, ${"%.0f".format(vert)}° UP"
        }
    }

    /** Asks Google whether VPS (Street View based localisation) covers here; re-checked every ~60 s. */
    private fun maybeCheckVps(s: Session, lat: Double, lng: Double) {
        val now = System.currentTimeMillis()
        if (now - lastVpsCheckMs < 60_000L) return
        lastVpsCheckMs = now
        runCatching {
            s.checkVpsAvailabilityAsync(lat, lng) { availability -> vps = availability.name }
        }.onFailure { vps = "ERROR_${it.javaClass.simpleName}" }
    }

    /** World point -> pixel fractions of the displayed (cropped) view, or null when behind/outside. */
    private fun projectToView(world: FloatArray, w: ViewWindow): Pair<Float, Float>? {
        val src = floatArrayOf(world[0], world[1], world[2], 1f)
        Matrix.multiplyMV(out4, 0, vp, 0, src, 0)
        if (out4[3] <= 0.05f) return null
        val ndcX = out4[0] / out4[3]
        val ndcY = out4[1] / out4[3]
        val uFull = (ndcX + 1.0) / 2.0
        val vFull = (1.0 - ndcY) / 2.0
        val u = (uFull - w.u0) / w.width
        val v = (vFull - w.v0) / w.height
        if (u < -0.7 || u > 1.7 || v < -0.7 || v > 1.7) return null // wide: canvas clips near paint
        // Returned as 0..1 fractions; the Compose overlay scales to pixels.
        return u.toFloat() to v.toFloat()
    }

    private companion object {
        const val CAMERA_HEIGHT_M = 1.3
    }
}

/** Draws the ARCore camera texture, scaled so only the [ViewWindow] (zoom + mount crop) fills the view. */
private class BackgroundQuad {
    var textureId = -1
        private set
    private var program = 0
    private var posAttr = 0
    private var texAttr = 0

    private val fullQuad: FloatBuffer = floatBuf(floatArrayOf(-1f, -1f, -1f, 1f, 1f, -1f, 1f, 1f))
    private val positions: FloatBuffer = floatBuf(FloatArray(8))
    private val texCoords: FloatBuffer = floatBuf(FloatArray(8))
    private var lastWindow: ViewWindow? = null

    fun create() {
        val tex = IntArray(1)
        GLES20.glGenTextures(1, tex, 0)
        textureId = tex[0]
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, textureId)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)

        val vs = compile(GLES20.GL_VERTEX_SHADER, VERTEX)
        val fs = compile(GLES20.GL_FRAGMENT_SHADER, FRAGMENT)
        program = GLES20.glCreateProgram().also {
            GLES20.glAttachShader(it, vs)
            GLES20.glAttachShader(it, fs)
            GLES20.glLinkProgram(it)
        }
        posAttr = GLES20.glGetAttribLocation(program, "a_Position")
        texAttr = GLES20.glGetAttribLocation(program, "a_TexCoord")
    }

    fun draw(frame: com.google.ar.core.Frame, w: ViewWindow) {
        if (frame.hasDisplayGeometryChanged()) {
            frame.transformCoordinates2d(
                Coordinates2d.OPENGL_NORMALIZED_DEVICE_COORDINATES, fullQuad,
                Coordinates2d.TEXTURE_NORMALIZED, texCoords
            )
        }
        if (frame.timestamp == 0L) return
        if (w != lastWindow) {
            val xl = ((0.0 - w.u0) / w.width * 2 - 1).toFloat()
            val xr = ((1.0 - w.u0) / w.width * 2 - 1).toFloat()
            val yt = (1 - (0.0 - w.v0) / w.height * 2).toFloat()
            val yb = (1 - (1.0 - w.v0) / w.height * 2).toFloat()
            positions.position(0)
            positions.put(floatArrayOf(xl, yb, xl, yt, xr, yb, xr, yt))
            positions.position(0)
            lastWindow = w
        }
        GLES20.glDisable(GLES20.GL_DEPTH_TEST)
        GLES20.glDepthMask(false)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, textureId)
        GLES20.glUseProgram(program)
        GLES20.glVertexAttribPointer(posAttr, 2, GLES20.GL_FLOAT, false, 0, positions)
        GLES20.glVertexAttribPointer(texAttr, 2, GLES20.GL_FLOAT, false, 0, texCoords)
        GLES20.glEnableVertexAttribArray(posAttr)
        GLES20.glEnableVertexAttribArray(texAttr)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glDisableVertexAttribArray(posAttr)
        GLES20.glDisableVertexAttribArray(texAttr)
        GLES20.glDepthMask(true)
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
    }

    private fun compile(type: Int, src: String): Int =
        GLES20.glCreateShader(type).also {
            GLES20.glShaderSource(it, src)
            GLES20.glCompileShader(it)
        }

    private fun floatBuf(data: FloatArray): FloatBuffer =
        ByteBuffer.allocateDirect(data.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().also {
            it.put(data)
            it.position(0)
        }

    private companion object {
        const val VERTEX = """
            attribute vec4 a_Position;
            attribute vec2 a_TexCoord;
            varying vec2 v_TexCoord;
            void main() { gl_Position = a_Position; v_TexCoord = a_TexCoord; }
        """
        const val FRAGMENT = """
            #extension GL_OES_EGL_image_external : require
            precision mediump float;
            varying vec2 v_TexCoord;
            uniform samplerExternalOES sTexture;
            void main() { gl_FragColor = texture2D(sTexture, v_TexCoord); }
        """
    }
}
