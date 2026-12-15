package com.kitt.hud.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Event
import androidx.compose.material.icons.filled.Route
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kitt.hud.data.model.CompassState
import com.kitt.hud.data.model.DriveDisplayState
import com.kitt.hud.data.model.LaneBoundary
import com.kitt.hud.data.model.ManeuverType
import com.kitt.hud.data.model.NavState
import com.kitt.hud.data.model.SpeedSource
import com.kitt.hud.data.model.SpeedUnit
import com.kitt.hud.ui.theme.LocalKittColors
import kotlin.math.roundToInt

internal val ArHudGlassDark = Color(0xE6080D14)
internal val ArHudGlassDeep = Color(0xF0060A10)
internal val ArHudNeonGreen = Color(0xFF22FF66)
internal val ArHudEmeraldTeal = Color(0xFF005C4B)
internal val ArHudEmeraldTealDark = Color(0xFF004538)
internal val ArHudEmeraldBorder = Color(0xFF1CC48E)
internal val ArHudLaneBlue = Color(0xFF0088FF)
internal val ArHudLaneBlueBright = Color(0xFF39C4FF)
internal val ArHudMetallicRim = Color(0xFF5D6A7D)
internal val ArHudSubtleBorder = Color(0xFF2A3546)

sealed class RoadTextSegment {
    data class Plain(val text: String) : RoadTextSegment()
    data class Shield(val routeCode: String) : RoadTextSegment()
}

private val HIGHWAY_ROUTE_REGEX = Regex(
    """\b((?:I|US|GA|SR|HWY|RT|STATE\s+RT)[\s-]?\d+[A-Z]?|\d{2,3}[A-Z]?)\b""",
    RegexOption.IGNORE_CASE
)

/**
 * Dynamically splits a live navigation instruction/road string into plain text and inline
 * highway route shield tokens (e.g., "toward 166 WEST" -> ["toward", Shield("166"), "WEST"]).
 * Strictly preserves original content and never invents route shields when none exist.
 */
fun parseHighwayShieldSegments(rawText: String): List<RoadTextSegment> {
    val text = rawText.trim()
    if (text.isEmpty()) return emptyList()
    val segments = mutableListOf<RoadTextSegment>()
    var cursor = 0
    for (match in HIGHWAY_ROUTE_REGEX.findAll(text)) {
        val candidate = match.groupValues[1].trim()
        // Ignore distance numbers immediately followed by units (e.g., "500 ft", "100 m")
        val after = text.substring(match.range.last + 1).trimStart()
        val isDistanceUnit = after.startsWith("ft", ignoreCase = true) ||
            after.startsWith("mi", ignoreCase = true) ||
            after.startsWith("km", ignoreCase = true) ||
            after.startsWith("yd", ignoreCase = true) ||
            after.startsWith("m ", ignoreCase = true) ||
            after.equals("m", ignoreCase = true)
        if (isDistanceUnit) continue

        if (match.range.first > cursor) {
            val prefix = text.substring(cursor, match.range.first).trim()
            if (prefix.isNotEmpty()) segments.add(RoadTextSegment.Plain(prefix))
        }
        val cleanCode = candidate.uppercase()
            .replace(Regex("""^(?:GA|SR|HWY|RT|STATE\s+RT)[\s-]+"""), "")
            .replace("  ", " ")
        segments.add(RoadTextSegment.Shield(cleanCode))
        cursor = match.range.last + 1
    }
    if (cursor < text.length) {
        val tail = text.substring(cursor).trim()
        if (tail.isNotEmpty()) segments.add(RoadTextSegment.Plain(tail))
    }
    return if (segments.isEmpty()) listOf(RoadTextSegment.Plain(text)) else segments
}

/**
 * Returns true when an active navigation maneuver warrants projecting the 3D glowing curved
 * turn arrow on the detected road corridor instead of straight highway forward chevrons.
 */
