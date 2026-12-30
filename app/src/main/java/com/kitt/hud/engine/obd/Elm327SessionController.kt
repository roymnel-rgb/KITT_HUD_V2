package com.kitt.hud.engine.obd

import com.kitt.hud.data.model.VehicleTelemetry
import kotlinx.coroutines.delay
import java.io.IOException

/**
 * Abstract serialized ELM327 command transport so Bluetooth Classic SPP sockets and
 * automated unit-test transports share identical initialization, PID discovery,
 * polling, and reconnection logic.
 */
interface ObdTransport {
    val isConnected: Boolean
    suspend fun transact(command: String, timeoutMs: Long): String
    fun close()
}

data class ElmHandshakeResult(
    val elmInitialized: Boolean,
    val elmVersion: String?,
    val ecuResponding: Boolean,
    val protocolName: String?,
    val supportedPids: Set<String>,
    val initialTelemetry: VehicleTelemetry,
    val speedCommandActive: String = "010D",
    val rpmCommandActive: String = "010C",
    val errorMessage: String? = null
)

/**
 * Tracks whether optimized single-response ELM327 commands (010D1, 010C1) are supported by the
 * adapter and vehicle ECU, automatically falling back to standard 010D / 010C if unsupported.
 */
class PrimaryCommandOptimizer(
    initialSpeedCmd: String = "010D1",
    initialRpmCmd: String = "010C1"
) {
    @Volatile
    var speedCommand: String = initialSpeedCmd
        private set

    @Volatile
    var rpmCommand: String = initialRpmCmd
        private set

    private var speedOptimizedFailedCount = 0
    private var rpmOptimizedFailedCount = 0

    fun isUsingOptimizedSpeed(): Boolean = speedCommand == "010D1"
    fun isUsingOptimizedRpm(): Boolean = rpmCommand == "010C1"

    fun recordSpeedResult(commandUsed: String, success: Boolean): Boolean {
        if (commandUsed == "010D1") {
            if (success) {
                speedOptimizedFailedCount = 0
            } else {
                speedOptimizedFailedCount++
                if (speedOptimizedFailedCount >= 1) {
                    speedCommand = "010D"
                    return true // caller should retry immediately with standard 010D
                }
            }
        }
        return false
    }

    fun recordRpmResult(commandUsed: String, success: Boolean): Boolean {
        if (commandUsed == "010C1") {
            if (success) {
                rpmOptimizedFailedCount = 0
            } else {
                rpmOptimizedFailedCount++
                if (rpmOptimizedFailedCount >= 1) {
                    rpmCommand = "010C"
                    return true // caller should retry immediately with standard 010C
                }
            }
        }
        return false
    }
}

/**
 * Sliding-window polling frequency tracker (Hz) for real-time LINK diagnostics.
 */
class PollingRateTracker(private val windowMs: Long = 3_000L) {
    private val timestamps = ArrayDeque<Long>()

    fun recordPoll(nowMs: Long): Double {
        timestamps.addLast(nowMs)
        prune(nowMs)
        return currentHz(nowMs)
    }

    fun currentHz(nowMs: Long): Double {
        prune(nowMs)
        if (timestamps.size < 2) return if (timestamps.isEmpty()) 0.0 else 1.0
        val spanMs = (timestamps.last() - timestamps.first()).coerceAtLeast(250L)
        return ((timestamps.size - 1).toDouble() * 1000.0) / spanMs.toDouble()
    }

    fun clear() {
        timestamps.clear()
    }

    private fun prune(nowMs: Long) {
        val cutoff = nowMs - windowMs
        while (timestamps.isNotEmpty() && timestamps.first() < cutoff) {
            timestamps.removeFirst()
        }
    }
}

