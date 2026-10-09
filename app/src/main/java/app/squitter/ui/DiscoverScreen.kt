package app.squitter.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.squitter.data.AircraftRepository
import app.squitter.data.SeenTypesStore
import app.squitter.data.source.GlobalQuery
import app.squitter.domain.Aircraft
import app.squitter.domain.Interesting
import app.squitter.domain.Preset
import app.squitter.ui.sheets.AircraftRow
import app.squitter.ui.sheets.ChoiceChips
import app.squitter.ui.sheets.presetFilter
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class DiscoverTab(val label: String) {
    NOTABLE("Notable now"),
    EMERGENCIES("Emergencies"),
    PRESETS("Presets"),
    RARE("Rare types"),
    NEW_TO_YOU("New to you"),
    LADD_PIA("LADD & PIA"),
}

data class DiscoverState(
    val tab: DiscoverTab = DiscoverTab.NOTABLE,
    val preset: Preset = Preset.TANKERS,
    val loading: Boolean = false,
    val progress: String? = null,
    val error: String? = null,
    val emergencies: List<Aircraft>? = null,
    val military: List<Aircraft>? = null,
    val rare: List<Aircraft>? = null,
    val laddPia: List<Aircraft>? = null,
)

/**
 * Worldwide lists for exploring: emergencies, military presets, rare airframes, LADD/PIA.
 * "Notable now" stands in for a trending list (no free API publishes view counts): it ranks
 * emergencies, VIP and special-mission flights and rare types.
 */
class DiscoverViewModel(
    private val repository: AircraftRepository,
    private val seenTypes: SeenTypesStore?,
    private val nearby: () -> Collection<Aircraft>,
) : ViewModel() {
    private val _state = MutableStateFlow(DiscoverState())
    val state: StateFlow<DiscoverState> = _state.asStateFlow()

    fun select(tab: DiscoverTab) {
        _state.update { it.copy(tab = tab, error = null) }
        load(tab)
    }

    fun selectPreset(preset: Preset) {
        _state.update { it.copy(preset = preset) }
        load(DiscoverTab.PRESETS)
    }

    fun load(tab: DiscoverTab = _state.value.tab, force: Boolean = false) {
        val s = _state.value
        viewModelScope.launch {
            try {
                when (tab) {
                    DiscoverTab.EMERGENCIES -> if (force || s.emergencies == null) loadEmergencies()
                    DiscoverTab.PRESETS -> if (force || s.military == null) loadMilitary()
                    DiscoverTab.RARE -> if (force || s.rare == null) loadRare()
                    DiscoverTab.LADD_PIA -> if (force || s.laddPia == null) loadLaddPia()
                    DiscoverTab.NOTABLE -> {
                        if (force || s.emergencies == null) loadEmergencies()
                        if (force || s.military == null) loadMilitary()
                    }
                    DiscoverTab.NEW_TO_YOU -> if (force || s.military == null) loadMilitary()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(loading = false, progress = null, error = "Couldn't load: ${e.message}") }
            }
        }
    }

    private suspend fun loadEmergencies() {
        busy("Checking 7500 / 7600 / 7700 worldwide…")
        val list = listOf("7500", "7600", "7700").flatMap { repository.global(GlobalQuery.Squawk(it)) }.distinctBy { it.hex }
        _state.update { it.copy(emergencies = list, loading = false, progress = null) }
    }

    private suspend fun loadMilitary() {
        busy("Loading worldwide military…")
        val list = repository.global(GlobalQuery.Military)
        _state.update { it.copy(military = list, loading = false, progress = null) }
    }

    private suspend fun loadRare() {
        val found = ArrayList<Aircraft>()
        RARE_TYPES.forEachIndexed { i, type ->
            busy("Looking for rare types (${i + 1}/${RARE_TYPES.size}: $type)…")
            runCatching { repository.global(GlobalQuery.Type(type)) }.getOrNull()?.let { found += it }
            _state.update { it.copy(rare = found.toList()) }
        }
        _state.update { it.copy(loading = false, progress = null) }
    }

    private suspend fun loadLaddPia() {
        busy("Loading LADD and PIA aircraft…")
        val ladd = runCatching { repository.global(GlobalQuery.Ladd) }.getOrDefault(emptyList())
        val pia = runCatching { repository.global(GlobalQuery.Pia) }.getOrDefault(emptyList())
        _state.update { it.copy(laddPia = (pia + ladd).distinctBy { a -> a.hex }, loading = false, progress = null) }
    }

    private fun busy(progress: String) = _state.update { it.copy(loading = true, progress = progress, error = null) }

    /** Aircraft for the current tab. */
    fun items(s: DiscoverState): List<Pair<Aircraft, String?>> = when (s.tab) {
        DiscoverTab.EMERGENCIES -> s.emergencies.orEmpty().map { it to Interesting.reason(it) }
        DiscoverTab.PRESETS -> {
            val pool = (if (s.preset.coveredByMilitaryFeed) s.military.orEmpty() else emptyList()) + nearby()
            pool.filter { s.preset.matches(it) }.distinctBy { it.hex }.map { it to s.preset.label }
        }
        DiscoverTab.RARE -> s.rare.orEmpty().map { it to (it.typeDescription ?: it.typeCode) }
        DiscoverTab.LADD_PIA -> s.laddPia.orEmpty().sortedBy { it.callsign ?: it.registration ?: it.hex }.map { it to Interesting.reason(it) }
        DiscoverTab.NEW_TO_YOU -> {
            val now = System.currentTimeMillis()
            (nearby() + s.military.orEmpty()).filter { ac ->
                val first = ac.typeCode?.let { seenTypes?.firstSeen(it) } ?: return@filter false
                now - first < 7 * 24 * 3600_000L
            }.distinctBy { it.hex }.map { it to "First ${it.typeCode} you've seen this week" }
        }
        DiscoverTab.NOTABLE -> {
            val pool = (s.emergencies.orEmpty() + s.military.orEmpty() + nearby()).distinctBy { it.hex }
            pool.mapNotNull { ac -> score(ac)?.let { ac to it } }
                .sortedByDescending { it.second.first }
                .take(80)
                .map { it.first to it.second.second }
        }
    }

    private fun score(ac: Aircraft): Pair<Int, String>? = when {
        ac.emergency != null -> 100 to "Squawking ${ac.squawk}"
        Preset.VIP.matches(ac) -> 80 to "VIP / government"
        ac.typeCode in RARE_TYPES -> 70 to "Rare type"
        Preset.ISR.matches(ac) -> 60 to "AWACS / ISR"
        Preset.TANKERS.matches(ac) -> 50 to "Tanker"
        ac.typeCode?.uppercase() in Interesting.NOTABLE_TYPES -> 40 to "Notable type"
        ac.isInteresting -> 30 to "Flagged interesting"
        else -> null
    }

    companion object {
        val RARE_TYPES = listOf("A3ST", "A337", "BLCF", "A124", "AN22", "B52", "U2", "E4", "VC25", "C5M", "E6", "B2", "B1", "A400", "V22")
    }
}

