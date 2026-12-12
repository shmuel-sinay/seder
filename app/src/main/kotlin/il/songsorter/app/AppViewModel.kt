package il.songsorter.app

import android.app.Application
import android.media.MediaScannerConnection
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import il.songsorter.core.Bpm
import il.songsorter.core.Bucket
import il.songsorter.core.ContributionPack
import il.songsorter.core.Exclusions
import il.songsorter.core.Executor
import il.songsorter.core.JvmFileOps
import il.songsorter.core.LearnedEntry
import il.songsorter.core.Mood
import il.songsorter.core.OpType
import il.songsorter.core.Packs
import il.songsorter.core.ParsedTrack
import il.songsorter.core.Plan
import il.songsorter.core.Planner
import il.songsorter.core.SongParser
import il.songsorter.core.Tagging
import il.songsorter.core.TrackInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

sealed interface Busy {
    data object None : Busy
    data class Scanning(val done: Int, val total: Int) : Busy
    data class Applying(val done: Int, val total: Int) : Busy
    data class Analyzing(val done: Int, val total: Int) : Busy
    data object Planning : Busy
}

class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val prefs = Prefs(app)
    private val journals = JournalStore(app)
    val library = Library(app)

    var settings by mutableStateOf(prefs.load())
        private set
    var busy by mutableStateOf<Busy>(Busy.None)
        private set
    var plan by mutableStateOf<Plan?>(null)
        private set
    var message by mutableStateOf<String?>(null)
    var history by mutableStateOf(journals.list())
        private set
    var learned by mutableStateOf(library.learned)
        private set
    var hasAccess by mutableStateOf(Roots.hasAllFilesAccess())
        private set
    val roots: List<String> = Roots.storageRoots(app)

    private var tracks: List<TrackInfo> = emptyList()
    private var parsed: List<ParsedTrack> = emptyList()
    private val overrides = HashMap<String, List<String>>()
    private val approvals = HashSet<String>()
    private val rejections = HashSet<String>()
    private var job: Job? = null

    init {
        if (settings.sources.isEmpty() && roots.isNotEmpty()) update { it.copy(sources = listOf(roots.first() + "/Music"), destRoot = roots.first() + "/Music") }
    }

    fun refreshAccess() { hasAccess = Roots.hasAllFilesAccess() }

    fun update(f: (AppSettings) -> AppSettings) {
        settings = f(settings)
        prefs.save(settings)
        if (parsed.isNotEmpty()) replan()
    }

    val scannedCount: Int get() = tracks.size

    // ---------- סריקה ----------

    fun scan() {
        if (busy != Busy.None) return
        job = viewModelScope.launch {
            busy = Busy.Scanning(0, 0)
            val ex = Exclusions(settings.excluded.toSet())
            val result = Scanner.scan(settings.sources, ex) { d, t -> busy = Busy.Scanning(d, t) }
            tracks = result
            overrides.clear(); approvals.clear(); rejections.clear()
            busy = Busy.Planning
            parsed = withContext(Dispatchers.Default) { SongParser(library.db).parseAll(tracks) }
            replan()
            message = if (result.isEmpty()) "לא נמצאו קבצי שמע בתיקיות שנבחרו" else "נסרקו ${result.size} קבצים"
        }
    }

    private fun replan() {
        viewModelScope.launch {
            val p = withContext(Dispatchers.Default) {
                Planner.plan(parsed, settings.toPlanSettings(), approvals, rejections)
            }
            plan = p
            busy = Busy.None
        }
    }

    // ---------- תיקונים ידניים ----------

    fun setApproved(path: String, approved: Boolean) {
        if (approved) { approvals.add(path); rejections.remove(path) } else { rejections.add(path); approvals.remove(path) }
        replan()
    }

    fun approveAll(bucket: Bucket, approve: Boolean) {
        plan?.items?.filter { it.bucket == bucket && !it.inPlace || it.bucket == bucket && it.targetPath != null }?.forEach {
            if (approve) { approvals.add(it.source); rejections.remove(it.source) } else { rejections.add(it.source); approvals.remove(it.source) }
        }
        replan()
    }

    /** המשתמש בחר זמר/ים לקובץ. הבחירה נשמרת, המאגר המקומי לומד אותה, והתכנית נבנית מחדש. */
    fun assignSingers(path: String, singers: List<String>) {
        val item = parsed.firstOrNull { it.track.path == path } ?: return
        val clean = singers.map { it.trim() }.filter { it.isNotEmpty() }
        if (clean.isEmpty()) return
        val canon = clean.map { library.db.lookup(it) ?: it }
        overrides[path] = canon
        approvals.add(path); rejections.remove(path)
        var store = library.learned
        val rawFromTag = if (item.unrecognizedSinger) item.singers.firstOrNull() else null
        clean.forEachIndexed { i, s ->
            store = store.learn(library.db, fileText = if (i == 0) SongParser(library.db).cleanName(item.track.stem) else null, rawName = if (i == 0) rawFromTag else null, singer = s)
        }
        library.update(store); learned = store
        parsed = parsed.map { if (it.track.path == path) SongParser(library.db).parse(it.track, canon) else it }
        replan()
    }

    // ---------- ביצוע ושחזור ----------

    fun apply() {
        val p = plan ?: return
        if (busy != Busy.None || p.toMove.isEmpty() && p.playlists.isEmpty()) return
        job = viewModelScope.launch {
            busy = Busy.Applying(0, p.toMove.size)
            val id = "run-" + System.currentTimeMillis()
            val result = withContext(Dispatchers.IO) {
                val ex = Executor(JvmFileOps())
                val r = ex.apply(
                    p, journalId = id,
                    onOp = { journals.append(id, it) },
                    onProgress = { d, t -> busy = Busy.Applying(d, t) },
                    tagger = if (settings.writeTags) Tagging::edit else null,
                    tagBackupDir = journals.tagBackupDir,
                )
                rescan(r.journal.ops.flatMap { listOfNotNull(it.path, it.to) })
                r
            }
            history = journals.list()
            message = buildString {
                append("הועברו ${result.moved} קבצים")
                if (result.copied > 0) append(", הועתקו ${result.copied}")
                if (result.failures.isNotEmpty()) append(". ${result.failures.size} פעולות נכשלו: ${result.failures.first()}")
                append(". אפשר לבטל בלשונית שחזור.")
            }
            plan = null; parsed = emptyList(); tracks = emptyList()
            busy = Busy.None
        }
    }

    fun rollback(info: JournalInfo) {
        if (busy != Busy.None) return
        job = viewModelScope.launch {
            busy = Busy.Applying(0, 0)
            val res = withContext(Dispatchers.IO) {
                val ops = journals.ops(info.file)
                val r = Executor(JvmFileOps()).rollback(il.songsorter.core.Journal(info.id, info.createdAt, ops))
                rescan(ops.flatMap { listOfNotNull(it.path, it.to) })
                r
            }
            if (res.skipped.isEmpty()) journals.markRolledBack(info)
            history = journals.list()
            message = "שוחזרו ${res.restored} פעולות" + if (res.skipped.isNotEmpty()) ". ${res.skipped.size} דולגו: ${res.skipped.first()}" else ""
            plan = null; parsed = emptyList(); tracks = emptyList()
            busy = Busy.None
        }
    }

    /** מרענן את מאגר המדיה של אנדרואיד כדי שנגנים יראו מיד את המיקומים החדשים ולא יחזיקו קבצים ישנים. */
    private fun rescan(paths: List<String>) {
        val files = paths.filter { it.contains('.') }.distinct().toTypedArray()
        if (files.isNotEmpty()) MediaScannerConnection.scanFile(getApplication(), files, null, null)
    }

    // ---------- ניתוח קצב ורשימות מצב רוח ----------

    fun analyzeMoods() {
        val src = parsed.filter { it.singers.isNotEmpty() }.map { it.track }
        if (src.isEmpty() || busy != Busy.None) { message = "קודם לסרוק קבצים"; return }
        job = viewModelScope.launch {
            busy = Busy.Analyzing(0, src.size)
            val dest = settings.destRoot.trimEnd('/') + "/רשימות השמעה"
            val lists = withContext(Dispatchers.Default) {
                val m = HashMap<Mood, MutableList<String>>()
                src.forEachIndexed { i, t ->
                    busy = Busy.Analyzing(i, src.size)
                    val f = MoodAnalyzer.analyze(t.path)
                    val mood = f?.let { Bpm.mood(it) }
                    if (mood != null) m.getOrPut(mood) { ArrayList() }.add(t.path)
                }
                m
            }
            withContext(Dispatchers.IO) {
                File(dest).mkdirs()
                lists.forEach { (mood, paths) ->
                    val text = "#EXTM3U\n" + paths.joinToString("\n") + "\n"
                    File(dest, "${mood.label}.m3u8").writeText(text)
                }
            }
            busy = Busy.None
            message = "נוצרו ${lists.size} רשימות השמעה ב: $dest"
        }
    }

    // ---------- קהילה ----------

    fun pendingEntries(): List<LearnedEntry> = learned.entries.filter { !it.shared }

    fun buildPack(selected: Set<LearnedEntry>): ContributionPack = learned.buildPack(BuildConfig.VERSION_NAME, selected)

    fun exportPack(pack: ContributionPack): String? = runCatching {
        val dir = File(android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS).path).apply { mkdirs() }
        val f = File(dir, "songsorter-contribution-${System.currentTimeMillis()}.json")
        f.writeText(pack.toJson())
        library.update(learned.markShared(pack)); learned = library.learned
        f.path
    }.getOrNull()

    fun importPack(file: File): String = runCatching {
        val pack = ContributionPack.fromJson(file.readText())
        val n = Packs.apply(library.db, pack)
        "יובאו $n רשומות למאגר הזמרים"
    }.getOrElse { "הקובץ לא תקין: ${it.message}" }

    fun upload(pack: ContributionPack) {
        if (pack.isEmpty || busy != Busy.None) return
        viewModelScope.launch {
            val r = withContext(Dispatchers.IO) { Uploader.send(getApplication(), settings.endpoint, pack.toJson(), settings.wifiOnly) }
            if (r.ok) { library.update(learned.markShared(pack)); learned = library.learned }
            message = r.message
        }
    }
}
