package app.squitter.ui

import android.Manifest
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.squitter.data.settings.WatchItem
import app.squitter.data.settings.WatchKind
import app.squitter.domain.Aircraft
import app.squitter.ui.map.AircraftMap
import app.squitter.ui.sheets.AircraftListContent
import app.squitter.ui.sheets.FilterSheetContent
import app.squitter.ui.sheets.LayersSheetContent
import app.squitter.ui.theme.SquitterColors
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import kotlinx.coroutines.launch

/** Where the map screen can send the user. */
data class MapNavigation(
    val openDiscover: () -> Unit,
    val openSettings: () -> Unit,
    val openAlerts: () -> Unit,
    val openAr: () -> Unit,
    val openCompass: () -> Unit,
    val openRaw: (String) -> Unit,
)

private enum class Sheet { NONE, LAYERS, FILTERS, LIST }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MapScreen(viewModel: SquitterViewModel, nav: MapNavigation) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val overlayData by viewModel.overlayData.collectAsStateWithLifecycle()
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var sheetHeightPx by remember { mutableStateOf(0) }
    var sheet by rememberSaveable { mutableStateOf(Sheet.NONE) }
    var menuOpen by remember { mutableStateOf(false) }
    var pickPlaybackTime by remember { mutableStateOf(false) }

    val locationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        viewModel.onLocationPermissionChanged()
    }
    val requestLocation = {
        locationPermission.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
    }

    LifecycleResumeEffect(viewModel) {
        viewModel.onForegroundChanged(true)
        onPauseOrDispose { viewModel.onForegroundChanged(false) }
    }

    BackHandler(enabled = state.search.active || state.selectedHex != null || state.playback != null) {
        when {
            state.search.active -> viewModel.onSearchActiveChanged(false)
            state.selectedHex != null -> viewModel.select(null)
            else -> viewModel.stopPlayback()
        }
    }

    val selected = state.selected
    val detailActions = DetailActions(
        onFollowChanged = viewModel::setFollowing,
        onClose = { viewModel.select(null) },
        onShowRaw = nav.openRaw,
        onWatch = { ac ->
            viewModel.updateSettings { s ->
                if (s.alerts.watchlist.any { it.kind == WatchKind.HEX && it.value == ac.hex }) s
                else s.copy(alerts = s.alerts.copy(watchlist = s.alerts.watchlist + WatchItem(WatchKind.HEX, ac.hex, label = Format.title(ac))))
            }
            scope.launch {
                val r = snackbar.showSnackbar(
                    "${Format.title(ac)} added to your watchlist" + if (!state.settings.alerts.enabled) ". Turn on alerts to get notified." else "",
                    actionLabel = "Alerts",
                )
                if (r == androidx.compose.material3.SnackbarResult.ActionPerformed) nav.openAlerts()
            }
        },
    )

    CompositionLocalFormat(state.settings.units) {
        BoxWithConstraints(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            val wide = maxWidth >= 720.dp
            val sidePanelOpen = wide && (selected != null || sheet == Sheet.LIST)
            val sideWidth = 380.dp

            AircraftMap(
                settings = state.settings,
                overlayData = overlayData,
                initialCamera = viewModel.initialCamera,
                frameInput = viewModel::frame,
                cameraCommands = viewModel.cameraCommands,
                onAircraftTapped = viewModel::select,
                onFeatureInfo = viewModel::showFeatureInfo,
                onViewportChanged = viewModel::onViewportChanged,
                onUserMovedMap = { viewModel.setFollowing(false) },
                bottomPadding = with(density) { (if (selected != null && !wide) sheetHeightPx else 0).toDp() },
                endPadding = if (sidePanelOpen) sideWidth else 0.dp,
                modifier = Modifier.fillMaxSize(),
            )

            // Top: search, alerts and notices.
            Column(
                Modifier
                    .statusBarsPadding()
                    .padding(horizontal = 12.dp, vertical = 8.dp)
                    .fillMaxWidth(if (sidePanelOpen) 1f - sideWidth / maxWidth else 1f),
            ) {
                Box {
                    SearchPill(
                        count = state.allAircraft.size,
                        onClick = { viewModel.onSearchActiveChanged(true) },
                        onMenu = { menuOpen = true },
                    )
                    Box(Modifier.align(Alignment.TopEnd)) {
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            DropdownMenuItem(text = { Text("Discover") }, onClick = { menuOpen = false; nav.openDiscover() })
                            DropdownMenuItem(
                                text = { Text(if (state.worldwideMilitary) "Hide worldwide military" else "Show worldwide military") },
                                onClick = { menuOpen = false; viewModel.setWorldwideMilitary(!state.worldwideMilitary) },
                            )
                            DropdownMenuItem(text = { Text("Replay history") }, onClick = { menuOpen = false; pickPlaybackTime = true })
                            DropdownMenuItem(text = { Text("AR view") }, onClick = { menuOpen = false; nav.openAr() })
                            DropdownMenuItem(text = { Text("Compass: what's that plane?") }, onClick = { menuOpen = false; nav.openCompass() })
                            DropdownMenuItem(text = { Text("Alerts & watchlist") }, onClick = { menuOpen = false; nav.openAlerts() })
                            DropdownMenuItem(text = { Text("Settings") }, onClick = { menuOpen = false; nav.openSettings() })
                        }
                    }
                }
                if (state.emergencies.isNotEmpty() && state.playback == null) {
                    Spacer(Modifier.height(8.dp))
                    EmergencyStrip(state.emergencies, onClick = viewModel::focusOn)
                }
                val notices = buildList {
                    state.status.error?.let { add(Triple(it, SquitterColors.Emergency, null)) }
                    state.ognError?.let { add(Triple(it, SquitterColors.Emergency, null)) }
                    if (state.status.areaTruncated && state.playback == null) add(Triple("Zoom in to see all traffic in view", SquitterColors.Accent, null))
                    if (state.filterActive) add(Triple("Filter on", SquitterColors.Mlat, { sheet = Sheet.FILTERS }))
                    if (state.worldwideMilitary) add(Triple("Worldwide military: ${state.worldwide.size}", SquitterColors.Military, { viewModel.setWorldwideMilitary(false) }))
                }
                AnimatedVisibility(notices.isNotEmpty(), enter = fadeIn(), exit = fadeOut()) {
                    Row(Modifier.padding(top = 8.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        notices.forEach { (text, color, onClick) -> Notice(text, color, onClick) }
                    }
                }
            }

            // Right-hand map controls.
            Column(
                Modifier
                    .align(Alignment.CenterEnd)
                    .padding(end = if (sidePanelOpen) sideWidth + 12.dp else 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                MapFab("Map layers", AppIcons.Layers) { sheet = Sheet.LAYERS }
                MapFab(if (state.filterActive) "Filters (on)" else "Filters", AppIcons.Filter, highlighted = state.filterActive) { sheet = Sheet.FILTERS }
                SmallFloatingActionButton(onClick = { sheet = if (sheet == Sheet.LIST) Sheet.NONE else Sheet.LIST }, containerColor = MaterialTheme.colorScheme.surface) {
                    Icon(Icons.Filled.List, contentDescription = "List aircraft in view")
                }
                SmallFloatingActionButton(
                    onClick = {
                        if (!viewModel.flyToMyLocation()) {
                            requestLocation()
                            viewModel.updateSettings { it.copy(map = it.map.copy(showMyLocation = true)) }
                        }
                    },
                    containerColor = MaterialTheme.colorScheme.surface,
                ) { Icon(Icons.Filled.LocationOn, contentDescription = "My location") }
            }

            // Bottom-left: legend and data attribution, above the sheet.
            Column(
                Modifier
                    .align(Alignment.BottomStart)
                    .then(if (selected == null || wide) Modifier.navigationBarsPadding() else Modifier)
                    .padding(start = 10.dp, bottom = with(density) { (if (selected != null && !wide) sheetHeightPx else 0).toDp() } + 10.dp),
            ) {
                if (state.settings.map.colorByAltitude && (selected == null || wide) && state.playback == null) {
                    AltitudeLegend(Modifier.width(170.dp).padding(bottom = 6.dp))
                }
                state.attribution?.let {
                    Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f))
                }
            }

            // Playback controls.
            state.playback?.let { pb ->
                PlaybackBar(
                    playback = pb,
                    bounds = viewModel.playbackBounds(),
                    onPlayPause = viewModel::setPlaybackPlaying,
                    onSeek = viewModel::seekPlayback,
                    onSpeed = viewModel::setPlaybackSpeed,
                    onExit = viewModel::stopPlayback,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .padding(12.dp)
                        .padding(bottom = with(density) { (if (selected != null && !wide) sheetHeightPx else 0).toDp() })
                        .fillMaxWidth(if (sidePanelOpen) 1f - sideWidth / maxWidth else 1f),
                )
            }

            // Detail: bottom sheet on phones, side panel on wide screens.
            if (!wide) {
                AnimatedVisibility(
                    visible = selected != null,
                    modifier = Modifier.align(Alignment.BottomCenter),
                    enter = slideInVertically { it } + fadeIn(),
                    exit = slideOutVertically { it } + fadeOut(),
                ) {
                    var last by remember { mutableStateOf<Aircraft?>(null) }
                    if (selected != null) last = selected
                    last?.let { ac ->
                        DetailSheet(
                            aircraft = ac,
                            detail = state.detail,
                            inView = state.selectedInView,
                            following = state.following,
                            playback = state.playback != null,
                            actions = detailActions,
                            modifier = Modifier.onSizeChanged { sheetHeightPx = it.height },
                        )
                    }
                }
            } else {
                AnimatedVisibility(
                    visible = sidePanelOpen,
                    modifier = Modifier.align(Alignment.CenterEnd),
                    enter = slideInHorizontally { it } + fadeIn(),
                    exit = slideOutHorizontally { it } + fadeOut(),
                ) {
                    Surface(
                        Modifier.width(sideWidth).fillMaxHeight(),
                        color = MaterialTheme.colorScheme.surface,
                        shadowElevation = 12.dp,
                    ) {
                        Column(Modifier.statusBarsPadding().navigationBarsPadding()) {
                            if (selected != null) {
                                DetailSidePanel(selected, state.detail, state.selectedInView, state.following, state.playback != null, detailActions)
                            } else {
                                Row(Modifier.padding(start = 8.dp, top = 8.dp)) {
                                    IconButton(onClick = { sheet = Sheet.NONE }) { Icon(Icons.Filled.Close, contentDescription = "Close list") }
                                }
                                val vp = viewModel.currentViewport()
                                AircraftListContent(viewModel.aircraftInView(), vp?.lat, vp?.lon, onChoose = viewModel::focusOn)
                            }
                        }
                    }
                }
            }

            SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 80.dp))

            if (state.search.active) {
                SearchOverlay(
                    state = state.search,
                    onQueryChanged = viewModel::onSearchQueryChanged,
                    onResultChosen = viewModel::onSearchResultChosen,
                    onClose = { viewModel.onSearchActiveChanged(false) },
                )
            }

            // Modal sheets (list is a side panel on wide screens).
            val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = sheet != Sheet.LIST)
            if (sheet != Sheet.NONE && !(wide && sheet == Sheet.LIST)) {
                ModalBottomSheet(onDismissRequest = { sheet = Sheet.NONE }, sheetState = sheetState, containerColor = MaterialTheme.colorScheme.surface) {
                    when (sheet) {
                        Sheet.LAYERS -> LayersSheetContent(state.settings, viewModel::updateSettings, onNeedLocation = requestLocation, onOpenSettings = { sheet = Sheet.NONE; nav.openSettings() })
                        Sheet.FILTERS -> FilterSheetContent(state.settings, viewModel::updateSettings)
                        Sheet.LIST -> {
                            val vp = viewModel.currentViewport()
                            AircraftListContent(viewModel.aircraftInView(), vp?.lat, vp?.lon, onChoose = { sheet = Sheet.NONE; viewModel.focusOn(it) })
                        }
                        Sheet.NONE -> Unit
                    }
                }
            }

            state.featureInfo?.let { info ->
                AlertDialog(
                    onDismissRequest = { viewModel.showFeatureInfo(null) },
                    confirmButton = { TextButton(onClick = { viewModel.showFeatureInfo(null) }) { Text("Close") } },
                    title = { Text(info.title) },
                    text = { Text(info.body, style = MaterialTheme.typography.bodyMedium) },
                )
            }

            if (pickPlaybackTime) {
                PlaybackTimePicker(
                    bounds = viewModel.playbackBounds(),
                    onDismiss = { pickPlaybackTime = false },
                    onPick = { t -> pickPlaybackTime = false; viewModel.startPlayback(t) },
                )
            }
        }
    }
}

