package com.kitt.hud.engine.route

import com.kitt.hud.engine.search.Place

enum class NavStatus { IDLE, CALCULATING, PREVIEW, NAVIGATING, REROUTING, ARRIVED, ERROR }

data class NavSession(
    val status: NavStatus = NavStatus.IDLE,
    val destination: Place? = null,
    val route: Route? = null,
    val progress: RouteProgress? = null,
    val speedLimitKmh: Int? = null,
    val message: String = ""
)
