package il.songsorter.core

import java.io.File
import java.nio.file.Files
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

// רעיונות שנלקחו מ-figchevron/SongSorter (MIT) ונבנו מחדש בליבה, עם יומן וביטול.

private val portParser = SongParser(TestData.db)
private fun tmpDir(): File = Files.createTempDirectory("songsorter").toFile()
private fun touch(f: File, text: String = "x") { f.parentFile.mkdirs(); f.writeText(text) }
private fun File.p() = path.replace('\\', '/')

class StopTest {
    @Test fun stopHalfwayKeepsJournalAndRollbackRestores() {
        val root = tmpDir()
        val a = File(root, "dl/מרדכי בן דוד - ברכה.mp3").also { touch(it, "A") }
        val b = File(root, "dl/מרדכי בן דוד - רחם.mp3").also { touch(it, "B") }
        val c = File(root, "dl/יעקב שוואקי - אבינו.mp3").also { touch(it, "C") }
        val plan = Planner.plan(portParser.parseAll(listOf(a, b, c).map { TestData.track(it.p(), size = it.length()) }), PlanSettings(destRoot = File(root, "Music").p()))
        var calls = 0
        val res = Executor(JvmFileOps()).apply(plan, shouldStop = { calls++ >= 1 })
        assertTrue(res.stopped)
        assertEquals(1, res.moved)
        assertEquals(2, listOf(a, b, c).count { it.exists() })
        val back = Executor(JvmFileOps()).rollback(res.journal)
        assertEquals(emptyList<String>(), back.skipped)
        assertTrue(listOf(a, b, c).all { it.exists() })
        root.deleteRecursively()
    }

    @Test fun notStoppedByDefault() {
        val root = tmpDir()
        val a = File(root, "dl/מרדכי בן דוד - ברכה.mp3").also { touch(it) }
        val plan = Planner.plan(portParser.parseAll(listOf(TestData.track(a.p()))), PlanSettings(destRoot = File(root, "Music").p()))
        val res = Executor(JvmFileOps()).apply(plan)
        assertFalse(res.stopped)
        assertEquals(1, res.moved)
        root.deleteRecursively()
    }
}

class NotDuplicatesTest {
    private val a = TestData.track("/sd/x/מרדכי בן דוד - רחם.mp3", dur = 200.0, size = 3_000_000)
    private val b = TestData.track("/sd/y/מרדכי בן דוד - רחם.mp3", dur = 201.0, size = 8_000_000)

    @Test fun markedPairIsNotReportedAgain() {
        val parsed = portParser.parseAll(listOf(a, b))
        assertEquals(1, Deduper.find(parsed).size)
        val marks = setOf(NotDuplicates.pairKey(a, b))
        assertTrue(Deduper.find(parsed, marks).isEmpty())
        val plan = Planner.plan(parsed, PlanSettings(destRoot = "/sd/Music"), notDuplicates = marks)
        assertEquals(0, plan.count(Bucket.DUPLICATE))
    }

    @Test fun keySurvivesMoveAndRename() {
        val moved = a.copy(path = "/sd/Music/מ/מרדכי בן דוד/רחם.mp3")
        assertEquals(NotDuplicates.pairKey(a, b), NotDuplicates.pairKey(b, moved))
    }

    @Test fun storeRoundTrip() {
        val s = NotDuplicates.fromJson(NotDuplicates.toJson(setOf("1|2", "3|4")))
        assertEquals(setOf("1|2", "3|4"), s)
        assertTrue(NotDuplicates.fromJson("not json").isEmpty())
    }
}

class AcousticCacheTest {
    @Test fun keyDependsOnSizeAndTime() {
        assertTrue(AcousticCache.key("/a.mp3", 10, 1) != AcousticCache.key("/a.mp3", 11, 1))
        assertTrue(AcousticCache.key("/a.mp3", 10, 1) != AcousticCache.key("/a.mp3", 10, 2))
    }

    @Test fun roundTripAndCap() {
        val c = AcousticCache(maxEntries = 2)
        c.put("k1", AcousticEntry(signature = listOf(1f, 2f), bpm = 120.0, energy = 0.3))
        c.put("k2", AcousticEntry(failed = true))
        c.put("k3", AcousticEntry(bpm = 90.0, energy = 0.1))
        val back = AcousticCache.fromJson(c.toJson(), maxEntries = 2)
        assertNull(back.get("k1"), "הישן ביותר יוצא כשעוברים את התקרה")
        assertTrue(back.get("k2")!!.failed)
        assertEquals(90.0, back.get("k3")!!.bpm)
        assertEquals(2, back.size)
    }

    @Test fun badJsonGivesEmptyCache() {
        assertEquals(0, AcousticCache.fromJson("{oops").size)
    }
}

class WriteProbeTest {
    @Test fun writableDirAndMissingSubdir() {
        val root = tmpDir()
        assertTrue(WriteProbe.canWrite(root.p()))
        assertTrue(WriteProbe.canWrite(File(root, "new/deep").p()))
        assertFalse(File(root, "new").exists(), "הבדיקה לא משאירה תיקיות")
        assertEquals(0, root.listFiles()!!.size, "הבדיקה לא משאירה קבצים")
        root.deleteRecursively()
    }

    @Test fun readOnlyDirFails() {
        val root = tmpDir()
        root.setWritable(false)
        if (!root.canWrite()) assertFalse(WriteProbe.canWrite(root.p()))
        root.setWritable(true); root.deleteRecursively()
    }
}

