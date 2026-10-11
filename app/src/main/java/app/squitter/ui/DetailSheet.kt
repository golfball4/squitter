package app.squitter.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Velocity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.squitter.data.detail.FlightRoute
import app.squitter.domain.Aircraft
import app.squitter.domain.Geo
import app.squitter.domain.PositionSource
import app.squitter.ui.theme.SquitterColors
import coil3.compose.AsyncImage
import java.time.Year
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Actions the detail view can trigger outside itself. */
data class DetailActions(
    val onFollowChanged: (Boolean) -> Unit,
    val onClose: () -> Unit,
    val onShowRaw: (String) -> Unit,
    val onWatch: (Aircraft) -> Unit,
)

/**
 * Drag behaviour of the phone detail sheet. The sheet rests at a peek height; dragging up
 * anywhere grows it to full height, after which the content scrolls. Dragging down (once the
 * content is back at the top) shrinks it to the peek, and further down closes it.
 */
private class SheetDragState(
    private val scope: CoroutineScope,
    peek: Float,
    full: Float,
    private val onClose: () -> Unit,
) {
    var peekPx by mutableFloatStateOf(peek)
        private set
    var fullPx by mutableFloatStateOf(full)
        private set
    /** Current maximum height of the content area. */
    var height by mutableFloatStateOf(peek)
        private set
    /** How far the sheet has been pulled down below its resting place. */
    var offset by mutableFloatStateOf(0f)
        private set

    private var settle: Job? = null
    private var startedExpanded = false
    private var moved = false

    val expanded: Boolean get() = height >= fullPx - 1f

    fun resize(peek: Float, full: Float) {
        val wasExpanded = expanded && moved.not() && settle?.isActive != true
        peekPx = peek
        fullPx = full
        height = if (wasExpanded) full else height.coerceIn(peek, full)
    }

    fun onGestureStart() {
        settle?.cancel()
        startedExpanded = expanded
        moved = false
    }

    /** Applies a vertical drag delta; returns how much of it the sheet used. */
    fun drag(dy: Float): Float {
        var left = dy
        if (left < 0) {
            // Up: first undo any pull-down, then grow towards full height.
            val fromOffset = maxOf(left, -offset)
            offset += fromOffset
            left -= fromOffset
            val grow = maxOf(left, height - fullPx)
            height -= grow
            left -= grow
        } else if (left > 0) {
            // Down: shrink towards the peek, then pull the whole sheet down.
            val shrink = minOf(left, height - peekPx)
            height -= shrink
            left -= shrink
            offset += left
            left = 0f
        }
        val used = dy - left
        if (used != 0f) moved = true
        return used
    }

    /** Settles after a gesture; returns true if the sheet moved during it. */
    fun release(velocity: Float): Boolean {
        if (!moved) return false
        moved = false
        settle = scope.launch {
            when {
                offset > peekPx * 0.3f || (offset > 0f && velocity > FLING) -> {
                    animate(offset, offset + peekPx + 600f, animationSpec = tween(180)) { v, _ -> offset = v }
                    onClose()
                }
                offset > 0f -> animate(offset, 0f, animationSpec = spring()) { v, _ -> offset = v }
                else -> {
                    val delta = height - (if (startedExpanded) fullPx else peekPx)
                    val expand = when {
                        velocity < -FLING -> true
                        velocity > FLING -> false
                        startedExpanded -> delta > -SNAP_PX
                        else -> delta > SNAP_PX
                    }
                    animateHeight(if (expand) fullPx else peekPx)
                }
            }
        }
        return true
    }

    fun toggle() {
        settle?.cancel()
        settle = scope.launch { animateHeight(if (expanded) peekPx else fullPx) }
    }

    private suspend fun animateHeight(target: Float) =
        animate(height, target, animationSpec = spring(stiffness = Spring.StiffnessMediumLow)) { v, _ -> height = v }

    companion object {
        const val FLING = 1_200f
        const val SNAP_PX = 120f
    }
}

