package il.songsorter.core

import java.io.File
import kotlin.test.Test

class DebugLatin {
    @Test fun dump() {
        val db = TestData.db
        val an = NameAnalyzer(db)
        val out = StringBuilder()
        val chunksM = NameAnalyzer::class.java.getDeclaredMethod("chunks", String::class.java).also { it.isAccessible = true }
        val knownM = NameAnalyzer::class.java.getDeclaredMethod("knownChunk", String::class.java).also { it.isAccessible = true }
        for (t in listOf("יצחק מאיר וינד ושמעון לוי בביצוע לייב בקבר דוד המלך", "מנדי רוט", "ס'איז דא א באשעפער")) {
            @Suppress("UNCHECKED_CAST")
            val ch = chunksM.invoke(an, t) as List<String>
            out.append("text: $t\n chunks: $ch\n")
            for (c in ch) {
                val k = knownM.invoke(an, c)
                out.append("   known($c) = ${k?.let { it.javaClass.getDeclaredField("scan").also { f -> f.isAccessible = true }.get(it) }}\n")
            }
            out.append(" analyze: ${an.analyze(t)}\n")
        }
        File("C:/sst_run1/debug_latin.txt").writeText(out.toString())
    }
}
