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

/** Draws chevrons whose outline points are fractions (0..1) of the canvas. Far ones fade out. */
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
        val alpha = (1.0 - c.distanceM / 95.0).coerceIn(0.18, 0.95).toFloat()
        val minY = c.outline.minOf { it.second } * size.height
        val maxY = c.outline.maxOf { it.second } * size.height
        drawPath(
            path = path,
            brush = Brush.verticalGradient(
                colors = listOf(ArCyanBright.copy(alpha = alpha), ArCyan.copy(alpha = alpha), ArCyanDeep.copy(alpha = alpha)),
                startY = minY, endY = maxY.coerceAtLeast(minY + 1f)
            )
        )
        drawPath(path = path, color = Color.White.copy(alpha = alpha * 0.55f), style = Stroke(width = 1.6f))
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
    Column(
        modifier = modifier
            .background(HudBg, RoundedCornerShape(16.dp))
            .border(BorderStroke(1.dp, ArCyan.copy(alpha = 0.55f)), RoundedCornerShape(16.dp))
            .padding(horizontal = 16.dp, vertical = 10.dp)
            .testTag("ar_hud_strip"),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Icon(
                imageVector = maneuverArrowIcon(navState.maneuver),
                contentDescription = "Next maneuver",
                tint = ArCyanBright,
                modifier = Modifier.size(46.dp)
            )
            Column(Modifier.width(150.dp)) {
                Text(navState.nextTurnDistanceText, color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.ExtraBold,
                    modifier = Modifier.testTag("ar_next_turn_distance"))
                Text(
                    navState.nextInstruction.ifBlank { navState.currentStreet },
                    color = Color(0xFFB4C3D0), fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis
                )
            }
            Box(Modifier.width(1.dp).height(44.dp).background(Color(0xFF2B3948)))
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(navState.etaText, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Text("${navState.remainingTimeText} · ${navState.remainingDistanceText}", color = Color(0xFF93A1AE), fontSize = 11.sp)
            }
            Box(Modifier.width(1.dp).height(44.dp).background(Color(0xFF2B3948)))
            if (speedLimit != null) SpeedLimitSign(speedLimit)
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(speedText, color = Color.White, fontSize = 34.sp, fontWeight = FontWeight.ExtraBold,
                    modifier = Modifier.testTag("ar_speed_text"))
                Text(speedUnit, color = Color(0xFF93A1AE), fontSize = 11.sp)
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
                            .background(if (lane.isRecommended) ArCyan.copy(alpha = 0.28f) else Color(0xFF111A23), RoundedCornerShape(6.dp))
                            .border(1.dp, if (lane.isRecommended) ArCyan else Color(0xFF2B3948), RoundedCornerShape(6.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = maneuverArrowIcon(lane.directions.firstOrNull() ?: com.kitt.hud.data.model.ManeuverType.STRAIGHT),
                            contentDescription = null,
                            tint = if (lane.isRecommended) Color.White else Color(0xFF5F6F7D),
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }
            }
        }
    }
}
