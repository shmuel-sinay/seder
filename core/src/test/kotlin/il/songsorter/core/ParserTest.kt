package il.songsorter.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.assertNotNull
import kotlin.test.assertNull

object TestData {
    val db: SingerDb by lazy {
        val csv = TestData::class.java.getResourceAsStream("/singers.csv")!!.readBytes().toString(Charsets.UTF_8)
        SingerDb.fromCsv(csv)
    }
    fun track(path: String, dur: Double? = 200.0, artist: String? = null, title: String? = null, album: String? = null, albumArtist: String? = null, br: Int? = 192, size: Long = 5_000_000) =
        TrackInfo(path, size, dur, br, title, artist, albumArtist, album)
}

class TextTest {
    @Test fun keyFoldsSpellingVariants() {
        assertEquals(Text.key("אהרל'ה וינטרוב"), Text.key("אהרלה ווינטרוב"))
        assertEquals(Text.key("מרדכי בן דוד"), Text.key("מרדכי-בן_דוד"))
    }

    @Test fun fixesCp1255Mojibake() {
        val garbled = String("שלום".toByteArray(charset("windows-1255")), Charsets.ISO_8859_1)
        assertEquals("שלום", Text.fixMojibake(garbled))
    }

    @Test fun fixesUtf8Mojibake() {
        val garbled = String("מרדכי בן דוד".toByteArray(Charsets.UTF_8), Charsets.ISO_8859_1)
        assertEquals("מרדכי בן דוד", Text.fixMojibake(garbled))
    }

    @Test fun leavesNormalTextAlone() {
        assertEquals("Café au lait", Text.fixMojibake("Café au lait"))
        assertEquals("שלום עולם", Text.fixMojibake("שלום עולם"))
    }

    @Test fun sanitizesNames() {
        assertEquals("a-b'c", Text.sanitizeFileName("a/b\"c?"))
        assertEquals("ללא שם", Text.sanitizeFileName("..."))
    }

    @Test fun letterBuckets() {
        assertEquals("מ", Text.letterBucket("מרדכי בן דוד"))
        assertEquals("ABC", Text.letterBucket("Lipa"))
    }
}

class SingerDbTest {
    @Test fun loadsRealData() {
        assertTrue(TestData.db.size > 900, "size=${TestData.db.size}")
    }

    @Test fun aliasResolvesToCanonical() {
        assertEquals("מרדכי בן דוד", TestData.db.lookup("מבד"))
        assertEquals("ליפא שמעלצר", TestData.db.lookup("ליפא שמעלצער"))
    }

    @Test fun fuzzyToleratesTypo() {
        val r = TestData.db.fuzzyLookup("מרדכי בן דויד")
        assertNotNull(r)
        assertEquals("מרדכי בן דוד", r.first)
    }

    @Test fun scanFindsDuetWithVavPrefix() {
        val s = TestData.db.scan("אברהם פריד ויעקב שוואקי")
        assertEquals(listOf("אברהם פריד", "יעקב שוואקי"), s.hits.map { it.singer })
        assertTrue(s.coverage >= 0.99)
    }

    @Test fun latinNamesViaConsonantSkeleton() {
        val hits = TestData.db.scanLatin("Mordechai Ben David")
        assertEquals(listOf("מרדכי בן דוד"), hits.map { it.singer })
        assertEquals(listOf("אברהם פריד"), TestData.db.scanLatin("Avraham Fried").map { it.singer })
    }

    @Test fun latinDoesNotMatchRandomText() {
        assertTrue(TestData.db.scanLatin("track number seven").isEmpty())
    }
}

class SongParserTest {
    private val parser = SongParser(TestData.db)

    @Test fun singerDashTitleFromFilename() {
        val p = parser.parse(TestData.track("/m/מרדכי בן דוד - ברכה.mp3"))
        assertEquals(listOf("מרדכי בן דוד"), p.singers)
        assertEquals("ברכה", p.title)
        assertTrue(p.confidence >= 0.8)
    }

    @Test fun titleDashSingerOrderAndTrackNumber() {
        val p = parser.parse(TestData.track("/m/04 - ברכה - מרדכי בן דוד (חדש).mp3"))
        assertEquals(listOf("מרדכי בן דוד"), p.singers)
        assertEquals("ברכה", p.title)
    }

    @Test fun duetFromFilename() {
        val p = parser.parse(TestData.track("/m/אברהם פריד ויעקב שוואקי - הוא יתברך.mp3"))
        assertEquals(listOf("אברהם פריד", "יעקב שוואקי"), p.singers)
        assertEquals("הוא יתברך", p.title)
    }

    @Test fun tagsAgreeingRaiseConfidence() {
        val onlyName = parser.parse(TestData.track("/m/מרדכי בן דוד - ברכה.mp3"))
        val withTag = parser.parse(TestData.track("/m/מרדכי בן דוד - ברכה.mp3", artist = "מרדכי בן דוד"))
        assertTrue(withTag.confidence > onlyName.confidence)
    }

    @Test fun conflictLowersConfidenceAndFlags() {
        val p = parser.parse(TestData.track("/m/אברהם פריד - ברכה.mp3", artist = "מרדכי בן דוד"))
        assertTrue(p.conflict)
        assertTrue(p.confidence < 0.8, "conf=${p.confidence}")
    }

    @Test fun unknownWhenNothingRecognized() {
        val p = parser.parse(TestData.track("/m/track07.mp3"))
        assertTrue(p.singers.isEmpty())
        assertEquals(0.0, p.confidence)
    }

