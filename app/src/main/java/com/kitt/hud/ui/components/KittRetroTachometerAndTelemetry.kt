package com.kitt.hud.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kitt.hud.data.model.CockpitSettings
import com.kitt.hud.data.model.ObdTelemetrySlot
import com.kitt.hud.data.model.SpeedUnit
import com.kitt.hud.data.model.VehicleTelemetry
import com.kitt.hud.ui.theme.LocalKittColors
import java.util.Locale
import kotlin.math.roundToInt

const val RETRO_TACH_CIRCULAR_LED_COUNT = 28

/**
 * Right instrument panel reconstructing KITT HUD.png:
 * - Upper bay: Wide shallow upward arch of individual circular red LEDs with white RPM scale
 *   markings, red backlit 4-digit native Canvas seven-segment RPM readout, and white RPM unit box.
 * - Lower bay: Two columns x three rows of live OBD-II telemetry instruments with yellow status
 *   dots, white labels, real numerical values/units (or dashes), and sensor-specific LED bars.
 */
@Composable
fun KittRetroRightPanel(
    rpm: Int?,
    telemetry: VehicleTelemetry,
    settings: CockpitSettings,
    modifier: Modifier = Modifier
) {
    val colors = LocalKittColors.current
    val slots = if (settings.telemetrySlots.size == 6) settings.telemetrySlots else ObdTelemetrySlot.DEFAULT_SIX

    Column(
        modifier = modifier
            .background(colors.background)
            .testTag("drive_retro_right_panel"),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        // Upper bay: Wide shallow circular LED tachometer arch + 4-digit RPM + RPM unit box
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1.12f)
                .testTag("drive_tachometer_cluster")
        ) {
            RetroPanelGridBackdrop(
                verticalColumns = 6,
                drawLeftDivider = true,
                modifier = Modifier.fillMaxSize()
            )

            // Wide shallow upward arch of 28 individual circular red LEDs + white numerical scale
            WideShallowCircularLedArchCanvas(
                rpm = rpm,
                maxRpm = settings.maxRpm,
                redlineRpm = settings.redlineRpm,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 6.dp, vertical = 4.dp)
                    .testTag("tachometer_wide_shallow_arch")
            )

            // Positioned under the right-center open hollow of the arch (matching KITT HUD.png)
            Row(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .fillMaxWidth(0.56f)
                    .fillMaxHeight(0.46f)
                    .padding(end = 10.dp, bottom = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.Bottom
            ) {
                BacklitRedSevenSegmentBox(
                    text = rpm?.coerceIn(0, 9999)?.toString() ?: "----",
                    digitCount = 4,
                    modifier = Modifier
                        .weight(1.45f)
                        .fillMaxHeight()
                        .testTag("rpm_seven_segment_digits")
                )
                RetroUnitBox(
                    unitText = "RPM",
                    modifier = Modifier
                        .weight(0.58f)
                        .fillMaxHeight(0.70f)
                        .testTag("rpm_unit_label")
                )
            }
        }

        // Lower bay: 2 columns x 3 rows of live OBD-II telemetry instruments
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(0.96f)
                .testTag("drive_six_obd_instruments")
        ) {
            RetroPanelGridBackdrop(
                verticalColumns = 6,
                drawLeftDivider = true,
                modifier = Modifier.fillMaxSize()
            )

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.SpaceEvenly
            ) {
                for (row in 0 until 3) {
                    val leftSlot = slots[row * 2]
                    val rightSlot = slots[row * 2 + 1]
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RetroObdTelemetryInstrument(
                            reading = evaluateSlotReading(leftSlot, telemetry, settings),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("obd_slot_${row * 2}_${leftSlot.name.lowercase(Locale.US)}")
                        )
                        RetroObdTelemetryInstrument(
                            reading = evaluateSlotReading(rightSlot, telemetry, settings),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("obd_slot_${row * 2 + 1}_${rightSlot.name.lowercase(Locale.US)}")
                        )
                    }
                }
            }
        }
    }
}

/**
 * Wide, shallow upward arch of individual circular red LEDs faithfully matching KITT HUD.png.
 * Sweeps smoothly from bottom-left up across a broad crest and slightly down to the right,
 * keeping the bottom completely open. Never draws rectangular LEDs or a circular dial.
 */
