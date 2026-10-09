package app.squitter

import android.app.Application
import app.squitter.data.AircraftRepository
import app.squitter.data.CameraStore
import app.squitter.data.photo.PlanespottersPhotoSource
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
    }
}

/** Manual DI: one place that wires the app together. */
class AppContainer(app: Application) {
    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
        explicitNulls = false
        isLenient = true
    }

    private val http = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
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

    val photos = PlanespottersPhotoSource(http, json)

    val cameraStore = CameraStore(app)
}
