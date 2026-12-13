package il.songsorter.core

import kotlin.math.sqrt

/** מילות רעש בשמות קבצים (קליפ רשמי, 320kbps, אתרים וכו'). מסירים רק קבוצות בסוגריים ומקטעים שלמים אחרי מפריד, לא מילים בתוך שם שיר. */
object NoiseRules {
    private val TOKENS: Set<String> = listOf(
        "חדש", "בלעדי", "האזינו", "צפו", "קליפ רשמי", "קליפ מילים", "קליפ", "וידאו קליפ", "וידאו", "מתוך האלבום",
        "גרסה שקטה", "גרסה ווקאלית", "ווקאלי", "אקפלה", "רמיקס", "רמיקס רשמי", "לייב", "הופעה חיה", "בקרוב", "סינגל חדש",
        "סינגל", "להיט", "מילים", "קריוקי", "פלייבק", "הקלטה נקייה", "איכות גבוהה", "איכות אולפן", "מקורי", "שידור חי",
        "הקלטת אולפן", "שיר חדש", "אלבום", "קאבר", "קאבר רשמי", "גרסת קאבר", "מוזיקה", "audio only", "נדיר", "ארכיון", "יוטיוב", "טלגרם", "וואטסאפ", "דרייב",
        "official music video", "official video", "official audio", "official lyric video", "official", "music video",
        "lyric video", "lyrics", "full album", "full hd", "4k", "1080p", "720p", "remix", "mashup", "live", "unplugged",
        "acoustic", "acapella", "a cappella", "karaoke", "playback", "instrumental", "cover", "master", "remastered",
        "studio version", "radio edit", "extended", "clean", "hd", "hq", "24bit", "16bit", "320kbps", "256kbps", "192kbps",
        "128kbps", "320", "vbr", "cbr", "mp3", "wav", "flac", "m4a", "aac", "ogg", "opus", "wma", "youtube", "yt", "audio",
        "new", "copy", "toker.fm", "toker", "kikar", "geula", "hidabroot", "telegram", "whatsapp",
        // שמות ערוצים ואתרים (מהרשימה של figchevron/SongSorter). בלי מילים שיכולות להיות שם שיר, כמו "חתונה" או "גאולה".
        "קול חי", "קול חי מיוזיק", "קול ברמה", "קול פליי", "כיכר השבת", "בחדרי חרדים", "הידברות", "טוקר", "ערוץ 7",
        "jdn", "jmusic", "jewishmusic", "mostlymusic", "kolchai", "kolplay", "kolbarama", "bhol", "geula.fm", "club mix", "dj mix",
    ).map(Text::key).toSet()

    private val group = Regex("""[(\[{]([^)\]}]*)[)\]}]""")
    private val partSplit = Regex("""\s+[-–—]\s+""")

    fun isNoisePhrase(s: String): Boolean {
        val k = Text.key(s)
        if (k.isEmpty()) return false
        if (k in TOKENS) return true
        val words = k.split(' ')
        return words.all { it in TOKENS || it.all(Char::isDigit) }
    }

    fun strip(raw: String): String {
        var s = group.replace(raw) { m -> if (isNoisePhrase(m.groupValues[1])) " " else m.value }
        val parts = s.split(partSplit).map { it.trim() }.filter { it.isNotEmpty() }
        if (parts.size > 1) {
            val kept = parts.filterNot(::isNoisePhrase)
            if (kept.isNotEmpty()) s = kept.joinToString(" - ")
        }
        return s.replace(Regex("""\s+"""), " ").trim()
    }
}

object Volumes {
    /** שורש האחסון של נתיב: /storage/emulated/0 או /storage/XXXX-XXXX. */
    fun rootOf(path: String): String {
        val p = path.split('/').filter { it.isNotEmpty() }
        return when {
            p.size >= 3 && p[0] == "storage" && p[1] == "emulated" -> "/storage/emulated/${p[2]}"
            p.size >= 2 && p[0] == "storage" -> "/storage/${p[1]}"
            p.isNotEmpty() -> "/${p[0]}"
            else -> "/"
        }
    }
}

