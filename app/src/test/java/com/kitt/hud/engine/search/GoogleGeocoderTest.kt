package com.kitt.hud.engine.search

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GoogleGeocoderTest {
    private class MemStore : KeyValueStore {
        val m = HashMap<String, String>()
        override fun get(key: String) = m[key]
        override fun put(key: String, value: String) { m[key] = value }
    }

    private val okJson = """{"status":"OK","results":[{"formatted_address":"123 Main St, Alpharetta, GA 30009, USA","geometry":{"location":{"lat":34.07,"lng":-84.29}}}]}"""

    @Test fun guardStopsExactlyAtCap() {
        val g = GoogleUsageGuard(MemStore(), now = { 1_700_000_000_000L })
        g.cap = 3
        assertTrue(g.tryConsume()); assertTrue(g.tryConsume()); assertTrue(g.tryConsume())
        assertFalse(g.tryConsume())
        assertEquals(3, g.used()); assertEquals(0, g.remaining())
    }

    @Test fun capCanNeverExceed990() {
        val g = GoogleUsageGuard(MemStore())
        g.cap = 5000
        assertEquals(990, g.cap)
        assertEquals(990, GoogleUsageGuard.HARD_CAP)
    }

    @Test fun countResetsInANewMonth() {
        var t = 1_700_000_000_000L
        val store = MemStore()
        val g = GoogleUsageGuard(store, now = { t })
        g.cap = 2
        g.tryConsume(); g.tryConsume()
        assertFalse(g.tryConsume())
        t += 40L * 24 * 3600 * 1000
        assertEquals(0, g.used())
        assertTrue(g.tryConsume())
    }

    private fun geocoder(fetch: (String, Map<String, String>) -> String, store: MemStore = MemStore()): GoogleGeocoder {
        val gc = GoogleGeocoder(store, "com.kitt.hud.v2", { "DE:F0:EC" }, fetch = fetch)
        gc.apiKey = "TESTKEY"; gc.enabled = true
        return gc
    }

    @Test fun lookupParsesAddressAndSendsAppRestrictionHeaders() {
        var seen: Map<String, String> = emptyMap()
        var seenUrl = ""
        val gc = geocoder({ u, h -> seenUrl = u; seen = h; okJson })
        val r = gc.lookup("123 Main St", null) as GoogleResult.Found
        assertEquals("123 Main St", r.places.single().name)
        assertEquals(34.07, r.places.single().lat, 1e-6)
        assertEquals("com.kitt.hud.v2", seen["X-Android-Package"])
        assertEquals("DEF0EC", seen["X-Android-Cert"])
        assertTrue(seenUrl.contains("key=TESTKEY"))
        assertEquals(989, r.remaining)
    }

    @Test fun neverCallsGoogleWhenNotConfiguredOrOverCap() {
        var calls = 0
        val store = MemStore()
        val off = GoogleGeocoder(store, "p", { null }, fetch = { _, _ -> calls++; okJson })
        assertTrue(off.lookup("123 Main St", null) is GoogleResult.NotConfigured)
        assertEquals(0, calls)

        val gc = geocoder({ _, _ -> calls++; okJson }, store)
        gc.guard.cap = 1
        assertTrue(gc.lookup("123 Main St", null) is GoogleResult.Found)
        assertTrue(gc.lookup("123 Main St", null) is GoogleResult.CapReached)
        assertEquals(1, calls)
    }

    @Test fun errorsAreReportedAndStillCounted() {
        val gc = geocoder({ _, _ -> """{"status":"REQUEST_DENIED","error_message":"API key not valid"}""" })
        val r = gc.lookup("123 Main St", null) as GoogleResult.Error
        assertTrue(r.message.contains("denied"))
        assertEquals(1, gc.guard.used())
    }

    @Test fun zeroResultsIsNotAnError() {
        val gc = geocoder({ _, _ -> """{"status":"ZERO_RESULTS","results":[]}""" })
        assertTrue((gc.lookup("zzzz qqqq", null) as GoogleResult.Found).places.isEmpty())
    }
}
