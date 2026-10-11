package app.squitter

import android.app.Application
import app.squitter.alerts.AlertNotifications
import app.squitter.data.AircraftRepository
import app.squitter.data.CameraStore
import app.squitter.data.SeenTypesStore
import app.squitter.data.detail.AircraftInfoRepository
import app.squitter.data.detail.RouteRepository
import app.squitter.data.detail.TraceRepository
import app.squitter.data.location.LocationProvider
import app.squitter.data.ogn.OgnClient
import app.squitter.data.ogn.OgnDdbRepository
import app.squitter.data.ogn.OgnFeed
import app.squitter.data.overlay.OverlayRepository
import app.squitter.data.photo.PlanespottersPhotoSource
import app.squitter.data.playback.PlaybackRepository
import app.squitter.data.settings.SettingsStore
import app.squitter.data.source.ReadsbApiSource
import java.util.concurrent.TimeUnit
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import org.maplibre.android.MapLibre

class SquitterApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        MapLibre.getInstance(this)
        container = AppContainer(this)
        AlertNotifications.createChannels(this)
    }
}

/** Manual DI: one place that wires the app together. */
class AppContainer(val app: Application) {
    val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
        explicitNulls = false
        isLenient = true
    }

    val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .addInterceptor { chain ->
            chain.proceed(
                chain.request().newBuilder()
                    .header("User-Agent", "Squitter/${BuildConfig.VERSION_NAME} (Android; +https://github.com/golfball4/squitter)")
                    .build(),
            )
        }
        .build()

    /** Preferred source first, fallbacks after. Swap or reorder here. */
    val repository = AircraftRepository(
        sources = listOf(
            ReadsbApiSource.adsbLol(http, json),
            ReadsbApiSource.adsbFi(http, json),
        ),
    )

    val settings = SettingsStore(app, json)
    val photos = PlanespottersPhotoSource(http, json)
    val traces = TraceRepository(http, json)
    val routes = RouteRepository(http, json)
    val info = AircraftInfoRepository(http, json) { hex -> repository.rawByHexFrom("adsb.fi", hex) }
    val overlays = OverlayRepository(app, http, json)
    val playback = PlaybackRepository(app, http)
    val location = LocationProvider(app)
    val seenTypes = SeenTypesStore(app)
    val cameraStore = CameraStore(app)
    val ogn = OgnFeed(OgnClient(version = BuildConfig.VERSION_NAME), OgnDdbRepository(app, http, json))
}
