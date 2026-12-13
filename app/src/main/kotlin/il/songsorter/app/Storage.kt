package il.songsorter.app

import android.content.Context
import android.os.Build
import android.os.Environment
import il.songsorter.core.AlbumMode
import il.songsorter.core.AlphaMode
import il.songsorter.core.CommunityApplied
import il.songsorter.core.CommunityPacks
import il.songsorter.core.ContributionPack
import il.songsorter.core.DuetPolicy
import il.songsorter.core.JournalOp
import il.songsorter.core.LearnedEntry
import il.songsorter.core.LearnedStore
import il.songsorter.core.Naming
import il.songsorter.core.OpType
import il.songsorter.core.PlanSettings
import il.songsorter.core.SingerDb
import il.songsorter.core.UnknownPolicy
import java.io.File

data class AppSettings(
    val sources: List<String> = emptyList(),
    val destRoot: String = "",
    val alpha: AlphaMode = AlphaMode.AUTO,
    val albums: AlbumMode = AlbumMode.KEEP_FOLDERS,
    val naming: Naming = Naming.TITLE,
    val duets: DuetPolicy = DuetPolicy.PRIMARY_PLUS_PLAYLIST,
    val separateByLength: Boolean = false,
    val unknown: UnknownPolicy = UnknownPolicy.LEAVE,
    val writeTags: Boolean = false,
    val excluded: List<String> = emptyList(),
    val theme: Int = 0,
    /** להציע בסוף סידור לשלוח את מה שנלמד לשרת הקהילה (תמיד באישור). */
    val askToShare: Boolean = true,
    val autoMode: Boolean = false,
    /** להשתמש ברשימת הזמרים שהורדה מהקהילה (תמיד "לבדיקה"). מתג כיבוי. */
    val useCommunity: Boolean = true,
    /** מ"מאומת" ומעלה: מאושר אוטומטית בלי בדיקה. מתחת: לבדיקה. */
    val autoThreshold: Double = 0.8,
) {
    fun toPlanSettings() = PlanSettings(
        destRoot = destRoot, alpha = alpha, albums = albums, naming = naming,
        duets = duets, separateByLength = separateByLength, unknown = unknown,
        autoThreshold = autoThreshold,
    )
}

class Prefs(ctx: Context) {
    private val sp = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)

    private inline fun <reified E : Enum<E>> enumOf(key: String, def: E): E =
        runCatching { enumValueOf<E>(sp.getString(key, def.name) ?: def.name) }.getOrDefault(def)

    fun load() = AppSettings(
        sources = sp.getString("sources", "")!!.split('\n').filter { it.isNotBlank() },
        destRoot = sp.getString("destRoot", "")!!,
        alpha = enumOf("alphaMode", AlphaMode.AUTO),
        albums = enumOf("albums", AlbumMode.KEEP_FOLDERS),
        naming = enumOf("naming", Naming.TITLE),
        duets = enumOf("duets", DuetPolicy.PRIMARY_PLUS_PLAYLIST),
        separateByLength = sp.getBoolean("separateByLengthV2", false),
        unknown = enumOf("unknown", UnknownPolicy.LEAVE),
        writeTags = sp.getBoolean("writeTags", false),
        excluded = sp.getString("excluded", "")!!.split('\n').filter { it.isNotBlank() },
        theme = sp.getInt("theme", 0),
        askToShare = sp.getBoolean("askToShare", true),
        autoMode = sp.getBoolean("autoMode", false),
        useCommunity = sp.getBoolean("useCommunity", true),
        autoThreshold = sp.getFloat("autoThreshold", 0.8f).toDouble(),
    )

    fun save(s: AppSettings) {
        sp.edit()
            .putString("sources", s.sources.joinToString("\n"))
            .putString("destRoot", s.destRoot)
            .putString("alphaMode", s.alpha.name)
            .putString("albums", s.albums.name)
            .putString("naming", s.naming.name)
            .putString("duets", s.duets.name)
            .putBoolean("separateByLengthV2", s.separateByLength)
            .putString("unknown", s.unknown.name)
            .putBoolean("writeTags", s.writeTags)
            .putString("excluded", s.excluded.joinToString("\n"))
            .putInt("theme", s.theme)
            .putBoolean("askToShare", s.askToShare)
            .putBoolean("autoMode", s.autoMode)
            .putBoolean("useCommunity", s.useCommunity)
            .putFloat("autoThreshold", s.autoThreshold.toFloat())
            .apply()
    }
}

