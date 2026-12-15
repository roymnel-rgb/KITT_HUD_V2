package com.kitt.hud.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kitt.hud.data.model.CockpitSettings
import com.kitt.hud.data.model.CompassState
import com.kitt.hud.data.model.DriveDisplayState
import com.kitt.hud.data.model.ObdTelemetrySlot
import com.kitt.hud.data.model.SpeedSource
import com.kitt.hud.data.model.SpeedUnit
import com.kitt.hud.data.model.TurquoiseDisplayMode
import com.kitt.hud.data.model.VehicleTelemetry
import com.kitt.hud.data.model.VoiceState
import java.util.Locale
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

/*
 * Digital K.I.T.T. dashboard, laid out on the 1204 x 431 design grid of FULL_DASH.png:
 *   left  : segmented speed bar, MI/TRIP/RANGE odometer, 3-digit speedometer + MPH key,
 *           SIGNAL / TUNING bars, LO..CB voice-modulator columns, 10-digit display
 *   right : segmented RPM arch, 4-digit tachometer + RPM key, six live OBD-II bar gauges
 * Everything is drawn in design units and scaled to the available area. All LEDs are thick
 * solid blocks (never dots), lit = bright, unlit = dim ghost of the same colour.
 */

private const val DW = 1204f
private const val DH = 431f

private val LedRed = Color(0xFFFF1E1E)
private val LedGreen = Color(0xFF14E626)
private val LedYellow = Color(0xFFFFE600)
private val LedPink = Color(0xFFFF8C96)
private val PanelFill = Color(0xFF161212)
private val PanelEdge = Color(0xFF3A3434)
private val DigitGhost = Color(0xFF3A0808)

private class DashScale(val sx: Float, val sy: Float) {
    val m: Float get() = minOf(sx, sy)
}

private fun Modifier.at(s: DashScale, x: Float, y: Float, w: Float, h: Float): Modifier =
    this.offset((x * s.sx).dp, (y * s.sy).dp).size((w * s.sx).dp, (h * s.sy).dp)

private fun dim(c: Color, k: Float = 0.2f) = Color(c.red * k, c.green * k, c.blue * k)

