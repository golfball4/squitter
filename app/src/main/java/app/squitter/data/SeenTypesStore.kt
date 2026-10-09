package app.squitter.data

import android.content.Context
import androidx.core.content.edit

/** Remembers which aircraft types the user has encountered, and when first. */
class SeenTypesStore(context: Context) {
    private val prefs = context.getSharedPreferences("seen_types", Context.MODE_PRIVATE)
    private val firstSeen: MutableMap<String, Long> =
        prefs.all.mapNotNull { (k, v) -> (v as? Long)?.let { k to it } }.toMap(HashMap())

    /** Records types; returns those never seen before. */
    @Synchronized
    fun record(types: Collection<String>, now: Long): Set<String> {
        val new = types.filter { it.isNotBlank() && it !in firstSeen }.toSet()
        if (new.isNotEmpty()) {
            new.forEach { firstSeen[it] = now }
            prefs.edit { new.forEach { putLong(it, now) } }
        }
        return new
    }

    @Synchronized
    fun firstSeen(type: String): Long? = firstSeen[type]

    @Synchronized
    fun count(): Int = firstSeen.size
}