fun shouldRender3dTurnArrow(navState: NavState): Boolean {
    if (!navState.isActive) return false
    return navState.maneuver in setOf(
        ManeuverType.TURN_LEFT,
        ManeuverType.TURN_RIGHT,
        ManeuverType.SLIGHT_LEFT,
        ManeuverType.SLIGHT_RIGHT,
        ManeuverType.SHARP_LEFT,
        ManeuverType.SHARP_RIGHT,
        ManeuverType.EXIT_LEFT,
        ManeuverType.EXIT_RIGHT,
        ManeuverType.FORK_LEFT,
        ManeuverType.FORK_RIGHT,
        ManeuverType.U_TURN
    )
}

/**
 * Dynamic Center Road Augmented Reality Overlay Canvas:
 * - Faithfully reproduces the luminous neon-green road corridor and stacked perspective chevrons
 *   from K.I.T.T._AR_Highway_Navigation_HUD_21135599.png when cruising straight.
 * - Dynamically switches to a 3D extruded translucent glowing green curved turn arrow
 *   (inspired by AUGMENTED_REALITY_NAV_5f723f36.png) when an active turn/exit maneuver is imminent.
 * - Strictly bound to live detected lane geometry; hidden completely when [isReliable] is false.
 */
@Composable
fun ArRoadLaneOverlayCanvas(
    leftLane: LaneBoundary?,
    rightLane: LaneBoundary?,
    isReliable: Boolean,
    navState: NavState = NavState(),
    modifier: Modifier = Modifier
) {
    if (!isReliable) return

    val infinite = rememberInfiniteTransition(label = "ar_chevron_flow")
    val flowPhase by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1400, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "chevron_phase"
    )

    Canvas(modifier = modifier) {
        fun drawBoundaryRail(boundary: LaneBoundary) {
            if (boundary.points.size < 2) return
            val path = Path()
            boundary.points.forEachIndexed { idx, (nx, ny) ->
                val px = nx * size.width
                val py = ny * size.height
                if (idx == 0) path.moveTo(px, py) else path.lineTo(px, py)
            }
            val effect = if (boundary.isDashed) {
                PathEffect.dashPathEffect(floatArrayOf(24f, 16f), 0f)
            } else null

            // Wide soft neon emerald glow
            drawPath(
                path = path,
                color = ArHudNeonGreen.copy(alpha = 0.28f),
                style = Stroke(width = 16f, cap = StrokeCap.Round, pathEffect = effect)
            )
            // Crisp bright neon-green rail
            drawPath(
                path = path,
                color = ArHudNeonGreen,
                style = Stroke(width = 5.2f, cap = StrokeCap.Round, pathEffect = effect)
            )
        }

        val hasCorridor = leftLane != null &&
            rightLane != null &&
            leftLane.points.size >= 2 &&
            rightLane.points.size >= 2

        if (hasCorridor) {
            val lPts = leftLane.points.sortedBy { it.second }  // top (near horizon) -> bottom (near bumper)
            val rPts = rightLane.points.sortedBy { it.second }

            val corridor = Path().apply {
                lPts.forEachIndexed { i, (nx, ny) ->
                    val px = nx * size.width
                    val py = ny * size.height
                    if (i == 0) moveTo(px, py) else lineTo(px, py)
                }
                rPts.reversed().forEach { (nx, ny) ->
                    lineTo(nx * size.width, ny * size.height)
                }
                close()
            }

            // Luminous translucent green highway carpet (K.I.T.T._AR_Highway_Navigation_HUD_21135599.png)
            drawPath(
                path = corridor,
                brush = Brush.verticalGradient(
                    colors = listOf(
                        ArHudNeonGreen.copy(alpha = 0.14f),
                        ArHudNeonGreen.copy(alpha = 0.34f)
                    ),
                    startY = lPts.first().second * size.height,
                    endY = lPts.last().second * size.height
                )
            )

            // Horizon cap bar connecting top of left & right ego rails
            drawLine(
                color = ArHudNeonGreen.copy(alpha = 0.85f),
                start = Offset(lPts.first().first * size.width, lPts.first().second * size.height),
                end = Offset(rPts.first().first * size.width, rPts.first().second * size.height),
                strokeWidth = 3.5f,
                cap = StrokeCap.Round
            )

            // Helper to sample lane left/right X & Y at normalized depth t (0 = horizon, 1 = bottom)
            fun sampleLaneSpan(t: Float): Triple<Float, Float, Float> {
                val clamped = t.coerceIn(0f, 1f)
                val lx = interpolateAxis(lPts.map { it.first }, clamped) * size.width
                val rx = interpolateAxis(rPts.map { it.first }, clamped) * size.width
                val ly = interpolateAxis(lPts.map { it.second }, clamped) * size.height
                val ry = interpolateAxis(rPts.map { it.second }, clamped) * size.height
                return Triple(lx, rx, (ly + ry) * 0.5f)
            }

            if (shouldRender3dTurnArrow(navState)) {
                val turnLeft = navState.maneuver in setOf(
                    ManeuverType.TURN_LEFT,
                    ManeuverType.SLIGHT_LEFT,
                    ManeuverType.SHARP_LEFT,
                    ManeuverType.EXIT_LEFT,
                    ManeuverType.FORK_LEFT,
                    ManeuverType.U_TURN
                )
                draw3dPerspectiveTurnArrow(
                    sampleSpan = ::sampleLaneSpan,
                    turnLeft = turnLeft
                )
            } else {
                drawPerspectiveForwardChevrons(
                    sampleSpan = ::sampleLaneSpan,
                    phase = flowPhase
                )
            }
        }

        leftLane?.let { drawBoundaryRail(it) }
        rightLane?.let { drawBoundaryRail(it) }
    }
}

