package il.songsorter.core

enum class AlbumMode(val label: String) { NONE("בלי תיקיות אלבום"), TAGGED("לפי תגית אלבום"), KEEP_FOLDERS("לשמור אלבומים שלמים") }
enum class AlphaMode(val label: String) { AUTO("אוטומטי"), ALWAYS("תמיד"), NEVER("אף פעם") }
enum class Naming(val label: String) { KEEP("לשמור שם קובץ מקורי"), TITLE("שם השיר בלבד"), SINGER_TITLE("זמר - שיר") }
enum class DuetPolicy(val label: String) {
    FOLDER("תיקיית דואטים"), PRIMARY_PLUS_PLAYLIST("זמר ראשון + רשימת השמעה לשני"), COPY_ALL("עותק לכל זמר")
}
enum class UnknownPolicy(val label: String) { LEAVE("להשאיר במקום"), MOVE_TO_FOLDER("לתיקיית 'לא מסודר'") }
enum class Bucket(val label: String) { READY("מוכן"), REVIEW("לבדיקה"), UNKNOWN("לא ידוע"), DUPLICATE("כפילות"), SKIPPED("לא שיר") }

data class PlanSettings(
    val destRoot: String,
    /** תיקיות אות (א / זמר). אוטומטי: רק כשיש יותר מ-autoLetterThreshold זמרים, כדי לא ליצור תיקייה לכל זמר בספרייה קטנה. */
    val alpha: AlphaMode = AlphaMode.ALWAYS,
    val autoLetterThreshold: Int = 25,
    val albums: AlbumMode = AlbumMode.KEEP_FOLDERS,
    val naming: Naming = Naming.TITLE,
    val duets: DuetPolicy = DuetPolicy.PRIMARY_PLUS_PLAYLIST,
    val separateByLength: Boolean = true,
    val unknown: UnknownPolicy = UnknownPolicy.LEAVE,
    val autoThreshold: Double = 0.8,
    val reviewThreshold: Double = 0.5,
    val minAlbumTracks: Int = 4,
    /** לזמר עם הרבה שירים (ולפחות שניים עם תגית אלבום): תיקיית אלבום לכל שיר, ו"סינגלים" למי שבלי אלבום. רעיון שנלקח מ-figchevron/SongSorter. */
    val smartAlbumSplit: Boolean = true,
    val smartAlbumMinSongs: Int = 8,
    val singlesFolder: String = "סינגלים",
    val duetsFolder: String = "דואטים",
    val groupFolder: String = "אוספים ומשתתפים רבים",
    val duplicatesFolder: String = "כפילויות לבדיקה",
    val unsortedFolder: String = "לא מסודר",
    val ringtonesFolder: String = "רינגטונים והתראות",
    val shortFolder: String = "קטעים קצרים",
    val longFolder: String = "מחרוזות ושיעורים",
)

data class PlanItem(
    val id: Int,
    val parsed: ParsedTrack,
    val bucket: Bucket,
    val targetPath: String?,
    val extraCopies: List<String>,
    val approved: Boolean,
    val note: String? = null,
) {
    val source: String get() = parsed.track.path
    val inPlace: Boolean get() = targetPath == null || targetPath == source
}

data class PlaylistFile(val path: String, val lines: List<String>)

data class Plan(val items: List<PlanItem>, val playlists: List<PlaylistFile>, val settings: PlanSettings) {
    fun count(b: Bucket) = items.count { it.bucket == b }
    val toMove: List<PlanItem> get() = items.filter { it.approved && !it.inPlace }
}

