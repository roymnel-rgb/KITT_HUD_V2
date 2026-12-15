package com.kitt.hud.engine.route

import com.kitt.hud.engine.search.Place
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NavigationControllerTest {
    private val pts = listOf(
        LatLng(40.0000, -74.0000), LatLng(40.0010, -74.0000), LatLng(40.0020, -74.0000),
        LatLng(40.0020, -73.9990), LatLng(40.0020, -73.9980)
    )
    private val response = """
    {"trip":{"units":"kilometers","legs":[{"shape":"${Polyline.encode(pts)}","summary":{"length":0.33,"time":60},
     "maneuvers":[
      {"type":1,"instruction":"Drive north.","street_names":["Main Street"],"length":0.222,"time":40,"begin_shape_index":0,"end_shape_index":2},
      {"type":10,"instruction":"Turn right.","street_names":["Oak Avenue"],"length":0.222,"time":20,"begin_shape_index":2,"end_shape_index":4},
      {"type":4,"instruction":"Arrived.","street_names":[],"length":0,"time":0,"begin_shape_index":4,"end_shape_index":4}]}]}}"""

    private class FakeGateway(val route: String, var calls: Int = 0) : ValhallaGateway {
        override val isReady = true
        override fun route(requestJson: String): String { calls++; return route }
        override fun traceAttributes(requestJson: String) = """{"edges":[]}"""
    }

    private fun controller(gw: FakeGateway, now: () -> Long = { 0L }) =
        OfflineNavigationController(
            scope = CoroutineScope(Dispatchers.Unconfined),
            routerProvider = { OfflineRouter(gw) },
            workDispatcher = Dispatchers.Unconfined,
            clockMs = now,
            minRerouteGapMs = 0L
        )

    private val dest = Place("Home", "", 40.0020, -73.9980)

    @Test fun previewThenStartThenArrive() {
        val c = controller(FakeGateway(response))
        c.preview(pts[0], dest)
        assertEquals(NavStatus.PREVIEW, c.session.value.status)
        c.start()
        assertEquals(NavStatus.NAVIGATING, c.session.value.status)
        c.onLocation(LatLng(40.0005, -74.0), 5.0, 0.0)
        assertTrue(c.navState.value.isActive)
        assertEquals("Main Street", c.navState.value.currentStreet)
        c.onLocation(LatLng(40.0020, -73.9980), 5.0, 90.0)
        assertEquals(NavStatus.ARRIVED, c.session.value.status)
    }

    @Test fun reroutesAfterRepeatedOffRouteFixes() {
        val gw = FakeGateway(response)
        val c = controller(gw)
        c.preview(pts[0], dest); c.start()
        val callsAfterPreview = gw.calls
        val off = LatLng(40.0010, -74.0012)
        repeat(3) { c.onLocation(off, 5.0, 0.0) }
        assertTrue(gw.calls > callsAfterPreview)
        assertEquals(NavStatus.NAVIGATING, c.session.value.status)
    }

    @Test fun missingMapDataIsAnHonestError() {
        val c = OfflineNavigationController(CoroutineScope(Dispatchers.Unconfined), { null }, Dispatchers.Unconfined)
        c.preview(pts[0], dest)
        assertEquals(NavStatus.ERROR, c.session.value.status)
        assertEquals("OFFLINE MAP DATA NOT INSTALLED", c.session.value.message)
    }

    @Test fun stopClearsEverything() {
        val c = controller(FakeGateway(response))
        c.preview(pts[0], dest); c.start(); c.stop()
        assertEquals(NavStatus.IDLE, c.session.value.status)
        assertTrue(!c.navState.value.isActive)
    }
}
