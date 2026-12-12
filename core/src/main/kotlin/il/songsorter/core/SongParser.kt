package il.songsorter.core

import kotlinx.serialization.Serializable

/** קובץ שמע כפי שנסרק מהמכשיר (בלי תלות באנדרואיד, כדי שאפשר יהיה לבדוק ב-JVM). */
@Serializable
data class TrackInfo(
    val path: String,
    val sizeBytes: Long = 0,
    val durationSec: Double? = null,
    val bitrateKbps: Int? = null,
    val tagTitle: String? = null,
    val tagArtist: String? = null,
    val tagAlbumArtist: String? = null,
    val tagAlbum: String? = null,
    val tagTrack: Int? = null,
) {
    val fileName: String get() = path.substringAfterLast('/')
    val extension: String get() = fileName.substringAfterLast('.', "").lowercase()
    val stem: String get() = if ('.' in fileName) fileName.substringBeforeLast('.') else fileName
    val folderPath: String get() = path.substringBeforeLast('/', "")
    val folderName: String get() = folderPath.substringAfterLast('/')
    val parentFolderName: String get() = folderPath.substringBeforeLast('/', "").substringAfterLast('/')
}

enum class Kind(val label: String) { SONG("שיר"), RINGTONE("רינגטון או התראה"), SHORT("קטע קצר"), LONG("מחרוזת, שיעור או הקלטה ארוכה") }

enum class Signal(val label: String) {
    TAG_ARTIST("תגית זמר"), TAG_ALBUM_ARTIST("תגית זמר אלבום"), FILENAME("שם הקובץ"),
    FILENAME_FUZZY("שם הקובץ (כתיב דומה)"), FILENAME_LOOSE("שם הקובץ (בתוך טקסט)"), LATIN("שם לועזי"),
    FOLDER("שם התיקייה"), CONTEXT("שאר הקבצים בתיקייה"), USER("בחירה שלך"), TAG_UNKNOWN("תגית זמר לא מוכר"),
}

data class ParsedTrack(
    val track: TrackInfo,
    val singers: List<String>,
    val title: String,
    val album: String?,
    val confidence: Double,
    val kind: Kind,
    val reasons: List<String>,
    val unrecognizedSinger: Boolean = false,
    val conflict: Boolean = false,
)

object AudioKinds {
    fun classify(durationSec: Double?): Kind = when {
        durationSec == null -> Kind.SONG
        durationSec < 45 -> Kind.RINGTONE
        durationSec < 90 -> Kind.SHORT
        durationSec > 720 -> Kind.LONG
        else -> Kind.SONG
    }
}

private data class Evidence(val singers: List<String>, val signal: Signal, val score: Double)

/** מחלץ זמר/ים, שם שיר ואלבום ממספר מקורות, ומחשב ציון ודאות. */
class SongParser(private val db: SingerDb) {

    private val junkParen = Regex("""[(\[]\s*(?:\d{2,3}\s*kbps|official[^)\]]*|audio|hd|new|copy|\d{1,2}|חדש|מקור|חדשה|סינגל|עותק[^)\]]*)\s*[)\]]""", RegexOption.IGNORE_CASE)
    private val leadingNumber = Regex("""^\s*[(\[]?\d{1,3}[)\]]?\s*[-._)\s]+\s*""")
    private val site = Regex("""(?:www\.)?[\w-]+\.(?:com|co\.il|net|org|co|il|me)\b""", RegexOption.IGNORE_CASE)
    private val partSplit = Regex("""\s+[-–—]\s+|\s*\|\s*|\s+_\s+""")
    private val junkValues = setOf("unknown", "<unknown>", "unknown artist", "various artists", "va", "אמן לא ידוע", "לא ידוע", "artist", "track", "audio", "")

    fun cleanName(raw: String): String {
        var s = Text.fixMojibake(raw)
        s = s.replace('_', ' ').replace(site, " ")
        repeat(2) { s = s.replace(junkParen, " ") }
        s = s.replace(leadingNumber, "")
        s = s.replace(Regex("""\s+"""), " ").trim().trim('-', '–', '—', ' ')
        return s
    }

    private fun isJunk(v: String?) = v == null || Text.key(v) in junkValues || Text.key(v).matches(Regex("""(track|audio|רצועה)? ?\d*"""))

