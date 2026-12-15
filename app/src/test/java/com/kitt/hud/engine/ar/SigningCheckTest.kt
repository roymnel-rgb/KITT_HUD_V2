package com.kitt.hud.engine.ar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SigningCheckTest {
    @Test fun normalizeIgnoresCaseAndColons() {
        assertEquals("DEF0EC54", SigningCheck.normalize("de:f0:ec:54"))
    }

    @Test fun matchesRegisteredInAnyFormat() {
        val raw = SigningCheck.REGISTERED_SHA1.replace(":", "").lowercase()
        assertTrue(SigningCheck.matches(raw, SigningCheck.REGISTERED_SHA1))
    }

    @Test fun mismatchAndNullRejected() {
        assertFalse(SigningCheck.matches("AA:BB", SigningCheck.REGISTERED_SHA1))
        assertFalse(SigningCheck.matches(null, SigningCheck.REGISTERED_SHA1))
        assertFalse(SigningCheck.matches("", ""))
    }

    @Test fun hexFormatsColonSeparatedUppercase() {
        assertEquals("00:0F:FF", SigningCheck.hex(byteArrayOf(0, 15, -1)))
    }

    @Test fun sha1OfKnownInput() {
        // SHA-1("abc")
        assertEquals("A9:99:3E:36:47:06:81:6A:BA:3E:25:71:78:50:C2:6C:9C:D0:D8:9D", SigningCheck.sha1Of("abc".toByteArray()))
    }

    @Test fun registeredFingerprintIsWellFormed() {
        assertEquals(20, SigningCheck.REGISTERED_SHA1.split(":").size)
    }
}
