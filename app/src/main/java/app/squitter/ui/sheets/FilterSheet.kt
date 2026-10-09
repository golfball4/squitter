package app.squitter.ui.sheets

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import app.squitter.data.settings.AircraftFilter
import app.squitter.data.settings.AppSettings
import app.squitter.domain.Preset
import app.squitter.ui.LocalFormat

/** What to show on the map. Applies to the map, list and search results. */
@Composable
fun FilterSheetContent(settings: AppSettings, update: ((AppSettings) -> AppSettings) -> Unit) {
    val f = settings.filter
    val fmt = LocalFormat.current
    fun set(t: (AircraftFilter) -> AircraftFilter) = update { it.copy(filter = t(it.filter)) }

    Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).navigationBarsPadding().padding(bottom = 24.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Filters", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            if (f.isActive) TextButton(onClick = { set { AircraftFilter() } }) { Text("Clear all") }
        }

        SectionHeader("Quick presets")
        Text("Sets the type/operator filter to a ready-made list.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        ChoiceChips(
            listOf<Preset?>(null) + Preset.entries.filter { it != Preset.MILITARY },
            null,
            { it?.label ?: "None" },
            { p -> set { presetFilter(p) } },
        )

        SectionHeader("Show only")
        SwitchRow("Military", f.militaryOnly, { v -> set { it.copy(militaryOnly = v) } })
        SwitchRow("LADD / PIA (blocked elsewhere)", f.laddPiaOnly, { v -> set { it.copy(laddPiaOnly = v) } })
        SwitchRow("MLAT positions", f.mlatOnly, { v -> set { it.copy(mlatOnly = v) } })
        SwitchRow("Interesting", f.interestingOnly, { v -> set { it.copy(interestingOnly = v) } }, subtitle = "Military, LADD/PIA, emergencies, notable types")
        SwitchRow("Airborne", f.showAirborne, { v -> set { it.copy(showAirborne = v) } })
        SwitchRow("On the ground", f.showOnGround, { v -> set { it.copy(showOnGround = v) } })

        SectionHeader("Altitude")
        val min = (f.minAltitudeFt ?: 0).toFloat()
        val max = (f.maxAltitudeFt ?: MAX_ALT).toFloat()
        Text("${fmt.altitude(min.toInt())} – ${if (f.maxAltitudeFt == null) "any" else fmt.altitude(max.toInt())}", style = MaterialTheme.typography.bodyMedium)
        RangeSlider(
            value = min..max,
            onValueChange = { r ->
                val lo = (r.start / 500).toInt() * 500
                val hi = (r.endInclusive / 500).toInt() * 500
                set { it.copy(minAltitudeFt = lo.takeIf { v -> v > 0 }, maxAltitudeFt = hi.takeIf { v -> v < MAX_ALT }) }
            },
            valueRange = 0f..MAX_ALT.toFloat(),
        )

        SectionHeader("Match")
        OutlinedTextField(
            value = f.types,
            onValueChange = { v -> set { it.copy(types = v) } },
            label = { Text("Types (e.g. C17, B74, A38)") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false),
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = f.operator,
            onValueChange = { v -> set { it.copy(operator = v) } },
            label = { Text("Operator or airline (e.g. BAW, RCH, Air Force)") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false),
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = f.squawks,
            onValueChange = { v -> set { it.copy(squawks = v) } },
            label = { Text("Squawks (e.g. 7700, 75, 0021)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

private const val MAX_ALT = 50_000

/** Maps a preset onto the editable filter fields so the user can tweak it afterwards. */
fun presetFilter(preset: Preset?): AircraftFilter = when (preset) {
    null -> AircraftFilter()
    Preset.TANKERS -> AircraftFilter(types = "K35R, K35E, K35T, KC46, KC10, KC39, IL78, KC2", militaryOnly = true)
    Preset.ISR -> AircraftFilter(types = "E3TF, E3CF, E737, E2, E6, E8, R135, P8, P3, U2, Q4, Q9, EP3, E7", militaryOnly = false)
    Preset.VIP -> AircraftFilter(operator = "SAM, AF1, AF2, EXEC, VENUS")
    Preset.HELICOPTERS -> AircraftFilter(operator = "POLICE, SHERIFF, MEDIC, LIFE, HEMS, AMBULANCE, RESCUE, UKP, NPAS, CAREFLIGHT, MERCY")
    Preset.GLIDERS_BALLOONS -> AircraftFilter(types = "GLID, BALL, SHIP, ASK, LS8, DG, DUOD, ARCP, VENT, DISC")
    Preset.MILITARY -> AircraftFilter(militaryOnly = true)
}
