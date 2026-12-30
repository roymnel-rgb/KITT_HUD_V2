package com.kitt.hud.ui.components

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.kitt.hud.data.local.JourneyPointEntity
import com.kitt.hud.engine.memory.JourneyAnalyticsAndExport
import com.kitt.hud.ui.theme.LocalKittColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.log2
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.tan

data class MapViewport(
    val centerWorldX: Double, // normalized [0..1]
    val centerWorldY: Double, // normalized [0..1]
    val zoom: Double          // Web Mercator zoom [2..18]
)

data class RouteMapPoint(
    val latitude: Double,
    val longitude: Double,
    val worldX: Double,
    val worldY: Double,
    val speedMph: Double?,
    val timestampMs: Long = 0L
)

/**
 * Pure Web Mercator (EPSG:3857) projection and auto-fit viewport mathematics.
 * Keeps geographic positioning exact and 100% verifiable via JVM unit tests.
 */
object JourneyMapMath {
    const val TILE_SIZE_PX = 256.0
    const val MIN_ZOOM = 2.0
    const val MAX_ZOOM = 18.0
    private const val MAX_LAT = 85.05112878

    fun lonToWorldX(lonDeg: Double): Double = ((lonDeg + 180.0) / 360.0).coerceIn(0.0, 1.0)

    fun latToWorldY(latDeg: Double): Double {
        val clamped = latDeg.coerceIn(-MAX_LAT, MAX_LAT)
        val rad = Math.toRadians(clamped)
        return ((1.0 - ln(tan(rad) + 1.0 / cos(rad)) / PI) / 2.0).coerceIn(0.0, 1.0)
    }

    fun worldToScreen(
        worldX: Double,
        worldY: Double,
        viewport: MapViewport,
        widthPx: Float,
        heightPx: Float
    ): Offset {
        val worldSizePx = TILE_SIZE_PX * 2.0.pow(viewport.zoom)
        val dx = (worldX - viewport.centerWorldX) * worldSizePx
        val dy = (worldY - viewport.centerWorldY) * worldSizePx
        return Offset(
            x = (widthPx / 2f) + dx.toFloat(),
            y = (heightPx / 2f) + dy.toFloat()
        )
    }

    fun computeFitViewport(
        points: List<RouteMapPoint>,
        widthPx: Float,
        heightPx: Float,
        paddingFraction: Double = 0.18
    ): MapViewport {
        if (points.isEmpty()) {
            // Default centered over Carrollton, Georgia (US-27)
            return MapViewport(
                centerWorldX = lonToWorldX(-85.0766),
                centerWorldY = latToWorldY(33.5801),
                zoom = 12.0
            )
        }
        val minX = points.minOf { it.worldX }
        val maxX = points.maxOf { it.worldX }
        val minY = points.minOf { it.worldY }
        val maxY = points.maxOf { it.worldY }

        val centerX = (minX + maxX) / 2.0
        val centerY = (minY + maxY) / 2.0

        val spanX = (maxX - minX).coerceAtLeast(1e-6)
        val spanY = (maxY - minY).coerceAtLeast(1e-6)

        if (points.size == 1 || (spanX < 1e-5 && spanY < 1e-5)) {
            return MapViewport(centerWorldX = centerX, centerWorldY = centerY, zoom = 15.5)
        }

        val usableW = (widthPx * (1.0 - paddingFraction * 2.0)).coerceAtLeast(64.0)
        val usableH = (heightPx * (1.0 - paddingFraction * 2.0)).coerceAtLeast(64.0)

        val zoomX = log2(usableW / (TILE_SIZE_PX * spanX))
        val zoomY = log2(usableH / (TILE_SIZE_PX * spanY))
        val fitZoom = minOf(zoomX, zoomY).coerceIn(MIN_ZOOM, 17.0)

        return MapViewport(
            centerWorldX = centerX,
            centerWorldY = centerY,
            zoom = fitZoom
        )
    }

