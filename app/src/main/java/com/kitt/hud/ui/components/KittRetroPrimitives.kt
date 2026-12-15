package com.kitt.hud.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kitt.hud.ui.theme.LocalKittColors
import kotlin.math.roundToInt

/**
 * Draws the authentic retro K.I.T.T. thin white horizontal top/bottom boundaries and
 * vertical panel grid lines on a pure black background (matching KITT HUD.png).
 */
@Composable
fun RetroPanelGridBackdrop(
    verticalColumns: Int,
    drawRightDivider: Boolean = false,
    drawLeftDivider: Boolean = false,
    modifier: Modifier = Modifier
) {
    val colors = LocalKittColors.current
    Canvas(modifier = modifier) {
        val lineColor = colors.gridLineWhite
        val stroke = 1.4.dp.toPx()

        // Top & bottom thin white frame rails
        drawLine(lineColor, Offset(0f, stroke * 0.5f), Offset(size.width, stroke * 0.5f), strokeWidth = stroke)
        drawLine(lineColor, Offset(0f, size.height - stroke * 0.5f), Offset(size.width, size.height - stroke * 0.5f), strokeWidth = stroke)

        if (drawLeftDivider) {
            drawLine(lineColor, Offset(stroke * 0.5f, 0f), Offset(stroke * 0.5f, size.height), strokeWidth = stroke)
        }
        if (drawRightDivider) {
            drawLine(lineColor, Offset(size.width - stroke * 0.5f, 0f), Offset(size.width - stroke * 0.5f, size.height), strokeWidth = stroke)
        }

        // Evenly spaced vertical thin white grid lines across the panel
        if (verticalColumns > 1) {
            val step = size.width / verticalColumns.toFloat()
            for (c in 1 until verticalColumns) {
                val x = c * step
                drawLine(
                    color = lineColor.copy(alpha = 0.85f),
                    start = Offset(x, 0f),
                    end = Offset(x, size.height),
                    strokeWidth = stroke * 0.85f
                )
            }
        }
    }
}

/**
 * Three iconic small yellow circular status indicator lights (used above the speed LED bar
 * and beside each of the six compact OBD-II instruments).
 */
@Composable
fun YellowIndicatorTrio(
    lit1: Boolean,
    lit2: Boolean,
    lit3: Boolean,
    modifier: Modifier = Modifier
) {
    val colors = LocalKittColors.current
    Canvas(modifier = modifier) {
        val radius = (minOf(size.height * 0.44f, size.width / 7.5f)).coerceAtLeast(2.2f)
        val gap = radius * 2.55f
        val startX = radius + 1f
        val cy = size.height * 0.5f
        val states = booleanArrayOf(lit1, lit2, lit3)

        for (i in 0 until 3) {
            val cx = startX + i * gap
            val on = states[i]
            drawCircle(
                color = if (on) colors.yellowDotOn else colors.yellowDotOff,
                radius = radius,
                center = Offset(cx, cy)
            )
            if (on) {
                drawCircle(
                    color = Color.White.copy(alpha = 0.72f),
                    radius = radius * 0.34f,
                    center = Offset(cx - radius * 0.25f, cy - radius * 0.25f)
                )
            }
        }
    }
}

/**
 * Draws a single glossy circular red LED dome (shared by both the horizontal speed bar
 * and the wide shallow curved tachometer arch).
 */
internal fun DrawScope.drawCircularRedLed(
    center: Offset,
    radius: Float,
    isLit: Boolean,
    litColor: Color,
    dimColor: Color
) {
    if (isLit) {
        // Soft radial glow halo
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(litColor.copy(alpha = 0.55f), Color.Transparent),
                center = center,
                radius = radius * 1.55f
            ),
            radius = radius * 1.55f,
            center = center
        )
        // Glossy lit circular LED dome
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(Color(0xFFFF7A7A), litColor, Color(0xFF9E0606)),
                center = Offset(center.x - radius * 0.22f, center.y - radius * 0.22f),
                radius = radius * 1.1f
            ),
            radius = radius,
            center = center
        )
    } else {
        // Dimly illuminated inactive dark ruby LED dome
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(Color(0xFF4A0D0D), dimColor, Color(0xFF140303)),
                center = Offset(center.x - radius * 0.2f, center.y - radius * 0.2f),
                radius = radius * 1.1f
            ),
            radius = radius,
            center = center
        )
    }
}

/**
 * Horizontal row of individual circular red LEDs for the speedometer bar.
 */
