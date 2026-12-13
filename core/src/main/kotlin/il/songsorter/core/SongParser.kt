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
    /** מזהה סרטון יוטיוב בסוף שם הקובץ ("[dQw4w9WgXcQ]"): אותו מזהה = אותה הקלטה, גם אם השם שונה. */
    val youtubeId: String? get() = Regex("""\[([A-Za-z0-9_-]{11})\]""").findAll(stem).lastOrNull()?.groupValues?.get(1)
    val ancestorFolderName: String get() = folderPath.substringBeforeLast('/', "").substringBeforeLast('/', "").substringAfterLast('/')
}

enum class Kind(val label: String) {
    SONG("שיר"), RINGTONE("רינגטון או התראה"), SHORT("קטע קצר"), LONG("מחרוזת או הקלטה ארוכה"),
    LECTURE("שיעור או הרצאה"), RECORDING("הקלטה אישית")
}

enum class Signal(val label: String) {
    TAG_ARTIST("תגית זמר"), TAG_ALBUM_ARTIST("תגית זמר אלבום"), FILENAME("שם הקובץ"),
    FILENAME_FUZZY("שם הקובץ (כתיב דומה)"), FILENAME_LOOSE("שם הקובץ (בתוך טקסט)"), FILENAME_NEW("שם הקובץ (חלק בשמות שאינם במאגר)"), LATIN("שם לועזי"),
    FOLDER("שם התיקייה"), ACOUSTIC("התאמה אקוסטית לשיר מזוהה"), CONTEXT("שאר הקבצים בתיקייה"), USER("בחירה שלך"), TAG_UNKNOWN("תגית זמר לא מוכר"), CHANNEL("שם הערוץ (התיקייה)"), KNOWN_SONG("כותרת שיר מוכרת"),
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
    /** שמות באותיות לועזיות שנמצאו בקובץ (ללא התאמה במאגר): משמשים לאיחוד עם אותו שם בעברית שמופיע באצווה. */
    val latinNames: List<String> = emptyList(),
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
        // שם בלי רווחים בכלל עם כמה קווים תחתונים ("שמעון_לוי,_די_ג'יי_שיר"): הקו התחתון הוא רווח
        if (!input.contains(' ') && input.count { it == '_' } >= 2) return input.replace('_', ' ')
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

    private class Channel(val core: String, val hebrew: String, val latin: String, val isLabel: Boolean, val isGeneric: Boolean, val official: Boolean, val rest: String, val joinsRest: Boolean = false)

    /**
     * קבצי יוטיוב נקראים "שם הערוץ - שם השיר", והערוץ הוא גם שם התיקייה. אם השם מתחיל בשם התיקייה, מפרידים אותו.
     * הערוץ הוא אחרי זה רמז לזמר, לא הזמר: הוא יכול להיות חברת הפקה, שם כללי ("מוזיקה ישראלית"), או משתמש שהעלה.
     */
    private fun channelOf(t: TrackInfo, base: String): Channel? {
        val folder = cleanName(t.folderName)
        val words = ChannelWords.words(folder)
        if (words.isEmpty()) return null
        val pat = Regex("^\\s*" + words.joinToString("[^\\p{L}\\p{N}]+") { Regex.escape(it) } + "(?![\\p{L}\\p{N}])", RegexOption.IGNORE_CASE)
        val m = pat.find(base) ?: return null
        var rest = base.substring(m.range.last + 1).trim().trimStart('-', '\u2013', '\u2014', '|', ':', '.', ' ').trim()
        // שארית קטועה של שם הערוץ בסוף השם (נחתך באורך מקסימלי של שם קובץ): "... -- צבעים הפ"
        val parts = rest.split(Regex("""\s+[-\u2013\u2014]\s+""")).toMutableList()
        val fk = Text.key(folder)
        if (parts.size > 1) {
            val tail = ChannelWords.words(parts.last())
            val fw = words
            val truncated = tail.isNotEmpty() && tail.size <= fw.size &&
                tail.dropLast(1).withIndex().all { (i, w) -> Text.key(w) == Text.key(fw[i]) } &&
                Text.key(fw[tail.lastIndex]).startsWith(Text.key(tail.last())) && Text.key(tail.last()) != Text.key(fw[tail.lastIndex]) &&
                Text.key(parts.last()).length >= 3
            if (truncated) { parts.removeAt(parts.lastIndex); rest = parts.joinToString(" - ") }
        }
        // הערוץ מצטרף לזמרים שבשם ("ישי ריבו ומוטי שטיינמץ - ..."): אחרי שם הערוץ בא מחבר ולא מפריד
        val after = base.substring(m.range.last + 1)
        val join = Regex("""^\s*(?:ו(?=\S)|[&+,]\s*|\s(?:ft|feat)\.?\s)""", RegexOption.IGNORE_CASE).find(after)
        val joins = join != null
        if (joins) rest = after.substring(join!!.range.last + 1).trim()
        val officialRx = Regex("(?i)\\b(?:הערוץ הרשמי|הערוץ|הרשמי|official channel|official|vevo|topic)\\b")
        val official = officialRx.containsMatchIn(folder)
        val core = folder.replace(Regex("(?<=[a-z])(?=[A-Z])"), " ").replace(officialRx, " ").replace(Regex("""\s+"""), " ").trim().trim('-', '\u2013', ' ')
        val toks = ChannelWords.words(core)
        val heb = toks.filter { Text.hebrewCount(it) > 0 }.joinToString(" ")
        val lat = toks.filter { Text.hebrewCount(it) == 0 && it.any(Char::isLetter) }.joinToString(" ")
        return Channel(core, heb, lat, toks.any { it.lowercase() in ChannelWords.label }, toks.any { it.lowercase() in ChannelWords.generic }, official, rest, joins)
    }