object Planner {
    /**
     * בונה תכנית סידור. פונקציה טהורה: אותו קלט נותן אותה תכנית, כך שאפשר להפעיל אותה מחדש אחרי כל תיקון ידני.
     * approvals/rejections: נתיבי מקור שהמשתמש אישר או דחה ידנית.
     */
    fun plan(parsed: List<ParsedTrack>, s: PlanSettings, approvals: Set<String> = emptySet(), rejections: Set<String> = emptySet(), notDuplicates: Set<String> = emptySet()): Plan {
        val root = s.destRoot.trimEnd('/')
        val dupInfo = HashMap<String, DupGroup>()
        for (g in Deduper.find(parsed, notDuplicates)) for (d in g.dupes) dupInfo[d.track.path] = g

        val albumOf = albumGroups(parsed, s)
        // תדירות כל זמר באצווה: בשיר עם כמה זמרים, התיקייה היא של מי שמופיע הכי הרבה (עקבי בין כל השירים של אותה שלישייה)
        val freq = HashMap<String, Int>()
        parsed.forEach { p -> p.singers.filterNot(SongParser::isEnsemble).forEach { freq.merge(it, 1, Int::plus) } }
        val distinctSingers = parsed.filter { it.singers.isNotEmpty() && it.confidence >= s.reviewThreshold }.map { it.singers.first() }.toSet().size
        val ctx = Ctx(s.alpha == AlphaMode.ALWAYS || (s.alpha == AlphaMode.AUTO && distinctSingers > s.autoLetterThreshold), freq)
        val used = HashSet<String>()
        val playlists = LinkedHashMap<String, MutableList<String>>()
        val items = ArrayList<PlanItem>()

        fun unique(path: String, source: String): String {
            if (path == source) { used.add(path.lowercase()); return path }
            var candidate = path
            val dir = path.substringBeforeLast('/')
            val name = path.substringAfterLast('/')
            val stem = if ('.' in name) name.substringBeforeLast('.') else name
            val ext = if ('.' in name) "." + name.substringAfterLast('.') else ""
            var n = 2
            while (!used.add(candidate.lowercase())) { candidate = "$dir/$stem ($n)$ext"; n++ }
            return candidate
        }

        for ((idx, p) in parsed.withIndex()) {
            val t = p.track
            var bucket: Bucket
            var target: String? = null
            var extra = emptyList<String>()
            var note: String? = null
            var approved: Boolean
            var pendingLists: List<Pair<String, String>> = emptyList()

            val dup = dupInfo[t.path]
            if (p.kind == Kind.LECTURE || p.kind == Kind.RECORDING) {
                // שיעורים והקלטות אישיות אינם שירים: נשארים במקום ולא נספרים כלא ידועים
                bucket = Bucket.SKIPPED
                approved = false
                note = p.kind.label
            } else if (dup != null) {
                bucket = Bucket.DUPLICATE
                val singerDir = Text.sanitizeFileName(p.singers.firstOrNull() ?: "ללא זמר")
                target = unique("$root/${s.duplicatesFolder}/$singerDir/${t.fileName}", t.path)
                approved = dup.sure
                note = "כפילות של ${dup.keeper.track.fileName}"
            } else if (s.separateByLength && p.kind != Kind.SONG) {
                bucket = Bucket.READY
                val folder = when (p.kind) { Kind.RINGTONE -> s.ringtonesFolder; Kind.SHORT -> s.shortFolder; else -> s.longFolder }
                target = unique("$root/$folder/${t.fileName}", t.path)
                approved = true
                note = p.kind.label
            } else if (p.singers.isEmpty() || p.confidence < s.reviewThreshold) {
                bucket = Bucket.UNKNOWN
                approved = false
                if (s.unknown == UnknownPolicy.MOVE_TO_FOLDER) target = unique("$root/${s.unsortedFolder}/${t.fileName}", t.path)
            } else {
                bucket = if (p.confidence >= s.autoThreshold && !p.unrecognizedSinger && !p.conflict) Bucket.READY else Bucket.REVIEW
                approved = bucket == Bucket.READY
                val album = albumOf[t.path]
                val built = buildTargets(p, album, s, root, ctx)
                val finalTarget = unique(built.first, t.path)
                target = finalTarget
                extra = built.second.map { unique(it, "") }
                pendingLists = built.third.map { it to relative(it, finalTarget) }
            }
            if (t.path in approvals) approved = true
            if (t.path in rejections) approved = false
            if (approved) pendingLists.forEach { (listPath, rel) -> playlists.getOrPut(listPath) { ArrayList() }.add(rel) }
            items.add(PlanItem(idx, p, bucket, target, extra, approved, note))
        }
        val order = compareBy<PlanItem>({ it.bucket.ordinal }, { it.source })
        val sorted = items.sortedWith(order)
        return Plan(sorted, playlists.map { (path, lines) -> PlaylistFile(path, lines.distinct().sorted()) }, s)
    }

    private fun relative(fromFile: String, to: String): String {
        val fromParts = fromFile.substringBeforeLast('/').split('/')
        val toParts = to.split('/')
        var i = 0
        while (i < fromParts.size && i < toParts.size - 1 && fromParts[i] == toParts[i]) i++
        return "../".repeat(fromParts.size - i) + toParts.drop(i).joinToString("/")
    }

    private class Ctx(val letters: Boolean, val freq: Map<String, Int>)

