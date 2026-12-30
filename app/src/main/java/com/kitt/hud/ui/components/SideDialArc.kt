package com.kitt.hud.ui.components

/**
 * Side-dial scale arc (Roy, 2026-12-30): needle rests almost at the bottom of the dial and
 * sweeps up the visible outer side to the top — clockwise on the left dial, counter-clockwise
 * on the right — so needle and markings sit on the crescent not hidden behind the main dials.
 * Angles use screen convention (0 = east, 90 = south, 180 = west, 270 = north).
 */
data class SideDialArc(val startDeg: Float, val sweepDeg: Float)

fun sideDialArc(isLeft: Boolean): SideDialArc =
    if (isLeft) SideDialArc(startDeg = 115f, sweepDeg = 130f)
    else SideDialArc(startDeg = 65f, sweepDeg = -130f)

/** Needle angle for a side dial; fraction is clamped so the needle never leaves the scale. */
fun sideDialNeedleAngle(isLeft: Boolean, fraction: Float): Float {
    val arc = sideDialArc(isLeft)
    return arc.startDeg + arc.sweepDeg * fraction.coerceIn(0f, 1f)
}

