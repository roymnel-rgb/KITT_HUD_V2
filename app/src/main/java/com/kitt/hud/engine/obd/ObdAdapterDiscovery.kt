package com.kitt.hud.engine.obd

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import androidx.core.content.ContextCompat
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume

/**
 * Finds and pairs an unpaired Bluetooth Classic OBD-II (ELM327) adapter.
 *
 * Used on launch when no remembered or paired adapter exists. Discovery only ever picks a device that
 * (a) is the remembered adapter, or (b) has an OBD-style name AND an "uncategorised" Bluetooth class.
 * That second rule keeps the app from trying to pair with a car stereo or phone that happens to have
 * "CAR" or "OBD" in its name, because those advertise audio / phone classes while ELM327 dongles do not.
 *
 * All calls need BLUETOOTH_SCAN + BLUETOOTH_CONNECT (API 31+) or location (API 30 and below);
 * [ObdLinkEngine] checks permissions before calling in.
 */
class ObdAdapterDiscovery(private val context: Context) {

    companion object {
        /** Deliberately stricter than the paired-device keyword list: pairing prompts the user. */
        private val STRICT_KEYWORDS = listOf(
            "OBD", "VEEPEAK", "VP11", "ELM", "V-LINK", "VLINK", "VGATE", "KONNWEI", "BAFX", "ICAR"
        )

        fun isStrictObdName(name: String?): Boolean {
            val upper = name?.uppercase(Locale.US) ?: return false
            return STRICT_KEYWORDS.any { upper.contains(it) }
        }

        /** OBD dongles report major class UNCATEGORIZED (or none); stereos/phones report audio or phone. */
        fun isPlausibleAdapterClass(majorClass: Int?): Boolean =
            majorClass == null ||
                majorClass == BluetoothClass.Device.Major.UNCATEGORIZED ||
                majorClass == BluetoothClass.Device.Major.MISC
    }

    @SuppressLint("MissingPermission")
    private fun isCandidate(device: BluetoothDevice, preferredAddress: String?): Boolean {
        if (!preferredAddress.isNullOrBlank() && device.address.equals(preferredAddress, ignoreCase = true)) {
            return true
        }
        val name = runCatching { device.name }.getOrNull()
        if (!isStrictObdName(name)) return false
        val major = runCatching { device.bluetoothClass?.majorDeviceClass }.getOrNull()
        return isPlausibleAdapterClass(major)
    }

    private fun extractDevice(intent: Intent): BluetoothDevice? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
        }

    /**
     * Runs one Bluetooth Classic discovery sweep and returns the first plausible OBD adapter, or null
     * when the window ends (or the system finishes discovery) without finding one.
     */
    @SuppressLint("MissingPermission")
    suspend fun findAdapter(
        adapter: BluetoothAdapter,
        preferredAddress: String?,
        timeoutMs: Long
    ): BluetoothDevice? = withTimeoutOrNull(timeoutMs) {
        suspendCancellableCoroutine<BluetoothDevice?> { cont ->
            val done = AtomicBoolean(false)
            lateinit var receiver: BroadcastReceiver

            fun finish(result: BluetoothDevice?) {
                if (!done.compareAndSet(false, true)) return
                runCatching { context.unregisterReceiver(receiver) }
                runCatching { adapter.cancelDiscovery() }
                if (cont.isActive) cont.resume(result)
            }

            receiver = object : BroadcastReceiver() {
                override fun onReceive(ctx: Context?, intent: Intent?) {
                    if (intent == null) return
                    when (intent.action) {
                        BluetoothDevice.ACTION_FOUND -> {
                            val device = extractDevice(intent) ?: return
                            if (isCandidate(device, preferredAddress)) finish(device)
                        }
                        BluetoothAdapter.ACTION_DISCOVERY_FINISHED -> finish(null)
                    }
                }
            }

            val filter = IntentFilter().apply {
                addAction(BluetoothDevice.ACTION_FOUND)
                addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED)
            }
            ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
            cont.invokeOnCancellation { finish(null) }

            // A previous sweep may still be running; restart it so the window is predictable.
            runCatching { if (adapter.isDiscovering) adapter.cancelDiscovery() }
            if (!adapter.startDiscovery()) finish(null)
        }
    }

    /**
     * Pairs with [device] if it is not already bonded. Android shows its own pairing dialog, where the
     * user types the adapter PIN (usually 1234 or 0000). Returns true once bonded.
     */
    @SuppressLint("MissingPermission")
    suspend fun ensureBonded(device: BluetoothDevice, timeoutMs: Long = 60_000L): Boolean {
        if (device.bondState == BluetoothDevice.BOND_BONDED) return true
        return withTimeoutOrNull(timeoutMs) {
            suspendCancellableCoroutine<Boolean> { cont ->
                val done = AtomicBoolean(false)
                lateinit var receiver: BroadcastReceiver

                fun finish(ok: Boolean) {
                    if (!done.compareAndSet(false, true)) return
                    runCatching { context.unregisterReceiver(receiver) }
                    if (cont.isActive) cont.resume(ok)
                }

                receiver = object : BroadcastReceiver() {
                    override fun onReceive(ctx: Context?, intent: Intent?) {
                        if (intent == null || intent.action != BluetoothDevice.ACTION_BOND_STATE_CHANGED) return
                        val changed = extractDevice(intent) ?: return
                        if (!changed.address.equals(device.address, ignoreCase = true)) return
                        val state = intent.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, BluetoothDevice.ERROR)
                        val previous = intent.getIntExtra(BluetoothDevice.EXTRA_PREVIOUS_BOND_STATE, BluetoothDevice.ERROR)
                        when {
                            state == BluetoothDevice.BOND_BONDED -> finish(true)
                            state == BluetoothDevice.BOND_NONE && previous == BluetoothDevice.BOND_BONDING -> finish(false)
                        }
                    }
                }

                ContextCompat.registerReceiver(
                    context, receiver, IntentFilter(BluetoothDevice.ACTION_BOND_STATE_CHANGED),
                    ContextCompat.RECEIVER_NOT_EXPORTED
                )
                cont.invokeOnCancellation { finish(false) }
                if (!device.createBond()) finish(false)
            }
        } ?: false
    }
}