    @Test fun unrecognizedTagArtistGoesToReview() {
        val p = parser.parse(TestData.track("/m/song.mp3", artist = "Some New Singer"))
        assertEquals(listOf("Some New Singer"), p.singers)
        assertTrue(p.unrecognizedSinger)
        assertTrue(p.confidence < 0.8)
    }

    @Test fun latinFilename() {
        val p = parser.parse(TestData.track("/m/Mordechai Ben David - Bracha.mp3"))
        assertEquals(listOf("מרדכי בן דוד"), p.singers)
        assertEquals("Bracha", p.title)
    }

    @Test fun latinTitleFirstThenSinger() {
        val p = parser.parse(TestData.track("/m/Mi Adir - Mordechai Ben David.mp3"))
        assertEquals(listOf("מרדכי בן דוד"), p.singers)
        assertEquals("Mi Adir", p.title)
    }

    @Test fun folderContextFillsUnresolvedFiles() {
        val folder = "/sd/Music/mixed"
        val tracks = listOf(
            TestData.track("$folder/מרדכי בן דוד - א.mp3"),
            TestData.track("$folder/מרדכי בן דוד - ב.mp3"),
            TestData.track("$folder/מרדכי בן דוד - ג.mp3"),
            TestData.track("$folder/מרדכי בן דוד - ד.mp3"),
            TestData.track("$folder/track09.mp3"),
        )
        val parsed = parser.parseAll(tracks)
        val ctx = parsed.last()
        assertEquals(listOf("מרדכי בן דוד"), ctx.singers)
        assertTrue(ctx.confidence in 0.5..0.8, "conf=${ctx.confidence}")
    }

    @Test fun userOverrideWins() {
        val p = parser.parse(TestData.track("/m/track07.mp3"), override = listOf("אברהם פריד"))
        assertEquals(listOf("אברהם פריד"), p.singers)
        assertEquals(1.0, p.confidence)
    }

    @Test fun mojibakeTagIsRepaired() {
        val garbled = String("מרדכי בן דוד".toByteArray(charset("windows-1255")), Charsets.ISO_8859_1)
        val p = parser.parse(TestData.track("/m/x.mp3", artist = garbled))
        assertEquals(listOf("מרדכי בן דוד"), p.singers)
    }

    @Test fun singerNameLeftInTitleIsStripped() {
        val d = listOf("דוד בן ארזה", "יוסף קרדונר", "ביני לנדאו")
        assertEquals("נס", SongParser.stripSingerFromTitle("נס דוד בן ארזה", d))
        assertEquals("פתחו לי", SongParser.stripSingerFromTitle("פתחו לי-סיני תור".replace("סיני תור", "ביני לנדאו"), d))
        assertEquals("אדיר במלוכה (בבית ברסלב תקוע)", SongParser.stripSingerFromTitle("אדיר במלוכה - יוסף קרדונר (בבית ברסלב תקוע)", d))
        // כותרת ששווה לשם הזמר נשארת, וכך גם שם זמר באמצע כותרת
        assertEquals("ביני לנדאו", SongParser.stripSingerFromTitle("ביני לנדאו", d))
        assertEquals("שיר של דוד בן ארזה ועוד", SongParser.stripSingerFromTitle("שיר של דוד בן ארזה ועוד", d))
    }

    @Test fun strongLectureSignalsBeatKnownLookingName() {
        val p = SongParser(TestData.db).parse(TestData.track(
            "זוהר, הרב אורי זצל/ענינים שונים, שיעור מיוחד מהרב אורי זהר-דבקות ושיויתי , כה' אייר, תשעב-1112170.mp3"))
        assertEquals(Kind.LECTURE, p.kind)
    }

    @Test fun kolHalashonAndRabbiTitlesAreLectures() {
        assertEquals(Kind.LECTURE, SongParser(TestData.db).parse(TestData.track("קול הלשון/דבקות בה.mp3")).kind)
        // ברכת רב לבדה היא סימן חלש (+2); המילה "הרב" בשם הקובץ או בתיקייה היא סימן חזק (+3)
        assertEquals(false, NonMusic.isLecture("פלוני זצ\"ל/נעימה.mp3", "נעימה", 200.0, null))
        assertTrue(NonMusic.isLecture("פלוני/הרב פלוני - נעימה.mp3", "הרב פלוני - נעימה", 200.0, null))
        assertTrue(NonMusic.isLecture("הרב פלוני/נעימה.mp3", "נעימה", 200.0, null))
        assertEquals(false, NonMusic.isLecture("סוכות/שיר שמחה.mp3", "שיר שמחה", 200.0, null))
    }

    @Test fun fullAndDefectiveSpellingBoostNameLikeness() {
        val r = SongParser(TestData.db).parse(TestData.track("מוזיקה ישראלית/מוזיקה ישראלית - בעז שרעבי - הלוואי - קליפ.mp3"))
        assertEquals(listOf("בעז שרעבי"), r.singers)
        assertEquals("הלוואי", r.title)
    }

    @Test fun frequentRealLibrarySingersAreKnown() {
        for (n in listOf("יאיר בודנר", "אבי ריימי", "יצחק בן ארזה", "אלירן אלבז", "מאיר בנאי", "פנחס שדה", "אלי מגן", "יהודה פוליקר", "שלום חנוך"))
            assertEquals(n, TestData.db.lookup(n), n)
    }

    @Test fun durationKinds() {
        assertEquals(Kind.RINGTONE, AudioKinds.classify(20.0))
        assertEquals(Kind.SHORT, AudioKinds.classify(60.0))
        assertEquals(Kind.SONG, AudioKinds.classify(240.0))
        assertEquals(Kind.LONG, AudioKinds.classify(1500.0))
        assertEquals(Kind.SONG, AudioKinds.classify(null))
        assertNull(null)
    }
}
