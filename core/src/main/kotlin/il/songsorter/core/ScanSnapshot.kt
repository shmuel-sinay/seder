package il.songsorter.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** תמונת מצב של סריקה אחרונה (קבצים, אישורים, דחיות ותיקונים ידניים), כדי לחזור אליה אחרי יציאה מהאפליקציה. */
@Serializable
data class ScanSnapshot(
    val savedAt: Long,
    val sources: List<String>,
    val tracks: List<TrackInfo>,
    val overrides: Map<String, List<String>> = emptyMap(),
    val approvals: Set<String> = emptySet(),
    val rejections: Set<String> = emptySet(),
    val titles: Map<String, String> = emptyMap(),
) {
    fun isFresh(now: Long): Boolean = now - savedAt in 0..MAX_AGE_MS
    fun matches(currentSources: List<String>): Boolean = sources == currentSources
    fun toJson(): String = JSON.encodeToString(this)

    companion object {
        const val MAX_AGE_MS = 3_600_000L
        private val JSON = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        fun fromJson(s: String): ScanSnapshot? = runCatching { JSON.decodeFromString<ScanSnapshot>(s) }.getOrNull()
    }
}