private fun interpolateAxis(values: List<Float>, t: Float): Float {
    if (values.isEmpty()) return 0.5f
    if (values.size == 1) return values[0]
    val scaled = t * (values.size - 1)
    val lo = scaled.toInt().coerceIn(0, values.size - 2)
    val frac = scaled - lo
    return values[lo] + (values[lo + 1] - values[lo]) * frac
}

/**
 * Draws 3 stacked perspective neon-green chevrons flowing forward along the ego lane corridor,
 * matching K.I.T.T._AR_Highway_Navigation_HUD_21135599.png.
 */
private fun DrawScope.drawPerspectiveForwardChevrons(
    sampleSpan: (Float) -> Triple<Float, Float, Float>,
    phase: Float
) {
    val baseDepths = listOf(0.84f, 0.62f, 0.42f)
    baseDepths.forEachIndexed { idx, baseT ->
        val animatedT = (baseT - phase * 0.14f).coerceIn(0.28f, 0.90f)
        val (lx, rx, cy) = sampleSpan(animatedT)
        val laneW = (rx - lx).coerceAtLeast(24f)
        val cx = (lx + rx) * 0.5f
        val halfW = laneW * 0.24f
        val tipLift = laneW * 0.11f
        val thick = (laneW * 0.065f).coerceIn(5f, 18f)
        val alpha = (0.92f - idx * 0.16f).coerceIn(0.45f, 0.95f)

        val chevron = Path().apply {
            moveTo(cx, cy - tipLift)
            lineTo(cx + halfW, cy + tipLift * 0.65f)
            lineTo(cx + halfW, cy + tipLift * 0.65f + thick)
            lineTo(cx, cy - tipLift + thick)
            lineTo(cx - halfW, cy + tipLift * 0.65f + thick)
            lineTo(cx - halfW, cy + tipLift * 0.65f)
            close()
        }
        drawPath(path = chevron, color = ArHudNeonGreen.copy(alpha = alpha))
        drawPath(
            path = chevron,
            color = Color.White.copy(alpha = alpha * 0.45f),
            style = Stroke(width = 1.6f, join = StrokeJoin.Miter)
        )
    }
}

/**
 * Draws a 3D extruded glowing translucent emerald curved turn arrow projected onto the ego lane
 * (inspired by AUGMENTED_REALITY_NAV_5f723f36.png) when an imminent turn or exit maneuver is active.
 */
