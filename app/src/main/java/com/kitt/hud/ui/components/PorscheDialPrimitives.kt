package com.kitt.hud.ui.components

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Porsche cluster drawing primitives (V2).
 *
 * Everything here draws in "U" units: the coordinate space measured off PORSCHE_target.png
 * (docs/reference). The caller scales U -> pixels with a single canvas transform, so stroke widths,
 * text sizes and radii below are all expressed in U.
 *
 * Look targets taken from the reference photo:
 *  - chrome bezels with a darker, warm-glinted inner lip, near-black faces
 *  - amber/yellow ticks that turn orange in the redline zone, wide squared numerals
 *  - thin red blades with a grey counterweight tail and a large domed grey hub
 *  - lit-from-behind blue bloom on the faces
 */
object PorscheClusterColors {
    // Legacy tokens kept for compatibility
    val BezelHighlight = Color(0xFFE7ECF2)
    val BezelSilver = Color(0xFFB3BCC8)
    val BezelMid = Color(0xFF7B8492)
    val BezelDark = Color(0xFF2B3038)
    val BezelInnerLip = Color(0xFF5A6270)

    val FaceCenter = Color(0xFF15181F)
    val FaceEdge = Color(0xFF050608)
    val MfdSurface = Color(0xFF0E1217)
    val MfdBorder = Color(0xFF3E4552)

    val WarmNumerals = Color(0xFFF6C550)
    val WarmHighlight = Color(0xFFFFEAB0)
    val WarmTickMinor = Color(0xFFE3A62A)
    val CaptionIvory = Color(0xFFF3E3B0)
    val MutedLabel = Color(0xFF8C94A3)

    val NeedleCrimson = Color(0xFFFF2B55)
    val NeedleCore = Color(0xFFFF8FA3)
    val NeedleGlow = Color(0x55FF2B55)
    val NeedleDim = Color(0xFF5A1620)
    val Redline = Color(0xFFE6222E)

    val HubOuter = Color(0xFF4C566B)
    val HubCapLight = Color(0xFF98A5BC)
    val HubCapDark = Color(0xFF1D2129)

    val StatusGreen = Color(0xFF38D860)
    val StatusAmber = Color(0xFFF5B638)
    val StatusRed = Color(0xFFFF3A44)

    // V2 tokens
    val TickAmber = Color(0xFFF4B92E)
    val TickHot = Color(0xFFF27A1D)
    val NumeralHot = Color(0xFFF6A23A)
    val MfdPanel = Color(0xFF151A24)
    val MfdPanelInner = Color(0xFF1B2230)
    val MfdDivider = Color(0xFF2D7F94)
    val MfdText = Color(0xFFD4E6EE)
    val MfdTextDim = Color(0xFF9FB0C0)
    val MfdInfoWhite = Color(0xFFF2F4F6)
    val MfdAmber = Color(0xFFF0B33A)
}

/** Geometry of one dial in U units. */
internal data class DialGeom(val x: Float, val y: Float, val r: Float) {
    val center: Offset get() = Offset(x, y)
}

/** Dial placement measured from the reference photo (see docs/reference/PORSCHE_target.png). */
internal object PorscheLayout {
    const val VIEW_W = 760f
    const val VIEW_Y0 = 80f
    const val VIEW_H = 290f

    val MFD = DialGeom(375f, 213.5f, 116f)
    val TACH = DialGeom(197f, 250f, 108f)
    val SPEEDO = DialGeom(553f, 250f, 108f)
    val LEFT = DialGeom(93f, 283f, 69f)
    val RIGHT = DialGeom(657f, 283f, 69f)

    /** Dial 0 -> max sweep shared by tach and speedo (measured: starts 130.5 deg, sweeps 279 deg clockwise). */
    const val MAIN_START_DEG = 130.5f
    const val MAIN_SWEEP_DEG = 279f

    /** Visible face radius of a main dial, used by overlays that sit on top of the canvas. */
    fun faceRadius(g: DialGeom): Float = g.r - g.r * 0.105f
}

/**
 * Side-dial scale arc (Roy, 2026-12-30): needle rests almost at the bottom of the dial and
 * sweeps up the visible outer side to the top — clockwise on the left dial, counter-clockwise
 * on the right — so needle and markings sit on the crescent not hidden behind the main dials.
 * Angles use screen convention (0 = east, 90 = south, 180 = west, 270 = north).
 */