@Composable
fun DiscoverScreen(
    viewModel: DiscoverViewModel,
    onBack: () -> Unit,
    onChoose: (Aircraft) -> Unit,
    onApplyPresetFilter: (app.squitter.data.settings.AircraftFilter) -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { viewModel.load() }
    val items = viewModel.items(state)
    ScreenScaffold("Discover", onBack, actions = {
        TextButton(onClick = { viewModel.load(force = true) }) { Text("Refresh") }
    }) { padding ->
        LazyColumn(Modifier.padding(padding).fillMaxSize()) {
            item {
                Row(Modifier.padding(horizontal = 12.dp)) {
                    ChoiceChips(DiscoverTab.entries, state.tab, { it.label }, viewModel::select)
                }
            }
            if (state.tab == DiscoverTab.PRESETS) {
                item {
                    Row(Modifier.padding(horizontal = 12.dp)) {
                        ChoiceChips(Preset.entries, state.preset, { it.label }, viewModel::selectPreset)
                    }
                    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(state.preset.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                        TextButton(onClick = { onApplyPresetFilter(presetFilter(state.preset)) }) { Text("Filter map") }
                    }
                    if (!state.preset.coveredByMilitaryFeed) {
                        Text(
                            "No worldwide feed exists for this preset, so this shows the area around the map.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 20.dp),
                        )
                    }
                }
            }
            if (state.tab == DiscoverTab.NOTABLE) {
                item {
                    Text(
                        "No public API publishes what people are watching, so this ranks live emergencies, VIP and special-mission flights and rare types instead.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
                    )
                }
            }
            if (state.tab == DiscoverTab.LADD_PIA) {
                item {
                    Text(
                        "LADD: owners asked FlightAware/FR24 to hide them. PIA: rotating privacy addresses. Shown here unfiltered.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
                    )
                }
            }
            if (state.loading) {
                item {
                    Row(Modifier.padding(20.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        CircularProgressIndicator(Modifier.height(20.dp))
                        Text(state.progress ?: "Loading…", style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            state.error?.let { err -> item { Text(err, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(20.dp)) } }
            if (!state.loading && items.isEmpty() && state.error == null) {
                item { Text("Nothing right now.", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(20.dp)) }
            }
            item {
                if (items.isNotEmpty()) Text("${items.size} aircraft", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp))
            }
            items(items, key = { it.first.hex }) { (ac, reason) ->
                AircraftRow(ac, null, null, reason = reason) { onChoose(ac) }
            }
            item { Spacer(Modifier.height(32.dp)) }
        }
    }
}