@Composable
fun KittFullDash(
    driveDisplay: DriveDisplayState,
    telemetry: VehicleTelemetry,
    settings: CockpitSettings,
    voiceState: VoiceState,
    compassState: CompassState,
    obdConnected: Boolean,
    gpsAvailable: Boolean,
    navActive: Boolean,
    onToggleSpeedUnit: () -> Unit,
    onCycleTurquoiseMode: () -> Unit,
    onVoiceTap: () -> Unit,
    onAutoCruiseTap: () -> Unit,
    onNormalCruiseTap: () -> Unit,
    onPursuitTap: () -> Unit,
    modifier: Modifier = Modifier
) {
    val unit = settings.speedUnit
    val slots = if (settings.telemetrySlots.size == 6) settings.telemetrySlots else ObdTelemetrySlot.DEFAULT_SIX
    val readings = slots.map { evaluateSlotReading(it, telemetry, settings) }
    val rpm = driveDisplay.rpm
    val maxRpm = settings.maxRpm.coerceAtLeast(3000)

    var odoMode by rememberSaveable { mutableIntStateOf(0) } // 0 MI, 1 TRIP, 2 RANGE
    val speedFrac = speedFraction(driveDisplay.speedDisplayValue, unit)
    val speedText = driveDisplay.speedDisplayValue?.coerceIn(0, 999)?.toString() ?: "---"
    val rpmText = rpm?.coerceIn(0, 9999)?.toString() ?: "----"

    val voiceActive = voiceState.isSpeaking || voiceState.isListening
    val phase by rememberInfiniteTransition(label = "voice").animateFloat(
        initialValue = 0f, targetValue = 6.2832f,
        animationSpec = infiniteRepeatable(tween(900, easing = LinearEasing), RepeatMode.Restart),
        label = "voicePhase"
    )
    val amp = if (voiceActive) voiceState.amplitude.coerceIn(0.25f, 1f) else 0f

    val odoText: String
    val odoLabel: String
    when (odoMode) {
        1 -> {
            odoText = (driveDisplay.tripDurationSec / 60L).coerceIn(0L, 9999L).toString().padStart(4, '0')
            odoLabel = "MINUTES"
        }
        2 -> {
            val r = driveDisplay.estimatedRangeMiles
            odoText = if (r == null) "----" else (if (unit == SpeedUnit.MPH) r else r * 1.60934).roundToInt().coerceIn(0, 9999).toString().padStart(4, '0')
            odoLabel = if (unit == SpeedUnit.MPH) "RANGE MI" else "RANGE KM"
        }
        else -> {
            val d = if (unit == SpeedUnit.MPH) driveDisplay.tripDistanceMiles else driveDisplay.tripDistanceMiles * 1.60934
            odoText = d.roundToInt().coerceIn(0, 9999).toString().padStart(4, '0')
            odoLabel = if (unit == SpeedUnit.MPH) "MILES" else "KM"
        }
    }

    val signalStripes = (if (obdConnected) 12 else 0) + (if (gpsAvailable) 12 else 0)
    val tuningStripes = ((telemetry.throttlePct ?: 0.0) / 100.0 * 24.0).roundToInt().coerceIn(0, 24)

    BoxWithConstraints(modifier.background(Color.Black)) {
        val s = DashScale(maxWidth.value / DW, maxHeight.value / DH)
        val density = LocalDensity.current
        fun fs(px: Float) = with(density) { (px * s.m).dp.toSp() }

        // ---- 1) All static + live LED graphics, drawn in design units ----
        Canvas(Modifier.fillMaxSize()) {
            scale(size.width / DW, size.height / DH, Offset.Zero) {
                drawSpeedBar(speedFrac)
                drawTab(8f, 78f, 38f, 18f, obdConnected)
                drawYellowSegs(odoMode)
                panel(17f, 143f, 143f, 60f)
                panel(293f, 86f, 210f, 114f)
                drawRect(Color(0xFFE41B1B), Offset(503f, 170f), Size(77f, 40f))
                drawTab(18f, 240f, 38f, 17f, signalStripes > 0)
                drawStripedBar(18f, 267f, 167f, 38f, signalStripes)
                drawTab(18f, 315f, 38f, 17f, navActive || tuningStripes > 0)
                drawStripedBar(18f, 343f, 167f, 38f, tuningStripes)
                drawRadioColumns(voiceActive, amp, phase)
                panel(237f, 335f, 334f, 47f)

                drawTab(635f, 15f, 36f, 20f, navActive)
                drawArch(rpm, maxRpm)
                panel(872f, 78f, 203f, 119f)
                drawRect(Color(0xFFE41B1B), Offset(1068f, 168f), Size(72f, 40f))
                for (i in 0 until 6) {
                    val col = i % 2
                    val row = i / 2
                    val x = if (col == 0) 625f else 909f
                    val tabY = intArrayOf(218, 289, 361)[row].toFloat()
                    val barY = intArrayOf(248, 318, 390)[row].toFloat()
                    drawTab(x, tabY, 37f, 20f, readings[i].isAvailable)
                    drawObdBar(x, barY, 248f, 23f, readings[i])
                }
            }
        }

        // ---- 2) Labels ----
        val white = Color(0xFFF2F2F2)
        // Speed scale
        val labels = speedScaleLabels(unit)
        val barX = 46f
        val barW = 533f
        label(s, labels[0], barX - 2f, 60f, 40f, 14f, fs(11f), white)
        label(s, labels[1], barX + barW * 0.51f - 12f, 60f, 40f, 14f, fs(11f), white)
        label(s, labels[2], barX + barW * 0.77f - 12f, 60f, 40f, 14f, fs(11f), white)
        label(s, labels[3], barX + barW - 36f, 60f, 40f, 14f, fs(11f), white, TextAlign.End)
        label(s, "MI", 46f, 86f, 36f, 16f, fs(12f), white, TextAlign.Center)
        label(s, "TRIP", 84f, 86f, 36f, 16f, fs(12f), white, TextAlign.Center)
        label(s, "RANGE", 122f, 86f, 38f, 16f, fs(12f), white, TextAlign.Center)
        label(s, odoLabel, 165f, 190f, 100f, 16f, fs(12f), white)
        label(s, "SIGNAL", 100f, 240f, 85f, 17f, fs(12f), white, TextAlign.End)
        label(s, "TUNING", 100f, 315f, 85f, 17f, fs(12f), white, TextAlign.End)
        val bands = listOf("LO", "HI", "VHF", "UHF", "AM", "FM", "CB")
        bands.forEachIndexed { i, b -> label(s, b, 247f + i * 46.8f - 4f, 283f, 44f, 16f, fs(11f), white, TextAlign.Center) }
        label(s, "SEARCH", 247f, 301f, 60f, 14f, fs(10.5f), white)

        // Speed source (OBD-II / GPS) tag
        Text(
            text = driveDisplay.speedSource.label,
            color = when (driveDisplay.speedSource) {
                SpeedSource.OBD_II -> LedGreen
                SpeedSource.GPS -> LedYellow
                SpeedSource.NONE -> Color(0xFF8C96A5)
            },
            fontSize = fs(11f), fontWeight = FontWeight.Bold, maxLines = 1,
            modifier = Modifier.at(s, 172f, 92f, 112f, 18f).testTag("speed_source_indicator")
        )

        // Arch scale labels
        arrayOf(0 to "0", 2000 to "2000", 4000 to "4000", maxRpm to maxRpm.toString()).forEach { (v, t) ->
            val (p, n) = archAt((v.toFloat() / maxRpm).coerceIn(0f, 1f))
            val cx = p.x - n.x * 26f
            val cy = p.y - n.y * 26f
            label(s, t, cx - 24f, cy - 8f, 48f, 16f, fs(10f), white, TextAlign.Center)
        }

        // Gauge labels + values
        for (i in 0 until 6) {
            val col = i % 2
            val row = i / 2
            val x = if (col == 0) 625f else 909f
            val ly = intArrayOf(218, 289, 361)[row].toFloat()
            val r = readings[i]
            val ink = if (r.isAvailable) white else Color(0xFF8C96A5)
            label(s, r.label, x + 120f, ly - 2f, 128f, 24f, fs(12f), ink, TextAlign.End)
            label(s, r.formattedValue, x + 42f, ly - 2f, 80f, 24f, fs(13f), ink)
        }

        // ---- 3) Digit displays (seven-segment) ----
        Box(Modifier.at(s, 305f, 98f, 190f, 88f).testTag("speed_seven_segment_digits")) {
            SevenSegmentDisplay(text = speedText, digitCount = 3, activeColor = LedRed,
                inactiveColor = DigitGhost, kittStyle = true, modifier = Modifier.fillMaxSize())
        }
        Box(Modifier.at(s, 27f, 153f, 123f, 40f)) {
            SevenSegmentDisplay(text = odoText, digitCount = 4, activeColor = Color(0xFFE02020),
                inactiveColor = Color(0xFF3A0808), kittStyle = true, modifier = Modifier.fillMaxSize())
        }
        Box(Modifier.at(s, 884f, 90f, 180f, 94f).testTag("rpm_seven_segment_digits")) {
            SevenSegmentDisplay(text = rpmText, digitCount = 4, activeColor = LedRed,
                inactiveColor = DigitGhost, kittStyle = true, modifier = Modifier.fillMaxSize())
        }

        // ---- 4) Interactive keys (also carry the test tags / accessibility) ----
        Box(
            Modifier.at(s, 503f, 170f, 77f, 40f)
                .semantics { contentDescription = "Switch speed units between MPH and KM/H" }
                .clickable(onClick = onToggleSpeedUnit).testTag("speed_unit_selector"),
            contentAlignment = Alignment.Center
        ) {
            Text(unit.label, color = Color.White, fontSize = fs(21f), fontWeight = FontWeight.Bold,
                fontStyle = FontStyle.Italic, maxLines = 1)
        }
        Box(Modifier.at(s, 1068f, 168f, 72f, 40f).testTag("rpm_unit_label"), contentAlignment = Alignment.Center) {
            Text("RPM", color = Color.White, fontSize = fs(21f), fontWeight = FontWeight.Bold,
                fontStyle = FontStyle.Italic, maxLines = 1)
        }
        // MI / TRIP / RANGE selector keys
        for (i in 0 until 3) {
            Box(
                Modifier.at(s, 46f + i * 38f, 106f, 36f, 18f)
                    .clickable { odoMode = i }
                    .testTag("odo_mode_$i")
            )
        }

        // Nav shortcut keys: AUTO CRUISE -> navigation, NORMAL -> drive, PURSUIT -> OBD link
        val keyBg = Color(0xFFFFE838)
        arrayOf(
            Triple("AUTO", "kitt_btn_auto_cruise", onAutoCruiseTap),
            Triple("NORM", "kitt_btn_normal_cruise", onNormalCruiseTap),
            Triple("PURSUIT", "kitt_btn_pursuit", onPursuitTap)
        ).forEachIndexed { i, (t, tag, cb) ->
            Box(
                Modifier.at(s, 17f + i * 71f, 340f, 66f, 34f)
                    .background(keyBg)
                    .clickable(onClick = cb)
                    .testTag(tag),
                contentAlignment = Alignment.Center
            ) {
                Text(t, color = Color.Black, fontSize = fs(11f), fontWeight = FontWeight.ExtraBold, maxLines = 1)
            }
        }

        // 10-digit display (trip / range / duration / compass), tap to cycle
        val turquoiseMode: TurquoiseDisplayMode = settings.turquoiseDisplayMode
        val readout = formatTurquoiseReadout(turquoiseMode, driveDisplay, compassState, unit)
        Box(Modifier.at(s, 237f, 335f, 334f, 47f).testTag("drive_turquoise_bay")) {
            TurquoiseSegmentedDisplay(
                text = readout, cellCount = 10, framed = false,
                onColorOverride = LedRed, dimColorOverride = Color(0xFF3A0808),
                modifier = Modifier.fillMaxSize()
                    .clickable(onClick = onCycleTurquoiseMode)
                    .semantics { contentDescription = "Trip display: $readout. Tap to cycle mode." }
                    .testTag("drive_turquoise_display")
            )
        }

        // Voice modulator (tap to talk)
        Box(Modifier.at(s, 247f, 238f, 324f, 40f).testTag("drive_center_column")) {
            Box(Modifier.fillMaxSize().clickable(onClick = onVoiceTap).testTag("kitt_voice_modulator"))
        }

        // ---- 5) Region markers (layout structure, used by tests and accessibility) ----
        Box(Modifier.at(s, 46f, 38f, 533f, 20f).testTag("speed_circular_led_bar"))
        Box(Modifier.at(s, 0f, 30f, 582f, 185f).testTag("drive_speedometer_cluster"))
        Box(Modifier.at(s, 0f, 0f, 582f, 431f).testTag("drive_retro_left_panel"))
        Box(Modifier.at(s, 625f, 8f, 565f, 205f).testTag("drive_tachometer_cluster"))
        Box(Modifier.at(s, 625f, 8f, 565f, 205f).testTag("tachometer_wide_shallow_arch"))
        Box(Modifier.at(s, 620f, 0f, 584f, 431f).testTag("drive_retro_right_panel"))
        Box(Modifier.at(s, 620f, 215f, 548f, 205f).testTag("drive_six_obd_instruments"))
        for (i in 0 until 6) {
            val col = i % 2
            val row = i / 2
            val x = if (col == 0) 625f else 909f
            val y = intArrayOf(218, 289, 361)[row].toFloat()
            Box(
                Modifier.at(s, x, y, 248f, 55f)
                    .semantics { contentDescription = "${readings[i].label} ${readings[i].formattedValue}" }
                    .testTag("obd_slot_${i}_${slots[i].name.lowercase(Locale.US)}")
            )
        }
    }
}

