package com.kitt.hud.ui.components

import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kitt.hud.data.model.CompassState
import com.kitt.hud.data.model.DriveDisplayState
import com.kitt.hud.data.model.SpeedSource
import com.kitt.hud.data.model.SpeedUnit
import com.kitt.hud.data.model.TurquoiseDisplayMode
import com.kitt.hud.ui.theme.LocalKittColors
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Left instrument panel reconstructing KITT HUD.png:
 * - Upper bay: Thin white grid backdrop, 3 yellow status indicator dots (OBD-II, GPS, Active Nav),
 *   horizontal row of 22 individual circular red LEDs with white speed scale ticks, red backlit
 *   3-digit native Canvas seven-segment speedometer, and touchable white-framed MPH / KM/H box.
 * - Lower bay: Thin white grid backdrop and long rectangular turquoise 14-segment digital display
 *   cycling between Trip Distance (default), Estimated Remaining Range, Journey Duration, and Compass.
 */
@Composable
fun KittRetroLeftPanel(
    driveDisplay: DriveDisplayState,
    unit: SpeedUnit,
    turquoiseMode: TurquoiseDisplayMode,
    compassState: CompassState,
    obdConnected: Boolean,
    gpsAvailable: Boolean,
    navActive: Boolean,
    onToggleSpeedUnit: () -> Unit,
    onCycleTurquoiseMode: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalKittColors.current
    val maxScale = if (unit == SpeedUnit.MPH) 140 else 220
    val speedFrac = driveDisplay.speedDisplayValue?.let {
        (it.toFloat() / maxScale.toFloat()).coerceIn(0f, 1f)
    }
    val speedText = driveDisplay.speedDisplayValue?.coerceIn(0, 999)?.toString() ?: "---"

    Column(
        modifier = modifier
            .background(colors.background)
            .testTag("drive_retro_left_panel"),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        // Upper bay: Speedometer with circular red LEDs + 3-digit backlit red display + MPH/KM/H
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1.18f)
                .testTag("drive_speedometer_cluster")
        ) {
            RetroPanelGridBackdrop(
                verticalColumns = 8,
                drawRightDivider = true,
                modifier = Modifier.fillMaxSize()
            )

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                // Top row: 3 small yellow status lights (OBD-II, GPS, Active Nav) + source labels
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        YellowIndicatorTrio(
                            lit1 = obdConnected,
                            lit2 = gpsAvailable,
                            lit3 = navActive,
                            modifier = Modifier
                                .width(34.dp)
                                .height(12.dp)
                                .testTag("speed_yellow_indicators")
                        )
                        Text(
                            text = "OBD • GPS • NAV",
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 8.5.sp),
                            color = colors.textMuted
                        )
                    }
                    Text(
                        text = driveDisplay.speedSource.label,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold
                        ),
                        color = when (driveDisplay.speedSource) {
                            SpeedSource.OBD_II -> colors.ledGreen
                            SpeedSource.GPS -> colors.labelAmber
                            SpeedSource.NONE -> colors.textMuted
                        },
                        modifier = Modifier.testTag("speed_source_indicator")
                    )
                }

                // Speed scale labels + Horizontal row of individual circular red LEDs
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        val ticks = if (unit == SpeedUnit.MPH) listOf("0", "35", "70", "105", "140")
                        else listOf("0", "55", "110", "165", "220")
                        ticks.forEach { t ->
                            Text(
                                text = t,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold
                                ),
                                color = colors.textPrimary
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(3.dp))
                    CircularRedLedSpeedBar(
                        fraction = speedFrac,
                        ledCount = 22,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(16.dp)
                            .testTag("speed_circular_led_bar")
                    )
                }

                // Red backlit 3-digit seven-segment speedometer + touchable white MPH / KM/H box
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .padding(top = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.Bottom
                ) {
                    BacklitRedSevenSegmentBox(
                        text = speedText,
                        digitCount = 3,
                        modifier = Modifier
                            .weight(1.45f)
                            .fillMaxHeight()
                            .testTag("speed_seven_segment_digits")
                    )
                    RetroUnitBox(
                        unitText = unit.label,
                        onClick = onToggleSpeedUnit,
                        modifier = Modifier
                            .weight(0.72f)
                            .fillMaxHeight(0.74f)
                            .semantics { contentDescription = "Switch speed units between MPH and KM/H" }
                            .testTag("speed_unit_selector")
                    )
                }
            }
        }

        // Lower bay: Long rectangular turquoise digital display (leaves bottom-left margin clear for hamburger button)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(0.86f)
                .testTag("drive_turquoise_bay")
        ) {
            RetroPanelGridBackdrop(
                verticalColumns = 8,
                drawRightDivider = true,
                modifier = Modifier.fillMaxSize()
            )

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(start = 10.dp, end = 10.dp, top = 8.dp, bottom = 10.dp),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                // Mode indicator header row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        YellowIndicatorTrio(
                            lit1 = turquoiseMode == TurquoiseDisplayMode.TRIP_DISTANCE || turquoiseMode == TurquoiseDisplayMode.COMPASS_HEADING,
                            lit2 = turquoiseMode == TurquoiseDisplayMode.ESTIMATED_RANGE || turquoiseMode == TurquoiseDisplayMode.COMPASS_HEADING,
                            lit3 = turquoiseMode == TurquoiseDisplayMode.JOURNEY_DURATION || turquoiseMode == TurquoiseDisplayMode.COMPASS_HEADING,
                            modifier = Modifier
                                .width(28.dp)
                                .height(10.dp)
                        )
                        Text(
                            text = turquoiseMode.label,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold
                            ),
                            color = colors.turquoiseOn,
                            modifier = Modifier.testTag("turquoise_mode_label")
                        )
                    }
                    Text(
                        text = "TAP TO CYCLE",
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 8.5.sp),
                        color = colors.textMuted
                    )
                }

                // Iconic long turquoise segmented digital readout (48dp+ touch target)
                val formattedTurquoise = formatTurquoiseReadout(
                    mode = turquoiseMode,
                    driveDisplay = driveDisplay,
                    compassState = compassState,
                    unit = unit
                )
                TurquoiseSegmentedDisplay(
                    text = formattedTurquoise,
                    cellCount = 10,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .padding(top = 6.dp, bottom = 26.dp)
                        .clickable(onClick = onCycleTurquoiseMode)
                        .semantics { contentDescription = "Turquoise trip display: $formattedTurquoise. Tap to cycle mode." }
                        .testTag("drive_turquoise_display")
                )
            }
        }
    }
}

