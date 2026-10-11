package app.squitter.ui.sheets

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.squitter.data.settings.AppSettings
import app.squitter.data.settings.BaseStyle
import app.squitter.data.settings.ChartOverlay
import app.squitter.data.settings.TrailMode
import app.squitter.ui.AltitudeLegend

/** Map style, charts, overlays and how aircraft are drawn. */
@Composable
fun LayersSheetContent(
    settings: AppSettings,
    update: ((AppSettings) -> AppSettings) -> Unit,
    onNeedLocation: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val map = settings.map
    val ov = settings.overlays
    fun setMap(t: (app.squitter.data.settings.MapSettings) -> app.squitter.data.settings.MapSettings) = update { it.copy(map = t(it.map)) }
    fun setOv(t: (app.squitter.data.settings.OverlaySettings) -> app.squitter.data.settings.OverlaySettings) = update { it.copy(overlays = t(it.overlays)) }

    Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).navigationBarsPadding().padding(bottom = 24.dp)) {
        Text("Map layers", style = MaterialTheme.typography.titleLarge)

        SectionHeader("Base map")
        ChoiceChips(BaseStyle.entries, map.baseStyle, { it.label }, { s -> setMap { it.copy(baseStyle = s) } })

        SectionHeader("Aviation charts")
        ChoiceChips(
            ChartOverlay.entries, map.chart, { it.label }, { c -> setMap { it.copy(chart = c) } },
            enabled = { !it.needsKey || settings.openAipApiKey.isNotBlank() },
        )
        if (settings.openAipApiKey.isBlank()) {
            Text(
                "openAIP needs a free API key from openaip.net. Add it in Settings.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp),
            )
            androidx.compose.material3.TextButton(onClick = onOpenSettings) { Text("Open settings") }
        }

        SectionHeader("Live feeds")
        SwitchRow(
            "Gliders & FLARM (OGN)",
            settings.feeds.ogn,
            { v -> update { it.copy(feeds = it.feeds.copy(ogn = v)) } },
            subtitle = "Open Glider Network: gliders, paragliders and light aircraft with FLARM or FANET but no transponder",
        )

        SectionHeader("Overlays")
        SwitchRow("Airports & runways", ov.airports, { v -> setOv { it.copy(airports = v) } })
        SwitchRow("FIR boundaries", ov.firBoundaries, { v -> setOv { it.copy(firBoundaries = v) } }, subtitle = "Flight information regions (VATSpy data)")
        SwitchRow("TFRs (US)", ov.tfrs, { v -> setOv { it.copy(tfrs = v) } }, subtitle = "FAA temporary flight restrictions")
        SwitchRow("Weather radar", ov.weatherRadar, { v -> setOv { it.copy(weatherRadar = v) } }, subtitle = "RainViewer, latest frame")
        SwitchRow("METARs", ov.metars, { v -> setOv { it.copy(metars = v) } }, subtitle = "Flight category dots; tap for the report")

        SectionHeader("Aircraft")
        SwitchRow("Colour by altitude", map.colorByAltitude, { v -> setMap { it.copy(colorByAltitude = v) } })
        if (map.colorByAltitude) AltitudeLegend(Modifier.fillMaxWidth().padding(vertical = 6.dp))
        Text("Trails", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 8.dp))
        ChoiceChips(TrailMode.entries, map.trails, { it.label }, { t -> setMap { it.copy(trails = t) } })
        Text("Projected path: ${if (map.projectedPathMinutes == 0) "off" else "${map.projectedPathMinutes} min"}", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 8.dp))
        ChoiceChips(listOf(0, 1, 2, 5, 10), map.projectedPathMinutes, { if (it == 0) "Off" else "$it min" }, { m -> setMap { it.copy(projectedPathMinutes = m) } })
        SwitchRow("Group aircraft when zoomed out", map.clusterAtLowZoom, { v -> setMap { it.copy(clusterAtLowZoom = v) } })
        SwitchRow("3D altitude sticks", map.threeD, { v -> setMap { it.copy(threeD = v) } }, subtitle = "Tilts the map; drag with two fingers to change the angle")

        SectionHeader("Labels")
        SwitchRow("Callsign", map.labels.callsign, { v -> setMap { it.copy(labels = it.labels.copy(callsign = v)) } })
        SwitchRow("Altitude", map.labels.altitude, { v -> setMap { it.copy(labels = it.labels.copy(altitude = v)) } })
        SwitchRow("Speed", map.labels.speed, { v -> setMap { it.copy(labels = it.labels.copy(speed = v)) } })
        SwitchRow("Type", map.labels.type, { v -> setMap { it.copy(labels = it.labels.copy(type = v)) } })
        var labelZoom by remember(map.labels.minZoom) { mutableFloatStateOf(map.labels.minZoom.toFloat()) }
        Text("Show labels from zoom ${"%.1f".format(labelZoom)}", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 6.dp))
        Slider(
            value = labelZoom,
            onValueChange = { labelZoom = (it * 2).toInt() / 2f },
            // Rebuilding map layers on every tick would stutter; apply on release.
            onValueChangeFinished = { setMap { it.copy(labels = it.labels.copy(minZoom = labelZoom.toDouble())) } },
            valueRange = 4f..12f,
            steps = 15,
        )

        SectionHeader("Location")
        SwitchRow("Show my location", map.showMyLocation, { v -> if (v) onNeedLocation(); setMap { it.copy(showMyLocation = v) } })
        SwitchRow(
            "Range rings", map.rangeRings, { v -> if (v) onNeedLocation(); setMap { it.copy(rangeRings = v) } },
            subtitle = "Around your location, or your home location if set",
        )
        Spacer(Modifier.height(8.dp))
    }
}