/** Bottom sheet on phones: swipe up anywhere to expand, pull down to collapse or close. */
@Composable
fun DetailSheet(
    aircraft: Aircraft,
    detail: DetailState,
    inView: Boolean,
    following: Boolean,
    playback: Boolean,
    actions: DetailActions,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val currentOnClose by rememberUpdatedState(actions.onClose)
    val scroll = rememberScrollState()

    BoxWithConstraints(modifier.fillMaxWidth()) {
        // Full height is capped by the content so there's no dead zone when it's short.
        var contentPx by remember { mutableIntStateOf(0) }
        val peekMax = with(density) { minOf(400.dp, maxHeight * 0.55f).toPx() }
        val fullMax = with(density) { (maxHeight - 96.dp).toPx() }
        val full = (if (contentPx > 0) minOf(fullMax, contentPx.toFloat()) else fullMax).coerceAtLeast(1f)
        val peek = minOf(peekMax, full)
        val sheet = remember { SheetDragState(scope, peek, full) { currentOnClose() } }
        LaunchedEffect(peek, full) { sheet.resize(peek, full) }

        // Drags inside the scrolling content arrive here: up grows the sheet before the content
        // scrolls; down shrinks/closes it once the content can't scroll any further up.
        val nested = remember(sheet) {
            object : NestedScrollConnection {
                override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                    if (source != NestedScrollSource.UserInput) return Offset.Zero
                    return if (available.y < 0 || sheet.offset > 0f) Offset(0f, sheet.drag(available.y)) else Offset.Zero
                }

                override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                    if (source != NestedScrollSource.UserInput || available.y <= 0f) return Offset.Zero
                    return Offset(0f, sheet.drag(available.y))
                }

                override suspend fun onPreFling(available: Velocity): Velocity =
                    if (sheet.release(available.y)) available else Velocity.Zero
            }
        }

        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .graphicsLayer { translationY = sheet.offset }
                .pointerInput(sheet) {
                    // Mark the start of every gesture, whichever child ends up handling it.
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        sheet.onGestureStart()
                    }
                }
                .nestedScroll(nested)
                // Drags on parts that don't scroll (the handle) move the sheet directly.
                .draggable(
                    state = rememberDraggableState { dy -> sheet.drag(dy) },
                    orientation = Orientation.Vertical,
                    onDragStopped = { v -> sheet.release(v) },
                ),
            shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 2.dp,
            shadowElevation = 12.dp,
        ) {
            Column(Modifier.navigationBarsPadding()) {
                Box(
                    Modifier.fillMaxWidth().clickable { sheet.toggle() }.padding(vertical = 10.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(Modifier.size(width = 36.dp, height = 4.dp).clip(CircleShape).background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)))
                }
                Column(
                    Modifier
                        .heightIn(max = with(density) { sheet.height.toDp() })
                        .verticalScroll(scroll),
                ) {
                    Column(
                        Modifier
                            .onSizeChanged { contentPx = it.height }
                            .padding(horizontal = 18.dp)
                            .padding(bottom = 14.dp),
                    ) {
                        DetailContent(aircraft, detail, inView, following, playback, expanded = true, onToggleExpanded = { sheet.toggle() }, actions)
                    }
                }
            }
        }
    }
}

/** Side panel on tablets / landscape: always expanded and scrollable. */
@Composable
fun DetailSidePanel(
    aircraft: Aircraft,
    detail: DetailState,
    inView: Boolean,
    following: Boolean,
    playback: Boolean,
    actions: DetailActions,
    modifier: Modifier = Modifier,
) {
    Column(modifier.verticalScroll(rememberScrollState()).padding(18.dp)) {
        DetailContent(aircraft, detail, inView, following, playback, expanded = true, onToggleExpanded = {}, actions)
    }
}

