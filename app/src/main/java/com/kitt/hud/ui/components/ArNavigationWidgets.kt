package com.kitt.hud.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.Crop
import androidx.compose.material.icons.filled.EditLocationAlt
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.GpsOff
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material.icons.filled.SatelliteAlt
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kitt.hud.data.model.GpsState
import com.kitt.hud.data.model.LaneVisionState
import com.kitt.hud.data.model.ManeuverType
import com.kitt.hud.data.model.NavState
import com.kitt.hud.data.model.ObdConnectionState
import com.kitt.hud.data.model.ObdDiagnostics
import com.kitt.hud.data.model.SystemWatchState
import com.kitt.hud.data.model.VoiceState
import com.kitt.hud.ui.theme.LocalKittColors
import java.util.Locale
import kotlin.math.abs

private val LeftWingShape = GenericShape { size, _ ->
    val slant = (size.height * 0.45f).coerceAtMost(size.width * 0.14f)
    moveTo(0f, 0f)
    lineTo(size.width, 0f)
    lineTo(size.width - slant, size.height)
    lineTo(0f, size.height)
    close()
}

private val RightWingShape = GenericShape { size, _ ->
    val slant = (size.height * 0.45f).coerceAtMost(size.width * 0.14f)
    moveTo(0f, 0f)
    lineTo(size.width, 0f)
    lineTo(size.width, size.height)
    lineTo(slant, size.height)
    close()
}

/**
 * Top AR NAVIGATION Split-Wing Header (modeled directly on K.I.T.T._AR_Highway_Navigation_HUD_21135599.png):
 * - Left angled wing: Menu | Red 9-bar K.I.T.T. equalizer | "K.I.T.T. AR NAVIGATION" | live street strip
 * - Open transparent windshield sky between the wings
 * - Right angled wing: Satellite GPS | Blue Bluetooth OBD | Glowing green CONNECTED | quick-action controls
 */
