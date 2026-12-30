package com.kitt.hud.engine.obd

import java.util.Locale

/**
 * Strictly read-only ELM327 / SAE J1979 OBD-II protocol validator and PID decoder.
 * - Uses only standard read-only ELM327 AT configuration commands and SAE Mode 01 PIDs.
 * - Blocks ECU writes, fault clearing (Mode 04/14), routine controls (Mode 31), and
 *   undocumented manufacturer-specific commands.
 * - Handles real-world Veepeak OBDCheck VP11 & 2020 Ford Explorer CAN responses including
 *   "SEARCHING...", "BUS INIT: OK", command echoes, compact/spaced hex, and multi-ECU replies.
 */
object ObdProtocolParser {

    private val ALLOWED_AT_COMMANDS = setOf(
        "ATZ",
        "ATE0",
        "ATL0",
        "ATS0",
        "ATH0",
        "ATSP0",
        "ATDPN",
        "ATDP",
        "ATI",
        "ATRV"
    )

    private val HARD_ERROR_TOKENS = listOf(
        "NO DATA",
        "UNABLE TO CONNECT",
        "BUS INIT: ERROR",
        "BUS INIT: ...ERROR",
        "BUS ERROR",
        "CAN ERROR",
        "DATA ERROR",
        "FB ERROR",
        "BUFFER FULL",
        "ACT ALERT",
        "LP ALERT",
        "LV RESET",
        "STOPPED",
        "?"
    )

    /** Standard ELM327 initialization sequence. */
    val INIT_COMMANDS = listOf("ATZ", "ATE0", "ATL0", "ATS0", "ATH0", "ATSP0")

    fun isCommandReadOnlySafe(rawCommand: String): Boolean {
        val cmd = rawCommand.trim().uppercase(Locale.US).replace(" ", "")
        if (cmd.isEmpty()) return false
        if (cmd in ALLOWED_AT_COMMANDS) return true
        // Strictly standard Mode 01 live diagnostic PIDs only (e.g., 0100, 010C, 010D, 015C, 0105, 010F, 010B, 0133, 012F, 0142, 0104, 0111)
        if (cmd.length == 4 && cmd.startsWith("01")) {
            val pidHex = cmd.substring(2)
            return pidHex.all { it in '0'..'9' || it in 'A'..'F' }
        }
        // Optimized ELM327 single-frame Mode 01 queries (e.g., 010D1, 010C1) — strictly read-only
        if (cmd.length == 5 && cmd.startsWith("01") && cmd.endsWith("1")) {
            val pidHex = cmd.substring(2, 4)
            return pidHex.all { it in '0'..'9' || it in 'A'..'F' }
        }
        return false
    }

    /** Normalizes optimized single-response Mode 01 commands (e.g., "010D1" -> "010D"). */
    fun normalizeMode01BasePid(rawCommand: String): String {
        val cmd = rawCommand.trim().uppercase(Locale.US).replace(" ", "")
        return if (cmd.length == 5 && cmd.startsWith("01") && cmd.endsWith("1")) {
            cmd.substring(0, 4)
        } else {
            cmd
        }
    }

    fun cleanResponse(raw: String): String {
        return raw
            .replace("\r", "\n")
            .replace(">", "")
            .uppercase(Locale.US)
            .lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .joinToString("\n")
    }

    /**
     * Validates an ELM327 initialization command reply (ATZ, ATE0, ATL0, ATS0, ATH0, ATSP0).
     */
    fun isValidElmInitResponse(command: String, rawResponse: String): Boolean {
        val cleaned = cleanResponse(rawResponse)
        if (cleaned.isBlank()) return false
        if (cleaned.contains("?") || cleaned.contains("ERROR")) return false
        val upperCmd = command.trim().uppercase(Locale.US)
        return when (upperCmd) {
            "ATZ" -> cleaned.contains("ELM327") ||
                cleaned.contains("OBDII") ||
                cleaned.contains("VEEPEAK") ||
                cleaned.contains("OK")
            "ATE0", "ATL0", "ATS0", "ATH0", "ATSP0" -> cleaned.contains("OK")
            else -> !isErrorResponse(cleaned)
        }
    }