internal data class SideDialArc(val startDeg: Float, val sweepDeg: Float)

internal fun sideDialArc(isLeft: Boolean): SideDialArc =
    if (isLeft) SideDialArc(startDeg = 115f, sweepDeg = 130f)
    else SideDialArc(startDeg = 65f, sweepDeg = -130f)

/** Needle angle for a side dial; fraction is clamped so the needle never leaves the scale. */
internal fun sideDialNeedleAngle(isLeft: Boolean, fraction: Float): Float {
    val arc = sideDialArc(isLeft)
    return arc.startDeg + arc.sweepDeg * fraction.coerceIn(0f, 1f)
}

private val CHROME: Array<Pair<Float, Color>> = arrayOf(
    0.00f to Color(0xFF6E7888), 0.12f to Color(0xFF454D5C), 0.25f to Color(0xFF5C6677),
    0.38f to Color(0xFFA9B5C8), 0.50f to Color(0xFFC6D1E0), 0.62f to Color(0xFFE0E8F2),
    0.75f to Color(0xFFA3AEC1), 0.88f to Color(0xFF78839A), 1.00f to Color(0xFF6E7888)
)

private val CHROME_INNER: Array<Pair<Float, Color>> = arrayOf(
    0.00f to Color(0xFF2A2E39), 0.20f to Color(0xFF1C1F28), 0.40f to Color(0xFF3A3C45),
    0.55f to Color(0xFF4A4638), 0.70f to Color(0xFF2B2D36), 0.85f to Color(0xFF6B5D3F),
    0.93f to Color(0xFF3C3A33), 1.00f to Color(0xFF2A2E39)
)

private val BOLD_FACE: Typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
private val SEMI_FACE: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)

/** Orbitron typeface for analogue dial numerals/labels, set by the cluster composable. */
internal var orbitronTypeface: Typeface? = null
internal var orbitronMediumTypeface: Typeface? = null

private fun rad(deg: Float): Float = deg * (PI.toFloat() / 180f)

private fun pointAt(c: Offset, r: Float, deg: Float): Offset {
    val a = rad(deg)
    return Offset(c.x + r * cos(a), c.y + r * sin(a))
}

/** Shared text paint; mutated before every draw (all drawing is single-threaded on the render pass). */
internal fun newClusterPaint(): Paint = Paint().apply {
    isAntiAlias = true
    textAlign = Paint.Align.CENTER
    typeface = orbitronTypeface ?: BOLD_FACE
}

internal fun DrawScope.drawLabel(
    p: Paint,
    text: String,
    x: Float,
    y: Float,
    size: Float,
    color: Color,
    scaleX: Float = 1.15f,
    align: Paint.Align = Paint.Align.CENTER,
    bold: Boolean = true
) {
    p.textSize = size
    p.color = color.toArgb()
    p.textScaleX = scaleX
    p.textAlign = align
    p.typeface = if (bold) (orbitronTypeface ?: BOLD_FACE) else (orbitronMediumTypeface ?: SEMI_FACE)
    val fm = p.fontMetrics
    val baseline = y - (fm.ascent + fm.descent) / 2f
    drawContext.canvas.nativeCanvas.drawText(text, x, baseline, p)
}

internal fun faceBrush(c: Offset, r: Float, tinted: Boolean): Brush = Brush.radialGradient(
    0f to (if (tinted) Color(0xFF0C1226) else Color(0xFF0A0C12)),
    1f to Color(0xFF030409),
    center = Offset(c.x, c.y - r * 0.15f),
    radius = r
)

/** Soft shadow, chrome ring, warm inner lip, then the face fill. */
internal fun DrawScope.drawDialBezel(c: Offset, r: Float, thick: Float, face: Brush) {
    val shadowCenter = Offset(c.x, c.y + thick * 0.4f)
    val shadowR = r + thick * 1.6f
    drawCircle(
        brush = Brush.radialGradient(
            0.77f to Color(0xD9000000), 1f to Color.Transparent,
            center = shadowCenter, radius = shadowR
        ),
        radius = shadowR,
        center = shadowCenter
    )
    drawCircle(color = Color(0xFF0A0C12), radius = r, center = c)
    drawCircle(brush = Brush.sweepGradient(*CHROME, center = c), radius = r - 0.8f, center = c)
    val lipR = r - thick * 0.52f
    drawCircle(brush = Brush.sweepGradient(*CHROME_INNER, center = c), radius = lipR, center = c)
    drawCircle(color = Color(0x1AFFFFFF), radius = lipR - 0.9f, center = c)
    drawCircle(brush = face, radius = r - thick, center = c)
}