@Composable
fun ArNavTopHeader(
    voiceState: VoiceState,
    gpsState: GpsState,
    obdDiagnostics: ObdDiagnostics,
    navState: NavState,
    isVehicleMoving: Boolean,
    isRecordingVideo: Boolean,
    micLabel: String,
    onToggleMic: () -> Unit,
    trip: com.kitt.hud.data.model.ActiveJourneyState,
    onToggleJourneyRecording: () -> Unit,
    showCalibrationPanel: Boolean,
    onOpenMenu: () -> Unit,
    onVoiceTap: () -> Unit,
    onOpenObdLink: () -> Unit,
    onOpenDestinationEntry: () -> Unit,
    onToggleCalibration: () -> Unit,
    onToggleVideoRecord: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalKittColors.current
    val obdConnected = obdDiagnostics.connectionState == ObdConnectionState.CONNECTED
    val btConnected = obdDiagnostics.bluetoothConnected

    Row(
        modifier = modifier
            .fillMaxWidth()
            .testTag("ar_nav_top_header"),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        // Left Angled Obsidian Wing
        Row(
            modifier = Modifier
                .weight(1f, fill = false)
                .clip(LeftWingShape)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(Color(0xF011161F), Color(0xE0070B11))
                    )
                )
                .border(1.dp, ArHudSubtleBorder.copy(alpha = 0.85f), LeftWingShape)
                .padding(start = 6.dp, end = 24.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            HamburgerMenuButton(onClick = onOpenMenu)

            // Iconic 9-bar horizontal red K.I.T.T. equalizer voice modulator (matches Image 5)
            ArKittEqualizerBar(
                voiceState = voiceState,
                onClick = onVoiceTap,
                modifier = Modifier.testTag("ar_nav_voice_modulator")
            )

            Column(verticalArrangement = Arrangement.Center) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Text(
                        text = "K.I.T.T.",
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontWeight = FontWeight.Black,
                            fontStyle = FontStyle.Italic,
                            letterSpacing = 0.8.sp
                        ),
                        color = Color.White,
                        maxLines = 1
                    )
                    Text(
                        text = "AR NAVIGATION",
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontWeight = FontWeight.ExtraBold,
                            fontStyle = FontStyle.Italic,
                            letterSpacing = 1.0.sp
                        ),
                        color = Color.White,
                        maxLines = 1,
                        modifier = Modifier.testTag("ar_nav_title")
                    )
                }
                if (navState.isActive && navState.currentStreet.isNotBlank()) {
                    Text(
                        text = navState.currentStreet.uppercase(Locale.US),
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold
                        ),
                        color = ArHudNeonGreen,
                        maxLines = 1,
                        modifier = Modifier
                            .widthIn(max = 210.dp)
                            .basicMarquee()
                            .testTag("vision_green_street_strip")
                    )
                }
            }
        }

        // Right Angled Status & Quick-Controls Wing
        Row(
            modifier = Modifier
                .clip(RightWingShape)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(Color(0xF011161F), Color(0xE0070B11))
                    )
                )
                .border(1.dp, ArHudSubtleBorder.copy(alpha = 0.85f), RightWingShape)
                .padding(start = 24.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            // Satellite GPS badge
            Row(
                modifier = Modifier
                    .padding(horizontal = 4.dp, vertical = 4.dp)
                    .testTag("ar_nav_gps_status"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(
                    imageVector = if (gpsState.hasFix) Icons.Filled.SatelliteAlt else Icons.Filled.GpsOff,
                    contentDescription = "GPS status",
                    tint = if (gpsState.hasFix) Color.White else colors.ledAmber,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = if (gpsState.hasFix) "GPS" else "NO GPS",
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    ),
                    color = if (gpsState.hasFix) Color.White else colors.ledAmber,
                    maxLines = 1
                )
            }

            // Blue Bluetooth OBD + Glowing Green Link Connected status (tappable -> K.I.T.T. LINK)
            val linkColor = when {
                obdConnected -> ArHudNeonGreen
                btConnected || obdDiagnostics.connectionState == ObdConnectionState.RECONNECTING -> colors.ledAmber
                else -> colors.textMuted
            }
            val linkText = when {
                obdConnected -> "CONNECTED"
                obdDiagnostics.connectionState == ObdConnectionState.RECONNECTING -> "RETRYING"
                btConnected -> "WAITING"
                else -> "OFFLINE"
            }
            Row(
                modifier = Modifier
                    .clickable(onClick = onOpenObdLink)
                    .padding(horizontal = 4.dp, vertical = 4.dp)
                    .testTag("ar_nav_obd_status"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(18.dp)
                        .background(Color(0xFF0A7BFF), CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Filled.Bluetooth,
                        contentDescription = "OBD Bluetooth link",
                        tint = Color.White,
                        modifier = Modifier.size(13.dp)
                    )
                }
                Text(
                    text = linkText,
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Bold
                    ),
                    color = linkColor,
                    maxLines = 1
                )
            }

            if (!navState.isActive) {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .background(Color(0xBB101722), RoundedCornerShape(8.dp))
                        .border(
                            1.dp,
                            if (isVehicleMoving) colors.ledRed.copy(alpha = 0.6f) else ArHudEmeraldBorder,
                            RoundedCornerShape(8.dp)
                        )
                        .clickable(enabled = !isVehicleMoving, onClick = onOpenDestinationEntry)
                        .testTag("nav_destination_input"),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (isVehicleMoving) Icons.Filled.Lock else Icons.Filled.EditLocationAlt,
                        contentDescription = if (isVehicleMoving) "Destination entry locked while moving" else "Enter destination address",
                        tint = if (isVehicleMoving) colors.ledRed else ArHudNeonGreen,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            Box(
                modifier = Modifier
                    .size(48.dp)
                    .background(
                        if (showCalibrationPanel) colors.ledAmberDim else Color(0xBB101722),
                        RoundedCornerShape(8.dp)
                    )
                    .border(1.dp, colors.labelAmber, RoundedCornerShape(8.dp))
                    .clickable(onClick = onToggleCalibration)
                    .testTag("vision_calibration_button"),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Filled.Crop,
                    contentDescription = "Camera 2.1x zoom, crop and navigation diagnostics",
                    tint = colors.labelAmber,
                    modifier = Modifier.size(20.dp)
                )
            }

            val micOn = micLabel == "MIC ON"
            val micColor = if (micOn) ArHudNeonGreen else colors.labelAmber
            Column(
                modifier = Modifier.width(54.dp).height(48.dp)
                    .background(Color(0xBB101722), RoundedCornerShape(8.dp))
                    .border(1.dp, micColor.copy(alpha = 0.65f), RoundedCornerShape(8.dp))
                    .clickable(onClick = onToggleMic)
                    .testTag("ar_dashcam_mic"),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Icon(
                    imageVector = if (micOn) Icons.Filled.Mic else Icons.Filled.MicOff,
                    contentDescription = if (micOn) "Mute dashcam audio" else "Enable dashcam audio",
                    tint = micColor, modifier = Modifier.size(17.dp)
                )
                Text(micLabel, color = micColor, fontSize = 10.sp, lineHeight = 12.sp, maxLines = 1)
            }
            // Dashcam and GPS are independent. Leaving AR may close CameraX but never ends a trip.
            Column(
                modifier = Modifier.size(48.dp)
                    .background(if (isRecordingVideo) colors.ledRed else Color(0xBB101722), RoundedCornerShape(8.dp))
                    .border(1.dp, ArHudSubtleBorder, RoundedCornerShape(8.dp))
                    .clickable(onClick = onToggleVideoRecord)
                    .testTag("ar_dashcam_button"),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Icon(
                    imageVector = if (isRecordingVideo) Icons.Filled.Stop else Icons.Filled.Videocam,
                    contentDescription = if (isRecordingVideo) "Stop dashcam video" else "Record dashcam video",
                    tint = Color.White, modifier = Modifier.size(17.dp)
                )
                Text("VIDEO", color = Color.White, fontSize = 10.sp, lineHeight = 12.sp, maxLines = 1)
            }
            val recording = trip.isRecordingJourney
            Column(
                modifier = Modifier.width(64.dp).height(48.dp)
                    .background(if (recording) Color(0xFF981D27) else Color(0xBB101722), RoundedCornerShape(8.dp))
                    .border(1.dp, colors.ledRed, RoundedCornerShape(8.dp))
                    .clickable(onClick = onToggleJourneyRecording)
                    .testTag("vision_record_button"),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = if (recording) Icons.Filled.Stop else Icons.Filled.FiberManualRecord,
                        contentDescription = if (recording) "Stop GPS trip" else "Record GPS trip",
                        tint = if (recording) Color.White else colors.ledRed,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(if (recording) "STOP" else "TRIP", color = Color.White,
                        fontWeight = FontWeight.Bold, fontSize = 12.sp, lineHeight = 14.sp, maxLines = 1)
                }
                if (recording) {
                    Text(if (trip.samplesLogged == 0) "WAIT GPS" else "${trip.samplesLogged} PTS",
                        color = Color.White, fontSize = 10.sp, lineHeight = 12.sp, maxLines = 1)
                }
            }
        }
    }
}

