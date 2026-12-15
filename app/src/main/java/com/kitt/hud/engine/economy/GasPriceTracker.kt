package com.kitt.hud.engine.economy

/** One observed price for the tracked station and grade. */
data class PricePoint(val timestampMs: Long, val pricePerGal: Double)

data class GasPriceTrend(
    val latest: PricePoint?,
    /** Change from the previous observation, in dollars per gallon (negative = cheaper). */
    val changeFromPrevious: Double?,
    val low30d: Double?,
    val high30d: Double?,
    /** Latest price minus the Upside cashback you expect per gallon. */
    val netAfterUpside: Double?,
    val belowAlertThreshold: Boolean,
    /** Oldest to newest, at most [GasPriceTracker.SPARK_POINTS] points for the sparkline. */
    val sparkline: List<Double>
)

/**
 * Tracks the price at the user's regular station (BP, 87 octane). Prices come only from what the
 * user logs or fills up at: there is no free, reliable station-level price feed, so nothing here
 * is guessed or scraped.
 */
object GasPriceTracker {
    const val SPARK_POINTS = 14
    private const val DAY_MS = 86_400_000L

    fun analyze(
        points: List<PricePoint>,
        nowMs: Long,
        alertBelowPerGal: Double,
        upsidePerGal: Double
    ): GasPriceTrend {
        val sorted = points.filter { it.pricePerGal > 0.0 }.sortedBy { it.timestampMs }
        val latest = sorted.lastOrNull()
        val prev = if (sorted.size >= 2) sorted[sorted.size - 2] else null
        val recent = sorted.filter { nowMs - it.timestampMs <= 30 * DAY_MS }.map { it.pricePerGal }
        return GasPriceTrend(
            latest = latest,
            changeFromPrevious = if (latest != null && prev != null) latest.pricePerGal - prev.pricePerGal else null,
            low30d = recent.minOrNull(),
            high30d = recent.maxOrNull(),
            netAfterUpside = latest?.let { (it.pricePerGal - upsidePerGal.coerceAtLeast(0.0)).coerceAtLeast(0.0) },
            belowAlertThreshold = latest != null && alertBelowPerGal > 0.0 && latest.pricePerGal <= alertBelowPerGal,
            sparkline = sorted.takeLast(SPARK_POINTS).map { it.pricePerGal }
        )
    }
}
