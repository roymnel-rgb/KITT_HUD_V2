package com.kitt.hud.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kitt.hud.data.model.NavState
import com.kitt.hud.data.model.RouteLaneItem
import com.kitt.hud.engine.ar.DevicePose
import com.kitt.hud.data.model.ManeuverType
import com.kitt.hud.engine.route.ArChevronShape
import com.kitt.hud.engine.route.ArMarkerScreen
import com.kitt.hud.engine.route.ArRoadPaint
import com.kitt.hud.engine.route.ArProjector
import com.kitt.hud.engine.route.ArRoutePlanner
import com.kitt.hud.engine.route.LatLng
import com.kitt.hud.engine.route.ViewWindow
import com.kitt.hud.ui.theme.OrbitronFonts

private val ArCyan = Color(0xFF38C8FF)
private val ArCyanDeep = Color(0xFF0A72B8)
private val HudBg = Color(0xE6070B10)

private val RibbonBlue = Color(0xFF1B2FE0)
private val RibbonBlueLight = Color(0xFF4D6BFF)
private val TriangleBlue = Color(0xFF8FB0FF)
private val ChevronCyan = Color(0xFF00A9CE)

/**
 * Reference-look road paint (Roy's reference image): a wide translucent royal-blue lane
 * ribbon painted on the road with lighter direction triangles embedded in it, and bold
 * filled cyan chevrons along its left edge. Polygons are ground-plane projections, so
 * perspective and curve-following are inherent; alpha fades with distance. One Path is
 * reused for every polygon to keep the draw loop allocation-light.
 */
fun DrawScope.drawArMarkers(markers: List<ArMarkerScreen>) {
    val path = Path()
    fun polygon(points: List<Pair<Float, Float>>): Boolean {
        if (points.size < 3) return false
        path.reset()
        points.forEachIndexed { i, (fx, fy) ->
            val x = fx * size.width
            val y = fy * size.height
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
        return true
    }
    // Far to near so close paint overlaps distant paint.
    for (m in markers.sortedByDescending { it.distanceM }) {
        val fade = (0.22f + 0.78f * (1.0 - m.distanceM / 95.0).coerceIn(0.0, 1.0)).toFloat()
        // Lane ribbon segment.
        if (polygon(m.ribbon)) {
            val minY = m.ribbon.minOf { it.second } * size.height
            val maxY = m.ribbon.maxOf { it.second } * size.height
            drawPath(
                path = path,
                brush = Brush.verticalGradient(
                    colors = listOf(
                        RibbonBlueLight.copy(alpha = 0.55f * fade),
                        RibbonBlue.copy(alpha = 0.82f * fade)
                    ),
                    startY = minY, endY = maxY.coerceAtLeast(minY + 1f)
                )
            )
            // Bright painted edges (near-left -> far-left, near-right -> far-right).
            if (m.ribbon.size == 4) {
                val edge = RibbonBlueLight.copy(alpha = 0.75f * fade)
                val w = (size.width * 0.004f).coerceIn(1.5f, 5f)
                drawLine(edge, Offset(m.ribbon[0].first * size.width, m.ribbon[0].second * size.height),
                    Offset(m.ribbon[3].first * size.width, m.ribbon[3].second * size.height), w, StrokeCap.Round)
                drawLine(edge, Offset(m.ribbon[1].first * size.width, m.ribbon[1].second * size.height),
                    Offset(m.ribbon[2].first * size.width, m.ribbon[2].second * size.height), w, StrokeCap.Round)
            }
        }
        // Embedded direction triangle.
        if (polygon(m.triangle)) {
            drawPath(path, TriangleBlue.copy(alpha = 0.55f * fade))
        }
        // Bold filled cyan chevron on the left edge.
        if (polygon(m.chevron)) {
            drawPath(path, ChevronCyan.copy(alpha = 0.16f * fade),
                style = Stroke(width = 10f, join = androidx.compose.ui.graphics.StrokeJoin.Round))
            drawPath(path, ChevronCyan.copy(alpha = 0.94f * fade))
            drawPath(path, Color.White.copy(alpha = 0.35f * fade),
                style = Stroke(width = 1.5f, join = androidx.compose.ui.graphics.StrokeJoin.Round))
        }
    }
}

/** Overlay for ARCore mode: markers were already projected by the Geospatial session. */
@Composable
fun ArMarkerCanvas(markers: List<ArMarkerScreen>, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.fillMaxSize().testTag("ar_marker_canvas")) { drawArMarkers(markers) }
}

/**
 * Overlay for sensor-AR mode: projects the route onto the camera image from GPS position plus
 * compass/pitch/roll. The pose is read inside the draw phase, so sensor updates redraw only this
 * canvas and never recompose the screen.
 */