/**
 * 9-bar red K.I.T.T. peak voice modulator matching the top-left emblem in
 * K.I.T.T._AR_Highway_Navigation_HUD_21135599.png, animated live by voiceState.
 */
@Composable
private fun ArKittEqualizerBar(
    voiceState: VoiceState,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalKittColors.current
    val active = voiceState.isSpeaking || voiceState.isListening
    val amp = if (active) voiceState.amplitude.coerceIn(0.35f, 1.0f) else 0.72f

    Box(
        modifier = modifier
            .size(width = 58.dp, height = 34.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 2.dp, vertical = 4.dp),
        contentAlignment = Alignment.BottomCenter
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val barCount = 9
            val gap = 3.2f
            val barW = (size.width - gap * (barCount - 1)) / barCount
            val centerIdx = barCount / 2
            val profile = floatArrayOf(0.28f, 0.45f, 0.62f, 0.80f, 1.0f, 0.80f, 0.62f, 0.45f, 0.28f)

            for (i in 0 until barCount) {
                val hFrac = (profile[i] * amp).coerceIn(0.18f, 1f)
                val barH = size.height * hFrac
                val x = i * (barW + gap)
                val y = size.height - barH
                val distNorm = abs(i - centerIdx) / centerIdx.toFloat()
                drawRoundRect(
                    color = if (active) colors.ledRed else colors.ledRed.copy(alpha = 0.92f - distNorm * 0.14f),
                    topLeft = Offset(x, y),
                    size = Size(barW, barH),
                    cornerRadius = CornerRadius(1.8f, 1.8f)
                )
            }
        }
    }
}

