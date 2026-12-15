package com.kitt.hud.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kitt.hud.data.model.GaugeMode
import com.kitt.hud.data.model.SpeedSource
import com.kitt.hud.data.model.SpeedUnit
import com.kitt.hud.ui.theme.LocalKittColors
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

@Composable
fun SpeedometerCluster(
    speedValue: Int?,
    unit: SpeedUnit,
    source: SpeedSource,
    gaugeMode: GaugeMode,
    modifier: Modifier = Modifier
) {
    val colors = LocalKittColors.current
    val maxScale = if (unit == SpeedUnit.MPH) 140 else 220

    Box(
        modifier = modifier
            .background(colors.panelSurface, RoundedCornerShape(12.dp))
            .border(1.dp, colors.panelBorder, RoundedCornerShape(12.dp))
            .padding(horizontal = 14.dp, vertical = 10.dp)
            .testTag("drive_speedometer_cluster")
    ) {
        if (gaugeMode == GaugeMode.DIGITAL) {
            DigitalSpeedometerContent(
                speedValue = speedValue,
                maxScale = maxScale,
                unit = unit,
                source = source
            )
        } else {
            AnalogueSpeedometerContent(
                speedValue = speedValue,
                maxScale = maxScale,
                unit = unit,
                source = source
            )
        }
    }
}

@Composable
private fun DigitalSpeedometerContent(
    speedValue: Int?,
    maxScale: Int,
    unit: SpeedUnit,
    source: SpeedSource
) {
    val colors = LocalKittColors.current
    val speedText = speedValue?.coerceIn(0, 999)?.toString() ?: "---"
    val fraction = ((speedValue ?: 0).toFloat() / maxScale.toFloat()).coerceIn(0f, 1f)

    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        // Header row: Amber instrument title + live speed source pill
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "SPEEDOMETER",
                style = MaterialTheme.typography.labelLarge,
                color = colors.labelAmber
            )
            SpeedSourceBadge(source = source)
        }

        // Horizontal segmented LED speed bar (green -> amber -> red)
        Column(modifier = Modifier.fillMaxWidth()) {
            HorizontalSegmentedLedBar(
                fraction = if (speedValue == null) 0f else fraction,
                segmentCount = 28,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(22.dp)
                    .testTag("speed_led_bar")
            )
            Spacer(modifier = Modifier.height(3.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                val ticks = if (unit == SpeedUnit.MPH) listOf("0", "35", "70", "105", "140")
                else listOf("0", "55", "110", "165", "220")
                ticks.forEach { t ->
                    Text(
                        text = t,
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.textMuted
                    )
                }
            }
        }

        // Three large native Canvas seven-segment digits + MPH/KM/H unit indicator
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .padding(top = 6.dp),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.Center
        ) {
            SevenSegmentDisplay(
                text = speedText,
                digitCount = 3,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(0.88f)
                    .testTag("speed_seven_segment_digits")
            )
            Column(
                modifier = Modifier.padding(start = 8.dp, bottom = 4.dp),
                horizontalAlignment = Alignment.End
            ) {
                Text(
                    text = unit.label,
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold
                    ),
                    color = colors.labelAmber,
                    modifier = Modifier.testTag("speed_unit_label")
                )
            }
        }
    }
}