    /** שם הערוץ כזמר: מוכר במאגר (ודאות גבוהה), או שם חדש שנראה כשם אדם. לא חברת הפקה ולא שם כללי. */
    private fun channelSinger(ch: Channel): Pair<String, Boolean>? {
        if (ch.isLabel || ch.isGeneric) return null
        if (ch.hebrew.isNotBlank()) {
            val sc = db.scan(ch.hebrew)
            if (sc.hits.isNotEmpty() && sc.coverage >= 0.99) return sc.hits.first().singer to true
        }
        if (ch.latin.isNotBlank()) db.scanLatin(ch.latin).firstOrNull()?.let { return it.singer to true }
        val name = ch.hebrew.ifBlank { ch.latin.ifBlank { ch.core } }
        val toks = name.split(' ').filter { it.isNotEmpty() }
        if (toks.size !in 1..3 || name.any(Char::isDigit) || NoiseRules.isNoisePhrase(name)) return null
        return name to false
    }

    /** אם החלק הראשון אחרי הערוץ הוא שוב שם הערוץ ("עקיבא - Akiva - עקיבא - יש בך הכל"), מחזיר את הכותרת בלי השם. */
    private fun leadingRepeat(rest: String, ch: Channel): String? {
        val keys = listOf(ch.hebrew, ch.core, ch.latin).filter { it.isNotBlank() }.map(Text::key).toSet()
        val parts = rest.split(Regex("""\s+[-\u2013\u2014|]\s+""")).map { it.trim() }.filter { it.isNotEmpty() }
        if (parts.size >= 2 && Text.key(parts[0]) in keys) return parts.drop(1).joinToString(" - ")
        val heb = ch.hebrew
        if (heb.isNotBlank() && parts.size == 1 && Text.key(rest).startsWith(Text.key(heb) + " ")) {
            val w = ChannelWords.words(heb).size
            val toks = rest.trim().split(Regex("""\s+"""))
            if (toks.size > w) return toks.drop(w).joinToString(" ")
        }
        return null
    }

    fun cleanName(raw: String): String {
        var s = Text.normalizeSpaces(Text.normalizeSymbols(Text.fixMojibake(raw)))
        s = fixUnderscores(s).replace(site, " ").replace(bullets, " - ")
        s = s.replace(Regex("""\s*\[[A-Za-z0-9_-]{11}\]"""), " ")          // מזהה יוטיוב
        s = s.replace(Regex("""\s*\((?:[2-9]|1\d)\)\s*$"""), " ")            // " (2)" אחרי העתקה
        s = s.replace(Regex("""(?<=[\p{L}\p{N}])-\s+(?=[\p{L}\p{N}])|(?<=\s)-(?=[\p{L}\p{N}])"""), " - ")   // מקף צמוד לצד אחד: "פוליקר- שיר"
        s = s.replace(Regex("""\s*-{2,}\s*"""), " - ").replace(Regex("""(?:\s-)+\s"""), " - ")  // "--" ו"- -"
        repeat(2) { s = s.replace(junkParen, " ") }
        s = s.replace(leadingNumber, "")
        s = NoiseRules.strip(s)
        s = s.replace(Regex("""\s+"""), " ").trim().trim('-', '–', '—', ' ')
        return s
    }