object Roots {
    /** אחסון פנימי וכרטיסי SD מחוברים. */
    fun storageRoots(ctx: Context): List<String> {
        val out = LinkedHashSet<String>()
        out.add(Environment.getExternalStorageDirectory().path)
        ctx.getExternalFilesDirs(null).forEach { f ->
            val p = f?.path?.replace('\\', '/') ?: return@forEach
            val i = p.indexOf("/Android/data")
            if (i > 0) out.add(p.substring(0, i))
        }
        return out.toList()
    }

    fun hasAllFilesAccess(): Boolean = Build.VERSION.SDK_INT < Build.VERSION_CODES.R || Environment.isExternalStorageManager()
}

/** מאגר הזמרים: קובץ מצורף + מה שהמשתמש למד (נטען מחדש מ-learned.json בכל הפעלה) + רשימת הקהילה (לבדיקה בלבד). */
class Library(private val ctx: Context, useCommunity: Boolean) {
    private val learnedFile = File(ctx.filesDir, "learned.json")
    var learned: LearnedStore = if (learnedFile.isFile) LearnedStore.fromJson(learnedFile.readText()) else LearnedStore()
        private set
    val community = CommunityStore(ctx)
    /** כמה שמות מרשימת הקהילה נטענו בפועל (0 כשהמתג כבוי או שאין רשימה). */
    var communityApplied: CommunityApplied? = null
        private set
    var db: SingerDb = build(useCommunity)
        private set

    private fun build(useCommunity: Boolean): SingerDb {
        val d = SingerDb.fromCsv(ctx.assets.open("singers.csv").readBytes().toString(Charsets.UTF_8))
        // רשימה משלימה לא מאומתת: זמרים מזוהים אבל תמיד "לבדיקה" עד אישור
        d.addReviewCsv(ctx.assets.open("singers_review.csv").readBytes().toString(Charsets.UTF_8))
        d.addKnownSongsCsv(ctx.assets.open("known_songs.csv").readBytes().toString(Charsets.UTF_8))
        learned.entries.forEach { e ->
            when (e.kind) {
                LearnedEntry.Kind.NEW_SINGER -> d.addSinger(e.singer)
                LearnedEntry.Kind.ALIAS -> d.addAlias(e.text, e.singer)
                LearnedEntry.Kind.CORRECTION -> {}
            }
        }
        // אחרון: לא דורס שום דבר מאומת או נלמד
        communityApplied = if (useCommunity) community.current()?.let { CommunityPacks.apply(d, it) } else null
        return d
    }

    /** בונה את המאגר מחדש (אחרי עדכון, ביטול, או שינוי המתג). */
    fun rebuild(useCommunity: Boolean) { db = build(useCommunity) }

    fun update(store: LearnedStore) { learned = store; learnedFile.writeText(store.toJson()) }
}

data class CommunityInfo(val names: Int, val updatedAt: Long, val hasPrevious: Boolean)

/**
 * רשימת הקהילה על המכשיר: הגרסה הנוכחית והקודמת (לביטול). נשמרת אחרי בדיקה, ונבדקת שוב בכל טעינה,
 * כך שגם קובץ שהשתבש לא נטען.
 */
class CommunityStore(ctx: Context) {
    private val dir = File(ctx.filesDir, "community").apply { mkdirs() }
    private val cur = File(dir, "pack.json")
    private val prev = File(dir, "pack.prev.json")

    private fun read(f: File): ContributionPack? =
        if (f.isFile) CommunityPacks.parse(runCatching { f.readBytes() }.getOrDefault(ByteArray(0))).pack else null

    fun current(): ContributionPack? = read(cur)

    fun info(): CommunityInfo? = current()?.let { CommunityInfo(it.newSingers.size + it.aliases.size, cur.lastModified(), prev.isFile) }

    /** שומר חבילה נקייה כנוכחית; הנוכחית הקודמת נשמרת לביטול. כתיבה לקובץ זמני ואז החלפה. */
    fun save(pack: ContributionPack) {
        val tmp = File(dir, "pack.tmp")
        tmp.writeText(pack.toJson())
        if (cur.isFile) { prev.delete(); cur.renameTo(prev) }
        if (!tmp.renameTo(cur)) { tmp.copyTo(cur, overwrite = true); tmp.delete() }
    }