@Composable
private fun DetailContent(
    aircraft: Aircraft,
    detail: DetailState,
    inView: Boolean,
    following: Boolean,
    playback: Boolean,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    actions: DetailActions,
) {
    val fmt = LocalFormat.current
    val now by produceState(System.currentTimeMillis()) {
        while (true) {
            delay(1_000)
            value = System.currentTimeMillis()
        }
    }
    val emergency = aircraft.emergency

    PhotoHeader(detail.photo)

    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).clickable(onClick = onToggleExpanded)) {
            Text(Format.title(aircraft), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                listOfNotNull(Format.subtitle(aircraft), aircraft.typeDescription ?: detail.info?.description).joinToString(" · "),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (!playback) FollowButton(following = following, onClick = { actions.onFollowChanged(!following) })
        IconButton(onClick = actions.onClose) { Icon(Icons.Filled.Close, contentDescription = "Close") }
    }

    if (emergency != null) {
        Spacer(Modifier.height(10.dp))
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(SquitterColors.Emergency.copy(alpha = 0.18f)).padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            Text(
                listOfNotNull(aircraft.squawk?.let { "SQUAWK $it" }, emergency.label.uppercase()).joinToString(" · "),
                color = SquitterColors.Emergency, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelLarge,
            )
        }
    }

    detail.route?.let { RouteRow(it, aircraft) }

    Spacer(Modifier.height(10.dp))
    Badges(aircraft, inView)
    Spacer(Modifier.height(12.dp))

    StatRow(
        Stat("Altitude", fmt.altitude(aircraft)),
        Stat("Ground speed", fmt.speed(aircraft.groundSpeedKt)),
        Stat("Vertical", fmt.verticalRate(aircraft.verticalRateFpm)),
    )
    AnimatedVisibility(visible = expanded) {
        Column {
            Spacer(Modifier.height(12.dp))
            StatRow(
                Stat("Squawk", aircraft.squawk ?: "—", mono = true, highlight = emergency != null),
                Stat("Hex", Format.hex(aircraft.hex), mono = true),
                Stat("Track", fmt.track(aircraft.trackDeg)),
            )
            Spacer(Modifier.height(12.dp))
            StatRow(
                Stat("Callsign", aircraft.callsign ?: "—", mono = true),
                Stat("Registration", aircraft.registration ?: "—"),
                Stat("Type", aircraft.typeCode ?: "—"),
            )
            Spacer(Modifier.height(12.dp))
            StatRow(
                Stat("Source", aircraft.source.label),
                Stat("Position", Format.age(now - aircraft.positionTimeMillis)),
                Stat("Selected alt", fmt.altitude(aircraft.selectedAltitudeFt)),
            )

            InfoSection(aircraft, detail)

            if (detail.track.size >= 3) {
                SectionTitle("Flight profile")
                FlightProfileCharts(detail.track)
            } else if (detail.trackLoading) {
                SectionTitle("Flight profile")
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }

            aircraft.signal?.let { sig ->
                SectionTitle("Signal")
                StatRow(
                    Stat("RSSI", sig.rssi?.let { "%.1f dBFS".format(it) } ?: "—"),
                    Stat("Messages", sig.messages?.let { Format.grouped(it.toInt()) } ?: "—"),
                    Stat("Last msg", sig.seenSeconds?.let { "%.1fs ago".format(it) } ?: "—"),
                )
                Spacer(Modifier.height(10.dp))
                StatRow(
                    Stat("NIC / NACp", "${sig.nic ?: "—"} / ${sig.nacP ?: "—"}"),
                    Stat("SIL", sig.sil?.toString() ?: "—"),
                    Stat("ADS-B ver.", sig.adsbVersion?.toString() ?: "—"),
                )
            }

            if (aircraft.hasIcaoAddress) Links(aircraft) else if (aircraft.isOgn) OgnNote(aircraft)
            if (!playback) ActionsRow(aircraft, detail, actions)
        }
    }
}