    /**
     * Extracts a clean adapter version string from ATZ / ATI responses.
     */
    fun extractElmVersion(rawResponse: String): String? {
        val cleaned = cleanResponse(rawResponse)
        if (cleaned.isBlank()) return null
        val versionLine = cleaned.lines().firstOrNull { line ->
            line.contains("ELM327") || line.contains("OBDII") || line.contains("VEEPEAK")
        } ?: cleaned.lines().firstOrNull { it != "ATZ" && it != "OK" }
        return versionLine?.take(32)
    }

    /**
     * Parses ELM327 ATDPN protocol code into a human-readable bus name for diagnostics.
     */
    fun describeProtocolCode(rawResponse: String): String? {
        val cleaned = cleanResponse(rawResponse)
        if (cleaned.isBlank() || isErrorResponse(cleaned)) return null
        val token = cleaned.lines().lastOrNull { it != "ATDPN" }?.trim() ?: return null
        val code = token.removePrefix("A")
        return when (code) {
            "0" -> "Auto"
            "1" -> "SAE J1850 PWM"
            "2" -> "SAE J1850 VPW"
            "3" -> "ISO 9141-2"
            "4" -> "ISO 14230-4 KWP (5 baud)"
            "5" -> "ISO 14230-4 KWP (fast)"
            "6" -> "ISO 15765-4 CAN (11-bit 500k)"
            "7" -> "ISO 15765-4 CAN (29-bit 500k)"
            "8" -> "ISO 15765-4 CAN (11-bit 250k)"
            "9" -> "ISO 15765-4 CAN (29-bit 250k)"
            "A" -> "SAE J1939 CAN"
            else -> "Protocol $token"
        }
    }

    fun isErrorResponse(cleaned: String): Boolean {
        if (cleaned.isBlank()) return true
        // Remove benign protocol-negotiation progress banners before checking errors
        val filteredLines = cleaned.lines().filterNot { line ->
            line.startsWith("SEARCHING") ||
                (line.startsWith("BUS INIT") && line.endsWith("OK"))
        }
        if (filteredLines.isEmpty()) return true
        val normalized = filteredLines.joinToString(" ")
        if (HARD_ERROR_TOKENS.any { normalized.contains(it) }) return true
        // Standalone "ERROR" token
        if (Regex("""\bERROR\b""").containsMatchIn(normalized)) return true
        // UDS negative response 7F (e.g., "7F 01 12")
        val compact = normalized.replace(" ", "")
        if (compact.startsWith("7F")) return true
        return false
    }

    /**
     * Extracts hex payload bytes for every occurrence of `expectedHeaderHex` (e.g. "410C") across
     * single- or multi-ECU CAN responses, ignoring echoed queries, "SEARCHING...", and CAN framing.
     */
    fun extractAllPayloadFrames(
        rawResponse: String,
        expectedHeaderHex: String,
        expectedByteCount: Int
    ): List<List<Int>> {
        val cleaned = cleanResponse(rawResponse)
        if (isErrorResponse(cleaned)) return emptyList()

        val header = expectedHeaderHex.uppercase(Locale.US)
        val frames = mutableListOf<List<Int>>()

        for (line in cleaned.lines()) {
            if (line.startsWith("SEARCHING") || line.startsWith("BUS INIT")) continue
            val compact = line.replace(" ", "").filter { it in '0'..'9' || it in 'A'..'F' }
            if (compact.length < header.length + 2) continue

            // Scan line for one or more occurrences of the Mode 01 response header (e.g., multi-ECU without newlines)
            var searchStart = 0
            while (searchStart <= compact.length - header.length - 2) {
                val idx = compact.indexOf(header, searchStart)
                if (idx < 0) break
                val payloadStart = idx + header.length
                val neededChars = expectedByteCount * 2
                if (payloadStart + neededChars > compact.length) break

                val bytes = mutableListOf<Int>()
                var valid = true
                for (b in 0 until expectedByteCount) {
                    val pair = compact.substring(payloadStart + b * 2, payloadStart + b * 2 + 2)
                    val parsed = pair.toIntOrNull(16)
                    if (parsed == null) {
                        valid = false
                        break
                    }
                    bytes.add(parsed)
                }
                if (valid && bytes.size == expectedByteCount) {
                    frames.add(bytes)
                    searchStart = payloadStart + neededChars
                } else {
                    searchStart = idx + 2
                }
            }
        }
        return frames
    }

