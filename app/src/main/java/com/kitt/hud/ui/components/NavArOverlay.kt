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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kitt.hud.data.model.NavState
import com.kitt.hud.engine.ar.DevicePose
import com.kitt.hud.engine.route.ArChevronScreen
import com.kitt.hud.engine.route.ArChevronShape
import com.kitt.hud.engine.route.ArProjector
import com.kitt.hud.engine.route.ArRoutePlanner
import com.kitt.hud.engine.route.LatLng
import com.kitt.hud.engine.route.ViewWindow

private val ArCyan = Color(0xFF38C8FF)
private val ArCyanBright = Color(0xFFB8F0FF)
private val ArCyanDeep = Color(0xFF0A72B8)
private val HudBg = Color(0xE6070B10)

/**
 * Draws chevrons whose outline points are fractions (0..1) of the canvas, styled like a factory AR head-up
 * display: translucent glassy cyan with a soft glow and a bright leading edge. Far ones fade out.
 */
fun DrawScope.drawArChevrons(chevrons: List<ArChevronScreen>) {
    // Far to near so close chevrons overlap distant ones.
    for (c in chevrons.sortedByDescending { it.distanceM }) {
        if (c.outline.size < 3) continue
        val path = Path()
        c.outline.forEachIndexed { i, (fx, fy) ->
            val x = fx * size.width
            val y = fy * size.height
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
        val fade = (1.0 - c.distanceM / 95.0).coerceIn(0.15, 1.0).toFloat()
        val minX = c.outline.minOf { it.first } * size.width
        val maxX = c.outline.maxOf { it.first } * size.width
        val minY = c.outline.minOf { it.second } * size.height
        val maxY = c.outline.maxOf { it.second } * size.height
        // Soft outer glow.
        drawPath(path, ArCyan.copy(alpha = 0.18f * fade), style = Stroke(width = 14f, join = androidx.compose.ui.graphics.StrokeJoin.Round))
        drawPath(path, ArCyan.copy(alpha = 0.30f * fade), style = Stroke(width = 6f, join = androidx.compose.ui.graphics.StrokeJoin.Round))
        // Glassy body: lighter on top, deeper at the base, translucent so the road shows through.
        drawPath(
            path = path,
            brush = Brush.verticalGradient(
                colors = listOf(ArCyanBright.copy(alpha = 0.80f * fade), ArCyan.copy(alpha = 0.62f * fade), ArCyanDeep.copy(alpha = 0.50f * fade)),
                startY = minY, endY = maxY.coerceAtLeast(minY + 1f)
            )
        )
        // Specular sweep across the chevron.
        drawPath(
            path = path,
            brush = Brush.horizontalGradient(
                colors = listOf(Color.White.copy(alpha = 0.0f), Color.White.copy(alpha = 0.28f * fade), Color.White.copy(alpha = 0.0f)),
                startX = minX, endX = maxX.coerceAtLeast(minX + 1f)
            )
        )
        drawPath(path, Color.White.copy(alpha = 0.65f * fade), style = Stroke(width = 1.8f, join = androidx.compose.ui.graphics.StrokeJoin.Round))
    }
}

/** Overlay for ARCore mode: chevrons were already projected by the Geospatial session. */
@Composable
fun ArChevronCanvas(chevrons: List<ArChevronScreen>, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.fillMaxSize().testTag("ar_chevron_canvas")) { drawArChevrons(chevrons) }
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
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier.fillMaxSize().testTag("sensor_ar_canvas")) {
        val p = pose.value ?: return@Canvas
        val cam = camera ?: return@Canvas
        val projector = ArProjector(1f, 1f, window = window, cameraHeightM = 1.3)
        val out = ArrayList<ArChevronScreen>(targets.size)
        for (t in targets) {
            val pts = ArChevronShape.offsetsEastNorth(t.bearingDeg).mapNotNull { (e, n) ->
                projector.project(
                    cam, p.headingDeg, p.pitchDeg,
                    ArChevronShape.offsetPoint(t.position, e, n),
                    0.0, p.rollDeg
                )?.let { it.x to it.y }
            }
            if (pts.size == 6) out.add(ArChevronScreen(pts, t.distanceAheadM))
        }
        drawArChevrons(out)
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
 * The floating AR instrument strip: next-turn arrow + distance + street, ETA / time / distance
 * remaining, speed limit and current speed, and the lane row when the map carries lane data.
 */
@Composable
fun ArHudStrip(
    navState: NavState,
    speedText: String,
    speedUnit: String,
    speedLimit: Int?,
    modifier: Modifier = Modifier
) {
    val glow = TextStyle(shadow = Shadow(Color.Black.copy(alpha = 0.85f), Offset(0f, 0f), 10f))
    Column(
        modifier = modifier
            .background(
                Brush.verticalGradient(listOf(Color.Transparent, Color(0x99000000), Color(0xB3000000))),
                RoundedCornerShape(22.dp)
            )
            .padding(horizontal = 22.dp, vertical = 10.dp)
            .testTag("ar_hud_strip"),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // Route line like a factory HUD: distance to the turn | ETA | distance left, with a thin guide line.
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Text(navState.nextTurnDistanceText, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold, style = glow,
                modifier = Modifier.testTag("ar_next_turn_distance"))
            Box(Modifier.width(150.dp).height(2.dp).background(Brush.horizontalGradient(listOf(ArCyan, ArCyan.copy(alpha = 0.1f)))))
            Text(navState.etaText, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold, style = glow)
            Box(Modifier.width(60.dp).height(2.dp).background(Brush.horizontalGradient(listOf(ArCyan.copy(alpha = 0.1f), ArCyan))))
            Text("${navState.remainingTimeText} · ${navState.remainingDistanceText}", color = Color(0xFFD5E4EE), fontSize = 14.sp, style = glow)
        }
        Row(
            modifier = Modifier.padding(top = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            Icon(
                imageVector = maneuverArrowIcon(navState.maneuver),
                contentDescription = "Next maneuver",
                tint = ArCyanBright,
                modifier = Modifier.size(52.dp)
            )
            Text(
                navState.nextInstruction.ifBlank { navState.currentStreet },
                color = Color(0xFFE3EEF5), fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, style = glow,
                modifier = Modifier.width(170.dp)
            )
            if (speedLimit != null) SpeedLimitSign(speedLimit)
            Row(verticalAlignment = Alignment.Bottom) {
                Text(speedText, color = Color.White, fontSize = 52.sp, fontWeight = FontWeight.ExtraBold, fontStyle = FontStyle.Italic,
                    style = glow, modifier = Modifier.testTag("ar_speed_text"))
                Text(speedUnit, color = Color(0xFFD5E4EE), fontSize = 13.sp, style = glow, modifier = Modifier.padding(start = 4.dp, bottom = 10.dp))
            }
        }
        if (navState.routeLaneRecommendations.isNotEmpty()) {
            Row(
                modifier = Modifier.padding(top = 8.dp).testTag("ar_lane_row"),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                navState.routeLaneRecommendations.forEach { lane ->
                    Box(
                        modifier = Modifier
                            .size(width = 34.dp, height = 38.dp)
                            .background(if (lane.isRecommended) ArCyan.copy(alpha = 0.30f) else Color(0x66111A23), RoundedCornerShape(6.dp))
                            .border(1.dp, if (lane.isRecommended) ArCyan else Color(0x662B3948), RoundedCornerShape(6.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = maneuverArrowIcon(lane.directions.firstOrNull() ?: com.kitt.hud.data.model.ManeuverType.STRAIGHT),
                            contentDescription = null,
                            tint = if (lane.isRecommended) Color.White else Color(0xFF7F8F9D),
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }
            }
        }
    }
}
