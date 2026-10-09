package app.squitter.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.squitter.data.settings.AltitudeUnit
import app.squitter.data.settings.DistanceUnit
import app.squitter.data.settings.GeoPoint
import app.squitter.data.settings.SpeedUnit
import app.squitter.data.settings.VerticalSpeedUnit
import app.squitter.ui.sheets.ChoiceChips
import app.squitter.ui.sheets.SectionHeader
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScreenScaffold(title: String, onBack: () -> Unit, actions: @Composable () -> Unit = {}, content: @Composable (PaddingValues) -> Unit) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") } },
                actions = { actions() },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
        containerColor = MaterialTheme.colorScheme.background,
        content = content,
    )
}

@Composable
fun SettingsScreen(viewModel: SquitterViewModel, onBack: () -> Unit) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val u = settings.units
    fun setUnits(t: (app.squitter.data.settings.UnitSettings) -> app.squitter.data.settings.UnitSettings) = viewModel.updateSettings { it.copy(units = t(it.units)) }
    ScreenScaffold("Settings", onBack) { padding ->
        Column(Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 32.dp)) {
            SectionHeader("Units")
            Text("Altitude", style = MaterialTheme.typography.bodyLarge)
            ChoiceChips(AltitudeUnit.entries, u.altitude, { it.label }, { v -> setUnits { it.copy(altitude = v) } })
            Text("Speed", style = MaterialTheme.typography.bodyLarge)
            ChoiceChips(SpeedUnit.entries, u.speed, { it.label }, { v -> setUnits { it.copy(speed = v) } })
            Text("Vertical speed", style = MaterialTheme.typography.bodyLarge)
            ChoiceChips(VerticalSpeedUnit.entries, u.verticalSpeed, { it.label }, { v -> setUnits { it.copy(verticalSpeed = v) } })
            Text("Distance", style = MaterialTheme.typography.bodyLarge)
            ChoiceChips(DistanceUnit.entries, u.distance, { it.label }, { v -> setUnits { it.copy(distance = v) } })

            SectionHeader("Home location")
            Text(
                settings.homeLocation?.let { "%.4f, %.4f".format(it.lat, it.lon) } ?: "Not set",
                style = MaterialTheme.typography.bodyLarge,
            )
            Text(
                "Used for range rings, alerts, the widget and the quick settings tile when your device location isn't available.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(onClick = {
                viewModel.currentViewport()?.let { vp -> viewModel.updateSettings { it.copy(homeLocation = GeoPoint(vp.lat, vp.lon)) } }
            }) { Text("Set to the centre of the map") }
            if (settings.homeLocation != null) TextButton(onClick = { viewModel.updateSettings { it.copy(homeLocation = null) } }) { Text("Clear") }

            SectionHeader("openAIP")
            OutlinedTextField(
                value = settings.openAipApiKey,
                onValueChange = { v -> viewModel.updateSettings { it.copy(openAipApiKey = v.trim()) } },
                label = { Text("API key (free at openaip.net)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Text(
                "Enables the worldwide airspace chart overlay. The FAA charts work without a key.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            SectionHeader("Data & credits")
            Text(
                """
                Aircraft: adsb.lol (ODbL), adsb.fi (non-commercial use, attribution).
                History & traces: adsb.lol. Routes: VRS standing data via adsb.lol.
                Airframe info: hexdb.io, adsb.fi. Photos: Planespotters.net (credited per photo).
                Maps: OpenFreeMap / OpenStreetMap contributors; satellite: Esri.
                Charts: FAA AIS; openAIP (CC BY-NC). Airports: OurAirports (public domain).
                FIR boundaries: VATSpy data project (CC BY-SA 4.0). TFRs: FAA.
                Weather: RainViewer, aviationweather.gov.
                """.trimIndent(),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
fun RawDataScreen(viewModel: SquitterViewModel, hex: String, onBack: () -> Unit) {
    var reload by remember { mutableIntStateOf(0) }
    var text by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(hex, reload) {
        text = null
        error = null
        try {
            val raw: JsonObject? = viewModel.rawRecord(hex)
            text = raw?.let { prettyJson.encodeToString(JsonObject.serializer(), it) } ?: "No record: the aircraft isn't being tracked right now."
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            error = e.message ?: "Request failed"
        }
    }
    ScreenScaffold("Raw data · ${Format.hex(hex)}", onBack, actions = {
        IconButton(onClick = { reload++ }) { Icon(Icons.Filled.Refresh, contentDescription = "Reload") }
    }) { padding ->
        Column(Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
            when {
                error != null -> Text(error!!, color = MaterialTheme.colorScheme.error)
                text == null -> CircularProgressIndicator()
                else -> SelectionContainer {
                    Text(text!!, fontFamily = FontFamily.Monospace, fontSize = 12.sp, lineHeight = 16.sp)
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

private val prettyJson = Json { prettyPrint = true }
