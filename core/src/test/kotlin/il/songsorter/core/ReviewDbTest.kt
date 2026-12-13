package il.songsorter.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ReviewDbTest {
    private fun db(): SingerDb = SingerDb.fromCsv("מרדכי בן דוד,מרדכי בן דוד\n").also { it.addReviewCsv("אוראל בלס,אוראל בלס\nמרדכי בן דוד,מרדכי בן דוד\n") }

    @Test fun reviewOnlySingerIsIdentifiedButCappedForReview() {
        val parser = SongParser(db())
        val r = parser.parse(TestData.track("/m/אוראל בלס - ניגון מיוחד.mp3"))
        assertEquals(listOf("אוראל בלס"), r.singers)
        assertTrue(r.confidence <= 0.7, r.confidence.toString())
        assertTrue(r.unrecognizedSinger)
    }

    @Test fun regularSingerKeepsHighConfidenceAndIsNotDowngraded() {
        val d = db()
        val r = SongParser(d).parse(TestData.track("/m/מרדכי בן דוד - ברכה.mp3"))
        assertTrue(r.confidence > 0.8, r.confidence.toString())
        assertFalse(d.isReviewOnly("מרדכי בן דוד"))
    }

    @Test fun learningAReviewOnlySingerPromotesItToKnown() {
        val d = db()
        assertTrue(d.isReviewOnly("אוראל בלס"))
        d.addSinger("אוראל בלס")
        assertFalse(d.isReviewOnly("אוראל בלס"))
    }
}
