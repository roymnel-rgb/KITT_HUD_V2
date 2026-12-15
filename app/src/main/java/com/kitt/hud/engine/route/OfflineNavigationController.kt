package com.kitt.hud.engine.route

import com.kitt.hud.data.model.NavState
import com.kitt.hud.engine.search.Place
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class NavStatus { IDLE, CALCULATING, PREVIEW, NAVIGATING, REROUTING, ARRIVED, ERROR }

data class NavSession(
    val status: NavStatus = NavStatus.IDLE,
    val destination: Place? = null,
    val route: Route? = null,
    val progress: RouteProgress? = null,
    val speedLimitKmh: Int? = null,
    val message: String = ""
)

/**
 * Owns the lifecycle of one offline trip: route preview, turn-by-turn tracking, automatic
 * reroute, arrival. Pure Kotlin; the router and clock are injected so it is JVM-testable.
 */
class OfflineNavigationController(
    private val scope: CoroutineScope,
    private val routerProvider: () -> OfflineRouter?,
    private val workDispatcher: CoroutineDispatcher,
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val minRerouteGapMs: Long = 6_000L
) {
    private val _session = MutableStateFlow(NavSession())
    val session: StateFlow<NavSession> = _session.asStateFlow()

    private val _navState = MutableStateFlow(NavState())
    /** Feeds the existing DRIVE screen / Porsche cluster banner. */
    val navState: StateFlow<NavState> = _navState.asStateFlow()

    @Volatile var metric: Boolean = true
    private var tracker: RouteTracker? = null
    private var edges: List<EdgeLaneData> = emptyList()
    private var job: Job? = null
    private var lastRerouteMs = 0L
    private var lastFix: Triple<LatLng, Double, Double?>? = null

    fun preview(origin: LatLng, destination: Place, headingDeg: Double? = null) {
        val router = routerProvider()
        job?.cancel()
        _session.value = NavSession(NavStatus.CALCULATING, destination, message = "CALCULATING ROUTE")
        if (router == null) {
            _session.value = NavSession(NavStatus.ERROR, destination, message = "OFFLINE MAP DATA NOT INSTALLED")
            return
        }
        job = scope.launch {
            val result = withContext(workDispatcher) { router.calculate(origin, destination.latLng, destination.name, headingDeg, metric) }
            when (result) {
                is RouteResult.Success -> {
                    edges = result.edges
                    tracker = RouteTracker(result.route)
                    _session.value = NavSession(NavStatus.PREVIEW, destination, result.route, null, null, "")
                }
                is RouteResult.Failure -> _session.value = NavSession(NavStatus.ERROR, destination, message = result.reason)
            }
        }
    }

    fun start() {
        val s = _session.value
        if (s.status != NavStatus.PREVIEW || s.route == null) return
        _session.value = s.copy(status = NavStatus.NAVIGATING)
        lastFix?.let { (p, acc, h) -> onLocation(p, acc, h) }
    }

    fun stop() {
        job?.cancel()
        tracker = null
        edges = emptyList()
        _session.value = NavSession()
        _navState.value = NavState()
    }

    fun onLocation(position: LatLng, accuracyM: Double, headingDeg: Double?) {
        lastFix = Triple(position, accuracyM, headingDeg)
        val s = _session.value
        val t = tracker ?: return
        val route = s.route ?: return
        if (s.status != NavStatus.NAVIGATING && s.status != NavStatus.REROUTING) return

        val p = t.update(position, accuracyM, headingDeg)
        val limit = ValhallaProtocol.speedLimitAt(edges, p.shapeIndex)
        if (p.arrived) {
            _session.value = s.copy(status = NavStatus.ARRIVED, progress = p, speedLimitKmh = limit, message = "YOU HAVE ARRIVED")
            _navState.value = NavStateMapper.toNavState(route, p, metric, clockMs())
            return
        }
        _session.value = s.copy(progress = p, speedLimitKmh = limit)
        _navState.value = NavStateMapper.toNavState(route, p, metric, clockMs())
        if (p.needsReroute) reroute(position, headingDeg)
    }

    private fun reroute(from: LatLng, heading: Double?) {
        val now = clockMs()
        val s = _session.value
        val dest = s.destination ?: return
        if (s.status == NavStatus.REROUTING || now - lastRerouteMs < minRerouteGapMs) return
        val router = routerProvider() ?: return
        lastRerouteMs = now
        _session.value = s.copy(status = NavStatus.REROUTING, message = "REROUTING")
        job = scope.launch {
            val result = withContext(workDispatcher) { router.calculate(from, dest.latLng, dest.name, heading, metric) }
            when (result) {
                is RouteResult.Success -> {
                    edges = result.edges
                    tracker = RouteTracker(result.route)
                    _session.value = NavSession(NavStatus.NAVIGATING, dest, result.route)
                }
                is RouteResult.Failure -> _session.value = _session.value.copy(status = NavStatus.NAVIGATING, message = result.reason)
            }
        }
    }
}
