package com.kitt.hud.engine.route

/**
 * The only seam between the app and the native Valhalla engine: JSON in, JSON out. A native
 * binding implements this; tests use a fake. Calls are blocking and must run off the main thread.
 */
interface ValhallaGateway {
    /** True when routing tiles are installed and the engine is ready. */
    val isReady: Boolean

    /** Valhalla /route request JSON -> response JSON. */
    fun route(requestJson: String): String

    /** Valhalla /trace_attributes request JSON -> response JSON. */
    fun traceAttributes(requestJson: String): String
}

sealed interface RouteResult {
    data class Success(val route: Route, val edges: List<EdgeLaneData>) : RouteResult
    data class Failure(val reason: String) : RouteResult
}

/** Computes routes offline through a [ValhallaGateway]; lane data failure never fails the route. */
class OfflineRouter(private val gateway: ValhallaGateway) {

    fun calculate(origin: LatLng, destination: LatLng, destinationName: String = "", headingDeg: Double? = null, metric: Boolean = true): RouteResult {
        if (!gateway.isReady) return RouteResult.Failure("OFFLINE MAP DATA NOT INSTALLED")
        val route = try {
            ValhallaProtocol.parseRoute(
                gateway.route(ValhallaProtocol.routeRequest(origin, destination, headingDeg, metric = metric)),
                destinationName
            )
        } catch (e: Exception) {
            return RouteResult.Failure(e.message ?: "ROUTE FAILED")
        }
        val edges = try {
            ValhallaProtocol.parseEdges(gateway.traceAttributes(ValhallaProtocol.traceAttributesRequest(route.shape)))
        } catch (_: Exception) {
            emptyList()
        }
        return RouteResult.Success(ValhallaProtocol.attachLanes(route, edges), edges)
    }
}
