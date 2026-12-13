package il.songsorter.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

interface FileOps {
    fun exists(path: String): Boolean
    fun mkdirs(path: String): Boolean
    fun move(src: String, dst: String): Boolean
    fun copy(src: String, dst: String): Boolean
    fun delete(path: String): Boolean
    fun readText(path: String): String?
    fun writeText(path: String, text: String): Boolean
    fun rmdirIfEmpty(path: String): Boolean
    /** כותב תגיות ל-MP3 ושומר גיבוי של התגית הישנה. */
    fun writeTag(path: String, edit: TagEdit, backupPath: String): Boolean = false
    fun restoreTag(path: String, backupPath: String): Boolean = false
    fun isDir(path: String): Boolean = false
    fun listChildren(path: String): List<String> = emptyList()
}

/** מימוש על java.io.File. באנדרואיד 11 עובד עם הרשאת "גישה לכל הקבצים". */
class JvmFileOps : FileOps {
    override fun exists(path: String) = File(path).exists()
    override fun mkdirs(path: String) = File(path).let { it.isDirectory || it.mkdirs() }
    override fun move(src: String, dst: String): Boolean {
        val s = File(src); val d = File(dst)
        if (!s.exists() || d.exists()) return false
        if (s.renameTo(d)) return true
        // בין כרטיס SD לזיכרון פנימי: העתקה, אימות גודל ורק אז מחיקת המקור
        return try {
            s.copyTo(d, overwrite = false)
            if (d.length() == s.length()) { d.setLastModified(s.lastModified()); s.delete() } else { d.delete(); false }
        } catch (e: Exception) { d.delete(); false }
    }
    override fun copy(src: String, dst: String): Boolean = try {
        val s = File(src); val d = File(dst)
        if (!s.exists() || d.exists()) false else { s.copyTo(d, overwrite = false); d.setLastModified(s.lastModified()); d.length() == s.length() }
    } catch (e: Exception) { false }
    override fun delete(path: String) = File(path).delete()
    override fun readText(path: String): String? = File(path).takeIf { it.isFile }?.readText(Charsets.UTF_8)
    override fun writeText(path: String, text: String) = try { File(path).writeText(text, Charsets.UTF_8); true } catch (e: Exception) { false }
    override fun rmdirIfEmpty(path: String): Boolean {
        val f = File(path)
        return f.isDirectory && (f.list()?.isEmpty() == true) && f.delete()
    }
    override fun writeTag(path: String, edit: TagEdit, backupPath: String) = try { Id3Writer.write(File(path), edit, File(backupPath)) } catch (e: Exception) { false }
    override fun restoreTag(path: String, backupPath: String) = try { Id3Writer.restore(File(path), File(backupPath)) } catch (e: Exception) { false }
    override fun isDir(path: String) = File(path).isDirectory
    override fun listChildren(path: String): List<String> = File(path).listFiles()?.map { it.path.replace('\\', '/') } ?: emptyList()
}

@Serializable enum class OpType { MKDIR, MOVE, COPY, WRITE, TAG, RMDIR }

@Serializable
data class JournalOp(
    val type: OpType,
    val path: String,
    val to: String? = null,
    val text: String? = null,
    val prevText: String? = null,
    val hadPrev: Boolean = false,
) {
    /** שורת JSON אחת לפעולה, לכתיבה מצטברת ליומן (שורד קריסה באמצע סידור). */
    fun toJsonLine(): String = LINE.encodeToString(this)
    companion object {
        private val LINE = Json { ignoreUnknownKeys = true }
        fun fromJsonLine(s: String): JournalOp = LINE.decodeFromString(s)
    }
}

/** אילו תגיות לכתוב לקובץ אחרי העברה. null אם אין צורך. כותב רק לקבצי MP3 שהסידור שלהם אושר ושהזמר מזוהה. */
object Tagging {
    fun edit(item: PlanItem): TagEdit? {
        val p = item.parsed
        val t = p.track
        if (t.extension != "mp3" || p.singers.isEmpty() || p.unrecognizedSinger) return null
        if (item.bucket != Bucket.READY && item.bucket != Bucket.REVIEW) return null
        val artist = p.singers.joinToString(" & ")
        val artistDiffers = Text.key(t.tagArtist ?: "") != Text.key(artist)
        val titleDiffers = t.tagTitle.isNullOrBlank() || Text.key(t.tagTitle) != Text.key(p.title)
        if (!artistDiffers && !titleDiffers) return null
        return TagEdit(title = if (titleDiffers) p.title else null, artist = if (artistDiffers) artist else null)
    }
}

@Serializable
data class Journal(val id: String, val createdAt: Long, val ops: List<JournalOp>) {
    fun toJson(): String = JSON.encodeToString(this)
    companion object {
        private val JSON = Json { prettyPrint = false; ignoreUnknownKeys = true }
        fun fromJson(s: String): Journal = JSON.decodeFromString(s)
    }
}