@Composable
fun WideShallowCircularLedArchCanvas(
    rpm: Int?,
    maxRpm: Int,
    redlineRpm: Int,
    modifier: Modifier = Modifier
) {
    val colors = LocalKittColors.current
    val safeMax = maxRpm.coerceIn(4000, 10000)
    val safeRedline = redlineRpm.coerceIn(3000, safeMax)
    val rpmFrac = rpm?.let { (it.toFloat() / safeMax.toFloat()).coerceIn(0f, 1f) }
    val litCount = rpmFrac?.let { (it * RETRO_TACH_CIRCULAR_LED_COUNT).roundToInt() } ?: 0

    Canvas(modifier = modifier) {
        if (size.width <= 0f || size.height <= 0f) return@Canvas

        // Quadratic Bezier defining the exact wide, shallow upward arch from KITT HUD.png
        val p0 = Offset(size.width * 0.06f, size.height * 0.84f) // lower-left start
        val p1 = Offset(size.width * 0.44f, size.height * -0.06f) // broad shallow upper crest control
        val p2 = Offset(size.width * 0.95f, size.height * 0.27f) // right tail slope

        fun archPoint(t: Float): Offset {
            val u = 1f - t
            val x = u * u * p0.x + 2f * u * t * p1.x + t * t * p2.x
            val y = u * u * p0.y + 2f * u * t * p1.y + t * t * p2.y
            return Offset(x, y)
        }

        val ledRadius = (size.width / (RETRO_TACH_CIRCULAR_LED_COUNT * 2.55f)).coerceIn(3.2f, 8.5f)

        // Draw all 28 individual circular red LEDs progressively from left to right
        for (i in 0 until RETRO_TACH_CIRCULAR_LED_COUNT) {
            val t = i.toFloat() / (RETRO_TACH_CIRCULAR_LED_COUNT - 1).toFloat()
            val pt = archPoint(t)
            val isLit = rpm != null && i < litCount
            val segRpm = t * safeMax
            val activeLedColor = if (segRpm >= safeRedline) Color(0xFFFF0000) else colors.ledRed
            drawCircularRedLed(
                center = pt,
                radius = ledRadius,
                isLit = isLit,
                litColor = activeLedColor,
                dimColor = colors.ledRedDim
            )
        }

        // White numerical RPM scale markings cleanly placed underneath the circular arch
        val maxK = (safeMax / 1000).coerceAtLeast(4)
        val scalePaint = android.graphics.Paint().apply {
            isAntiAlias = true
            color = android.graphics.Color.WHITE
            textSize = (size.height * 0.095f).coerceIn(14f, 22f)
            textAlign = android.graphics.Paint.Align.CENTER
            typeface = android.graphics.Typeface.create(android.graphics.Typeface.MONOSPACE, android.graphics.Typeface.BOLD)
        }
        val redlineScalePaint = android.graphics.Paint(scalePaint).apply {
            color = android.graphics.Color.rgb(255, 80, 80)
        }

        for (k in 1..maxK) {
            val t = ((k * 1000f) / safeMax.toFloat()).coerceIn(0f, 1f)
            val pt = archPoint(t)
            val labelText = "${k}K"
            val paint = if (k * 1000 >= safeRedline) redlineScalePaint else scalePaint
            drawContext.canvas.nativeCanvas.drawText(
                labelText,
                pt.x,
                pt.y + ledRadius + scalePaint.textSize * 1.05f,
                paint
            )
        }

        // Left vertical reference ticks matching the retro PNG aesthetic (25 / 50 / 75 / 100% load scale)
        val leftRefPaint = android.graphics.Paint(scalePaint).apply {
            textAlign = android.graphics.Paint.Align.LEFT
            textSize = (size.height * 0.082f).coerceIn(12f, 18f)
            color = android.graphics.Color.argb(210, 230, 235, 240)
        }
        val leftMarks = listOf("100" to 0.16f, "75" to 0.34f, "50" to 0.52f, "25" to 0.70f)
        leftMarks.forEach { (txt, ny) ->
            drawContext.canvas.nativeCanvas.drawText(txt, 4f, size.height * ny, leftRefPaint)
        }
    }
}