    fun connects(a: RouteMapPoint, b: RouteMapPoint): Boolean {
        val dt = b.timestampMs - a.timestampMs
        if (dt !in 1L..JourneyAnalyticsAndExport.GPS_GAP_MS) return false
        val meters = com.kitt.hud.engine.nav.NavigationStateEngine.haversineMeters(
            a.latitude, a.longitude, b.latitude, b.longitude
        )
        return meters <= JourneyAnalyticsAndExport.MAX_SINGLE_STEP_METERS &&
            meters <= JourneyAnalyticsAndExport.MAX_PLAUSIBLE_SPEED_MPH * 0.44704 * dt / 1000.0
    }

    fun speedMphToColor(speedMph: Double?): Color {
        val mph = speedMph ?: return Color(0xFFFF1717)
        return when {
            mph < 25.0 -> Color(0xFF22E564) // City / slow: vivid green
            mph < 50.0 -> Color(0xFFFFC107) // Arterial: amber
            mph < 65.0 -> Color(0xFFFF7A00) // Fast highway: orange
            else -> Color(0xFFFF1717)       // Pursuit / interstate: K.I.T.T. red
        }
    }
}

/**
 * Slippy-tile loader with memory LruCache and persistent disk cache.
 * Dark CARTO tiles are used only with the user's own free CARTO key (keyless requests come back
 * watermarked "API KEY REQUIRED"); otherwise OpenStreetMap tiles. Each source/key has its own cache folder.
 */
private object SlippyTileCache {
    private val memoryCache = LruCache<String, Bitmap>(64)
    @Volatile private var legacyCleared = false

    fun clearMemory() { memoryCache.evictAll() }

    fun cartoKey(context: Context): String =
        context.getSharedPreferences("map_tiles", Context.MODE_PRIVATE).getString("carto_key", "").orEmpty()

    fun saveCartoKey(context: Context, raw: String) {
        context.getSharedPreferences("map_tiles", Context.MODE_PRIVATE).edit()
            .putString("carto_key", com.kitt.hud.engine.map.MapTileSources.cleanKey(raw)).apply()
        clearMemory()
    }

    suspend fun loadTile(context: Context, z: Int, x: Int, y: Int): Bitmap? {
        val sources = com.kitt.hud.engine.map.MapTileSources.sources(z, x, y, cartoKey(context))
        val memKey = "${sources.first().id}/$z/$x/$y"
        memoryCache.get(memKey)?.let { return it }

        return withContext(Dispatchers.IO) {
            if (!legacyCleared) {
                // Older versions cached watermarked CARTO tiles here; never show them again.
                runCatching { File(context.cacheDir, "map_tiles").deleteRecursively() }
                legacyCleared = true
            }
            fun diskFile(id: String) = File(context.cacheDir, "map_tiles_v2/$id/$z/$x/$y.png")

            // 1. Disk cache, best source first
            for (src in sources) {
                val f = diskFile(src.id)
                if (f.exists() && f.length() > 100L) {
                    val decoded = runCatching { BitmapFactory.decodeFile(f.absolutePath) }.getOrNull()
                    if (decoded != null) {
                        memoryCache.put(memKey, decoded)
                        return@withContext decoded
                    }
                }
            }
            // 2. Network, best source first
            for (src in sources) {
                val bytes = downloadTileBytes(src.url)
                if (bytes != null && bytes.size > 100) {
                    val bmp = runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size) }.getOrNull()
                    if (bmp != null) {
                        runCatching {
                            val f = diskFile(src.id)
                            f.parentFile?.mkdirs()
                            f.writeBytes(bytes)
                        }
                        memoryCache.put(memKey, bmp)
                        return@withContext bmp
                    }
                }
            }
            null
        }
    }

    private fun downloadTileBytes(urlString: String): ByteArray? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
                connectTimeout = 4500
                readTimeout = 4500
                requestMethod = "GET"
                setRequestProperty("User-Agent", "KittHudV6/1.0 (Android; Automotive Journey Logger)")
                setRequestProperty("Accept", "image/png")
            }
            if (conn.responseCode == HttpURLConnection.HTTP_OK) {
                conn.inputStream.use { it.readBytes() }
            } else {
                null
            }
        } catch (_: Throwable) {
            null
        } finally {
            conn?.disconnect()
        }
    }
}

