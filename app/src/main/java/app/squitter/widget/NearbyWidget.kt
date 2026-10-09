package app.squitter.widget

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.action.ActionParameters
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import app.squitter.MainActivity
import app.squitter.SquitterApp
import app.squitter.ui.Format
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import kotlin.coroutines.cancellation.CancellationException

/** Home-screen widget: the nearest aircraft overhead and any emergencies nearby. */
class NearbyWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val container = (context.applicationContext as SquitterApp).container
        val summary = try {
            NearbySummary.load(container)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
        provideContent { Content(context, summary) }
    }

    @Composable
    private fun Content(context: Context, s: NearbySummary?) {
        val bg = ColorProvider(Color(0xF0161A21))
        val fg = ColorProvider(Color(0xFFE6E9EE))
        val muted = ColorProvider(Color(0xFF9AA3AF))
        val accent = ColorProvider(Color(0xFFFFC94A))
        val red = ColorProvider(Color(0xFFFF4D4D))
        val open = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            s?.nearest?.hex?.let { putExtra(MainActivity.EXTRA_HEX, it) }
        }
        Column(
            GlanceModifier.fillMaxSize().background(bg).cornerRadius(20.dp).padding(14.dp).clickable(actionStartActivity(open)),
        ) {
            Row(GlanceModifier.fillMaxWidth()) {
                Text("OVERHEAD", style = TextStyle(color = accent, fontSize = 11.sp, fontWeight = FontWeight.Bold), modifier = GlanceModifier.defaultWeight())
                Text(
                    "↻ " + LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm")),
                    style = TextStyle(color = muted, fontSize = 11.sp),
                    modifier = GlanceModifier.clickable(actionRunCallback<RefreshAction>()),
                )
            }
            Spacer(GlanceModifier.height(4.dp))
            when {
                s == null -> Text("Couldn't load. Tap ↻ to retry.", style = TextStyle(color = fg, fontSize = 14.sp))
                !s.hasLocation -> Text("Allow location or set a home location in Squitter.", style = TextStyle(color = fg, fontSize = 14.sp))
                else -> {
                    Text(s.nearest?.let { Format.title(it) } ?: "Quiet skies", style = TextStyle(color = fg, fontSize = 20.sp, fontWeight = FontWeight.Bold))
                    Text(s.nearestLine(), style = TextStyle(color = muted, fontSize = 13.sp))
                    Spacer(GlanceModifier.height(6.dp))
                    if (s.emergencies.isEmpty()) {
                        Text("${s.count} aircraft within 60 nm · no emergencies", style = TextStyle(color = muted, fontSize = 12.sp))
                    } else {
                        s.emergencies.take(2).forEach { ac ->
                            Text("⚠ ${ac.squawk} ${Format.title(ac)} · ${ac.emergency?.label}", style = TextStyle(color = red, fontSize = 13.sp, fontWeight = FontWeight.Bold))
                        }
                    }
                }
            }
        }
    }
}

class RefreshAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        NearbyWidget().update(context, glanceId)
    }
}

class NearbyWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = NearbyWidget()
}
