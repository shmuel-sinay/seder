package il.songsorter.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class KnownSongsTest {
    private fun parserWith(csv: String): SongParser {
        val db = TestData.db.copy()
        db.addKnownSongsCsv(csv)
        return SongParser(db)
    }

    @Test fun matchesTitleInGenericChannelAsReviewOnly() {
        val p = parserWith("שיר בדיקה מומצא,מרדכי בן דוד").parse(TestData.track("/m/מוזיקה ישראלית/מוזיקה ישראלית - שיר בדיקה מומצא.mp3"))
        assertEquals(listOf("מרדכי בן דוד"), p.singers)
        assertTrue(p.confidence < 0.7, "confidence=${p.confidence}")
    }

    @Test fun emptyMapChangesNothing() {
        val p = parserWith("").parse(TestData.track("/m/מוזיקה ישראלית/מוזיקה ישראלית - שיר בדיקה מומצא.mp3"))
        assertTrue(p.singers.isEmpty(), "singers=${p.singers}")
        assertNull(TestData.db.copy().also { it.addKnownSongsCsv("") }.knownSongSinger("שיר בדיקה מומצא"))
    }

    @Test fun neverOverridesSingerFoundElsewhere() {
        val p = parserWith("שיר בדיקה מומצא,יעקב שוואקי").parse(TestData.track("/m/מרדכי בן דוד - שיר בדיקה מומצא.mp3"))
        assertEquals("מרדכי בן דוד", p.singers.first())
        assertTrue("יעקב שוואקי" !in p.singers)
    }
}
