package com.kitt.hud

import com.kitt.hud.ui.components.charToKittSegmentMask
import com.kitt.hud.ui.components.charToSegmentMask
import org.junit.Assert.assertEquals
import org.junit.Test

class KittSegmentGlyphTest {
    private val a = 1; private val b = 2; private val c = 4; private val d = 8
    private val e = 16; private val f = 32; private val g = 64

    @Test fun nineHasNoBottomOrLowerLeftSegment() {
        assertEquals(a or b or c or f or g, charToKittSegmentMask('9'))
    }

    @Test fun sixHasNoTopOrUpperRightSegment() {
        assertEquals(c or d or e or f or g, charToKittSegmentMask('6'))
    }

    @Test fun otherDigitsUnchanged() {
        for (ch in "012345 78-") assertEquals(charToSegmentMask(ch), charToKittSegmentMask(ch))
    }
}