@Composable
fun CircularRedLedSpeedBar(
    fraction: Float?,
    ledCount: Int = 22,
    modifier: Modifier = Modifier
) {
    val colors = LocalKittColors.current
    Canvas(modifier = modifier) {
        if (ledCount <= 0 || size.width <= 0f || size.height <= 0f) return@Canvas
        val slotW = size.width / ledCount.toFloat()
        val radius = (minOf(slotW * 0.43f, size.height * 0.46f)).coerceAtLeast(2.5f)
        val cy = size.height * 0.5f
        val litCount = fraction?.let { (it.coerceIn(0f, 1f) * ledCount).roundToInt() } ?: 0

        for (i in 0 until ledCount) {
            val cx = slotW * (i + 0.5f)
            drawCircularRedLed(
                center = Offset(cx, cy),
                radius = radius,
                isLit = fraction != null && i < litCount,
                litColor = colors.ledRed,
                dimColor = colors.ledRedDim
            )
        }
    }
}

/**
 * Red backlit housing containing native Canvas seven-segment digits (exact match to KITT HUD.png).
 */
@Composable
fun BacklitRedSevenSegmentBox(
    text: String,
    digitCount: Int,
    modifier: Modifier = Modifier
) {
    val colors = LocalKittColors.current
    Box(
        modifier = modifier
            .background(
                brush = Brush.verticalGradient(
                    colors = listOf(
                        colors.backlitRedWindow,
                        colors.backlitRedWindow.copy(alpha = 0.88f),
                        Color(0xFF8A0A0D)
                    )
                ),
                shape = RoundedCornerShape(3.dp)
            )
            .border(1.5.dp, colors.backlitRedBorder, RoundedCornerShape(3.dp))
            .padding(horizontal = 10.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        SevenSegmentDisplay(
            text = text,
            digitCount = digitCount,
            activeColor = colors.backlitRedDigitOn,
            glowColor = colors.ledRedGlow,
            inactiveColor = colors.backlitRedDigitOff,
            modifier = Modifier.fillMaxSize()
        )
    }
}

/**
 * Retro white-framed black unit label box (e.g., MPH, KM/H, RPM).
 */
@Composable
fun RetroUnitBox(
    unitText: String,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null
) {
    val colors = LocalKittColors.current
    val clickableMod = if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier
    Box(
        modifier = modifier
            .background(colors.background)
            .border(1.2.dp, colors.gridLineWhite.copy(alpha = 0.78f))
            .then(clickableMod)
            .padding(horizontal = 6.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = unitText,
            style = MaterialTheme.typography.headlineMedium.copy(
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold,
                fontStyle = FontStyle.Italic,
                letterSpacing = 1.5.sp
            ),
            color = colors.textPrimary,
            maxLines = 1
        )
    }
}

/**
 * Iconic lower-left rectangular turquoise 14-segment starburst digital display (matching KITT HUD.png).
 * Renders 10 authentic multi-segment turquoise cells with dim inactive lattice and bright glowing segments.
 */
@Composable
fun TurquoiseSegmentedDisplay(
    text: String,
    cellCount: Int = 10,
    modifier: Modifier = Modifier,
    onColorOverride: Color? = null,
    dimColorOverride: Color? = null,
    framed: Boolean = true
) {
    val colors = LocalKittColors.current
    val normalized = text.uppercase().take(cellCount).padStart(cellCount, ' ')

    Box(
        modifier = (if (framed) modifier
            .background(colors.background)
            .border(2.dp, colors.turquoiseFrame)
            .padding(2.dp)
            .border(1.dp, colors.turquoiseFrame.copy(alpha = 0.55f))
            .padding(horizontal = 8.dp, vertical = 5.dp)
        else modifier)
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            if (cellCount <= 0 || size.width <= 0f || size.height <= 0f) return@Canvas
            val slotW = size.width / cellCount.toFloat()
            val cellPadX = slotW * 0.16f
            val cellW = (slotW - cellPadX * 2f).coerceAtLeast(4f)
            val cellH = size.height
            val strokeW = (minOf(cellW, cellH) * 0.11f).coerceIn(1.4f, 3.2f)

            for (i in 0 until cellCount) {
                val left = i * slotW + cellPadX
                val ch = normalized[i]
                drawFourteenSegmentCell(
                    left = left,
                    top = 0f,
                    w = cellW,
                    h = cellH,
                    ch = ch,
                    strokeW = strokeW,
                    onColor = onColorOverride ?: colors.turquoiseOn,
                    dimColor = dimColorOverride ?: colors.turquoiseDim
                )
            }
        }
    }
}

/**
 * 14-segment starburst bitmask:
 * 0: top (A), 1: top-right (B), 2: bot-right (C), 3: bot (D), 4: bot-left (E), 5: top-left (F),
 * 6: mid-left (G1), 7: mid-right (G2), 8: top-left diag (H), 9: top-mid vert (I),
 * 10: top-right diag (J), 11: bot-left diag (K), 12: bot-mid vert (L), 13: bot-right diag (M),
 * 14: decimal dot (DP)
 */
