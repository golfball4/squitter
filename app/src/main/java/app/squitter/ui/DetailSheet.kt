package app.squitter.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalUriHandler
import coil3.compose.AsyncImage
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.squitter.domain.Aircraft
import app.squitter.domain.PositionSource
import app.squitter.ui.theme.SquitterColors
import kotlinx.coroutines.delay

@Composable
fun DetailSheet(
    aircraft: Aircraft,
    photo: PhotoState,
    inView: Boolean,
    following: Boolean,
    onFollowChanged: (Boolean) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val now by produceState(System.currentTimeMillis()) {
        while (true) {
            delay(1_000)
            value = System.currentTimeMillis()
        }
    }
    val emergency = aircraft.emergency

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
                            drag > 40 -> onClose()
                        }
                    },
                )
            },
        shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 2.dp,
        shadowElevation = 12.dp,
    ) {
        Column(
            Modifier
                .navigationBarsPadding()
                .animateContentSize()
                .padding(horizontal = 18.dp)
                .padding(bottom = 14.dp),
        ) {
            // Drag handle; tapping it toggles the expanded details.
            Box(
                Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded }
                    .padding(vertical = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                Box(Modifier.size(width = 36.dp, height = 4.dp).clip(CircleShape).background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)))
            }

            PhotoHeader(photo)

            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).clickable { expanded = !expanded }) {
                    Text(
                        Format.title(aircraft),
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        listOfNotNull(Format.subtitle(aircraft), aircraft.typeDescription).joinToString(" · "),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                FollowButton(following = following, onClick = { onFollowChanged(!following) })
                IconButton(onClick = onClose) {
                    Icon(Icons.Filled.Close, contentDescription = "Close")
                }
            }

            if (emergency != null) {
                Spacer(Modifier.height(10.dp))
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(SquitterColors.Emergency.copy(alpha = 0.18f))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        listOfNotNull(aircraft.squawk?.let { "SQUAWK $it" }, emergency.label.uppercase()).joinToString(" · "),
                        color = SquitterColors.Emergency,
                        fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            }

            Spacer(Modifier.height(10.dp))
            Badges(aircraft, inView)
            Spacer(Modifier.height(12.dp))

            StatRow(
                Stat("Altitude", Format.altitude(aircraft)),
                Stat("Ground speed", Format.speed(aircraft.groundSpeedKt)),
                Stat("Vertical", Format.verticalRate(aircraft.verticalRateFpm)),
            )
            AnimatedVisibility(visible = expanded) {
                Column {
                    Spacer(Modifier.height(12.dp))
                    StatRow(
                        Stat("Squawk", aircraft.squawk ?: "—", mono = true, highlight = emergency != null),
                        Stat("Hex", Format.hex(aircraft.hex), mono = true),
                        Stat("Track", Format.track(aircraft.trackDeg)),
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
                        Stat("Category", aircraft.category ?: "—"),
                    )
                    aircraft.operator?.let {
                        Spacer(Modifier.height(12.dp))
                        StatRow(Stat("Operator", it))
                    }
                }
            }
        }
    }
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
            Modifier
                .fillMaxWidth()
                .height(PHOTO_HEIGHT)
                .padding(bottom = 12.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant),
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
            ac.source.label.uppercase(),
            when (ac.source) {
                PositionSource.MLAT -> SquitterColors.Mlat
                PositionSource.TISB, PositionSource.ADSR -> Color(0xFFC79BFF)
                else -> MaterialTheme.colorScheme.onSurfaceVariant
            },
        )
        if (ac.isLadd) Badge("LADD", SquitterColors.Accent)
        if (ac.isPia) Badge("PIA", SquitterColors.Accent)
        if (ac.isInteresting) Badge("INTERESTING", SquitterColors.Accent)
        if (ac.onGround) Badge("ON GROUND", MaterialTheme.colorScheme.onSurfaceVariant)
        if (ac.hex.startsWith("~")) Badge("NON-ICAO", MaterialTheme.colorScheme.onSurfaceVariant)
        if (!inView) Badge("OUT OF VIEW", MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun Badge(text: String, color: Color) {
    Text(
        text,
        color = color,
        fontSize = 11.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = 0.6.sp,
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(color.copy(alpha = 0.14f))
            .padding(horizontal = 7.dp, vertical = 3.dp),
    )
}

private data class Stat(val label: String, val value: String, val mono: Boolean = false, val highlight: Boolean = false)

@Composable
private fun StatRow(vararg stats: Stat) {
    Row(Modifier.fillMaxWidth()) {
        stats.forEach { stat ->
            Column(Modifier.weight(1f)) {
                Text(
                    stat.label.uppercase(),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    letterSpacing = 0.6.sp,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    stat.value,
                    style = MaterialTheme.typography.titleMedium,
                    fontFamily = if (stat.mono) FontFamily.Monospace else null,
                    color = if (stat.highlight) SquitterColors.Emergency else MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        // Keep columns aligned when a row has fewer than three stats.
        repeat(3 - stats.size) { Spacer(Modifier.weight(1f)) }
    }
}