private fun DrawScope.draw3dPerspectiveTurnArrow(
    sampleSpan: (Float) -> Triple<Float, Float, Float>,
    turnLeft: Boolean
) {
    val dir = if (turnLeft) -1f else 1f
    val (botL, botR, botY) = sampleSpan(0.84f)
    val (midL, midR, midY) = sampleSpan(0.56f)
    val (topL, topR, topY) = sampleSpan(0.38f)

    val botCx = (botL + botR) * 0.5f
    val botW = (botR - botL).coerceAtLeast(48f)
    val midCx = (midL + midR) * 0.5f
    val topW = (topR - topL).coerceAtLeast(32f)

    val stemHalfBot = botW * 0.12f
    val stemHalfMid = topW * 0.11f
    val turnReach = botW * 0.36f * dir
    val headTipX = midCx + turnReach * 1.28f
    val headTipY = topY + (midY - topY) * 0.25f
    val extrudeY = (botY - midY).coerceAtLeast(18f) * 0.16f

    fun buildArrowTopPath(yOffset: Float): Path {
        return Path().apply {
            // Base left/right of stem at bottom
            moveTo(botCx - stemHalfBot, botY + yOffset)
            // Outer curve up to turn bend
            quadraticTo(
                botCx - stemHalfMid * dir,
                midY + yOffset,
                midCx + turnReach * 0.65f,
                headTipY - topW * 0.08f + yOffset
            )
            // Upper wing of arrowhead
            lineTo(midCx + turnReach * 0.55f, headTipY - topW * 0.22f + yOffset)
            // Sharp arrowhead tip
            lineTo(headTipX, headTipY + yOffset)
            // Lower wing of arrowhead
            lineTo(midCx + turnReach * 0.55f, headTipY + topW * 0.22f + yOffset)
            lineTo(midCx + turnReach * 0.60f, headTipY + topW * 0.10f + yOffset)
            // Inner curve back down to base
            quadraticTo(
                botCx + stemHalfMid * dir,
                midY + topW * 0.12f + yOffset,
                botCx + stemHalfBot,
                botY + yOffset
            )
            close()
        }
    }

    val shadowBase = buildArrowTopPath(extrudeY)
    val topFace = buildArrowTopPath(0f)

    // 3D translucent bottom extrusion wall
    drawPath(
        path = shadowBase,
        color = Color(0xFF0B8A4E).copy(alpha = 0.42f)
    )
    drawPath(
        path = shadowBase,
        color = ArHudNeonGreen.copy(alpha = 0.55f),
        style = Stroke(width = 2.2f, join = StrokeJoin.Round)
    )
    // Vertical glowing 3D pillar edge at base of stem
    drawLine(
        color = ArHudNeonGreen.copy(alpha = 0.85f),
        start = Offset(botCx - stemHalfBot, botY),
        end = Offset(botCx - stemHalfBot, botY + extrudeY),
        strokeWidth = 2.5f
    )
    drawLine(
        color = ArHudNeonGreen.copy(alpha = 0.85f),
        start = Offset(botCx + stemHalfBot, botY),
        end = Offset(botCx + stemHalfBot, botY + extrudeY),
        strokeWidth = 2.5f
    )
    // Top luminous neon face
    drawPath(
        path = topFace,
        brush = Brush.verticalGradient(
            colors = listOf(
                Color(0xFF7BFFB5).copy(alpha = 0.86f),
                ArHudNeonGreen.copy(alpha = 0.62f)
            ),
            startY = topY,
            endY = botY
        )
    )
    drawPath(
        path = topFace,
        color = Color(0xFFB8FFD8),
        style = Stroke(width = 3.0f, join = StrokeJoin.Round)
    )
}

/**
 * Unified Sculpted Bottom AR Navigation Console Bar
 * Faithfully matches K.I.T.T._AR_Highway_Navigation_HUD_21135599.png & GOOGLE_MAPS_INFO_b4ed6f11.png:
 * - Left: Circular metallic speedometer pod with sweeping neon-green speed arc, bold speed value,
 *   tappable MPH/KMH unit badge, and live OBD-II/GPS source indicator.
 * - Center: Sculpted obsidian bar with vertical glowing green dividers for TIME LEFT, DISTANCE LEFT, and ETA.
 * - Right: Symmetric circular metallic compass pod with crimson north pointer triangle & bold cardinal heading.
 */
