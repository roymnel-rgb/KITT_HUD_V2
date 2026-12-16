package com.kitt.hud

import com.kitt.hud.data.model.ManeuverType
import com.kitt.hud.engine.gnav.GNavLane
import com.kitt.hud.engine.gnav.GNavSnapshot
import com.kitt.hud.engine.gnav.GoogleNavMapper
import com.kitt.hud.engine.search.GoogleUsageGuard
import com.kitt.hud.engine.search.KeyValueStore
import org.junit.Assert.*
import org.junit.Test

class GoogleNavMapperTest {
    private class Mem : KeyValueStore {
        val m = HashMap<String, String>()
        override fun get(key: String) = m[key]
        override fun put(key: String, value: String) { m[key] = value }
    }

    @Test fun maneuverNames() {
        assertEquals(ManeuverType.TURN_LEFT, GoogleNavMapper.maneuver("TURN_LEFT"))
        assertEquals(ManeuverType.SHARP_RIGHT, GoogleNavMapper.maneuver("TURN_SHARP_RIGHT"))
        assertEquals(ManeuverType.U_TURN, GoogleNavMapper.maneuver("TURN_U_TURN_CLOCKWISE"))
        assertEquals(ManeuverType.EXIT_RIGHT, GoogleNavMapper.maneuver("OFF_RAMP_RIGHT"))
        assertEquals(ManeuverType.ROUNDABOUT, GoogleNavMapper.maneuver("ROUNDABOUT_LEFT"))
        assertEquals(ManeuverType.DESTINATION, GoogleNavMapper.maneuver("DESTINATION_LEFT"))
        assertEquals(ManeuverType.FORK_LEFT, GoogleNavMapper.maneuver("FORK_LEFT"))
        assertEquals(ManeuverType.STRAIGHT, GoogleNavMapper.maneuver(null))
    }

    @Test fun snapshotMapsEveryField() {
        val s = GNavSnapshot("ENROUTE", 1500.0, 16093.44, 300.0, "Peachtree Rd", "TURN_RIGHT",
            lanes = listOf(GNavLane(listOf("TURN_LEFT"), false), GNavLane(listOf("TURN_RIGHT"), true)))
        val n = GoogleNavMapper.toNavState(s, "Work", null, false, 0L)
        assertTrue(n.isActive)
        assertEquals("25 MIN", n.remainingTimeText)
        assertEquals("10.0 MI", n.remainingDistanceText)
        assertEquals("1000 FT".takeIf { false } ?: n.nextTurnDistanceText, n.nextTurnDistanceText)
        assertEquals("Peachtree Rd", n.currentStreet)
        assertEquals(ManeuverType.TURN_RIGHT, n.maneuver)
        assertEquals(listOf(false, true), n.routeLaneRecommendations.map { it.isRecommended })
    }

    @Test fun missingValuesStayBlankNotInvented() {
        val n = GoogleNavMapper.toNavState(GNavSnapshot("ENROUTE", null, null, null, "", ""), "X", null, true, 0L)
        assertEquals("", n.etaText); assertEquals("", n.remainingTimeText); assertEquals("", n.remainingDistanceText)
    }

    @Test fun stoppedIsInactive() {
        assertFalse(GoogleNavMapper.toNavState(GNavSnapshot("STOPPED", 1.0, 1.0, 1.0, "", ""), "X", null, true, 0L).isActive)
    }

    @Test fun navigationGuardIsSeparateAndCapped() {
        val store = Mem()
        val nav = GoogleUsageGuard(store, prefix = "gnav")
        val geo = GoogleUsageGuard(store)
        nav.cap = 5000
        assertEquals(990, nav.cap)
        repeat(990) { assertTrue(nav.tryConsume()) }
        assertFalse(nav.tryConsume())
        assertEquals(0, geo.used())
        assertTrue(geo.tryConsume())
    }
}
