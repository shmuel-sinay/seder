package il.songsorter.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** תוצאת פענוח של קובץ: חתימה אקוסטית, קצב ואנרגיה. failed = הקובץ לא נפתח, לא לנסות שוב. */
@Serializable
data class AcousticEntry(
    val signature: List<Float>? = null,
    val bpm: Double? = null,
    val energy: Double? = null,
    val failed: Boolean = false,
)

/**
 * מטמון לניתוח השמע, כדי שסריקה חוזרת לא תפענח שוב אלפי קבצים.
 * המפתח כולל גודל ותאריך שינוי, כך שקובץ שהשתנה מנותח מחדש. תקרה על מספר הרשומות: הישנות יוצאות ראשונות.
 */
class AcousticCache(private val maxEntries: Int = 20_000) {
    private val map = LinkedHashMap<String, AcousticEntry>()

    val size: Int get() = map.size

    @Synchronized fun get(key: String): AcousticEntry? = map[key]

    @Synchronized fun put(key: String, e: AcousticEntry) {
        map.remove(key)
        map[key] = e
        while (map.size > maxEntries) map.remove(map.keys.first())
    }

    @Synchronized fun toJson(): String = JSON.encodeToString(map.toMap())

    companion object {
        private val JSON = Json { ignoreUnknownKeys = true }

        fun key(path: String, sizeBytes: Long, lastModified: Long) = "$path|$sizeBytes|$lastModified"

        fun fromJson(s: String, maxEntries: Int = 20_000): AcousticCache {
            val c = AcousticCache(maxEntries)
            runCatching { JSON.decodeFromString<Map<String, AcousticEntry>>(s) }.getOrNull()?.forEach { (k, v) -> c.put(k, v) }
            return c
        }
    }
}