@Composable
private fun label(
    s: DashScale, text: String, x: Float, y: Float, w: Float, h: Float,
    size: androidx.compose.ui.unit.TextUnit, color: Color, align: TextAlign = TextAlign.Start
) {
    Box(
        Modifier.at(s, x, y, w, h),
        contentAlignment = when (align) {
            TextAlign.End -> Alignment.CenterEnd
            TextAlign.Center -> Alignment.Center
            else -> Alignment.CenterStart
        }
    ) {
        Text(
            text = text, color = color, fontSize = size, fontWeight = FontWeight.Bold,
            maxLines = 1, softWrap = false, overflow = TextOverflow.Visible
        )
    }
}

// ---------------- speed mapping ----------------

/** Piecewise scale matching the printed 0 / 100 / 200 / 300 marks of the reference bar. */
internal fun speedFraction(speed: Int?, unit: SpeedUnit): Float {
    if (speed == null) return 0f
    val normalised = if (unit == SpeedUnit.MPH) speed * (300f / 180f) else speed.toFloat()
    val v = normalised.coerceIn(0f, 300f)
    return when {
        v <= 100f -> v / 100f * 0.51f
        v <= 200f -> 0.51f + (v - 100f) / 100f * 0.26f
        else -> 0.77f + (v - 200f) / 100f * 0.23f
    }
}

