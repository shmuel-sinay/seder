package il.songsorter.core

import java.io.File
import java.nio.file.Files
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NoiseRulesTest {
    @Test fun removesNoiseGroupsAndSuffixParts() {
        assertEquals("ברכה", NoiseRules.strip("ברכה (קליפ רשמי)"))
        assertEquals("ברכה", NoiseRules.strip("ברכה [320kbps]"))
        assertEquals("מרדכי בן דוד - ברכה", NoiseRules.strip("מרדכי בן דוד - ברכה - official video"))
    }

    @Test fun keepsRealTitleWords() {
        assertEquals("שיר חתונה", NoiseRules.strip("שיר חתונה"))
        assertEquals("Live and let die", NoiseRules.strip("Live and let die"))
        assertEquals("ברכה (גרסה שלישית)", NoiseRules.strip("ברכה (גרסה שלישית)"))
    }

    @Test fun neverEmptiesAName() {
        assertEquals("קליפ", NoiseRules.strip("קליפ"))
    }

    @Test fun parserUsesIt() {
        val p = SongParser(TestData.db).parse(TestData.track("/m/מרדכי בן דוד - ברכה (קליפ רשמי) [HD].mp3"))
        assertEquals("ברכה", p.title)
        assertEquals(listOf("מרדכי בן דוד"), p.singers)
    }
}

class FolderLevelsTest {
    @Test fun singerNameThreeLevelsUpIsUsedWithLowConfidence() {
        val t = TestData.track("/sd/מרדכי בן דוד/אלבום/CD1/track.mp3")
        val p = SongParser(TestData.db).parse(t)
        assertEquals(listOf("מרדכי בן דוד"), p.singers)
        assertTrue(p.confidence < 0.5, "conf=${p.confidence}")
    }
}

class EmptyDirsTest {
    private fun tmp() = Files.createTempDirectory("sst-empty").toFile()

    @Test fun removesNestedEmptyDirsKeepsRootsAndNonEmpty() {
        val root = tmp()
        File(root, "a/b/c").mkdirs()
        File(root, "keep/x").mkdirs(); File(root, "keep/x/song.mp3").writeText("1")
        File(root, "Android/data").mkdirs()
        val ex = Executor(JvmFileOps())
        val j = ex.cleanEmptyDirs(listOf(root.path.replace('\\', '/')), protectedName = { it == "Android" })
        assertEquals(3, j.ops.size, j.ops.toString())
        assertFalse(File(root, "a").exists())
        assertTrue(File(root, "keep/x/song.mp3").exists())
        assertTrue(File(root, "Android/data").exists())
        assertTrue(root.exists())
        val back = ex.rollback(j)
        assertEquals(emptyList<String>(), back.skipped)
        assertTrue(File(root, "a/b/c").isDirectory)
        root.deleteRecursively()
    }

    @Test fun dirWithHiddenFileIsNotRemoved() {
        val root = tmp()
        File(root, "x").mkdirs(); File(root, "x/.nomedia").writeText("")
        val j = Executor(JvmFileOps()).cleanEmptyDirs(listOf(root.path.replace('\\', '/')))
        assertEquals(0, j.ops.size)
        root.deleteRecursively()
    }
}

class SpaceAndReportTest {
    private val parser = SongParser(TestData.db)

    @Test fun crossVolumeMoveNeedsSpaceOnTarget() {
        val t = TestData.track("/storage/emulated/0/dl/מרדכי בן דוד - ברכה.mp3", size = 5_000_000)
        val plan = Planner.plan(parser.parseAll(listOf(t)), PlanSettings(destRoot = "/storage/1234-ABCD/Music"))
        assertEquals(mapOf("/storage/1234-ABCD" to 5_000_000L), plan.spaceNeededByVolume())
    }

