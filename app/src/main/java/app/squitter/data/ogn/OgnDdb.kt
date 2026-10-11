package app.squitter.data.ogn

import android.content.Context
import app.squitter.data.getText
import java.io.File
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient

/** One device from the OGN Device Database, including the owner's privacy choices. */
@Serializable
data class DdbEntry(
    @SerialName("device_type") val deviceType: String = "",
    @SerialName("device_id") val deviceId: String = "",
    @SerialName("aircraft_model") val model: String = "",
    val registration: String = "",
    val cn: String = "",
    /** "N" = the owner doesn't want the aircraft shown at all. */
    val tracked: String = "Y",
    /** "N" = may be shown, but without anything that identifies it. */
    val identified: String = "Y",
) {
    val isTracked: Boolean get() = !tracked.equals("N", ignoreCase = true)
    val isIdentified: Boolean get() = !identified.equals("N", ignoreCase = true)
}

/** Lookup of device id → DDB entry. */
fun interface DeviceDatabase {
    fun lookup(address: String, type: OgnAddressType): DdbEntry?
}

/**
 * The OGN Device Database (ddb.glidernet.org): registrations, competition numbers and the
 * tracking / identification consent we are required to honour. Cached on disk for a day.
 */
class OgnDdbRepository(context: Context, private val client: OkHttpClient, private val json: Json) {
    @Serializable
    private data class Dump(val devices: List<DdbEntry> = emptyList())

    private val file = File(context.filesDir, "ogn/ddb.json")
    private val mutex = Mutex()
    @Volatile private var index: Map<String, DdbEntry>? = null
    @Volatile private var loadedAt = 0L

    /** Loads (and refreshes when older than a day) the database. Returns null if unavailable. */
    suspend fun load(): DeviceDatabase? = mutex.withLock {
        withContext(Dispatchers.IO) {
            val now = System.currentTimeMillis()
            val fresh = file.exists() && now - file.lastModified() < DAY_MS
            if (!fresh) {
                runCatching { client.getText(URL) }.getOrNull()?.let { text ->
                    file.parentFile?.mkdirs()
                    file.writeText(text)
                    index = null
                }
            }
            if (index == null || now - loadedAt > DAY_MS) {
                val text = file.takeIf { it.exists() }?.readText() ?: return@withContext null
                val dump = runCatching { json.decodeFromString(Dump.serializer(), text) }.getOrNull() ?: return@withContext null
                index = buildIndex(dump.devices)
                loadedAt = now
            }
            val i = index ?: return@withContext null
            DeviceDatabase { address, type -> lookup(i, address, type) }
        }
    }

    companion object {
        private const val URL = "https://ddb.glidernet.org/download/?j=1&t=1"
        private const val DAY_MS = 24 * 3600_000L

        fun buildIndex(devices: List<DdbEntry>): Map<String, DdbEntry> {
            val map = HashMap<String, DdbEntry>(devices.size * 2)
            for (d in devices) {
                val id = d.deviceId.uppercase(Locale.ROOT)
                map["${d.deviceType.uppercase(Locale.ROOT)}:$id"] = d
                // Also by bare id, for random/unknown address types.
                map.putIfAbsent(id, d)
            }
            return map
        }

        fun lookup(index: Map<String, DdbEntry>, address: String, type: OgnAddressType): DdbEntry? {
            val id = address.uppercase(Locale.ROOT)
            return type.ddbCode?.let { index["$it:$id"] } ?: index[id]
        }
    }
}