/**
 * Formats the 10-cell lower-left turquoise display strictly from genuine live metrics.
 */
fun formatTurquoiseReadout(
    mode: TurquoiseDisplayMode,
    driveDisplay: DriveDisplayState,
    compassState: CompassState,
    unit: SpeedUnit
): String {
    return when (mode) {
        TurquoiseDisplayMode.TRIP_DISTANCE -> {
            val dist = if (unit == SpeedUnit.MPH) driveDisplay.tripDistanceMiles else driveDisplay.tripDistanceMiles * 1.60934
            String.format(Locale.US, "%05.1f %s", dist.coerceIn(0.0, 9999.9), unit.distanceLabel)
        }
        TurquoiseDisplayMode.ESTIMATED_RANGE -> {
            val range = driveDisplay.estimatedRangeMiles
            if (range == null) {
                "RNG --- ${unit.distanceLabel}"
            } else {
                val valUnit = if (unit == SpeedUnit.MPH) range else range * 1.60934
                String.format(Locale.US, "RNG %3.0f %s", valUnit.coerceIn(0.0, 999.0), unit.distanceLabel)
            }
        }
        TurquoiseDisplayMode.JOURNEY_DURATION -> {
            val sec = driveDisplay.tripDurationSec.coerceAtLeast(0L)
            val h = (sec / 3600L).coerceAtMost(99L)
            val m = (sec % 3600L) / 60L
            val s = sec % 60L
            String.format(Locale.US, "T %02d:%02d:%02d", h, m, s)
        }
        TurquoiseDisplayMode.COMPASS_HEADING -> {
            val deg = compassState.headingDeg
            if (deg == null) {
                "HDG  ---"
            } else {
                String.format(Locale.US, "%-3s %03d", compassState.cardinal, deg.roundToInt() % 360)
            }
        }
    }
}