    @Test fun sameVolumeMoveNeedsNothing() {
        val t = TestData.track("/storage/emulated/0/dl/מרדכי בן דוד - ברכה.mp3")
        val plan = Planner.plan(parser.parseAll(listOf(t)), PlanSettings(destRoot = "/storage/emulated/0/Music"))
        assertTrue(plan.spaceNeededByVolume().isEmpty())
    }

    @Test fun copyAllDuetNeedsExtraSpace() {
        val t = TestData.track("/storage/emulated/0/dl/אברהם פריד ויעקב שוואקי - הוא יתברך.mp3", size = 4_000_000)
        val plan = Planner.plan(parser.parseAll(listOf(t)), PlanSettings(destRoot = "/storage/emulated/0/Music", duets = DuetPolicy.COPY_ALL))
        assertEquals(4_000_000L, plan.spaceNeededByVolume()["/storage/emulated/0"])
    }

    @Test fun volumeRoots() {
        assertEquals("/storage/emulated/0", Volumes.rootOf("/storage/emulated/0/Music/a.mp3"))
        assertEquals("/storage/ABCD-1234", Volumes.rootOf("/storage/ABCD-1234/Music/a.mp3"))
    }

    @Test fun reportListsEverything() {
        val t = listOf(TestData.track("/m/מרדכי בן דוד - ברכה.mp3"), TestData.track("/m/track07.mp3"))
        val plan = Planner.plan(parser.parseAll(t), PlanSettings(destRoot = "/sd/Music"))
        val r = Report.build(plan)
        assertTrue(r.contains("[מוכן] 1") && r.contains("[לא ידוע] 1") && r.contains("track07.mp3"))
    }
}

class AcousticTest {
    private fun tone(freq: Double, seconds: Int, shape: (Double) -> Double, sr: Int = 8000) =
        FloatArray(sr * seconds) { i -> (sin(2 * PI * freq * i / sr) * shape(i.toDouble() / (sr * seconds))).toFloat() }

    private val songA = tone(220.0, 60, { x -> 0.2 + 0.8 * abs(sin(x * 9 * PI)) })
    private val songB = tone(330.0, 60, { x -> if (x < 0.5) 1.0 - x else 0.2 + x * 0.5 })

    @Test fun sameRecordingAtDifferentVolumeMatches() {
        val quiet = FloatArray(songA.size) { songA[it] * 0.3f }
        val sim = Acoustic.cosine(Acoustic.signature(songA), Acoustic.signature(quiet))
        assertTrue(sim > 0.999, "sim=$sim")
    }

    @Test fun differentSongsDoNotMatch() {
        val sim = Acoustic.cosine(Acoustic.signature(songA), Acoustic.signature(songB))
        assertTrue(sim < 0.9, "sim=$sim")
    }

    @Test fun matchesUnknownToKnownByDurationAndSignature() {
        val parser = SongParser(TestData.db)
        val known = parser.parse(TestData.track("/m/מרדכי בן דוד - ברכה.mp3", dur = 200.0))
        val other = parser.parse(TestData.track("/m/אברהם פריד - אשרי.mp3", dur = 200.0))
        val unknown = parser.parse(TestData.track("/m/AUD-2023-WA0004.mp3", dur = 201.0))
        val m = Acoustic.best(unknown, Acoustic.signature(songA), listOf(known to Acoustic.signature(songA), other to Acoustic.signature(songB)))
        assertNotNull(m)
        assertEquals("מרדכי בן דוד", m.known.singers.single())
    }

    @Test fun durationMismatchBlocksMatch() {
        val parser = SongParser(TestData.db)
        val known = parser.parse(TestData.track("/m/מרדכי בן דוד - ברכה.mp3", dur = 200.0))
        val unknown = parser.parse(TestData.track("/m/AUD-1.mp3", dur = 260.0))
        assertNull(Acoustic.best(unknown, Acoustic.signature(songA), listOf(known to Acoustic.signature(songA))))
    }

    @Test fun tooShortSignalGivesEmptySignature() {
        assertEquals(0, Acoustic.signature(FloatArray(100)).size)
    }
}
