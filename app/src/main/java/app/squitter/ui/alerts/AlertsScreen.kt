package app.squitter.ui.alerts

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.squitter.AppContainer
import app.squitter.alerts.AlertService
import app.squitter.data.settings.AlertSettings
import app.squitter.data.settings.Geofence
import app.squitter.data.settings.WatchItem
import app.squitter.data.settings.WatchKind
import app.squitter.ui.ScreenScaffold
import app.squitter.ui.sheets.ChoiceChips
import app.squitter.ui.sheets.SectionHeader
import app.squitter.ui.sheets.SwitchRow

@Composable
fun AlertsScreen(container: AppContainer, onBack: () -> Unit) {
    val context = LocalContext.current
    val settings by container.settings.settings.collectAsStateWithLifecycle()
    val a = settings.alerts
    fun set(t: (AlertSettings) -> AlertSettings) {
        container.settings.update { it.copy(alerts = t(it.alerts)) }
        AlertService.sync(context, container.settings.settings.value.alerts.enabled)
    }
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        AlertService.sync(context, container.settings.settings.value.alerts.enabled)
    }
    var addWatch by remember { mutableStateOf(false) }
    var addFence by remember { mutableStateOf(false) }

    ScreenScaffold("Alerts & watchlist", onBack) { padding ->
        Column(Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 32.dp)) {
            SwitchRow(
                "Background alerts",
                a.enabled,
                { on ->
                    set { it.copy(enabled = on) }
                    if (on) {
                        val wanted = buildList {
                            add(Manifest.permission.ACCESS_FINE_LOCATION)
                            add(Manifest.permission.ACCESS_COARSE_LOCATION)
                            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
                        }
                        permissions.launch(wanted.toTypedArray())
                    }
                },
                subtitle = "Runs a monitor with an ongoing notification. Uses your location, or your home location from Settings.",
            )
            Text("Check every", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 6.dp))
            ChoiceChips(listOf(15, 30, 60, 120, 300), a.intervalSeconds, { if (it < 60) "${it}s" else "${it / 60} min" }, { v -> set { it.copy(intervalSeconds = v) } })
            Text(
                "On battery saver or below 20% battery, checks happen 3× less often.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            SectionHeader("Emergency squawks")
            SwitchRow("7500 / 7600 / 7700", a.emergencies.enabled, { v -> set { it.copy(emergencies = it.emergencies.copy(enabled = v)) } })
            ChoiceChips(
                listOf<Int?>(25, 50, 100, 250, null), a.emergencies.radiusNm, { it?.let { r -> "Within $r nm" } ?: "Anywhere" },
                { v -> set { it.copy(emergencies = it.emergencies.copy(radiusNm = v)) } },
            )

            SectionHeader("Overhead")
            SwitchRow("Notify when something passes overhead", a.overhead.notify, { v -> set { it.copy(overhead = it.overhead.copy(notify = v)) } })
            SwitchRow("Play a sound", a.overhead.sound, { v -> set { it.copy(overhead = it.overhead.copy(sound = v)) } }, subtitle = "Chime and vibrate as it passes")
            SwitchRow("Only interesting aircraft", a.overhead.interestingOnly, { v -> set { it.copy(overhead = it.overhead.copy(interestingOnly = v)) } }, subtitle = "Military, LADD/PIA, emergencies, notable types")
            Text("Within", style = MaterialTheme.typography.bodyMedium)
            ChoiceChips(listOf(1.0, 2.0, 3.0, 5.0, 10.0), a.overhead.radiusNm, { "${it.toInt()} nm" }, { v -> set { it.copy(overhead = it.overhead.copy(radiusNm = v)) } })
            Text("Below", style = MaterialTheme.typography.bodyMedium)
            ChoiceChips(listOf(5_000, 10_000, 15_000, 25_000, 50_000), a.overhead.maxAltitudeFt, { "%,d ft".format(it) }, { v -> set { it.copy(overhead = it.overhead.copy(maxAltitudeFt = v)) } })

            SectionHeader("Circling & low flyers")
            SwitchRow("Holding / circling nearby", a.holding, { v -> set { it.copy(holding = v) } }, subtitle = "Something orbiting within 40 nm")
            SwitchRow("Low-altitude aircraft", a.lowAltitude.enabled, { v -> set { it.copy(lowAltitude = it.lowAltitude.copy(enabled = v)) } })
            if (a.lowAltitude.enabled) {
                ChoiceChips(listOf(500, 1_000, 2_000, 3_000), a.lowAltitude.maxAltitudeFt, { "Below %,d ft".format(it) }, { v -> set { it.copy(lowAltitude = it.lowAltitude.copy(maxAltitudeFt = v)) } })
                ChoiceChips(listOf(3, 5, 10, 20), a.lowAltitude.radiusNm, { "Within $it nm" }, { v -> set { it.copy(lowAltitude = it.lowAltitude.copy(radiusNm = v)) } })
            }

            SectionHeader("Watchlist")
            Text(
                "Get notified when one of these comes online (or comes near, if you set a distance).",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            a.watchlist.forEach { item ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                        Text(item.label.ifBlank { item.value }, style = MaterialTheme.typography.bodyLarge)
                        Text(
                            "${item.kind.label}: ${item.value}" + (item.radiusNm?.let { " · within $it nm" } ?: " · anywhere"),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(onClick = { set { it.copy(watchlist = it.watchlist - item) } }) { Icon(Icons.Filled.Delete, contentDescription = "Remove") }
                }
            }
            TextButton(onClick = { addWatch = true }) { Text("Add to watchlist") }

            SectionHeader("Geofences")
            a.geofences.forEach { fence ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                        Text(fence.name, style = MaterialTheme.typography.bodyLarge)
                        Text(
                            buildList {
                                add("${fence.radiusNm} nm around ${if (fence.aroundMe) "me" else "home"}")
                                if (fence.militaryOnly) add("military")
                                fence.maxAltitudeFt?.let { add("below %,d ft".format(it)) }
                                if (fence.types.isNotBlank()) add(fence.types)
                            }.joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(onClick = { set { it.copy(geofences = it.geofences - fence) } }) { Icon(Icons.Filled.Delete, contentDescription = "Remove") }
                }
            }
            TextButton(onClick = { addFence = true }) { Text("Add geofence") }
            Spacer(Modifier.height(12.dp))
            Text(
                "Alerts need the monitor running. Android may still delay checks in deep sleep.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    if (addWatch) {
        AddWatchDialog(onDismiss = { addWatch = false }, onAdd = { item -> addWatch = false; set { it.copy(watchlist = it.watchlist + item) } })
    }
    if (addFence) {
        AddFenceDialog(
            hasHome = settings.homeLocation != null,
            onDismiss = { addFence = false },
            onAdd = { fence -> addFence = false; set { it.copy(geofences = it.geofences + fence.copy(center = if (fence.aroundMe) null else settings.homeLocation)) } },
        )
    }
}

@Composable
private fun AddWatchDialog(onDismiss: () -> Unit, onAdd: (WatchItem) -> Unit) {
    var kind by remember { mutableStateOf(WatchKind.REGISTRATION) }
    var value by remember { mutableStateOf("") }
    var label by remember { mutableStateOf("") }
    var radius by remember { mutableStateOf<Int?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Watch for") },
        text = {
            Column {
                ChoiceChips(WatchKind.entries, kind, { it.label }, { kind = it })
                OutlinedTextField(
                    value = value, onValueChange = { value = it.uppercase() }, singleLine = true,
                    label = { Text(when (kind) { WatchKind.HEX -> "ICAO hex, e.g. ADFDF8"; WatchKind.REGISTRATION -> "Registration, e.g. G-EUPT"; WatchKind.CALLSIGN -> "Callsign or prefix, e.g. RCH"; WatchKind.TYPE -> "Type, e.g. B52" }) },
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(value = label, onValueChange = { label = it }, singleLine = true, label = { Text("Name (optional)") }, modifier = Modifier.fillMaxWidth())
                ChoiceChips(listOf<Int?>(null, 25, 50, 100, 250), radius, { it?.let { r -> "$r nm" } ?: "Anywhere" }, { radius = it })
            }
        },
        confirmButton = { TextButton(enabled = value.isNotBlank(), onClick = { onAdd(WatchItem(kind, value.trim(), label.trim(), radius)) }) { Text("Add") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun AddFenceDialog(hasHome: Boolean, onDismiss: () -> Unit, onAdd: (Geofence) -> Unit) {
    var name by remember { mutableStateOf("Near me") }
    var aroundMe by remember { mutableStateOf(true) }
    var radius by remember { mutableStateOf("20") }
    var military by remember { mutableStateOf(true) }
    var maxAlt by remember { mutableStateOf("") }
    var types by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("New geofence") },
        text = {
            Column {
                OutlinedTextField(value = name, onValueChange = { name = it }, singleLine = true, label = { Text("Name") }, modifier = Modifier.fillMaxWidth())
                ChoiceChips(listOf(true, false), aroundMe, { if (it) "Around me" else "Around home" }, { aroundMe = it }, enabled = { it || hasHome })
                if (!hasHome) Text("Set a home location in Settings to fence around home.", style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(value = radius, onValueChange = { radius = it.filter(Char::isDigit) }, singleLine = true, label = { Text("Radius (nm)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth())
                SwitchRow("Military only", military, { military = it })
                OutlinedTextField(value = maxAlt, onValueChange = { maxAlt = it.filter(Char::isDigit) }, singleLine = true, label = { Text("Below altitude (ft, optional)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = types, onValueChange = { types = it.uppercase() }, singleLine = true, label = { Text("Types (optional, e.g. F35, H60)") }, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            TextButton(
                enabled = name.isNotBlank() && (radius.toIntOrNull() ?: 0) > 0,
                onClick = {
                    onAdd(
                        Geofence(
                            name = name.trim(), aroundMe = aroundMe, radiusNm = radius.toInt().coerceIn(1, 250),
                            militaryOnly = military, maxAltitudeFt = maxAlt.toIntOrNull(), types = types.trim(),
                        ),
                    )
                },
            ) { Text("Add") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