    private data class Split(val singers: List<SingerHit>, val title: String, val fuzzyOnly: Boolean, val loose: Boolean)

    /** מפרק טקסט לחלקים לפי מפרידים; חלק ששייך כולו לזמרים נחשב "חלק זמר", השאר הוא הכותרת. */
    private fun analyze(text: String): Split {
        val parts = text.split(partSplit).map { it.trim() }.filter { it.isNotEmpty() }
        val hits = ArrayList<SingerHit>()
        val rest = ArrayList<String>()
        for (p in parts) {
            val scan = db.scan(p)
            val single = scan.hits.size == 1 && scan.tokenCount > scan.hits[0].lastToken - scan.hits[0].firstToken + 1
            if (scan.hits.isNotEmpty() && scan.coverage >= 0.7 && !single) hits.addAll(scan.hits) else rest.add(p)
        }
        // חלק עם זמר בודד שמכסה את כל החלק (למשל "שוואקי")
        if (hits.isEmpty()) {
            for (p in parts) {
                val scan = db.scan(p)
                if (scan.hits.size == 1 && scan.coverage >= 0.99) { hits.addAll(scan.hits); rest.remove(p) }
            }
        }
        var loose = false
        if (hits.isEmpty()) {
            // זמר בתוך טקסט חופשי: ודאות נמוכה יותר, ובלי להסיר מהכותרת
            val scan = db.scan(text)
            val multi = scan.hits.filter { it.lastToken > it.firstToken }
            if (multi.isNotEmpty()) { hits.addAll(multi); loose = true }
        }
        val title = if (loose) text else rest.joinToString(" - ")
        return Split(hits.distinctBy { it.singer }, title.trim(), hits.isNotEmpty() && hits.all { !it.exact }, loose)
    }

