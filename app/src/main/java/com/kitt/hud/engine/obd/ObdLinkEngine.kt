package com.kitt.hud.engine.obd

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.kitt.hud.data.model.ObdConnectionState
import com.kitt.hud.data.model.ObdDiagnostics
import com.kitt.hud.data.model.PairedObdDevice
import com.kitt.hud.data.model.VehicleTelemetry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.IOException
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

/**
 * K.I.T.T. LINK — Real-Time OBD-II Engine (V7.1)
 * Bluetooth Classic RFCOMM SPP engine engineered for permanently installed Veepeak OBDCheck VP11
 * in a 2020 Ford Explorer XLT.
 *
 * Key guarantees:
 * - Bluetooth Classic SPP only (UUID 00001101-0000-1000-8000-00805F9B34FB) — never treated as BLE.
 * - Dual RFCOMM socket strategy (secure SPP with automatic insecure SPP fallback) + 10s connect timeout.
 * - Strictly serialized sessions (Mutex + generation counter) preventing duplicate connections/pollers.
 * - Automatic startup connection, persistent adapter memory, Bluetooth state-change wakeups, and
 *   battery-conscious automatic reconnection across ignition cycles and link interruptions.
 * - Optimized single-response primary commands (010C1 / 010D1) with automatic fallback to 010C / 010D.
 * - Immediate per-PID telemetry publication without waiting for slower auxiliary gauges.
 * - Real-time latency, polling frequency (Hz), sample timestamps, and active command diagnostics.
 */
class ObdLinkEngine(private val context: Context) {