private fun speedScaleLabels(unit: SpeedUnit): List<String> =
    if (unit == SpeedUnit.MPH) listOf("0", "60", "120", "180") else listOf("0", "100", "200", "300")

// ---------------- drawing (design units) ----------------

private fun DrawScope.led(x: Float, y: Float, w: Float, h: Float, color: Color, lit: Boolean) {
    if (lit) {
        drawRect(color.copy(alpha = 0.28f), Offset(x - 2f, y - 2f), Size(w + 4f, h + 4f))
        drawRect(
            Brush.verticalGradient(listOf(color, Color(color.red * 0.78f, color.green * 0.78f, color.blue * 0.78f)), startY = y, endY = y + h),
            Offset(x, y), Size(w, h)
        )
        drawRect(Color.White.copy(alpha = 0.16f), Offset(x, y), Size(w, h * 0.3f))
    } else {
        drawRect(dim(color), Offset(x, y), Size(w, h))
    }
}

private fun DrawScope.panel(x: Float, y: Float, w: Float, h: Float) {
    drawRect(PanelFill, Offset(x, y), Size(w, h))
    drawRect(PanelEdge, Offset(x, y), Size(w, h), style = Stroke(2f))
}

private fun DrawScope.drawTab(x: Float, y: Float, w: Float, h: Float, lit: Boolean) {
    led(x, y, w, h, LedYellow, lit)
}

