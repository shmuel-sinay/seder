package il.songsorter.core

import java.io.File
import kotlin.test.Test

/**
 * כלי פיתוח, לא בדיקה אוטומטית: אם קיים קובץ רשימת שמות אמיתיים (שמות קבצים, שורה לכל קובץ),
 * מדפיס דוח של מה שהמנתח מזהה בהם. בלי הקובץ הוא לא עושה כלום.
 */
class RealNamesReport {
    @Test fun report() {
        val input = File(System.getProperty("sst.names", "C:/sst_run1/jm_files.txt"))
        if (!input.isFile) return
        val parser = SongParser(TestData.db)
        val tracks = input.readLines(Charsets.UTF_8).map { it.trim() }.filter { it.isNotEmpty() }
            .map { TrackInfo(it.replace("\\", "/"), 5_000_000, 200.0, 192) }
        val parsed = parser.parseAll(tracks)
        val out = StringBuilder()
        for (p in parsed) {
            out.append(p.track.fileName).append('\n')
            out.append("   -> ").append(if (p.singers.isEmpty()) "(לא מזוהה)" else p.singers.joinToString(" | "))
                .append("   כותרת: ").append(p.title).append("   ").append((p.confidence * 100).toInt()).append("%")
                .append(if (p.conflict) " סתירה" else "").append('\n')
        }
        val known = parsed.count { it.singers.isNotEmpty() }
        out.append("\nמזוהים: $known מתוך ${parsed.size}\n")
        File(System.getProperty("sst.out", "C:/sst_run1/jm_report.txt")).writeText(out.toString(), Charsets.UTF_8)
    }
}