@Composable
fun CompositionLocalFormat(units: app.squitter.data.settings.UnitSettings, content: @Composable () -> Unit) {
    val format = remember(units) { Format(units) }
    androidx.compose.runtime.CompositionLocalProvider(LocalFormat provides format, content = content)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PlaybackTimePicker(bounds: LongRange, onDismiss: () -> Unit, onPick: (Long) -> Unit) {
    var step by remember { mutableStateOf(0) }
    val zone = ZoneId.systemDefault()
    val latest = Instant.ofEpochMilli(bounds.last).atZone(zone)
    val dateState = rememberDatePickerState(
        initialSelectedDateMillis = latest.toLocalDate().atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
        selectableDates = object : SelectableDates {
            override fun isSelectableDate(utcTimeMillis: Long): Boolean =
                utcTimeMillis >= bounds.first - 86_400_000 && utcTimeMillis <= bounds.last
        },
    )
    val timeState = rememberTimePickerState(initialHour = latest.hour, initialMinute = latest.minute)
    if (step == 0) {
        DatePickerDialog(
            onDismissRequest = onDismiss,
            confirmButton = { TextButton(onClick = { step = 1 }) { Text("Next") } },
            dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        ) { DatePicker(state = dateState) }
    } else {
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("Replay from") },
            text = {
                Column {
                    TimePicker(state = timeState)
                    Text("Each 30 minutes of history is a ~20 MB download.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val date = Instant.ofEpochMilli(dateState.selectedDateMillis ?: bounds.last).atZone(ZoneOffset.UTC).toLocalDate()
                    val t = date.atTime(LocalTime.of(timeState.hour, timeState.minute)).atZone(zone).toInstant().toEpochMilli()
                    onPick(t)
                }) { Text("Replay") }
            },
            dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        )
    }
}

