package app.squitter.ui

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.squitter.AppContainer
import app.squitter.ui.alerts.AlertsScreen
import app.squitter.ui.ar.ArScreen
import app.squitter.ui.ar.CompassScreen
import kotlinx.coroutines.flow.Flow

/** Screens above the map. The map is always the bottom of the stack. */
sealed interface Screen {
    data object Settings : Screen
    data object Discover : Screen
    data object Alerts : Screen
    data object Ar : Screen
    data object Compass : Screen
    data class Raw(val hex: String) : Screen

    companion object {
        fun encode(s: Screen) = when (s) {
            is Raw -> "raw:${s.hex}"
            else -> s::class.simpleName.orEmpty()
        }

        fun decode(s: String): Screen? = when {
            s.startsWith("raw:") -> Raw(s.removePrefix("raw:"))
            s == "Settings" -> Settings
            s == "Discover" -> Discover
            s == "Alerts" -> Alerts
            s == "Ar" -> Ar
            s == "Compass" -> Compass
            else -> null
        }
    }
}

@Composable
fun SquitterRoot(container: AppContainer, openAircraft: Flow<String>) {
    val vm = viewModel {
        SquitterViewModel(
            repository = container.repository,
            photos = container.photos,
            initialCamera = container.cameraStore.load(),
            saveCamera = container.cameraStore::save,
            settingsRepo = container.settings,
            traces = container.traces,
            routes = container.routes,
            info = container.info,
            overlays = container.overlays,
            history = container.playback,
            location = container.location,
            seenTypes = container.seenTypes,
            ogn = container.ogn,
        )
    }
    val stack = rememberSaveable(
        saver = listSaver(save = { list -> list.map(Screen::encode) }, restore = { saved -> mutableStateListOf(*saved.mapNotNull(Screen::decode).toTypedArray()) }),
    ) { mutableStateListOf<Screen>() }
    val push: (Screen) -> Unit = { stack.add(it) }
    val pop: () -> Unit = { if (stack.isNotEmpty()) stack.removeAt(stack.lastIndex) }

    // Deep links, notifications, widget and tile taps open a specific aircraft.
    LaunchedEffect(openAircraft) {
        openAircraft.collect { hex ->
            stack.clear()
            val found = vm.state.value.allAircraft.firstOrNull { it.hex == hex } ?: container.repository.byHex(hex)
            if (found != null) vm.focusOn(found) else vm.select(hex)
        }
    }

    val settings by vm.settings.collectAsStateWithLifecycle()
    CompositionLocalProvider(LocalAppContainer provides container) {
        CompositionLocalFormat(settings.units) {
            BackHandler(enabled = stack.isNotEmpty(), onBack = pop)
            when (val top = stack.lastOrNull()) {
                null -> MapScreen(
                    vm,
                    MapNavigation(
                        openDiscover = { push(Screen.Discover) },
                        openSettings = { push(Screen.Settings) },
                        openAlerts = { push(Screen.Alerts) },
                        openAr = { push(Screen.Ar) },
                        openCompass = { push(Screen.Compass) },
                        openRaw = { push(Screen.Raw(it)) },
                    ),
                )
                Screen.Settings -> SettingsScreen(vm, onBack = pop)
                Screen.Discover -> {
                    val discover = viewModel {
                        DiscoverViewModel(container.repository, container.seenTypes, nearby = { vm.state.value.allAircraft })
                    }
                    DiscoverScreen(
                        discover,
                        onBack = pop,
                        onChoose = { ac -> stack.clear(); vm.focusOn(ac) },
                        onApplyPresetFilter = { f -> vm.updateSettings { it.copy(filter = f) }; stack.clear() },
                    )
                }
                Screen.Alerts -> AlertsScreen(container, onBack = pop)
                Screen.Ar -> ArScreen(container, onBack = pop, onChoose = { ac -> stack.clear(); vm.focusOn(ac) })
                Screen.Compass -> CompassScreen(container, onBack = pop, onChoose = { ac -> stack.clear(); vm.focusOn(ac) })
                is Screen.Raw -> RawDataScreen(vm, top.hex, onBack = pop)
            }
        }
    }
}
