package app.squitter

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import app.squitter.alerts.AlertService
import app.squitter.ui.SquitterRoot
import app.squitter.ui.theme.SquitterTheme
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow

class MainActivity : ComponentActivity() {
    private val openAircraft = MutableSharedFlow<String>(replay = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        val container = (application as SquitterApp).container
        if (savedInstanceState == null) handle(intent)
        setContent {
            SquitterTheme {
                SquitterRoot(container, openAircraft)
            }
        }
    }

    override fun onStart() {
        super.onStart()
        // Restart the alert monitor if it should be running (e.g. after an update or reboot).
        val container = (application as SquitterApp).container
        AlertService.sync(this, container.settings.settings.value.alerts.enabled)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    /** `squitter://aircraft/<hex>` deep links and the EXTRA_HEX extra from notifications/widgets. */
    private fun handle(intent: Intent?) {
        val hex = intent?.getStringExtra(EXTRA_HEX)
            ?: intent?.data?.takeIf { it.scheme == "squitter" && it.host == "aircraft" }?.lastPathSegment
        hex?.lowercase()?.let { openAircraft.tryEmit(it) }
    }

    companion object {
        const val EXTRA_HEX = "app.squitter.extra.HEX"
    }
}
