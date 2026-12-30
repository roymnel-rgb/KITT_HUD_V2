package com.kitt.hud.ui.components

import android.graphics.Paint
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import com.kitt.hud.ui.theme.OrbitronFonts
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import com.kitt.hud.data.model.CockpitSettings
import com.kitt.hud.data.model.CompassState
import com.kitt.hud.data.model.DriveDisplayState
import com.kitt.hud.data.model.NavState
import com.kitt.hud.data.model.ObdConnectionState
import com.kitt.hud.data.model.ObdDiagnostics
import com.kitt.hud.data.model.SpeedSource
import com.kitt.hud.data.model.SpeedUnit
import com.kitt.hud.data.model.VehicleTelemetry
import java.util.Calendar
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Pure deterministic helper selecting Dial 1 (Far-Left) temperature telemetry:
 * Prioritizes Engine Oil Temperature (PID 015C) when supported/available,
 * falls back to Intake Air Temperature (PID 010F), and reports N/A when neither is available.
 */
data class LeftTempDialState(
    val title: String,
    val unitLabel: String,
    val formattedValue: String,
    val normalizedFraction: Float?,
    val scaleLabels: List<String>,
    val isOilTemp: Boolean
)

fun resolvePorscheLeftTempState(
    telemetry: VehicleTelemetry,
    unit: SpeedUnit
): LeftTempDialState {
    val isImperial = unit == SpeedUnit.MPH
    val oilC = telemetry.engineOilTempC
    if (oilC != null) {
        val minC = 50.0
        val maxC = 150.0
        val frac = ((oilC - minC) / (maxC - minC)).toFloat().coerceIn(0f, 1f)
        val formatted = if (isImperial) {
            String.format(Locale.US, "%.0f°F", oilC * 9.0 / 5.0 + 32.0)
        } else {
            String.format(Locale.US, "%.0f°C", oilC)
        }
        return LeftTempDialState(
            title = "OIL",
            unitLabel = if (isImperial) "OIL °F" else "OIL °C",
            formattedValue = formatted,
            normalizedFraction = frac,
            scaleLabels = if (isImperial) listOf("120", "210", "300") else listOf("50", "100", "150"),
            isOilTemp = true
        )
    }

    val iatC = telemetry.intakeAirTempC
    if (iatC != null) {
        val minC = -20.0
        val maxC = 80.0
        val frac = ((iatC - minC) / (maxC - minC)).toFloat().coerceIn(0f, 1f)
        val formatted = if (isImperial) {
            String.format(Locale.US, "%.0f°F", iatC * 9.0 / 5.0 + 32.0)
        } else {
            String.format(Locale.US, "%.0f°C", iatC)
        }
        return LeftTempDialState(
            title = "IAT",
            unitLabel = if (isImperial) "IAT °F" else "IAT °C",
            formattedValue = formatted,
            normalizedFraction = frac,
            scaleLabels = if (isImperial) listOf("0", "90", "180") else listOf("-20", "30", "80"),
            isOilTemp = false
        )
    }

    return LeftTempDialState(
        title = "OIL/IAT",
        unitLabel = if (isImperial) "TEMP °F" else "TEMP °C",
        formattedValue = "N/A",
        normalizedFraction = null,
        scaleLabels = if (isImperial) listOf("120", "210", "300") else listOf("50", "100", "150"),
        isOilTemp = true
    )
}

/**
 * Gear selector/indicator display from PID 01A4 actual gear (Roy's 10-speed Explorer).
 * Honest about A4's limits: gear 0 is park-or-neutral and gear 1 may be reverse, so neither
 * highlights a selector letter; gears 2..10 can only be Drive. Unknown/stale shows "--".
 */
data class GearDisplayState(val selector: String?, val indicatorText: String)

fun resolveGearDisplay(gear: Int?): GearDisplayState = when {
    gear == null -> GearDisplayState(selector = null, indicatorText = "--")
    gear in 2..10 -> GearDisplayState(selector = "D", indicatorText = gear.toString())
    gear == 1 -> GearDisplayState(selector = null, indicatorText = "1")
    else -> GearDisplayState(selector = null, indicatorText = "--")
}