    private val dedication = Regex("""\s*[(\[]\s*(?:לזכר|לעילוי|לרפואת|לע["״']נ|לע״נ)[^)\]]*[)\]]""")

    private fun isJunk(v: String?) = v == null || Text.key(v) in junkValues || Text.key(v).matches(Regex("""(track|audio|רצועה)? ?\d*"""))

    fun parse(t: TrackInfo, override: List<String>? = null, contextSingers: List<String>? = null, acousticSingers: List<String>? = null): ParsedTrack {
        val reasons = ArrayList<String>()
        val evidence = ArrayList<Evidence>()

        // שם קובץ
        val base0 = cleanName(t.stem)
        val ch = channelOf(t, base0)
        val baseWithDedication = ch?.rest?.takeIf { it.isNotBlank() } ?: base0
        // הקדשה בסוגריים ("לזכר הרב פלוני") אינה זמר: מוסרת מהניתוח וחוזרת לכותרת
        val dedications = dedication.findAll(baseWithDedication).map { it.value.trim() }.toList()
        val base = if (dedications.isEmpty()) baseWithDedication else baseWithDedication.replace(dedication, " ").replace(Regex("""\s+"""), " ").trim().ifBlank { baseWithDedication }
        val fn = analyzer.analyze(base)
        var channelTitle: String? = null
        when {
            fn.singers.isEmpty() -> {}
            fn.source == NameSource.LATIN -> evidence += Evidence(fn.singers, Signal.LATIN, 0.65)
            fn.source == NameSource.UNKNOWN_LIST -> evidence += Evidence(fn.singers, Signal.FILENAME_NEW, 0.55)
            fn.loose -> evidence += Evidence(fn.singers, Signal.FILENAME_LOOSE, 0.55)
            fn.hasNew -> evidence += Evidence(fn.singers, Signal.FILENAME_NEW, 0.7)
            fn.fuzzy -> evidence += Evidence(fn.singers, Signal.FILENAME_FUZZY, 0.62)
            else -> evidence += Evidence(fn.singers, Signal.FILENAME, 0.85)
        }

        // ערוץ שהוא זמר מוכר ומצטרף לזמרים שבשם ("ישי ריבו ומוטי שטיינמץ"): הוא הזמר הראשון
        if (ch != null && ch.joinsRest && fn.singers.isNotEmpty()) {
            val cs = channelSinger(ch)
            if (cs != null && cs.second && cs.first !in fn.singers) evidence += Evidence(listOf(cs.first) + fn.singers, Signal.FILENAME, 0.85)
        }
        // ערוץ: רק כשבשאר השם אין זמר
        if (fn.singers.isEmpty() && ch != null) {
            val cs = channelSinger(ch)
            if (cs != null) {
                val repeat = leadingRepeat(base, ch)
                val score = when {
                    cs.second && repeat != null -> 0.85
                    cs.second -> 0.75
                    ch.official || repeat != null -> 0.6
                    else -> 0.5
                }
                evidence += Evidence(listOf(cs.first), Signal.CHANNEL, score)
                channelTitle = (repeat ?: fn.title).ifBlank { base }
            }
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
            if (ch != null && (channelSinger(ch)?.second != true) && Text.key(v!!) in setOf(Text.key(ch.core), Text.key(cleanName(t.folderName)))) return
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

        // תיקייה בצורה "זמר - אלבום - שנה": הזמר המוכר מהתיקייה, והשאר הוא שם האלבום
        var folderAlbum: String? = null
        val fr = analyzer.analyze(cleanName(t.folderName))
        if (fr.singers.isNotEmpty() && fr.source == NameSource.DB && !fr.hasNew && !fr.loose && fr.title.isNotBlank() && fr.title != cleanName(t.folderName)) {
            evidence += Evidence(fr.singers, Signal.FOLDER, 0.7)
            folderAlbum = fr.title
        }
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
        // כותרת שיר מוכרת: רק כשאין שום ראיה אחרת, ותמיד ודאות נמוכה ("לבדיקה")
        if (evidence.isEmpty()) {
            val known = db.knownSongSinger(channelTitle ?: fn.title.ifBlank { base })
            if (known != null) evidence += Evidence(listOf(known), Signal.KNOWN_SONG, 0.6)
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
            val orderSource = if (primary.signal == Signal.USER) primary else agreeing.maxWithOrNull(compareBy<Evidence>({ it.singers.size }, { it.score }))!!
            singers = orderSource.singers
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
        var title = titleFromTag ?: channelTitle ?: fn.title
        title = title.ifBlank { fn.title }.ifBlank { base }.ifBlank { t.stem }
        if (dedications.isNotEmpty() && dedications.none { title.contains(it) }) title = (title + " " + dedications.joinToString(" ")).trim()
        if (title.isBlank()) title = t.stem
        title = stripSingerFromTitle(title, singers)

        val latinNames = if (singers.isEmpty()) Regex("""[A-Za-z][A-Za-z'.\-]*(?:\s+[A-Za-z][A-Za-z'.\-]*)+""").findAll(fn.aux.ifBlank { base0 } + " " + (ch?.latin ?: "")).map { it.value.trim() }.distinct().toList() else emptyList()
        val album = t.tagAlbum?.let { Text.fixMojibake(it).trim() }?.takeUnless { isJunk(it) } ?: folderAlbum
        // סולנים לפני הרכבים (מקהלות, להקות), כדי שהתיקייה תיקרא על שם הזמר
        singers = singers.filterNot(::isEnsemble) + singers.filter(::isEnsemble)
        // שם מהרשימה המשלימה (לא מאומתת) נחשב רק כשאין בקובץ זמר מאומת: אחרת הוא בדרך כלל חלק מהכותרת
        if (override.isNullOrEmpty() && singers.any { s -> db.lookup(s)?.let { !db.isReviewOnly(it) } == true }) {
            singers = singers.filterNot { s -> db.lookup(s)?.let(db::isReviewOnly) == true }
        }
        val newNames = singers.filter { db.lookup(it) == null || Text.key(it) in batchKeys || db.lookup(it)?.let(db::isReviewOnly) == true }
        val hasNewName = newNames.isNotEmpty()
        if (hasNewName && !(override != null && override.isNotEmpty())) confidence = minOf(confidence, 0.7)
        val kind = when {
            NonMusic.isRecording(t.stem) -> Kind.RECORDING
            override.isNullOrEmpty() && NonMusic.lectureScore(t.path, t.stem, t.durationSec, t.tagArtist).let { sc ->
                sc >= 5 || (sc >= 3 && singers.none { db.lookup(it) != null })
            } -> Kind.LECTURE
            else -> AudioKinds.classify(t.durationSec)
        }
        return ParsedTrack(t, singers, title.trim(), album, confidence, kind, reasons, unknownNew || hasNewName, conflict, newNames, latinNames)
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
        // אותו זמר בשתי שפות ("Ehud Banai" ו"אהוד בנאי"): מאחדים לפי שלד עיצורים, מול הזמרים שזוהו בביטחון באצווה בלבד
        val confident = first.filter { it.confidence >= 0.7 }.flatMap { it.singers }.distinct().filter { Text.hebrewCount(it) > 0 && !SongParser.isEnsemble(it) }
        if (confident.isNotEmpty() && first.any { it.singers.isEmpty() && it.latinNames.isNotEmpty() }) {
            val byKey = confident.groupBy { db.skeletonKey(it) }.filterValues { it.size == 1 }.mapValues { it.value.first() }
            first = first.map { p ->
                if (p.singers.isNotEmpty() || p.latinNames.isEmpty() || overrides[p.track.path] != null) p
                else {
                    val hit = p.latinNames.firstNotNullOfOrNull { n -> if (n.count(Char::isLetter) >= 6) byKey[db.skeletonKey(n)] else null }
                    if (hit != null) parse(p.track, null, listOf(hit)) else p
                }
            }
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
        /**
         * שם הזמר שנשאר בתוך הכותרת ("נס דוד בן ארזה", "אדיר במלוכה - יוסף קרדונר (בבית...)") מוסר מהקצה
         * או כהערת ערוץ, רק כשנשארת כותרת אחרת, ורק לשמות של שתי מילים לפחות.
         */
        internal fun stripSingerFromTitle(title: String, singers: List<String>): String {
            var t = title
            for (s in singers) {
                if (s.trim().split(' ').size < 2 || isEnsemble(s)) continue
                val q = Regex.escape(s.trim())
                for (re in listOf(
                    Regex("""^\s*$q\s*[-–—:]\s*"""),
                    Regex("""\s*[-–—]\s*$q\s*$"""),
                    Regex("""\s+$q\s*$"""),
                    Regex("""\s*[-–—]\s*$q(?=\s*[(\[])"""),
                )) {
                    val r = re.replaceFirst(t, "").trim()
                    if (r.length >= 2 && r != t) { t = r; break }
                }
            }
            return t
        }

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