/** stopped: המשתמש עצר באמצע. מה שכבר בוצע רשום ביומן וניתן לביטול; רשימות השמעה לא נכתבות. */
data class ApplyResult(val journal: Journal, val moved: Int, val copied: Int, val failures: List<String>, val stopped: Boolean = false)

/** העברת קובץ בודדת (למשל באיחוד תיקיות זמר). */
data class FileMove(val from: String, val to: String)
data class RollbackResult(val restored: Int, val skipped: List<String>)

class Executor(private val fs: FileOps, private val clock: () -> Long = { System.currentTimeMillis() }) {

    private fun parent(p: String) = p.substringBeforeLast('/', "")

    private fun uniqueOnDisk(path: String): String {
        if (!fs.exists(path)) return path
        val dir = parent(path); val name = path.substringAfterLast('/')
        val stem = if ('.' in name) name.substringBeforeLast('.') else name
        val ext = if ('.' in name) "." + name.substringAfterLast('.') else ""
        var n = 2
        while (fs.exists("$dir/$stem ($n)$ext")) n++
        return "$dir/$stem ($n)$ext"
    }

    private fun ensureDir(dir: String, ops: MutableList<JournalOp>, onOp: (JournalOp) -> Unit): Boolean {
        if (dir.isEmpty() || fs.exists(dir)) return true
        val missing = ArrayList<String>()
        var cur = dir
        while (cur.isNotEmpty() && !fs.exists(cur)) { missing.add(cur); cur = parent(cur) }
        for (d in missing.reversed()) {
            if (!fs.mkdirs(d)) return false
            val op = JournalOp(OpType.MKDIR, d)
            ops.add(op); onOp(op)
        }
        return true
    }

    /**
     * מבצע את התכנית. כל פעולה נרשמת ביומן מיד אחרי שהצליחה (דרך onOp), כך שגם אם האפליקציה
     * נסגרת באמצע אפשר לשחזר. קבצים קיימים ביעד לא נדרסים: מתווספת סיומת (2).
     */
    fun apply(
        plan: Plan,
        journalId: String = "run-" + clock(),
        onOp: (JournalOp) -> Unit = {},
        onProgress: (Int, Int) -> Unit = { _, _ -> },
        tagger: ((PlanItem) -> TagEdit?)? = null,
        tagBackupDir: String? = null,
        shouldStop: () -> Boolean = { false },
    ): ApplyResult {
        val ops = ArrayList<JournalOp>()
        val failures = ArrayList<String>()
        var moved = 0; var copied = 0; var tagSeq = 0
        val work = plan.toMove
        var stopped = false
        for ((i, item) in work.withIndex()) {
            if (shouldStop()) { stopped = true; break }
            onProgress(i, work.size)
            val target = item.targetPath ?: continue
            if (!fs.exists(item.source)) { failures.add("המקור לא נמצא: ${item.source}"); continue }
            if (!ensureDir(parent(target), ops, onOp)) { failures.add("לא ניתן ליצור תיקייה: ${parent(target)}"); continue }
            val finalTarget = uniqueOnDisk(target)
            if (!fs.move(item.source, finalTarget)) { failures.add("ההעברה נכשלה: ${item.source}"); continue }
            val op = JournalOp(OpType.MOVE, item.source, finalTarget)
            ops.add(op); onOp(op); moved++
            val edit = if (tagger != null && tagBackupDir != null) tagger(item) else null
            if (edit != null) {
                val backup = "$tagBackupDir/$journalId-${tagSeq++}.id3"
                if (fs.writeTag(finalTarget, edit, backup)) {
                    val t = JournalOp(OpType.TAG, finalTarget, backup); ops.add(t); onOp(t)
                } else failures.add("כתיבת תגיות נכשלה (הקובץ הועבר בלי שינוי תגיות): $finalTarget")
            }
            for (extra in item.extraCopies) {
                if (!ensureDir(parent(extra), ops, onOp)) { failures.add("לא ניתן ליצור תיקייה: ${parent(extra)}"); continue }
                val dst = uniqueOnDisk(extra)
                if (fs.copy(finalTarget, dst)) {
                    val c = JournalOp(OpType.COPY, finalTarget, dst); ops.add(c); onOp(c); copied++
                } else failures.add("ההעתקה נכשלה: $dst")
            }
        }
        // אחרי עצירה רשימות השמעה היו מפנות לקבצים שלא הועברו
        if (!stopped) for (pl in plan.playlists) {
            if (!ensureDir(parent(pl.path), ops, onOp)) continue
            val prev = fs.readText(pl.path)
            val existing = prev?.lines()?.filter { it.isNotBlank() && !it.startsWith("#") }?.toSet() ?: emptySet()
            val all = (existing + pl.lines).toList()
            val text = "#EXTM3U\n" + all.joinToString("\n") + "\n"
            if (fs.writeText(pl.path, text)) {
                val op = JournalOp(OpType.WRITE, pl.path, text = text, prevText = prev, hadPrev = prev != null)
                ops.add(op); onOp(op)
            }
        }
        onProgress(work.size, work.size)
        return ApplyResult(Journal(journalId, clock(), ops), moved, copied, failures, stopped)
    }

