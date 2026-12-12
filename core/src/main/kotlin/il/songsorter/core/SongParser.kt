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
    val ancestorFolderName: String get() = folderPath.substringBeforeLast('/', "").substringBeforeLast('/', "").substringAfterLast('/')
}

enum class Kind(val label: String) { SONG("שיר"), RINGTONE("רינגטון או התראה"), SHORT("קטע קצר"), LONG("מחרוזת, שיעור או הקלטה ארוכה") }

enum class Signal(val label: String) {
    TAG_ARTIST("תגית זמר"), TAG_ALBUM_ARTIST("תגית זמר אלבום"), FILENAME("שם הקובץ"),
    FILENAME_FUZZY("שם הקובץ (כתיב דומה)"), FILENAME_LOOSE("שם הקובץ (בתוך טקסט)"), FILENAME_NEW("שם הקובץ (חלק בשמות שאינם במאגר)"), LATIN("שם לועזי"),
    FOLDER("שם התיקייה"), ACOUSTIC("התאמה אקוסטית לשיר מזוהה"), CONTEXT("שאר הקבצים בתיקייה"), USER("בחירה שלך"), TAG_UNKNOWN("תגית זמר לא מוכר"),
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
    /** שמות זמרים בקובץ שלא קיימים במאגר (ייתכן שהם זמרים חדשים). */
    val newNames: List<String> = emptyList(),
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
class SongParser(private val db: SingerDb, batchNames: Set<String> = emptySet()) {
    private val batchKeys: Set<String> = batchNames.map(Text::key).toSet()

    private val junkParen = Regex("""[(\[]\s*(?:\d{2,3}\s*kbps|official[^)\]]*|audio|hd|new|copy|\d{1,2}|חדש|מקור|חדשה|סינגל|עותק[^)\]]*)\s*[)\]]""", RegexOption.IGNORE_CASE)
    private val leadingNumber = Regex("""^\s*[(\[]?\d{1,3}[)\]]?\s*[-._)\s]+\s*""")
    private val site = Regex("""(?:www\.)?[\w-]+\.(?:com|co\.il|net|org|co|il|me)\b""", RegexOption.IGNORE_CASE)
    private val partSplit = Regex("""\s+[-–—]\s+|\s*\|\s*|\s+_\s+""")
    private val junkValues = setOf("unknown", "<unknown>", "unknown artist", "various artists", "va", "אמן לא ידוע", "לא ידוע", "artist", "track", "audio", "")

    private val analyzer = NameAnalyzer(db)
    private val bullets = Regex("""\s+[\u2219\u2022\u00B7\u2027]\s+""")
    private val acronymQuote = Regex("""([\u05D0-\u05EA])_([\u05D0-\u05EA])(?![\u05D0-\u05EA])""")
    private val innerGeresh = Regex("""([\u05D0-\u05EA])_([\u05D0-\u05EA])""")

    /**
     * קו תחתון בשמות קבצים משמש גם במקום גרש/גרשיים (רש_י, הי_ד, ס_איז), גם כמרכאות (_שם_), וגם כמפריד (" _ ").
     * כל מקרה מטופל לפי ההקשר, ולא לפי דוגמה.
     */
    private fun fixUnderscores(input: String): String {
        var s = input.replace(acronymQuote, "$1\"$2").replace(innerGeresh, "$1'$2")
        val sb = StringBuilder()
        var open = false
        for ((i, ch) in s.withIndex()) {
            if (ch != '_') { sb.append(ch); continue }
            val before = s.getOrNull(i - 1)
            val after = s.getOrNull(i + 1)
            val beforeSpace = before == null || before.isWhitespace()
            val afterSpace = after == null || after.isWhitespace()
            when {
                beforeSpace && afterSpace -> sb.append('-')              // " _ " = מפריד
                beforeSpace && !afterSpace -> { sb.append('"'); open = true } // פתיחת מרכאות
                !beforeSpace && afterSpace -> sb.append(if (open) "\"" else ",") // סגירה, או פסיק אם לא נפתחו
                else -> sb.append(' ')
            }
            if (!beforeSpace && afterSpace) open = false
        }
        return sb.toString()
    }

    fun cleanName(raw: String): String {
        var s = Text.normalizeSpaces(Text.fixMojibake(raw))
        s = fixUnderscores(s).replace(site, " ").replace(bullets, " - ")
        repeat(2) { s = s.replace(junkParen, " ") }
        s = s.replace(leadingNumber, "")
        s = NoiseRules.strip(s)
        s = s.replace(Regex("""\s+"""), " ").trim().trim('-', '–', '—', ' ')
        return s
    }

    private fun isJunk(v: String?) = v == null || Text.key(v) in junkValues || Text.key(v).matches(Regex("""(track|audio|רצועה)? ?\d*"""))

