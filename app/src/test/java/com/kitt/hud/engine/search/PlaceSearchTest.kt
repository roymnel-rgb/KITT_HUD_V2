package com.kitt.hud.engine.search

import com.kitt.hud.engine.route.LatLng
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaceSearchTest {

    private val photon = """
    {"features":[
     {"geometry":{"coordinates":[-85.0766,33.5973],"type":"Point"},
      "properties":{"name":"Shell","street":"Maple Street","housenumber":"12","city":"Carrollton","state":"Georgia","country":"United States","osm_key":"amenity","osm_value":"fuel"}},
     {"geometry":{"coordinates":[-85.08,33.6],"type":"Point"},
      "properties":{"street":"Oak Avenue","housenumber":"5","city":"Carrollton","state":"Georgia","osm_key":"building","osm_value":"house","type":"house"}},
     {"geometry":{"coordinates":[-85.0766,33.5973],"type":"Point"},
      "properties":{"name":"Shell","street":"Maple Street","housenumber":"12","city":"Carrollton","state":"Georgia","country":"United States","osm_key":"amenity","osm_value":"fuel"}},
     {"geometry":{"coordinates":[1.0],"type":"Point"},"properties":{"name":"Broken"}}
    ]}"""

    @Test fun parsesPoisAddressesAndSkipsDuplicatesAndBrokenRows() {
        val places = PhotonParser.parse(photon)
        assertEquals(2, places.size)
        assertEquals("Shell", places[0].name)
        assertEquals(PlaceKind.FUEL, places[0].kind)
        assertEquals(33.5973, places[0].lat, 1e-6)
        assertEquals(-85.0766, places[0].lng, 1e-6)
        assertEquals("12 Maple Street, Carrollton, Georgia, United States", places[0].subtitle)
        assertEquals("5 Oak Avenue", places[1].name)
        assertEquals(PlaceKind.ADDRESS, places[1].kind)
    }

    @Test fun searchBuildsUrlWithBiasAndEncodesQuery() {
        var seen = ""
        val repo = PlaceSearchRepository(fetch = { seen = it; photon })
        val res = repo.search("12 Maple St", LatLng(33.5, -85.0))
        assertTrue(res is SearchResult.Found)
        assertTrue(seen.contains("q=12+Maple+St"))
        assertTrue(seen.contains("lat=33.5"))
        assertTrue(seen.contains("lon=-85.0"))
    }

    @Test fun shortQueryDoesNotHitNetwork() {
        var calls = 0
        val repo = PlaceSearchRepository(fetch = { calls++; photon })
        repo.search("a", null)
        assertEquals(0, calls)
    }

    @Test fun networkFailureReportsUnavailable() {
        val repo = PlaceSearchRepository(fetch = { throw java.io.IOException("no route to host") })
        assertTrue(repo.search("coffee", null) is SearchResult.Unavailable)
    }

    private class MemStore : KeyValueStore {
        val m = HashMap<String, String>()
        override fun get(key: String) = m[key]
        override fun put(key: String, value: String) { m[key] = value }
    }

    @Test fun historyKeepsRecentsDedupedAndFiltersOffline() {
        val h = PlaceHistory(MemStore(), maxRecents = 3)
        val a = Place("Home", "1 Main St", 33.0, -85.0)
        val b = Place("Gym", "2 Side St", 33.1, -85.1)
        h.addRecent(a); h.addRecent(b); h.addRecent(a)
        assertEquals(listOf("Home", "Gym"), h.recents().map { it.name })
        assertEquals(listOf("Gym"), h.filter("side").map { it.name })
        h.addRecent(Place("C", "", 1.0, 1.0)); h.addRecent(Place("D", "", 2.0, 2.0))
        assertEquals(3, h.recents().size)
    }

    @Test fun savedPlacesToggle() {
        val h = PlaceHistory(MemStore())
        val p = Place("Work", "9 Industrial Rd", 33.2, -85.2, PlaceKind.OTHER)
        assertFalse(h.isSaved(p))
        h.toggleSaved(p)
        assertTrue(h.isSaved(p))
        assertEquals("Work", h.saved().first().name)
        h.toggleSaved(p)
        assertFalse(h.isSaved(p))
    }
}