    /** חוזר לגרסה הקודמת (או ללא רשימה בכלל, אם זה היה העדכון הראשון). */
    fun undo() {
        cur.delete()
        if (prev.isFile) prev.renameTo(cur)
    }
}

data class JournalInfo(val id: String, val file: File, val createdAt: Long, val moves: Int, val copies: Int, val tags: Int, val rolledBack: Boolean)

/** יומן פעולות מצטבר, שורה לכל פעולה, נכתב תוך כדי ריצה (שורד קריסה). */
class JournalStore(ctx: Context) {
    private val dir = File(ctx.filesDir, "journals").apply { mkdirs() }
    val tagBackupDir: String = File(ctx.filesDir, "tagbackup").apply { mkdirs() }.path.replace('\\', '/')

    fun fileFor(id: String) = File(dir, "$id.jsonl")

    fun append(id: String, op: JournalOp) { fileFor(id).appendText(op.toJsonLine() + "\n") }

    fun ops(file: File): List<JournalOp> =
        file.readLines().filter { it.isNotBlank() }.mapNotNull { runCatching { JournalOp.fromJsonLine(it) }.getOrNull() }

    fun list(): List<JournalInfo> = (dir.listFiles() ?: emptyArray())
        .filter { it.name.endsWith(".jsonl") || it.name.endsWith(".rolledback") }
        .map { f ->
            val rolled = f.name.endsWith(".rolledback")
            val id = f.name.removeSuffix(".jsonl").removeSuffix(".rolledback")
            val ops = ops(f)
            JournalInfo(id, f, id.substringAfterLast('-').toLongOrNull() ?: f.lastModified(),
                ops.count { it.type == OpType.MOVE }, ops.count { it.type == OpType.COPY }, ops.count { it.type == OpType.TAG }, rolled)
        }
        .sortedByDescending { it.createdAt }

    fun markRolledBack(info: JournalInfo) { info.file.renameTo(File(dir, info.id + ".rolledback")) }
}

/** שמירת הסריקה האחרונה בקובץ אחד בתיקייה הפרטית של האפליקציה. כתיבה אטומית (קובץ זמני ושינוי שם). */
class SnapshotStore(ctx: Context) {
    private val file = File(ctx.filesDir, "last_scan.json")

    @Synchronized fun save(s: il.songsorter.core.ScanSnapshot) {
        val tmp = File(file.path + ".tmp")
        tmp.writeText(s.toJson())
        if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
    }

    @Synchronized fun load(): il.songsorter.core.ScanSnapshot? =
        if (file.isFile) il.songsorter.core.ScanSnapshot.fromJson(file.readText()) else null

    @Synchronized fun clear() { file.delete() }
}

/** זוגות שסומנו "אינם כפולים" (נשמרים בין סריקות). */
class NotDuplicateStore(ctx: Context) {
    private val file = File(ctx.filesDir, "not_duplicates.json")
    var keys: Set<String> = if (file.isFile) il.songsorter.core.NotDuplicates.fromJson(file.readText()) else emptySet()
        private set

    @Synchronized fun add(key: String) { keys = keys + key; file.writeText(il.songsorter.core.NotDuplicates.toJson(keys)) }
}

/** מטמון ניתוח השמע בקובץ פרטי, נטען בפעם הראשונה שצריך אותו. */
class AcousticStore(ctx: Context) {
    private val file = File(ctx.filesDir, "acoustic_cache.json")
    val cache: il.songsorter.core.AcousticCache by lazy {
        if (file.isFile) il.songsorter.core.AcousticCache.fromJson(file.readText()) else il.songsorter.core.AcousticCache()
    }

    /** קורא מהמטמון, ואם אין, מפענח פעם אחת ושומר גם חתימה וגם קצב. */
    fun entry(path: String): il.songsorter.core.AcousticEntry {
        val f = File(path)
        val key = il.songsorter.core.AcousticCache.key(path, f.length(), f.lastModified())
        cache.get(key)?.let { return it }
        val e = MoodAnalyzer.analyzeAll(path)
        cache.put(key, e)
        return e
    }

    @Synchronized fun save() {
        val tmp = File(file.path + ".tmp")
        tmp.writeText(cache.toJson())
        if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
    }
}
