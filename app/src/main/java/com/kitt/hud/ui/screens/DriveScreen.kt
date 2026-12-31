package com.kitt.hud.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kitt.hud.data.model.ActiveJourneyState
import com.kitt.hud.data.model.CockpitSettings
import com.kitt.hud.data.model.CompassState
import com.kitt.hud.data.model.DriveDisplayState
import com.kitt.hud.data.model.GaugeMode
import com.kitt.hud.data.model.GpsState
import com.kitt.hud.data.model.NavState
import com.kitt.hud.data.model.ObdConnectionState
import com.kitt.hud.data.model.ObdDiagnostics
import com.kitt.hud.data.model.VehicleTelemetry
import com.kitt.hud.data.model.VoiceState
import com.kitt.hud.ui.components.HamburgerMenuButton
import com.kitt.hud.ui.components.KittFullDash
import com.kitt.hud.ui.components.LaneGuidanceArrows
import com.kitt.hud.ui.components.PorscheAnalogueCluster
import com.kitt.hud.ui.components.maneuverArrowIcon
import com.kitt.hud.ui.theme.LocalKittColors

@Composable
fun DriveScreen(
    driveDisplay: DriveDisplayState,
    telemetry: VehicleTelemetry,
    obdDiagnostics: ObdDiagnostics,
    gpsState: GpsState,
    compassState: CompassState,
    voiceState: VoiceState,
    navState: NavState,
    activeJourney: ActiveJourneyState,
    settings: CockpitSettings,
    onOpenMenu: () -> Unit,
    onToggleGaugeMode: () -> Unit,
    onToggleSpeedUnit: () -> Unit,
    onToggleMute: () -> Unit,
    onCycleTurquoiseMode: () -> Unit,
    onVoiceCommandTap: () -> Unit,
    onAutoCruiseTap: () -> Unit,
    onNormalCruiseTap: () -> Unit,
    onPursuitTap: () -> Unit,
    onOpenObdLink: () -> Unit,
    onOpenNav: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalKittColors.current
    val isObdConnected = obdDiagnostics.connectionState == ObdConnectionState.CONNECTED

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.background)
            .padding(horizontal = 10.dp, vertical = 6.dp)
            .testTag("drive_screen_root")
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            // Decluttered header (HUD 7): title + essential controls only.
            // The current road gets its own full-width glanceable strip below.
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(40.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "K.I.T.T. DRIVE",
                        fontSize = 20.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = colors.labelAmber,
                        maxLines = 1,
                        softWrap = false
                    )
                    if (activeJourney.isRecordingJourney || activeJourney.isRecordingVideo) {
                        val badgeText = when {
                            activeJourney.isRecordingJourney && activeJourney.isRecordingVideo -> "TRIP + VID"
                            activeJourney.isRecordingJourney -> "TRIP REC"
                            else -> "VID REC"
                        }
                        Row(
                            modifier = Modifier
                                .background(colors.ledRedDim, RoundedCornerShape(8.dp))
                                .border(1.dp, colors.ledRed, RoundedCornerShape(8.dp))
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                                .testTag("drive_recording_indicator"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.FiberManualRecord,
                                contentDescription = "Recording active",
                                tint = colors.ledRed,
                                modifier = Modifier.size(10.dp)
                            )
                            Text(
                                text = badgeText,
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                                color = colors.textPrimary
                            )
                        }
                    }
                }

                // Right header controls: gauge mode (labelled, as in the real cluster), mute, mic, comm status
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .height(40.dp)
                            .background(colors.panelSurface, RoundedCornerShape(8.dp))
                            .border(1.dp, colors.panelBorder, RoundedCornerShape(8.dp))
                            .clickable(onClick = onToggleGaugeMode)
                            .padding(horizontal = 12.dp)
                            .testTag("drive_gauge_mode_toggle"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Speed,
                            contentDescription = "Switch digital or analogue gauges (now ${settings.gaugeMode.label})",
                            tint = colors.labelAmber,
                            modifier = Modifier.size(20.dp)
                        )
                        Text(
                            text = settings.gaugeMode.label,
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                            color = colors.labelAmber
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .background(
                                if (settings.voiceMuted) colors.ledRedDim else colors.panelSurface,
                                RoundedCornerShape(8.dp)
                            )
                            .border(
                                1.dp,
                                if (settings.voiceMuted) colors.ledRed else colors.panelBorder,
                                RoundedCornerShape(8.dp)
                            )
                            .clickable(onClick = onToggleMute)
                            .testTag("drive_voice_mute_button"),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (settings.voiceMuted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                            contentDescription = "Toggle voice mute",
                            tint = if (settings.voiceMuted) colors.ledRed else colors.ledGreen,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .background(
                                if (voiceState.isListening) colors.ledGreenDim else colors.panelSurface,
                                RoundedCornerShape(8.dp)
                            )
                            .border(
                                1.dp,
                                if (voiceState.isListening) colors.ledGreen else colors.panelBorder,
                                RoundedCornerShape(8.dp)
                            )
                            .clickable(onClick = onVoiceCommandTap)
                            .testTag("drive_voice_mic_button"),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Mic,
                            contentDescription = "Hands-free voice command",
                            tint = if (voiceState.isListening) colors.ledGreen else colors.ledRed,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    VehicleCommStatusPill(
                        obdState = obdDiagnostics.connectionState,
                        gpsFix = gpsState.hasFix,
                        onClick = onOpenObdLink
                    )
                }
            }

            // Current-road strip: full width, 22sp road name readable at dash distance.
            // (Was a 10sp label squeezed beside the title — Roy's main DRIVE gripe.)
            if (navState.isActive) {
                val streetLabel = navState.currentStreet.ifBlank { navState.destinationName }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(46.dp)
                        .background(colors.panelSurface, RoundedCornerShape(10.dp))
                        .border(1.dp, colors.navGreenStrip, RoundedCornerShape(10.dp))
                        .clickable(onClick = onOpenNav)
                        .padding(horizontal = 14.dp)
                        .testTag("drive_header_nav_pill"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // Roy's on-road request (2026-12-31): lane-guidance arrows replace the
                    // single maneuver arrow here, matching the AR screen. Lane data only
                    // exists near junctions, so when the provider supplies none we keep the
                    // single maneuver arrow rather than inventing lanes or showing nothing.
                    if (navState.routeLaneRecommendations.isNotEmpty()) {
                        LaneGuidanceArrows(
                            lanes = navState.routeLaneRecommendations,
                            testTag = "drive_lane_guidance"
                        )
                    } else {
                        Icon(
                            imageVector = maneuverArrowIcon(navState.maneuver),
                            contentDescription = navState.maneuver.name,
                            tint = colors.navGreenStrip,
                            modifier = Modifier
                                .size(30.dp)
                                .testTag("drive_nav_maneuver_icon")
                        )
                    }
                    if (streetLabel.isNotBlank()) {
                        Text(
                            text = streetLabel.uppercase(java.util.Locale.US),
                            fontSize = 22.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = colors.textPrimary,
                            maxLines = 1,
                            modifier = Modifier
                                .weight(1f)
                                .basicMarquee()
                                .testTag("drive_scrolling_street_name")
                        )
                    } else {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                    Text(
                        text = "${navState.remainingDistanceText} • ${navState.remainingTimeText} • ETA ${navState.etaText}",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        color = colors.textMuted,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }

            // Main Instrument Area
            if (settings.gaugeMode == GaugeMode.DIGITAL) {
                // Digital K.I.T.T. dashboard laid out to match FULL_DASH.png
                KittFullDash(
                    driveDisplay = driveDisplay,
                    telemetry = telemetry,
                    settings = settings,
                    voiceState = voiceState,
                    compassState = compassState,
                    obdConnected = isObdConnected,
                    gpsAvailable = gpsState.hasFix,
                    navActive = navState.isActive,
                    onToggleSpeedUnit = onToggleSpeedUnit,
                    onCycleTurquoiseMode = onCycleTurquoiseMode,
                    onVoiceTap = onVoiceCommandTap,
                    onAutoCruiseTap = onAutoCruiseTap,
                    onNormalCruiseTap = onNormalCruiseTap,
                    onPursuitTap = onPursuitTap,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .testTag("drive_retro_kitt_cluster")
                )
            } else {
                // V7.1 Porsche-inspired Five-Dial Overlapping Analogue Instrument Cluster
                PorscheAnalogueCluster(
                    driveDisplay = driveDisplay,
                    telemetry = telemetry,
                    obdDiagnostics = obdDiagnostics,
                    compassState = compassState,
                    navState = navState,
                    settings = settings,
                    onToggleSpeedUnit = onToggleSpeedUnit,
                    onOpenObdLink = onOpenObdLink,
                    onOpenNav = onOpenNav,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                )
            }
        }

        // Universal bottom-left hamburger menu anchored cleanly without wasting bottom strip height
        HamburgerMenuButton(
            onClick = onOpenMenu,
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(start = 2.dp, bottom = 2.dp)
        )
    }
}

