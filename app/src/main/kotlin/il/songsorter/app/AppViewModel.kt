package il.songsorter.app

import android.app.Application
import android.media.MediaPlayer
import android.media.MediaScannerConnection
import android.os.StatFs
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import il.songsorter.core.Acoustic
import il.songsorter.core.AudioFeatures
import il.songsorter.core.ApplyResult
import il.songsorter.core.Bpm
import il.songsorter.core.Bucket
import il.songsorter.core.ContributionPack
import il.songsorter.core.Exclusions
import il.songsorter.core.Executor
import il.songsorter.core.Journal
import il.songsorter.core.JvmFileOps
import il.songsorter.core.LearnedEntry
import il.songsorter.core.Mood
import il.songsorter.core.Packs
import il.songsorter.core.ParsedTrack
import il.songsorter.core.Plan
import il.songsorter.core.Planner
import il.songsorter.core.Report
import il.songsorter.core.ScanSnapshot
import il.songsorter.core.SongParser
import il.songsorter.core.Tagging
import il.songsorter.core.TrackInfo
import il.songsorter.core.Consolidator
import il.songsorter.core.Deduper
import il.songsorter.core.NotDuplicates
import il.songsorter.core.WriteProbe
import il.songsorter.core.spaceNeededByVolume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.DateFormat
import java.util.Date

sealed interface Busy {
    data object None : Busy
    data class Scanning(val done: Int, val total: Int) : Busy
    data class Applying(val done: Int, val total: Int) : Busy
    data class Analyzing(val label: String, val done: Int, val total: Int) : Busy
    data object Planning : Busy
}

