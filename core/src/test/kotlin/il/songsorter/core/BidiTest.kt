package il.songsorter.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class BidiTest {
    private val fsi = "⁨"
    private val pdi = "⁩"
    private val lri = "⁦"

    @Test fun pathIsLtrWithEachSegmentIsolated() {
        val r = Text.bidiPath("/storage/Mi Adir.mp3/מרדכי בן דוד")
        assertEquals(lri + "/" + fsi + "storage" + pdi + "/" + fsi + "Mi Adir.mp3" + pdi + "/" + fsi + "מרדכי בן דוד" + pdi + pdi, r)
    }

    @Test fun backslashesBecomeSlashes() {
        assertTrue(!Text.bidiPath("a\\b").contains('\\'))
    }
}
