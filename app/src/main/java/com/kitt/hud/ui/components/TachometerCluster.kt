package com.kitt.hud.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kitt.hud.data.model.GaugeMode
import com.kitt.hud.ui.theme.LocalKittColors
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

const val TACHOMETER_LED_SEGMENT_COUNT = 48

/**
 * Right DRIVE instrument: K.I.T.T. Rev Counter.
 * Renders EXACTLY 48 rectangular LED segments in an exact 180-degree semicircular half-moon
 * arch (180° left to 360° right, completely open bottom) above 4 native Canvas seven-segment
 * RPM digits. RPM originates exclusively from valid OBD-II engine data (displays ---- otherwise).
 */
@Composable
fun TachometerCluster(
    rpm: Int?,
    maxRpm: Int,
    redlineRpm: Int,
    gaugeMode: GaugeMode,
    modifier: Modifier = Modifier
) {
    val colors = LocalKittColors.current
    val safeMaxRpm = maxRpm.coerceIn(4000, 10000)
    val safeRedline = redlineRpm.coerceIn(3000, safeMaxRpm)

    Column(
        modifier = modifier
            .background(colors.panelSurface, RoundedCornerShape(12.dp))
            .border(1.dp, colors.panelBorder, RoundedCornerShape(12.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp)
            .testTag("drive_tachometer_cluster"),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        // Header row
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "TACHOMETER",
                style = MaterialTheme.typography.labelLarge,
                color = colors.labelAmber
            )
            Box(
                modifier = Modifier
                    .background(
                        if (rpm != null) colors.ledGreenDim else colors.panelElevated,
                        RoundedCornerShape(4.dp)
                    )
                    .border(
                        1.dp,
                        if (rpm != null) colors.ledGreen.copy(alpha = 0.65f) else colors.panelBorder,
                        RoundedCornerShape(4.dp)
                    )
                    .padding(horizontal = 6.dp, vertical = 2.dp)
            ) {
                Text(
                    text = if (rpm != null) "OBD-II RPM" else "NO OBD RPM",
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                    color = if (rpm != null) colors.ledGreen else colors.textMuted
                )
            }
        }

        // Exact 180-degree half-moon arch (48 LEDs or half-moon analogue needle)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1.15f)
                .testTag("tachometer_half_moon_arch")
        ) {
            HalfMoonTachometerArchCanvas(
                rpm = rpm,
                maxRpm = safeMaxRpm,
                redlineRpm = safeRedline,
                isAnalogue = gaugeMode == GaugeMode.ANALOGUE,
                modifier = Modifier.fillMaxSize()
            )
        }

        // Four large authentic native Canvas seven-segment RPM digits beneath open half-moon
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .weight(0.75f)
                .padding(top = 2.dp),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.Center
        ) {
            val rpmText = rpm?.coerceIn(0, 9999)?.toString() ?: "----"
            SevenSegmentDisplay(
                text = rpmText,
                digitCount = 4,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(0.92f)
                    .testTag("rpm_seven_segment_digits")
            )
            Text(
                text = "RPM",
                style = MaterialTheme.typography.titleMedium.copy(
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold
                ),
                color = colors.labelAmber,
                modifier = Modifier.padding(start = 6.dp, bottom = 4.dp)
            )
        }
    }
}