@Composable
fun SensorArOverlay(
    pose: State<DevicePose?>,
    camera: LatLng?,
    targets: List<ArRoutePlanner.ChevronPose>,
    window: ViewWindow,
    headingCorrectionDeg: Double = 0.0,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier.fillMaxSize().testTag("sensor_ar_canvas")) {
        val p = pose.value ?: return@Canvas
        val cam = camera ?: return@Canvas
        val projector = ArProjector(1f, 1f, window = window, cameraHeightM = 1.3)
        fun project(target: ArRoutePlanner.ChevronPose, offsets: List<Pair<Double, Double>>): List<Pair<Float, Float>> {
            val pts = ArrayList<Pair<Float, Float>>(offsets.size)
            for ((e, n) in offsets) {
                val pt = projector.project(
                    cam, p.headingDeg + headingCorrectionDeg, p.pitchDeg,
                    ArChevronShape.offsetPoint(target.position, e, n), 0.0, p.rollDeg
                ) ?: return emptyList()
                pts.add(pt.x to pt.y)
            }
            return pts
        }
        val out = ArrayList<ArMarkerScreen>(targets.size)
        for (i in targets.indices) {
            val t = targets[i]
            val chevron = run {
                val pts = ArrayList<Pair<Float, Float>>(6)
                var ok = true
                for ((e, n, h) in ArRoadPaint.chevronBillboard(t.bearingDeg)) {
                    val pt = projector.project(
                        cam, p.headingDeg + headingCorrectionDeg, p.pitchDeg,
                        ArChevronShape.offsetPoint(t.position, e, n), h, p.rollDeg
                    )
                    if (pt == null) { ok = false; break }
                    pts.add(pt.x to pt.y)
                }
                if (ok) pts else emptyList()
            }
            val nearEdge = project(t, ArRoadPaint.toEastNorth(ArRoadPaint.ribbonEdgeOffsets(), t.bearingDeg))
            val far = targets.getOrNull(i + 1)
            val ribbon = if (far != null && nearEdge.size == 2) {
                val farEdge = project(far, ArRoadPaint.toEastNorth(ArRoadPaint.ribbonEdgeOffsets(), far.bearingDeg))
                if (farEdge.size == 2) listOf(nearEdge[0], nearEdge[1], farEdge[1], farEdge[0]) else emptyList()
            } else emptyList()
            val triangle = if (i % 2 == 0) {
                project(t, ArRoadPaint.toEastNorth(ArRoadPaint.triangleOffsets(), t.bearingDeg))
            } else emptyList()
            if (chevron.isNotEmpty() || ribbon.isNotEmpty()) {
                out.add(ArMarkerScreen(chevron, ribbon, triangle, t.distanceAheadM))
            }
        }
        drawArMarkers(out)
    }
}

/** Speed-limit roundel (red ring, white face). */
@Composable
fun SpeedLimitSign(limit: Int, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .size(46.dp)
            .background(Color.White, CircleShape)
            .border(5.dp, Color(0xFFD9141C), CircleShape),
        contentAlignment = Alignment.Center
    ) {
        Text(limit.toString(), color = Color.Black, fontWeight = FontWeight.ExtraBold, fontSize = 17.sp)
    }
}

/**
 * Lane-guidance arrows exactly as supplied by the navigation provider: one box per lane,
 * with the recommended lane(s) highlighted. Shared by the AR strip and the DRIVE banner so
 * both screens show the same guidance. Callers only show this when real lane data exists;
 * lanes are never invented from the maneuver alone.
 */
@Composable
fun LaneGuidanceArrows(
    lanes: List<RouteLaneItem>,
    modifier: Modifier = Modifier,
    testTag: String = "lane_guidance_arrows"
) {
    // Keep the familiar AR box size for ordinary junctions; narrow the boxes slightly
    // on very wide junctions so the DRIVE banner still leaves room for road and ETA.
    val laneWidth = if (lanes.size > 5) 28.dp else 34.dp
    val iconSize = if (lanes.size > 5) 20.dp else 24.dp
    Row(
        modifier = modifier.testTag(testTag),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        lanes.forEachIndexed { index, lane ->
            val direction = lane.directions.firstOrNull() ?: ManeuverType.STRAIGHT
            Box(
                modifier = Modifier
                    .size(width = laneWidth, height = 38.dp)
                    .background(
                        if (lane.isRecommended) ArCyan.copy(alpha = 0.30f) else Color(0x66111A23),
                        RoundedCornerShape(6.dp)
                    )
                    .border(
                        1.dp,
                        if (lane.isRecommended) ArCyan else Color(0x662B3948),
                        RoundedCornerShape(6.dp)
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = maneuverArrowIcon(direction),
                    contentDescription = "Lane ${index + 1}: ${maneuverLabel(direction)}" +
                        if (lane.isRecommended) ", recommended" else "",
                    tint = if (lane.isRecommended) Color.White else Color(0xFF7F8F9D),
                    modifier = Modifier.size(iconSize)
                )
            }
        }
    }
}

/**
 * The floating AR instrument strip: the fancy cyan maneuver badge, the instruction,
 * speed limit and current speed, and the lane row when the map carries lane data.
 */