@Composable
private fun MapFab(description: String, icon: androidx.compose.ui.graphics.vector.ImageVector, highlighted: Boolean = false, onClick: () -> Unit) {
    SmallFloatingActionButton(
        onClick = onClick,
        containerColor = if (highlighted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface,
        contentColor = if (highlighted) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
    ) {
        Icon(icon, contentDescription = description)
    }
}

@Composable
private fun SearchPill(count: Int, onClick: () -> Unit, onMenu: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
        shadowElevation = 6.dp,
        modifier = Modifier.fillMaxWidth().height(52.dp),
    ) {
        Row(Modifier.padding(start = 18.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Search, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(12.dp))
            Text("Search flight, reg or hex", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            if (count > 0) {
                Text("$count", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
            }
            IconButton(onClick = onMenu) { Icon(Icons.Filled.MoreVert, contentDescription = "More") }
        }
    }
}

@Composable
private fun EmergencyStrip(emergencies: List<Aircraft>, onClick: (Aircraft) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        emergencies.forEach { ac ->
            Row(
                Modifier.clip(RoundedCornerShape(20.dp)).background(SquitterColors.Emergency).clickable { onClick(ac) }.padding(horizontal = 12.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Filled.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.onError, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    listOfNotNull(ac.squawk, Format.title(ac), ac.emergency?.label).joinToString(" · "),
                    color = MaterialTheme.colorScheme.onError,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}

@Composable
private fun Notice(text: String, dotColor: androidx.compose.ui.graphics.Color, onClick: (() -> Unit)?) {
    Row(
        Modifier
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.92f))
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(dotColor))
        Spacer(Modifier.width(8.dp))
        Text(text, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurface)
    }
}