@Composable
private fun VehicleCommStatusPill(
    obdState: ObdConnectionState,
    gpsFix: Boolean,
    onClick: () -> Unit
) {
    val colors = LocalKittColors.current
    val (label, dotColor, borderColor) = when (obdState) {
        ObdConnectionState.CONNECTED -> Triple("OBD-II ONLINE", colors.ledGreen, colors.ledGreen)
        ObdConnectionState.SCANNING -> Triple("SCANNING", colors.ledAmber, colors.ledAmber)
        ObdConnectionState.CONNECTING,
        ObdConnectionState.INITIALIZING,
        ObdConnectionState.ECU_PROBING,
        ObdConnectionState.RECONNECTING -> Triple(obdState.label, colors.ledAmber, colors.ledAmber)
        else -> if (gpsFix) {
            Triple("GPS ONLY", colors.ledAmber, colors.ledAmber)
        } else {
            Triple("VEHICLE OFFLINE", colors.ledRed, colors.panelBorderBright)
        }
    }

    Row(
        modifier = Modifier
            .height(40.dp)
            .background(colors.panelSurface, RoundedCornerShape(8.dp))
            .border(1.dp, borderColor.copy(alpha = 0.75f), RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp)
            .testTag("drive_comm_status_pill"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Box(
            modifier = Modifier
                .size(7.dp)
                .background(dotColor, CircleShape)
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
            color = colors.textPrimary
        )
        Spacer(modifier = Modifier.width(1.dp))
    }
}
