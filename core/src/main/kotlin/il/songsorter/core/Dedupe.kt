package il.songsorter.core

data class DupGroup(val keeper: ParsedTrack, val dupes: List<ParsedTrack>, val sure: Boolean)

/**
 * זוגות שהמשתמש סימן "אינם כפולים", כדי שלא יחזרו בסריקות הבאות.
 * הזיהוי לפי גודל ומשך ולא לפי נתיב, כי אחרי הסידור הקובץ עובר ומשנה שם.
 */
object NotDuplicates {
    fun identity(t: TrackInfo): String = t.sizeBytes.toString() + ":" + (t.durationSec?.let { Math.round(it) }?.toString() ?: "")

    fun pairKey(a: TrackInfo, b: TrackInfo): String = listOf(identity(a), identity(b)).sorted().joinToString("|")

    fun toJson(keys: Set<String>): String = kotlinx.serialization.json.Json.encodeToString(keys.sorted())

    fun fromJson(s: String): Set<String> =
        runCatching { kotlinx.serialization.json.Json.decodeFromString<List<String>>(s).toSet() }.getOrDefault(emptySet())
}

/** זיהוי כפילויות לפי זמר + כותרת מנורמלת + משך דומה, ובחירת העותק האיכותי לשמירה. */
object Deduper {
    private val parens = Regex("""[(\[][^)\]]*[)\]]""")

    fun titleKey(title: String): String {
        val noParens = title.replace(parens, " ")
        // ספרות נשארות: "שיר 1" ו"שיר 2" הם שירים שונים. מספרי רצועה בתחילת שם כבר הוסרו ב-cleanName.
        return Text.key(noParens)
    }

    private fun formatRank(ext: String) = when (ext) {
        "flac" -> 4.0; "wav", "aiff", "alac" -> 3.5; "m4a", "aac" -> 2.5; "mp3" -> 2.0; "ogg", "opus" -> 2.0; "wma" -> 1.0; else -> 0.5
    }

    fun quality(p: ParsedTrack): Double {
        val t = p.track
        val tags = listOf(t.tagTitle, t.tagArtist, t.tagAlbum).count { !it.isNullOrBlank() }
        return formatRank(t.extension) * 10_000 + (t.bitrateKbps ?: 0) + tags * 30 + t.sizeBytes / 1_000_000.0
    }

    private const val DURATION_TOLERANCE = 3.0

    fun find(parsed: List<ParsedTrack>, notDuplicates: Set<String> = emptySet()): List<DupGroup> {
        val all = findAll(parsed)
        if (notDuplicates.isEmpty()) return all
        return all.mapNotNull { g ->
            val left = g.dupes.filter { NotDuplicates.pairKey(g.keeper.track, it.track) !in notDuplicates }
            if (left.isEmpty()) null else g.copy(dupes = left)
        }
    }

    private fun findAll(parsed: List<ParsedTrack>): List<DupGroup> {
        val out = ArrayList<DupGroup>()
        val taken = HashSet<String>()
        fun addGroup(members: List<ParsedTrack>, sure: Boolean) {
            val ranked = members.sortedWith(compareByDescending<ParsedTrack> { quality(it) }.thenBy { it.track.path.length }.thenBy { it.track.path })
            out.add(DupGroup(ranked.first(), ranked.drop(1), sure))
            members.forEach { taken.add(it.track.path) }
        }
        // 1. אותו מזהה יוטיוב = אותה הקלטה, בלי קשר לשם ולשפה
        parsed.filter { it.track.youtubeId != null }.groupBy { it.track.youtubeId }.values.filter { it.size > 1 }.forEach { addGroup(it, true) }
        // 2. אותו גודל בבייטים ואותו משך (עד שנייה): עותק מדויק גם אם השם שונה לגמרי (עברית מול אנגלית)
        parsed.filter { it.track.path !in taken && it.track.sizeBytes > 100_000 && it.track.durationSec != null }
            .groupBy { it.track.sizeBytes }.values.filter { it.size > 1 }.forEach { same ->
                val sorted = same.sortedBy { it.track.durationSec }
                val cluster = sorted.filter { kotlin.math.abs(it.track.durationSec!! - sorted.first().track.durationSec!!) <= 1.0 }
                // עותק מדויק נמצא בתיקיות שונות; קבצים באותה תיקייה עם אותו גודל הם נתוני בדיקה או הקלטות זהות בכוונה
                if (cluster.size > 1 && cluster.map { it.track.folderPath }.distinct().size > 1) addGroup(cluster, true)
            }
        return out + findByTitle(parsed.filter { it.track.path !in taken })
    }

    private fun findByTitle(parsed: List<ParsedTrack>): List<DupGroup> {
        val groups = parsed
            .filter { it.kind != Kind.RINGTONE }
            .groupBy { p -> p.singers.map(Text::key).sorted().joinToString("&") + "#" + titleKey(p.title) }
            .filter { (k, v) -> v.size > 1 && k.substringAfter('#').length >= 2 }
        val out = ArrayList<DupGroup>()
        for ((key, members) in groups) {
            val noSinger = key.startsWith("#")
            // בלי זמר מזוהה דורשים משך ידוע ודומה, כדי לא לאחד שירים שונים בעלי שם זהה
            val known = members.filter { it.track.durationSec != null }.sortedBy { it.track.durationSec }
            val unknownDur = members.filter { it.track.durationSec == null }
            val clusters = ArrayList<MutableList<ParsedTrack>>()
            for (m in known) {
                val c = clusters.lastOrNull()
                if (c != null && m.track.durationSec!! - c.first().track.durationSec!! <= DURATION_TOLERANCE) c.add(m) else clusters.add(mutableListOf(m))
            }
            if (!noSinger && unknownDur.isNotEmpty()) {
                if (clusters.isEmpty()) clusters.add(unknownDur.toMutableList()) else clusters.maxByOrNull { it.size }!!.addAll(unknownDur)
            }
            for (c in clusters) {
                if (c.size < 2) continue
                val ranked = c.sortedWith(compareByDescending<ParsedTrack> { quality(it) }.thenBy { it.track.path.length }.thenBy { it.track.path })
                val sure = !noSinger && ranked.all { it.track.durationSec != null }
                out.add(DupGroup(ranked.first(), ranked.drop(1), sure))
            }
        }
        return out
    }
}

/** תיקיות שלא נוגעים בהן כברירת מחדל: הקלטות שיחה, רינגטונים, וואטסאפ, מערכת. */
class Exclusions(private val userExcluded: Set<String> = emptySet()) {
    private val defaultNames = setOf(
        "android", "call", "calls", "call recordings", "callrecordings", "recordings", "recorder", "voice recorder",
        "voicerecorder", "sound recorder", "ringtones", "ringtone", "notifications", "alarms", "alarm",
        ".thumbnails", "lost.dir", "system volume information", "\$recycle.bin", ".trash", ".trashed", "data", "obb",
    )

    fun isExcludedDirName(name: String): Boolean {
        val n = name.lowercase().trim()
        return n in defaultNames || n.startsWith("whatsapp") || n.startsWith("telegram") || n.startsWith(".")
    }

    fun isExcludedPath(path: String): Boolean {
        val norm = path.trimEnd('/')
        if (userExcluded.any { norm == it.trimEnd('/') || norm.startsWith(it.trimEnd('/') + "/") }) return true
        return norm.split('/').any { it.isNotEmpty() && isExcludedDirName(it) && !isStorageRootPart(it) }
    }

    private fun isStorageRootPart(name: String) = name == "storage" || name == "emulated"
}