enum class TelemetryZone {
    NORMAL,
    AMBER,
    RED
}

data class SlotTelemetryReading(
    val label: String,
    val formattedValue: String,
    val minScaleLabel: String,
    val maxScaleLabel: String,
    val normalizedFraction: Float?,
    val isAvailable: Boolean,
    val zoneForSegment: (Int, Int) -> TelemetryZone,
    val currentZone: TelemetryZone
)

/**
 * Pure deterministic evaluator mapping each configurable ObdTelemetrySlot to its genuine
 * OBD-II reading, unit, scale, and sensor-specific warning thresholds.
 * Never fabricates missing readings (returns isAvailable = false and "---").
 */
fun evaluateSlotReading(
    slot: ObdTelemetrySlot,
    telemetry: VehicleTelemetry,
    settings: CockpitSettings
): SlotTelemetryReading {
    val isImperial = settings.speedUnit == SpeedUnit.MPH

    return when (slot) {
        ObdTelemetrySlot.COOLANT_TEMP -> {
            val tempC = telemetry.coolantTempC
            val warnC = settings.coolantWarningC.toDouble()
            val amberC = (warnC - 7.0).coerceAtLeast(92.0)
            val minC = 40.0
            val maxC = 125.0
            val frac = tempC?.let { ((it - minC) / (maxC - minC)).toFloat().coerceIn(0f, 1f) }
            val formatted = tempC?.let {
                if (isImperial) String.format(Locale.US, "%.0f°F", it * 9.0 / 5.0 + 32.0)
                else String.format(Locale.US, "%.0f°C", it)
            } ?: "---"
            val curZone = when {
                tempC == null -> TelemetryZone.NORMAL
                tempC >= warnC -> TelemetryZone.RED
                tempC >= amberC -> TelemetryZone.AMBER
                else -> TelemetryZone.NORMAL
            }
            SlotTelemetryReading(
                label = "COOLANT",
                formattedValue = formatted,
                minScaleLabel = if (isImperial) "100" else "40",
                maxScaleLabel = if (isImperial) "255" else "125",
                normalizedFraction = frac,
                isAvailable = tempC != null,
                zoneForSegment = { i, count ->
                    val segC = minC + ((i + 1).toDouble() / count) * (maxC - minC)
                    when {
                        segC >= warnC -> TelemetryZone.RED
                        segC >= amberC -> TelemetryZone.AMBER
                        else -> TelemetryZone.NORMAL
                    }
                },
                currentZone = curZone
            )
        }

        ObdTelemetrySlot.FUEL_LEVEL -> {
            val fuel = telemetry.fuelLevelPct
            val lowWarn = settings.lowFuelWarningPct.toDouble()
            val amberWarn = (lowWarn + 10.0).coerceAtMost(35.0)
            val frac = fuel?.let { (it / 100.0).toFloat().coerceIn(0f, 1f) }
            val formatted = fuel?.let { String.format(Locale.US, "%.0f%%", it) } ?: "---"
            val curZone = when {
                fuel == null -> TelemetryZone.NORMAL
                fuel <= lowWarn -> TelemetryZone.RED
                fuel <= amberWarn -> TelemetryZone.AMBER
                else -> TelemetryZone.NORMAL
            }
            SlotTelemetryReading(
                label = "FUEL LEVEL",
                formattedValue = formatted,
                minScaleLabel = "0",
                maxScaleLabel = "100",
                normalizedFraction = frac,
                isAvailable = fuel != null,
                zoneForSegment = { i, count ->
                    val segPct = ((i + 1).toDouble() / count) * 100.0
                    when {
                        segPct <= lowWarn -> TelemetryZone.RED
                        segPct <= amberWarn -> TelemetryZone.AMBER
                        else -> TelemetryZone.NORMAL
                    }
                },
                currentZone = curZone
            )
        }

        ObdTelemetrySlot.INTAKE_AIR_TEMP -> {
            val iatC = telemetry.intakeAirTempC
            val minC = -20.0
            val maxC = 85.0
            val frac = iatC?.let { ((it - minC) / (maxC - minC)).toFloat().coerceIn(0f, 1f) }
            val formatted = iatC?.let {
                if (isImperial) String.format(Locale.US, "%.0f°F", it * 9.0 / 5.0 + 32.0)
                else String.format(Locale.US, "%.0f°C", it)
            } ?: "---"
            val curZone = when {
                iatC == null -> TelemetryZone.NORMAL
                iatC >= 63.0 -> TelemetryZone.RED
                iatC >= 49.0 -> TelemetryZone.AMBER
                else -> TelemetryZone.NORMAL
            }
            SlotTelemetryReading(
                label = "INTAKE AIR",
                formattedValue = formatted,
                minScaleLabel = if (isImperial) "0" else "-20",
                maxScaleLabel = if (isImperial) "185" else "85",
                normalizedFraction = frac,
                isAvailable = iatC != null,
                zoneForSegment = { i, count ->
                    val segC = minC + ((i + 1).toDouble() / count) * (maxC - minC)
                    when {
                        segC >= 63.0 -> TelemetryZone.RED
                        segC >= 49.0 -> TelemetryZone.AMBER
                        else -> TelemetryZone.NORMAL
                    }
                },
                currentZone = curZone
            )
        }

        ObdTelemetrySlot.CONTROL_VOLTAGE -> {
            val volts = telemetry.controlModuleVoltage
            val minV = 10.5
            val maxV = 16.0
            val lowW = settings.lowVoltageWarning.toDouble()
            val highW = settings.highVoltageWarning.toDouble()
            val frac = volts?.let { ((it - minV) / (maxV - minV)).toFloat().coerceIn(0f, 1f) }
            val formatted = volts?.let { String.format(Locale.US, "%.1fV", it) } ?: "---"
            val curZone = when {
                volts == null -> TelemetryZone.NORMAL
                volts <= lowW || volts >= highW -> TelemetryZone.RED
                volts <= (lowW + 0.5) || volts >= (highW - 0.3) -> TelemetryZone.AMBER
                else -> TelemetryZone.NORMAL
            }
            SlotTelemetryReading(
                label = "CTRL VOLT",
                formattedValue = formatted,
                minScaleLabel = "10.5",
                maxScaleLabel = "16V",
                normalizedFraction = frac,
                isAvailable = volts != null,
                zoneForSegment = { i, count ->
                    val segV = minV + ((i + 1).toDouble() / count) * (maxV - minV)
                    when {
                        segV <= lowW || segV >= highW -> TelemetryZone.RED
                        segV <= (lowW + 0.5) || segV >= (highW - 0.3) -> TelemetryZone.AMBER
                        else -> TelemetryZone.NORMAL
                    }
                },
                currentZone = curZone
            )
        }

        ObdTelemetrySlot.TURBO_BOOST -> {
            // Strictly MAP (010B) minus Barometric (0133); never mislabels raw MAP as boost!
            val psi = telemetry.boostPsi
            val minPsi = -15.0
            val maxPsi = 22.0
            val frac = psi?.let { ((it - minPsi) / (maxPsi - minPsi)).toFloat().coerceIn(0f, 1f) }
            val formatted = psi?.let {
                if (it < 0.0) String.format(Locale.US, "VAC %.1f", it)
                else String.format(Locale.US, "+%.1f PSI", it)
            } ?: "---"
            val curZone = when {
                psi == null -> TelemetryZone.NORMAL
                psi >= 18.0 -> TelemetryZone.RED
                psi >= 13.0 -> TelemetryZone.AMBER
                else -> TelemetryZone.NORMAL
            }
            SlotTelemetryReading(
                label = "TURBO BOOST",
                formattedValue = formatted,
                minScaleLabel = "-15",
                maxScaleLabel = "+22",
                normalizedFraction = frac,
                isAvailable = psi != null,
                zoneForSegment = { i, count ->
                    val segPsi = minPsi + ((i + 1).toDouble() / count) * (maxPsi - minPsi)
                    when {
                        segPsi >= 18.0 -> TelemetryZone.RED
                        segPsi >= 13.0 -> TelemetryZone.AMBER
                        else -> TelemetryZone.NORMAL
                    }
                },
                currentZone = curZone
            )
        }

        ObdTelemetrySlot.ENGINE_LOAD -> {
            val load = telemetry.engineLoadPct
            val frac = load?.let { (it / 100.0).toFloat().coerceIn(0f, 1f) }
            val formatted = load?.let { String.format(Locale.US, "%.0f%%", it) } ?: "---"
            val curZone = when {
                load == null -> TelemetryZone.NORMAL
                load >= 90.0 -> TelemetryZone.RED
                load >= 75.0 -> TelemetryZone.AMBER
                else -> TelemetryZone.NORMAL
            }
            SlotTelemetryReading(
                label = "ENG LOAD",
                formattedValue = formatted,
                minScaleLabel = "0",
                maxScaleLabel = "100",
                normalizedFraction = frac,
                isAvailable = load != null,
                zoneForSegment = { i, count ->
                    val segPct = ((i + 1).toDouble() / count) * 100.0
                    when {
                        segPct >= 90.0 -> TelemetryZone.RED
                        segPct >= 75.0 -> TelemetryZone.AMBER
                        else -> TelemetryZone.NORMAL
                    }
                },
                currentZone = curZone
            )
        }

        ObdTelemetrySlot.THROTTLE_POS -> {
            val thr = telemetry.throttlePct
            val frac = thr?.let { (it / 100.0).toFloat().coerceIn(0f, 1f) }
            val formatted = thr?.let { String.format(Locale.US, "%.0f%%", it) } ?: "---"
            val curZone = when {
                thr == null -> TelemetryZone.NORMAL
                thr >= 90.0 -> TelemetryZone.RED
                thr >= 75.0 -> TelemetryZone.AMBER
                else -> TelemetryZone.NORMAL
            }
            SlotTelemetryReading(
                label = "THROTTLE",
                formattedValue = formatted,
                minScaleLabel = "0",
                maxScaleLabel = "100",
                normalizedFraction = frac,
                isAvailable = thr != null,
                zoneForSegment = { i, count ->
                    val segPct = ((i + 1).toDouble() / count) * 100.0
                    when {
                        segPct >= 90.0 -> TelemetryZone.RED
                        segPct >= 75.0 -> TelemetryZone.AMBER
                        else -> TelemetryZone.NORMAL
                    }
                },
                currentZone = curZone
            )
        }

        ObdTelemetrySlot.MANIFOLD_PRESSURE -> {
            val map = telemetry.intakeManifoldKpa
            val minKpa = 20.0
            val maxKpa = 230.0
            val frac = map?.let { ((it - minKpa) / (maxKpa - minKpa)).toFloat().coerceIn(0f, 1f) }
            val formatted = map?.let { String.format(Locale.US, "%.0f kPa", it) } ?: "---"
            val curZone = when {
                map == null -> TelemetryZone.NORMAL
                map >= 200.0 -> TelemetryZone.RED
                map >= 160.0 -> TelemetryZone.AMBER
                else -> TelemetryZone.NORMAL
            }
            SlotTelemetryReading(
                label = "MAP ABS",
                formattedValue = formatted,
                minScaleLabel = "20",
                maxScaleLabel = "230",
                normalizedFraction = frac,
                isAvailable = map != null,
                zoneForSegment = { i, count ->
                    val segKpa = minKpa + ((i + 1).toDouble() / count) * (maxKpa - minKpa)
                    when {
                        segKpa >= 200.0 -> TelemetryZone.RED
                        segKpa >= 160.0 -> TelemetryZone.AMBER
                        else -> TelemetryZone.NORMAL
                    }
                },
                currentZone = curZone
            )
        }

        ObdTelemetrySlot.ENGINE_OIL_TEMP -> {
            val oilC = telemetry.engineOilTempC
            val minC = 50.0
            val maxC = 150.0
            val frac = oilC?.let { ((it - minC) / (maxC - minC)).toFloat().coerceIn(0f, 1f) }
            val formatted = oilC?.let {
                if (isImperial) String.format(Locale.US, "%.0f°F", it * 9.0 / 5.0 + 32.0)
                else String.format(Locale.US, "%.0f°C", it)
            } ?: "---"
            val curZone = when {
                oilC == null -> TelemetryZone.NORMAL
                oilC >= 127.0 -> TelemetryZone.RED
                oilC >= 115.0 -> TelemetryZone.AMBER
                else -> TelemetryZone.NORMAL
            }
            SlotTelemetryReading(
                label = "OIL TEMP",
                formattedValue = formatted,
                minScaleLabel = if (isImperial) "120" else "50",
                maxScaleLabel = if (isImperial) "300" else "150",
                normalizedFraction = frac,
                isAvailable = oilC != null,
                zoneForSegment = { i, count ->
                    val segC = minC + ((i + 1).toDouble() / count) * (maxC - minC)
                    when {
                        segC >= 127.0 -> TelemetryZone.RED
                        segC >= 115.0 -> TelemetryZone.AMBER
                        else -> TelemetryZone.NORMAL
                    }
                },
                currentZone = curZone
            )
        }
    }
}