/**
 * Adaptive multi-tier PID scheduler optimized for Veepeak OBDCheck VP11 + 2020 Ford Explorer:
 * - Tier 1 (every cycle, published immediately): 010C1/010C (RPM) and 010D1/010D (Speed).
 * - Warm-up pass: primes auxiliary gauges quickly after connect without blocking speed/RPM.
 * - Tier 2 (medium priority, every 3 cycles): 010B (MAP), 0104 (Engine Load), 01A4 (Actual Gear, if advertised).
 * - Tier 3 (low priority, every 6 cycles): 0105 (Coolant), 015C (Oil Temp), 010F (Intake Air),
 *   012F (Fuel Level), 0142 (Control Module Voltage), 0133 (Barometric Pressure), 0111 (Throttle), ATRV.
 * - Adaptive cooldown: an aux PID that fails 3 consecutive times backs off for 60 seconds so a
 *   slow or unsupported sensor never stalls live RPM or speed polling.
 */
class AdaptivePidScheduler(
    supportedPids: Set<String>,
    private val cooldownMs: Long = 60_000L
) {
    private val warmupQueue: ArrayDeque<String> = ArrayDeque()
    private val mediumQueue: List<String>
    private val slowQueue: List<String>

    private val consecutiveFailures = mutableMapOf<String, Int>()
    private val cooldownUntilMs = mutableMapOf<String, Long>()

    private var cycleCount = 0
    private var mediumCursor = 0
    private var slowCursor = 0

    init {
        fun isAllowed(pid: String): Boolean = supportedPids.isEmpty() || pid in supportedPids

        // Warm-up order covers all DRIVE instruments (Digital 6 + Porsche Oil Temp 015C + Boost MAP/BARO)
        val initialAux = listOf("0105", "012F", "010F", "015C", "0142", "010B", "0133", "0104", "01A4")
        initialAux.filter(::isAllowed).forEach { warmupQueue.addLast(it) }
        if (!isAllowed("0142")) {
            warmupQueue.addLast("ATRV")
        }

        mediumQueue = listOf("010B", "0104", "01A4").filter(::isAllowed)
        slowQueue = buildList {
            if (isAllowed("0105")) add("0105")
            if (isAllowed("012F")) add("012F")
            if (isAllowed("015C")) add("015C")
            if (isAllowed("010F")) add("010F")
            if (isAllowed("0142")) add("0142")
            if (isAllowed("0133")) add("0133")
            if (isAllowed("0111")) add("0111")
            add("ATRV")
        }
    }

    /** Returns the optional auxiliary PID to poll during this cycle (in addition to 010C & 010D). */
    fun nextAuxPid(nowMs: Long): String? {
        val currentCycle = cycleCount++

        // During initial warm-up, pull 1 aux PID every 2 fast cycles so gauges populate rapidly without delaying speed/RPM
        if (warmupQueue.isNotEmpty() && currentCycle % 2 == 0) {
            while (warmupQueue.isNotEmpty()) {
                val candidate = warmupQueue.removeFirst()
                if (!isInCooldown(candidate, nowMs)) return candidate
            }
        }

        // Tier 3 (low-frequency slow sensors) every 6 cycles
        if (currentCycle % 6 == 0 && slowQueue.isNotEmpty()) {
            pickAvailable(slowQueue, nowMs, isMedium = false)?.let { return it }
        }

        // Tier 2 (medium-frequency dynamic engine metrics) every 3 cycles
        if (currentCycle % 3 == 0 && mediumQueue.isNotEmpty()) {
            pickAvailable(mediumQueue, nowMs, isMedium = true)?.let { return it }
        }

        return null
    }

    fun recordResult(pid: String, success: Boolean, nowMs: Long) {
        if (success) {
            consecutiveFailures.remove(pid)
            cooldownUntilMs.remove(pid)
        } else {
            val fails = (consecutiveFailures[pid] ?: 0) + 1
            consecutiveFailures[pid] = fails
            if (fails >= 3) {
                cooldownUntilMs[pid] = nowMs + cooldownMs
                consecutiveFailures[pid] = 0
            }
        }
    }

    fun isInCooldown(pid: String, nowMs: Long): Boolean {
        val until = cooldownUntilMs[pid] ?: return false
        return nowMs < until
    }

    private fun pickAvailable(queue: List<String>, nowMs: Long, isMedium: Boolean): String? {
        repeat(queue.size) {
            val idx = if (isMedium) {
                (mediumCursor++ % queue.size)
            } else {
                (slowCursor++ % queue.size)
            }
            val candidate = queue[idx]
            if (!isInCooldown(candidate, nowMs)) return candidate
        }
        return null
    }
}