private fun DrawScope.drawSpeedBar(frac: Float) {
    val n = 14
    val x0 = 46f
    val total = 533f
    val w = total / n
    val lit = Math.ceil((frac * n).toDouble()).toInt()
    for (i in 0 until n) {
        val c = when {
            i < 6 -> LedGreen
            i == 6 -> LedYellow
            else -> LedRed
        }
        led(x0 + i * w + 1f, 38f, w - 2f, 20f, c, i < lit)
    }
}

private fun DrawScope.drawYellowSegs(mode: Int) {
    for (i in 0 until 3) led(46f + i * 38f, 106f, 36f, 18f, LedYellow, i == mode)
}

private fun DrawScope.drawStripedBar(x: Float, y: Float, w: Float, h: Float, litStripes: Int) {
    val frame = Color(0xFF8A8A8A)
    drawRect(frame, Offset(x, y), Size(w, h))
    drawRect(Color(0xFFB4B4B4), Offset(x, y), Size(w, 9f))
    drawRect(Color(0xFF6C6C6C), Offset(x, y + h - 9f), Size(w, 9f))
    val n = 24
    val iw = (w - 8f) / n
    for (i in 0 until n) {
        val c = if (i < litStripes) LedPink else Color(0xFF7A4A52)
        drawRect(c, Offset(x + 4f + i * iw + 1f, y + 10f), Size(iw - 2f, h - 20f))
    }
}

private fun DrawScope.drawRadioColumns(active: Boolean, amp: Float, phase: Float) {
    for (i in 0 until 7) {
        val x = 247f + i * 46.8f
        val topLit: Boolean
        val botLit: Boolean
        if (active) {
            val a = amp + 0.45f * sin(phase * (1.2f + i * 0.37f) + i)
            topLit = a > 0.72f
            botLit = a > 0.25f
        } else {
            topLit = true
            botLit = true
        }
        led(x, 238f, 36f, 20f, LedRed, topLit)
        led(x, 258f, 36f, 19f, LedGreen, botLit)
    }
}

private fun DrawScope.drawObdBar(x: Float, y: Float, w: Float, h: Float, r: SlotTelemetryReading) {
    val n = 7
    val gap = 4f
    val sw = (w - gap * (n - 1)) / n
    val lit = if (!r.isAvailable) 0 else ((r.normalizedFraction ?: 0f) * n).roundToInt().coerceIn(0, n)
    for (i in 0 until n) {
        val zone = r.zoneForSegment(i, n)
        val c = when (zone) {
            TelemetryZone.NORMAL -> LedGreen
            TelemetryZone.AMBER -> LedYellow
            TelemetryZone.RED -> LedRed
        }
        // Unavailable sensors show the reference's all-red idle bar, dimmed.
        val color = if (!r.isAvailable) LedRed else c
        led(x + i * (sw + gap), y, sw, h, color, i < lit)
    }
}

