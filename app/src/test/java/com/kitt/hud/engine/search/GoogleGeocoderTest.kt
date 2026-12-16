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

    private fun geocoder(
        fetch: (String, Map<String, String>) -> String,
        store: MemStore = MemStore(),
        post: (String, Map<String, String>, String) -> String = { _, _, _ -> "{}" }
    ): GoogleGeocoder {
        val gc = GoogleGeocoder(store, "com.kitt.hud.v2", { "DE:F0:EC" }, fetch = fetch, post = post)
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

    private val placesJson = """{"places":[{"id":"x","displayName":{"text":"Publix Super Market at Peachtree Crossing","languageCode":"en"},
        "formattedAddress":"1 Main St, Peachtree City, GA 30269, USA","location":{"latitude":33.39,"longitude":-84.6}}]}"""

    @Test fun placesTextSearchFindsBusinessesWithBasicFieldsOnly() {
        var url = ""; var headers: Map<String, String> = emptyMap(); var body = ""
        var geocodeCalls = 0
        val gc = geocoder({ _, _ -> geocodeCalls++; okJson }, post = { u, h, b -> url = u; headers = h; body = b; placesJson })
        val r = gc.lookup("publix peachtree city", com.kitt.hud.engine.route.LatLng(33.4, -84.6)) as GoogleResult.Found
        assertEquals("Publix Super Market at Peachtree Crossing", r.places.single().name)
        assertEquals("1 Main St, Peachtree City, GA 30269, USA", r.places.single().subtitle)
        assertEquals(33.39, r.places.single().lat, 1e-6)
        assertTrue(url.endsWith("places:searchText"))
        assertEquals("TESTKEY", headers["X-Goog-Api-Key"])
        assertEquals("places.id,places.displayName,places.formattedAddress,places.location", headers["X-Goog-FieldMask"])
        assertEquals("com.kitt.hud.v2", headers["X-Android-Package"])
        assertTrue(body.contains("\"textQuery\":\"publix peachtree city\""))
        assertTrue(body.contains("locationBias"))
        assertEquals(0, geocodeCalls)           // Geocoding is not used (or counted) when Places answers
        assertEquals(1, gc.placesGuard.used())
        assertEquals(0, gc.guard.used())
    }

    @Test fun placesErrorFallsBackToGeocodingAndCountsPlaces() {
        val gc = geocoder({ _, _ -> okJson }, post = { _, _, _ -> """{"error":{"code":403,"message":"Places API (New) has not been used","status":"PERMISSION_DENIED"}}""" })
        val r = gc.lookup("123 Main St", null) as GoogleResult.Found
        assertEquals("123 Main St", r.places.single().name)
        assertEquals(1, gc.placesGuard.used())
        assertEquals(1, gc.guard.used())
    }

    @Test fun placesErrorIsShownWhenGeocodingFindsNothingToo() {
        val gc = geocoder({ _, _ -> """{"status":"ZERO_RESULTS","results":[]}""" },
            post = { _, _, _ -> """{"error":{"code":403,"message":"Places API (New) has not been used","status":"PERMISSION_DENIED"}}""" })
        val r = gc.lookup("zzzz qqqq", null) as GoogleResult.Error
        assertTrue(r.message.contains("Places"))
    }

    @Test fun placesCapIsSeparateAndNeverExceeds4900() {
        val gc = geocoder({ _, _ -> okJson }, post = { _, _, _ -> placesJson })
        gc.placesGuard.cap = 100000
        assertEquals(4900, gc.placesGuard.cap)
        gc.placesGuard.cap = 1
        assertTrue(gc.lookup("publix", null) is GoogleResult.Found)
        // Places cap reached: falls through to Geocoding rather than calling Places again.
        var posts = 0
        val gc2 = geocoder({ _, _ -> okJson }, post = { _, _, _ -> posts++; placesJson })
        gc2.placesGuard.cap = 1
        gc2.lookup("a b c", null); gc2.lookup("a b c", null)
        assertEquals(1, posts)
    }
}