/**
 * Pure ELM327 handshake, ECU verification, optimized PID probing, and PID decoding controller.
 * Explicitly separates:
 * 1. Bluetooth socket connected
 * 2. ELM327 initialized (ATZ / ATE0 / ATL0 / ATS0 / ATH0 / ATSP0 validated)
 * 3. ECU communication verified (0100 bitmap OR valid 010C/010D response)
 */
object Elm327SessionController {

    const val ATZ_TIMEOUT_MS = 3_500L
    const val AT_CMD_TIMEOUT_MS = 2_000L
    const val ECU_DISCOVERY_TIMEOUT_MS = 8_000L
    const val PID_POLL_TIMEOUT_MS = 1_200L
    const val AUX_POLL_TIMEOUT_MS = 950L

    /**
     * Intelligent battery-friendly reconnect backoff (ms) for ignition cycles and BT dropouts:
     * Quick initial recovery (2s..12s), then tapers to 20s..30s when parked with ignition off.
     */
    fun reconnectBackoffMs(attempt: Int): Long {
        return when (attempt.coerceAtLeast(1)) {
            1 -> 2_000L
            2 -> 3_000L
            3 -> 5_000L
            4 -> 8_000L
            5 -> 10_000L
            in 6..12 -> 12_000L
            in 13..20 -> 20_000L
            else -> 30_000L
        }
    }

