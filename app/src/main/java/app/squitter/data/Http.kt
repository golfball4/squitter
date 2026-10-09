package app.squitter.data

import java.io.IOException
import java.io.InputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/** GET a URL as text; null on 404, IOException on other failures. */
suspend fun OkHttpClient.getText(url: String): String? = withContext(Dispatchers.IO) {
    newCall(Request.Builder().url(url).build()).execute().use { response ->
        when {
            response.code == 404 -> null
            !response.isSuccessful -> throw IOException("HTTP ${response.code} for $url")
            else -> response.body.string()
        }
    }
}

/** GET a URL and hand the body stream to [read]; null on 404. */
suspend fun <T> OkHttpClient.getStream(url: String, read: (InputStream) -> T): T? = withContext(Dispatchers.IO) {
    newCall(Request.Builder().url(url).build()).execute().use { response ->
        when {
            response.code == 404 -> null
            !response.isSuccessful -> throw IOException("HTTP ${response.code} for $url")
            else -> response.body.byteStream().use(read)
        }
    }
}