@Composable
fun JourneyRouteMapView(
    points: List<JourneyPointEntity>,
    journeyId: Long?,
    modifier: Modifier = Modifier,
    live: Boolean = false,
    replayTime: Long? = null
) {
    val colors = LocalKittColors.current
    val context = LocalContext.current
    val density = LocalDensity.current

    val routePoints = remember(points) {
        points
            .filter { JourneyAnalyticsAndExport.isValidGpsSample(it.latitude, it.longitude, it.accuracyMeters) }
            .sortedBy { it.timestampMs }
            .map { pt ->
                val speedKmh = pt.obdSpeedKmh ?: pt.gpsSpeedKmh
                RouteMapPoint(
                    latitude = pt.latitude!!,
                    longitude = pt.longitude!!,
                    worldX = JourneyMapMath.lonToWorldX(pt.longitude),
                    worldY = JourneyMapMath.latToWorldY(pt.latitude),
                    timestampMs = pt.timestampMs,
                    speedMph = speedKmh?.times(0.621371192)
                )
            }
    }

    val connected = remember(routePoints) {
        BooleanArray(routePoints.size) { i ->
            i > 0 && JourneyMapMath.connects(routePoints[i - 1], routePoints[i])
        }
    }
    var speedColoringEnabled by remember { mutableStateOf(false) }
    var reloadNonce by remember { mutableIntStateOf(0) }
    var tilesFailedCount by remember { mutableIntStateOf(0) }
    var tilesLoadedCount by remember { mutableIntStateOf(0) }

    val loadedTiles = remember { mutableStateMapOf<String, Bitmap>() }
    val attemptedTiles = remember { mutableStateMapOf<String, Int>() }
    var cartoKey by remember { mutableStateOf(SlippyTileCache.cartoKey(context)) }
    var showKeyDialog by remember { mutableStateOf(false) }

    BoxWithConstraints(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(Color(0xFF07090D))
            .border(1.dp, colors.panelBorder, RoundedCornerShape(10.dp))
            .testTag("journey_route_map_view")
    ) {
        val widthPx = with(density) { maxWidth.toPx() }.coerceAtLeast(100f)
        val heightPx = with(density) { maxHeight.toPx() }.coerceAtLeast(100f)

        var centerWorldX by remember(journeyId) { mutableDoubleStateOf(JourneyMapMath.lonToWorldX(-85.0766)) }
        var centerWorldY by remember(journeyId) { mutableDoubleStateOf(JourneyMapMath.latToWorldY(33.5801)) }
        var zoom by remember(journeyId) { mutableDoubleStateOf(12.0) }

        fun resetToRouteFit() {
            val fit = JourneyMapMath.computeFitViewport(routePoints, widthPx, heightPx)
            centerWorldX = fit.centerWorldX
            centerWorldY = fit.centerWorldY
            zoom = fit.zoom
        }

        // Auto-fit whenever journey selection or route bounds change
        LaunchedEffect(journeyId, routePoints.size, widthPx, heightPx) {
            resetToRouteFit()
        }

        val viewport = MapViewport(centerWorldX = centerWorldX, centerWorldY = centerWorldY, zoom = zoom)

        // Compute visible tile coordinates for current viewport
        val tileZoom = floor(viewport.zoom).toInt().coerceIn(2, 18)
        val numTiles = 1 shl tileZoom
        val scaleRatio = 2.0.pow(viewport.zoom - tileZoom)
        val tileDisplayPx = JourneyMapMath.TILE_SIZE_PX * scaleRatio
        val centerTileX = viewport.centerWorldX * numTiles
        val centerTileY = viewport.centerWorldY * numTiles

        val halfTilesX = (widthPx / (2.0 * tileDisplayPx)) + 1.0
        val halfTilesY = (heightPx / (2.0 * tileDisplayPx)) + 1.0
        val minTx = floor(centerTileX - halfTilesX).toInt()
        val maxTx = floor(centerTileX + halfTilesX).toInt()
        val minTy = floor(centerTileY - halfTilesY).toInt().coerceIn(0, numTiles - 1)
        val maxTy = floor(centerTileY + halfTilesY).toInt().coerceIn(0, numTiles - 1)

        // Fetch missing tiles asynchronously without blocking UI thread
        LaunchedEffect(routePoints.isEmpty(), tileZoom, minTx, maxTx, minTy, maxTy, reloadNonce) {
            if (routePoints.isEmpty()) return@LaunchedEffect
            for (tx in minTx..maxTx) {
                val wrappedX = ((tx % numTiles) + numTiles) % numTiles
                for (ty in minTy..maxTy) {
                    val key = "$tileZoom/$wrappedX/$ty"
                    if (loadedTiles.containsKey(key)) continue
                    if (attemptedTiles[key] == reloadNonce) continue
                    launch {
                        val bmp = SlippyTileCache.loadTile(context, tileZoom, wrappedX, ty)
                        attemptedTiles[key] = reloadNonce
                        if (bmp != null) {
                            loadedTiles[key] = bmp
                            tilesLoadedCount++
                        } else {
                            tilesFailedCount++
                        }
                    }
                }
            }
        }

        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(widthPx, heightPx) {
                    detectTransformGestures { _, pan, gestureZoom, _ ->
                        val nextZoom = (zoom + log2(gestureZoom.toDouble().coerceIn(0.5, 2.0)))
                            .coerceIn(JourneyMapMath.MIN_ZOOM, JourneyMapMath.MAX_ZOOM)
                        val worldSizePx = JourneyMapMath.TILE_SIZE_PX * 2.0.pow(nextZoom)
                        centerWorldX = (centerWorldX - pan.x / worldSizePx).coerceIn(0.0, 1.0)
                        centerWorldY = (centerWorldY - pan.y / worldSizePx).coerceIn(0.0, 1.0)
                        zoom = nextZoom
                    }
                }
        ) {
            // 1. Subtle fallback coordinate grid (always drawn underneath so offline mode stays crisp & legible)
            val gridStepPx = 56f
            var gx = gridStepPx
            while (gx < size.width) {
                drawLine(Color(0xFF151C26), Offset(gx, 0f), Offset(gx, size.height), strokeWidth = 1f)
                gx += gridStepPx
            }
            var gy = gridStepPx
            while (gy < size.height) {
                drawLine(Color(0xFF151C26), Offset(0f, gy), Offset(size.width, gy), strokeWidth = 1f)
                gy += gridStepPx
            }

            // 2. Draw loaded slippy map tiles aligned cleanly to Web Mercator world coordinates
            for (tx in minTx..maxTx) {
                val wrappedX = ((tx % numTiles) + numTiles) % numTiles
                for (ty in minTy..maxTy) {
                    val bmp = loadedTiles["$tileZoom/$wrappedX/$ty"] ?: continue
                    val left = (size.width / 2f) + ((tx - centerTileX) * tileDisplayPx).toFloat()
                    val top = (size.height / 2f) + ((ty - centerTileY) * tileDisplayPx).toFloat()
                    val tilePxInt = (tileDisplayPx + 1.0).roundToInt().coerceAtLeast(1)
                    drawImage(
                        image = bmp.asImageBitmap(),
                        dstOffset = IntOffset(left.roundToInt(), top.roundToInt()),
                        dstSize = IntSize(tilePxInt, tilePxInt)
                    )
                }
            }

            // 3. Draw recorded journey route polyline
            if (routePoints.size >= 2) {
                if (!speedColoringEnabled) {
                    val path = Path()
                    val first = JourneyMapMath.worldToScreen(routePoints[0].worldX, routePoints[0].worldY, viewport, size.width, size.height)
                    path.moveTo(first.x, first.y)
                    for (i in 1 until routePoints.size) {
                        val p = JourneyMapMath.worldToScreen(routePoints[i].worldX, routePoints[i].worldY, viewport, size.width, size.height)
                        if (connected[i]) path.lineTo(p.x, p.y) else path.moveTo(p.x, p.y)
                    }
                    // Outer dark halo for high contrast on both dark & standard tiles
                    drawPath(
                        path = path,
                        color = Color.Black.copy(alpha = 0.72f),
                        style = Stroke(width = 9f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                    )
                    // Primary K.I.T.T. route trace
                    drawPath(
                        path = path,
                        color = Color(0xFFFF2424),
                        style = Stroke(width = 5f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                    )
                } else {
                    for (i in 0 until routePoints.size - 1) {
                        if (!connected[i + 1]) continue
                        val a = JourneyMapMath.worldToScreen(routePoints[i].worldX, routePoints[i].worldY, viewport, size.width, size.height)
                        val b = JourneyMapMath.worldToScreen(routePoints[i + 1].worldX, routePoints[i + 1].worldY, viewport, size.width, size.height)
                        val segColor = JourneyMapMath.speedMphToColor(routePoints[i + 1].speedMph ?: routePoints[i].speedMph)
                        drawLine(Color.Black.copy(alpha = 0.7f), a, b, strokeWidth = 9f, cap = StrokeCap.Round)
                        drawLine(segColor, a, b, strokeWidth = 5f, cap = StrokeCap.Round)
                    }
                }
            }

            // 4. Start (Green) and Finish (Red) markers
            if (routePoints.isNotEmpty()) {
                val startPt = routePoints.first()
                val startPos = JourneyMapMath.worldToScreen(startPt.worldX, startPt.worldY, viewport, size.width, size.height)
                drawCircle(Color.Black, radius = 12f, center = startPos)
                drawCircle(Color(0xFF22E564), radius = 9f, center = startPos)
                drawCircle(Color.White, radius = 3.5f, center = startPos)

                val endPt = routePoints.last()
                val endPos = JourneyMapMath.worldToScreen(endPt.worldX, endPt.worldY, viewport, size.width, size.height)
                drawCircle(Color.Black, radius = 12f, center = endPos)
                drawCircle(Color(0xFFFF1717), radius = 9f, center = endPos)
                drawCircle(Color.White, radius = 3.5f, center = endPos)
                replayTime?.let { time ->
                    val index = routePoints.binarySearchBy(time) { it.timestampMs }
                    val point = routePoints[(if (index >= 0) index else -index - 2).coerceIn(0, routePoints.lastIndex)]
                    val pos = JourneyMapMath.worldToScreen(point.worldX, point.worldY, viewport, size.width, size.height)
                    drawCircle(Color.Black, 19f, pos)
                    drawCircle(Color.White, 16f, pos)
                    drawCircle(Color(0xFF009BFF), 11f, pos)
                }
            }
        }

        // Empty route notice
        if (routePoints.isEmpty()) {
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .background(colors.background.copy(alpha = 0.85f), RoundedCornerShape(8.dp))
                    .border(1.dp, colors.panelBorder, RoundedCornerShape(8.dp))
                    .padding(horizontal = 14.dp, vertical = 10.dp)
            ) {
                Text(
                    text = if (live) "WAITING FOR GPS FIX" else "NO GPS ROUTE COORDINATES RECORDED FOR THIS JOURNEY",
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.textMuted
                )
            }
        }

        // Top-left status badge (Start/Finish legend + offline tile notice when offline)
        Column(
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                modifier = Modifier
                    .background(colors.background.copy(alpha = 0.84f), RoundedCornerShape(6.dp))
                    .border(1.dp, colors.panelBorder, RoundedCornerShape(6.dp))
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .background(Color(0xFF22E564), RoundedCornerShape(50))
                    )
                    Text("START", style = MaterialTheme.typography.labelSmall, color = colors.textPrimary)
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .background(Color(0xFFFF1717), RoundedCornerShape(50))
                    )
                    Text(if (live) "LIVE" else "FINISH", style = MaterialTheme.typography.labelSmall, color = colors.textPrimary)
                }
                Text(
                    text = String.format(Locale.US, "Z%.1f • %d PTS", viewport.zoom, routePoints.size),
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.labelAmber
                )
            }

            if (speedColoringEnabled) {
                Row(
                    modifier = Modifier
                        .background(colors.background.copy(alpha = 0.84f), RoundedCornerShape(6.dp))
                        .border(1.dp, colors.panelBorder, RoundedCornerShape(6.dp))
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text("<25", style = MaterialTheme.typography.labelSmall, color = Color(0xFF22E564))
                    Text("25-50", style = MaterialTheme.typography.labelSmall, color = Color(0xFFFFC107))
                    Text("50-65", style = MaterialTheme.typography.labelSmall, color = Color(0xFFFF7A00))
                    Text("65+ MPH", style = MaterialTheme.typography.labelSmall, color = Color(0xFFFF1717))
                }
            }

            if (tilesFailedCount > 0 && tilesLoadedCount == 0) {
                Row(
                    modifier = Modifier
                        .background(colors.background.copy(alpha = 0.88f), RoundedCornerShape(6.dp))
                        .border(1.dp, colors.ledAmber, RoundedCornerShape(6.dp))
                        .clickable {
                            tilesFailedCount = 0
                            reloadNonce++
                        }
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                        .testTag("map_offline_reload_banner"),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Filled.Refresh,
                        contentDescription = "Reload map tiles",
                        tint = colors.ledAmber,
                        modifier = Modifier.size(13.dp)
                    )
                    Text(
                        text = "OFFLINE ROUTE VIEW • TAP TO RELOAD TILES",
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = colors.ledAmber
                    )
                }
            }
        }

        // Top-right map zoom, auto-fit, speed coloring & tile reload controls
        Column(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            MapControlButton(
                onClick = { zoom = (zoom + 1.0).coerceAtMost(JourneyMapMath.MAX_ZOOM) },
                contentDescription = "Zoom in map",
                testTag = "map_zoom_in_button"
            ) {
                Icon(Icons.Filled.Add, contentDescription = null, tint = colors.textPrimary, modifier = Modifier.size(18.dp))
            }
            MapControlButton(
                onClick = { zoom = (zoom - 1.0).coerceAtLeast(JourneyMapMath.MIN_ZOOM) },
                contentDescription = "Zoom out map",
                testTag = "map_zoom_out_button"
            ) {
                Icon(Icons.Filled.Remove, contentDescription = null, tint = colors.textPrimary, modifier = Modifier.size(18.dp))
            }
            MapControlButton(
                onClick = { resetToRouteFit() },
                contentDescription = "Fit route bounds",
                testTag = "map_fit_bounds_button"
            ) {
                Icon(Icons.Filled.CenterFocusStrong, contentDescription = null, tint = colors.labelAmber, modifier = Modifier.size(18.dp))
            }
            MapControlButton(
                onClick = { speedColoringEnabled = !speedColoringEnabled },
                contentDescription = "Toggle speed route coloring",
                highlighted = speedColoringEnabled,
                testTag = "map_speed_color_toggle"
            ) {
                Icon(
                    Icons.Filled.Palette,
                    contentDescription = null,
                    tint = if (speedColoringEnabled) colors.ledGreen else colors.textPrimary,
                    modifier = Modifier.size(18.dp)
                )
            }
            MapControlButton(
                onClick = {
                    tilesFailedCount = 0
                    reloadNonce++
                },
                contentDescription = "Reload map tiles",
                testTag = "map_reload_tiles_button"
            ) {
                Icon(Icons.Filled.Refresh, contentDescription = null, tint = colors.textMuted, modifier = Modifier.size(16.dp))
            }
            MapControlButton(
                onClick = { showKeyDialog = true },
                contentDescription = "CARTO map key",
                highlighted = cartoKey.isNotBlank(),
                testTag = "map_carto_key_button"
            ) {
                Text("KEY", style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                    color = if (cartoKey.isNotBlank()) colors.ledGreen else colors.ledAmber)
            }
        }

        if (cartoKey.isBlank()) {
            Text(
                text = "DARK MAP NEEDS A FREE CARTO KEY • TAP HERE",
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                color = colors.ledAmber,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(6.dp)
                    .background(colors.background.copy(alpha = 0.88f), RoundedCornerShape(4.dp))
                    .border(1.dp, colors.ledAmber, RoundedCornerShape(4.dp))
                    .clickable { showKeyDialog = true }
                    .padding(horizontal = 6.dp, vertical = 3.dp)
                    .testTag("map_carto_key_hint")
            )
        }

        if (showKeyDialog) {
            var draft by remember { mutableStateOf(cartoKey) }
            androidx.compose.material3.AlertDialog(
                onDismissRequest = { showKeyDialog = false },
                title = { Text("CARTO MAP KEY") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("CARTO now watermarks its dark map unless you use a free key (no account, emailed to you). " +
                            "Paste the key or the whole tile link from the email. It stays on this phone only.")
                        androidx.compose.material3.OutlinedTextField(
                            value = draft,
                            onValueChange = { draft = it },
                            singleLine = true,
                            label = { Text("CARTO key") },
                            modifier = Modifier.testTag("map_carto_key_field")
                        )
                        androidx.compose.material3.TextButton(onClick = {
                            runCatching {
                                context.startActivity(
                                    android.content.Intent(android.content.Intent.ACTION_VIEW,
                                        android.net.Uri.parse(com.kitt.hud.engine.map.MapTileSources.KEY_SIGNUP_URL))
                                        .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                                )
                            }
                        }) { Text("GET A FREE KEY (carto.com/basemaps/apikey)") }
                    }
                },
                confirmButton = {
                    androidx.compose.material3.TextButton(onClick = {
                        SlippyTileCache.saveCartoKey(context, draft)
                        cartoKey = SlippyTileCache.cartoKey(context)
                        loadedTiles.clear(); attemptedTiles.clear()
                        tilesLoadedCount = 0; tilesFailedCount = 0
                        reloadNonce++
                        showKeyDialog = false
                    }) { Text("SAVE") }
                },
                dismissButton = {
                    androidx.compose.material3.TextButton(onClick = { showKeyDialog = false }) { Text("CANCEL") }
                }
            )
        }

        // Bottom-right mandatory OpenStreetMap / CARTO attribution
        Text(
            text = if (cartoKey.isNotBlank()) "© OpenStreetMap contributors • © CARTO" else "© OpenStreetMap contributors",
            style = MaterialTheme.typography.labelSmall,
            color = colors.textMuted,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(6.dp)
                .background(colors.background.copy(alpha = 0.78f), RoundedCornerShape(4.dp))
                .padding(horizontal = 6.dp, vertical = 2.dp)
                .testTag("map_attribution_text")
        )
    }
}

@Composable
private fun MapControlButton(
    onClick: () -> Unit,
    contentDescription: String,
    highlighted: Boolean = false,
    testTag: String,
    content: @Composable () -> Unit
) {
    val colors = LocalKittColors.current
    Box(
        modifier = Modifier
            .size(36.dp)
            .background(
                if (highlighted) colors.ledGreenDim else colors.background.copy(alpha = 0.85f),
                RoundedCornerShape(6.dp)
            )
            .border(
                1.dp,
                if (highlighted) colors.ledGreen else colors.panelBorder,
                RoundedCornerShape(6.dp)
            )
            .clickable(onClick = onClick)
            .testTag(testTag),
        contentAlignment = Alignment.Center
    ) {
        content()
    }
}
