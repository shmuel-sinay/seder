package il.songsorter.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** כל בדיקה כאן מייצגת סוג בעיה כללי שנמצא בקבצים אמיתיים (שמות דו-לשוניים, רווחים נסתרים, הרכבים...), לא קובץ בודד. */
class RealWorldTest {
    private val parser = SongParser(TestData.db)
    private fun p(name: String, vararg more: String): ParsedTrack = parser.parse(TestData.track("/m/$name.mp3"))

    @Test fun bilingualUnderscoreKeepsHebrewHalfAndDropsEnglishTitle() {
        val r = p("מרדכי בן דוד - ברכה _ Mordechai Ben David - Bracha")
        assertEquals(listOf("מרדכי בן דוד"), r.singers)
        assertEquals("ברכה", r.title)
    }

    @Test fun bilingualWithoutSeparatorBetweenScripts() {
        val r = p("אברהם פריד - אל תיפול Avraham Fried - al tipol")
        assertEquals(listOf("אברהם פריד"), r.singers)
        assertEquals("אל תיפול", r.title)
    }

    @Test fun noBreakSpaceAndInvisibleMarksAreNormalized() {
        val r = p("מרדכי בן דוד‏ - ברכה")
        assertEquals(listOf("מרדכי בן דוד"), r.singers)
        assertEquals("ברכה", r.title)
    }

    @Test fun noBreakSpaceBetweenSingerAndTitleWithoutSeparator() {
        val r = p("אברהם פריד ויעקב שוואקי הוא יתברך")
        assertEquals(listOf("אברהם פריד", "יעקב שוואקי"), r.singers)
        assertEquals("הוא יתברך", r.title)
    }

    @Test fun underscoreAsGereshAndGershayim() {
        assertEquals("ביקור אצל רש\"י", parser.cleanName("ביקור אצל רש_י"))
        assertEquals("ס'איז דא", parser.cleanName("ס_איז דא"))
    }

    @Test fun underscoreAsQuotesAroundPhrase() {
        assertEquals("\"ידיד נפש\" שיר", parser.cleanName("_ידיד נפש_ שיר"))
    }

    @Test fun nicknameInParentheses() {
        val r = p("בנימין (ביני) לנדאו - ייבנה המקדש")
        assertEquals(listOf("ביני לנדאו"), r.singers)
    }

    @Test fun bulletSeparator() {
        val r = p("בלבב שלם ∙ מרדכי בן דוד")
        assertEquals(listOf("מרדכי בן דוד"), r.singers)
        assertEquals("בלבב שלם", r.title)
    }

    @Test fun ensembleIsCreditNotDuet() {
        val r = p("בנצי שטיין, מקהלת מלכות - הלל הזקן")
        assertEquals(listOf("בנצי שטיין", "מקהלת מלכות"), r.singers)
        val plan = Planner.plan(listOf(r), PlanSettings(destRoot = "/sd/Music"))
        assertEquals("/sd/Music/ב/בנצי שטיין/הלל הזקן.mp3", plan.items.single().targetPath)
        assertTrue(plan.playlists.isEmpty())
    }

    @Test fun unknownSingerInListIsKeptAsNewName() {
        val r = p("אלון מורגנשטרן, בנצי שטיין - ניגון")
        assertEquals(listOf("אלון מורגנשטרן", "בנצי שטיין"), r.singers)
        assertEquals("ניגון", r.title)
        assertTrue(r.unrecognizedSinger)
        assertEquals(listOf("אלון מורגנשטרן"), r.newNames)
        assertTrue(r.confidence <= 0.7)
    }

    @Test fun threeSoloistsGetPlaylistForEachSecondary() {
        val r = p("אברהם פריד, חיים ישראל, בנצי שטיין - נשמת")
        val plan = Planner.plan(listOf(r), PlanSettings(destRoot = "/sd/Music"))
        assertEquals(2, plan.playlists.size, plan.playlists.map { it.path }.toString())
        assertTrue(plan.playlists.all { it.lines.single().endsWith("א/אברהם פריד/נשמת.mp3") })
    }

    @Test fun creditSuffixIsDropped() {
        val r = p("בנצי שטיין וחברים - ניגון")
        assertEquals(listOf("בנצי שטיין"), r.singers)
        assertEquals("ניגון", r.title)
    }