    suspend fun initializeAndVerifyEcu(
        transport: ObdTransport,
        nowProvider: () -> Long = { System.currentTimeMillis() },
        settleDelayMs: Long = 350L
    ): ElmHandshakeResult {
        // Stage 1: Validate ELM327 initialization sequence (ATZ, ATE0, ATL0, ATS0, ATH0, ATSP0)
        var elmVersion: String? = null
        var validAtResponses = 0

        for (cmd in ObdProtocolParser.INIT_COMMANDS) {
            val timeout = if (cmd == "ATZ") ATZ_TIMEOUT_MS else AT_CMD_TIMEOUT_MS
            val raw = transport.transact(cmd, timeout)
            if (cmd == "ATZ") {
                elmVersion = ObdProtocolParser.extractElmVersion(raw)
                if (ObdProtocolParser.isValidElmInitResponse(cmd, raw)) {
                    validAtResponses++
                }
                if (settleDelayMs > 0L) delay(settleDelayMs)
            } else {
                val ok = ObdProtocolParser.isValidElmInitResponse(cmd, raw)
                if (ok) {
                    validAtResponses++
                } else {
                    // One immediate retry in case ATZ boot banner trailed behind
                    val retry = transport.transact(cmd, timeout)
                    if (ObdProtocolParser.isValidElmInitResponse(cmd, retry)) {
                        validAtResponses++
                    }
                }
                if (settleDelayMs > 0L) delay(45L)
            }
        }

        // Require at least 3 validated AT replies (e.g. ATE0/ATL0/ATS0/ATH0/ATSP0) to confirm genuine ELM327
        if (validAtResponses < 3) {
            return ElmHandshakeResult(
                elmInitialized = false,
                elmVersion = elmVersion,
                ecuResponding = false,
                protocolName = null,
                supportedPids = emptySet(),
                initialTelemetry = VehicleTelemetry(),
                errorMessage = "ELM327 adapter did not respond to AT initialization"
            )
        }

        // Stage 2: ECU Protocol Lock & Supported PID Discovery (generous timeout for ATSP0 SEARCHING...)
        val supported = mutableSetOf<String>()
        var r00 = transport.transact("0100", ECU_DISCOVERY_TIMEOUT_MS)
        supported.addAll(ObdProtocolParser.parseSupportedPids(r00, "0100"))
        if (supported.isEmpty()) {
            // Second attempt once ATSP0 finishes bus lock
            if (settleDelayMs > 0L) delay(250L)
            r00 = transport.transact("0100", ECU_DISCOVERY_TIMEOUT_MS)
            supported.addAll(ObdProtocolParser.parseSupportedPids(r00, "0100"))
        }

        if ("0120" in supported) {
            val r20 = transport.transact("0120", AT_CMD_TIMEOUT_MS)
            supported.addAll(ObdProtocolParser.parseSupportedPids(r20, "0120"))
        }
        if ("0140" in supported) {
            val r40 = transport.transact("0140", AT_CMD_TIMEOUT_MS)
            supported.addAll(ObdProtocolParser.parseSupportedPids(r40, "0140"))
        }
        // Keep walking the supported-PID chain so high PIDs such as 01A4 (transmission
        // actual gear) are only polled when the vehicle actually advertises them.
        for (bitmapPid in listOf("0160", "0180", "01A0")) {
            if (bitmapPid in supported) {
                val rBitmap = transport.transact(bitmapPid, AT_CMD_TIMEOUT_MS)
                supported.addAll(ObdProtocolParser.parseSupportedPids(rBitmap, bitmapPid))
            }
        }

        // Query active CAN/OBD protocol number for diagnostics (read-only ATDPN)
        val protoResp = runCatching { transport.transact("ATDPN", AT_CMD_TIMEOUT_MS) }.getOrDefault("")
        val protocolName = ObdProtocolParser.describeProtocolCode(protoResp)

        // Stage 3: Verify live ECU response and test optimized 010C1 / 010D1 with automatic fallback to 010C / 010D
        var tel = VehicleTelemetry()
        var activeRpmCmd = "010C1"
        var activeSpeedCmd = "010D1"

        val rpmFastRaw = runCatching { transport.transact("010C1", ECU_DISCOVERY_TIMEOUT_MS) }.getOrDefault("")
        val (telAfterFastRpm, rpmFastOk) = applyParsedPid("010C1", rpmFastRaw, tel, nowProvider())
        val rpmOk: Boolean
        if (rpmFastOk) {
            tel = telAfterFastRpm
            rpmOk = true
            activeRpmCmd = "010C1"
        } else {
            activeRpmCmd = "010C"
            val rpmStdRaw = runCatching { transport.transact("010C", ECU_DISCOVERY_TIMEOUT_MS) }.getOrDefault("")
            val (telAfterStdRpm, stdOk) = applyParsedPid("010C", rpmStdRaw, tel, nowProvider())
            tel = telAfterStdRpm
            rpmOk = stdOk
        }

        val spdFastRaw = runCatching { transport.transact("010D1", PID_POLL_TIMEOUT_MS) }.getOrDefault("")
        val (telAfterFastSpd, spdFastOk) = applyParsedPid("010D1", spdFastRaw, tel, nowProvider())
        val spdOk: Boolean
        if (spdFastOk) {
            tel = telAfterFastSpd
            spdOk = true
            activeSpeedCmd = "010D1"
        } else {
            activeSpeedCmd = "010D"
            val spdStdRaw = runCatching { transport.transact("010D", PID_POLL_TIMEOUT_MS) }.getOrDefault("")
            val (telAfterStdSpd, stdOk) = applyParsedPid("010D", spdStdRaw, tel, nowProvider())
            tel = telAfterStdSpd
            spdOk = stdOk
        }

        val ecuResponding = supported.isNotEmpty() || rpmOk || spdOk
        if (!ecuResponding) {
            val diagHint = ObdProtocolParser.cleanResponse(r00).ifBlank { "NO ECU RESPONSE" }.take(48)
            return ElmHandshakeResult(
                elmInitialized = true,
                elmVersion = elmVersion ?: "ELM327",
                ecuResponding = false,
                protocolName = protocolName,
                supportedPids = emptySet(),
                initialTelemetry = VehicleTelemetry(),
                speedCommandActive = activeSpeedCmd,
                rpmCommandActive = activeRpmCmd,
                errorMessage = "ELM327 ready, waiting for vehicle ECU ($diagHint)"
            )
        }

        return ElmHandshakeResult(
            elmInitialized = true,
            elmVersion = elmVersion ?: "ELM327",
            ecuResponding = true,
            protocolName = protocolName,
            supportedPids = supported,
            initialTelemetry = tel,
            speedCommandActive = activeSpeedCmd,
            rpmCommandActive = activeRpmCmd,
            errorMessage = null
        )
    }