@Composable
private fun HalfMoonTachometerArchCanvas(
    rpm: Int?,
    maxRpm: Int,
    redlineRpm: Int,
    isAnalogue: Boolean,
    modifier: Modifier = Modifier
) {
    val colors = LocalKittColors.current
    val rpmFraction = if (rpm != null) (rpm.toFloat() / maxRpm.toFloat()).coerceIn(0f, 1f) else 0f
    val redlineFraction = (redlineRpm.toFloat() / maxRpm.toFloat()).coerceIn(0.65f, 0.98f)
    val amberFraction = (redlineFraction - 0.16f).coerceIn(0.50f, redlineFraction - 0.04f)
    val litCount = if (rpm != null) (rpmFraction * TACHOMETER_LED_SEGMENT_COUNT).roundToInt().coerceIn(0, TACHOMETER_LED_SEGMENT_COUNT) else 0

    Canvas(modifier = modifier) {
        if (size.width <= 0f || size.height <= 0f) return@Canvas

        // True semicircular half-moon geometry: radius constrained by half-width and available height
        val marginX = 12.dp.toPx()
        val marginTop = 8.dp.toPx()
        val marginBottom = 6.dp.toPx()
        val maxRadiusByWidth = (size.width * 0.5f) - marginX
        val maxRadiusByHeight = size.height - marginTop - marginBottom
        val outerRadius = minOf(maxRadiusByWidth, maxRadiusByHeight).coerceAtLeast(24f)

        val centerX = size.width * 0.5f
        val baseY = size.height - marginBottom
        val center = Offset(centerX, baseY)

        val ledLength = (outerRadius * 0.21f).coerceIn(10f, 26f)
        val ledThickness = ((PI.toFloat() * outerRadius / TACHOMETER_LED_SEGMENT_COUNT) * 0.58f).coerceIn(2.2f, 6.5f)
        val midRadius = outerRadius - ledLength * 0.5f

        // Draw EXACTLY 48 rectangular LED segments from 180° (left) to 360° (right)
        for (i in 0 until TACHOMETER_LED_SEGMENT_COUNT) {
            val segFrac = i.toFloat() / (TACHOMETER_LED_SEGMENT_COUNT - 1).toFloat()
            val angleDeg = 180f + 180f * segFrac
            val isLit = if (isAnalogue) {
                // In analogue mode keep subtle scale markers lit up to current rpm
                rpm != null && i < litCount
            } else {
                i < litCount
            }

            val segColor = when {
                segFrac >= redlineFraction -> if (isLit) colors.ledRed else colors.ledRedDim
                segFrac >= amberFraction -> if (isLit) colors.ledAmber else colors.ledAmberDim
                else -> if (isLit) colors.ledGreen else colors.ledGreenDim
            }

            val angleRad = angleDeg * (PI / 180.0)
            val segCenterX = center.x + midRadius * cos(angleRad).toFloat()
            val segCenterY = center.y + midRadius * sin(angleRad).toFloat()

            rotate(degrees = angleDeg, pivot = Offset(segCenterX, segCenterY)) {
                drawRoundRect(
                    color = segColor,
                    topLeft = Offset(segCenterX - ledLength * 0.5f, segCenterY - ledThickness * 0.5f),
                    size = Size(ledLength, ledThickness),
                    cornerRadius = CornerRadius(1.5f, 1.5f)
                )
            }
        }

        // Numerical RPM scale inside the semicircular arch (0, 1, 2, ... maxRpm/1000)
        val maxThousands = (maxRpm / 1000).coerceAtLeast(4)
        val labelRadius = outerRadius - ledLength - (outerRadius * 0.16f)
        val labelTextSize = (outerRadius * 0.16f).coerceIn(14f, 24f)

        val normalPaint = android.graphics.Paint().apply {
            isAntiAlias = true
            color = android.graphics.Color.rgb(255, 179, 0) // Automotive Amber
            textSize = labelTextSize
            textAlign = android.graphics.Paint.Align.CENTER
            typeface = android.graphics.Typeface.create(android.graphics.Typeface.MONOSPACE, android.graphics.Typeface.BOLD)
        }
        val redlinePaint = android.graphics.Paint(normalPaint).apply {
            color = android.graphics.Color.rgb(255, 30, 30) // KITT Redline
        }

        for (k in 0..maxThousands) {
            val frac = (k * 1000f) / maxRpm.toFloat()
            if (frac > 1.001f) continue
            val angleDeg = 180f + 180f * frac.coerceIn(0f, 1f)
            val rad = angleDeg * (PI / 180.0)
            val tx = center.x + labelRadius * cos(rad).toFloat()
            // Nudge endpoints (0 and max) slightly above open baseline for crisp readability
            val ty = center.y + labelRadius * sin(rad).toFloat() + (if (k == 0 || k == maxThousands) -2f else labelTextSize * 0.35f)
            val paint = if (k * 1000 >= redlineRpm) redlinePaint else normalPaint
            drawContext.canvas.nativeCanvas.drawText(k.toString(), tx, ty, paint)
        }

        // Subtle x1000 caption centered inside arch
        val subPaint = android.graphics.Paint().apply {
            isAntiAlias = true
            color = android.graphics.Color.rgb(140, 150, 165)
            textSize = (outerRadius * 0.11f).coerceIn(11f, 17f)
            textAlign = android.graphics.Paint.Align.CENTER
            typeface = android.graphics.Typeface.MONOSPACE
        }
        drawContext.canvas.nativeCanvas.drawText("x1000", center.x, center.y - outerRadius * 0.22f, subPaint)

        // Analogue half-moon needle (only in Analogue mode; bottom remains completely open)
        if (isAnalogue) {
            val needleAngleDeg = 180f + 180f * rpmFraction
            val needleRad = needleAngleDeg * (PI / 180.0)
            val tip = Offset(
                center.x + (outerRadius - ledLength * 0.2f) * cos(needleRad).toFloat(),
                center.y + (outerRadius - ledLength * 0.2f) * sin(needleRad).toFloat()
            )
            drawLine(
                color = if (rpm != null) colors.ledRed else colors.ledRedDim,
                start = center,
                end = tip,
                strokeWidth = 4.5f,
                cap = StrokeCap.Round
            )
            drawCircle(color = colors.panelBorderBright, radius = 8f, center = center)
            drawCircle(color = colors.ledRed, radius = 4f, center = center)
        }
    }
}
