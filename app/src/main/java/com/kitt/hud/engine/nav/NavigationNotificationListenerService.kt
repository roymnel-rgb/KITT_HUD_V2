package com.kitt.hud.engine.nav

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.kitt.hud.KittCockpitApplication

/**
 * Private sideloaded Android NotificationListenerService bridging live ongoing navigation
 * notifications from Google Maps (`com.google.android.apps.maps`) and optionally Waze (`com.waze`)
 * into the centralized [NavigationStateEngine].
 *
 * NOTE: Declaring BIND_NOTIFICATION_LISTENER_SERVICE makes this APK ineligible for Google Play
 * Creator Program distribution; it is enabled explicitly for personal sideloaded vehicle use.
 */
class NavigationNotificationListenerService : NotificationListenerService() {

    private fun navEngine(): NavigationStateEngine? {
        return (applicationContext as? KittCockpitApplication)?.navigationEngine
    }

    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private var connected = false
    private val poll = object : Runnable {
        override fun run() {
            if (!connected) return
            refresh()
            handler.postDelayed(this, 3000)
        }
    }
    override fun onListenerConnected() {
        super.onListenerConnected()
        connected = true
        navEngine()?.onNotificationListenerStatusChanged(true, true)
        handler.removeCallbacks(poll)
        refresh()
        handler.postDelayed(poll, 3000)
    }
    override fun onListenerDisconnected() {
        connected = false
        MapsNotificationInspector.clear()
        handler.removeCallbacksAndMessages(null)
        navEngine()?.onNotificationListenerStatusChanged(isNotificationAccessEnabled(this), false)
        NavigationProviderRegistry.all.forEach { navEngine()?.onProviderNotificationRemoved(it.packageName) }
        super.onListenerDisconnected()
    }
    override fun onDestroy() {
        connected = false
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }
    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (connected && sbn != null && NavigationProviderRegistry.forPackage(sbn.packageName) != null) {
            refresh()
            handler.postDelayed({ if (connected) refresh() }, 350)
        }
    }
    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        if (connected && sbn != null && NavigationProviderRegistry.forPackage(sbn.packageName) != null) {
            refresh()
            handler.postDelayed({ if (connected) refresh() }, 350)
        }
    }
    private fun refresh() {
        val notifications = runCatching { activeNotifications?.toList().orEmpty() }.getOrElse { return }
        val inspection = StringBuilder()
        if (MapsNotificationInspector.enabled) {
            notifications.filter { it.packageName == GoogleMapsNavigationProvider.PACKAGE_NAME }.forEach {
                MapsNotificationInspector.appendRaw(inspection, it)
            }
        }
        val candidates = notifications.sortedByDescending { it.postTime }.mapNotNull { sbn ->
            val adapter = NavigationProviderRegistry.forPackage(sbn.packageName) ?: return@mapNotNull null
            val n = sbn.notification
            val category = n.category == Notification.CATEGORY_NAVIGATION
            if (!category && !sbn.isOngoing) return@mapNotNull null
            val e = n.extras ?: return@mapNotNull null
            fun field(key: String) = e.getCharSequence(key)?.toString()?.replace('\u00a0', ' ')?.replace('\u202f', ' ')
            val primary = field("android.ongoingActivityNoti.nowbarPrimaryInfo")
            val extra = e.keySet().filter { Regex("(?i)(distance|duration|arrival|remaining|eta)").containsMatchIn(it) }
                .mapNotNull { key -> field(key)?.let { "$key: $it" } }
            val payload = NavNotificationPayload(
                packageName = sbn.packageName,
                title = field(Notification.EXTRA_TITLE)?.takeIf { it.isNotBlank() } ?: primary,
                text = field(Notification.EXTRA_TEXT),
                subText = field(Notification.EXTRA_SUB_TEXT),
                bigText = field(Notification.EXTRA_BIG_TEXT),
                infoText = field(Notification.EXTRA_INFO_TEXT),
                textLines = e.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)?.map { it.toString() }.orEmpty() +
                    listOfNotNull(primary, field(Notification.EXTRA_SUMMARY_TEXT), field(Notification.EXTRA_TITLE_BIG)) + extra +
                    e.keySet().filter { it.startsWith("android.ongoingActivityNoti.") }.mapNotNull { field(it) },
                isOngoing = sbn.isOngoing,
                isNavigationCategory = category
            )
            val parsed = adapter.parseNotification(payload)
            if (MapsNotificationInspector.enabled && sbn.packageName == GoogleMapsNavigationProvider.PACKAGE_NAME) {
                inspection.appendLine("PARSER id=${sbn.id}: $payload")
                inspection.appendLine("EXTRACTED: $parsed")
            }
            var reading = parsed ?: return@mapNotNull null
            // V5 experimental ProgressStyle fallback; Android does not guarantee metres.
            if (sbn.packageName == GoogleMapsNavigationProvider.PACKAGE_NAME &&
                reading.remainingDistanceText.isBlank()) {
                val metres = progressDistance(n)
                if (metres != null) {
                    reading = reading.copy(
                        remainingDistanceText = String.format(java.util.Locale.US, "~%.1f MI", metres / 1609.344),
                        isDistanceExperimental = true
                    )
                }
            }
            Triple(payload, adapter, reading)
        }
        val best = candidates.maxByOrNull { (_, _, reading) ->
            listOf(reading.etaText, reading.remainingTimeText, reading.remainingDistanceText)
                .count { it.isNotBlank() && it != "---" && it != "--" && it != "--:--" } * 2 +
                if (reading.nextInstruction.isNotBlank()) 1 else 0
        }
        if (best != null) {
            val sameProvider = candidates.filter { it.first.packageName == best.first.packageName }
            val primary = sameProvider.firstOrNull { NavNotificationParsingUtils.hasExplicitManeuverKeyword(it.third.nextInstruction) } ?: best
            val summary = sameProvider.filter { it.first.isNavigationCategory || it.third.etaText.isNotBlank() }
            val combined = mergeRouteSummary(primary.third, summary.map { it.third })
            if (MapsNotificationInspector.enabled && primary.first.packageName == GoogleMapsNavigationProvider.PACKAGE_NAME) inspection.appendLine("MERGED: $combined")
            navEngine()?.onMergedNotificationReading(primary.first.packageName, combined)
        }
        else NavigationProviderRegistry.all.forEach { navEngine()?.onProviderNotificationRemoved(it.packageName) }
        MapsNotificationInspector.publish(inspection.toString())
    }

    private fun progressDistance(n: Notification): Int? {
        val e = n.extras
        if (!e.getString("android.template").orEmpty().endsWith("ProgressStyle") ||
            e.getBoolean("android.progressIndeterminate")) return null
        if (!e.containsKey("android.progress") || !e.containsKey("android.progressMax")) return null
        val max = e.getInt("android.progressMax")
        val progress = e.getInt("android.progress")
        return if (max > 0 && progress in 0..max) max - progress else null
    }

    companion object {
        fun isNotificationAccessEnabled(context: Context): Boolean {
            return runCatching {
                val enabled = Settings.Secure.getString(
                    context.contentResolver,
                    "enabled_notification_listeners"
                ).orEmpty()
                val expected = ComponentName(context, NavigationNotificationListenerService::class.java).flattenToString()
                enabled.split(':').any { ComponentName.unflattenFromString(it) == ComponentName.unflattenFromString(expected) }
            }.getOrDefault(false)
        }

        fun openNotificationAccessSettings(context: Context): Boolean {
            return runCatching {
                val intent = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
                true
            }.getOrDefault(false)
        }
    }
}
