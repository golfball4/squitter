package app.squitter.data.settings

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.serialization.json.Json

interface SettingsRepository {
    val settings: StateFlow<AppSettings>
    fun update(transform: (AppSettings) -> AppSettings)
}

/** Settings kept as a JSON blob in SharedPreferences, exposed as a StateFlow. */
class SettingsStore(context: Context, private val json: Json) : SettingsRepository {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    private val state = MutableStateFlow(load())
    override val settings: StateFlow<AppSettings> = state.asStateFlow()

    private fun load(): AppSettings = prefs.getString(KEY, null)
        ?.let { runCatching { json.decodeFromString(AppSettings.serializer(), it) }.getOrNull() }
        ?: AppSettings()

    override fun update(transform: (AppSettings) -> AppSettings) {
        val new = state.updateAndGet(transform)
        prefs.edit { putString(KEY, json.encodeToString(AppSettings.serializer(), new)) }
    }

    private companion object {
        const val KEY = "app_settings_v1"
    }
}

/** For tests and previews. */
class InMemorySettings(initial: AppSettings = AppSettings()) : SettingsRepository {
    private val state = MutableStateFlow(initial)
    override val settings: StateFlow<AppSettings> = state.asStateFlow()
    override fun update(transform: (AppSettings) -> AppSettings) {
        state.value = transform(state.value)
    }
}
