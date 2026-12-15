package com.kitt.hud.engine.nav

import com.kitt.hud.data.model.NavState
import com.kitt.hud.data.model.SpeedUnit
import java.util.Calendar
import java.util.Locale

internal class JourneyCalculationEngine {
    private val speeds = java.util.ArrayDeque<Double>()
    private var lastTick = 0L
    private var source = ""

    fun calculate(raw: NavState, speedKmh: Double?, unit: SpeedUnit, nowMs: Long): NavState {
        if (!raw.isActive || raw.sourceLabel !in listOf("GOOGLE MAPS", "WAZE")) {
            speeds.clear()
            source = ""
            lastTick = 0L
            return raw
        }
        if (source != raw.sourceLabel || nowMs - lastTick > 10000 || nowMs < lastTick) {
            speeds.clear()
            source = raw.sourceLabel
        }
        lastTick = nowMs
        if (speedKmh != null && speedKmh.isFinite() && speedKmh in 0.0..250.0) {
            speeds.addLast(speedKmh)
            while (speeds.size > 120) speeds.removeFirst()
        } else {
            speeds.clear()
        }
        val minutes = minutesUntil(raw.etaText, nowMs) ?: return raw
        val time = if (missing(raw.remainingTimeText)) {
            if (minutes >= 60) "${minutes / 60}h ${minutes % 60}m" else "$minutes min"
        } else raw.remainingTimeText
        val average = if (speeds.size >= 10) speeds.average() else 0.0
        if (!missing(raw.remainingDistanceText) && !raw.isDistanceExperimental ||
            average < 1.0 || minutes <= 0) return raw.copy(remainingTimeText = time)
        val km = average * minutes / 60.0
        val distance = if (unit == SpeedUnit.MPH)
            String.format(Locale.US, "~%.1f MI", km / 1.609344)
        else String.format(Locale.US, "~%.1f KM", km)
        return raw.copy(remainingTimeText = time, remainingDistanceText = distance,
            isDistanceExperimental = true)
    }

    private fun missing(s: String) = s.isBlank() || s in listOf("--", "---", "--:--")

    companion object {
        internal fun minutesUntil(eta: String, nowMs: Long): Long? {
            val match = Regex("""(?i)^\s*(\d{1,2}):([0-5]\d)\s*([ap]\.?m\.?)?\s*$""").matchEntire(eta) ?: return null
            var hour = match.groupValues[1].toInt()
            val suffix = match.groupValues[3].lowercase(Locale.US)
            if (suffix.isNotEmpty()) {
                if (hour !in 1..12) return null
                hour = hour % 12 + if (suffix.startsWith("p")) 12 else 0
            } else if (hour !in 0..23) return null
            val target = Calendar.getInstance().apply {
                timeInMillis = nowMs
                set(Calendar.HOUR_OF_DAY, hour)
                set(Calendar.MINUTE, match.groupValues[2].toInt())
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }
            var delta = target.timeInMillis - nowMs
            if (delta < -12 * 3600000L) {
                target.add(Calendar.DAY_OF_YEAR, 1)
                delta = target.timeInMillis - nowMs
            }
            if (delta > 12 * 3600000L || delta < -60000L) return null
            return ((delta.coerceAtLeast(0L) + 59999L) / 60000L)
        }
    }
}
