package il.songsorter.core

import java.io.File
import kotlin.test.Test

/**
 * כלי פיתוח, לא בדיקה אוטומטית: אם קיימים קבצי רשימת נתיבים אמיתיים (שורה לכל קובץ), מדפיס דוח של מה שהמנתח מזהה.
 * בלי הקבצים הוא לא עושה כלום, ולכן הוא בטוח ל-CI.
 */
class RealNamesReport {
    @Test fun report() {
        for ((input, output) in listOf("C:/sst_run1/jm_files.txt" to "C:/sst_run1/jm_report.txt", "C:/sst_run1/real_names.txt" to "C:/sst_run1/real_report.txt", "C:/sst_run1/real_all.txt" to "C:/sst_run1/real_all_report.txt")) {
            val f = File(input)
            if (!f.isFile) continue
            // כמו באפליקציה: מאגר מאומת + רשימה משלימה "לבדיקה"
            val db = SongParser::class.java.getResourceAsStream("/singers.csv")!!.readBytes().toString(Charsets.UTF_8).let { SingerDb.fromCsv(it) }
                .also { d -> SongParser::class.java.getResourceAsStream("/singers_review.csv")?.let { d.addReviewCsv(it.readBytes().toString(Charsets.UTF_8)) } }
            val parser = SongParser(db)
            val tracks = f.readLines(Charsets.UTF_8).map { it.trim() }.filter { it.isNotEmpty() }
                .map { TrackInfo(it.replace("\\", "/"), 5_000_000, 200.0, 192) }
            val parsed = parser.parseAll(tracks)
            val out = StringBuilder()
            for (p in parsed) {
                out.append(p.track.folderName).append(" / ").append(p.track.fileName).append('\n')
                out.append("   -> ").append(if (p.singers.isEmpty()) "(לא מזוהה)" else p.singers.joinToString(" | "))
                    .append("   כותרת: ").append(p.title).append("   ").append((p.confidence * 100).toInt()).append("%")
                    .append("   [").append(p.kind.name).append("]")
                    .append(if (p.conflict) " סתירה" else "").append('\n')
            }
            out.append("\nמזוהים: ${parsed.count { it.singers.isNotEmpty() }} מתוך ${parsed.size}; ודאות גבוהה (80%+): ${parsed.count { it.confidence >= 0.8 }}\n")
            File(output).writeText(out.toString(), Charsets.UTF_8)
        }
    }
}
