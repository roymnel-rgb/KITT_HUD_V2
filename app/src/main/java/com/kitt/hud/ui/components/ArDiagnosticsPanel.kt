package com.kitt.hud.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Snapshot of everything the AR positioning stack knows, for the diagnostics screen. */
data class ArDiagnostics(
    val modeInUse: String,
    val preferredEngine: String,
    val arCoreAvailability: String,
    val cameraGranted: Boolean,
    val locationGranted: Boolean,
    val sessionState: String,
    val cameraTracking: String,
    val earthState: String,
    val earthTracking: Boolean,
    val horizontalAccuracyM: Double?,
    val verticalAccuracyM: Double?,
    val headingAccuracyDeg: Double?,
    val vps: String,
    val fallbackReason: String,
    val error: String?,
    val frames: Long,
    val targetCount: Int = 0,
    val anchorsTracking: Int = 0,
    val chevronsVisible: Int = 0,
    val headingCorrectionDeg: Double = 0.0,
    val packageName: String,
    val registeredSha1: String,
    val installedSha1: String?,
    val signingMatches: Boolean,
    val sensorHeadingDeg: Float?,
    val sensorPitchDeg: Float?,
    val sensorRollDeg: Float?
)

private val DiagBg = Color(0xF2071016)
private val DiagCyan = Color(0xFF38E8FF)
private val DiagOk = Color(0xFF3DFF8A)
private val DiagWarn = Color(0xFFFFC857)
private val DiagBad = Color(0xFFFF5A5A)

private fun fmt(v: Double?, unit: String) = if (v == null) "—" else "%.1f %s".format(v, unit)

@Composable
fun ArDiagnosticsPanel(
    d: ArDiagnostics,
    onToggleEngine: () -> Unit,
    onInstallOrUpdate: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(modifier.fillMaxSize().background(DiagBg).testTag("ar_diagnostics_panel")) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("AR DIAGNOSTICS", color = DiagCyan, fontWeight = FontWeight.ExtraBold, fontSize = 18.sp, modifier = Modifier.weight(1f))
                Text(
                    "CLOSE", color = Color.White, fontWeight = FontWeight.Bold,
                    modifier = Modifier.background(Color(0xFF1B2A33), RoundedCornerShape(10.dp))
                        .clickable(onClick = onClose).padding(horizontal = 14.dp, vertical = 8.dp)
                        .testTag("ar_diag_close")
                )
            }
            Section("POSITIONING")
            Row2("Mode in use", d.modeInUse, if (d.modeInUse.startsWith("GEOSPATIAL")) DiagOk else DiagWarn)
            Row2("Preferred engine", d.preferredEngine)
            Row2("Fallback reason", d.fallbackReason, if (d.fallbackReason.contains("LOCKED")) DiagOk else DiagWarn)
            Section("PERMISSIONS & ARCORE")
            Row2("ARCore availability", d.arCoreAvailability, if (d.arCoreAvailability == "SUPPORTED_INSTALLED") DiagOk else DiagWarn)
            Row2("Camera permission", if (d.cameraGranted) "GRANTED" else "DENIED", if (d.cameraGranted) DiagOk else DiagBad)
            Row2("Location permission", if (d.locationGranted) "GRANTED" else "DENIED", if (d.locationGranted) DiagOk else DiagBad)
            Section("SESSION")
            Row2("Session", d.sessionState, if (d.sessionState == "RUNNING") DiagOk else DiagWarn)
            Row2("Camera tracking", d.cameraTracking, if (d.cameraTracking == "TRACKING") DiagOk else DiagWarn)
            Row2("Earth / authorization", d.earthState, if (d.earthState == "ENABLED") DiagOk else if (d.earthState == "NONE") DiagWarn else DiagBad)
            Row2("Geospatial tracking", if (d.earthTracking) "TRACKING" else "NOT TRACKING", if (d.earthTracking) DiagOk else DiagWarn)
            Row2("Horizontal accuracy", fmt(d.horizontalAccuracyM, "m"))
            Row2("Vertical accuracy", fmt(d.verticalAccuracyM, "m"))
            Row2("Heading accuracy", fmt(d.headingAccuracyDeg, "°"))
            Row2("VPS coverage", d.vps, if (d.vps == "AVAILABLE") DiagOk else DiagWarn)
            Row2("Frames", d.frames.toString())
            Row2("Arrows planned (route ahead)", d.targetCount.toString(), if (d.targetCount > 0) DiagOk else DiagBad)
            Row2("Arrows anchored", d.anchorsTracking.toString(), if (d.anchorsTracking > 0) DiagOk else DiagWarn)
            Row2("Heading correction (GPS vs AR)", "%+.0f°".format(d.headingCorrectionDeg), if (kotlin.math.abs(d.headingCorrectionDeg) < 3) DiagOk else DiagWarn)
            Row2("Arrows on screen", d.chevronsVisible.toString(), if (d.chevronsVisible > 0) DiagOk else DiagWarn)
            Row2("Last error", d.error ?: "none", if (d.error == null) DiagOk else DiagBad)
            Section("SENSOR FALLBACK (GPS + COMPASS + PITCH)")
            Row2("Heading", d.sensorHeadingDeg?.let { "%.0f°".format(it) } ?: "—")
            Row2("Pitch", d.sensorPitchDeg?.let { "%.0f°".format(it) } ?: "—")
            Row2("Roll", d.sensorRollDeg?.let { "%.0f°".format(it) } ?: "—")
            Section("APP SIGNING (ARCORE KEYLESS AUTH)")
            Row2("Package", d.packageName)
            Row2("Registered SHA-1", d.registeredSha1, small = true)
            Row2("Installed SHA-1", d.installedSha1 ?: "unreadable", small = true)
            Row2("Match", if (d.signingMatches) "MATCH" else "MISMATCH", if (d.signingMatches) DiagOk else DiagBad)

            Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button2("USE ${if (d.preferredEngine == "SENSOR") "ARCORE" else "SENSOR ONLY"}", onToggleEngine, Modifier.weight(1f).testTag("ar_diag_toggle_engine"))
                Button2("INSTALL / UPDATE AR", onInstallOrUpdate, Modifier.weight(1f).testTag("ar_diag_install"))
            }
        }
    }
}

@Composable private fun Section(t: String) =
    Text(t, color = DiagCyan, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.padding(top = 10.dp))

@Composable private fun Row2(label: String, value: String, color: Color = Color.White, small: Boolean = false) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = Color(0xFF93A1AE), fontSize = 13.sp, modifier = Modifier.weight(0.45f))
        Text(value, color = color, fontSize = if (small) 10.sp else 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(0.55f))
    }
}

@Composable private fun Button2(t: String, onClick: () -> Unit, modifier: Modifier) {
    Text(
        t, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 12.sp,
        modifier = modifier.background(Color(0xFF12303A), RoundedCornerShape(12.dp))
            .border(BorderStroke(1.dp, DiagCyan.copy(alpha = 0.6f)), RoundedCornerShape(12.dp))
            .clickable(onClick = onClick).padding(vertical = 12.dp)
    )
}