internal fun DrawScope.drawTicks(
    c: Offset,
    start: Float,
    sweep: Float,
    steps: Int,
    minorPer: Int,
    rMajor0: Float,
    rMinor0: Float,
    r1: Float,
    hotFrom: Float?,
    majorW: Float,
    minorW: Float
) {
    val total = steps * minorPer
    for (i in 0..total) {
        val f = i.toFloat() / total
        val deg = start + sweep * f
        val major = i % minorPer == 0
        val hot = hotFrom != null && f >= hotFrom
        val color = when {
            hot -> PorscheClusterColors.TickHot
            major -> PorscheClusterColors.TickAmber
            else -> PorscheClusterColors.WarmTickMinor
        }
        val w = if (major) majorW else minorW
        val p0 = pointAt(c, if (major) rMajor0 else rMinor0, deg)
        val p1 = pointAt(c, r1, deg)
        drawLine(color.copy(alpha = 0.28f), p0, p1, strokeWidth = w + 2.2f)
        drawLine(color, p0, p1, strokeWidth = w)
    }
}

/** Numerals whose glyph box edge (not centre) touches [rOuter], so wide labels never run into ticks. */
internal fun DrawScope.drawNumerals(
    p: Paint,
    c: Offset,
    start: Float,
    sweep: Float,
    labels: List<String>,
    rOuter: Float,
    size: Float,
    hotFrom: Float?
) {
    val n = (labels.size - 1).coerceAtLeast(1)
    labels.forEachIndexed { i, label ->
        if (label.isBlank()) return@forEachIndexed
        val f = i.toFloat() / n
        val deg = start + sweep * f
        val a = rad(deg)
        p.textSize = size
        p.textScaleX = 1.15f
        p.typeface = orbitronTypeface ?: BOLD_FACE
        val w = p.measureText(label)
        val h = size * 0.72f
        val r = rOuter - (w / 2f) * abs(cos(a)) - (h / 2f) * abs(sin(a))
        val hot = hotFrom != null && f >= hotFrom
        drawLabel(
            p, label, c.x + r * cos(a), c.y + r * sin(a), size,
            if (hot) PorscheClusterColors.NumeralHot else PorscheClusterColors.WarmNumerals
        )
    }
}

internal fun DrawScope.drawHubDome(c: Offset, r: Float) {
    drawCircle(color = Color(0x8C000000), radius = r * 1.06f, center = Offset(c.x + 0.6f, c.y + 1.2f))
    drawCircle(
        brush = Brush.radialGradient(
            0f to Color(0xFFB4C0D6), 0.55f to PorscheClusterColors.HubCapLight, 1f to PorscheClusterColors.HubOuter,
            center = Offset(c.x - r * 0.35f, c.y - r * 0.4f), radius = r * 1.2f
        ),
        radius = r,
        center = c
    )
}

/** Main-dial needle: grey counterweight tail, thin tapered red blade, big domed hub. */
internal fun DrawScope.drawMainNeedle(c: Offset, deg: Float, tip: Float, hubR: Float, tail: Float, available: Boolean) {
    val a = rad(deg)
    val ca = cos(a)
    val sa = sin(a)
    val px = -sa
    val py = ca
    val tipPt = Offset(c.x + tip * ca, c.y + tip * sa)

    drawLine(Color(0xFF6E7A92), c, Offset(c.x - tail * ca, c.y - tail * sa), strokeWidth = hubR * 0.42f)
    drawLine(
        Color(0x80000000), Offset(c.x + 0.8f, c.y + 1.4f), Offset(tipPt.x + 0.8f, tipPt.y + 1.4f),
        strokeWidth = hubR * 0.34f
    )
    if (available) {
        drawLine(PorscheClusterColors.NeedleGlow, c, tipPt, strokeWidth = hubR * 0.5f, cap = StrokeCap.Round)
    }
    val bw = hubR * 0.17f
    val tw = hubR * 0.07f
    val blade = Path().apply {
        moveTo(c.x - px * bw, c.y - py * bw)
        lineTo(tipPt.x - px * tw, tipPt.y - py * tw)
        lineTo(tipPt.x + px * tw, tipPt.y + py * tw)
        lineTo(c.x + px * bw, c.y + py * bw)
        close()
    }
    drawPath(blade, if (available) PorscheClusterColors.NeedleCrimson else PorscheClusterColors.NeedleDim)
    if (available) {
        drawLine(
            PorscheClusterColors.NeedleCore, c, Offset(c.x + tip * 0.97f * ca, c.y + tip * 0.97f * sa),
            strokeWidth = hubR * 0.06f
        )
    }
    drawHubDome(c, hubR)
}

