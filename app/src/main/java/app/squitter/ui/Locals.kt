package app.squitter.ui

import androidx.compose.runtime.staticCompositionLocalOf
import app.squitter.AppContainer

/** Formatter using the user's units. */
val LocalFormat = staticCompositionLocalOf { Format() }

/** App-wide services for screens that don't need a view model of their own. */
val LocalAppContainer = staticCompositionLocalOf<AppContainer> { error("AppContainer not provided") }