    companion object {
        val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
        private const val CONNECT_TIMEOUT_MS = 10_000L
        private const val MAX_CONSECUTIVE_PRIMARY_ERRORS = 6
        /**
         * Names of real OBD-II dongles. Deliberately excludes loose words such as "CAR" or "SCAN":
         * a car stereo or head unit named "My Car" must never be mistaken for the adapter.
         */
        private val LIKELY_OBD_KEYWORDS = listOf(
            "OBD", "VEEPEAK", "VP11", "ELM", "V-LINK", "VLINK", "VGATE", "KONNWEI", "BAFX", "ICAR"
        )

        /** One Bluetooth Classic discovery sweep; the system itself caps a sweep at roughly 12 s. */
        private const val DISCOVERY_WINDOW_MS = 13_000L
        private const val PAIRING_TIMEOUT_MS = 60_000L
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lifecycleMutex = Mutex()
    private val sessionCounter = AtomicLong(0L)
    private val rateTracker = PollingRateTracker(windowMs = 3_000L)
    private val discovery = ObdAdapterDiscovery(context)

    private var connectionJob: Job? = null
    private var autoConnectJob: Job? = null
    private var watchdogJob: Job? = null
    private var btStateReceiverRegistered = false

    @Volatile
    private var activeTransport: BluetoothSocketTransport? = null

    @Volatile
    private var targetDeviceAddress: String? = null

    @Volatile
    private var targetDeviceName: String? = null

    @Volatile
    private var autoReconnectEnabled: Boolean = true

    private val _telemetry = MutableStateFlow(VehicleTelemetry())
    val telemetry: StateFlow<VehicleTelemetry> = _telemetry.asStateFlow()

    private val _diagnostics = MutableStateFlow(
        ObdDiagnostics(bluetoothPermissionGranted = hasBluetoothConnectPermission())
    )
    val diagnostics: StateFlow<ObdDiagnostics> = _diagnostics.asStateFlow()

    private val _pairedDevices = MutableStateFlow<List<PairedObdDevice>>(emptyList())
    val pairedDevices: StateFlow<List<PairedObdDevice>> = _pairedDevices.asStateFlow()

    private val _bluetoothPermissionGranted = MutableStateFlow(hasBluetoothConnectPermission())
    val bluetoothPermissionGranted: StateFlow<Boolean> = _bluetoothPermissionGranted.asStateFlow()

    private val bluetoothStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            if (intent?.action != BluetoothAdapter.ACTION_STATE_CHANGED) return
            val state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)
            if (state == BluetoothAdapter.STATE_ON && autoReconnectEnabled) {
                val savedAddr = targetDeviceAddress
                if (!savedAddr.isNullOrBlank()) {
                    reconnect(savedAddr, targetDeviceName)
                }
            }
        }
    }

    init {
        startFreshnessWatchdog()
        registerBluetoothStateReceiver()
    }

    private fun registerBluetoothStateReceiver() {
        if (btStateReceiverRegistered) return
        runCatching {
            val filter = IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED)
            ContextCompat.registerReceiver(
                context,
                bluetoothStateReceiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
            btStateReceiverRegistered = true
        }
    }

    fun hasBluetoothConnectPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.BLUETOOTH_CONNECT
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    fun hasBluetoothScanPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.BLUETOOTH_SCAN
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    fun refreshPermissionState(): Boolean {
        val granted = hasBluetoothConnectPermission()
        _bluetoothPermissionGranted.value = granted
        _diagnostics.update { it.copy(bluetoothPermissionGranted = granted) }
        return granted
    }

    private fun getBluetoothAdapter(): BluetoothAdapter? {
        val manager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        return manager?.adapter
    }

    @SuppressLint("MissingPermission")
    fun refreshPairedDevices(): List<PairedObdDevice> {
        val granted = refreshPermissionState()
        if (!granted) {
            _pairedDevices.value = emptyList()
            return emptyList()
        }
        val adapter = getBluetoothAdapter() ?: run {
            _pairedDevices.value = emptyList()
            return emptyList()
        }
        val bonded = runCatching { adapter.bondedDevices.orEmpty() }.getOrDefault(emptySet())
        val mapped = bonded.map { dev ->
            val name = runCatching { dev.name }.getOrNull()?.takeIf { it.isNotBlank() } ?: "Unknown BT Device"
            val upper = name.uppercase(Locale.US)
            PairedObdDevice(
                name = name,
                address = dev.address,
                isLikelyObd = LIKELY_OBD_KEYWORDS.any { upper.contains(it) } &&
                    ObdAdapterDiscovery.isPlausibleAdapterClass(
                        runCatching { dev.bluetoothClass?.majorDeviceClass }.getOrNull()
                    )
            )
        }.sortedWith(compareByDescending<PairedObdDevice> { it.isLikelyObd }.thenBy { it.name })
        _pairedDevices.value = mapped
        return mapped
    }

    /**
     * Launch-time adapter search. Looks, in order, for:
     *  1. the remembered adapter (if it is still paired),
     *  2. any paired device that looks like an OBD-II dongle,
     *  3. an unpaired adapter in range, found with a Bluetooth discovery sweep and then paired
     *     (Android shows its pairing dialog; the adapter PIN is usually 1234 or 0000).
     * The chosen adapter is handed to [onAdapterSelected], which is expected to persist it and start the
     * connection (see CockpitViewModel.connectObdDevice). While nothing is found the sweep repeats with
     * a gentle backoff, and the connection state reads SCANNING so the UI can show progress.
     * Does nothing while a session is already running or a search is already in progress.
     */
    fun startAutoConnect(
        rememberedAddress: String?,
        rememberedName: String?,
        onAdapterSelected: (PairedObdDevice) -> Unit
    ) {
        if (autoConnectJob?.isActive == true) return
        if (connectionJob?.isActive == true &&
            _diagnostics.value.connectionState != ObdConnectionState.DISCONNECTED &&
            _diagnostics.value.connectionState != ObdConnectionState.ERROR
        ) return
        autoConnectJob = scope.launch {
            runAutoConnect(rememberedAddress, rememberedName, onAdapterSelected)
        }
    }

    /** Stops an in-progress adapter search (app backgrounded, user pressed DISCONNECT, ...). */
    fun stopAutoConnect() {
        autoConnectJob?.cancel()
        autoConnectJob = null
        if (_diagnostics.value.connectionState == ObdConnectionState.SCANNING) {
            _diagnostics.update { it.copy(connectionState = ObdConnectionState.DISCONNECTED, lastError = null) }
        }
    }

    private fun publishSearchState(state: ObdConnectionState, note: String?) {
        _diagnostics.update {
            it.copy(
                connectionState = state,
                bluetoothPermissionGranted = hasBluetoothConnectPermission(),
                bluetoothConnected = false,
                elmInitialized = false,
                ecuResponding = false,
                pollingHz = 0.0,
                lastError = note
            )
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun CoroutineScope.runAutoConnect(
        rememberedAddress: String?,
        rememberedName: String?,
        onAdapterSelected: (PairedObdDevice) -> Unit
    ) {
        var round = 0
        while (isActive) {
            if (!refreshPermissionState()) {
                publishSearchState(ObdConnectionState.ERROR, "Bluetooth permission required")
                return
            }
            val adapter = getBluetoothAdapter()
            if (adapter == null) {
                publishSearchState(ObdConnectionState.ERROR, "This phone has no Bluetooth")
                return
            }
            if (!adapter.isEnabled) {
                publishSearchState(ObdConnectionState.SCANNING, "Bluetooth is off. Turn it on to find the adapter")
                delay(3_000L)
                continue
            }
            publishSearchState(ObdConnectionState.SCANNING, null)

            // 1 + 2: remembered adapter first, then anything already paired that looks like an OBD dongle
            val paired = refreshPairedDevices()
            // A dongle-looking paired device wins over a remembered one that does not look like a dongle
            // (this heals a wrong earlier pick, e.g. the car's own Bluetooth). The remembered adapter is
            // still preferred among the dongle-looking ones, and used as-is when none looks like a dongle.
            val remembered = paired.firstOrNull {
                !rememberedAddress.isNullOrBlank() && it.address.equals(rememberedAddress, ignoreCase = true)
            }
            val pick = (if (remembered?.isLikelyObd == true) remembered else null)
                ?: paired.firstOrNull { it.isLikelyObd }
                ?: remembered
            if (pick != null) {
                onAdapterSelected(pick)
                return
            }

            // 3: not paired yet, so look for it
            if (!hasBluetoothScanPermission()) {
                publishSearchState(
                    ObdConnectionState.ERROR,
                    "Pair the OBD adapter in Android Bluetooth settings (Bluetooth scan permission not granted)"
                )
                return
            }
            val found = discovery.findAdapter(adapter, rememberedAddress, DISCOVERY_WINDOW_MS)
            if (found != null) {
                val name = runCatching { found.name }.getOrNull()?.takeIf { it.isNotBlank() }
                    ?: rememberedName?.takeIf { it.isNotBlank() }
                    ?: "OBD-II adapter"
                publishSearchState(
                    ObdConnectionState.SCANNING,
                    "Pairing with $name. Enter the adapter PIN when Android asks (usually 1234 or 0000)"
                )
                if (discovery.ensureBonded(found, PAIRING_TIMEOUT_MS)) {
                    refreshPairedDevices()
                    onAdapterSelected(PairedObdDevice(name = name, address = found.address, isLikelyObd = true))
                    return
                }
            }

            round++
            delay(
                when {
                    round < 3 -> 8_000L
                    round < 8 -> 20_000L
                    else -> 45_000L
                }
            )
        }
    }

    fun connect(address: String, deviceName: String? = null) {
        val normalizedAddress = address.trim().uppercase(Locale.US)
        if (normalizedAddress.isBlank()) return

        scope.launch {
            lifecycleMutex.withLock {
                val activeState = _diagnostics.value.connectionState
                val alreadyActiveSameDevice = targetDeviceAddress == normalizedAddress &&
                    connectionJob?.isActive == true &&
                    activeState in setOf(
                        ObdConnectionState.CONNECTING,
                        ObdConnectionState.INITIALIZING,
                        ObdConnectionState.ECU_PROBING,
                        ObdConnectionState.CONNECTED
                    )
                if (alreadyActiveSameDevice) return@withLock

                startNewSessionLocked(normalizedAddress, deviceName)
            }
        }
    }

    /**
     * Explicit manual reconnect: cancels any pending backoff sleep and starts a fresh immediate
     * connection attempt to [address] (or the previously targeted adapter).
     */
    /**
     * Starts (or restarts) the link. With [force] = false the call is ignored when a session to the same
     * adapter is already running, so overlapping launch-time triggers (permission result, resume,
     * adapter search) can never tear down a connection attempt that is still in progress.
     */
    fun reconnect(address: String? = null, deviceName: String? = null, force: Boolean = true) {
        val resolvedAddr = (address ?: targetDeviceAddress)?.trim()?.uppercase(Locale.US) ?: return
        if (resolvedAddr.isBlank()) return
        val resolvedName = deviceName ?: targetDeviceName

        scope.launch {
            lifecycleMutex.withLock {
                if (!force && autoReconnectEnabled && connectionJob?.isActive == true &&
                    targetDeviceAddress.equals(resolvedAddr, ignoreCase = true)
                ) return@withLock
                startNewSessionLocked(resolvedAddr, resolvedName)
            }
        }
    }

    private suspend fun startNewSessionLocked(normalizedAddress: String, deviceName: String?) {
        // Cleanly terminate any previous session and socket before opening a new one
        autoReconnectEnabled = false
        closeTransportQuietly()
        connectionJob?.cancelAndJoin()
        rateTracker.clear()

        val sessionId = sessionCounter.incrementAndGet()
        targetDeviceAddress = normalizedAddress
        targetDeviceName = deviceName ?: targetDeviceName
        autoReconnectEnabled = true

        _diagnostics.update {
            it.copy(
                autoReconnectEnabled = true,
                nextReconnectDelayMs = 0L,
                pollingHz = 0.0
            )
        }

        connectionJob = scope.launch {
            runConnectionLoop(sessionId, normalizedAddress, deviceName)
        }
    }

    fun disconnect() {
        autoConnectJob?.cancel()
        autoConnectJob = null
        scope.launch {
            lifecycleMutex.withLock {
                sessionCounter.incrementAndGet()
                autoReconnectEnabled = false
                closeTransportQuietly()
                connectionJob?.cancelAndJoin()
                connectionJob = null
                rateTracker.clear()
                _telemetry.value = VehicleTelemetry()
                _diagnostics.update {
                    it.copy(
                        connectionState = ObdConnectionState.DISCONNECTED,
                        bluetoothPermissionGranted = hasBluetoothConnectPermission(),
                        bluetoothConnected = false,
                        elmInitialized = false,
                        ecuResponding = false,
                        autoReconnectEnabled = false,
                        nextReconnectDelayMs = 0L,
                        pollingHz = 0.0,
                        lastError = null
                    )
                }
            }
        }
    }

    fun shutdown() {
        autoReconnectEnabled = false
        autoConnectJob?.cancel()
        closeTransportQuietly()
        connectionJob?.cancel()
        watchdogJob?.cancel()
        if (btStateReceiverRegistered) {
            runCatching { context.unregisterReceiver(bluetoothStateReceiver) }
            btStateReceiverRegistered = false
        }
    }

    private fun startFreshnessWatchdog() {
        watchdogJob?.cancel()
        watchdogJob = scope.launch {
            while (isActive) {
                delay(500L)
                val now = System.currentTimeMillis()
                _telemetry.update { current ->
                    SpeedAndTelemetrySelector.pruneStaleTelemetry(current, now)
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun runConnectionLoop(sessionId: Long, address: String, deviceName: String?) {
        var attempt = 0
        while (scope.isActive && autoReconnectEnabled && sessionCounter.get() == sessionId) {
            val hasPerm = refreshPermissionState()
            if (!hasPerm) {
                _diagnostics.update {
                    it.copy(
                        connectionState = ObdConnectionState.ERROR,
                        bluetoothPermissionGranted = false,
                        bluetoothConnected = false,
                        elmInitialized = false,
                        ecuResponding = false,
                        pollingHz = 0.0,
                        lastError = "Bluetooth Connect permission required"
                    )
                }
                return
            }

            val adapter = getBluetoothAdapter()
            if (adapter == null || !adapter.isEnabled) {
                val backoff = Elm327SessionController.reconnectBackoffMs((attempt + 1).coerceAtLeast(3))
                _diagnostics.update {
                    it.copy(
                        connectionState = ObdConnectionState.RECONNECTING,
                        bluetoothConnected = false,
                        elmInitialized = false,
                        ecuResponding = false,
                        pollingHz = 0.0,
                        nextReconnectDelayMs = backoff,
                        lastError = "Bluetooth adapter is disabled — waiting for BT"
                    )
                }
                delay(backoff)
                attempt++
                continue
            }

            val device: BluetoothDevice = try {
                adapter.getRemoteDevice(address)
            } catch (e: IllegalArgumentException) {
                _diagnostics.update {
                    it.copy(
                        connectionState = ObdConnectionState.ERROR,
                        bluetoothConnected = false,
                        elmInitialized = false,
                        ecuResponding = false,
                        pollingHz = 0.0,
                        lastError = "Invalid Bluetooth MAC address: $address"
                    )
                }
                return
            }

            val resolvedName = deviceName?.takeIf { it.isNotBlank() }
                ?: runCatching { device.name }.getOrNull()?.takeIf { it.isNotBlank() }
                ?: address
            targetDeviceName = resolvedName

            _diagnostics.update {
                it.copy(
                    connectionState = if (attempt == 0) ObdConnectionState.CONNECTING else ObdConnectionState.RECONNECTING,
                    bluetoothPermissionGranted = true,
                    bluetoothConnected = false,
                    elmInitialized = false,
                    ecuResponding = false,
                    deviceName = resolvedName,
                    deviceAddress = address,
                    reconnectAttempts = attempt,
                    nextReconnectDelayMs = 0L,
                    lastError = if (attempt == 0) null else it.lastError
                )
            }

            try {
                // Step 1: Open Bluetooth Classic RFCOMM SPP socket with timeout & insecure fallback
                val socket = openSppSocketWithFallback(adapter, device)
                val transport = BluetoothSocketTransport(socket)
                activeTransport = transport

                _diagnostics.update {
                    it.copy(
                        connectionState = ObdConnectionState.INITIALIZING,
                        bluetoothConnected = true,
                        elmInitialized = false,
                        ecuResponding = false,
                        lastError = null
                    )
                }

                // Step 2 & 3: Validate ELM327 AT initialization and verify ECU communication
                val handshake = Elm327SessionController.initializeAndVerifyEcu(transport)

                if (!handshake.elmInitialized) {
                    throw IOException(handshake.errorMessage ?: "ELM327 initialization failed")
                }

                _diagnostics.update {
                    it.copy(
                        connectionState = ObdConnectionState.ECU_PROBING,
                        bluetoothConnected = true,
                        elmInitialized = true,
                        elmVersion = handshake.elmVersion,
                        protocolName = handshake.protocolName,
                        ecuResponding = handshake.ecuResponding,
                        speedCommandActive = handshake.speedCommandActive,
                        rpmCommandActive = handshake.rpmCommandActive
                    )
                }

                if (!handshake.ecuResponding) {
                    throw IOException(handshake.errorMessage ?: "ELM327 ready, waiting for vehicle ECU")
                }

                // All three layers verified: Bluetooth Classic + ELM327 + Vehicle ECU
                _telemetry.value = handshake.initialTelemetry
                val now = System.currentTimeMillis()
                rateTracker.clear()
                rateTracker.recordPoll(now)

                _diagnostics.update {
                    it.copy(
                        connectionState = ObdConnectionState.CONNECTED,
                        bluetoothConnected = true,
                        elmInitialized = true,
                        ecuResponding = true,
                        elmVersion = handshake.elmVersion,
                        protocolName = handshake.protocolName,
                        supportedPids = handshake.supportedPids,
                        speedCommandActive = handshake.speedCommandActive,
                        rpmCommandActive = handshake.rpmCommandActive,
                        reconnectAttempts = attempt,
                        nextReconnectDelayMs = 0L,
                        lastResponseEpochMs = now,
                        lastError = null
                    )
                }
                attempt = 0

                // Step 4: Low-latency real-time polling loop with immediate per-PID publishing
                runAdaptivePolling(
                    sessionId = sessionId,
                    transport = transport,
                    supportedPids = handshake.supportedPids,
                    initialSpeedCmd = handshake.speedCommandActive,
                    initialRpmCmd = handshake.rpmCommandActive
                )
            } catch (ce: CancellationException) {
                closeTransportQuietly()
                throw ce
            } catch (e: Exception) {
                closeTransportQuietly()
                rateTracker.clear()
                attempt++
                val isStillCurrent = sessionCounter.get() == sessionId && autoReconnectEnabled
                val backoffMs = Elm327SessionController.reconnectBackoffMs(attempt)
                _telemetry.value = VehicleTelemetry()
                _diagnostics.update { prev ->
                    prev.copy(
                        connectionState = if (isStillCurrent) ObdConnectionState.RECONNECTING else ObdConnectionState.ERROR,
                        bluetoothConnected = false,
                        elmInitialized = false,
                        ecuResponding = false,
                        pollingHz = 0.0,
                        reconnectAttempts = attempt,
                        nextReconnectDelayMs = if (isStillCurrent) backoffMs else 0L,
                        lastError = e.message ?: "OBD-II link interrupted"
                    )
                }
                if (!isStillCurrent) break
                delay(backoffMs)
            } finally {
                closeTransportQuietly()
            }
        }
    }

    /**
     * Connects over Bluetooth Classic RFCOMM SPP (UUID 00001101-0000-1000-8000-00805F9B34FB).
     * Tries standard secure RFCOMM first, then automatically falls back to insecure RFCOMM
     * (commonly required by Veepeak OBDCheck VP11 on Samsung Galaxy S23 / Android 14+).
     * Enforces a hard connection timeout so socket.connect() can never hang indefinitely.
     */
    @SuppressLint("MissingPermission")
    private suspend fun openSppSocketWithFallback(
        adapter: BluetoothAdapter,
        device: BluetoothDevice
    ): BluetoothSocket {
        if (hasBluetoothScanPermission()) {
            runCatching { adapter.cancelDiscovery() }
        }
        val secureResult = runCatching {
            connectSocketWithTimeout(device.createRfcommSocketToServiceRecord(SPP_UUID))
        }
        secureResult.getOrNull()?.let { return it }

        val insecureResult = runCatching {
            connectSocketWithTimeout(device.createInsecureRfcommSocketToServiceRecord(SPP_UUID))
        }
        insecureResult.getOrNull()?.let { return it }

        // Last resort used by many ELM327 apps: connect straight to RFCOMM channel 1, skipping the
        // SDP lookup that some budget dongles answer badly.
        val channelResult = runCatching {
            @Suppress("DiscouragedPrivateApi")
            val m = device.javaClass.getMethod("createRfcommSocket", Int::class.javaPrimitiveType)
            connectSocketWithTimeout(m.invoke(device, 1) as BluetoothSocket)
        }
        channelResult.getOrNull()?.let { return it }

        val secureErr = secureResult.exceptionOrNull()?.message ?: "secure RFCOMM failed"
        val insecureErr = insecureResult.exceptionOrNull()?.message ?: "insecure RFCOMM failed"
        val channelErr = channelResult.exceptionOrNull()?.message ?: "channel-1 RFCOMM failed"
        throw IOException("SPP connect failed (secure: $secureErr / insecure: $insecureErr / ch1: $channelErr)")
    }

    @SuppressLint("MissingPermission")
    private suspend fun connectSocketWithTimeout(socket: BluetoothSocket): BluetoothSocket {
        return try {
            withTimeout(CONNECT_TIMEOUT_MS) {
                withContext(Dispatchers.IO) {
                    socket.connect()
                    socket
                }
            }
        } catch (te: TimeoutCancellationException) {
            runCatching { socket.close() }
            throw IOException("Bluetooth connection timed out after ${CONNECT_TIMEOUT_MS / 1000}s")
        } catch (e: Exception) {
            runCatching { socket.close() }
            throw e
        }
    }

    private suspend fun runAdaptivePolling(
        sessionId: Long,
        transport: ObdTransport,
        supportedPids: Set<String>,
        initialSpeedCmd: String,
        initialRpmCmd: String
    ) {
        val optimizer = PrimaryCommandOptimizer(
            initialSpeedCmd = initialSpeedCmd,
            initialRpmCmd = initialRpmCmd
        )
        val scheduler = AdaptivePidScheduler(supportedPids)
        var consecutivePrimaryErrors = 0

        while (scope.isActive &&
            autoReconnectEnabled &&
            sessionCounter.get() == sessionId &&
            transport.isConnected
        ) {
            val primaryOk = Elm327SessionController.executePollingCycle(
                transport = transport,
                optimizer = optimizer,
                scheduler = scheduler,
                currentTelemetry = { _telemetry.value },
                onTelemetryPublished = { updatedTelemetry, _, parsedSuccess, latency ->
                    val now = System.currentTimeMillis()
                    if (parsedSuccess) {
                        // Publish immediately so DRIVE speedometer & tachometer reflect every fresh frame at once
                        _telemetry.value = updatedTelemetry
                    }
                    val hz = if (parsedSuccess) rateTracker.recordPoll(now) else rateTracker.currentHz(now)
                    _diagnostics.update { diag ->
                        val newAvg = if (diag.avgLatencyMs == 0L) latency else ((diag.avgLatencyMs * 4 + latency) / 5)
                        diag.copy(
                            avgLatencyMs = newAvg,
                            lastLatencyMs = latency,
                            pollingHz = hz,
                            speedCommandActive = optimizer.speedCommand,
                            rpmCommandActive = optimizer.rpmCommand,
                            pollSuccessCount = diag.pollSuccessCount + if (parsedSuccess) 1L else 0L,
                            pollErrorCount = diag.pollErrorCount + if (parsedSuccess) 0L else 1L,
                            lastResponseEpochMs = if (parsedSuccess) now else diag.lastResponseEpochMs,
                            ecuResponding = if (parsedSuccess) true else diag.ecuResponding
                        )
                    }
                },
                nowProvider = { System.currentTimeMillis() },
                elapsedProvider = { SystemClock.elapsedRealtime() }
            )

            if (primaryOk) {
                consecutivePrimaryErrors = 0
            } else {
                consecutivePrimaryErrors++
                if (consecutivePrimaryErrors >= MAX_CONSECUTIVE_PRIMARY_ERRORS) {
                    throw IOException("Vehicle ECU stopped responding (ignition off or CAN bus asleep)")
                }
            }

            // Minimal yield without artificial sleep overhead so physical adapter runs at peak stable speed
            delay(5L)
        }
    }

    private fun closeTransportQuietly() {
        runCatching { activeTransport?.close() }
        activeTransport = null
    }

    private class BluetoothSocketTransport(
        private val socket: BluetoothSocket
    ) : ObdTransport {
        private val commandMutex = Mutex()
        private val input = socket.inputStream
        private val output = socket.outputStream

        override val isConnected: Boolean
            get() = socket.isConnected

        override suspend fun transact(command: String, timeoutMs: Long): String = commandMutex.withLock {
            withContext(Dispatchers.IO) {
                if (!ObdProtocolParser.isCommandReadOnlySafe(command)) {
                    throw SecurityException("Blocked non-read-only OBD command: $command")
                }
                // Drain any residual bytes before issuing next serialized command
                while (input.available() > 0) {
                    val skipped = input.read()
                    if (skipped == -1) throw IOException("OBD Bluetooth stream closed")
                }
                output.write("$command\r".toByteArray(Charsets.US_ASCII))
                output.flush()
                Elm327SessionController.readUntilPrompt(input, timeoutMs)
            }
        }

        override fun close() {
            runCatching { input.close() }
            runCatching { output.close() }
            runCatching { socket.close() }
        }
    }
}