    /**
     * Executes a single primary + optional auxiliary polling cycle, publishing EVERY successful
     * RPM, Speed, and Aux reading immediately via [onTelemetryPublished] without batching or
     * waiting for slower auxiliary PIDs.
     */
    suspend fun executePollingCycle(
        transport: ObdTransport,
        optimizer: PrimaryCommandOptimizer,
        scheduler: AdaptivePidScheduler,
        currentTelemetry: () -> VehicleTelemetry,
        onTelemetryPublished: (VehicleTelemetry, String, Boolean, Long) -> Unit,
        nowProvider: () -> Long = { System.currentTimeMillis() },
        elapsedProvider: () -> Long = { System.nanoTime() / 1_000_000L }
    ): Boolean {
        suspend fun pollOne(cmd: String, timeoutMs: Long): Boolean {
            if (!ObdProtocolParser.isCommandReadOnlySafe(cmd)) return false
            val start = elapsedProvider()
            val response = transport.transact(cmd, timeoutMs)
            val latency = (elapsedProvider() - start).coerceAtLeast(1L)
            val now = nowProvider()
            val (updated, ok) = applyParsedPid(cmd, response, currentTelemetry(), now)
            onTelemetryPublished(updated, cmd, ok, latency)
            return ok
        }

        // 1. Poll RPM immediately and publish right away (with automatic 010C1 -> 010C fallback)
        val rpmCmd = optimizer.rpmCommand
        var rpmOk = pollOne(rpmCmd, PID_POLL_TIMEOUT_MS)
        if (!rpmOk && optimizer.recordRpmResult(rpmCmd, false)) {
            rpmOk = pollOne(optimizer.rpmCommand, PID_POLL_TIMEOUT_MS)
        } else {
            optimizer.recordRpmResult(rpmCmd, rpmOk)
        }

        // 2. Poll Vehicle Speed immediately and publish right away (with automatic 010D1 -> 010D fallback)
        val spdCmd = optimizer.speedCommand
        var spdOk = pollOne(spdCmd, PID_POLL_TIMEOUT_MS)
        if (!spdOk && optimizer.recordSpeedResult(spdCmd, false)) {
            spdOk = pollOne(optimizer.speedCommand, PID_POLL_TIMEOUT_MS)
        } else {
            optimizer.recordSpeedResult(spdCmd, spdOk)
        }

        // 3. Optional auxiliary PID (strictly after speed & RPM have already been published)
        scheduler.nextAuxPid(nowProvider())?.let { auxPid ->
            val auxOk = pollOne(auxPid, AUX_POLL_TIMEOUT_MS)
            scheduler.recordResult(auxPid, auxOk, nowProvider())
        }

        return rpmOk || spdOk
    }

