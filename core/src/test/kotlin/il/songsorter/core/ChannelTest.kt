package il.songsorter.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** תבניות מהספרייה האמיתית: קבצי יוטיוב ("שם הערוץ - שיר [מזהה]"), ערוץ הפקה, "הערוץ הרשמי", תווים ברוחב מלא, ואימוג'י. */
class ChannelTest {
    private val parser = SongParser(TestData.db)
    private fun parse(folder: String, name: String, artistTag: String? = null) =
        parser.parse(TestData.track("/music/$folder/$name.mp3", artist = artistTag))

    @Test fun youtubeIdAndCopySuffixAreRemoved() {
        assertEquals("שיר יפה", parser.cleanName("שיר יפה [dQw4w9WgXcQ] (2)"))
        assertEquals("dQw4w9WgXcQ", TestData.track("/m/שיר [dQw4w9WgXcQ].mp3").youtubeId)
    }

    @Test fun fullWidthPipeIsASeparatorAndEmojiAreRemoved() {
        val r = parse("מוזיקה", "מרדכי בן דוד ｜ ברכה 🎵")
        assertEquals(listOf("מרדכי בן דוד"), r.singers)
        assertEquals("ברכה", r.title)
    }

    @Test fun doubleDashIsASeparator() {
        val r = parse("שונות", "ביני לנדאו -- מסע")
        assertEquals(listOf("ביני לנדאו"), r.singers)
        assertEquals("מסע", r.title)
    }

    @Test fun channelThatIsAKnownSingerIsStrippedAndUsed() {
        val r = parse("ביני לנדאו", "ביני לנדאו - כנפי רוח")
        assertEquals(listOf("ביני לנדאו"), r.singers)
        assertEquals("כנפי רוח", r.title)
        assertTrue(r.confidence >= 0.8, "conf=${r.confidence}")
    }

    @Test fun productionChannelIsNeverTheSingerAndEpithetIsStripped() {
        val folder = "צבעים הפקות - Tzvaim Productions"
        val r = parse(folder, "צבעים הפקות - Tzvaim Productions - ילד הפלא בניה גרנות - המלאך הגואל אותי - תפילה -- צבעים הפ")
        assertEquals(listOf("בניה גרנות"), r.singers)
        assertEquals("המלאך הגואל אותי - תפילה", r.title)
        assertTrue(r.confidence <= 0.7)
    }

    @Test fun uploaderHandleIsNotTheSingerWhenTheNameHasOne() {
        val r = parse("AVIELlevi1996", "AVIELlevi1996 - דני ליטני - השדות הירוקים")
        assertEquals(listOf("דני ליטני"), r.singers)
        assertEquals("השדות הירוקים", r.title)
    }

    @Test fun officialChannelNameIsStrippedFromTitleAndSingerKept() {
        val r = parse("נפתלי קמפה – הערוץ הרשמי", "נפתלי קמפה – הערוץ הרשמי - רואים רחוק - נפתלי קמפה")
        assertEquals(listOf("נפתלי קמפה"), r.singers)
        assertEquals("רואים רחוק", r.title)
    }

    @Test fun trailingFullSingerNameIsNotMistakenForTruncatedChannelTail() {
        // "נפתלי קמפה" בסוף הוא שם הזמר ולא שארית קטועה של הערוץ
        val r = parse("נפתלי קמפה – הערוץ הרשמי", "נפתלי קמפה – הערוץ הרשמי - שיר אחר - נפתלי קמפה")
        assertEquals("שיר אחר", r.title)
    }

    @Test fun mononymChannelRepeatedInTheName() {
        val r = parse("עקיבא - Akiva", "עקיבא - Akiva - עקיבא - יש בך הכל")
        assertEquals(listOf("עקיבא"), r.singers)
        assertEquals("יש בך הכל", r.title)
    }

    @Test fun genericChannelIsNotASinger() {
        val r = parse("מוזיקה ישראלית", "מוזיקה ישראלית - והיא שעמדה")
        assertTrue(r.singers.isEmpty(), r.singers.toString())
        assertEquals("והיא שעמדה", r.title)
    }

