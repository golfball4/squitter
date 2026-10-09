package app.squitter.alerts

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import app.squitter.MainActivity
import app.squitter.R

object AlertNotifications {
    const val CHANNEL_ALERTS = "alerts"
    const val CHANNEL_QUIET = "alerts_quiet"
    const val CHANNEL_SERVICE = "alerts_service"
    const val SERVICE_NOTIFICATION_ID = 1

    fun createChannels(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannels(
            listOf(
                NotificationChannel(CHANNEL_ALERTS, "Alerts", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "Emergencies, watchlist, geofences and the overhead chime"
                    enableVibration(true)
                },
                NotificationChannel(CHANNEL_QUIET, "Quiet alerts", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "Overhead, circling and low-altitude notices without sound"
                    setSound(null, null)
                },
                NotificationChannel(CHANNEL_SERVICE, "Alert monitor", NotificationManager.IMPORTANCE_MIN).apply {
                    description = "Shown while Squitter watches for alerts in the background"
                },
            ),
        )
    }

    fun openAircraftIntent(context: Context, hex: String?, requestCode: Int): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            hex?.let { putExtra(MainActivity.EXTRA_HEX, it) }
        }
        return PendingIntent.getActivity(context, requestCode, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    fun post(context: Context, event: AlertEvent) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
            android.os.Build.VERSION.SDK_INT >= 33
        ) return
        val notification = NotificationCompat.Builder(context, if (event.loud) CHANNEL_ALERTS else CHANNEL_QUIET)
            .setSmallIcon(R.drawable.ic_stat_plane)
            .setContentTitle(event.title)
            .setContentText(event.body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(event.body))
            .setCategory(if (event.kind == AlertKind.EMERGENCY) NotificationCompat.CATEGORY_ALARM else NotificationCompat.CATEGORY_EVENT)
            .setPriority(if (event.loud) NotificationCompat.PRIORITY_HIGH else NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .setContentIntent(openAircraftIntent(context, event.hex, event.key.hashCode()))
            .build()
        runCatching { NotificationManagerCompat.from(context).notify(event.key.hashCode(), notification) }
    }

    fun service(context: Context, text: String) = NotificationCompat.Builder(context, CHANNEL_SERVICE)
        .setSmallIcon(R.drawable.ic_stat_plane)
        .setContentTitle("Watching for alerts")
        .setContentText(text)
        .setOngoing(true)
        .setContentIntent(openAircraftIntent(context, null, 0))
        .build()
}
