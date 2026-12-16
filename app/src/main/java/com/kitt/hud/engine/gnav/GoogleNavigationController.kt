package com.kitt.hud.engine.gnav

import android.app.Activity
import android.app.Application
import com.google.android.gms.maps.model.LatLng as GmsLatLng
import com.google.android.libraries.navigation.NavigationApi
import com.google.android.libraries.navigation.Navigator
import com.google.android.libraries.navigation.Waypoint
import com.kitt.hud.data.model.ManeuverType
import com.kitt.hud.data.model.NavState
import com.kitt.hud.engine.route.LatLng
import com.kitt.hud.engine.route.NavSession
import com.kitt.hud.engine.route.NavStatus
import com.kitt.hud.engine.route.Route
import com.kitt.hud.engine.route.RouteManeuver
import com.kitt.hud.engine.route.RouteTracker
import com.kitt.hud.engine.search.GoogleUsageGuard
import com.kitt.hud.engine.search.KeyValueStore
import com.kitt.hud.engine.search.Place
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.lang.ref.WeakReference

/**
 * Routing and guidance by Google's Navigation SDK, so ETA, distance left, time left, the next maneuver
 * and lane guidance come from the same engine Google Maps uses (including live traffic).
 *
 * Billing safety: one destination request is reserved from [guard] (hard cap 990 a month) right before
 * Google is asked for a route. Starting guidance and rerouting are free. Statuses Google documents as
 * not billable give the reservation back. The API key is typed on the phone and never lives in source.
 */
