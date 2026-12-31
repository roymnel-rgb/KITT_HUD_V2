package com.kitt.hud

import com.kitt.hud.engine.search.MapsShareParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Share-from-Google-Maps handoff parsing: links Maps actually shares, in their many shapes. */
class MapsShareParserTest {

    @Test
    fun placeUrl_nameAndCoords() {
        val p = MapsShareParser.parse(
            "https://www.google.com/maps/place/Cedar+Village/@33.5800,-85.0700,17z/data=!3m1!4b1"
        )
        assertNotNull(p)
        assertEquals("Cedar Village", p!!.name)
        assertEquals(33.58, p.lat!!, 1e-9)
        assertEquals(-85.07, p.lng!!, 1e-9)
    }

    @Test
    fun dataCoords_beatViewportCoords() {
        // !3d/!4d is the place itself; @ is only where the map was centred.
        val p = MapsShareParser.parse(
            "https://www.google.com/maps/place/Shop/@33.5000,-85.0000,15z/data=!4m6!3d33.5812!4d-85.0712"
        )
        assertEquals(33.5812, p!!.lat!!, 1e-9)
        assertEquals(-85.0712, p.lng!!, 1e-9)
    }

    @Test
    fun sharedText_nameFromFirstLine() {
        val p = MapsShareParser.parse(
            "Pugmire Ford\n101 Ford Dr, Carrollton, GA\nhttps://maps.app.goo.gl/abc123XYZ"
        )
        assertNotNull(p)
        assertEquals("Pugmire Ford", p!!.name)
        assertTrue("short link alone has no coords; name becomes the query", p.query != null)
    }

    @Test
    fun directionsUrl_destinationCoords() {
        val p = MapsShareParser.parse(
            "https://www.google.com/maps/dir/?api=1&destination=33.5800,-85.0700&travelmode=driving"
        )
        assertEquals(33.58, p!!.lat!!, 1e-9)
        assertEquals(-85.07, p.lng!!, 1e-9)
    }

    @Test
    fun searchUrl_queryText() {
        val p = MapsShareParser.parse(
            "https://www.google.com/maps/search/?api=1&query=250+Cedar+Heights+Rd+Carrollton+GA"
        )
        assertEquals("250 Cedar Heights Rd Carrollton GA", p!!.query)
    }

    @Test
    fun geoUri_coordsAndLabel() {
        val p = MapsShareParser.parse("geo:33.5800,-85.0700?q=Cedar+Village")
        assertEquals(33.58, p!!.lat!!, 1e-9)
        assertEquals(-85.07, p.lng!!, 1e-9)
    }

    @Test
    fun geoZeroZero_fallsBackToQuery() {
        val p = MapsShareParser.parse("geo:0,0?q=250+Cedar+Heights+Rd")
        assertEquals("250 Cedar Heights Rd", p!!.query)
        assertNull(p.lat)
    }

    @Test
    fun shortLink_detected() {
        assertTrue(MapsShareParser.isShortLink("https://maps.app.goo.gl/abc123"))
        assertTrue(!MapsShareParser.isShortLink("https://www.google.com/maps/place/X/@1.0,2.0"))
    }

    @Test
    fun blank_isNull() {
        assertNull(MapsShareParser.parse("   "))
    }
}
