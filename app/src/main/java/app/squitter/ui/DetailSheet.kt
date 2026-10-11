package app.squitter.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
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

/** Bottom sheet on phones. */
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
    var expanded by rememberSaveable { mutableStateOf(false) }
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .pointerInput(Unit) {
                var drag = 0f
                detectVerticalDragGestures(
                    onDragStart = { drag = 0f },
                    onVerticalDrag = { _, dy -> drag += dy },
                    onDragEnd = {
                        when {
                            drag < -40 -> expanded = true
                            drag > 40 && expanded -> expanded = false
                            drag > 40 -> actions.onClose()
                        }
                    },
                )
            },
        shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 2.dp,
        shadowElevation = 12.dp,
    ) {
        Column(Modifier.navigationBarsPadding().animateContentSize()) {
            Box(
                Modifier.fillMaxWidth().clickable { expanded = !expanded }.padding(vertical = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                Box(Modifier.size(width = 36.dp, height = 4.dp).clip(CircleShape).background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)))
            }
            val scroll = rememberScrollState()
            Column(
                Modifier
                    .heightIn(max = if (expanded) 560.dp else 420.dp)
                    .verticalScroll(scroll)
                    .padding(horizontal = 18.dp)
                    .padding(bottom = 14.dp),
            ) {
                DetailContent(aircraft, detail, inView, following, playback, expanded, onToggleExpanded = { expanded = !expanded }, actions)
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