@Composable
private fun RouteRow(route: FlightRoute, ac: Aircraft) {
    val origin = route.origin ?: return
    val dest = route.destination ?: return
    Spacer(Modifier.height(10.dp))
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AirportLabel(origin.code, origin.location ?: origin.name, Modifier.weight(1f))
            Text("→", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            AirportLabel(dest.code, dest.location ?: dest.name, Modifier.weight(1f), end = true)
        }
        val oLat = origin.lat; val oLon = origin.lon; val dLat = dest.lat; val dLon = dest.lon
        if (route.plausible && oLat != null && oLon != null && dLat != null && dLon != null) {
            val flown = Geo.distanceNm(oLat, oLon, ac.lat, ac.lon)
            val left = Geo.distanceNm(ac.lat, ac.lon, dLat, dLon)
            val progress = (flown / (flown + left)).toFloat().coerceIn(0f, 1f)
            Spacer(Modifier.height(8.dp))
            LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(4.dp))
            val fmt = LocalFormat.current
            Row {
                Text("${fmt.distance(flown)} flown", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                Text("${fmt.distance(left)} to go", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else if (!route.plausible) {
            Spacer(Modifier.height(4.dp))
            Text("Route unverified: this aircraft isn't near it", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun AirportLabel(code: String, place: String?, modifier: Modifier, end: Boolean = false) {
    Column(modifier, horizontalAlignment = if (end) Alignment.End else Alignment.Start) {
        Text(code, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        place?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis) }
    }
}

@Composable
private fun InfoSection(ac: Aircraft, detail: DetailState) {
    val info = detail.info
    val year = ac.yearBuilt ?: info?.yearBuilt
    val owner = ac.operator ?: info?.owner
    if (info == null && year == null && owner == null) return
    SectionTitle("Airframe")
    StatRow(
        Stat("Manufacturer", info?.manufacturer ?: "—"),
        Stat("Model", info?.model ?: ac.typeDescription ?: "—"),
    )
    Spacer(Modifier.height(10.dp))
    StatRow(
        Stat("Built", year?.toString() ?: "—"),
        Stat("Age", year?.let { "${Year.now().value - it} years" } ?: "—"),
        Stat("Operator code", info?.operatorCode ?: "—"),
    )
    owner?.let {
        Spacer(Modifier.height(10.dp))
        StatRow(Stat("Owner / operator", it))
    }
}

@Composable
private fun Links(ac: Aircraft) {
    val uri = LocalUriHandler.current
    SectionTitle("Open elsewhere")
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        AssistChip(onClick = { uri.openUri(Share.adsbExchangeUrl(ac.hex)) }, label = { Text("ADS-B Exchange") })
        AssistChip(onClick = { uri.openUri(Share.adsbLolUrl(ac.hex)) }, label = { Text("adsb.lol") })
        AssistChip(onClick = { uri.openUri(Share.flightAwareUrl(ac)) }, label = { Text("FlightAware") })
        ac.registration?.let { reg ->
            AssistChip(onClick = { uri.openUri(Share.planespottersUrl(reg)) }, label = { Text("More photos") })
            AssistChip(onClick = { uri.openUri(Share.jetPhotosUrl(reg)) }, label = { Text("JetPhotos") })
        }
    }
}

@Composable
private fun OgnNote(ac: Aircraft) {
    SectionTitle("Open Glider Network")
    Text(
        if (ac.registration == null) "Shown anonymously: this device isn't registered for identification in the OGN Device Database."
        else "Received via OGN ground stations from ${ac.source.label}. Altitude is GPS (above sea level).",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun ActionsRow(ac: Aircraft, detail: DetailState, actions: DetailActions) {
    val context = LocalContext.current
    val fmt = LocalFormat.current
    val scope = rememberCoroutineScope()
    var sharing by rememberSaveable { mutableStateOf(false) }
    SectionTitle("Actions")
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilledTonalButton(onClick = { Share.shareLink(context, ac, fmt) }) {
            Icon(Icons.Filled.Share, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp)); Text("Share link")
        }
        FilledTonalButton(
            enabled = !sharing,
            onClick = {
                sharing = true
                scope.launch {
                    val photo = (detail.photo as? PhotoState.Loaded)?.photo
                    val route = detail.route?.takeIf { it.plausible }?.let { r -> "${r.origin?.code} → ${r.destination?.code}" }
                    runCatching { Share.shareCard(context, ac, fmt, photo?.imageUrl, photo?.photographer, detail.track, route) }
                    sharing = false
                }
            },
        ) { Text(if (sharing) "Rendering…" else "Share card") }
        if (ac.hasIcaoAddress) FilledTonalButton(onClick = { actions.onWatch(ac) }) { Text("Watch") }
        FilledTonalButton(onClick = { actions.onShowRaw(ac.hex) }) { Text("Raw data") }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Spacer(Modifier.height(16.dp))
    HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
    Spacer(Modifier.height(10.dp))
    Text(text.uppercase(), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary, letterSpacing = 0.8.sp)
    Spacer(Modifier.height(8.dp))
}

/**
 * Airframe photo. Planespotters' terms: photographer credit visible next to the image and
 * the image links to the photo's page.
 */
@Composable
private fun PhotoHeader(photo: PhotoState) {
    val uriHandler = LocalUriHandler.current
    when (photo) {
        PhotoState.None -> Unit
        PhotoState.Loading -> Box(
            Modifier.fillMaxWidth().height(PHOTO_HEIGHT).padding(bottom = 12.dp).clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceVariant),
        )
        is PhotoState.Loaded -> Box(
            Modifier
                .fillMaxWidth()
                .height(PHOTO_HEIGHT)
                .padding(bottom = 12.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .clickable { uriHandler.openUri(photo.photo.linkUrl) },
        ) {
            AsyncImage(
                model = photo.photo.imageUrl,
                contentDescription = "Photo of this aircraft by ${photo.photo.photographer}",
                contentScale = ContentScale.Crop,
                modifier = Modifier.matchParentSize(),
            )
            Text(
                "© ${photo.photo.photographer} · ${photo.photo.providerName}",
                style = MaterialTheme.typography.labelSmall,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xCC000000))))
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            )
        }
    }
}

private val PHOTO_HEIGHT = 168.dp

@Composable
private fun FollowButton(following: Boolean, onClick: () -> Unit) {
    val content: @Composable () -> Unit = {
        Icon(Icons.Filled.LocationOn, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text(if (following) "Following" else "Follow")
    }
    if (following) {
        Button(onClick = onClick, contentPadding = ButtonDefaults.ButtonWithIconContentPadding) { content() }
    } else {
        FilledTonalButton(onClick = onClick, contentPadding = ButtonDefaults.ButtonWithIconContentPadding) { content() }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Badges(ac: Aircraft, inView: Boolean) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (ac.isMilitary) Badge("MILITARY", SquitterColors.Military)
        Badge(
            if (ac.isOgn) "OGN · ${ac.source.label.uppercase()}" else ac.source.label.uppercase(),
            when (ac.source) {
                PositionSource.MLAT -> SquitterColors.Mlat
                PositionSource.FLARM, PositionSource.FANET, PositionSource.OGN -> Color(0xFF7FD1C9)
                PositionSource.TISB, PositionSource.ADSR -> Color(0xFFC79BFF)
                else -> MaterialTheme.colorScheme.onSurfaceVariant
            },
        )
        if (ac.isLadd) Badge("LADD", SquitterColors.Accent)
        if (ac.isPia) Badge("PIA", SquitterColors.Accent)
        if (ac.isInteresting) Badge("INTERESTING", SquitterColors.Accent)
        if (ac.onGround) Badge("ON GROUND", MaterialTheme.colorScheme.onSurfaceVariant)
        if (ac.hex.startsWith("~")) Badge("NON-ICAO", MaterialTheme.colorScheme.onSurfaceVariant)
        if (ac.isOgn && ac.registration == null) Badge("ANONYMOUS", MaterialTheme.colorScheme.onSurfaceVariant)
        if (!inView) Badge("OUT OF VIEW", MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun Badge(text: String, color: Color) {
    Text(
        text,
        color = color,
        fontSize = 11.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = 0.6.sp,
        modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(color.copy(alpha = 0.14f)).padding(horizontal = 7.dp, vertical = 3.dp),
    )
}

private data class Stat(val label: String, val value: String, val mono: Boolean = false, val highlight: Boolean = false)

@Composable
private fun StatRow(vararg stats: Stat) {
    Row(Modifier.fillMaxWidth()) {
        stats.forEach { stat ->
            Column(Modifier.weight(1f)) {
                Text(stat.label.uppercase(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, letterSpacing = 0.6.sp)
                Spacer(Modifier.height(2.dp))
                Text(
                    stat.value,
                    style = MaterialTheme.typography.titleMedium,
                    fontFamily = if (stat.mono) FontFamily.Monospace else null,
                    color = if (stat.highlight) SquitterColors.Emergency else MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        // Keep columns aligned when a row has fewer than three stats.
        if (stats.size > 1) repeat((3 - stats.size).coerceAtLeast(0)) { Spacer(Modifier.weight(1f)) }
    }
}
