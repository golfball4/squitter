package app.squitter.ui.sheets

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.squitter.domain.Aircraft
import app.squitter.domain.AltitudeColors
import app.squitter.domain.Geo
import app.squitter.domain.Interesting
import app.squitter.ui.Format
import app.squitter.ui.LocalFormat
import app.squitter.ui.theme.SquitterColors

enum class ListSort(val label: String) { DISTANCE("Distance"), ALTITUDE("Altitude"), SPEED("Speed"), CALLSIGN("Callsign"), INTERESTING("Interesting") }

/** Everything on screen as a sortable list; tap to fly there. */
@Composable
fun AircraftListContent(
    aircraft: List<Aircraft>,
    centerLat: Double?,
    centerLon: Double?,
    onChoose: (Aircraft) -> Unit,
    modifier: Modifier = Modifier,
) {
    var sort by rememberSaveable { mutableStateOf(ListSort.DISTANCE) }
    val sorted = remember(aircraft, sort, centerLat, centerLon) {
        when (sort) {
            ListSort.DISTANCE -> if (centerLat != null && centerLon != null) aircraft.sortedBy { Geo.distanceNm(centerLat, centerLon, it.lat, it.lon) } else aircraft
            ListSort.ALTITUDE -> aircraft.sortedByDescending { if (it.onGround) -1 else it.altitudeFt ?: -2 }
            ListSort.SPEED -> aircraft.sortedByDescending { it.groundSpeedKt ?: -1.0 }
            ListSort.CALLSIGN -> aircraft.sortedBy { Format.title(it) }
            ListSort.INTERESTING -> aircraft.filter { Interesting.isInteresting(it) } + aircraft.filterNot { Interesting.isInteresting(it) }
        }
    }
    Column(modifier) {
        Row(Modifier.padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("In view", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            Text("${aircraft.size} aircraft", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Box(Modifier.padding(horizontal = 16.dp)) {
            ChoiceChips(ListSort.entries, sort, { it.label }, { sort = it })
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
        LazyColumn(Modifier.fillMaxWidth()) {
            items(sorted, key = { it.hex }) { ac -> AircraftRow(ac, centerLat, centerLon) { onChoose(ac) } }
        }
    }
}

@Composable
fun AircraftRow(ac: Aircraft, fromLat: Double?, fromLon: Double?, reason: String? = null, onClick: () -> Unit) {
    val fmt = LocalFormat.current
    val dot = when {
        ac.emergency != null -> SquitterColors.Emergency
        ac.isMilitary -> SquitterColors.Military
        else -> Color(AltitudeColors.colorFor(ac.altitudeFt, ac.onGround))
    }
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 20.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(10.dp).clip(CircleShape).background(dot))
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(Format.title(ac), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(
                listOfNotNull(reason, Format.subtitle(ac), ac.typeDescription).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(fmt.altitude(ac), style = MaterialTheme.typography.bodyMedium)
            val sub = if (fromLat != null && fromLon != null) fmt.distance(Geo.distanceNm(fromLat, fromLon, ac.lat, ac.lon)) else fmt.speed(ac.groundSpeedKt)
            Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