    /** שם בלי ניקוד: ניקוד בשמות קבצים ותיקיות מפריע לחיפוש ולמיון בנגנים (הניקוד נשאר בתגית). */
    private fun clean(s: String) = Text.sanitizeFileName(Text.stripNiqqud(s))

    private fun singerDir(root: String, c: Ctx, singer: String): String {
        val name = clean(singer)
        return if (c.letters) "$root/${Text.letterBucket(singer)}/$name" else "$root/$name"
    }

    private fun fileName(p: ParsedTrack, s: PlanSettings, inAlbum: Boolean): String {
        val t = p.track
        val ext = if (t.extension.isEmpty()) "" else "." + t.extension
        val stem = when (s.naming) {
            Naming.KEEP -> return Text.sanitizeFileName(t.stem, 150) + ext
            Naming.TITLE -> clean(p.title)
            Naming.SINGER_TITLE -> clean(p.singers.joinToString(" ו") + " - " + p.title)
        }
        val num = if (inAlbum && t.tagTrack != null && t.tagTrack > 0) "%02d ".format(t.tagTrack) else ""
        return num + stem + ext
    }

    /** מחזיר (נתיב ראשי, עותקים נוספים, רשימת השמעה לזמר שני). */
    private fun buildTargets(p: ParsedTrack, album: String?, s: PlanSettings, root: String, c: Ctx): Triple<String, List<String>, List<String>> {
        val inAlbum = album != null && album != s.singlesFolder
        val name = fileName(p, s, inAlbum)
        val albumDir = album?.let { "/" + clean(it) } ?: ""
        // מקהלות והרכבים הם קרדיט בלבד: הם לא קובעים תיקייה ולא הופכים שיר לדואט
        val solo = p.singers.filterNot(SongParser::isEnsemble).ifEmpty { p.singers }
        val singers = solo.withIndex().sortedWith(compareByDescending<IndexedValue<String>> { c.freq[it.value] ?: 0 }.thenBy { it.index }).map { it.value }
        if (singers.size == 1) return Triple("${singerDir(root, c, singers[0])}$albumDir/$name", emptyList(), emptyList())

        if (singers.size > 3) return Triple("$root/${s.groupFolder}/$name", emptyList(), emptyList())
        return when (s.duets) {
            DuetPolicy.FOLDER -> {
                val pair = clean(singers.joinToString(" ו"))
                Triple("$root/${s.duetsFolder}/$pair/$name", emptyList(), emptyList())
            }
            DuetPolicy.COPY_ALL -> {
                val all = singers.map { "${singerDir(root, c, it)}$albumDir/$name" }
                Triple(all.first(), all.drop(1), emptyList())
            }
            DuetPolicy.PRIMARY_PLUS_PLAYLIST -> {
                val primary = "${singerDir(root, c, singers[0])}$albumDir/$name"
                // רשימת השמעה אצל כל אחד מהזמרים האחרים; המסלול היחסי נחשב אחרי שהשם הסופי נקבע
                Triple(primary, emptyList(), singers.drop(1).map { "${singerDir(root, c, it)}/${s.duetsFolder}.m3u8" })
            }
        }
    }

    /** תיקיית מקור היא "אלבום" אם לפחות N קבצים בה חולקים תגית אלבום זהה. */
    private fun albumGroups(parsed: List<ParsedTrack>, s: PlanSettings): Map<String, String> {
        if (s.albums == AlbumMode.NONE) return emptyMap()
        val out = HashMap<String, String>()
        if (s.smartAlbumSplit) {
            val bySinger = parsed.filter { it.singers.isNotEmpty() && it.confidence >= s.reviewThreshold && it.kind == Kind.SONG }
                .groupBy { it.singers.first() }
            for ((_, songs) in bySinger) {
                if (songs.size < s.smartAlbumMinSongs || songs.count { it.album != null } < 2) continue
                songs.forEach { out[it.track.path] = it.album ?: s.singlesFolder }
            }
        }
        val byAlbum = parsed.filter { it.album != null && it.singers.isNotEmpty() }.groupBy { it.track.folderPath to Text.key(it.album!!) }
        for ((_, members) in byAlbum) {
            val needed = if (s.albums == AlbumMode.KEEP_FOLDERS) s.minAlbumTracks else 1
            if (members.size < needed) continue
            // אלבום נחשב רק אם רוב הקבצים בו לאותו זמר
            val top = members.groupingBy { it.singers.firstOrNull() }.eachCount().maxByOrNull { it.value }!!
            if (top.value.toDouble() / members.size < 0.6) continue
            members.forEach { out.putIfAbsent(it.track.path, it.album!!) }
        }
        return out
    }
}
