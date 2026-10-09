package app.squitter.widget

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import app.squitter.MainActivity
import app.squitter.SquitterApp
import app.squitter.ui.Format
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Quick Settings tile: tap to see what's above you right now; tap again within a few seconds
 * to open that aircraft in the app.
 */
class NearbyTileService : TileService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun onStartListening() {
        super.onStartListening()
        render()
    }

    override fun onClick() {
        super.onClick()
        val last = lastSummary
        if (last?.nearest != null && System.currentTimeMillis() - last.fetchedAt < OPEN_WINDOW_MS) {
            openApp(last.nearest.hex)
            return
        }
        qsTile?.apply {
            label = "Looking up…"
            state = Tile.STATE_ACTIVE
            updateTile()
        }
        scope.launch {
            val container = (application as SquitterApp).container
            lastSummary = runCatching { NearbySummary.load(container, radiusNm = 30) }.getOrNull()
            render(error = lastSummary == null)
        }
    }

    private fun render(error: Boolean = false) {
        val tile = qsTile ?: return
        val s = lastSummary
        when {
            error -> { tile.label = "Couldn't load"; setSubtitle(tile, "Tap to retry"); tile.state = Tile.STATE_INACTIVE }
            s == null -> { tile.label = "What's above me?"; setSubtitle(tile, "Tap to check"); tile.state = Tile.STATE_INACTIVE }
            !s.hasLocation -> { tile.label = "No location"; setSubtitle(tile, "Allow location in Squitter"); tile.state = Tile.STATE_INACTIVE }
            else -> {
                tile.label = s.nearest?.let { Format.title(it) } ?: "Quiet skies"
                setSubtitle(tile, if (s.emergencies.isNotEmpty()) "⚠ ${s.emergencies.size} emergency nearby" else s.nearestLine())
                tile.state = Tile.STATE_ACTIVE
            }
        }
        tile.updateTile()
    }

    private fun setSubtitle(tile: Tile, text: String) {
        if (Build.VERSION.SDK_INT >= 29) tile.subtitle = text
    }

    private fun openApp(hex: String) {
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(MainActivity.EXTRA_HEX, hex)
        }
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        } else {
            @Suppress("DEPRECATION", "StartActivityAndCollapseDeprecated")
            startActivityAndCollapse(intent)
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val OPEN_WINDOW_MS = 15_000L
        private var lastSummary: NearbySummary? = null
    }
}