    /**
     * מעביר קבצים בודדים (בלי לדרוס: שם תפוס מקבל סיומת (2)), ואז מוחק תיקיות מקור שהתרוקנו.
     * הכל נרשם ביומן וניתן לביטול.
     */
    fun moveAll(moves: List<FileMove>, journalId: String = "merge-" + clock(), onOp: (JournalOp) -> Unit = {}, shouldStop: () -> Boolean = { false }): Journal {
        val ops = ArrayList<JournalOp>()
        val emptied = LinkedHashSet<String>()
        for (m in moves) {
            if (shouldStop()) break
            if (!fs.exists(m.from) || !ensureDir(parent(m.to), ops, onOp)) continue
            val dst = uniqueOnDisk(m.to)
            if (!fs.move(m.from, dst)) continue
            val op = JournalOp(OpType.MOVE, m.from, dst); ops.add(op); onOp(op)
            var d = parent(m.from)
            // רק תיקיות שאינן אב משותף של המקור והיעד (לא עולים עד שורש הספרייה)
            while (d.isNotEmpty() && !m.to.startsWith("$d/") && emptied.add(d)) d = parent(d)
        }
        // מהעמוקה לרדודה, כדי שתיקיית אב תימחק אחרי שתיקיות המשנה שלה נמחקו
        for (d in emptied.sortedByDescending { it.count { c -> c == '/' } }) {
            if (fs.isDir(d) && fs.listChildren(d).isEmpty() && fs.rmdirIfEmpty(d)) { val op = JournalOp(OpType.RMDIR, d); ops.add(op); onOp(op) }
        }
        return Journal(journalId, clock(), ops)
    }

    /**
     * מוחק תיקיות ריקות (גם כאלה שנשארו ריקות אחרי שתיקיות המשנה שלהן נמחקו). תיקיות השורש עצמן נשארות.
     * כל מחיקה נרשמת כ-RMDIR ביומן, וביטול יוצר אותה מחדש.
     */
    fun cleanEmptyDirs(roots: List<String>, protectedName: (String) -> Boolean = { false }, journalId: String = "clean-" + clock(), onOp: (JournalOp) -> Unit = {}): Journal {
        val ops = ArrayList<JournalOp>()
        fun visit(dir: String, isRoot: Boolean): Boolean {
            var empty = true
            for (k in fs.listChildren(dir)) {
                if (fs.isDir(k)) {
                    if (protectedName(k.substringAfterLast('/'))) { empty = false; continue }
                    if (!visit(k, false)) empty = false
                } else empty = false
            }
            if (empty && !isRoot && fs.rmdirIfEmpty(dir)) { val op = JournalOp(OpType.RMDIR, dir); ops.add(op); onOp(op); return true }
            return empty && isRoot
        }
        roots.forEach { visit(it.trimEnd('/'), true) }
        return Journal(journalId, clock(), ops)
    }

    /** מחזיר הכל למצב הקודם, בסדר הפוך. פעולה שאי אפשר להחזיר בבטחה מדולגת ומדווחת. */
    fun rollback(journal: Journal): RollbackResult {
        var restored = 0
        val skipped = ArrayList<String>()
        for (op in journal.ops.asReversed()) {
            when (op.type) {
                OpType.MOVE -> {
                    val dst = op.to!!
                    when {
                        !fs.exists(dst) -> skipped.add("הקובץ כבר לא נמצא ב: $dst")
                        fs.exists(op.path) -> skipped.add("כבר קיים קובץ במקור: ${op.path}")
                        else -> {
                            val dir = parent(op.path)
                            if (dir.isNotEmpty() && !fs.exists(dir)) fs.mkdirs(dir)
                            if (fs.move(dst, op.path)) restored++ else skipped.add("השחזור נכשל: $dst")
                        }
                    }
                }
                OpType.COPY -> { val dst = op.to!!; if (fs.exists(dst)) { if (fs.delete(dst)) restored++ else skipped.add("מחיקת עותק נכשלה: $dst") } }
                OpType.WRITE -> {
                    val ok = if (op.hadPrev) fs.writeText(op.path, op.prevText ?: "") else (!fs.exists(op.path) || fs.delete(op.path))
                    if (ok) restored++ else skipped.add("שחזור רשימת השמעה נכשל: ${op.path}")
                }
                OpType.MKDIR -> fs.rmdirIfEmpty(op.path)
                OpType.RMDIR -> if (fs.mkdirs(op.path)) restored++ else skipped.add("שחזור תיקייה נכשל: ${op.path}")
                OpType.TAG -> if (fs.restoreTag(op.path, op.to!!)) restored++ else skipped.add("שחזור תגיות נכשל: ${op.path}")
            }
        }
        return RollbackResult(restored, skipped)
    }
}
