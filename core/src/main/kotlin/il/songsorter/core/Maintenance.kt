package il.songsorter.core

import java.io.File

/** בדיקה שאפשר לכתוב ליעד לפני ביצוע: יוצרת ומוחקת קובץ זמני, ולא משאירה תיקיות. */
object WriteProbe {
    fun canWrite(dir: String): Boolean {
        var probeDir = File(dir)
        while (!probeDir.exists()) probeDir = probeDir.parentFile ?: return false
        if (!probeDir.isDirectory) return false
        return try {
            val f = File(probeDir, ".songsorter_probe_${System.nanoTime()}")
            val ok = f.createNewFile()
            if (ok) f.delete()
            ok
        } catch (_: Exception) {
            false
        }
    }
}

/**
 * איחוד תיקיות זמר מפוצלות בתיקיית היעד ("אבריימל פריד" ו"אברהם פריד" לתיקייה אחת).
 * רק זמרים מהמאגר המאומת, ורק כשיש שתי תיקיות או יותר לאותו זמר. היעד הוא התיקייה בשם הקנוני, באותה תיקיית אות.
 * מחזיר רשימת העברות; הביצוע דרך Executor.moveAll, עם יומן וביטול.
 */
object Consolidator {
    fun plan(destRoot: String, fs: FileOps, db: SingerDb): List<FileMove> {
        val root = destRoot.trimEnd('/')
        if (!fs.isDir(root)) return emptyList()
        // תיקיות זמר: ברמה הראשונה, או מתחת לתיקיית אות (שם של תו אחד, או ABC / אחר)
        val singerDirs = ArrayList<String>()
        for (d in fs.listChildren(root).filter(fs::isDir)) {
            val name = d.substringAfterLast('/')
            if (name.startsWith(".")) continue
            if (isBucket(name)) fs.listChildren(d).filter(fs::isDir).forEach { singerDirs.add(it) } else singerDirs.add(d)
        }
        val byCanon = LinkedHashMap<String, MutableList<String>>()
        for (d in singerDirs) {
            val canon = db.lookup(d.substringAfterLast('/')) ?: continue
            if (db.isReviewOnly(canon)) continue
            byCanon.getOrPut(canon) { ArrayList() }.add(d)
        }
        val out = ArrayList<FileMove>()
        for ((canon, dirs) in byCanon) {
            if (dirs.size < 2) continue
            val canonName = Text.sanitizeFileName(Text.stripNiqqud(canon))
            val underBucket = dirs.first().substringBeforeLast('/') != root
            val target = dirs.firstOrNull { it.substringAfterLast('/') == canonName }
                ?: if (underBucket) "$root/${Text.letterBucket(canon)}/$canonName" else "$root/$canonName"
            for (d in dirs) {
                if (d == target) continue
                for (f in files(fs, d)) out.add(FileMove(f, target + f.removePrefix(d)))
            }
        }
        return out
    }

    private fun isBucket(name: String) = name.length == 1 || name == "ABC" || name == "אחר"

    private fun files(fs: FileOps, dir: String): List<String> =
        fs.listChildren(dir).sorted().flatMap { if (fs.isDir(it)) files(fs, it) else listOf(it) }
}