/** Small-dial needle (side dials and the twin MFD gauges). */
internal fun DrawScope.drawMiniNeedle(c: Offset, deg: Float, len: Float, hubR: Float, tail: Float, available: Boolean) {
    val a = rad(deg)
    val ca = cos(a)
    val sa = sin(a)
    drawLine(Color(0xFF5E6B84), c, Offset(c.x - tail * ca, c.y - tail * sa), strokeWidth = hubR * 0.40f)
    drawLine(
        Color(0x80000000), Offset(c.x + 0.5f, c.y + 1f), Offset(c.x + len * ca + 0.5f, c.y + len * sa + 1f),
        strokeWidth = hubR * 0.30f
    )
    val tipPt = Offset(c.x + len * ca, c.y + len * sa)
    if (available) {
        drawLine(PorscheClusterColors.NeedleGlow, c, tipPt, strokeWidth = hubR * 0.45f, cap = StrokeCap.Round)
    }
    drawLine(
        if (available) PorscheClusterColors.NeedleCrimson else PorscheClusterColors.NeedleDim,
        c, tipPt, strokeWidth = hubR * 0.24f, cap = StrokeCap.Round
    )
    drawHubDome(c, hubR)
}

/** Tachometer or speedometer. [fraction] is already clamped 0..1. */
internal fun DrawScope.drawMainDial(
    g: DialGeom,
    p: Paint,
    labels: List<String>,
    majorSteps: Int,
    minorPer: Int,
    hotFrom: Float?,
    fraction: Float,
    caption: String,
    numeralSize: Float,
    available: Boolean
) {
    val c = g.center
    val thick = g.r * 0.105f
    val fr = g.r - thick
    drawDialBezel(c, g.r, thick, faceBrush(c, fr, tinted = false))

    // Backlight bloom (lower-left), as seen on the real faces
    val bloomC = Offset(c.x - fr * 0.25f, c.y + fr * 0.25f)
    drawCircle(
        brush = Brush.radialGradient(
            0f to Color(0x381A2C96), 1f to Color(0x001A2C96), center = bloomC, radius = fr * 0.8f
        ),
        radius = fr,
        center = c
    )

    val start = PorscheLayout.MAIN_START_DEG
    val sweep = PorscheLayout.MAIN_SWEEP_DEG
    drawTicks(c, start, sweep, majorSteps, minorPer, fr * 0.745f, fr * 0.80f, fr * 0.865f, hotFrom, 2.6f, 1.15f)
    drawNumerals(p, c, start, sweep, labels, fr * 0.705f, numeralSize, hotFrom)
    drawLabel(p, caption, c.x, c.y + fr * 0.69f, 5.6f, PorscheClusterColors.CaptionIvory, scaleX = 1.1f)
    drawMainNeedle(
        c, start + sweep * (if (available) fraction else 0f),
        tip = fr * 0.86f, hubR = fr * 0.145f, tail = fr * 0.24f, available = available
    )
}

/**
 * Far-left / far-right dial. The needle pivot sits low and toward the outer edge (measured), and
 * the scale arc runs up the visible outer crescent: rest near the bottom, full scale near the top
 * (clockwise on the left, counter-clockwise on the right), clear of the overlapping main dials.
 */