class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val prefs = Prefs(app)
    private val journals = JournalStore(app)
    private val snapshots = SnapshotStore(app)
    private val notDuplicates = NotDuplicateStore(app)
    private val acoustic = AcousticStore(app)
    val library = Library(app, prefs.load().useCommunity)

    var settings by mutableStateOf(prefs.load())
        private set
    var busy by mutableStateOf<Busy>(Busy.None)
        private set
    var plan by mutableStateOf<Plan?>(null)
        private set
    var lastResult by mutableStateOf<ApplyResult?>(null)
        private set
    /** כמה קבצים נשארו במקום אחרי הסידור (לבדיקה או לא מזוהים). */
    var leftBehind by mutableStateOf(0)
        private set
    var message by mutableStateOf<String?>(null)
    var history by mutableStateOf(journals.list())
        private set
    var learned by mutableStateOf(library.learned)
        private set
    var communityInfo by mutableStateOf(library.community.info())
        private set
    var communityBusy by mutableStateOf(false)
        private set
    var hasAccess by mutableStateOf(Roots.hasAllFilesAccess())
        private set
    var playing by mutableStateOf<String?>(null)
        private set
    val roots: List<String> = Roots.storageRoots(app)

    private var tracks: List<TrackInfo> = emptyList()
    private var parsed: List<ParsedTrack> = emptyList()
    private val overrides = HashMap<String, List<String>>()
    private val approvals = HashSet<String>()
    private val rejections = HashSet<String>()
    private val titleOverrides = HashMap<String, String>()
    private var job: Job? = null
    private var player: MediaPlayer? = null
    /** בקשת עצירה באמצע סידור: הקובץ הנוכחי מסתיים, והשאר לא מתחיל. */
    @Volatile private var stopRequested = false
    var stopping by mutableStateOf(false)
        private set
    /** האם לפעולה הנוכחית יש כפתור "עצור" (שחזור וניקוי קצרים ורצים עד הסוף). */
    var stoppable by mutableStateOf(false)
        private set

    /** כפתור "עצור". בסידור: עצירה בטוחה בין קבצים (מה שבוצע נשאר ביומן וניתן לביטול). בסריקה וניתוח: ביטול. */
    fun requestStop() {
        if (!stoppable) return
        when (busy) {
            is Busy.Applying -> { stopRequested = true; stopping = true }
            is Busy.Scanning, is Busy.Analyzing -> job?.cancel()
            else -> {}
        }
    }

    /** מריץ עבודה ארוכה עם שירות רקע, ומחזיר את המסך למצב רגיל גם אם בוטלה. */
    private var workSeq = 0

    private fun work(text: String, block: suspend () -> Unit): Job {
        // אם עבודה חדשה התחילה מתוך הקודמת (סידור אוטומטי אחרי סריקה), רק האחרונה מנקה בסוף
        val token = ++workSeq
        return viewModelScope.launch {
            WorkService.start(getApplication(), text)
            stoppable = true
            try { block() } catch (e: CancellationException) { message = "הפעולה הופסקה" } finally {
                if (token == workSeq) {
                    WorkService.stop(getApplication())
                    stopRequested = false; stopping = false; stoppable = false
                    busy = Busy.None
                }
            }
        }
    }

    init {
        if (settings.sources.isEmpty() && roots.isNotEmpty()) update { it.copy(sources = listOf(roots.first() + "/Music"), destRoot = roots.first() + "/Music") }
        restoreLastScan()
    }

    /** חזרה לתוצאות הסריקה האחרונה (עד שעה, ורק לאותן תיקיות קלט), עם האישורים והתיקונים שנעשו. */
    private fun restoreLastScan() {
        val snap = snapshots.load() ?: return
        if (!snap.isFresh(System.currentTimeMillis()) || !snap.matches(settings.sources)) { snapshots.clear(); return }
        job = viewModelScope.launch {
            busy = Busy.Planning
            val alive = withContext(Dispatchers.IO) { snap.tracks.filter { File(it.path).exists() } }
            if (alive.isEmpty()) { snapshots.clear(); busy = Busy.None; return@launch }
            tracks = alive
            overrides.putAll(snap.overrides); approvals.addAll(snap.approvals); rejections.addAll(snap.rejections); titleOverrides.putAll(snap.titles)
            parsed = withContext(Dispatchers.Default) { SongParser(library.db).parseAll(alive, overrides).map(::withTitle) }
            buildPlan()
            busy = Busy.None
            message = "חזרת לתוצאות הסריקה האחרונה"
        }
    }

    fun refreshAccess() { hasAccess = Roots.hasAllFilesAccess() }

    fun update(f: (AppSettings) -> AppSettings) {
        settings = f(settings)
        prefs.save(settings)
        if (parsed.isNotEmpty()) viewModelScope.launch { buildPlan() }
    }

    fun freeBytes(root: String): Long = runCatching { StatFs(root).availableBytes }.getOrDefault(-1L)

    /** אזהרה אם בכרטיס/זיכרון היעד אין מספיק מקום להעתקות והעברות בין אחסונים. */
    fun spaceWarning(): String? {
        val p = plan ?: return null
        for ((vol, need) in p.spaceNeededByVolume()) {
            val free = freeBytes(vol)
            if (free in 0 until (need * 1.05).toLong()) return "אין מספיק מקום פנוי ב-$vol: נדרשים ${mb(need)} ויש ${mb(free)}"
        }
        return null
    }

    private fun mb(b: Long) = "%.0f MB".format(b / 1_048_576.0)

    // ---------- סריקה ----------

    fun scan() {
        if (busy != Busy.None) return
        stopPlayback()
        job = work("סורק קבצים") {
            lastResult = null
            busy = Busy.Scanning(0, 0)
            val ex = Exclusions(settings.excluded.toSet())
            tracks = Scanner.scan(settings.sources, ex) { d, t -> busy = Busy.Scanning(d, t) }
            overrides.clear(); approvals.clear(); rejections.clear(); titleOverrides.clear()
            busy = Busy.Planning
            parsed = withContext(Dispatchers.Default) { SongParser(library.db).parseAll(tracks) }
            buildPlan()
            busy = Busy.None
            if (tracks.isEmpty()) message = "לא נמצאו קבצי שמע בתיקיות שנבחרו"
            else if (settings.autoMode) viewModelScope.launch { apply() }
        }
    }

    private suspend fun buildPlan() {
        plan = withContext(Dispatchers.Default) { Planner.plan(parsed, settings.toPlanSettings(), approvals, rejections, notDuplicates.keys) }
        if (parsed.isNotEmpty()) {
            val snap = ScanSnapshot(System.currentTimeMillis(), settings.sources, tracks, HashMap(overrides), approvals.toSet(), rejections.toSet(), HashMap(titleOverrides))
            withContext(Dispatchers.IO) { runCatching { snapshots.save(snap) } }
        }
    }

    // ---------- תיקונים ידניים ----------

    fun setApproved(path: String, approved: Boolean) = setApprovedBulk(listOf(path), approved)

    fun setApprovedBulk(paths: Collection<String>, approved: Boolean) {
        paths.forEach { if (approved) { approvals.add(it); rejections.remove(it) } else { rejections.add(it); approvals.remove(it) } }
        if (approved) learnNewNames(paths.toSet())
        viewModelScope.launch { buildPlan() }
    }

    /** אישור קובץ שמכיל שם זמר שלא במאגר מוסיף את השם למאגר שלך, כדי שהקבצים הבאים של אותו זמר יזוהו מיד. */
    private fun learnNewNames(paths: Set<String>) {
        var store = library.learned
        var changed = false
        for (p in parsed) {
            if (p.track.path !in paths) continue
            for (name in p.newNames) if (library.db.lookup(name) == null) { store = store.learn(library.db, null, null, name); changed = true }
        }
        if (changed) { library.update(store); learned = store }
    }

    fun assignSingers(path: String, singers: List<String>) = assignSingersBulk(listOf(path), singers)

    /** המשתמש בחר זמר/ים לקבצים. הבחירה נשמרת, המאגר המקומי לומד אותה, והתכנית נבנית מחדש. */
    fun assignSingersBulk(paths: Collection<String>, singers: List<String>) {
        val clean = singers.map { it.trim() }.filter { it.isNotEmpty() }
        if (clean.isEmpty()) return
        val canon = clean.map { library.db.lookup(it) ?: it }
        val parser = SongParser(library.db)
        var store = library.learned
        val set = paths.toSet()
        for (path in set) {
            val item = parsed.firstOrNull { it.track.path == path } ?: continue
            overrides[path] = canon
            approvals.add(path); rejections.remove(path)
            val rawFromTag = if (item.unrecognizedSinger) item.singers.firstOrNull() else null
            clean.forEachIndexed { i, s ->
                store = store.learn(library.db, fileText = if (i == 0) parser.cleanName(item.track.stem) else null, rawName = if (i == 0) rawFromTag else null, singer = s)
            }
        }
        library.update(store); learned = store
        val p2 = SongParser(library.db)
        parsed = parsed.map { if (it.track.path in set) withTitle(p2.parse(it.track, canon)) else it }
        viewModelScope.launch { buildPlan() }
    }

    private fun withTitle(p: ParsedTrack) = titleOverrides[p.track.path]?.let { p.copy(title = it) } ?: p

    /** שם שיר שנערך ידנית. ריק = חוזרים לשם שהאפליקציה הבינה. */
    fun setTitle(path: String, title: String) {
        val t = title.trim()
        if (t.isEmpty()) titleOverrides.remove(path) else titleOverrides[path] = t
        parsed = parsed.map { p ->
            if (p.track.path != path) p else withTitle(SongParser(library.db).parse(p.track, overrides[path]))
        }
        viewModelScope.launch { buildPlan() }
    }

    fun hasTitleOverride(path: String) = path in titleOverrides

    // ---------- ביצוע ושחזור ----------

    fun apply() {
        val p = plan ?: return
        if (busy != Busy.None || p.toMove.isEmpty() && p.playlists.isEmpty()) return
        stopPlayback()
        if (!WriteProbe.canWrite(p.settings.destRoot)) { message = "אין הרשאת כתיבה לתיקיית היעד. אפשר לבחור תיקייה אחרת."; return }
        stopRequested = false
        job = work("מסדר שירים") {
            busy = Busy.Applying(0, p.toMove.size)
            val id = "run-" + System.currentTimeMillis()
            val result = withContext(Dispatchers.IO) {
                val r = Executor(JvmFileOps()).apply(
                    p, journalId = id,
                    onOp = { journals.append(id, it) },
                    onProgress = { d, t -> busy = Busy.Applying(d, t) },
                    tagger = if (settings.writeTags) Tagging::edit else null,
                    tagBackupDir = journals.tagBackupDir,
                    shouldStop = { stopRequested },
                )
                rescan(r.journal.ops.flatMap { listOfNotNull(it.path, it.to) })
                r
            }
            history = journals.list()
            lastReportPlan = p
            leftBehind = p.items.count { !(it.approved && !it.inPlace) }
            lastResult = result
            plan = null; parsed = emptyList(); tracks = emptyList()
            snapshots.clear()
            if (result.stopped) message = "הסידור נעצר. ${result.moved} קבצים כבר הועברו, ואפשר לבטל אותם בלשונית שחזור."
            busy = Busy.None
        }
    }

    // ---------- כפילויות ----------

    /** המשתמש קבע שקובץ שסומן "כפילות" אינו כפול: נשמר לסריקות הבאות, והתכנית נבנית מחדש. */
    fun markNotDuplicate(path: String) {
        val g = Deduper.find(parsed, notDuplicates.keys).firstOrNull { gr -> gr.dupes.any { it.track.path == path } } ?: return
        val me = g.dupes.first { it.track.path == path }
        notDuplicates.add(NotDuplicates.pairKey(g.keeper.track, me.track))
        rejections.remove(path)
        viewModelScope.launch { buildPlan() }
        message = "סומן: אינם כפולים. הסימון יישמר גם בסריקות הבאות."
    }

    // ---------- איחוד תיקיות זמר ----------

    /** מאחד תיקיות של אותו זמר בכתיבים שונים בתיקיית היעד. נרשם ביומן וניתן לביטול. */
    fun consolidateSingerFolders() {
        if (busy != Busy.None) return
        val root = settings.destRoot
        if (root.isBlank()) { message = "קודם לבחור תיקיית יעד"; return }
        stopRequested = false
        job = work("מאחד תיקיות זמר") {
            busy = Busy.Applying(0, 0)
            val id = "merge-" + System.currentTimeMillis()
            val n = withContext(Dispatchers.IO) {
                val fs = JvmFileOps()
                val moves = Consolidator.plan(root, fs, library.db)
                val j = Executor(fs).moveAll(moves, journalId = id, onOp = { journals.append(id, it) }, shouldStop = { stopRequested })
                rescan(j.ops.flatMap { listOfNotNull(it.path, it.to) })
                j.ops.count { it.type == il.songsorter.core.OpType.MOVE }
            }
            history = journals.list()
            message = if (n == 0) "לא נמצאו תיקיות זמר כפולות" else "הועברו $n קבצים לתיקיית הזמר הנכונה. אפשר לבטל בלשונית שחזור."
            busy = Busy.None
        }
    }

    private var lastReportPlan: Plan? = null

    fun dismissResult() { lastResult = null }

    /** חזרה להגדרה בלי לבצע כלום. */
    fun discardPlan() { stopPlayback(); plan = null; parsed = emptyList(); tracks = emptyList(); overrides.clear(); approvals.clear(); rejections.clear(); titleOverrides.clear(); snapshots.clear() }

    fun rollback(info: JournalInfo) {
        if (busy != Busy.None) return
        job = viewModelScope.launch {
            busy = Busy.Applying(0, 0)
            val res = withContext(Dispatchers.IO) {
                val ops = journals.ops(info.file)
                val r = Executor(JvmFileOps()).rollback(Journal(info.id, info.createdAt, ops))
                rescan(ops.flatMap { listOfNotNull(it.path, it.to) })
                r
            }
            if (res.skipped.isEmpty()) journals.markRolledBack(info)
            history = journals.list()
            message = "שוחזרו ${res.restored} פעולות" + if (res.skipped.isNotEmpty()) ". ${res.skipped.size} דולגו: ${res.skipped.first()}" else ""
            lastResult = null
            plan = null; parsed = emptyList(); tracks = emptyList()
            busy = Busy.None
        }
    }

    /** מוחק תיקיות ריקות בתיקיות המקור והיעד. נרשם ביומן וניתן לביטול. */
    fun cleanEmptyFolders() {
        if (busy != Busy.None) return
        job = viewModelScope.launch {
            busy = Busy.Applying(0, 0)
            val id = "clean-" + System.currentTimeMillis()
            val n = withContext(Dispatchers.IO) {
                val ex = Exclusions(settings.excluded.toSet())
                val j = Executor(JvmFileOps()).cleanEmptyDirs(
                    (settings.sources + settings.destRoot).filter { it.isNotBlank() }.distinct(),
                    protectedName = ex::isExcludedDirName, journalId = id, onOp = { journals.append(id, it) },
                )
                j.ops.size
            }
            history = journals.list()
            message = if (n == 0) "אין תיקיות ריקות" else "נמחקו $n תיקיות ריקות. אפשר לבטל בלשונית שחזור."
            busy = Busy.None
        }
    }

    /** מרענן את מאגר המדיה של אנדרואיד כדי שנגנים יראו מיד את המיקומים החדשים ולא יחזיקו קבצים ישנים. */
    private fun rescan(paths: List<String>) {
        val files = paths.filter { it.contains('.') }.distinct().toTypedArray()
        if (files.isNotEmpty()) MediaScannerConnection.scanFile(getApplication(), files, null, null)
    }

    // ---------- נגן תצוגה מקדימה ----------

    fun togglePlay(path: String) {
        if (playing == path) { stopPlayback(); return }
        stopPlayback()
        runCatching {
            player = MediaPlayer().apply {
                setDataSource(path); prepare(); start()
                setOnCompletionListener { stopPlayback() }
            }
            playing = path
        }.onFailure { message = "לא ניתן לנגן את הקובץ" }
    }

    fun stopPlayback() { runCatching { player?.release() }; player = null; playing = null }

    override fun onCleared() { stopPlayback() }

    // ---------- ניתוח קצב והתאמה אקוסטית ----------

    fun analyzeMoods() {
        val src = parsed.filter { it.singers.isNotEmpty() }.map { it.track }
        if (src.isEmpty() || busy != Busy.None) { message = "קודם לסרוק קבצים"; return }
        job = work("מנתח קצב") {
            val dest = settings.destRoot.trimEnd('/') + "/רשימות השמעה"
            val lists = withContext(Dispatchers.Default) {
                val m = HashMap<Mood, MutableList<String>>()
                try {
                    src.forEachIndexed { i, t ->
                        ensureActive()
                        busy = Busy.Analyzing("מנתח קצב", i, src.size)
                        val e = acoustic.entry(t.path)
                        val mood = if (e.failed) null else Bpm.mood(AudioFeatures(e.bpm, e.energy ?: 0.0))
                        if (mood != null) m.getOrPut(mood) { ArrayList() }.add(t.path)
                    }
                } finally { runCatching { acoustic.save() } }
                m
            }
            withContext(Dispatchers.IO) {
                File(dest).mkdirs()
                lists.forEach { (mood, paths) -> File(dest, "${mood.label}.m3u8").writeText("#EXTM3U\n" + paths.joinToString("\n") + "\n") }
            }
            busy = Busy.None
            message = "נוצרו ${lists.size} רשימות השמעה ב: $dest"
        }
    }

    /** קבצים בלי שם (AUD-xxxx) מושווים אקוסטית לשירים מזוהים באותו משך. ההצעות מגיעות רק ל"לבדיקה". */
    fun matchUnknownsAcoustically() {
        if (busy != Busy.None) return
        val unknown = parsed.filter { it.singers.isEmpty() && it.track.durationSec != null }
        val known = parsed.filter { it.singers.isNotEmpty() && it.confidence >= 0.8 && it.track.durationSec != null }
        if (unknown.isEmpty()) { message = "אין קבצים לא מזוהים"; return }
        job = work("משווה אקוסטית") {
            val found = HashMap<String, List<String>>()
            // חתימות נשמרות במטמון על הדיסק: בסריקה הבאה לא מפענחים שוב
            fun sig(path: String): FloatArray? = acoustic.entry(path).signature?.toFloatArray()
            withContext(Dispatchers.Default) {
                try {
                    unknown.forEachIndexed { i, u ->
                        ensureActive()
                        busy = Busy.Analyzing("משווה אקוסטית", i, unknown.size)
                        val d = u.track.durationSec!!
                        val near = known.filter { kotlin.math.abs(it.track.durationSec!! - d) <= 3.5 }.take(12)
                        if (near.isEmpty()) return@forEachIndexed
                        val us = sig(u.track.path) ?: return@forEachIndexed
                        val cands = near.mapNotNull { k -> sig(k.track.path)?.let { k to it } }
                        Acoustic.best(u, us, cands)?.let { found[u.track.path] = it.known.singers }
                    }
                } finally { runCatching { acoustic.save() } }
            }
            val parser = SongParser(library.db)
            parsed = parsed.map { p -> found[p.track.path]?.let { parser.parse(p.track, acousticSingers = it) } ?: p }
            buildPlan()
            busy = Busy.None
            message = if (found.isEmpty()) "לא נמצאו התאמות" else "נמצאו ${found.size} התאמות. הן מופיעות ב'לבדיקה'."
        }
    }

    // ---------- קהילה ----------

    val singerCount: Int get() = library.db.size

    /** הצעה לשיתוף בסוף סידור: כל מה שנלמד ועוד לא נשלח. null כשאין מה לשלוח, אין שרת, או שהמשתמש ביקש לא לשאול. */
    fun shareOffer(): ContributionPack? =
        if (settings.askToShare && Uploader.configured) learned.offer(BuildConfig.VERSION_NAME) else null

    /** שולח באישור המשתמש. מסמן כנשלח רק אם השרת אישר. */
    fun share(pack: ContributionPack) {
        if (pack.isEmpty) return
        viewModelScope.launch {
            val r = withContext(Dispatchers.IO) { Uploader.send(getApplication(), pack.toJson()) }
            if (r.ok) { library.update(learned.markShared(pack)); learned = library.learned }
            message = r.message
        }
    }

    val unknownCount: Int get() = plan?.count(Bucket.UNKNOWN) ?: 0

    // ---------- רשימת זמרים מהקהילה ----------

    /** מוריד את הרשימה שאושרה בשרת, רק בלחיצה. הכל נכנס "לבדיקה" ולא נוגע בזמרים מאומתים. */
    fun updateFromCommunity() {
        if (communityBusy || busy != Busy.None) return
        communityBusy = true
        viewModelScope.launch {
            val r = withContext(Dispatchers.IO) { CommunityUpdater.fetch(getApplication()) }
            val pack = r.pack
            message = when {
                pack == null -> r.error ?: "העדכון נכשל"
                // השרת החינמי מאבד נתונים בהפעלה מחדש: רשימה ריקה לא מוחקת את מה שכבר יש
                pack.newSingers.isEmpty() && pack.aliases.isEmpty() ->
                    if (communityInfo != null) "השרת החזיר רשימה ריקה. נשארה הרשימה הקודמת." else "אין עדיין שמות מאושרים מהקהילה"
                else -> {
                    withContext(Dispatchers.IO) { library.community.save(pack); library.rebuild(settings.useCommunity) }
                    communityInfo = library.community.info()
                    val a = library.communityApplied
                    buildString {
                        append("עודכן: ${pack.newSingers.size + pack.aliases.size} שמות מהקהילה")
                        if (a != null) append(", ${a.added} חדשים במאגר")
                        append(". כולם יסומנו לבדיקה.")
                        if (r.dropped > 0) append(" ${r.dropped} שמות לא תקינים דולגו.")
                    }
                }
            }
            communityBusy = false
        }
    }

    /** מבטל את העדכון האחרון: חוזר לרשימה הקודמת, או בלי רשימה. */
    fun undoCommunityUpdate() {
        if (communityBusy || busy != Busy.None) return
        library.community.undo()
        library.rebuild(settings.useCommunity)
        communityInfo = library.community.info()
        message = if (communityInfo == null) "רשימת הקהילה הוסרה" else "חזרנו לרשימה הקודמת"
    }

    fun setUseCommunity(v: Boolean) {
        if (busy != Busy.None) return
        update { it.copy(useCommunity = v) }
        library.rebuild(v)
    }
}