class GoogleNavigationController(
    private val app: Application,
    private val store: KeyValueStore,
    val guard: GoogleUsageGuard,
    private val scope: CoroutineScope,
    private val clockMs: () -> Long = System::currentTimeMillis
) {
    private val _session = MutableStateFlow(NavSession())
    val session: StateFlow<NavSession> = _session.asStateFlow()
    private val _navState = MutableStateFlow(NavState())
    val navState: StateFlow<NavState> = _navState.asStateFlow()

    @Volatile var metric: Boolean = false
    private var activityRef: WeakReference<Activity>? = null
    private var navigator: Navigator? = null
    private var tracker: RouteTracker? = null
    private var feedJob: Job? = null
    private var arrivalListener: Navigator.ArrivalListener? = null

    /** The same key the optional Google address search uses (enable both APIs on it). */
    var apiKey: String
        get() = store.get("g_key").orEmpty()
        set(v) = store.put("g_key", v.trim())

    fun attachActivity(a: Activity?) { activityRef = a?.let { WeakReference(it) } }

    /** Asks Google for a route to [destination] (one billable request) and shows it as a preview. */
    fun preview(destination: Place) {
        val activity = activityRef?.get()
        stopInternal(keepSession = false)
        if (apiKey.isBlank()) return fail(destination, "ADD GOOGLE API KEY (GOOGLE SETUP)")
        if (guard.remaining() <= 0) return fail(destination, "NAVIGATION CAP ${guard.cap}/MONTH REACHED")
        if (activity == null) return fail(destination, "APP NOT READY, TRY AGAIN")
        _session.value = NavSession(NavStatus.CALCULATING, destination, message = "CALCULATING ROUTE")
        NavigationApi.setApiKey(apiKey)
        if (!NavigationApi.areTermsAccepted(app)) {
            NavigationApi.showTermsAndConditionsDialog(activity, "K.I.T.T. HUD") { accepted ->
                if (accepted) getNavigatorThenRoute(destination) else fail(destination, "GOOGLE NAVIGATION TERMS DECLINED")
            }
        } else getNavigatorThenRoute(destination)
    }

    private fun getNavigatorThenRoute(destination: Place) {
        NavigationApi.getNavigator(app, object : NavigationApi.NavigatorListener {
            override fun onNavigatorReady(nav: Navigator) {
                navigator = nav
                requestRoute(nav, destination)
            }
            override fun onError(errorCode: Int) {
                fail(destination, when (errorCode) {
                    NavigationApi.ErrorCode.NOT_AUTHORIZED -> "GOOGLE KEY NOT AUTHORISED (ENABLE NAVIGATION SDK, BILLING)"
                    NavigationApi.ErrorCode.TERMS_NOT_ACCEPTED -> "ACCEPT GOOGLE NAVIGATION TERMS"
                    NavigationApi.ErrorCode.NETWORK_ERROR -> "NO NETWORK"
                    NavigationApi.ErrorCode.LOCATION_PERMISSION_MISSING -> "LOCATION PERMISSION MISSING"
                    else -> "NAVIGATION ERROR $errorCode"
                })
            }
        })
    }

    private fun requestRoute(nav: Navigator, destination: Place) {
        if (!guard.tryConsume()) return fail(destination, "NAVIGATION CAP ${guard.cap}/MONTH REACHED")
        val wp = Waypoint.builder().setLatLng(destination.latLng.lat, destination.latLng.lng)
            .setTitle(destination.name).build()
        nav.setDestination(wp).setOnResultListener { status ->
            when (status) {
                Navigator.RouteStatus.OK -> {
                    val route = buildRoute(nav, destination)
                    tracker = route?.let { RouteTracker(it) }
                    _session.value = NavSession(NavStatus.PREVIEW, destination, route,
                        message = if (route == null) "WAITING FOR ROUTE LINE FROM GOOGLE" else "")
                    if (route == null) retryRouteLine(nav, destination)
                }
                else -> {
                    if (status in NOT_BILLED) guard.refund()
                    fail(destination, "ROUTE FAILED: $status")
                }
            }
        }
    }

    /** The SDK sometimes has no route polyline right after the request; keep asking for a few seconds. */
    private fun retryRouteLine(nav: Navigator, destination: Place) {
        scope.launch {
            repeat(20) {
                kotlinx.coroutines.delay(500)
                val cur = _session.value
                if (cur.route != null || cur.destination != destination ||
                    cur.status !in setOf(NavStatus.PREVIEW, NavStatus.NAVIGATING, NavStatus.REROUTING)) return@launch
                val r = buildRoute(nav, destination)
                if (r != null) {
                    tracker = RouteTracker(r)
                    _session.value = cur.copy(route = r, message = "")
                    return@launch
                }
            }
            val cur = _session.value
            if (cur.route == null) _session.value = cur.copy(message = "GOOGLE GAVE NO ROUTE LINE - AR ARROWS UNAVAILABLE")
        }
    }

    /** Begins Google's guidance (free) and starts mirroring its live data onto the HUD. */
    fun start() {
        val s = _session.value
        val nav = navigator ?: return
        if (s.status != NavStatus.PREVIEW) return
        nav.setAudioGuidance(Navigator.AudioGuidance.VOICE_ALERTS_AND_GUIDANCE)
        nav.registerServiceForNavUpdates(app.packageName, GNavFeedService::class.java.name, 3)
        arrivalListener = Navigator.ArrivalListener {
            if (it.isFinalDestination) {
                _session.value = _session.value.copy(status = NavStatus.ARRIVED, message = "YOU HAVE ARRIVED")
            } else nav.continueToNextDestination()
        }.also { nav.addArrivalListener(it) }
        GoogleNavBus.publish(null)
        nav.startGuidance()
        _session.value = s.copy(status = NavStatus.NAVIGATING, message = "")
        feedJob = scope.launch {
            GoogleNavBus.snapshot.collect { snap ->
                if (snap != null) onSnapshot(nav, snap)
            }
        }
    }

    private fun onSnapshot(nav: Navigator, snap: GNavSnapshot) {
        val cur = _session.value
        if (cur.status != NavStatus.NAVIGATING && cur.status != NavStatus.REROUTING && cur.status != NavStatus.ARRIVED) return
        var route = cur.route
        if (snap.routeChanged || route == null) {
            route = buildRoute(nav, cur.destination) ?: route
            tracker = route?.let { RouteTracker(it) }
        }
        val status = when {
            cur.status == NavStatus.ARRIVED -> NavStatus.ARRIVED
            snap.state == "REROUTING" -> NavStatus.REROUTING
            else -> NavStatus.NAVIGATING
        }
        _session.value = cur.copy(status = status, route = route, message = if (status == NavStatus.REROUTING) "REROUTING" else cur.message.takeIf { status == NavStatus.ARRIVED }.orEmpty())
        _navState.value = GoogleNavMapper.toNavState(snap, cur.destination?.name.orEmpty(), cur.destination?.latLng, metric, clockMs())
    }

    /** GPS fixes only drive the AR chevrons (snapping to Google's polyline); every number comes from Google. */
    fun onLocation(position: LatLng, accuracyM: Double, headingDeg: Double?) {
        val s = _session.value
        val t = tracker ?: return
        if (s.status != NavStatus.NAVIGATING && s.status != NavStatus.REROUTING) return
        _session.value = s.copy(progress = t.update(position, accuracyM, headingDeg))
    }

    fun stop() = stopInternal(keepSession = false)

    private fun stopInternal(keepSession: Boolean) {
        feedJob?.cancel(); feedJob = null
        navigator?.let { nav ->
            runCatching {
                arrivalListener?.let { nav.removeArrivalListener(it) }
                nav.stopGuidance()
                nav.clearDestinations()
                nav.unregisterServiceForNavUpdates()
            }
        }
        arrivalListener = null
        tracker = null
        GoogleNavBus.publish(null)
        if (!keepSession) { _session.value = NavSession(); _navState.value = NavState() }
    }

    private fun fail(destination: Place, message: String) {
        _session.value = NavSession(NavStatus.ERROR, destination, message = message)
    }

    private fun buildRoute(nav: Navigator, destination: Place?): Route? {
        val pts = runCatching {
            nav.routeSegments.flatMap { seg -> seg.latLngs.map { toLocal(it) } }
        }.getOrDefault(emptyList())
        if (pts.size < 2) return null
        return polylineRoute(pts, nav.currentTimeAndDistance?.let { it.seconds.toDouble() } ?: 0.0, destination?.name.orEmpty())
    }

    private fun toLocal(p: GmsLatLng) = LatLng(p.latitude, p.longitude)

    companion object {
        private val NOT_BILLED = setOf(
            Navigator.RouteStatus.NETWORK_ERROR, Navigator.RouteStatus.QUOTA_CHECK_FAILED,
            Navigator.RouteStatus.LOCATION_DISABLED, Navigator.RouteStatus.LOCATION_UNKNOWN,
            Navigator.RouteStatus.WAYPOINT_ERROR, Navigator.RouteStatus.DUPLICATE_WAYPOINTS_ERROR
        )

        /** A Google polyline wrapped as a [Route] so the existing AR tracker and map drawing can use it. */
        fun polylineRoute(points: List<LatLng>, timeSec: Double, destinationName: String): Route {
            val len = points.zipWithNext().sumOf { (a, b) -> com.kitt.hud.engine.route.GeoMath.distanceM(a, b) }
            val end = RouteManeuver(
                type = ManeuverType.DESTINATION, instruction = "", streetName = "",
                lengthM = len, timeSec = timeSec, beginShapeIndex = 0, endShapeIndex = points.size - 1
            )
            return Route(points, listOf(end), len, timeSec, destinationName)
        }
    }
}