    /**
     * Extracts the first valid hex payload frame immediately following `expectedHeaderHex`.
     */
    fun extractPayloadBytes(
        rawResponse: String,
        expectedHeaderHex: String,
        expectedByteCount: Int = 1
    ): List<Int>? {
        return extractAllPayloadFrames(rawResponse, expectedHeaderHex, expectedByteCount).firstOrNull()
    }

    /**
     * Decodes supported PID bitmask for PID 0100/0120/0140/0160/0180/01A0 (bases 0x01..0xA1).
     * Combines (ORs) bitmaps across ALL responding ECUs (e.g. PCM + TCM on a 2020 Ford Explorer)
     * so no engine PID is hidden when multiple modules reply to 0100.
     */
    fun parseSupportedPids(rawResponse: String, queryPidHex: String): Set<String> {
        val normalizedQuery = queryPidHex.trim().uppercase(Locale.US)
        val baseOffset = when (normalizedQuery) {
            "0100" -> 0x01
            "0120" -> 0x21
            "0140" -> 0x41
            "0160" -> 0x61
            "0180" -> 0x81
            "01A0" -> 0xA1
            else -> return emptySet()
        }
        val expectedHeader = "41${normalizedQuery.takeLast(2)}"
        val frames = extractAllPayloadFrames(rawResponse, expectedHeader, expectedByteCount = 4)
        if (frames.isEmpty()) return emptySet()

        var combinedMask = 0L
        for (bytes in frames) {
            val mask = (bytes[0].toLong() shl 24) or
                (bytes[1].toLong() shl 16) or
                (bytes[2].toLong() shl 8) or
                bytes[3].toLong()
            combinedMask = combinedMask or mask
        }

        val supported = mutableSetOf<String>()
        for (bit in 0 until 32) {
            val isSet = ((combinedMask ushr (31 - bit)) and 1L) == 1L
            if (isSet) {
                val pidNum = baseOffset + bit
                supported.add(String.format(Locale.US, "01%02X", pidNum))
            }
        }
        return supported
    }

    /** PID 010D: Vehicle Speed in km/h (0..255). No arbitrary correction factors. */
    fun parseSpeedKmh(rawResponse: String): Double? {
        val bytes = extractPayloadBytes(rawResponse, "410D", expectedByteCount = 1) ?: return null
        val speed = bytes[0]
        if (speed !in 0..255) return null
        return speed.toDouble()
    }

    /** PID 010C: Engine RPM = ((A * 256) + B) / 4. Genuine 0 RPM is valid. */
    fun parseRpm(rawResponse: String): Int? {
        val bytes = extractPayloadBytes(rawResponse, "410C", expectedByteCount = 2) ?: return null
        val rpm = ((bytes[0] * 256) + bytes[1]) / 4
        if (rpm !in 0..16383) return null
        return rpm
    }

    /** PID 012F: Fuel Tank Level Input (%) = A * 100 / 255. */
    fun parseFuelLevelPct(rawResponse: String): Double? {
        val bytes = extractPayloadBytes(rawResponse, "412F", expectedByteCount = 1) ?: return null
        return (bytes[0] * 100.0 / 255.0).coerceIn(0.0, 100.0)
    }

    /** PID 0105: Engine Coolant Temperature (°C) = A - 40. */
    fun parseCoolantTempC(rawResponse: String): Double? {
        val bytes = extractPayloadBytes(rawResponse, "4105", expectedByteCount = 1) ?: return null
        val temp = bytes[0] - 40.0
        if (temp < -40.0 || temp > 215.0) return null
        return temp
    }

    /** PID 010B: Intake Manifold Absolute Pressure (kPa) = A. */
    fun parseIntakeManifoldKpa(rawResponse: String): Double? {
        val bytes = extractPayloadBytes(rawResponse, "410B", expectedByteCount = 1) ?: return null
        return bytes[0].toDouble()
    }