/** Everything the canvas needs, already converted to dial fractions and display strings. */
internal data class PorscheClusterModel(
    val rpmFrac: Float,
    val rpmAvailable: Boolean,
    val redlineFrac: Float,
    val speedFrac: Float,
    val speedAvailable: Boolean,
    val speedLabels: List<String>,
    val speedSteps: Int,
    val speedMinor: Int,
    val speedCaption: String,
    val tempLabels: List<String>,
    val tempFrac: Float,
    val tempAvailable: Boolean,
    val tempCaption: String,
    val tempHot: Boolean,
    val boostLabels: List<String>,
    val boostFrac: Float,
    val boostAvailable: Boolean,
    val boostCaption: String,
    val boostHot: Boolean,
    val coolantFrac: Float?,
    val coolantMinLabel: String,
    val coolantMaxLabel: String,
    val fuelFrac: Float?,
    val compassLeft: String,
    val compassCenter: String,
    val compassRight: String,
    val showStatus: Boolean,
    val statusLine1: String,
    val statusLine2: String,
    val statusColor: Color,
    val iatText: String,
    val clockText: String,
    val voltText: String,
    val gearSelector: String?,
    val gearIndicatorText: String
)

private val COMPASS_POINTS = listOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")

private fun obdStatusLines(state: ObdConnectionState): Triple<String, String, Color> = when (state) {
    ObdConnectionState.CONNECTED -> Triple("OBD-II", "ONLINE", PorscheClusterColors.StatusGreen)
    ObdConnectionState.SCANNING -> Triple("LOOKING FOR", "ADAPTER", PorscheClusterColors.StatusAmber)
    ObdConnectionState.CONNECTING -> Triple("CONNECTING", "TO ADAPTER", PorscheClusterColors.StatusAmber)
    ObdConnectionState.INITIALIZING -> Triple("ADAPTER", "STARTING", PorscheClusterColors.StatusAmber)
    ObdConnectionState.ECU_PROBING -> Triple("WAITING FOR", "ECU", PorscheClusterColors.StatusAmber)
    ObdConnectionState.RECONNECTING -> Triple("RECONNECTING", "OBD-II", PorscheClusterColors.StatusAmber)
    ObdConnectionState.ERROR -> Triple("LINK FAULT", "TAP SOURCE", PorscheClusterColors.StatusRed)
    ObdConnectionState.DISCONNECTED -> Triple("OBD-II", "STANDBY", PorscheClusterColors.MutedLabel)
}

private fun clockText(): String {
    val cal = Calendar.getInstance()
    return String.format(
        Locale.US, "%02d:%02d", cal.get(Calendar.HOUR_OF_DAY), cal.get(Calendar.MINUTE)
    )
}

/**
 * Porsche-style five-dial instrument cluster, redrawn for V2 to match PORSCHE_target.png:
 * chrome bezels, black faces, amber ticks and numerals, thin red needles with domed grey hubs, and a
 * centre multifunction display. All dials are drawn in a single canvas so the overlapping order is
 * physically correct (side dials behind, MFD in the middle, tach and speedo in front).
 *
 * Left to right:
 * 1. Far-left: Engine Oil Temp (015C), falling back to Intake Air Temp (010F)
 * 2. Tachometer (010C)
 * 3. Centre MFD: compass, OBD link status / active navigation, digital speed, IAT, voltage, range,
 *    trip, clock, plus twin Coolant (0105) and Fuel (012F) gauges
 * 4. Speedometer (010D, GPS fallback)
 * 5. Far-right: Turbo boost (MAP 010B minus Baro 0133)
 *
 * Every gauge reads "unavailable" (dimmed needle at rest) until its PID is fresh.
 */