/** כמה מקום פנוי נדרש בכל אחסון בגלל העתקות והעברות בין כרטיס SD לזיכרון פנימי. */
fun Plan.spaceNeededByVolume(): Map<String, Long> {
    val need = HashMap<String, Long>()
    for (i in toMove) {
        val size = i.parsed.track.sizeBytes
        val target = i.targetPath ?: continue
        if (Volumes.rootOf(target) != Volumes.rootOf(i.source)) need.merge(Volumes.rootOf(target), size, Long::plus)
        for (c in i.extraCopies) need.merge(Volumes.rootOf(c), size, Long::plus)
    }
    return need
}

/** זיהוי אקוסטי לקבצים בלי שם (AUD-2023-WA0004.mp3): חתימת אנרגיה בזמן + משך, מול שירים מזוהים. תמיד "לבדיקה", אף פעם לא אוטומטי. */
object Acoustic {
    const val BANDS = 16

    fun signature(samples: FloatArray, bands: Int = BANDS): FloatArray {
        if (samples.size < bands * 64) return FloatArray(0)
        val seg = samples.size / bands
        val e = FloatArray(bands) { b ->
            var s = 0.0
            for (i in b * seg until (b + 1) * seg) s += samples[i] * samples[i]
            sqrt(s / seg).toFloat()
        }
        // מנרמל לפי ממוצע, כדי שהחתימה לא תלויה בעוצמת ההקלטה
        val mean = e.average().toFloat().coerceAtLeast(1e-6f)
        return FloatArray(bands) { e[it] / mean }
    }

    fun cosine(a: FloatArray, b: FloatArray): Double {
        if (a.isEmpty() || a.size != b.size) return 0.0
        var d = 0.0; var na = 0.0; var nb = 0.0
        // מרכוז: מודד דמיון בצורה, לא בעוצמה
        val ma = a.average(); val mb = b.average()
        for (i in a.indices) { val x = a[i] - ma; val y = b[i] - mb; d += x * y; na += x * x; nb += y * y }
        return if (na == 0.0 || nb == 0.0) 0.0 else d / (sqrt(na) * sqrt(nb))
    }

    data class Match(val known: ParsedTrack, val similarity: Double)

    fun best(unknown: ParsedTrack, unknownSig: FloatArray, known: List<Pair<ParsedTrack, FloatArray>>, durationTol: Double = 3.5, minSimilarity: Double = 0.97): Match? {
        val d = unknown.track.durationSec ?: return null
        var best: Match? = null
        for ((k, sig) in known) {
            val kd = k.track.durationSec ?: continue
            if (kotlin.math.abs(kd - d) > durationTol) continue
            val sim = cosine(unknownSig, sig)
            if (sim >= minSimilarity && (best == null || sim > best.similarity)) best = Match(k, sim)
        }
        return best
    }
}

object Report {
    /** דוח טקסט קריא של התכנית או של מה שבוצע. */
    fun build(plan: Plan, result: ApplyResult? = null, dateText: String = ""): String = buildString {
        appendLine("דוח מסדר שירים $dateText".trim())
        appendLine("=".repeat(32))
        appendLine("קבצים: ${plan.items.size}  |  מוכנים: ${plan.count(Bucket.READY)}  |  לבדיקה: ${plan.count(Bucket.REVIEW)}  |  לא ידועים: ${plan.count(Bucket.UNKNOWN)}  |  כפילויות: ${plan.count(Bucket.DUPLICATE)}")
        if (result != null) {
            appendLine("הועברו: ${result.moved}  |  הועתקו: ${result.copied}  |  כשלונות: ${result.failures.size}")
            result.failures.forEach { appendLine("  ! $it") }
        }
        appendLine()
        for (b in Bucket.entries) {
            val items = plan.items.filter { it.bucket == b }
            if (items.isEmpty()) continue
            appendLine("[${b.label}] ${items.size}")
            items.forEach {
                val to = it.targetPath?.takeIf { t -> t != it.source } ?: "(נשאר במקום)"
                val mark = if (it.approved) "+" else "-"
                appendLine("  $mark ${it.source}  ->  $to   (${(it.parsed.confidence * 100).toInt()}%)")
            }
            appendLine()
        }
    }
}