    /** PID 0133: Absolute Barometric Pressure (kPa) = A. */
    fun parseBarometricKpa(rawResponse: String): Double? {
        val bytes = extractPayloadBytes(rawResponse, "4133", expectedByteCount = 1) ?: return null
        val baro = bytes[0].toDouble()
        if (baro < 50.0 || baro > 120.0) return null
        return baro
    }

    /** PID 0142: Control Module Voltage (V) = ((A * 256) + B) / 1000. */
    fun parseControlModuleVoltage(rawResponse: String): Double? {
        val bytes = extractPayloadBytes(rawResponse, "4142", expectedByteCount = 2) ?: return null
        val volts = ((bytes[0] * 256) + bytes[1]) / 1000.0
        if (volts < 5.0 || volts > 20.0) return null
        return volts
    }

    /** ELM327 ATRV: Adapter Battery Voltage (e.g. "14.2V"). */
    fun parseAdapterBatteryVoltage(rawResponse: String): Double? {
        val cleaned = cleanResponse(rawResponse)
        if (isErrorResponse(cleaned)) return null
        val match = Regex("""(\d{1,2}\.\d{1,2})V?""").find(cleaned) ?: return null
        val volts = match.groupValues[1].toDoubleOrNull() ?: return null
        if (volts < 5.0 || volts > 20.0) return null
        return volts
    }

    /** PID 0104: Calculated Engine Load (%) = A * 100 / 255. */
    fun parseEngineLoadPct(rawResponse: String): Double? {
        val bytes = extractPayloadBytes(rawResponse, "4104", expectedByteCount = 1) ?: return null
        return (bytes[0] * 100.0 / 255.0).coerceIn(0.0, 100.0)
    }

    /** PID 0111: Throttle Position (%) = A * 100 / 255. */
    fun parseThrottlePct(rawResponse: String): Double? {
        val bytes = extractPayloadBytes(rawResponse, "4111", expectedByteCount = 1) ?: return null
        return (bytes[0] * 100.0 / 255.0).coerceIn(0.0, 100.0)
    }

    /** PID 010F: Intake Air Temperature (°C) = A - 40. */
    fun parseIntakeAirTempC(rawResponse: String): Double? {
        val bytes = extractPayloadBytes(rawResponse, "410F", expectedByteCount = 1) ?: return null
        val temp = bytes[0] - 40.0
        if (temp < -40.0 || temp > 215.0) return null
        return temp
    }

    /** PID 015C: Engine Oil Temperature (°C) = A - 40. */
    fun parseEngineOilTempC(rawResponse: String): Double? {
        val bytes = extractPayloadBytes(rawResponse, "415C", expectedByteCount = 1) ?: return null
        val temp = bytes[0] - 40.0
        if (temp < -40.0 || temp > 215.0) return null
        return temp
    }

    /** Decoded SAE J1979 PID 01A4 (Transmission Actual Gear). */
    data class TransmissionGearReading(
        val gear: Int,
        val ratio: Double?
    )

    /**
     * PID 01A4: Transmission Actual Gear, 4 data bytes A B C D.
     * A0 = actual-gear supported, A1 = gear-ratio supported; gear is the low nibble of B
     * (0 = neutral, 1..15 = gear, where 1 may also mean reverse); ratio = (256C + D) / 1000.
     * Returns null when no responding module reports the gear as supported, so an unsupported
     * Explorer TCM falls back honestly instead of displaying an invented gear. With multi-ECU
     * replies the first frame that actually supports the gear wins.
     */
    fun parseTransmissionGear(rawResponse: String): TransmissionGearReading? {
        val frames = extractAllPayloadFrames(rawResponse, "41A4", expectedByteCount = 4)
        val bytes = frames.firstOrNull { (it[0] and 0x01) != 0 } ?: return null
        val gear = bytes[1] and 0x0F
        val ratio = if ((bytes[0] and 0x02) != 0) {
            ((bytes[2] * 256) + bytes[3]) / 1000.0
        } else {
            null
        }
        if (ratio != null && (ratio < 0.0 || ratio > 65.535)) return null
        return TransmissionGearReading(gear = gear, ratio = ratio)
    }
}