internal fun DrawScope.drawSideDial(
    g: DialGeom,
    isLeft: Boolean,
    p: Paint,
    labels: List<String>,
    fraction: Float,
    caption: String,
    available: Boolean,
    hot: Boolean
) {
    val c = g.center
    drawDialBezel(c, g.r, g.r * 0.10f, faceBrush(c, g.r * 0.9f, tinted = true))
    val clip = Path().apply { addOval(Rect(center = c, radius = g.r * 0.9f)) }
    clipPath(clip) {
        val pivot = Offset(g.x + (if (isLeft) -0.25f else 0.25f) * g.r, g.y + 0.17f * g.r)
        val arc = sideDialArc(isLeft)
        for (i in 0..12) {
            val deg = arc.startDeg + arc.sweepDeg * i / 12f
            val major = i % 6 == 0
            val isHot = hot && i >= 11
            val color = if (isHot) PorscheClusterColors.TickHot else if (major) PorscheClusterColors.TickAmber else PorscheClusterColors.WarmTickMinor
            drawLine(
                color, pointAt(pivot, if (major) 30f else 33.5f, deg), pointAt(pivot, 38f, deg),
                strokeWidth = if (major) 2.2f else 1.2f
            )
        }
        listOf(0, 6, 12).forEachIndexed { k, i ->
            val a = rad(arc.startDeg + arc.sweepDeg * i / 12f)
            if (k < labels.size) {
                drawLabel(
                    p, labels[k], pivot.x + 27f * cos(a), pivot.y + 27f * sin(a), 6.2f,
                    PorscheClusterColors.WarmNumerals, scaleX = 1.05f
                )
            }
        }
        drawLabel(
            p, caption, pivot.x + (if (isLeft) 18f else -18f), pivot.y + 34f, 5.2f,
            PorscheClusterColors.CaptionIvory, scaleX = 1.05f
        )
        drawMiniNeedle(
            pivot, sideDialNeedleAngle(isLeft, if (available) fraction else 0f),
            len = 37f, hubR = 8.5f, tail = 12f, available = available
        )
    }
}

/** One of the twin gauges in the lower half of the MFD (coolant left, fuel right). */
internal fun DrawScope.drawMiniGauge(
    p: Paint,
    pivot: Offset,
    minLabel: String,
    maxLabel: String,
    fraction: Float?,
    icon: DrawScope.() -> Unit
) {
    for (i in 0..4) {
        val deg = 224f + 23.25f * i
        val major = i % 2 == 0
        drawLine(
            PorscheClusterColors.TickAmber,
            pointAt(pivot, if (major) 23.5f else 26f, deg), pointAt(pivot, 31f, deg),
            strokeWidth = if (major) 2.1f else 1.2f
        )
    }
    drawLabel(p, minLabel, pivot.x - 21f, pivot.y - 9.5f, 5.4f, PorscheClusterColors.WarmNumerals, scaleX = 1.05f)
    drawLabel(p, maxLabel, pivot.x + 21f, pivot.y - 9.5f, 5.4f, PorscheClusterColors.WarmNumerals, scaleX = 1.05f)
    drawMiniNeedle(pivot, 224f + 93f * (fraction ?: 0f), len = 30f, hubR = 7.6f, tail = 12f, available = fraction != null)
    icon()
}

internal fun DrawScope.drawCoolantIcon(cx: Float, cy: Float) {
    val col = PorscheClusterColors.TickAmber
    val sw = Stroke(width = 1.3f)
    drawPath(
        Path().apply {
            moveTo(cx - 1.5f, cy - 7f); lineTo(cx - 1.5f, cy + 2f)
            moveTo(cx + 1.5f, cy - 7f); lineTo(cx + 1.5f, cy + 2f)
            moveTo(cx - 1.5f, cy - 7f); lineTo(cx + 1.5f, cy - 7f)
        },
        col, style = sw
    )
    drawPath(
        Path().apply {
            moveTo(cx - 6f, cy + 4f)
            quadraticBezierTo(cx - 3f, cy + 2f, cx, cy + 4f)
            quadraticBezierTo(cx + 3f, cy + 6f, cx + 6f, cy + 4f)
            moveTo(cx - 6f, cy + 7.5f)
            quadraticBezierTo(cx - 3f, cy + 5.5f, cx, cy + 7.5f)
            quadraticBezierTo(cx + 3f, cy + 9.5f, cx + 6f, cy + 7.5f)
        },
        col, style = sw
    )
}

internal fun DrawScope.drawFuelIcon(cx: Float, cy: Float) {
    val col = PorscheClusterColors.TickAmber
    val sw = Stroke(width = 1.3f)
    drawRoundRect(col, Offset(cx - 5f, cy - 7.5f), Size(8f, 15f), CornerRadius(1.2f), style = sw)
    drawRect(col, Offset(cx - 3.2f, cy - 5.6f), Size(4.4f, 4.2f), style = sw)
    drawPath(
        Path().apply { moveTo(cx + 3f, cy - 3f); lineTo(cx + 6.2f, cy - 1f); lineTo(cx + 6.2f, cy + 5f) },
        col, style = sw
    )
}