@Composable
fun PorscheAnalogueCluster(
    driveDisplay: DriveDisplayState,
    telemetry: VehicleTelemetry,
    obdDiagnostics: ObdDiagnostics,
    compassState: CompassState,
    navState: NavState,
    settings: CockpitSettings,
    onToggleSpeedUnit: () -> Unit,
    onOpenObdLink: () -> Unit,
    onOpenNav: () -> Unit,
    modifier: Modifier = Modifier
) {
    val unit = settings.speedUnit
    val isImperial = unit == SpeedUnit.MPH

    // Low-latency needle smoothing
    val maxRpmScale = 8000f
    val rpmAvailable = driveDisplay.rpm != null
    val animRpmFrac by animateFloatAsState(
        targetValue = driveDisplay.rpm?.let { (it.toFloat() / maxRpmScale).coerceIn(0f, 1f) } ?: 0f,
        animationSpec = tween(durationMillis = 110, easing = LinearOutSlowInEasing),
        label = "porsche_rpm_needle"
    )

    // Reference speedo runs 0-300 km/h; the mph face runs 0-180 mph
    val maxSpeedScale = if (isImperial) 180f else 300f
    val liveSpeedExact = driveDisplay.exactSpeedValue ?: driveDisplay.speedDisplayValue?.toFloat()
    val animSpeedFrac by animateFloatAsState(
        targetValue = liveSpeedExact?.let { (it / maxSpeedScale).coerceIn(0f, 1f) } ?: 0f,
        animationSpec = tween(durationMillis = 110, easing = LinearOutSlowInEasing),
        label = "porsche_speed_needle"
    )

    val leftTemp = resolvePorscheLeftTempState(telemetry, unit)
    val animTempFrac by animateFloatAsState(
        targetValue = leftTemp.normalizedFraction ?: 0f,
        animationSpec = tween(durationMillis = 180, easing = LinearOutSlowInEasing),
        label = "porsche_temp_needle"
    )

    // Coolant (0105): 40..120 °C
    val coolantFrac = telemetry.coolantTempC?.let { ((it - 40.0) / 80.0).toFloat().coerceIn(0f, 1f) }
    val animCoolantFrac by animateFloatAsState(
        targetValue = coolantFrac ?: 0f,
        animationSpec = tween(durationMillis = 180, easing = LinearOutSlowInEasing),
        label = "porsche_coolant_needle"
    )

    // Fuel level (012F): 0..100%
    val fuelFrac = telemetry.fuelLevelPct?.let { (it / 100.0).toFloat().coerceIn(0f, 1f) }
    val animFuelFrac by animateFloatAsState(
        targetValue = fuelFrac ?: 0f,
        animationSpec = tween(durationMillis = 180, easing = LinearOutSlowInEasing),
        label = "porsche_fuel_needle"
    )

    // Turbo boost (MAP 010B minus Baro 0133): -15..+22 PSI or -0.6..+1.5 bar
    val boostAvailable = telemetry.boostPsi != null
    val boostFrac = if (isImperial) {
        telemetry.boostPsi?.let { ((it + 15.0) / 37.0).toFloat().coerceIn(0f, 1f) }
    } else {
        telemetry.boostBar?.let { ((it + 0.6) / 2.1).toFloat().coerceIn(0f, 1f) }
    }
    val animBoostFrac by animateFloatAsState(
        targetValue = boostFrac ?: 0f,
        animationSpec = tween(durationMillis = 110, easing = LinearOutSlowInEasing),
        label = "porsche_boost_needle"
    )

    val boostText = when {
        !boostAvailable -> "N/A"
        isImperial -> {
            val psi = telemetry.boostPsi!!
            if (psi >= 0.0) String.format(Locale.US, "+%.1f", psi) else String.format(Locale.US, "%.1f", psi)
        }
        else -> {
            val bar = telemetry.boostBar!!
            if (bar >= 0.0) String.format(Locale.US, "+%.2f", bar) else String.format(Locale.US, "%.2f", bar)
        }
    }

    // Compass strip ("NW N NE" with the current heading in the middle)
    val heading = compassState.headingDeg
    val compassIdx = heading?.let { (((it % 360f) + 360f) % 360f / 45f).roundToInt() % 8 }
    val status = obdStatusLines(obdDiagnostics.connectionState)

    val model = PorscheClusterModel(
        rpmFrac = animRpmFrac,
        rpmAvailable = rpmAvailable,
        redlineFrac = settings.redlineRpm.coerceIn(4500, 7500).toFloat() / maxRpmScale,
        speedFrac = animSpeedFrac,
        speedAvailable = driveDisplay.speedDisplayValue != null,
        speedLabels = if (isImperial) {
            listOf("0", "20", "40", "60", "80", "100", "120", "140", "160", "180")
        } else {
            listOf("0", "30", "60", "90", "120", "150", "180", "210", "240", "270", "300")
        },
        speedSteps = if (isImperial) 9 else 10,
        speedMinor = if (isImperial) 4 else 3,
        speedCaption = unit.label,
        tempLabels = leftTemp.scaleLabels,
        tempFrac = animTempFrac,
        tempAvailable = leftTemp.normalizedFraction != null,
        tempCaption = leftTemp.title,
        tempHot = (leftTemp.normalizedFraction ?: 0f) >= 0.85f,
        boostLabels = if (isImperial) listOf("-15", "0", "+22") else listOf("-0.6", "0.4", "1.5"),
        boostFrac = animBoostFrac,
        boostAvailable = boostAvailable,
        boostCaption = if (isImperial) "PSI" else "bar",
        boostHot = (boostFrac ?: 0f) >= 0.85f,
        coolantFrac = if (coolantFrac != null) animCoolantFrac else null,
        coolantMinLabel = if (isImperial) "105" else "40",
        coolantMaxLabel = if (isImperial) "250" else "120",
        fuelFrac = if (fuelFrac != null) animFuelFrac else null,
        compassLeft = compassIdx?.let { COMPASS_POINTS[(it + 7) % 8] } ?: "",
        compassCenter = compassIdx?.let { COMPASS_POINTS[it] } ?: "-",
        compassRight = compassIdx?.let { COMPASS_POINTS[(it + 1) % 8] } ?: "",
        showStatus = !navState.isActive,
        statusLine1 = status.first,
        statusLine2 = status.second,
        statusColor = status.third,
        iatText = telemetry.intakeAirTempC?.let {
            if (isImperial) String.format(Locale.US, "IAT %.0f°F", it * 9.0 / 5.0 + 32.0)
            else String.format(Locale.US, "IAT %.0f°C", it)
        } ?: "IAT --",
        clockText = clockText(),
        voltText = telemetry.voltageValue?.let { String.format(Locale.US, "%.1fV", it) } ?: "-- V",
        gearSelector = resolveGearDisplay(telemetry.transmissionGear).selector,
        gearIndicatorText = resolveGearDisplay(telemetry.transmissionGear).indicatorText
    )

    val context = LocalContext.current
    val orbitron = remember { OrbitronFonts.load(context) }
    val paint = remember {
        // Orbitron for analogue dial numerals/labels (canvas paint + Compose overlays).
        orbitronTypeface = orbitron.boldTypeface
        orbitronMediumTypeface = orbitron.mediumTypeface
        newClusterPaint()
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(Color(0xFF0A0C10), Color(0xFF020304), Color(0xFF07090D))
                )
            )
            .testTag("porsche_analogue_cluster")
    ) {
        val wPx = constraints.maxWidth.toFloat()
        val hPx = constraints.maxHeight.toFloat()
        val s = minOf(wPx / PorscheLayout.VIEW_W, hPx / PorscheLayout.VIEW_H)
        val ox = (wPx - PorscheLayout.VIEW_W * s) / 2f
        val oy = (hPx - PorscheLayout.VIEW_H * s) / 2f - PorscheLayout.VIEW_Y0 * s
        val density = LocalDensity.current

        Canvas(modifier = Modifier.fillMaxSize()) {
            withTransform({
                translate(left = ox, top = oy)
                scale(scaleX = s, scaleY = s, pivot = Offset.Zero)
            }) {
                drawPorscheCluster(model, paint)
            }
        }

        // ---- Semantics / touch layers, positioned over the canvas dials ----
        @Composable
        fun DialZone(g: DialGeom, tag: String, description: String, onClick: (() -> Unit)? = null) {
            val side = with(density) { (g.r * 2f * s).toDp() }
            Box(
                modifier = Modifier
                    .offset { IntOffset((ox + (g.x - g.r) * s).roundToInt(), (oy + (g.y - g.r) * s).roundToInt()) }
                    .size(side)
                    .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
                    .semantics { contentDescription = description }
                    .testTag(tag)
            )
        }

        @Composable
        fun UText(
            text: String,
            leftU: Float,
            centerYU: Float,
            widthU: Float,
            sizeU: Float,
            color: Color,
            align: TextAlign = TextAlign.Center,
            textModifier: Modifier = Modifier
        ) {
            val hU = sizeU * 1.7f
            Box(
                modifier = Modifier
                    .offset {
                        IntOffset((ox + leftU * s).roundToInt(), (oy + (centerYU - hU / 2f) * s).roundToInt())
                    }
                    .size(with(density) { (widthU * s).toDp() }, with(density) { (hU * s).toDp() }),
                contentAlignment = when (align) {
                    TextAlign.Start -> Alignment.CenterStart
                    TextAlign.End -> Alignment.CenterEnd
                    else -> Alignment.Center
                }
            ) {
                Text(
                    text = text,
                    modifier = Modifier.wrapContentWidth(unbounded = true).then(textModifier),
                    color = color,
                    fontSize = with(density) { (sizeU * s).toSp() },
                    fontWeight = FontWeight.Bold,
                    fontFamily = orbitron.family,
                    maxLines = 1,
                    softWrap = false,
                    textAlign = align
                )
            }
        }

        val tachDesc = "Tachometer " + (driveDisplay.rpm?.let { "$it RPM" } ?: "RPM N/A")
        val speedDesc = driveDisplay.speedDisplayValue?.let { "$it ${unit.label}" } ?: "Speed N/A"

        DialZone(PorscheLayout.LEFT, "analogue_temp_dial", "Temperature dial ${leftTemp.unitLabel} ${leftTemp.formattedValue}")
        DialZone(PorscheLayout.RIGHT, "analogue_boost_dial", "Turbo boost dial $boostText")
        DialZone(PorscheLayout.MFD, "analogue_center_mfd_dial", "Multifunction display")
        DialZone(PorscheLayout.TACH, "analogue_tachometer_dial", tachDesc)
        DialZone(
            PorscheLayout.SPEEDO, "analogue_speedometer_dial",
            "Speedometer $speedDesc. Tap to switch MPH or KM/H.", onToggleSpeedUnit
        )

        // RPM readout under the tach hub
        val tach = PorscheLayout.TACH
        val tachFace = PorscheLayout.faceRadius(tach)
        Box(
            modifier = Modifier
                .offset {
                    IntOffset(
                        (ox + (tach.x - 17f) * s).roundToInt(),
                        (oy + (tach.y + tachFace * 0.50f - 5f) * s).roundToInt()
                    )
                }
                .size(with(density) { (34f * s).toDp() }, with(density) { (10f * s).toDp() })
                .background(Color(0xCC0A0D12), RoundedCornerShape(with(density) { (2.5f * s).toDp() }))
                .border(
                    with(density) { (0.4f * s).toDp() }, PorscheClusterColors.MfdBorder,
                    RoundedCornerShape(with(density) { (2.5f * s).toDp() })
                ),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = driveDisplay.rpm?.toString() ?: "N/A",
                color = if (rpmAvailable) PorscheClusterColors.WarmHighlight else PorscheClusterColors.MutedLabel,
                fontSize = with(density) { (6.4f * s).toSp() },
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                modifier = Modifier.testTag("analogue_rpm_readout")
            )
        }

        // Side-dial value readouts as real Text nodes (not canvas pixels) so the live value, or
        // an honest "N/A" when the PID is unavailable, is visible to Compose semantics/TalkBack.
        @Composable
        fun SideReadout(g: DialGeom, text: String, available: Boolean, tag: String) {
            Box(
                modifier = Modifier
                    .offset {
                        IntOffset(
                            (ox + (g.x - 15f) * s).roundToInt(),
                            (oy + (g.y + g.r * 0.50f - 5f) * s).roundToInt()
                        )
                    }
                    .size(with(density) { (30f * s).toDp() }, with(density) { (10f * s).toDp() })
                    .background(Color(0xCC0A0D12), RoundedCornerShape(with(density) { (2.5f * s).toDp() }))
                    .border(
                        with(density) { (0.4f * s).toDp() }, PorscheClusterColors.MfdBorder,
                        RoundedCornerShape(with(density) { (2.5f * s).toDp() })
                    ),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = text,
                    color = if (available) PorscheClusterColors.WarmHighlight else PorscheClusterColors.MutedLabel,
                    fontSize = with(density) { (6.0f * s).toSp() },
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.testTag(tag)
                )
            }
        }
        SideReadout(PorscheLayout.LEFT, leftTemp.formattedValue, leftTemp.normalizedFraction != null, "analogue_temp_readout")
        SideReadout(PorscheLayout.RIGHT, boostText, boostAvailable, "analogue_boost_readout")

        // ---- MFD overlays ----
        val mfd = PorscheLayout.MFD
        val cx = mfd.x
        val cy = mfd.y

        // Speed source, tap to open the OBD link screen
        val srcColor = when (driveDisplay.speedSource) {
            SpeedSource.OBD_II -> PorscheClusterColors.StatusGreen
            SpeedSource.GPS -> PorscheClusterColors.StatusAmber
            SpeedSource.NONE -> PorscheClusterColors.MutedLabel
        }
        UText(
            text = driveDisplay.speedSource.label,
            leftU = cx - 33f, centerYU = cy - 4f, widthU = 72f, sizeU = 4.8f, color = srcColor,
            textModifier = Modifier.clickable(onClick = onOpenObdLink).testTag("speed_source_indicator")
        )

        // Compass heading readout under the arrow
        val compassText = compassState.headingDeg?.let {
            "${compassState.cardinal} ${it.roundToInt() % 360}°"
        } ?: "HDG N/A"
        UText(
            text = compassText,
            leftU = cx - 80f, centerYU = cy + 4f, widthU = 36f, sizeU = 4.6f,
            color = PorscheClusterColors.MfdTextDim,
            textModifier = Modifier.testTag("analogue_mfd_compass")
        )

        // Digital speed in the orange box, tap to switch units
        val speedText = driveDisplay.speedDisplayValue?.toString() ?: "---"
        val boxWidthU = 13f + (speedText.length - 1).coerceAtLeast(0) * 6.2f
        Row(
            modifier = Modifier
                .offset { IntOffset((ox + (cx + 4f) * s).roundToInt(), (oy + (cy + 12f) * s).roundToInt()) }
                .clickable(onClick = onToggleSpeedUnit)
                .testTag("analogue_mfd_digital_speed"),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(with(density) { (boxWidthU * s).toDp() }, with(density) { (13f * s).toDp() })
                    .border(
                        with(density) { (2.2f * s).toDp() }, Color(0xFFF2A02D),
                        RoundedCornerShape(with(density) { (3f * s).toDp() })
                    ),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = speedText,
                    color = PorscheClusterColors.MfdInfoWhite,
                    fontSize = with(density) { (8.2f * s).toSp() },
                    fontWeight = FontWeight.ExtraBold,
                    fontFamily = orbitron.family,
                    maxLines = 1,
                    softWrap = false
                )
            }
            Text(
                text = unit.label.lowercase(Locale.US),
                color = Color(0xFFF0A030),
                fontSize = with(density) { (4.4f * s).toSp() },
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                modifier = Modifier.padding(start = with(density) { (1.5f * s).toDp() })
            )
        }

        // Range (left) and trip (right) on the lower info row
        val rangeStr = driveDisplay.estimatedRangeMiles?.let { rng ->
            val v = if (isImperial) rng else rng * 1.60934
            String.format(Locale.US, "RNG %.0f %s", v, unit.distanceLabel)
        } ?: "RNG N/A"
        UText(
            text = rangeStr,
            leftU = cx - 57.5f, centerYU = cy + 32.5f, widthU = 46f, sizeU = 6.2f,
            color = if (driveDisplay.estimatedRangeMiles != null) PorscheClusterColors.MfdInfoWhite else PorscheClusterColors.MutedLabel,
            align = TextAlign.Start,
            textModifier = Modifier.testTag("analogue_mfd_range")
        )
        val distVal = if (isImperial) driveDisplay.tripDistanceMiles else driveDisplay.tripDistanceMiles * 1.60934
        UText(
            text = String.format(Locale.US, "TRP %.1f %s", distVal, unit.distanceLabel),
            leftU = cx + 22f, centerYU = cy + 32.5f, widthU = 48f, sizeU = 6.2f,
            color = PorscheClusterColors.MfdInfoWhite,
            align = TextAlign.End,
            textModifier = Modifier.testTag("analogue_mfd_trip")
        )

        // Active navigation banner replaces the OBD status block in the centre column
        if (navState.isActive) {
            Row(
                modifier = Modifier
                    .offset { IntOffset((ox + (cx - 41f) * s).roundToInt(), (oy + (cy - 46f) * s).roundToInt()) }
                    .size(with(density) { (86f * s).toDp() }, with(density) { (36f * s).toDp() })
                    .background(Color(0xFF132218), RoundedCornerShape(with(density) { (4f * s).toDp() }))
                    .clickable(onClick = onOpenNav)
                    .padding(horizontal = with(density) { (3f * s).toDp() }),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = maneuverArrowIcon(navState.maneuver),
                    contentDescription = navState.maneuver.name,
                    tint = PorscheClusterColors.WarmHighlight,
                    modifier = Modifier.size(with(density) { (15f * s).toDp() })
                )
                Column(
                    modifier = Modifier
                        .padding(start = with(density) { (3f * s).toDp() })
                        .width(with(density) { (62f * s).toDp() })
                ) {
                    Text(
                        text = navState.currentStreet.ifBlank { navState.destinationName }.ifBlank { "NAV ACTIVE" },
                        color = Color.White,
                        fontSize = with(density) { (6.4f * s).toSp() },
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = listOf(navState.nextTurnDistanceText, navState.etaText)
                            .filter { it.isNotBlank() && it != "---" && it != "--:--" }
                            .joinToString("  •  "),
                        color = PorscheClusterColors.WarmNumerals,
                        fontSize = with(density) { (5.6f * s).toSp() },
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

/** Draws every dial in U space. Back to front: side dials, MFD, tach and speedo. */
internal fun DrawScope.drawPorscheCluster(m: PorscheClusterModel, p: Paint) {
    drawSideDial(PorscheLayout.LEFT, true, p, m.tempLabels, m.tempFrac, m.tempCaption, m.tempAvailable, m.tempHot)
    drawSideDial(PorscheLayout.RIGHT, false, p, m.boostLabels, m.boostFrac, m.boostCaption, m.boostAvailable, m.boostHot)
    drawMfd(p, m)
    drawMainDial(
        PorscheLayout.TACH, p, listOf("0", "1", "2", "3", "4", "5", "6", "7", "8"),
        majorSteps = 8, minorPer = 4, hotFrom = m.redlineFrac,
        fraction = m.rpmFrac, caption = "1/MIN X1000", numeralSize = 13.5f, available = m.rpmAvailable
    )
    drawMainDial(
        PorscheLayout.SPEEDO, p, m.speedLabels,
        majorSteps = m.speedSteps, minorPer = m.speedMinor, hotFrom = null,
        fraction = m.speedFrac, caption = m.speedCaption, numeralSize = 10.6f, available = m.speedAvailable
    )
}

private fun DrawScope.drawMfd(p: Paint, m: PorscheClusterModel) {
    val g = PorscheLayout.MFD
    val c = g.center
    val cx = c.x
    val cy = c.y
    drawDialBezel(c, g.r, g.r * 0.105f, SolidColor(Color(0xFF020204)))

    // Screen panel: circle-clipped rectangle with three columns
    clipPath(Path().apply { addOval(Rect(center = c, radius = 88f)) }) {
        drawRect(PorscheClusterColors.MfdPanel, Offset(cx - 90f, cy - 64f), Size(180f, 73.5f))
        drawRect(PorscheClusterColors.MfdPanelInner, Offset(cx - 43.75f, cy - 64f), Size(88.75f, 73.5f))
        drawRect(PorscheClusterColors.MfdDivider, Offset(cx - 44.3f, cy - 64f), Size(0.7f, 73.5f))
        drawRect(PorscheClusterColors.MfdDivider, Offset(cx + 44.7f, cy - 64f), Size(0.7f, 73.5f))
    }
    drawRect(Color(0xFF8A93A3), Offset(cx - 69f, cy + 9.2f), Size(139f, 0.9f))

    // Compass column
    drawLabel(p, m.compassLeft, cx - 76.5f, cy - 22f, 5.4f, PorscheClusterColors.MfdTextDim, scaleX = 1f)
    drawLabel(p, m.compassCenter, cx - 62f, cy - 22f, 10.5f, Color(0xFFE8F2F8), scaleX = 1f)
    drawLabel(p, m.compassRight, cx - 47.5f, cy - 22f, 5.4f, PorscheClusterColors.MfdTextDim, scaleX = 1f)
    drawPath(
        Path().apply {
            moveTo(cx - 62f, cy - 14f); lineTo(cx - 67f, cy - 1f); lineTo(cx - 62f, cy - 4.5f)
            lineTo(cx - 57f, cy - 1f); close()
        },
        Color(0xFFE6F0F5)
    )

    // Centre column: OBD link status (navigation banner is a Compose overlay)
    if (m.showStatus) {
        val ring = Offset(cx + 3f, cy - 52f)
        drawCircle(m.statusColor, radius = 12f, center = ring, style = Stroke(width = 2.6f))
        drawCircle(m.statusColor.copy(alpha = 0.35f), radius = 4.5f, center = ring)
        drawLabel(p, m.statusLine1, cx + 3f, cy - 28.5f, 8.2f, PorscheClusterColors.MfdText, scaleX = 1f, bold = false)
        drawLabel(p, m.statusLine2, cx + 3f, cy - 17.5f, 8.2f, PorscheClusterColors.MfdText, scaleX = 1f, bold = false)
    }

    // Gear selector (P/R/N/D) with the actual-gear indicator (1..10) below it, from PID 01A4.
    // The old decorative 6..1 column is gone; "--" and no highlight when gear is unknown,
    // stale, park/neutral (0) or possibly-reverse (1) — never an invented gear.
    val gearLetters = listOf("P", "R", "N", "D")
    for (i in gearLetters.indices) {
        val y = cy - 45.5f + i * 10f
        val selected = m.gearSelector == gearLetters[i]
        if (selected) {
            drawCircle(
                PorscheClusterColors.StatusAmber, radius = 6.5f,
                center = Offset(cx + 57f, y), style = Stroke(width = 1.4f)
            )
        }
        drawLabel(
            p, gearLetters[i], cx + 57f, y, 7.6f,
            if (selected) PorscheClusterColors.WarmHighlight else Color(0xFF6F7A86),
            scaleX = 1f, bold = selected
        )
    }
    drawLabel(
        p, m.gearIndicatorText, cx + 57f, cy - 1f, 11f,
        if (m.gearIndicatorText == "--") Color(0xFF6F7A86) else PorscheClusterColors.WarmHighlight,
        scaleX = 1f
    )

    // Info band
    drawLabel(p, m.iatText, cx - 57.5f, cy + 19f, 7.2f, PorscheClusterColors.MfdInfoWhite, scaleX = 1f, align = Paint.Align.LEFT)
    drawLabel(p, m.clockText, cx + 68f, cy + 19f, 7.6f, PorscheClusterColors.MfdInfoWhite, scaleX = 1f, align = Paint.Align.RIGHT)
    drawLabel(p, m.voltText, cx - 5f, cy + 31f, 4.8f, PorscheClusterColors.MfdAmber, scaleX = 1f)

    // Twin mini gauges (coolant left, fuel right)
    drawMiniGauge(p, Offset(cx - 43.75f, cy + 83f), m.coolantMinLabel, m.coolantMaxLabel, m.coolantFrac) {
        drawCoolantIcon(cx - 22.5f, cy + 98f)
    }
    drawMiniGauge(p, Offset(cx + 43.75f, cy + 83f), "0", "4/4", m.fuelFrac) {
        drawFuelIcon(cx + 23.7f, cy + 98f)
    }
}