@Composable
fun ArHudStrip(
    navState: NavState,
    speedText: String,
    speedUnit: String,
    speedLimit: Int?,
    modifier: Modifier = Modifier
) {
    val glow = TextStyle(shadow = Shadow(Color.Black.copy(alpha = 0.95f), Offset(0f, 0f), 18f))
    // Roy asked for Orbitron on this strip (2026-12-31). No background panel is drawn
    // behind it: the camera view shows straight through, only text shadow for legibility.
    val context = LocalContext.current
    val orbitron = remember { OrbitronFonts.load(context).family }
    Column(
        modifier = modifier
            .padding(horizontal = 22.dp, vertical = 10.dp)
            .testTag("ar_hud_strip"),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // Roy's on-road declutter (2026-12-31): no destination/maneuver cards, and the
        // fancy circled diamond badge is the only maneuver arrow on this screen. It sits
        // where the plain arrow used to be, beside the instruction.
        Row(
            modifier = Modifier.padding(top = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            ArManeuverBadge(navState = navState, size = 80.dp)
            Text(
                navState.nextInstruction.ifBlank { navState.currentStreet },
                color = Color(0xFFE3EEF5), fontSize = 17.sp, fontWeight = FontWeight.Bold,
                fontFamily = orbitron, maxLines = 2, overflow = TextOverflow.Ellipsis, style = glow,
                modifier = Modifier.width(240.dp).testTag("ar_instruction_text")
            )
            if (speedLimit != null) SpeedLimitSign(speedLimit)
            Row(verticalAlignment = Alignment.Bottom) {
                Text(speedText, color = Color.White, fontSize = 52.sp, fontWeight = FontWeight.ExtraBold,
                    fontFamily = orbitron, style = glow, modifier = Modifier.testTag("ar_speed_text"))
                Text(speedUnit, color = Color(0xFFD5E4EE), fontSize = 13.sp, fontWeight = FontWeight.Bold,
                    fontFamily = orbitron, style = glow, modifier = Modifier.padding(start = 4.dp, bottom = 10.dp))
            }
        }
        if (navState.routeLaneRecommendations.isNotEmpty()) {
            LaneGuidanceArrows(
                lanes = navState.routeLaneRecommendations,
                modifier = Modifier.padding(top = 8.dp),
                testTag = "ar_lane_row"
            )
        }
    }
}


/** Short label for the maneuver badge, e.g. "ENTERING ROADWAY MERGE". */
fun maneuverLabel(type: ManeuverType): String = when (type) {
    ManeuverType.STRAIGHT -> "CONTINUE STRAIGHT"
    ManeuverType.TURN_LEFT -> "TURN LEFT"
    ManeuverType.TURN_RIGHT -> "TURN RIGHT"
    ManeuverType.SLIGHT_LEFT -> "BEAR LEFT"
    ManeuverType.SLIGHT_RIGHT -> "BEAR RIGHT"
    ManeuverType.SHARP_LEFT -> "SHARP LEFT"
    ManeuverType.SHARP_RIGHT -> "SHARP RIGHT"
    ManeuverType.U_TURN -> "MAKE A U-TURN"
    ManeuverType.MERGE -> "ENTERING ROADWAY MERGE"
    ManeuverType.FORK_LEFT -> "KEEP LEFT AT FORK"
    ManeuverType.FORK_RIGHT -> "KEEP RIGHT AT FORK"
    ManeuverType.EXIT_LEFT -> "TAKE EXIT LEFT"
    ManeuverType.EXIT_RIGHT -> "TAKE EXIT RIGHT"
    ManeuverType.ROUNDABOUT -> "ROUNDABOUT AHEAD"
    ManeuverType.DESTINATION -> "ARRIVING AT DESTINATION"
}

/** Cyan diamond maneuver icon inside double cyan rings — Roy's "nice, fancy" arrow. */
@Composable
fun ArManeuverBadge(
    navState: NavState,
    modifier: Modifier = Modifier,
    size: Dp = 104.dp
) {
    Box(
        modifier = modifier.size(size).testTag("ar_maneuver_badge"),
        contentAlignment = Alignment.Center
    ) {
        Box(Modifier.fillMaxSize().border(3.dp, ChevronCyan.copy(alpha = 0.9f), CircleShape))
        Box(Modifier.size(size * 0.846f).border(2.dp, ChevronCyan.copy(alpha = 0.65f), CircleShape))
        Box(
            modifier = Modifier
                .size(size * 0.558f)
                .graphicsLayer { rotationZ = 45f }
                .background(ChevronCyan.copy(alpha = 0.95f), RoundedCornerShape(size * 0.096f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = maneuverArrowIcon(navState.maneuver),
                contentDescription = "Next maneuver: ${maneuverLabel(navState.maneuver)}",
                tint = Color.White,
                modifier = Modifier.size(size * 0.346f).graphicsLayer { rotationZ = -45f }
            )
        }
    }
}