    fun parse(t: TrackInfo, override: List<String>? = null, contextSingers: List<String>? = null): ParsedTrack {
        val reasons = ArrayList<String>()
        val evidence = ArrayList<Evidence>()

        // שם קובץ
        val base = cleanName(t.stem)
        val fn = analyze(base)
        if (fn.singers.isNotEmpty()) {
            val sig = when { fn.loose -> Signal.FILENAME_LOOSE; fn.fuzzyOnly -> Signal.FILENAME_FUZZY; else -> Signal.FILENAME }
            val score = when (sig) { Signal.FILENAME -> 0.85; Signal.FILENAME_FUZZY -> 0.62; else -> 0.55 }
            evidence += Evidence(fn.singers.map { it.singer }, sig, score)
        } else {
            val latin = db.scanLatin(base)
            if (latin.isNotEmpty()) evidence += Evidence(latin.map { it.singer }, Signal.LATIN, 0.65)
        }

        // תגיות
        val tagTitle = t.tagTitle?.let { cleanName(it) }?.takeUnless { isJunk(it) }
        var titleFromTag: String? = null
        if (tagTitle != null) {
            val tt = analyze(tagTitle)
            titleFromTag = tt.title.ifBlank { tagTitle }
            if (tt.singers.isNotEmpty() && !tt.loose) evidence += Evidence(tt.singers.map { it.singer }, Signal.FILENAME, 0.7)
        }
        var unrecognized: String? = null
        fun tagEvidence(raw: String?, signal: Signal, score: Double) {
            val v = raw?.let { Text.fixMojibake(it).trim() }
            if (isJunk(v)) return
            val scan = db.scan(v!!)
            if (scan.hits.isNotEmpty() && scan.coverage >= 0.7) {
                val exact = scan.hits.all { it.exact }
                evidence += Evidence(scan.hits.map { it.singer }.distinct(), signal, if (exact) score else score - 0.25)
            } else if (unrecognized == null && signal == Signal.TAG_ARTIST) {
                unrecognized = v
            }
        }
        tagEvidence(t.tagArtist, Signal.TAG_ARTIST, 0.9)
        tagEvidence(t.tagAlbumArtist, Signal.TAG_ALBUM_ARTIST, 0.85)

        // תיקייה
        val folderScan = db.scan(Text.fixMojibake(t.folderName), fuzzy = true)
        if (folderScan.hits.isNotEmpty() && folderScan.coverage >= 0.7) {
            evidence += Evidence(folderScan.hits.map { it.singer }.distinct(), Signal.FOLDER, if (folderScan.hits.all { it.exact }) 0.7 else 0.5)
        } else {
            val up = db.scan(Text.fixMojibake(t.parentFolderName))
            if (up.hits.isNotEmpty() && up.coverage >= 0.7) evidence += Evidence(up.hits.map { it.singer }.distinct(), Signal.FOLDER, 0.45)
        }
        if (contextSingers != null && contextSingers.isNotEmpty()) evidence += Evidence(contextSingers, Signal.CONTEXT, 0.65)
        if (override != null && override.isNotEmpty()) evidence += Evidence(override, Signal.USER, 1.0)

        // שקלול: מקור חזק ביותר קובע; מקורות שחופפים אליו מתמזגים; מקורות בסתירה מורידים ודאות
        var singers: List<String> = emptyList()
        var confidence = 0.0
        var conflict = false
        var unknownNew = false
        val sorted = evidence.sortedByDescending { it.score }
        if (sorted.isNotEmpty()) {
            val primary = sorted.first()
            val agreeing = sorted.filter { e -> e.singers.any { it in primary.singers } }
            val disagreeing = sorted.filter { e -> e.singers.none { it in primary.singers } }
            singers = primary.singers
            val extra = agreeing.flatMap { it.singers }.distinct().filter { it !in singers }
            if (primary.signal != Signal.USER) singers = singers + extra.filter { s -> agreeing.count { s in it.singers } >= 1 && agreeing.any { it.signal != Signal.CONTEXT && s in it.singers } }
            // ודאות = noisy-OR על המקורות התומכים
            confidence = 1.0 - agreeing.fold(1.0) { acc, e -> acc * (1.0 - e.score) }
            if (disagreeing.any { it.score >= 0.6 } && primary.signal != Signal.USER) {
                conflict = true
                confidence *= 0.75
            }
            for (e in agreeing) reasons += "${e.signal.label}: ${e.singers.joinToString(" ו")}"
            for (e in disagreeing) if (primary.signal != Signal.USER) reasons += "סתירה, ${e.signal.label}: ${e.singers.joinToString(" ו")}"
        } else if (unrecognized != null) {
            singers = listOf(unrecognized!!)
            confidence = 0.55
            unknownNew = true
            reasons += "${Signal.TAG_UNKNOWN.label}: ${unrecognized}"
        }
        confidence = confidence.coerceIn(0.0, 0.99).let { if (override != null && override.isNotEmpty()) 1.0 else it }

        // כותרת: תגית אם קיימת, אחרת מהשם. בלי השם של הזמר עצמו.
        var title = titleFromTag ?: fn.title
        title = title.ifBlank { fn.title }.ifBlank { base }.ifBlank { t.stem }
        if (title.isBlank()) title = t.stem

        val album = t.tagAlbum?.let { Text.fixMojibake(it).trim() }?.takeUnless { isJunk(it) }
        return ParsedTrack(t, singers, title.trim(), album, confidence, AudioKinds.classify(t.durationSec), reasons, unknownNew, conflict)
    }

    /**
     * ניתוח כל הקבצים יחד: קבצים בלי זמר בתיקייה שרוב הקבצים בה שייכים לזמר אחד
     * מקבלים אותו זמר כהקשר (ודאות בינונית, לבדיקה).
     */
    fun parseAll(tracks: List<TrackInfo>, overrides: Map<String, List<String>> = emptyMap()): List<ParsedTrack> {
        val first = tracks.map { parse(it, overrides[it.path]) }
        val byFolder = first.groupBy { it.track.folderPath }
        val contextByFolder = HashMap<String, List<String>>()
        for ((folder, list) in byFolder) {
            val resolved = list.filter { it.singers.isNotEmpty() && it.confidence >= 0.8 && !it.unrecognizedSinger }
            if (resolved.size < 3) continue
            val top = resolved.groupingBy { it.singers }.eachCount().maxByOrNull { it.value } ?: continue
            if (top.value.toDouble() / list.size >= 0.6) contextByFolder[folder] = top.key
        }
        return first.map { p ->
            val ctx = contextByFolder[p.track.folderPath]
            if (p.singers.isEmpty() && ctx != null) parse(p.track, overrides[p.track.path], ctx) else p
        }
    }
}
