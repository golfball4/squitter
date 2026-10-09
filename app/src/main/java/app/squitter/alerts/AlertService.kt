package app.squitter.alerts

import android.Manifest
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.BatteryManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import app.squitter.SquitterApp
import app.squitter.data.settings.AppSettings
import app.squitter.data.settings.WatchItem
import app.squitter.data.settings.WatchKind
import app.squitter.data.source.GlobalQuery
import app.squitter.domain.Aircraft
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Foreground service that polls around the user (or home) and runs the [AlertEngine].
 * It stretches its interval on low battery or battery saver, and stops itself when alerts
 * are switched off.
 */
class AlertService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var loop: Job? = null
    private val engine = AlertEngine()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val notification = AlertNotifications.service(this, "Starting…")
        if (Build.VERSION.SDK_INT >= 34) {
            var type = ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            if (hasLocation()) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
            startForeground(AlertNotifications.SERVICE_NOTIFICATION_ID, notification, type)
        } else {
            startForeground(AlertNotifications.SERVICE_NOTIFICATION_ID, notification)
        }
        if (loop?.isActive != true) loop = scope.launch { run() }
        return START_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private suspend fun run() {
        val container = (application as SquitterApp).container
        while (scope.isActive) {
            val settings = container.settings.settings.value
            if (!settings.alerts.enabled) {
                stopSelf()
                return
            }
            val status = try {
                check(settings)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                "Last check failed: ${e.message}"
            }
            val slow = batteryLow()
            updateStatus(status + if (slow) " · battery saver: checking less often" else "")
            val base = settings.alerts.intervalSeconds.coerceIn(15, 600) * 1000L
            delay(if (slow) base * 3 else base)
        }
    }

    private suspend fun check(settings: AppSettings): String {
        val container = (application as SquitterApp).container
        val repo = container.repository
        val alerts = settings.alerts
        val center = container.location.lastKnown() ?: settings.homeLocation

        val radii = buildList {
            add(alerts.overhead.radiusNm)
            if (alerts.lowAltitude.enabled) add(alerts.lowAltitude.radiusNm.toDouble())
            if (alerts.holding) add(40.0)
            alerts.emergencies.radiusNm?.let { add(it.toDouble()) }
            alerts.geofences.filter { it.aroundMe }.forEach { add(it.radiusNm.toDouble()) }
            alerts.watchlist.mapNotNull { it.radiusNm }.forEach { add(it.toDouble()) }
        }
        val radius = (radii.maxOrNull() ?: 25.0).coerceIn(10.0, 250.0).toInt()
        val nearby = center?.let { repo.aircraftNear(it.lat, it.lon, radius).aircraft }.orEmpty()

        val worldwide = if (alerts.emergencies.enabled && alerts.emergencies.radiusNm == null) {
            listOf("7500", "7600", "7700").flatMap { sq -> runCatching { repo.global(GlobalQuery.Squawk(sq)) }.getOrDefault(emptyList()) }
        } else {
            emptyList()
        }

        val watchHits = HashMap<WatchItem, List<Aircraft>>()
        for (item in alerts.watchlist.filter { it.radiusNm == null }.take(MAX_LOOKUPS)) {
            watchHits[item] = runCatching {
                when (item.kind) {
                    WatchKind.HEX -> listOfNotNull(repo.byHex(item.value.lowercase()))
                    WatchKind.REGISTRATION, WatchKind.CALLSIGN -> repo.search(item.value)
                    WatchKind.TYPE -> repo.global(GlobalQuery.Type(item.value))
                }
            }.getOrDefault(emptyList())
        }

        val fenceAircraft = alerts.geofences.filter { !it.aroundMe && it.center != null }.take(3).associate { fence ->
            val c = fence.center!!
            fence.name to runCatching { repo.aircraftNear(c.lat, c.lon, fence.radiusNm.coerceIn(5, 250)).aircraft }.getOrDefault(emptyList())
        }

        val events = engine.evaluate(alerts, Observation(System.currentTimeMillis(), center, nearby, worldwide, watchHits, fenceAircraft))
        events.forEach { AlertNotifications.post(this, it) }
        val time = LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm"))
        return if (center == null) "Checked $time · set a home location or allow location for nearby alerts"
        else "Checked $time · ${nearby.size} aircraft within $radius nm"
    }

    private fun updateStatus(text: String) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        runCatching {
            NotificationManagerCompat.from(this).notify(AlertNotifications.SERVICE_NOTIFICATION_ID, AlertNotifications.service(this, text))
        }
    }

    private fun hasLocation() =
        ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun batteryLow(): Boolean {
        val power = getSystemService(PowerManager::class.java)
        if (power?.isPowerSaveMode == true) return true
        val status = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return false
        val level = status.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = status.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
        val plugged = status.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
        return !plugged && level >= 0 && level * 100 / scale < 20
    }

    companion object {
        private const val MAX_LOOKUPS = 8

        /** Starts or stops the service to match the settings. Call while the app is in the foreground. */
        fun sync(context: Context, enabled: Boolean) {
            val intent = Intent(context, AlertService::class.java)
            if (enabled) {
                runCatching { ContextCompat.startForegroundService(context, intent) }
            } else {
                context.stopService(intent)
            }
        }
    }
}