@Composable
private fun AnalogueSpeedometerContent(
    speedValue: Int?,
    maxScale: Int,
    unit: SpeedUnit,
    source: SpeedSource
) {
    val colors = LocalKittColors.current
    val fraction = ((speedValue ?: 0).toFloat() / maxScale.toFloat()).coerceIn(0f, 1f)

    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "SPEED",
                style = MaterialTheme.typography.labelLarge,
                color = colors.labelAmber
            )
            SpeedSourceBadge(source = source)
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            contentAlignment = Alignment.Center
        ) {
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("analogue_speedometer_dial")
            ) {
                val radius = (minOf(size.width, size.height) * 0.45f).coerceAtLeast(24f)
                val center = Offset(size.width * 0.5f, size.height * 0.56f)
                val startDeg = 140f
                val sweepDeg = 260f

                // Outer ring zones (green / amber / red)
                drawArc(
                    color = colors.ledGreenDim,
                    startAngle = startDeg,
                    sweepAngle = sweepDeg * 0.60f,
                    useCenter = false,
                    topLeft = Offset(center.x - radius, center.y - radius),
                    size = Size(radius * 2f, radius * 2f),
                    style = Stroke(width = 8f, cap = StrokeCap.Butt)
                )
                drawArc(
                    color = colors.ledAmberDim,
                    startAngle = startDeg + sweepDeg * 0.60f,
                    sweepAngle = sweepDeg * 0.22f,
                    useCenter = false,
                    topLeft = Offset(center.x - radius, center.y - radius),
                    size = Size(radius * 2f, radius * 2f),
                    style = Stroke(width = 8f, cap = StrokeCap.Butt)
                )
                drawArc(
                    color = colors.ledRedDim,
                    startAngle = startDeg + sweepDeg * 0.82f,
                    sweepAngle = sweepDeg * 0.18f,
                    useCenter = false,
                    topLeft = Offset(center.x - radius, center.y - radius),
                    size = Size(radius * 2f, radius * 2f),
                    style = Stroke(width = 8f, cap = StrokeCap.Butt)
                )

                // Active progress arc
                if (speedValue != null) {
                    val activeSweep = sweepDeg * fraction
                    val activeColor = when {
                        fraction >= 0.82f -> colors.ledRed
                        fraction >= 0.60f -> colors.ledAmber
                        else -> colors.ledGreen
                    }
                    drawArc(
                        color = activeColor,
                        startAngle = startDeg,
                        sweepAngle = activeSweep,
                        useCenter = false,
                        topLeft = Offset(center.x - radius, center.y - radius),
                        size = Size(radius * 2f, radius * 2f),
                        style = Stroke(width = 8f, cap = StrokeCap.Round)
                    )
                }

                // Major ticks + labels
                val majorCount = 7
                val textPaint = android.graphics.Paint().apply {
                    isAntiAlias = true
                    color = android.graphics.Color.rgb(255, 179, 0)
                    textSize = (radius * 0.19f).coerceIn(16f, 28f)
                    textAlign = android.graphics.Paint.Align.CENTER
                    typeface = android.graphics.Typeface.MONOSPACE
                }
                for (i in 0..majorCount) {
                    val f = i.toFloat() / majorCount.toFloat()
                    val deg = startDeg + sweepDeg * f
                    val rad = deg * (PI / 180.0)
                    val outer = Offset(
                        center.x + (radius * 0.94f) * cos(rad).toFloat(),
                        center.y + (radius * 0.94f) * sin(rad).toFloat()
                    )
                    val inner = Offset(
                        center.x + (radius * 0.78f) * cos(rad).toFloat(),
                        center.y + (radius * 0.78f) * sin(rad).toFloat()
                    )
                    drawLine(
                        color = if (f >= 0.82f) colors.ledRed else colors.textPrimary,
                        start = inner,
                        end = outer,
                        strokeWidth = 3f
                    )
                    val labelVal = ((maxScale * i) / majorCount).toString()
                    val tx = center.x + (radius * 0.60f) * cos(rad).toFloat()
                    val ty = center.y + (radius * 0.60f) * sin(rad).toFloat() + textPaint.textSize * 0.35f
                    drawContext.canvas.nativeCanvas.drawText(labelVal, tx, ty, textPaint)
                }

                // Illuminated red needle
                val needleDeg = startDeg + sweepDeg * fraction
                val needleRad = needleDeg * (PI / 180.0)
                val tip = Offset(
                    center.x + (radius * 0.84f) * cos(needleRad).toFloat(),
                    center.y + (radius * 0.84f) * sin(needleRad).toFloat()
                )
                drawLine(
                    color = if (speedValue != null) colors.ledRed else colors.ledRedDim,
                    start = center,
                    end = tip,
                    strokeWidth = 5f,
                    cap = StrokeCap.Round
                )
                drawCircle(color = colors.panelBorderBright, radius = 10f, center = center)
                drawCircle(color = colors.ledRed, radius = 5f, center = center)
            }

            // Compact confirmation readout at bottom of dial
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 2.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                SevenSegmentDisplay(
                    text = speedValue?.toString() ?: "---",
                    digitCount = 3,
                    modifier = Modifier
                        .height(26.dp)
                        .fillMaxWidth(0.36f)
                )
                Text(
                    text = unit.label,
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.labelAmber
                )
            }
        }
    }
}

@Composable
fun HorizontalSegmentedLedBar(
    fraction: Float,
    segmentCount: Int,
    modifier: Modifier = Modifier,
    greenThreshold: Float = 0.60f,
    amberThreshold: Float = 0.82f
) {
    val colors = LocalKittColors.current
    Canvas(modifier = modifier) {
        if (segmentCount <= 0 || size.width <= 0f) return@Canvas
        val gap = 3.dp.toPx()
        val segWidth = ((size.width - gap * (segmentCount - 1)) / segmentCount).coerceAtLeast(2f)
        val litCount = (fraction.coerceIn(0f, 1f) * segmentCount).toInt()

        for (i in 0 until segmentCount) {
            val segPos = (i + 1).toFloat() / segmentCount.toFloat()
            val isLit = i < litCount
            val segColor = when {
                segPos > amberThreshold -> if (isLit) colors.ledRed else colors.ledRedDim
                segPos > greenThreshold -> if (isLit) colors.ledAmber else colors.ledAmberDim
                else -> if (isLit) colors.ledGreen else colors.ledGreenDim
            }
            drawRoundRect(
                color = segColor,
                topLeft = Offset(i * (segWidth + gap), 0f),
                size = Size(segWidth, size.height),
                cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx())
            )
        }
    }
}

@Composable
private fun SpeedSourceBadge(source: SpeedSource) {
    val colors = LocalKittColors.current
    val (accent, bg) = when (source) {
        SpeedSource.OBD_II -> colors.ledGreen to colors.ledGreenDim
        SpeedSource.GPS -> colors.ledAmber to colors.ledAmberDim
        SpeedSource.NONE -> colors.textMuted to colors.panelElevated
    }
    Box(
        modifier = Modifier
            .background(bg, RoundedCornerShape(4.dp))
            .border(1.dp, accent.copy(alpha = 0.65f), RoundedCornerShape(4.dp))
            .padding(horizontal = 6.dp, vertical = 2.dp)
            .testTag("speed_source_indicator")
    ) {
        Text(
            text = source.label,
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
            color = accent
        )
    }
}
