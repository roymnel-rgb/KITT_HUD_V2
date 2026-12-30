package com.kitt.hud.engine

import com.kitt.hud.data.local.FuelEntryEntity
import com.kitt.hud.engine.economy.FillUpMath
import com.kitt.hud.engine.economy.FuelEconomyRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FuelEconomyMathTest {

    private fun entry(
        id: Long,
        ts: Long,
        gallons: Double,
        price: Double,
        upsidePerGal: Double = 0.0,
        confirmedTotal: Double = 0.0,
        confirmed: Boolean = false,
        tripMiles: Double? = null
    ) = FuelEntryEntity(
        id = id,
        timestampMs = ts,
        stationName = "BP",
        stationAddress = "1979 US-27, Carrollton, Georgia 30116",
        fuelGrade = "Regular 87",
        gallons = gallons,
        pricePerGallon = price,
        grossCost = gallons * price,
        expectedCashbackPerGallon = upsidePerGal,
        confirmedCashbackTotal = confirmedTotal,
        cashbackConfirmed = confirmed,
        tripMilesSinceLastFill = tripMiles
    )

    @Test
    fun `resolve derives total from gallons and price and nets upside`() {
        val r = FillUpMath.resolve(gallons = 12.0, pricePerGallon = 3.00, totalPaid = null, upsidePerGallon = 0.15)!!
        assertEquals(36.00, r.totalPaid, 0.001)
        assertEquals(1.80, r.cashbackTotal, 0.001)
        assertEquals(34.20, r.netCost, 0.001)
    }

    @Test
    fun `resolve derives price from gallons and total`() {
        val r = FillUpMath.resolve(gallons = 10.0, pricePerGallon = null, totalPaid = 29.61, upsidePerGallon = 0.04)!!
        assertEquals(2.961, r.pricePerGallon, 0.001)
        assertEquals(0.40, r.cashbackTotal, 0.001)
        assertEquals(29.21, r.netCost, 0.001)
    }

    @Test
    fun `resolve derives gallons from price and total`() {
        val r = FillUpMath.resolve(gallons = null, pricePerGallon = 2.50, totalPaid = 30.00)!!
        assertEquals(12.0, r.gallons, 0.001)
        assertEquals(30.00, r.netCost, 0.001)
    }

    @Test
    fun `resolve rejects fewer than two values and insane values`() {
        assertNull(FillUpMath.resolve(gallons = 12.0, pricePerGallon = null, totalPaid = null))
        assertNull(FillUpMath.resolve(gallons = null, pricePerGallon = null, totalPaid = null))
        assertNull(FillUpMath.resolve(gallons = 0.0, pricePerGallon = 3.0, totalPaid = null))
        assertNull(FillUpMath.resolve(gallons = 10.0, pricePerGallon = 99.0, totalPaid = null))
        // Derived price outside pump range is rejected, not silently saved.
        assertNull(FillUpMath.resolve(gallons = 1.0, pricePerGallon = null, totalPaid = 100.0))
    }

    @Test
    fun `upside is clamped and total cashback converts to per gallon`() {
        val r = FillUpMath.resolve(10.0, 3.0, null, upsidePerGallon = 5.0)!!
        assertEquals(3.0, r.upsidePerGallon, 0.001)
        assertEquals(0.0, r.netCost, 0.001)
        assertEquals(0.15, FillUpMath.upsidePerGallonFromTotal(1.80, 12.0), 0.001)
        assertEquals(0.0, FillUpMath.upsidePerGallonFromTotal(1.80, 0.0), 0.001)
    }

    @Test
    fun `first fill-up has no mpg or cost per mile`() {
        val r = FillUpMath.resolve(12.0, 3.0, null, upsidePerGallon = 0.15)!!
        assertNull(r.mpg(tripMiles = 288.0, hasPreviousFillUp = false))
        assertNull(r.netCostPerMile(tripMiles = 288.0, hasPreviousFillUp = false))
        assertEquals(24.0, r.mpg(tripMiles = 288.0, hasPreviousFillUp = true)!!, 0.001)
        assertEquals(34.20 / 288.0, r.netCostPerMile(288.0, hasPreviousFillUp = true)!!, 0.0001)
        assertNull(r.mpg(tripMiles = null, hasPreviousFillUp = true))
    }

    @Test
    fun `summary glance figures net mpg cost per mile and upside totals`() {
        val now = System.currentTimeMillis()
        val day = 86_400_000L
        val entries = listOf(
            // Most recent: pending Upside counts toward net/earned, not confirmed.
            entry(2, now, gallons = 12.0, price = 3.00, upsidePerGal = 0.15, tripMiles = 288.0),
            // Previous, confirmed, inside 30 days.
            entry(1, now - 10 * day, gallons = 10.0, price = 2.80, upsidePerGal = 0.10,
                confirmedTotal = 1.00, confirmed = true, tripMiles = 230.0),
            // Old entry outside 30 days.
            entry(0, now - 45 * day, gallons = 10.0, price = 2.50, upsidePerGal = 0.10,
                confirmedTotal = 1.00, confirmed = true)
        )
        val s = FuelEconomyRepository.computeSummary(entries, emptyList(), now)
        assertEquals(3, s.fillUpCount)
        assertEquals(36.00, s.lastFillGrossCost!!, 0.001)
        assertEquals(34.20, s.lastFillNetCost!!, 0.001)
        assertEquals(1.80, s.lastFillCashback!!, 0.001)
        assertEquals(24.0, s.lastMpg!!, 0.001)
        assertEquals(34.20 / 288.0, s.lastNetCostPerMile!!, 0.0001)
        // Last 30 days: first two entries only, net after Upside.
        assertEquals(64.00, s.last30GrossSpend, 0.001)
        assertEquals(34.20 + 27.00, s.last30NetSpend, 0.001)
        // Earned = confirmed (2.00) + pending expected (1.80).
        assertEquals(3.80, s.totalUpsideEarned, 0.001)
        assertEquals(1.80, s.totalUpsidePending, 0.001)
        assertEquals(2.00, s.totalConfirmedCashback, 0.001)
        // Remembered Upside default comes from the most recent fill-up that had one.
        assertEquals(0.15, s.lastUpsidePerGallon, 0.001)
        assertTrue(s.averageNetCostPerMile!! > 0.0)
    }

    @Test
    fun `summary monthly net after upside uses expected until confirmed`() {
        val now = System.currentTimeMillis()
        val entries = listOf(
            entry(1, now, gallons = 12.0, price = 3.00, upsidePerGal = 0.15)
        )
        val s = FuelEconomyRepository.computeSummary(entries, emptyList(), now)
        assertEquals(36.00, s.monthlyGrossSpend, 0.001)
        // Legacy confirmed-only net stays gross until cashback is confirmed...
        assertEquals(36.00, s.monthlyNetSpend, 0.001)
        // ...while the glance figure already nets the expected Upside.
        assertEquals(34.20, s.monthlyNetAfterUpside, 0.001)
        // A lone first fill-up reports no MPG / cost-per-mile.
        assertNull(s.lastMpg)
        assertNull(s.lastNetCostPerMile)
    }

    @Test
    fun `last upside default skips zero entries and empty history`() {
        val now = System.currentTimeMillis()
        assertEquals(0.0, FillUpMath.lastUpsidePerGallon(emptyList()), 0.001)
        val entries = listOf(
            entry(2, now, gallons = 10.0, price = 3.0, upsidePerGal = 0.0),
            entry(1, now - 1000, gallons = 10.0, price = 3.0, upsidePerGal = 0.12)
        )
        assertEquals(0.12, FillUpMath.lastUpsidePerGallon(entries), 0.001)
    }
}
