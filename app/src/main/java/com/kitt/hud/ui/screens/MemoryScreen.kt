package com.kitt.hud.ui.screens

import android.net.Uri
import android.widget.MediaController
import android.widget.VideoView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoMode
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.kitt.hud.data.local.JourneyEntity
import com.kitt.hud.data.local.JourneyPointEntity
import com.kitt.hud.data.model.ActiveJourneyState
import com.kitt.hud.data.model.JourneyRecordingDiagnostics
import com.kitt.hud.data.model.SpeedUnit
import com.kitt.hud.data.model.SystemWatchState
import com.kitt.hud.engine.memory.JourneySummaryBundle
import com.kitt.hud.engine.memory.PeriodSummary
import com.kitt.hud.engine.memory.RecordedVideoClip
import com.kitt.hud.ui.components.HamburgerMenuButton
import com.kitt.hud.ui.components.JourneyRouteMapView
import com.kitt.hud.ui.theme.LocalKittColors
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class MemoryTab(val label: String, val tag: String) {
    JOURNEYS("JOURNEYS", "memory_tab_journeys"),
    ROUTE_MAP("ROUTE MAP", "memory_tab_route_map"),
    DIAGNOSTICS("DIAGNOSTICS", "memory_tab_diagnostics"),
    VIDEOS("VIDEOS", "memory_tab_videos")
}