    @Test fun channelJoinsTheSingersListedAfterIt() {
        val r = parse("ביני לנדאו", "ביני לנדאו ונפתלי קמפה - שיר משותף")
        assertEquals(listOf("ביני לנדאו", "נפתלי קמפה"), r.singers)
        assertEquals("שיר משותף", r.title)
    }

    @Test fun uploaderTagThatEqualsTheChannelIsIgnored() {
        // יוטיוב שומר את שם הערוץ בתגית הזמר; היא לא מעידה על הזמר
        val r = parse("צבעים הפקות - Tzvaim Productions", "צבעים הפקות - Tzvaim Productions - ביני לנדאו - מסע", artistTag = "צבעים הפקות - Tzvaim Productions")
        assertEquals(listOf("ביני לנדאו"), r.singers)
    }

    @Test fun trioOrderComesFromTheFilenameNotFromASingleArtistTag() {
        val r = parser.parse(TestData.track("/m/אברהם פריד, חיים ישראל, בנצי שטיין - אל תיפול.mp3", artist = "חיים ישראל"))
        assertEquals(listOf("אברהם פריד", "חיים ישראל", "בנצי שטיין"), r.singers)
    }

    @Test fun latinNameIsUnifiedWithTheHebrewSingerSeenInTheBatch() {
        val tracks = listOf(
            TestData.track("/m/ביני לנדאו/ביני לנדאו - א.mp3"),
            TestData.track("/m/ביני לנדאו/ביני לנדאו - ב.mp3"),
            TestData.track("/m/אחר/Bini Landau - מסע.mp3"),
        )
        val res = parser.parseAll(tracks)
        assertEquals(listOf("ביני לנדאו"), res[2].singers)
        assertTrue(res[2].confidence <= 0.7)
    }

    @Test fun sameSingerInHebrewAndEnglishFolderGoesToOneFolder() {
        val tracks = listOf(
            TestData.track("/m/ביני לנדאו/ביני לנדאו - א.mp3", size = 4_100_000),
            TestData.track("/m/ביני לנדאו - Bini Landau/ביני לנדאו - Bini Landau - ב.mp3", size = 4_200_000),
        )
        val plan = Planner.plan(parser.parseAll(tracks), PlanSettings(destRoot = "/sd/Music", alpha = AlphaMode.NEVER))
        val dirs = plan.items.map { it.targetPath!!.substringBeforeLast('/') }.toSet()
        assertEquals(1, dirs.size, dirs.toString())
    }

    @Test fun sameYoutubeIdIsADuplicateEvenWithDifferentNames() {
        val a = TestData.track("/m/א/ביני לנדאו - מסע [abcdefghijk].mp3", dur = 200.0, size = 3_000_000)
        val b = TestData.track("/m/ב/Bini Landau - Masa [abcdefghijk] (2).mp3", dur = 200.0, size = 3_000_000)
        val groups = Deduper.find(parser.parseAll(listOf(a, b)))
        assertEquals(1, groups.size)
        assertTrue(groups[0].sure)
    }

    @Test fun identicalSizeAndDurationUnderHebrewAndEnglishNamesIsADuplicate() {
        val a = TestData.track("/m/עקיבא/עקיבא - יש בך הכל.mp3", dur = 211.4, size = 5_123_456)
        val b = TestData.track("/m/Akiva/Akiva - Yesh Bach Hakol.mp3", dur = 211.6, size = 5_123_456)
        val c = TestData.track("/m/ג/שיר אחר.mp3", dur = 211.5, size = 4_999_999)
        val groups = Deduper.find(parser.parseAll(listOf(a, b, c)))
        assertEquals(1, groups.size)
        assertEquals(1, groups[0].dupes.size)
    }

