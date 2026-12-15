package com.kitt.hud.engine.nav

import android.os.Bundle
import android.service.notification.StatusBarNotification
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal object MapsNotificationInspector {
    @Volatile var enabled = false
        private set
    private val mutableReport = MutableStateFlow("")
    val report = mutableReport.asStateFlow()
    fun start() { mutableReport.value = ""; enabled = true }
    fun clear() { enabled = false; mutableReport.value = "" }
    fun publish(value: String) {
        if (enabled) mutableReport.value = value.ifBlank { "No active Google Maps notifications captured." }.take(60000)
    }
    @Suppress("DEPRECATION")
    private fun describe(value: Any?, depth: Int = 0): String {
        if (depth > 3) return "[nested value]"
        return when (value) {
            null -> "null"
            is CharSequence, is Number, is Boolean -> value.toString().take(4000)
            is Bundle -> value.keySet().sorted().take(100).joinToString("\n") { key ->
                "$key = " + runCatching { describe(value.get(key), depth + 1) }.getOrDefault("[unreadable]")
            }
            is Array<*> -> value.take(40).joinToString(" | ") { describe(it, depth + 1) }
            is List<*> -> value.take(40).joinToString(" | ") { describe(it, depth + 1) }
            else -> "[${value.javaClass.name}: opaque]"
        }
    }
    fun appendRaw(out: StringBuilder, sbn: StatusBarNotification) {
        if (!enabled || sbn.packageName != GoogleMapsNavigationProvider.PACKAGE_NAME) return
        val n = sbn.notification
        out.appendLine("RAW MAPS id=${sbn.id} category=${n.category} ongoing=${sbn.isOngoing}")
        out.appendLine(runCatching { describe(n.extras) }.getOrDefault("[extras unreadable]"))
        out.appendLine("RemoteViews: normal=${n.contentView != null}, expanded=${n.bigContentView != null}, headsUp=${n.headsUpContentView != null}")
    }
}