@Composable
fun ArBottomInstrumentStrip(
    driveDisplay: DriveDisplayState,
    unit: SpeedUnit,
    navState: NavState,
    compassState: CompassState,
    onToggleSpeedUnit: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalKittColors.current
    val sourceAccent = when (driveDisplay.speedSource) {
        SpeedSource.OBD_II -> ArHudNeonGreen
        SpeedSource.GPS -> colors.ledAmber
        SpeedSource.NONE -> colors.textMuted
    }
    val maxScaleSpeed = if (unit == SpeedUnit.MPH) 100f else 160f
    val speedFraction = ((driveDisplay.exactSpeedValue ?: driveDisplay.speedDisplayValue?.toFloat() ?: 0f) / maxScaleSpeed)
        .coerceIn(0f, 1f)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(84.dp)
            .testTag("ar_nav_bottom_strip")
    ) {
        // Center sculpted dark HUD console dock sitting flush along bottom
        Row(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(horizontal = 36.dp)
                .height(64.dp)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            Color(0xE810161F),
                            Color(0xF6060A0F)
                        )
                    ),
                    RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomStart = 12.dp, bottomEnd = 12.dp)
                )
                .border(
                    width = 1.2.dp,
                    brush = Brush.horizontalGradient(
                        colors = listOf(
                            ArHudNeonGreen.copy(alpha = 0.65f),
                            ArHudMetallicRim.copy(alpha = 0.75f),
                            ArHudMetallicRim.copy(alpha = 0.75f),
                            ArHudNeonGreen.copy(alpha = 0.55f)
                        )
                    ),
                    shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomStart = 12.dp, bottomEnd = 12.dp)
                )
                .padding(start = 62.dp, end = 58.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceEvenly
        ) {
            SculptedMetricCell(
                icon = Icons.Outlined.Timer,
                label = "TIME LEFT",
                value = navState.remainingTimeText,
                valueColor = ArHudNeonGreen,
                modifier = Modifier
                    .weight(1f)
                    .testTag("ar_nav_remaining_time")
            )
            GreenVerticalDivider()
            SculptedMetricCell(
                icon = Icons.Filled.Route,
                label = if (navState.isDistanceExperimental) "DIST (EST)" else "DISTANCE LEFT",
                value = navState.remainingDistanceText,
                valueColor = Color.White,
                modifier = Modifier
                    .weight(1f)
                    .testTag("ar_nav_remaining_distance")
            )
            GreenVerticalDivider()
            SculptedMetricCell(
                icon = Icons.Filled.Event,
                label = "ETA",
                value = navState.etaText,
                valueColor = Color.White,
                modifier = Modifier
                    .weight(1f)
                    .testTag("ar_nav_eta")
            )
        }

        // Bottom-Left Circular Speedometer Pod with neon-green progress arc
        Box(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .size(84.dp),
            contentAlignment = Alignment.Center
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val radius = size.minDimension * 0.48f
                val center = Offset(size.width * 0.5f, size.height * 0.5f)
                // Dark brushed metallic bezel & deep face
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(Color(0xFF101620), Color(0xFF04070B)),
                        center = center,
                        radius = radius
                    ),
                    radius = radius,
                    center = center
                )
                drawCircle(
                    brush = Brush.linearGradient(
                        colors = listOf(Color(0xFF8B99AD), Color(0xFF28313E), Color(0xFF637082))
                    ),
                    radius = radius,
                    center = center,
                    style = Stroke(width = 3.2f)
                )
                // Background arc track
                val arcInset = 7f
                val arcSize = Size(size.width - arcInset * 2, size.height - arcInset * 2)
                drawArc(
                    color = Color.White.copy(alpha = 0.14f),
                    startAngle = 145f,
                    sweepAngle = 250f,
                    useCenter = false,
                    topLeft = Offset(arcInset, arcInset),
                    size = arcSize,
                    style = Stroke(width = 5.5f, cap = StrokeCap.Round)
                )
                // Dynamic glowing neon-green speed arc
                if (speedFraction > 0.01f) {
                    drawArc(
                        color = ArHudNeonGreen.copy(alpha = 0.30f),
                        startAngle = 145f,
                        sweepAngle = 250f * speedFraction,
                        useCenter = false,
                        topLeft = Offset(arcInset, arcInset),
                        size = arcSize,
                        style = Stroke(width = 10f, cap = StrokeCap.Round)
                    )
                    drawArc(
                        color = ArHudNeonGreen,
                        startAngle = 145f,
                        sweepAngle = 250f * speedFraction,
                        useCenter = false,
                        topLeft = Offset(arcInset, arcInset),
                        size = arcSize,
                        style = Stroke(width = 5.5f, cap = StrokeCap.Round)
                    )
                }
            }

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Text(
                    text = driveDisplay.speedDisplayValue?.toString() ?: "---",
                    style = MaterialTheme.typography.headlineMedium.copy(
                        fontSize = 27.sp,
                        fontWeight = FontWeight.Black,
                        fontStyle = FontStyle.Italic
                    ),
                    color = Color.White,
                    maxLines = 1,
                    modifier = Modifier.testTag("ar_nav_speed_value")
                )
                Box(
                    modifier = Modifier
                        .clickable(onClick = onToggleSpeedUnit)
                        .padding(horizontal = 8.dp, vertical = 1.dp)
                        .testTag("ar_nav_unit_toggle"),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = unit.label,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.8.sp
                        ),
                        color = Color.White.copy(alpha = 0.90f),
                        maxLines = 1
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(5.dp)
                            .background(sourceAccent, CircleShape)
                    )
                    Text(
                        text = when (driveDisplay.speedSource) {
                            SpeedSource.OBD_II -> "OBD-II"
                            SpeedSource.GPS -> "GPS"
                            SpeedSource.NONE -> "---"
                        },
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 7.5.sp,
                            fontWeight = FontWeight.Bold
                        ),
                        color = sourceAccent,
                        maxLines = 1,
                        modifier = Modifier.testTag("speed_source_indicator")
                    )
                }
            }
        }

        // Bottom-Right Circular Metallic Compass Pod (matching Image 5)
        Box(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .size(80.dp)
                .semantics(mergeDescendants = true) {}
                .testTag("ar_nav_compass"),
            contentAlignment = Alignment.Center
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val radius = size.minDimension * 0.48f
                val center = Offset(size.width * 0.5f, size.height * 0.5f)
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(Color(0xFF141A24), Color(0xFF05080D)),
                        center = center,
                        radius = radius
                    ),
                    radius = radius,
                    center = center
                )
                drawCircle(
                    brush = Brush.linearGradient(
                        colors = listOf(Color(0xFF8C99AC), Color(0xFF2B3442), Color(0xFF5D6A7D))
                    ),
                    radius = radius,
                    center = center,
                    style = Stroke(width = 3.0f)
                )
                // Red north / heading pointer triangle at top center
                val tipY = center.y - radius * 0.72f
                val baseY = center.y - radius * 0.34f
                val halfBase = radius * 0.20f
                val pointer = Path().apply {
                    moveTo(center.x, tipY)
                    lineTo(center.x + halfBase, baseY)
                    lineTo(center.x - halfBase, baseY)
                    close()
                }
                drawPath(path = pointer, color = Color(0xFFE52525))
            }

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.padding(top = 14.dp)
            ) {
                Text(
                    text = compassState.cardinal,
                    style = MaterialTheme.typography.titleLarge.copy(
                        fontSize = 21.sp,
                        fontWeight = FontWeight.ExtraBold
                    ),
                    color = Color.White,
                    maxLines = 1
                )
                Text(
                    text = compassState.headingDeg?.let { "${it.roundToInt()}°" } ?: "---°",
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 8.5.sp),
                    color = Color.White.copy(alpha = 0.65f),
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun GreenVerticalDivider() {
    Box(
        modifier = Modifier
            .width(1.5.dp)
            .height(38.dp)
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        ArHudNeonGreen.copy(alpha = 0.15f),
                        ArHudNeonGreen.copy(alpha = 0.75f),
                        ArHudNeonGreen.copy(alpha = 0.15f)
                    )
                )
            )
    )
}

@Composable
private fun SculptedMetricCell(
    icon: ImageVector,
    label: String,
    value: String,
    valueColor: Color,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.padding(horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = Color.White.copy(alpha = 0.88f),
                modifier = Modifier.size(16.dp)
            )
            Text(
                text = value,
                style = MaterialTheme.typography.titleMedium.copy(
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold
                ),
                color = valueColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(
                fontSize = 8.5.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 0.7.sp
            ),
            color = Color.White.copy(alpha = 0.72f),
            maxLines = 1
        )
    }
}
