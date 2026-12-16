package com.kitt.hud.engine.ar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ArRecordSizeTest {
    @Test fun longEdgeIsCappedAndEven() {
        val (w, h) = ArRecordSize.fit(2340, 1080)
        assertEquals(1920, w)
        assertTrue(h % 2 == 0)
        assertEquals(886, h)
    }

    @Test fun smallViewIsNotUpscaled() {
        assertEquals(1280 to 720, ArRecordSize.fit(1280, 720))
    }

    @Test fun oddSizesBecomeEven() {
        val (w, h) = ArRecordSize.fit(1001, 501)
        assertTrue(w % 2 == 0 && h % 2 == 0)
    }

    @Test fun bitrateIsClamped() {
        assertEquals(4_000_000, ArRecordSize.bitrate(320, 240))
        assertEquals(12_000_000, ArRecordSize.bitrate(3840, 2160))
    }
}