    fun parse(t: TrackInfo, override: List<String>? = null, contextSingers: List<String>? = null, acousticSingers: List<String>? = null): ParsedTrack {
        val reasons = ArrayList<String>()
        val evidence = ArrayList<Evidence>()

        // שם קובץ
        val base = cleanName(t.stem)
        val fn = analyzer.analyze(base)
        when {
            fn.singers.isEmpty() -> {}
            fn.source == NameSource.LATIN -> evidence += Evidence(fn.singers, Signal.LATIN, 0.65)
            fn.source == NameSource.UNKNOWN_LIST -> evidence += Evidence(fn.singers, Signal.FILENAME_NEW, 0.55)
            fn.loose -> evidence += Evidence(fn.singers, Signal.FILENAME_LOOSE, 0.55)
            fn.hasNew -> evidence += Evidence(fn.singers, Signal.FILENAME_NEW, 0.7)
            fn.fuzzy -> evidence += Evidence(fn.singers, Signal.FILENAME_FUZZY, 0.62)
            else -> evidence += Evidence(fn.singers, Signal.FILENAME, 0.85)
        }

        // תגיות
        val tagTitle = t.tagTitle?.let { cleanName(it) }?.takeUnless { isJunk(it) }
        var titleFromTag: String? = null
        if (tagTitle != null) {
            val tt = analyzer.analyze(tagTitle)
            titleFromTag = tt.title.ifBlank { tagTitle }
            if (tt.singers.isNotEmpty() && tt.source == NameSource.DB && !tt.loose && !tt.hasNew) evidence += Evidence(tt.singers, Signal.FILENAME, 0.7)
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
            else {
                val up2 = db.scan(Text.fixMojibake(t.ancestorFolderName))
                if (up2.hits.isNotEmpty() && up2.coverage >= 0.7) evidence += Evidence(up2.hits.map { it.singer }.distinct(), Signal.FOLDER, 0.35)
            }
        }
        if (contextSingers != null && contextSingers.isNotEmpty()) evidence += Evidence(contextSingers, Signal.CONTEXT, 0.65)
        if (acousticSingers != null && acousticSingers.isNotEmpty()) evidence += Evidence(acousticSingers, Signal.ACOUSTIC, 0.6)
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
        // סולנים לפני הרכבים (מקהלות, להקות), כדי שהתיקייה תיקרא על שם הזמר
        singers = singers.filterNot(::isEnsemble) + singers.filter(::isEnsemble)
        val newNames = singers.filter { db.lookup(it) == null || Text.key(it) in batchKeys }
        val hasNewName = newNames.isNotEmpty()
        if (hasNewName && !(override != null && override.isNotEmpty())) confidence = minOf(confidence, 0.7)
        return ParsedTrack(t, singers, title.trim(), album, confidence, AudioKinds.classify(t.durationSec), reasons, unknownNew || hasNewName, conflict, newNames)
    }

    /**
     * ניתוח כל הקבצים יחד: קבצים בלי זמר בתיקייה שרוב הקבצים בה שייכים לזמר אחד
     * מקבלים אותו זמר כהקשר (ודאות בינונית, לבדיקה).
     */
    fun parseAll(tracks: List<TrackInfo>, overrides: Map<String, List<String>> = emptyMap()): List<ParsedTrack> {
        var first = tracks.map { parse(it, overrides[it.path]) }
        // למידה בתוך האצווה: שם שאינו במאגר אבל מופיע כזמר ביותר מקובץ אחד הוא כנראה זמר אמיתי.
        // קבצים שלא זוהו ואשר מכילים אותו (כמו "מנדי רוט - שיר") מזוהים איתו, ברמת ודאות נמוכה (לבדיקה).
        val seen = HashMap<String, Pair<String, Int>>()
        for (p in first) for (n in p.newNames.distinctBy { Text.key(it) }) {
            if (n.trim().split(' ').size < 2 || SongParser.isEnsemble(n)) continue
            val k = Text.key(n)
            seen[k] = (seen[k]?.first ?: n) to ((seen[k]?.second ?: 0) + 1)
        }
        val repeated = seen.values.filter { it.second >= 2 }.map { it.first }
        if (repeated.isNotEmpty() && first.any { it.singers.isEmpty() }) {
            val overlay = db.copy().also { o -> repeated.forEach { o.addSinger(it) } }
            val learner = SongParser(overlay, repeated.toSet())
            first = first.map { p -> if (p.singers.isEmpty() && overrides[p.track.path] == null) learner.parse(p.track).takeIf { it.singers.isNotEmpty() } ?: p else p }
        }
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

    companion object {
        private val ensembleWords = setOf("מקהלת", "מקהלה", "להקת", "תזמורת", "ישיבת", "חבורת", "ילדי", "אנסמבל", "תזמורת")

        fun isEnsembleWord(w: String) = w.trim() in ensembleWords

        /** מקהלה, להקה, ישיבה או תזמורת: מופיעים בקרדיט, אבל לא קובעים תיקיית זמר ולא נחשבים דואט. */
        fun isEnsemble(name: String): Boolean {
            val k = name.trim().lowercase()
            val first = k.substringBefore(' ')
            return first in ensembleWords || k.endsWith(" choir") || k.endsWith(" band") || k.endsWith(" orchestra") || k.startsWith("the ") && k.endsWith("choir")
        }
    }
}