/**
 * Single compact retro OBD-II instrument cell matching KITT HUD.png:
 * Top line: 3 small yellow status lights + compact white label + actual live reading/unit.
 * Bottom line: min scale + 12 rectangular LED segments (sensor-specific green/amber/red) + max scale.
 */
@Composable
fun RetroObdTelemetryInstrument(
    reading: SlotTelemetryReading,
    modifier: Modifier = Modifier
) {
    val colors = LocalKittColors.current
    val valueColor = when {
        !reading.isAvailable -> colors.textMuted
        reading.currentZone == TelemetryZone.RED -> colors.ledRed
        reading.currentZone == TelemetryZone.AMBER -> colors.ledAmber
        else -> colors.textPrimary
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        // Header row: 3 yellow status dots + white label + live numerical reading
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                YellowIndicatorTrio(
                    lit1 = reading.isAvailable,
                    lit2 = reading.isAvailable && reading.currentZone != TelemetryZone.NORMAL,
                    lit3 = reading.isAvailable && reading.currentZone == TelemetryZone.RED,
                    modifier = Modifier
                        .width(24.dp)
                        .height(9.dp)
                )
                Text(
                    text = reading.label,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.4.sp
                    ),
                    color = colors.textPrimary,
                    maxLines = 1
                )
            }
            Text(
                text = reading.formattedValue,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold
                ),
                color = valueColor,
                maxLines = 1
            )
        }

        // Bar row: min scale + 12 horizontal rectangular LEDs + max scale
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = reading.minScaleLabel,
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 8.5.sp),
                color = colors.textPrimary,
                maxLines = 1
            )
            RetroRectangularTelemetryBar(
                reading = reading,
                segmentCount = 12,
                modifier = Modifier
                    .weight(1f)
                    .height(9.dp)
            )
            Text(
                text = reading.maxScaleLabel,
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 8.5.sp),
                color = colors.textPrimary,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun RetroRectangularTelemetryBar(
    reading: SlotTelemetryReading,
    segmentCount: Int,
    modifier: Modifier = Modifier
) {
    val colors = LocalKittColors.current
    Canvas(modifier = modifier) {
        if (segmentCount <= 0 || size.width <= 0f) return@Canvas
        val gap = 2.dp.toPx()
        val segW = ((size.width - gap * (segmentCount - 1)) / segmentCount).coerceAtLeast(2f)
        val litCount = reading.normalizedFraction?.let { (it.coerceIn(0f, 1f) * segmentCount).roundToInt() } ?: 0

        for (i in 0 until segmentCount) {
            val isLit = reading.isAvailable && i < litCount
            val zone = reading.zoneForSegment(i, segmentCount)
            val color = when (zone) {
                TelemetryZone.NORMAL -> if (isLit) colors.ledGreen else colors.ledGreenDim
                TelemetryZone.AMBER -> if (isLit) colors.ledAmber else colors.ledAmberDim
                TelemetryZone.RED -> if (isLit) colors.ledRed else colors.ledRedDim
            }
            drawRoundRect(
                color = color,
                topLeft = Offset(i * (segW + gap), 0f),
                size = Size(segW, size.height),
                cornerRadius = CornerRadius(1.dp.toPx(), 1.dp.toPx())
            )
        }
    }
}
