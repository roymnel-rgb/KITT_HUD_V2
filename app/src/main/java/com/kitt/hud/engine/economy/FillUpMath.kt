package com.kitt.hud.engine.economy

import com.kitt.hud.data.local.FuelEntryEntity

/**
 * Pure fill-up arithmetic for the one-tap ECONOMY flow.
 *
 * Roy only has to supply any two of {gallons, price/gal, total paid}; the third
 * is derived. Upside cashback is entered as cents per gallon (how the Upside
 * offer reads at his BP) and remembered from the last fill-up.
 */
data class ResolvedFillUp(
    val gallons: Double,
    val pricePerGallon: Double,
    val totalPaid: Double,
    val upsidePerGallon: Double,
    val cashbackTotal: Double,
    val netCost: Double
) {
    /** MPG since the previous fill-up; null on the first fill-up or without miles. */
    fun mpg(tripMiles: Double?, hasPreviousFillUp: Boolean): Double? =
        if (hasPreviousFillUp && tripMiles != null && tripMiles > 10.0 && gallons > 0.5) {
            tripMiles / gallons
        } else null

    /** Net cost per mile since the previous fill-up; null when MPG is unknown. */
    fun netCostPerMile(tripMiles: Double?, hasPreviousFillUp: Boolean): Double? =
        if (mpg(tripMiles, hasPreviousFillUp) != null && tripMiles != null && tripMiles > 0.0) {
            netCost / tripMiles
        } else null
}

object FillUpMath {
    const val MIN_GALLONS = 0.1
    const val MAX_GALLONS = 60.0
    const val MIN_PRICE_PER_GAL = 0.5
    const val MAX_PRICE_PER_GAL = 15.0

    /**
     * Resolve any two of gallons / pricePerGallon / totalPaid into a complete
     * fill-up. Returns null when fewer than two usable values are supplied or
     * a value is outside sane pump ranges. Upside is clamped to [0, price].
     */
    fun resolve(
        gallons: Double?,
        pricePerGallon: Double?,
        totalPaid: Double?,
        upsidePerGallon: Double = 0.0
    ): ResolvedFillUp? {
        val gal = gallons?.takeIf { it in MIN_GALLONS..MAX_GALLONS }
        val price = pricePerGallon?.takeIf { it in MIN_PRICE_PER_GAL..MAX_PRICE_PER_GAL }
        val total = totalPaid?.takeIf { it > 0.0 }

        val resolvedGal: Double
        val resolvedPrice: Double
        val resolvedTotal: Double
        when {
            gal != null && price != null -> {
                resolvedGal = gal; resolvedPrice = price; resolvedTotal = gal * price
            }
            gal != null && total != null -> {
                resolvedGal = gal; resolvedTotal = total; resolvedPrice = total / gal
                if (resolvedPrice !in MIN_PRICE_PER_GAL..MAX_PRICE_PER_GAL) return null
            }
            price != null && total != null -> {
                resolvedPrice = price; resolvedTotal = total; resolvedGal = total / price
                if (resolvedGal !in MIN_GALLONS..MAX_GALLONS) return null
            }
            else -> return null
        }
        val upside = upsidePerGallon.coerceIn(0.0, resolvedPrice)
        val cashback = resolvedGal * upside
        return ResolvedFillUp(
            gallons = resolvedGal,
            pricePerGallon = resolvedPrice,
            totalPaid = resolvedTotal,
            upsidePerGallon = upside,
            cashbackTotal = cashback,
            netCost = (resolvedTotal - cashback).coerceAtLeast(0.0)
        )
    }

    /** Upside $/gal implied by a total cashback amount (e.g. from the Upside app). */
    fun upsidePerGallonFromTotal(cashbackTotal: Double, gallons: Double): Double =
        if (gallons > 0.0) (cashbackTotal / gallons).coerceAtLeast(0.0) else 0.0

    /** Cashback that counts toward net cost: confirmed amount once confirmed, else expected. */
    fun effectiveCashback(entry: FuelEntryEntity): Double =
        if (entry.cashbackConfirmed) entry.confirmedCashbackTotal.coerceAtLeast(0.0)
        else (entry.gallons * entry.expectedCashbackPerGallon).coerceAtLeast(0.0)

    fun netCost(entry: FuelEntryEntity): Double =
        (entry.grossCost - effectiveCashback(entry)).coerceAtLeast(0.0)

    /** Most recent non-zero Upside rate, remembered as the next fill-up's default. */
    fun lastUpsidePerGallon(entries: List<FuelEntryEntity>): Double =
        entries.sortedByDescending { it.timestampMs }
            .firstOrNull { it.expectedCashbackPerGallon > 0.0 }
            ?.expectedCashbackPerGallon ?: 0.0
}
