package com.kitt.hud.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Hotel
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.LocalGasStation
import androidx.compose.material.icons.filled.LocalParking
import androidx.compose.material.icons.filled.LocationCity
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Restaurant
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kitt.hud.engine.route.LatLng
import com.kitt.hud.engine.search.Place
import com.kitt.hud.engine.search.PlaceHistory
import com.kitt.hud.engine.search.PlaceKind
import com.kitt.hud.engine.search.PlaceSearchRepository
import com.kitt.hud.engine.search.SearchResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private val Cyan = Color(0xFF3FD0FF)
private val PanelBg = Color(0xF2080C12)

fun placeKindIcon(kind: PlaceKind): ImageVector = when (kind) {
    PlaceKind.FUEL -> Icons.Filled.LocalGasStation
    PlaceKind.FOOD -> Icons.Filled.Restaurant
    PlaceKind.LODGING -> Icons.Filled.Hotel
    PlaceKind.PARKING -> Icons.Filled.LocalParking
    PlaceKind.SHOP -> Icons.Filled.ShoppingCart
    PlaceKind.ADDRESS, PlaceKind.STREET -> Icons.Filled.Home
    PlaceKind.CITY -> Icons.Filled.LocationCity
    else -> Icons.Filled.Place
}

/**
 * Full-screen destination search: street addresses, street names and points of interest
 * (online), with saved places and recents that keep working with no connection.
 */
@Composable
fun NavSearchPanel(
    near: LatLng?,
    repo: PlaceSearchRepository,
    history: PlaceHistory,
    onPick: (Place) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    var query by remember { mutableStateOf("") }
    var online by remember { mutableStateOf<List<Place>>(emptyList()) }
    var offlineNote by remember { mutableStateOf(false) }
    var searching by remember { mutableStateOf(false) }
    var historyTick by remember { mutableStateOf(0) }
    val focus = remember { FocusRequester() }

    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }

    // Debounced search-as-you-type: one request per pause, never per keystroke.
    LaunchedEffect(query) {
        if (query.trim().length < 3) {
            online = emptyList(); offlineNote = false; searching = false
            return@LaunchedEffect
        }
        searching = true
        delay(450)
        val res = withContext(Dispatchers.IO) { repo.search(query, near) }
        when (res) {
            is SearchResult.Found -> { online = res.places; offlineNote = false }
            is SearchResult.Unavailable -> { online = emptyList(); offlineNote = true }
        }
        searching = false
    }

    val local = remember(query, historyTick) { history.filter(query) }
    val savedNames = remember(historyTick, online, local) { history.saved().toSet() }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(PanelBg)
            .testTag("nav_search_panel")
    ) {
        Column(Modifier.fillMaxSize().padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.weight(1f).focusRequester(focus).testTag("nav_search_field"),
                    singleLine = true,
                    leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null, tint = Cyan) },
                    placeholder = { Text("Search address, street or place", color = Color(0xFF7A8794)) },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { }),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = Color.White, unfocusedTextColor = Color.White,
                        focusedBorderColor = Cyan, unfocusedBorderColor = Color(0xFF2B3948),
                        cursorColor = Cyan
                    )
                )
                IconButton(onClick = onClose, modifier = Modifier.testTag("nav_search_close")) {
                    Icon(Icons.Filled.Close, contentDescription = "Close search", tint = Color.White)
                }
            }
            Text(
                text = when {
                    offlineNote -> "SEARCH OFFLINE: SHOWING SAVED AND RECENT PLACES"
                    searching -> "SEARCHING…"
                    query.isBlank() -> "SAVED AND RECENT"
                    else -> "RESULTS"
                },
                color = if (offlineNote) Color(0xFFFFB347) else Color(0xFF7A8794),
                fontSize = 11.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(top = 10.dp, bottom = 6.dp)
            )
            val rows = (online + local).distinctBy { "${it.name}|${"%.4f".format(it.lat)}|${"%.4f".format(it.lng)}" }
            LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(rows) { p ->
                    val isSaved = savedNames.any { it.name == p.name && Math.abs(it.lat - p.lat) < 1e-4 }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Color(0xFF0E151D), RoundedCornerShape(10.dp))
                            .clickable { onPick(p) }
                            .padding(horizontal = 12.dp, vertical = 10.dp)
                            .testTag("nav_search_result"),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(placeKindIcon(p.kind), contentDescription = null, tint = Cyan, modifier = Modifier.size(24.dp))
                        Column(Modifier.weight(1f).padding(start = 12.dp)) {
                            Text(p.name, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (p.subtitle.isNotBlank()) {
                                Text(p.subtitle, color = Color(0xFF93A1AE), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        IconButton(onClick = { history.toggleSaved(p); historyTick++ }) {
                            Icon(
                                if (isSaved) Icons.Filled.Star else Icons.Filled.StarBorder,
                                contentDescription = if (isSaved) "Remove from saved" else "Save place",
                                tint = if (isSaved) Color(0xFFFFD34D) else Color(0xFF7A8794)
                            )
                        }
                    }
                }
            }
        }
    }
}