    /**
     * Pure SAE J1979 decoder applying a single read-only PID response to VehicleTelemetry
     * with independent per-sensor timestamps.
     */
    fun applyParsedPid(
        cmd: String,
        rawResponse: String,
        current: VehicleTelemetry,
        nowMs: Long
    ): Pair<VehicleTelemetry, Boolean> {
        if (!ObdProtocolParser.isCommandReadOnlySafe(cmd)) return current to false
        val normalized = ObdProtocolParser.normalizeMode01BasePid(cmd)
        return when (normalized) {
            "010D" -> ObdProtocolParser.parseSpeedKmh(rawResponse)?.let { spd ->
                current.copy(obdSpeedKmh = spd, lastSpeedUpdateMs = nowMs) to true
            } ?: (current to false)

            "010C" -> ObdProtocolParser.parseRpm(rawResponse)?.let { rpm ->
                current.copy(rpm = rpm, lastRpmUpdateMs = nowMs) to true
            } ?: (current to false)

            "012F" -> ObdProtocolParser.parseFuelLevelPct(rawResponse)?.let { fuel ->
                current.copy(fuelLevelPct = fuel, lastFuelUpdateMs = nowMs, lastAuxUpdateMs = nowMs) to true
            } ?: (current to false)

            "0105" -> ObdProtocolParser.parseCoolantTempC(rawResponse)?.let { temp ->
                current.copy(coolantTempC = temp, lastCoolantUpdateMs = nowMs, lastAuxUpdateMs = nowMs) to true
            } ?: (current to false)

            "010F" -> ObdProtocolParser.parseIntakeAirTempC(rawResponse)?.let { iat ->
                current.copy(intakeAirTempC = iat, lastIntakeAirUpdateMs = nowMs, lastAuxUpdateMs = nowMs) to true
            } ?: (current to false)

            "015C" -> ObdProtocolParser.parseEngineOilTempC(rawResponse)?.let { oil ->
                current.copy(engineOilTempC = oil, lastOilTempUpdateMs = nowMs, lastAuxUpdateMs = nowMs) to true
            } ?: (current to false)

            "010B" -> ObdProtocolParser.parseIntakeManifoldKpa(rawResponse)?.let { map ->
                current.copy(intakeManifoldKpa = map, lastMapUpdateMs = nowMs, lastAuxUpdateMs = nowMs) to true
            } ?: (current to false)

            "0133" -> ObdProtocolParser.parseBarometricKpa(rawResponse)?.let { baro ->
                current.copy(barometricKpa = baro, lastBaroUpdateMs = nowMs, lastAuxUpdateMs = nowMs) to true
            } ?: (current to false)

            "0142" -> ObdProtocolParser.parseControlModuleVoltage(rawResponse)?.let { v ->
                current.copy(controlModuleVoltage = v, lastVoltageUpdateMs = nowMs, lastAuxUpdateMs = nowMs) to true
            } ?: (current to false)

            "ATRV" -> ObdProtocolParser.parseAdapterBatteryVoltage(rawResponse)?.let { v ->
                current.copy(adapterBatteryVoltage = v, lastVoltageUpdateMs = nowMs, lastAuxUpdateMs = nowMs) to true
            } ?: (current to false)

            "0104" -> ObdProtocolParser.parseEngineLoadPct(rawResponse)?.let { load ->
                current.copy(engineLoadPct = load, lastLoadUpdateMs = nowMs, lastAuxUpdateMs = nowMs) to true
            } ?: (current to false)

            "0111" -> ObdProtocolParser.parseThrottlePct(rawResponse)?.let { throttle ->
                current.copy(throttlePct = throttle, lastThrottleUpdateMs = nowMs, lastAuxUpdateMs = nowMs) to true
            } ?: (current to false)

            "01A4" -> ObdProtocolParser.parseTransmissionGear(rawResponse)?.let { reading ->
                current.copy(
                    transmissionGear = reading.gear,
                    transmissionGearRatio = reading.ratio,
                    lastGearUpdateMs = nowMs,
                    lastAuxUpdateMs = nowMs
                ) to true
            } ?: (current to false)

            else -> current to false
        }
    }

    /**
     * Reads until ELM327 prompt `>` or deadline, validating EOF and non-blocking availability.
     */
    suspend fun readUntilPrompt(
        input: java.io.InputStream,
        timeoutMs: Long,
        clockMs: () -> Long = { android.os.SystemClock.elapsedRealtime() }
    ): String {
        val sb = StringBuilder()
        val buffer = ByteArray(256)
        val deadline = clockMs() + timeoutMs
        while (clockMs() < deadline) {
            val avail = try {
                input.available()
            } catch (e: IOException) {
                throw e
            }
            if (avail > 0) {
                val readCount = input.read(buffer, 0, avail.coerceAtMost(buffer.size))
                if (readCount == -1) throw IOException("OBD Bluetooth stream closed")
                for (i in 0 until readCount) {
                    val ch = (buffer[i].toInt() and 0xFF).toChar()
                    if (ch == '>') return sb.toString()
                    sb.append(ch)
                }
            } else {
                delay(2L)
            }
        }
        return sb.toString()
    }
}
