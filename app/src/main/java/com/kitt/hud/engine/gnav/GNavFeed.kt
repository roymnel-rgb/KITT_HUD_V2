package com.kitt.hud.engine.gnav

import android.app.Service
import android.content.Intent
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import com.google.android.libraries.mapsplatform.turnbyturn.TurnByTurnManager
import com.google.android.libraries.mapsplatform.turnbyturn.model.LaneDirection
import com.google.android.libraries.mapsplatform.turnbyturn.model.Maneuver
import com.google.android.libraries.mapsplatform.turnbyturn.model.NavInfo
import com.google.android.libraries.mapsplatform.turnbyturn.model.NavState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Latest guidance data from Google's Navigation SDK (updated about once a second while guiding). */
object GoogleNavBus {
    private val _snapshot = MutableStateFlow<GNavSnapshot?>(null)
    val snapshot: StateFlow<GNavSnapshot?> = _snapshot.asStateFlow()
    fun publish(s: GNavSnapshot?) { _snapshot.value = s }
}

/** Turns the SDK's NavInfo into the plain [GNavSnapshot] (maneuver ints become their constant names). */
object GNavInfoConverter {
    private val maneuverNames: Map<Int, String> by lazy { constantNames(Maneuver::class.java) }
    private val shapeNames: Map<Int, String> by lazy { constantNames(LaneDirection.LaneShape::class.java) }
    private val stateNames = mapOf(
        NavState.ENROUTE to "ENROUTE", NavState.REROUTING to "REROUTING", NavState.STOPPED to "STOPPED"
    )

    private fun constantNames(c: Class<*>): Map<Int, String> =
        c.fields.filter { it.type == Int::class.javaPrimitiveType }.associate { it.getInt(null) to it.name }

    fun convert(info: NavInfo): GNavSnapshot {
        val step = info.currentStep
        val lanes = step?.lanes.orEmpty().map { lane ->
            val dirs = lane.laneDirections().orEmpty()
            GNavLane(
                dirs.map { shapeNames[it.laneShape()] ?: "UNKNOWN" },
                dirs.any { it.isRecommended() == true }
            )
        }
        val remaining = info.remainingSteps.orEmpty().firstOrNull()
        return GNavSnapshot(
            state = stateNames[info.navState] ?: "UNKNOWN",
            remainingSec = (info.timeToFinalDestinationSeconds ?: info.timeToDestinationSeconds)?.toDouble(),
            remainingM = (info.distanceToFinalDestinationMeters ?: info.distanceToDestinationMeters)?.toDouble(),
            stepDistanceM = info.distanceToCurrentStepMeters?.toDouble(),
            roadName = step?.fullRoadName ?: step?.simpleRoadName ?: "",
            maneuverName = step?.let { maneuverNames[it.maneuver] } ?: "",
            instruction = step?.fullInstructionText ?: "",
            lanes = lanes,
            followingManeuverName = remaining?.let { maneuverNames[it.maneuver] },
            routeChanged = info.routeChanged
        )
    }
}

/** Receives Google's turn-by-turn feed (registered with Navigator.registerServiceForNavUpdates). */
class GNavFeedService : Service() {
    private val reader: TurnByTurnManager by lazy { TurnByTurnManager.createInstance() }
    private val messenger = Messenger(object : Handler(Looper.getMainLooper()) {
        override fun handleMessage(msg: Message) {
            if (msg.what != TurnByTurnManager.MSG_NAV_INFO) return super.handleMessage(msg)
            val info = reader.readNavInfoFromBundle(msg.data) ?: return
            GoogleNavBus.publish(GNavInfoConverter.convert(info))
        }
    })

    override fun onBind(intent: Intent?): IBinder = messenger.binder
}