private fun DrawScope.drawFourteenSegmentCell(
    left: Float,
    top: Float,
    w: Float,
    h: Float,
    ch: Char,
    strokeW: Float,
    onColor: Color,
    dimColor: Color
) {
    val slant = w * 0.10f
    fun pt(nx: Float, ny: Float): Offset {
        val x = left + nx * (w - slant) + slant * (1f - ny)
        val y = top + ny * h
        return Offset(x, y)
    }

    val pTL = pt(0.08f, 0.08f)
    val pTM = pt(0.50f, 0.08f)
    val pTR = pt(0.92f, 0.08f)
    val pML = pt(0.08f, 0.50f)
    val pMM = pt(0.50f, 0.50f)
    val pMR = pt(0.92f, 0.50f)
    val pBL = pt(0.08f, 0.92f)
    val pBM = pt(0.50f, 0.92f)
    val pBR = pt(0.92f, 0.92f)

    val segs = arrayOf(
        pTL to pTR, // 0: A
        pTR to pMR, // 1: B
        pMR to pBR, // 2: C
        pBL to pBR, // 3: D
        pML to pBL, // 4: E
        pTL to pML, // 5: F
        pML to pMM, // 6: G1
        pMM to pMR, // 7: G2
        pTL to pMM, // 8: H
        pTM to pMM, // 9: I
        pTR to pMM, // 10: J
        pMM to pBL, // 11: K
        pMM to pBM, // 12: L
        pMM to pBR  // 13: M
    )

    val mask = fourteenSegmentMask(ch)
    for (bit in segs.indices) {
        val lit = ((mask shr bit) and 1) == 1
        val (a, b) = segs[bit]
        drawLine(
            color = if (lit) onColor else dimColor,
            start = a,
            end = b,
            strokeWidth = if (lit) strokeW * 1.15f else strokeW * 0.72f,
            cap = StrokeCap.Round
        )
    }

    // Decimal point / colon indicator
    if (ch == '.') {
        drawCircle(color = onColor, radius = strokeW * 0.95f, center = pt(0.55f, 0.90f))
    } else if (ch == ':') {
        drawCircle(color = onColor, radius = strokeW * 0.9f, center = pt(0.50f, 0.32f))
        drawCircle(color = onColor, radius = strokeW * 0.9f, center = pt(0.50f, 0.68f))
    }
}

internal fun fourteenSegmentMask(ch: Char): Int = when (ch) {
    '0' -> 0b00101000111111
    '1' -> 0b00010000000110
    '2' -> 0b00000011011011
    '3' -> 0b00000010001111
    '4' -> 0b00000011100110
    '5' -> 0b00000011101101
    '6' -> 0b00000011111100 // K.I.T.T. 6: no A, no B
    '7' -> 0b00000000000111
    '8' -> 0b00000011111111
    '9' -> 0b00000011100111 // K.I.T.T. 9: no D, no E
    '-' -> 0b00000011000000
    'A' -> 0b00000011110111
    'B' -> 0b01001010001111
    'C' -> 0b00000000111001
    'D' -> 0b01001000001111
    'E' -> 0b00000011111001
    'F' -> 0b00000001110001
    'G' -> 0b00000010111101
    'H' -> 0b00000011110110
    'I' -> 0b01001000001001
    'J' -> 0b00000000011110
    'K' -> 0b10010001110000
    'L' -> 0b00000000111000
    'M' -> 0b00010100110110
    'N' -> 0b10000100110110
    'O' -> 0b00000000111111
    'P' -> 0b00000011110011
    'Q' -> 0b10000000111111
    'R' -> 0b10000011110011
    'S' -> 0b00000011101101
    'T' -> 0b01001000000001
    'U' -> 0b00000000111110
    'V' -> 0b00110000110000
    'W' -> 0b10100000110110
    'X' -> 0b10110100000000
    'Y' -> 0b01010100000000
    'Z' -> 0b00110000001001
    else -> 0
}

/**
 * Iconic colored K.I.T.T. pushbutton (Orange AUTO CRUISE, Yellow NORMAL CRUISE, Blue PURSUIT).
 */
@Composable
fun KittColoredPushButton(
    label: String,
    backgroundColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .heightIn(min = 42.dp)
            .background(backgroundColor, RoundedCornerShape(12.dp))
            .border(1.2.dp, Color.Black.copy(alpha = 0.55f), RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge.copy(
                fontSize = 13.sp,
                lineHeight = 14.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = 0.8.sp
            ),
            color = Color.Black,
            textAlign = TextAlign.Center,
            maxLines = 2
        )
    }
}