// ---------------- RPM arch geometry ----------------

private val archControl = listOf(
    Offset(618f, 178f), Offset(632f, 158f), Offset(660f, 128f), Offset(700f, 100f), Offset(750f, 76f),
    Offset(820f, 52f), Offset(893f, 38f), Offset(960f, 30f), Offset(1030f, 34f), Offset(1100f, 48f),
    Offset(1150f, 66f), Offset(1178f, 80f), Offset(1190f, 86f)
)

private val archDense: List<Offset> by lazy {
    val out = ArrayList<Offset>()
    for (i in 1 until archControl.size - 2) {
        val p0 = archControl[i - 1]; val p1 = archControl[i]; val p2 = archControl[i + 1]; val p3 = archControl[i + 2]
        for (k in 0 until 24) {
            val t = k / 24f
            val t2 = t * t; val t3 = t2 * t
            fun c(a: Float, b: Float, cc: Float, d: Float) =
                0.5f * ((2 * b) + (-a + cc) * t + (2 * a - 5 * b + 4 * cc - d) * t2 + (-a + 3 * b - 3 * cc + d) * t3)
            out.add(Offset(c(p0.x, p1.x, p2.x, p3.x), c(p0.y, p1.y, p2.y, p3.y)))
        }
    }
    out.add(archControl[archControl.size - 2])
    out
}

private val archCum: FloatArray by lazy {
    val a = FloatArray(archDense.size)
    for (i in 1 until archDense.size) a[i] = a[i - 1] + hypot(archDense[i].x - archDense[i - 1].x, archDense[i].y - archDense[i - 1].y)
    a
}

/** Point and unit normal (pointing up/outside of the arch) at [frac] (0..1) of the arch length. */
private fun archAt(frac: Float): Pair<Offset, Offset> {
    val target = frac.coerceIn(0f, 1f) * archCum.last()
    var i = 1
    while (i < archCum.size - 1 && archCum[i] < target) i++
    val seg = (archCum[i] - archCum[i - 1]).coerceAtLeast(1e-3f)
    val t = ((target - archCum[i - 1]) / seg).coerceIn(0f, 1f)
    val a = archDense[i - 1]; val b = archDense[i]
    val p = Offset(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t)
    val dx = b.x - a.x; val dy = b.y - a.y
    val len = hypot(dx, dy).coerceAtLeast(1e-3f)
    // Tangent (dx,dy)/len moves left->right; the outward normal is up (negative y).
    return p to Offset(dy / len, -dx / len)
}

private fun DrawScope.drawArch(rpm: Int?, maxRpm: Int) {
    val n = 40
    val frac = if (rpm == null) 0f else (rpm.toFloat() / maxRpm).coerceIn(0f, 1f)
    val lit = Math.ceil((frac * n).toDouble()).toInt()
    val total = archCum.last()
    for (i in 0 until n) {
        val f = (i + 0.5f) / n
        val (p, _) = archAt(f)
        val (p2, _) = archAt((f + 0.01f).coerceAtMost(1f))
        val (p1, _) = archAt((f - 0.01f).coerceAtLeast(0f))
        val ang = Math.toDegrees(atan2((p2.y - p1.y).toDouble(), (p2.x - p1.x).toDouble())).toFloat()
        val color = when {
            f < 0.44f -> LedGreen
            f < 0.72f -> LedYellow
            else -> LedRed
        }
        val len = total / n * 0.70f
        val thick = 17f + 7f * f
        rotate(ang, pivot = p) {
            val tl = Offset(p.x - len / 2f, p.y - thick / 2f)
            if (i < lit) {
                drawRoundRect(color.copy(alpha = 0.28f), Offset(tl.x - 2f, tl.y - 2f), Size(len + 4f, thick + 4f), CornerRadius(3f))
                drawRoundRect(
                    Brush.verticalGradient(listOf(color, Color(color.red * 0.78f, color.green * 0.78f, color.blue * 0.78f)), startY = tl.y, endY = tl.y + thick),
                    tl, Size(len, thick), CornerRadius(2f)
                )
            } else {
                drawRoundRect(dim(color), tl, Size(len, thick), CornerRadius(2f))
            }
        }
    }
}
