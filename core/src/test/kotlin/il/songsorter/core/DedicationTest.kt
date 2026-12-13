package il.songsorter.core

import kotlin.test.Test
import kotlin.test.assertEquals

class DedicationTest {
    private val parser = SongParser(
        SingerDb.fromCsv(SongParser::class.java.getResourceAsStream("/singers.csv")!!.readBytes().toString(Charsets.UTF_8))
            .also { it.addReviewCsv("ישעיהו הבר,ישעיהו הבר" + (10.toChar()) + "משה כהן,משה כהן") }
    )

    @Test fun dedicationInParenthesesIsNotASingerButStaysInTitle() {
        val tracks = listOf(
            TestData.track("/m/לסיני/דוד בן ארזה - אתה טוב.mp3", dur = 200.0, size = 4_000_001),
            TestData.track("/m/לסיני/דוד בן ארזה - נס.mp3", dur = 210.0, size = 4_000_002),
            TestData.track("/m/לסיני/דוד בן ארזה - תהילים.mp3", dur = 230.0, size = 4_000_004),
            TestData.track("/m/לסיני/דוד בן ארזה - שים שלום.mp3", dur = 240.0, size = 4_000_005),
            TestData.track("/m/לסיני/דוד בן ארזה - לכו למים.mp3", dur = 250.0, size = 4_000_006),
            TestData.track("/m/לסיני/תישאר (לזכר הרב ישעיהו הבר).mp3", dur = 220.0, size = 4_000_003),
        )
        val r = parser.parseAll(tracks).last()
        assertEquals(listOf("דוד בן ארזה"), r.singers)
        assertEquals("תישאר (לזכר הרב ישעיהו הבר)", r.title)
    }

    @Test fun otherDedicationFormsAreAlsoIgnored() {
        for (d in listOf("לעילוי נשמת משה כהן", "לרפואת משה כהן", "לע\"נ משה כהן")) {
            val r = parser.parse(TestData.track("/m/מרדכי בן דוד/ברכה ($d).mp3"))
            assertEquals(listOf("מרדכי בן דוד"), r.singers, d)
        }
    }
}