    @Test fun descriptiveTailMovesToTitle() {
        val r = p("בנצי שטיין ומוטי וייס בביצוע לייב בקבר רחל")
        assertEquals(listOf("בנצי שטיין", "מוטי וייס"), r.singers)
        assertEquals("לייב בקבר רחל", r.title)
    }

    @Test fun shortFirstNameMustMatchExactlyNoFuzzyInsideNames() {
        // "ארי" לא הופך ל"אבי" גם אם שאר השם זהה. הוא נשמר כשם חדש (שם פרטי מוכר מול כותרת), ברמת ודאות נמוכה.
        val r = p("ארי קראוס - ניגון")
        assertFalse("אבי קראוס" in r.singers, r.singers.toString())
        assertEquals(listOf("ארי קראוס"), r.singers)
        assertTrue(r.confidence <= 0.7)
        // אבל בתוך רשימה עם שם מוכר הוא נשמר כשם חדש, ולא מוחלף ב"אבי קראוס"
        val r2 = p("ארי קראוס, בנצי שטיין - ניגון")
        assertEquals(listOf("ארי קראוס", "בנצי שטיין"), r2.singers)
    }

    @Test fun latinNamesNeverMatchLoosely() {
        // שם לועזי שאינו במאגר לא יזוהה כזמר אחר רק כי השלד דומה
        assertTrue(TestData.db.scanLatin("Meilech Braunstein").isEmpty())
        assertTrue(TestData.db.scanLatin("Mendy Roth").isEmpty())
    }

    @Test fun batchLearningResolvesUnknownNameSeenInTwoFiles() {
        val tracks = listOf(
            TestData.track("/m/פלוני אלמוני, בנצי שטיין - ניגון א.mp3"),
            TestData.track("/m/פלוני אלמוני, מוטי וייס - ניגון ב.mp3"),
            TestData.track("/m/פלוני אלמוני - ניגון ג.mp3"),
        )
        val res = parser.parseAll(tracks)
        assertEquals(listOf("פלוני אלמוני"), res[2].singers)
        assertEquals("ניגון ג", res[2].title)
        assertTrue(res[2].confidence <= 0.7, "conf=${res[2].confidence}")
    }

    @Test fun nameSeenOnceIsNotLearned() {
        val res = parser.parseAll(listOf(TestData.track("/m/פלוני אלמוני - ניגון.mp3")))
        assertTrue(res[0].singers.isEmpty())
    }

    @Test fun pureLatinFilenameWithKnownSinger() {
        val r = p("Avraham Fried - Hu Yisborach")
        assertEquals(listOf("אברהם פריד"), r.singers)
        assertEquals("Hu Yisborach", r.title)
    }

    @Test fun mixedHebrewTitleWithLatinSinger() {
        val r = p("Mordechai Ben David - ברכה")
        assertEquals(listOf("מרדכי בן דוד"), r.singers)
        assertEquals("ברכה", r.title)
    }

    @Test fun unknownSingerPickedByFirstNameAndTitleWords() {
        // אף אחד מהחלקים לא במאגר: "דודי" שם פרטי מוכר, ו"מחרוזת" היא מילת כותרת
        val r = p("דודי כהנוביץ - מחרוזת משה גולדמן")
        assertEquals(listOf("דודי כהנוביץ"), r.singers)
        assertEquals("מחרוזת משה גולדמן", r.title)
        assertTrue(r.unrecognizedSinger)
        assertTrue(r.confidence <= 0.7, "conf=${r.confidence}")
    }

    @Test fun twoTitleLikePartsAreNotGuessed() {
        assertTrue(p("קבלת שבת - ימים הנוראים").singers.isEmpty())
        assertTrue(p("ניגון חסידי - שיר לשבת").singers.isEmpty())
    }

    @Test fun threePartsPickTheOnlyNameLikePart() {
        val r = p("מוטי שטרנברג - מחרוזת קבלת שבת - קרליבך")
        assertEquals(listOf("מוטי שטרנברג"), r.singers)
        assertEquals("מחרוזת קבלת שבת - קרליבך", r.title)
    }
}
