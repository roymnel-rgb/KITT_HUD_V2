package com.kitt.hud.engine.map

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MapTileSourcesTest {
    @Test fun noKeyMeansOpenStreetMapOnly() {
        val s = MapTileSources.sources(12, 1, 2, "  ")
        assertEquals(listOf("osm"), s.map { it.id })
        assertTrue(s.none { it.url.contains("cartocdn") })
    }

    @Test fun keyGivesDarkCartoFirstWithKeyParameter() {
        val s = MapTileSources.sources(12, 1, 2, "abc-123_X")
        assertEquals("https://basemaps.cartocdn.com/rastertiles/dark_all/12/1/2.png?key=abc-123_X", s[0].url)
        assertEquals("osm", s[1].id)
    }

    @Test fun pastedUrlOrQuotesAreCleaned() {
        assertEquals("K3Y", MapTileSources.cleanKey("https://basemaps.cartocdn.com/rastertiles/voyager/{z}/{x}/{y}.png?key=K3Y&x=1"))
        assertEquals("K3Y", MapTileSources.cleanKey(" \"K3Y\" "))
    }

    @Test fun cacheIdDiffersPerKey() {
        assertTrue(MapTileSources.cartoId("a") != MapTileSources.cartoId("b"))
    }
}