    @Test fun niqqudIsRemovedFromFileAndFolderNames() {
        val r = parser.parse(TestData.track("/m/אברהם פריד - נִשְׁמַת.mp3"))
        val plan = Planner.plan(listOf(r), PlanSettings(destRoot = "/sd/Music"))
        assertEquals("/sd/Music/א/אברהם פריד/נשמת.mp3", plan.items.single().targetPath)
    }

    @Test fun autoLetterFoldersOnlyForLargeLibraries() {
        val few = parser.parseAll(listOf(TestData.track("/m/אברהם פריד - א.mp3"), TestData.track("/m/ביני לנדאו - ב.mp3")))
        val p1 = Planner.plan(few, PlanSettings(destRoot = "/sd/Music", alpha = AlphaMode.AUTO))
        assertTrue(p1.items.all { it.targetPath!!.count { c -> c == '/' } == 4 }, p1.items.map { it.targetPath }.toString())
        val p2 = Planner.plan(few, PlanSettings(destRoot = "/sd/Music", alpha = AlphaMode.AUTO, autoLetterThreshold = 1))
        assertTrue(p2.items.all { it.targetPath!!.count { c -> c == '/' } == 5 }, p2.items.map { it.targetPath }.toString())
    }

    @Test fun recurringTrioAlwaysGoesToTheSameSinger() {
        val t1 = TestData.track("/m/אברהם פריד, חיים ישראל, בנצי שטיין - נשמת.mp3")
        val t2 = TestData.track("/m/חיים ישראל, בנצי שטיין, אברהם פריד - אל תיפול.mp3")
        val t3 = TestData.track("/m/אברהם פריד - שיר סולו.mp3")
        val plan = Planner.plan(parser.parseAll(listOf(t1, t2, t3)), PlanSettings(destRoot = "/sd/Music", alpha = AlphaMode.NEVER))
        val folders = plan.items.filter { it.parsed.singers.size == 3 }.map { it.targetPath!!.substringBeforeLast('/') }.toSet()
        assertEquals(1, folders.size, folders.toString())
    }

    @Test fun latinSingerInAHebrewTitledFolderIsUnifiedWithTheBatch() {
        val tracks = listOf(
            TestData.track("/m/אהוד בנאי/אהוד בנאי - שיר א.mp3", size = 1_000_001),
            TestData.track("/m/אהוד בנאי/אהוד בנאי - שיר ב.mp3", size = 1_000_002),
            TestData.track("/m/קרוב/Ehud Banai - כולם יודעים.mp3", size = 1_000_003),
        )
        val res = parser.parseAll(tracks)
        assertEquals(listOf("אהוד בנאי"), res[2].singers, res[2].toString())
    }

    @Test fun singerWithManySongsGetsAlbumFoldersAndASinglesFolder() {
        val tracks = (1..8).map { i ->
            TestData.track("/m/ביני לנדאו - שיר $i.mp3", size = 1_000_000L + i, album = if (i <= 3) "אלבום א" else null)
        }
        val plan = Planner.plan(parser.parseAll(tracks), PlanSettings(destRoot = "/sd/Music", alpha = AlphaMode.NEVER))
        val dirs = plan.items.map { it.targetPath!!.substringBeforeLast('/').removePrefix("/sd/Music/ביני לנדאו/") }.toSet()
        assertEquals(setOf("אלבום א", "סינגלים"), dirs)
    }

    @Test fun fewSongsStayInOneSingerFolder() {
        val tracks = (1..3).map { i -> TestData.track("/m/ביני לנדאו - שיר $i.mp3", size = 2_000_000L + i, album = "אלבום א") }
        val plan = Planner.plan(parser.parseAll(tracks), PlanSettings(destRoot = "/sd/Music", alpha = AlphaMode.NEVER, albums = AlbumMode.TAGGED, minAlbumTracks = 99))
        assertTrue(plan.items.all { it.targetPath!!.substringBeforeLast('/') == "/sd/Music/ביני לנדאו/אלבום א" } || plan.items.all { it.targetPath!!.substringBeforeLast('/') == "/sd/Music/ביני לנדאו" })
    }
}