class ReviewSamplesTest {
    private fun item(id: Int, conf: Double) = PlanItem(
        id, ParsedTrack(TestData.track("/sd/x/$id.mp3"), listOf("מרדכי בן דוד"), "$id", null, conf, Kind.SONG, emptyList()),Bucket.REVIEW, "/sd/M/$id.mp3", emptyList(), false,
    )

    @Test fun smallGroupShowsAll() {
        val items = listOf(item(1, 0.6), item(2, 0.7))
        val g = ReviewGroup("מרדכי בן דוד", "x", items.map { it.source })
        assertEquals(2, ReviewSamples.pick(g, items).size)
    }

    @Test fun largeGroupShowsThreeIncludingWeakest() {
        val items = (1..10).map { item(it, 0.5 + it / 100.0) }
        val g = ReviewGroup("מרדכי בן דוד", "x", items.map { it.source })
        val s = ReviewSamples.pick(g, items, Random(1))
        assertEquals(3, s.size)
        assertEquals(3, s.map { it.source }.distinct().size)
        assertEquals(items.first().source, s.first().source, "הקובץ עם הוודאות הנמוכה ביותר תמיד במדגם")
    }

    @Test fun verdict() {
        assertEquals(ReviewSamples.Verdict.APPROVE_ALL, ReviewSamples.verdict(listOf(true, true, true)))
        assertEquals(ReviewSamples.Verdict.FULL_REVIEW, ReviewSamples.verdict(listOf(true, false, true)))
    }
}

class SeparatorsAndNoiseTest {
    @Test fun hebrewFeaturingWords() {
        for (w in listOf("בהשתתפות", "בליווי")) {
            val p = portParser.parse(TestData.track("/m/מרדכי בן דוד $w יעקב שוואקי - ברכה.mp3"))
            assertEquals(listOf("מרדכי בן דוד", "יעקב שוואקי"), p.singers, w)
            assertEquals("ברכה", p.title, w)
        }
    }

    @Test fun channelNamesAreNoise() {
        assertEquals("מרדכי בן דוד - ברכה", NoiseRules.strip("מרדכי בן דוד - ברכה - קול חי"))
        assertEquals("ברכה", NoiseRules.strip("ברכה (כיכר השבת)"))
        assertEquals("ברכה", NoiseRules.strip("ברכה [JDN]"))
        assertEquals("ברכה", NoiseRules.strip("ברכה (mostlymusic)"))
    }

    @Test fun riskyWordsStayInTitles() {
        assertEquals("שיר חתונה", NoiseRules.strip("שיר חתונה"))
        assertEquals("ברכה - גאולה", NoiseRules.strip("ברכה - גאולה"))
    }
}

class ConsolidateTest {
    @Test fun mergesAliasFolderIntoCanonical() {
        val root = tmpDir()
        val music = File(root, "Music")
        touch(File(music, "א/אברהם פריד/שיר1.mp3"), "1")
        touch(File(music, "א/אבריימל פריד/שיר2.mp3"), "2")
        touch(File(music, "א/אבריימל פריד/אלבום/שיר3.mp3"), "3")
        touch(File(music, "א/אבריימל פריד/שיר1.mp3"), "dup-name")
        touch(File(music, "י/יעקב שוואקי/שיר.mp3"), "4")
        val fs = JvmFileOps()
        val moves = Consolidator.plan(music.p(), fs, TestData.db)
        assertEquals(3, moves.size)
        assertTrue(moves.all { it.to.startsWith(File(music, "א/אברהם פריד").p() + "/") })

        val j = Executor(fs).moveAll(moves)
        assertEquals("2", File(music, "א/אברהם פריד/שיר2.mp3").readText())
        assertEquals("3", File(music, "א/אברהם פריד/אלבום/שיר3.mp3").readText())
        assertEquals("dup-name", File(music, "א/אברהם פריד/שיר1 (2).mp3").readText())
        assertEquals("1", File(music, "א/אברהם פריד/שיר1.mp3").readText())
        assertFalse(File(music, "א/אבריימל פריד").exists(), "התיקייה שהתרוקנה נמחקת")
        assertTrue(File(music, "י/יעקב שוואקי/שיר.mp3").exists())

        val back = Executor(fs).rollback(j)
        assertEquals(emptyList<String>(), back.skipped)
        assertEquals("2", File(music, "א/אבריימל פריד/שיר2.mp3").readText())
        assertEquals("dup-name", File(music, "א/אבריימל פריד/שיר1.mp3").readText())
        assertEquals("1", File(music, "א/אברהם פריד/שיר1.mp3").readText())
        root.deleteRecursively()
    }

    @Test fun singleAliasFolderIsLeftAlone() {
        val root = tmpDir()
        touch(File(root, "Music/מבד/שיר.mp3"))
        assertTrue(Consolidator.plan(File(root, "Music").p(), JvmFileOps(), TestData.db).isEmpty())
        root.deleteRecursively()
    }

    @Test fun reviewOnlySingersAreNotMerged() {
        val db = TestData.db.copy().also { it.addReviewCsv("ממממ,זמר בדיקה\nזמר בדיקה,זמר בדיקה") }
        val root = tmpDir()
        touch(File(root, "Music/ממממ/a.mp3")); touch(File(root, "Music/זמר בדיקה/b.mp3"))
        assertTrue(Consolidator.plan(File(root, "Music").p(), JvmFileOps(), db).isEmpty())
        assertNotNull(db.lookup("ממממ"))
        root.deleteRecursively()
    }
}