@Composable
fun MemoryScreen(
    activeJourney: ActiveJourneyState,
    journeyDiagnostics: JourneyRecordingDiagnostics,
    journeys: List<JourneyEntity>,
    journeySummaries: JourneySummaryBundle,
    selectedJourneyId: Long?,
    selectedJourneyPoints: List<JourneyPointEntity>,
    videos: List<RecordedVideoClip>,
    watchState: SystemWatchState,
    unit: SpeedUnit,
    autoTripDetectionEnabled: Boolean,
    onSelectJourney: (Long?) -> Unit,
    onToggleJourneyRecording: () -> Unit,
    onToggleAutoTripDetection: () -> Unit,
    onExportJourneyCsv: (JourneyEntity) -> Unit,
    onExportJourneyGpx: (JourneyEntity) -> Unit,
    onOpenVisionForVideo: () -> Unit,
    onShareVideo: (File) -> Unit,
    onDeleteVideo: (File) -> Unit,
    onDeleteJourney: (Long) -> Unit,
    onOpenMenu: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalKittColors.current
    val dateFmt = remember { SimpleDateFormat("MMM d, yyyy • h:mm a", Locale.US) }
    val timeFmt = remember { SimpleDateFormat("h:mm:ss a", Locale.US) }

    var activeTab by remember { mutableStateOf(MemoryTab.JOURNEYS) }
    var playingVideo by remember { mutableStateOf<RecordedVideoClip?>(null) }
    var pendingDeleteJourney by remember { mutableStateOf<JourneyEntity?>(null) }

    val selectedJourney = remember(journeys, selectedJourneyId) {
        journeys.firstOrNull { it.id == selectedJourneyId } ?: journeys.firstOrNull()
    }

    // Ensure selectedJourneyId is synchronized with the most recent journey when opening Route Map
    LaunchedEffect(selectedJourney?.id) {
        if (selectedJourney != null && selectedJourneyId != selectedJourney.id) {
            onSelectJourney(selectedJourney.id)
        }
    }

    val distFactor = if (unit == SpeedUnit.MPH) 1.0 else 1.60934

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.background)
            .testTag("memory_screen")
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Top Header: Title + Tabs + Auto-Trip + Start/Stop Journey Controls
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "K.I.T.T. MEMORY",
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                        color = colors.labelAmber
                    )
                    // Tab selector strip
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        MemoryTab.entries.forEach { tab ->
                            val selected = tab == activeTab
                            Box(
                                modifier = Modifier
                                    .background(
                                        if (selected) colors.ledRedDim else colors.panelSurface,
                                        RoundedCornerShape(6.dp)
                                    )
                                    .border(
                                        1.dp,
                                        if (selected) colors.ledRed else colors.panelBorder,
                                        RoundedCornerShape(6.dp)
                                    )
                                    .clickable { activeTab = tab }
                                    .padding(horizontal = 10.dp, vertical = 6.dp)
                                    .testTag(tab.tag)
                            ) {
                                Text(
                                    text = tab.label,
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                    color = if (selected) colors.textPrimary else colors.textMuted
                                )
                            }
                        }
                    }
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Optional Automatic Trip Detection toggle
                    Row(
                        modifier = Modifier
                            .background(
                                if (autoTripDetectionEnabled) colors.ledGreenDim else colors.panelSurface,
                                RoundedCornerShape(6.dp)
                            )
                            .border(
                                1.dp,
                                if (autoTripDetectionEnabled) colors.ledGreen else colors.panelBorder,
                                RoundedCornerShape(6.dp)
                            )
                            .clickable(onClick = onToggleAutoTripDetection)
                            .padding(horizontal = 8.dp, vertical = 7.dp)
                            .testTag("memory_auto_trip_toggle"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.AutoMode,
                            contentDescription = "Toggle automatic trip detection",
                            tint = if (autoTripDetectionEnabled) colors.ledGreen else colors.textMuted,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = if (autoTripDetectionEnabled) "AUTO-TRIP ON" else "AUTO-TRIP OFF",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                            color = if (autoTripDetectionEnabled) colors.ledGreen else colors.textMuted
                        )
                    }

                    Button(
                        onClick = onToggleJourneyRecording,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (activeJourney.isRecordingJourney) colors.ledRed else colors.ledGreen
                        ),
                        modifier = Modifier.testTag("memory_toggle_journey_button")
                    ) {
                        Icon(
                            imageVector = if (activeJourney.isRecordingJourney) Icons.Filled.Stop else Icons.Filled.FiberManualRecord,
                            contentDescription = "Start or stop journey recording",
                            tint = if (activeJourney.isRecordingJourney) colors.textPrimary else colors.background,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = if (activeJourney.isRecordingJourney) "STOP TRIP" else "START TRIP",
                            color = if (activeJourney.isRecordingJourney) colors.textPrimary else colors.background,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            // Live Active Journey Telemetry Banner
            if (activeJourney.isRecordingJourney) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.ledRedDim, RoundedCornerShape(8.dp))
                        .border(1.dp, colors.ledRed, RoundedCornerShape(8.dp))
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                        .testTag("memory_active_journey_banner"),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val autoBadge = if (activeJourney.autoDetected) " [AUTO]" else ""
                    Text(
                        text = "RECORDING$autoBadge • ${formatDuration(activeJourney.elapsedSec)} (MOV ${formatDuration(activeJourney.movingTimeSec)})",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        color = colors.textPrimary
                    )
                    Text(
                        text = String.format(
                            Locale.US,
                            "DIST: %.2f %s • AVG: %.1f • MAX: %.1f %s • GPS PTS: %d",
                            activeJourney.distanceMiles * distFactor,
                            unit.distanceLabel,
                            activeJourney.avgSpeedMph * distFactor,
                            activeJourney.maxSpeedMph * distFactor,
                            unit.label,
                            activeJourney.samplesLogged
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.labelAmber
                    )
                }
            }

            // Main Content Area based on selected tab
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            ) {
                when (activeTab) {
                    MemoryTab.JOURNEYS -> JourneysHistoryTab(
                        journeys = journeys,
                        summaries = journeySummaries,
                        selectedJourneyId = selectedJourney?.id,
                        unit = unit,
                        distFactor = distFactor,
                        dateFmt = dateFmt,
                        onOpenRouteMap = { journey ->
                            onSelectJourney(journey.id)
                            activeTab = MemoryTab.ROUTE_MAP
                        },
                        onRequestDelete = { journey ->
                            pendingDeleteJourney = journey
                        }
                    )

                    MemoryTab.ROUTE_MAP -> RouteMapDetailTab(
                        journey = selectedJourney,
                        points = selectedJourneyPoints.takeIf { it.firstOrNull()?.journeyId == selectedJourney?.id }.orEmpty(),
                        unit = unit,
                        distFactor = distFactor,
                        dateFmt = dateFmt,
                        timeFmt = timeFmt,
                        onExportCsv = onExportJourneyCsv,
                        onExportGpx = onExportJourneyGpx,
                        onRequestDelete = { pendingDeleteJourney = it }
                    )

                    MemoryTab.DIAGNOSTICS -> JourneyDiagnosticsTab(
                        diagnostics = journeyDiagnostics,
                        activeJourney = activeJourney,
                        unit = unit,
                        distFactor = distFactor,
                        timeFmt = timeFmt
                    )

                    MemoryTab.VIDEOS -> RecordedVideosTab(
                        videos = videos,
                        dateFmt = dateFmt,
                        onOpenVisionForVideo = onOpenVisionForVideo,
                        onPlayVideo = { playingVideo = it },
                        onShareVideo = onShareVideo,
                        onDeleteVideo = onDeleteVideo
                    )
                }
            }

            // Footer: Universal Menu + Storage & Background Service Guard Status
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                HamburgerMenuButton(onClick = onOpenMenu)
                val freeStr = watchState.freeStorageGb?.let { String.format(Locale.US, "%.1f GB FREE", it) } ?: "---"
                val svcText = if (journeyDiagnostics.serviceRunning) "BG LOGGER: ACTIVE" else "BG LOGGER: STANDBY"
                Text(
                    text = "$svcText • STORAGE: $freeStr • THERMAL: ${watchState.thermalStatusLabel}",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (watchState.thermalSevere) colors.ledRed else colors.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        // Delete Journey Confirmation Modal Overlay (landscape-safe, sibling scrim avoids semantics merging)
        pendingDeleteJourney?.let { target ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(colors.background.copy(alpha = 0.82f))
                    .clickable(onClick = { pendingDeleteJourney = null })
            )
            Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .fillMaxWidth(0.62f)
                    .background(colors.panelSurface, RoundedCornerShape(12.dp))
                    .border(2.dp, colors.ledRed, RoundedCornerShape(12.dp))
                    .padding(16.dp)
                    .testTag("delete_journey_confirmation_dialog"),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "DELETE RECORDED JOURNEY?",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = colors.ledRed
                )
                Text(
                    text = String.format(
                        Locale.US,
                        "Permanently delete the journey from %s (%.2f %s, %s) and all its recorded GPS route coordinates?",
                        dateFmt.format(Date(target.startTimeMs)),
                        target.distanceMiles * distFactor,
                        unit.distanceLabel,
                        formatDuration(target.durationSec)
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textPrimary
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(
                        onClick = { pendingDeleteJourney = null },
                        modifier = Modifier.testTag("cancel_delete_journey_button")
                    ) {
                        Text("CANCEL", color = colors.labelAmber, fontWeight = FontWeight.Bold)
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Button(
                        onClick = {
                            onDeleteJourney(target.id)
                            pendingDeleteJourney = null
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = colors.ledRed),
                        modifier = Modifier.testTag("confirm_delete_journey_button")
                    ) {
                        Text("DELETE", color = colors.textPrimary, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        // In-app Video Playback Overlay
        playingVideo?.let { clip ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(colors.background.copy(alpha = 0.96f))
                    .padding(16.dp)
            ) {
                Column(modifier = Modifier.fillMaxSize()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "PLAYBACK: ${clip.name}",
                            style = MaterialTheme.typography.titleMedium,
                            color = colors.labelAmber
                        )
                        IconButton(onClick = { playingVideo = null }) {
                            Icon(
                                imageVector = Icons.Filled.Close,
                                contentDescription = "Close video playback",
                                tint = colors.textPrimary
                            )
                        }
                    }
                    AndroidView(
                        factory = { ctx ->
                            VideoView(ctx).apply {
                                setVideoURI(Uri.fromFile(clip.file))
                                val mc = MediaController(ctx)
                                mc.setAnchorView(this)
                                setMediaController(mc)
                                start()
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                    )
                }
            }
        }
    }
}

@Composable
private fun JourneysHistoryTab(
    journeys: List<JourneyEntity>,
    summaries: JourneySummaryBundle,
    selectedJourneyId: Long?,
    unit: SpeedUnit,
    distFactor: Double,
    dateFmt: SimpleDateFormat,
    onOpenRouteMap: (JourneyEntity) -> Unit,
    onRequestDelete: (JourneyEntity) -> Unit
) {
    val colors = LocalKittColors.current
    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Cumulative + Daily / Weekly / Monthly / Annual Mileage Summary Strip
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("memory_summaries_row"),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            listOf(
                summaries.cumulative,
                summaries.daily,
                summaries.weekly,
                summaries.monthly,
                summaries.annual
            ).forEach { summary ->
                PeriodSummaryCard(
                    summary = summary,
                    unit = unit,
                    distFactor = distFactor,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        // Chronological Journey List
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .background(colors.panelSurface, RoundedCornerShape(10.dp))
                .border(1.dp, colors.panelBorder, RoundedCornerShape(10.dp))
                .padding(10.dp)
        ) {
            Text(
                text = "RECORDED JOURNEYS (${journeys.size}) — TAP ANY TRIP TO VIEW ROUTE MAP & EXPORT",
                style = MaterialTheme.typography.labelMedium,
                color = colors.labelAmber
            )
            Spacer(modifier = Modifier.height(6.dp))
            if (journeys.isEmpty()) {
                Text(
                    text = "Tap TRIP in AR Navigation or START TRIP here. Tap STOP to save, then select your journey to see the route. VIDEO records dashcam clips separately.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textMuted
                )
            } else {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.testTag("memory_journey_list")
                ) {
                    items(journeys, key = { it.id }) { j ->
                        val isSelected = j.id == selectedJourneyId
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(colors.background, RoundedCornerShape(8.dp))
                                .border(
                                    1.dp,
                                    if (isSelected) colors.ledRed else colors.panelBorder,
                                    RoundedCornerShape(8.dp)
                                )
                                .padding(horizontal = 10.dp, vertical = 6.dp)
                                .testTag("journey_item_${j.id}"),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable { onOpenRouteMap(j) }
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = dateFmt.format(Date(j.startTimeMs)),
                                        style = MaterialTheme.typography.titleMedium,
                                        color = colors.textPrimary
                                    )
                                    if (j.autoDetected) {
                                        Text(
                                            text = "AUTO",
                                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                            color = colors.ledGreen,
                                            modifier = Modifier
                                                .background(colors.ledGreenDim, RoundedCornerShape(4.dp))
                                                .padding(horizontal = 5.dp, vertical = 1.dp)
                                        )
                                    }
                                    if (!j.isCompleted) {
                                        Text(
                                            text = "LIVE",
                                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                            color = colors.ledRed,
                                            modifier = Modifier
                                                .background(colors.ledRedDim, RoundedCornerShape(4.dp))
                                                .padding(horizontal = 5.dp, vertical = 1.dp)
                                        )
                                    }
                                }
                                Text(
                                    text = String.format(
                                        Locale.US,
                                        "%.2f %s • %s • AVG %.1f / MAX %.1f %s",
                                        j.distanceMiles * distFactor,
                                        unit.distanceLabel,
                                        formatDuration(j.durationSec),
                                        j.avgSpeedMph * distFactor,
                                        j.maxSpeedMph * distFactor,
                                        unit.label
                                    ),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = colors.labelAmber
                                )
                                val fuelStr = j.estimatedFuelUsedGallons?.let {
                                    String.format(Locale.US, " • EST FUEL: %.2f GAL", it)
                                } ?: ""
                                Text(
                                    text = "MOV: ${formatDuration(j.movingTimeSec)} • STOP: ${formatDuration(j.stationaryTimeSec)} • GPS PTS: ${j.routePointsCount} • OBD: ${j.syncedObdSamples}$fuelStr",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.textMuted
                                )
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconButton(
                                    onClick = { onOpenRouteMap(j) },
                                    modifier = Modifier.testTag("open_map_journey_${j.id}")
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Map,
                                        contentDescription = "View recorded route map",
                                        tint = colors.ledGreen
                                    )
                                }
                                IconButton(
                                    enabled = j.isCompleted,
                                    onClick = { onRequestDelete(j) },
                                    modifier = Modifier.testTag("delete_journey_${j.id}")
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Delete,
                                        contentDescription = "Delete recorded journey",
                                        tint = colors.textMuted
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PeriodSummaryCard(
    summary: PeriodSummary,
    unit: SpeedUnit,
    distFactor: Double,
    modifier: Modifier = Modifier
) {
    val colors = LocalKittColors.current
    Column(
        modifier = modifier
            .background(colors.panelSurface, RoundedCornerShape(8.dp))
            .border(1.dp, colors.panelBorder, RoundedCornerShape(8.dp))
            .padding(horizontal = 8.dp, vertical = 4.dp)
    ) {
        Text(
            text = summary.label,
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
            color = colors.textMuted,
            maxLines = 1
        )
        Text(
            text = String.format(Locale.US, "%.1f %s", summary.totalMiles * distFactor, unit.distanceLabel),
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
            color = colors.labelAmber,
            maxLines = 1
        )
        Text(
            text = "${summary.tripCount} TRIPS • ${formatDuration(summary.totalDurationSec)}",
            style = MaterialTheme.typography.labelSmall,
            color = colors.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun RouteMapDetailTab(
    journey: JourneyEntity?,
    points: List<JourneyPointEntity>,
    unit: SpeedUnit,
    distFactor: Double,
    dateFmt: SimpleDateFormat,
    timeFmt: SimpleDateFormat,
    onExportCsv: (JourneyEntity) -> Unit,
    onExportGpx: (JourneyEntity) -> Unit,
    onRequestDelete: (JourneyEntity) -> Unit
) {
    val colors = LocalKittColors.current
    if (journey == null) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(colors.panelSurface, RoundedCornerShape(10.dp))
                .border(1.dp, colors.panelBorder, RoundedCornerShape(10.dp)),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "Record a journey first to inspect its interactive GPS route map and telemetry statistics.",
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textMuted
            )
        }
        return
    }

    val track = remember(points) {
        points.filter { com.kitt.hud.engine.memory.JourneyAnalyticsAndExport.isValidGpsSample(it.latitude, it.longitude, it.accuracyMeters) }
            .sortedBy { it.timestampMs }
    }
    var cursor by remember(journey.id) { mutableStateOf<Int?>(null) }
    var playing by remember(journey.id) { mutableStateOf(false) }
    val current = cursor?.let { track.getOrNull(it) }
    LaunchedEffect(playing, journey.id, track.size) {
        if (playing && track.size > 1) {
            val step = (track.size + 299) / 300
            while ((cursor ?: 0) < track.lastIndex) {
                kotlinx.coroutines.delay(100L)
                cursor = ((cursor ?: 0) + step).coerceAtMost(track.lastIndex)
            }
            playing = false
        }
    }
    Row(
        modifier = Modifier.fillMaxSize(),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Left: Interactive Web Mercator Route Map
        JourneyRouteMapView(
            points = points,
            journeyId = journey.id,
            live = !journey.isCompleted,
            replayTime = current?.timestampMs,
            modifier = Modifier
                .weight(1.45f)
                .fillMaxHeight()
        )

        // Right: Complete Journey Statistics & Export Actions
        Column(
            modifier = Modifier
                .weight(0.95f)
                .fillMaxHeight()
                .background(colors.panelSurface, RoundedCornerShape(10.dp))
                .border(1.dp, colors.panelBorder, RoundedCornerShape(10.dp))
                .padding(10.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = "JOURNEY TELEMETRY SUMMARY",
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                color = colors.labelAmber
            )
            Text(
                text = dateFmt.format(Date(journey.startTimeMs)),
                style = MaterialTheme.typography.titleMedium,
                color = colors.textPrimary
            )

            if (journey.isCompleted && track.size >= 2) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = {
                            if (!playing && (cursor == null || cursor == track.lastIndex)) cursor = 0
                            playing = !playing
                        },
                        modifier = Modifier.testTag("trip_replay")
                    ) { Text(if (playing) "PAUSE" else "REPLAY") }
                    Text(current?.let { timeFmt.format(Date(it.timestampMs)) } ?: "GPS TRACK",
                        color = colors.textPrimary, style = MaterialTheme.typography.labelMedium)
                }
                androidx.compose.material3.Slider(
                    value = (cursor ?: 0).toFloat(),
                    valueRange = 0f..track.lastIndex.toFloat(),
                    onValueChange = { playing = false; cursor = it.toInt().coerceIn(0, track.lastIndex) },
                    modifier = Modifier.fillMaxWidth().testTag("trip_timeline")
                )
                val speeds = remember(track, unit) { track.map { p ->
                    (p.gpsSpeedKmh ?: p.obdSpeedKmh)?.times(if (unit == SpeedUnit.MPH) 0.621371192 else 1.0)
                } }
                val heights = remember(track, unit) { track.map { p ->
                    p.altitudeMeters?.times(if (unit == SpeedUnit.MPH) 3.28084 else 1.0)
                } }
                TripGraph("SPEED", unit.label, speeds, cursor, colors.ledGreen)
                TripGraph("ALTITUDE", if (unit == SpeedUnit.MPH) "ft" else "m", heights, cursor, colors.labelAmber)
            }
            StatRow("START / END", "${timeFmt.format(Date(journey.startTimeMs))} → ${timeFmt.format(Date(journey.endTimeMs))}")
            StatRow("TOTAL DISTANCE", String.format(Locale.US, "%.2f %s", journey.distanceMiles * distFactor, unit.distanceLabel), colors.labelAmber)
            StatRow("TOTAL DURATION", formatDuration(journey.durationSec))
            StatRow("MOVING TIME", formatDuration(journey.movingTimeSec), colors.ledGreen)
            StatRow("STATIONARY TIME", formatDuration(journey.stationaryTimeSec))
            StatRow("AVERAGE SPEED", String.format(Locale.US, "%.1f %s", journey.avgSpeedMph * distFactor, unit.label))
            StatRow("MAXIMUM SPEED", String.format(Locale.US, "%.1f %s", journey.maxSpeedMph * distFactor, unit.label), colors.ledRed)
            StatRow(
                "EST. FUEL USED",
                journey.estimatedFuelUsedGallons?.let { String.format(Locale.US, "%.2f GAL", it) } ?: "INSUFFICIENT DATA"
            )
            StatRow("GPS / OBD POINTS", "${points.size} GPS • ${journey.syncedObdSamples} OBD")

            Spacer(modifier = Modifier.height(4.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Button(
                    onClick = { onExportCsv(journey) },
                    colors = ButtonDefaults.buttonColors(containerColor = colors.ledGreen),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("export_csv_button")
                ) {
                    Icon(Icons.Filled.Download, contentDescription = "Export CSV", tint = colors.background, modifier = Modifier.size(15.dp))
                    Spacer(modifier = Modifier.width(3.dp))
                    Text("CSV", color = colors.background, fontWeight = FontWeight.Bold)
                }
                Button(
                    onClick = { onExportGpx(journey) },
                    colors = ButtonDefaults.buttonColors(containerColor = colors.labelAmber),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("export_gpx_button")
                ) {
                    Icon(Icons.Filled.Share, contentDescription = "Export GPX", tint = colors.background, modifier = Modifier.size(15.dp))
                    Spacer(modifier = Modifier.width(3.dp))
                    Text("GPX", color = colors.background, fontWeight = FontWeight.Bold)
                }
            }

            OutlinedButton(
                enabled = journey.isCompleted,
                onClick = { onRequestDelete(journey) },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("route_map_delete_button")
            ) {
                Icon(Icons.Filled.Delete, contentDescription = "Delete journey", tint = colors.ledRed, modifier = Modifier.size(15.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text("DELETE JOURNEY", color = colors.ledRed)
            }
        }
    }
}

@Composable
private fun JourneyDiagnosticsTab(
    diagnostics: JourneyRecordingDiagnostics,
    activeJourney: ActiveJourneyState,
    unit: SpeedUnit,
    distFactor: Double,
    timeFmt: SimpleDateFormat
) {
    val colors = LocalKittColors.current
    val lastTsText = if (diagnostics.lastLocationTimestampMs > 0L) {
        timeFmt.format(Date(diagnostics.lastLocationTimestampMs))
    } else {
        "NONE YET"
    }
    val accuracyText = diagnostics.lastAccuracyMeters?.let { String.format(Locale.US, "±%.1f m", it) } ?: "---"
    val distText = String.format(Locale.US, "%.3f %s", activeJourney.distanceMiles * distFactor, unit.distanceLabel)

    val itemsList = listOf(
        Triple("GPS PERMISSION", if (diagnostics.gpsPermissionGranted) "GRANTED" else "DENIED", if (diagnostics.gpsPermissionGranted) colors.ledGreen else colors.ledRed),
        Triple("GPS FIX STATUS", if (diagnostics.hasGpsFix) "FIX LOCKED" else if (diagnostics.gpsProviderEnabled) "SEARCHING" else "PROVIDER OFF", if (diagnostics.hasGpsFix) colors.ledGreen else colors.ledAmber),
        Triple("LOCATION ACCURACY", accuracyText, colors.labelAmber),
        Triple("RECORDING SERVICE", if (diagnostics.serviceRunning) "FOREGROUND ACTIVE" else "STANDBY", if (diagnostics.serviceRunning) colors.ledGreen else colors.textMuted),
        Triple("RECORDED GPS POINTS", "${diagnostics.recordedPointsCount} PTS", colors.textPrimary),
        Triple("LAST LOCATION TIME", lastTsText, colors.textPrimary),
        Triple("CURRENT TRIP DISTANCE", distText, colors.labelAmber),
        Triple("LOCAL STORAGE STATUS", diagnostics.localStorageStatus, if (diagnostics.localStorageStatus.startsWith("LOW")) colors.ledRed else colors.ledGreen),
        Triple("LAST RECORDING ERROR", diagnostics.lastError ?: "NONE", if (diagnostics.lastError == null) colors.ledGreen else colors.ledRed)
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.panelSurface, RoundedCornerShape(10.dp))
            .border(1.dp, colors.panelBorder, RoundedCornerShape(10.dp))
            .padding(horizontal = 10.dp, vertical = 6.dp)
            .verticalScroll(rememberScrollState())
            .testTag("memory_diagnostics_panel"),
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "JOURNEY LOGGING DIAGNOSTICS (REAL-TIME SENSOR & SERVICE STATE)",
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                color = colors.labelAmber
            )
            if (diagnostics.recoveredJourneyCount > 0) {
                Text(
                    text = "RECOVERED TRIPS: ${diagnostics.recoveredJourneyCount}",
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                    color = colors.ledGreen
                )
            }
        }

        itemsList.chunked(3).forEach { rowItems ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                rowItems.forEach { (label, value, valueColor) ->
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .background(colors.background, RoundedCornerShape(6.dp))
                            .border(1.dp, colors.panelBorder, RoundedCornerShape(6.dp))
                            .padding(horizontal = 8.dp, vertical = 5.dp)
                    ) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.textMuted,
                            maxLines = 1
                        )
                        Text(
                            text = value,
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                            color = valueColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RecordedVideosTab(
    videos: List<RecordedVideoClip>,
    dateFmt: SimpleDateFormat,
    onOpenVisionForVideo: () -> Unit,
    onPlayVideo: (RecordedVideoClip) -> Unit,
    onShareVideo: (File) -> Unit,
    onDeleteVideo: (File) -> Unit
) {
    val colors = LocalKittColors.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.panelSurface, RoundedCornerShape(10.dp))
            .border(1.dp, colors.panelBorder, RoundedCornerShape(10.dp))
            .padding(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "SEGMENTED RAW VIDEO CLIPS (${videos.size})",
                style = MaterialTheme.typography.labelLarge,
                color = colors.labelAmber
            )
            OutlinedButton(onClick = onOpenVisionForVideo) {
                Text("OPEN VIDEO RECORDER", color = colors.labelAmber)
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        if (videos.isEmpty()) {
            Text(
                text = "No dashcam video clips saved yet. Record original footage from VISION AR (no embedded overlays) for playback, offline lane testing, or sharing to Google Drive.",
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textMuted
            )
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(videos, key = { it.file.absolutePath }) { clip ->
                    val sizeMb = clip.sizeBytes / (1024.0 * 1024.0)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(colors.background, RoundedCornerShape(8.dp))
                            .border(1.dp, colors.panelBorder, RoundedCornerShape(8.dp))
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = clip.name,
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                                color = colors.textPrimary,
                                maxLines = 1
                            )
                            Text(
                                text = String.format(
                                    Locale.US,
                                    "%.1f MB • %s",
                                    sizeMb,
                                    dateFmt.format(Date(clip.lastModifiedMs))
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.textMuted
                            )
                        }
                        Row {
                            IconButton(onClick = { onPlayVideo(clip) }) {
                                Icon(
                                    imageVector = Icons.Filled.PlayArrow,
                                    contentDescription = "Play recorded clip",
                                    tint = colors.ledGreen
                                )
                            }
                            IconButton(onClick = { onShareVideo(clip.file) }) {
                                Icon(
                                    imageVector = Icons.Filled.Share,
                                    contentDescription = "Share clip via Android or Google Drive",
                                    tint = colors.labelAmber
                                )
                            }
                            IconButton(onClick = { onDeleteVideo(clip.file) }) {
                                Icon(
                                    imageVector = Icons.Filled.Delete,
                                    contentDescription = "Delete video clip",
                                    tint = colors.ledRed
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StatRow(
    label: String,
    value: String,
    valueColor: Color? = null
) {
    val colors = LocalKittColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.background, RoundedCornerShape(6.dp))
            .padding(horizontal = 8.dp, vertical = 5.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = colors.textMuted
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
            color = valueColor ?: colors.textPrimary
        )
    }
}

private fun formatDuration(sec: Long): String {
    val safe = sec.coerceAtLeast(0L)
    val h = safe / 3600
    val m = (safe % 3600) / 60
    val s = safe % 60
    return if (h > 0) String.format(Locale.US, "%dh %02dm %02ds", h, m, s)
    else String.format(Locale.US, "%02dm %02ds", m, s)
}


@Composable
private fun TripGraph(label: String, unit: String, values: List<Double?>, cursor: Int?, tint: Color) {
    val data = remember(values) { values.filterNotNull().filter { it.isFinite() } }
    if (data.isEmpty() || values.size < 2) return
    val low = remember(data) { data.minOrNull() ?: 0.0 }
    val high = remember(data) { data.maxOrNull() ?: 0.0 }
    val value = if (cursor == null) String.format(Locale.US, "%.0f–%.0f %s", low, high, unit)
        else values.getOrNull(cursor)?.let { String.format(Locale.US, "%.1f %s", it, unit) } ?: "—"
    StatRow(label, value, tint)
    androidx.compose.foundation.Canvas(Modifier.fillMaxWidth().height(42.dp).background(Color(0xFF09131B))) {
        val dx = size.width / values.lastIndex
        val span = (high - low).coerceAtLeast(1.0)
        var prev: androidx.compose.ui.geometry.Offset? = null
        values.forEachIndexed { index, v ->
            val pt = v?.takeIf { it.isFinite() }?.let {
                androidx.compose.ui.geometry.Offset(index * dx, size.height - 3f - ((it - low) / span).toFloat() * (size.height - 6f))
            }
            if (pt != null) prev?.let { drawLine(tint, it, pt, strokeWidth = 2.5f) }
            prev = pt
        }
        cursor?.let {
            val x = dx * it
            drawLine(Color.White, androidx.compose.ui.geometry.Offset(x, 0f), androidx.compose.ui.geometry.Offset(x, size.height), 3f)
        }
    }
}