/**
 * Upper-Left Google Maps-Style Turn-by-Turn Maneuver Banner:
 * Faithfully matches GOOGLE_MAPS_INFO_b4ed6f11.png & K.I.T.T._AR_Highway_Navigation_HUD_21135599.png:
 * - Forest-teal rounded card (#005C4B) with large white maneuver arrow, next-turn distance, and
 *   dynamic inline white-oval highway route shields (e.g. "toward [166] WEST").
 * - Flush-tucked darker teal "Then [→]" following-maneuver sub-tab rendered ONLY when genuinely present.
 */
@Composable
fun ArPrimaryManeuverCard(
    navState: NavState,
    isVehicleMoving: Boolean,
    onTapRouteControl: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalKittColors.current

    Column(
        modifier = modifier
            .widthIn(min = 248.dp, max = 308.dp)
            .testTag("vision_nav_panel")
    ) {
        val mainShape = if (navState.isActive && navState.followingManeuver != null) {
            RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp, bottomEnd = 14.dp, bottomStart = 4.dp)
        } else {
            RoundedCornerShape(14.dp)
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    if (navState.isActive) ArHudEmeraldTeal else ArHudGlassDeep,
                    mainShape
                )
                .border(
                    width = 1.4.dp,
                    color = if (navState.isActive) ArHudEmeraldBorder else ArHudSubtleBorder,
                    shape = mainShape
                )
                .then(
                    if (!navState.isActive && !isVehicleMoving) {
                        Modifier.clickable(onClick = onTapRouteControl)
                    } else Modifier
                )
                .padding(horizontal = 12.dp, vertical = 10.dp)
        ) {
            if (navState.isActive) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = maneuverArrowIcon(navState.maneuver),
                        contentDescription = navState.maneuver.name,
                        tint = Color.White,
                        modifier = Modifier
                            .size(44.dp)
                            .testTag("vision_nav_maneuver_icon")
                    )

                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        // Next-turn distance (strictly distinct from total remaining distance)
                        val turnDistLabel = if (navState.nextTurnDistanceText != "---") {
                            navState.nextTurnDistanceText
                        } else {
                            navState.maneuver.name.replace("_", " ")
                        }
                        Text(
                            text = turnDistLabel,
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontSize = 18.sp,
                                fontWeight = FontWeight.ExtraBold
                            ),
                            color = Color.White,
                            maxLines = 1,
                            modifier = Modifier.testTag("ar_nav_next_turn_distance")
                        )

                        // Dynamic highway shield + road/instruction banner (e.g. "toward [166] WEST")
                        val primaryRoadLine = navState.nextInstruction.ifBlank {
                            navState.currentStreet.ifBlank { navState.destinationName.ifBlank { "---" } }
                        }
                        DynamicRoadShieldRow(
                            roadText = primaryRoadLine,
                            modifier = Modifier.testTag("ar_nav_road_name")
                        )
                    }
                }
            } else {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(42.dp)
                            .background(ArHudEmeraldTeal.copy(alpha = 0.55f), RoundedCornerShape(10.dp))
                            .border(1.dp, ArHudEmeraldBorder.copy(alpha = 0.7f), RoundedCornerShape(10.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Navigation,
                            contentDescription = "No active navigation route",
                            tint = Color.White,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "NO ACTIVE ROUTE",
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                            color = Color.White
                        )
                        Text(
                            text = if (isVehicleMoving) "Park vehicle to enter destination" else "Tap to enter destination (Maps / Waze)",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.textMuted,
                            maxLines = 2
                        )
                    }
                }
            }
        }

        // Flush-tucked darker teal "Then [→]" following-maneuver sub-tab (ONLY when genuinely available!)
        if (navState.isActive && navState.followingManeuver != null) {
            val thenShape = RoundedCornerShape(bottomStart = 12.dp, bottomEnd = 12.dp)
            Row(
                modifier = Modifier
                    .background(ArHudEmeraldTealDark, thenShape)
                    .border(1.dp, ArHudEmeraldBorder.copy(alpha = 0.75f), thenShape)
                    .padding(horizontal = 12.dp, vertical = 5.dp)
                    .testTag("ar_nav_following_maneuver"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = "Then",
                    style = MaterialTheme.typography.titleSmall.copy(
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold
                    ),
                    color = Color.White
                )
                Icon(
                    imageVector = maneuverArrowIcon(navState.followingManeuver),
                    contentDescription = "Following maneuver ${navState.followingManeuver.name}",
                    tint = Color.White,
                    modifier = Modifier.size(20.dp)
                )
                if (navState.followingInstruction.isNotBlank()) {
                    Text(
                        text = navState.followingInstruction,
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White.copy(alpha = 0.86f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = 155.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun DynamicRoadShieldRow(
    roadText: String,
    modifier: Modifier = Modifier
) {
    val segments = parseHighwayShieldSegments(roadText)
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        segments.take(4).forEach { seg ->
            when (seg) {
                is RoadTextSegment.Plain -> {
                    Text(
                        text = seg.text,
                        style = MaterialTheme.typography.titleSmall.copy(
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold
                        ),
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                is RoadTextSegment.Shield -> {
                    // Authentic Google Maps white oval highway shield badge (e.g. [166], [I-20], [US-27])
                    Box(
                        modifier = Modifier
                            .background(Color.White, RoundedCornerShape(10.dp))
                            .border(1.5.dp, Color(0xFF1F272E), RoundedCornerShape(10.dp))
                            .padding(horizontal = 7.dp, vertical = 1.dp)
                            .testTag("ar_nav_route_shield_${seg.routeCode}"),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = seg.routeCode,
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Black
                            ),
                            color = Color(0xFF12161A),
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}

/**
 * Upper-Right "LANE GUIDANCE" Picture-in-Picture Card
 * Faithfully matches K.I.T.T._AR_Highway_Navigation_HUD_21135599.png & GOOGLE_MAPS_AI_LANE_GUIDANCE_06b0dc04.png:
 * - Glowing neon-green border frame with attached contoured bottom "LANE GUIDANCE" green tab.
 * - Dark 3D perspective highway visualization:
 *     - When genuine route lane recommendations are provided: highlights recommended lane(s) in
 *       electric Google Maps blue with a 3D white/blue directional puck + optional lane-shift pill.
 *     - When camera lane detection is reliable without route lane guidance: renders live camera-detected
 *       ego lane & solid/dashed/yellow markings cleanly without fabricating route arrows.
 *     - When neither is available: displays "LANE DETECTION UNAVAILABLE".
 */
@Composable
fun ArPerspectiveLaneCard(
    laneState: LaneVisionState,
    navState: NavState,
    watchState: SystemWatchState,
    isLaneReliable: Boolean,
    modifier: Modifier = Modifier
) {
    val colors = LocalKittColors.current
    val hasRouteLanes = navState.isActive && navState.routeLaneRecommendations.isNotEmpty()
    val hasAnyLaneVisual = isLaneReliable || hasRouteLanes

    Column(
        modifier = modifier
            .width(204.dp)
            .testTag("ar_nav_perspective_lane_card"),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // Main glowing neon-green bordered 3D Perspective Lane PiP frame
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(92.dp)
                .background(Color(0xF00B1220), RoundedCornerShape(12.dp))
                .border(
                    width = 1.6.dp,
                    color = if (hasAnyLaneVisual) ArHudNeonGreen else ArHudSubtleBorder,
                    shape = RoundedCornerShape(12.dp)
                )
                .clip(RoundedCornerShape(12.dp)),
            contentAlignment = Alignment.Center
        ) {
            if (hasAnyLaneVisual) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val laneCount = when {
                        navState.routeLaneRecommendations.isNotEmpty() ->
                            navState.routeLaneRecommendations.size.coerceAtLeast(1)
                        laneState.detectedLaneCount > 0 ->
                            laneState.detectedLaneCount.coerceIn(1, 3)
                        else -> 3
                    }
                    val topY = 0f
                    val botY = size.height
                    val topSpan = size.width * 0.14f
                    val botSpan = size.width * 0.94f
                    val topStart = (size.width - topSpan) * 0.5f
                    val botStart = (size.width - botSpan) * 0.5f

                    // Dark night-highway road deck
                    drawRect(
                        brush = Brush.verticalGradient(
                            colors = listOf(Color(0xFF0A0F1D), Color(0xFF172236))
                        )
                    )
                    val roadDeck = Path().apply {
                        moveTo(botStart, botY)
                        lineTo(topStart, topY)
                        lineTo(topStart + topSpan, topY)
                        lineTo(botStart + botSpan, botY)
                        close()
                    }
                    drawPath(roadDeck, color = Color(0xFF233044))

                    // Highlight either genuine ROUTE-RECOMMENDED LANES (Electric Blue) OR CAMERA EGO LANE (Green)
                    val highlightedIndices = if (navState.routeLaneRecommendations.isNotEmpty()) {
                        navState.routeLaneRecommendations.mapIndexedNotNull { idx, item ->
                            if (item.isRecommended && idx < laneCount) idx else null
                        }
                    } else if (hasRouteLanes) {
                        listOf(laneCount / 2)
                    } else {
                        listOf(laneState.egoLaneIndex.coerceIn(0, laneCount - 1))
                    }

                    val highlightBrush = if (hasRouteLanes) {
                        Brush.verticalGradient(
                            colors = listOf(ArHudLaneBlueBright, ArHudLaneBlue)
                        )
                    } else {
                        Brush.verticalGradient(
                            colors = listOf(
                                ArHudNeonGreen.copy(alpha = 0.18f),
                                ArHudNeonGreen.copy(alpha = 0.42f)
                            )
                        )
                    }

                    highlightedIndices.forEach { laneIdx ->
                        val tl = topStart + (topSpan / laneCount) * laneIdx
                        val tr = topStart + (topSpan / laneCount) * (laneIdx + 1)
                        val bl = botStart + (botSpan / laneCount) * laneIdx
                        val br = botStart + (botSpan / laneCount) * (laneIdx + 1)
                        val lanePath = Path().apply {
                            moveTo(bl, botY)
                            lineTo(tl, topY)
                            lineTo(tr, topY)
                            lineTo(br, botY)
                            close()
                        }
                        drawPath(lanePath, brush = highlightBrush)
                    }

                    // Perspective lane boundary lines (solid outer edges, crisp white dashed dividers)
                    for (i in 0..laneCount) {
                        val tx = topStart + (topSpan / laneCount) * i
                        val bx = botStart + (botSpan / laneCount) * i
                        val isOuter = i == 0 || i == laneCount
                        val dashed = !isOuter
                        val lineColor = when {
                            !hasRouteLanes && i == laneState.egoLaneIndex && laneState.leftLane?.isYellow == true ->
                                Color(0xFFFFD54F)
                            isOuter -> Color.White.copy(alpha = 0.82f)
                            else -> Color.White.copy(alpha = 0.90f)
                        }
                        drawLine(
                            color = lineColor,
                            start = Offset(bx, botY),
                            end = Offset(tx, topY),
                            strokeWidth = if (isOuter) 2.6f else 2.2f,
                            cap = StrokeCap.Round,
                            pathEffect = if (dashed) PathEffect.dashPathEffect(floatArrayOf(11f, 9f), 0f) else null
                        )
                    }

                    // 3D white directional navigation puck centered inside primary active/recommended lane
                    val focusLane = highlightedIndices.firstOrNull() ?: (laneCount / 2)
                    val puckBotL = botStart + (botSpan / laneCount) * focusLane
                    val puckBotR = botStart + (botSpan / laneCount) * (focusLane + 1)
                    val puckTopL = topStart + (topSpan / laneCount) * focusLane
                    val puckTopR = topStart + (topSpan / laneCount) * (focusLane + 1)
                    val depth = 0.72f
                    val cx = ((puckTopL + (puckBotL - puckTopL) * depth) + (puckTopR + (puckBotR - puckTopR) * depth)) * 0.5f
                    val cy = botY * depth

                    // Glowing blue halo behind chevron (matches Image 3 & Image 5)
                    drawOval(
                        color = Color(0xFF0064FF).copy(alpha = 0.55f),
                        topLeft = Offset(cx - 17f, cy - 10f),
                        size = Size(34f, 20f)
                    )
                    val chevron = Path().apply {
                        moveTo(cx, cy - 11f)
                        lineTo(cx + 12f, cy + 7f)
                        lineTo(cx, cy + 2.5f)
                        lineTo(cx - 12f, cy + 7f)
                        close()
                    }
                    drawPath(chevron, color = Color.White)
                }

                // Route-Recommended Lane Advisory Pill (rendered ONLY when genuine route lane guidance exists!)
                if (hasRouteLanes) {
                    val shiftText = computeLaneGuidanceBadgeText(navState)
                    Row(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = 5.dp)
                            .background(Color(0xDE0B1018), RoundedCornerShape(5.dp))
                            .border(1.dp, ArHudLaneBlueBright.copy(alpha = 0.85f), RoundedCornerShape(5.dp))
                            .padding(horizontal = 7.dp, vertical = 2.dp)
                            .testTag("ar_route_lane_guidance"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = shiftText,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.Bold
                            ),
                            color = Color.White,
                            maxLines = 1
                        )
                    }
                }
            } else {
                Text(
                    text = "LANE DETECTION UNAVAILABLE",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold
                    ),
                    color = colors.textMuted,
                    modifier = Modifier.testTag("ar_lane_unavailable_label")
                )
            }
        }

        // Attached contoured bottom tab reading "LANE GUIDANCE" in bright neon green (matches Image 5)
        Box(
            modifier = Modifier
                .background(
                    Color(0xEB0A1018),
                    RoundedCornerShape(bottomStart = 10.dp, bottomEnd = 10.dp)
                )
                .border(
                    width = 1.dp,
                    color = if (hasAnyLaneVisual) ArHudNeonGreen.copy(alpha = 0.75f) else ArHudSubtleBorder,
                    shape = RoundedCornerShape(bottomStart = 10.dp, bottomEnd = 10.dp)
                )
                .padding(horizontal = 14.dp, vertical = 2.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "LANE GUIDANCE",
                style = MaterialTheme.typography.labelSmall.copy(
                    fontSize = 9.5.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = 0.9.sp
                ),
                color = if (hasAnyLaneVisual) ArHudNeonGreen else colors.textMuted,
                maxLines = 1
            )
        }

        // Subtle telemetry health line tucked cleanly below the tab
        Text(
            text = String.format(
                Locale.US,
                "%.0f FPS • %dms • %s",
                laneState.fps,
                laneState.processingTimeMs,
                watchState.thermalStatusLabel
            ),
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 8.sp),
            color = if (watchState.thermalSevere) colors.ledRed else Color.White.copy(alpha = 0.55f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .padding(top = 1.dp)
                .testTag("ar_vision_perf_metrics")
        )
    }
}

private fun computeLaneGuidanceBadgeText(navState: NavState): String {
    val recs = navState.routeLaneRecommendations
    if (recs.isNotEmpty()) {
        val recIdx = recs.indexOfFirst { it.isRecommended }
        val dirs = recs.filter { it.isRecommended }.flatMap { it.directions }
        val isLeft = dirs.any {
            it == ManeuverType.TURN_LEFT || it == ManeuverType.SLIGHT_LEFT || it == ManeuverType.EXIT_LEFT || it == ManeuverType.FORK_LEFT
        }
        val isRight = dirs.any {
            it == ManeuverType.TURN_RIGHT || it == ManeuverType.SLIGHT_RIGHT || it == ManeuverType.EXIT_RIGHT || it == ManeuverType.FORK_RIGHT
        }
        return when {
            isLeft || (recIdx == 0 && recs.size >= 3) -> "← Move left"
            isRight || (recIdx == recs.lastIndex && recs.size >= 3) -> "Move right →"
            else -> recs.joinToString(" ") { it.label }
        }
    }
    return navState.laneGuidance.joinToString(" ").ifBlank { "KEEP LANE" }
}
