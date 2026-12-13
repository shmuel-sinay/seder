package il.songsorter.core

import java.io.File
import java.nio.file.Files
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

private val parser = SongParser(TestData.db)
private fun parseAll(vararg t: TrackInfo) = parser.parseAll(t.toList())

class PlannerTest {
    private val s = PlanSettings(destRoot = "/sd/Music")

    @Test fun singlesGoToLetterSingerFolders() {
        val plan = Planner.plan(parseAll(TestData.track("/sd/dl/מרדכי בן דוד - ברכה.mp3")), s)
        val item = plan.items.single()
        assertEquals(Bucket.READY, item.bucket)
        assertEquals("/sd/Music/מ/מרדכי בן דוד/ברכה.mp3", item.targetPath)
        assertTrue(item.approved)
    }

    @Test fun lowConfidenceGoesToReviewAndIsNotApproved() {
        val plan = Planner.plan(parseAll(TestData.track("/sd/dl/song.mp3", artist = "Some New Singer")), s)
        val item = plan.items.single()
        assertEquals(Bucket.REVIEW, item.bucket)
        assertFalse(item.approved)
        assertTrue(plan.toMove.isEmpty())
    }

    @Test fun manualApprovalMovesReviewItem() {
        val path = "/sd/dl/song.mp3"
        val plan = Planner.plan(parseAll(TestData.track(path, artist = "Some New Singer")), s, approvals = setOf(path))
        assertEquals(1, plan.toMove.size)
    }

    @Test fun unknownStaysInPlaceByDefault() {
        val plan = Planner.plan(parseAll(TestData.track("/sd/dl/track07.mp3")), s)
        val item = plan.items.single()
        assertEquals(Bucket.UNKNOWN, item.bucket)
        assertTrue(item.inPlace)
    }

    @Test fun unknownCanGoToUnsortedFolder() {
        val plan = Planner.plan(parseAll(TestData.track("/sd/dl/track07.mp3")), s.copy(unknown = UnknownPolicy.MOVE_TO_FOLDER))
        assertEquals("/sd/Music/לא מסודר/track07.mp3", plan.items.single().targetPath)
    }

    @Test fun lengthSeparation() {
        val plan = Planner.plan(parseAll(
            TestData.track("/sd/dl/a.mp3", dur = 20.0),
            TestData.track("/sd/dl/b.mp3", dur = 1800.0),
        ), s)
        val targets = plan.items.map { it.targetPath }.toSet()
        assertTrue("/sd/Music/רינגטונים והתראות/a.mp3" in targets)
        assertTrue("/sd/Music/מחרוזות ושיעורים/b.mp3" in targets)
    }

    @Test fun duetPrimaryPlusPlaylist() {
        val plan = Planner.plan(parseAll(TestData.track("/sd/dl/אברהם פריד ויעקב שוואקי - הוא יתברך.mp3")), s)
        assertEquals("/sd/Music/א/אברהם פריד/הוא יתברך.mp3", plan.items.single().targetPath)
        val pl = plan.playlists.single()
        assertEquals("/sd/Music/י/יעקב שוואקי/דואטים.m3u8", pl.path)
        assertEquals(listOf("../../א/אברהם פריד/הוא יתברך.mp3"), pl.lines)
    }

    @Test fun duetFolderPolicy() {
        val plan = Planner.plan(parseAll(TestData.track("/sd/dl/אברהם פריד ויעקב שוואקי - הוא יתברך.mp3")), s.copy(duets = DuetPolicy.FOLDER))
        assertEquals("/sd/Music/דואטים/אברהם פריד ויעקב שוואקי/הוא יתברך.mp3", plan.items.single().targetPath)
        assertTrue(plan.playlists.isEmpty())
    }

    @Test fun duetCopyAll() {
        val plan = Planner.plan(parseAll(TestData.track("/sd/dl/אברהם פריד ויעקב שוואקי - הוא יתברך.mp3")), s.copy(duets = DuetPolicy.COPY_ALL))
        val item = plan.items.single()
        assertEquals(listOf("/sd/Music/י/יעקב שוואקי/הוא יתברך.mp3"), item.extraCopies)
    }

    @Test fun nameCollisionGetsSuffix() {
        val plan = Planner.plan(parseAll(
            TestData.track("/sd/a/מרדכי בן דוד - ברכה.mp3", dur = 200.0),
            TestData.track("/sd/b/מרדכי בן דוד - ברכה.mp3", dur = 320.0), // גרסה אחרת, לא כפילות
        ), s)
        val targets = plan.items.mapNotNull { it.targetPath }.sorted()
        assertEquals(2, targets.toSet().size, "targets=$targets")
    }

    @Test fun albumFoldersKeptWhenEnoughTracks() {
        val tracks = (1..5).map { TestData.track("/sd/dl/album1/0$it.mp3", artist = "מרדכי בן דוד", title = "שיר $it", album = "אלבום א").copy(tagTrack = it) }
        val plan = Planner.plan(parser.parseAll(tracks), s)
        val t = plan.items.first { it.parsed.track.tagTrack == 2 }.targetPath
        assertEquals("/sd/Music/מ/מרדכי בן דוד/אלבום א/02 שיר 2.mp3", t)
    }

    @Test fun twoTracksDoNotMakeAnAlbum() {
        val tracks = (1..2).map { TestData.track("/sd/dl/x/0$it.mp3", artist = "מרדכי בן דוד", title = "שיר $it", album = "אלבום א") }
        val plan = Planner.plan(parser.parseAll(tracks), s)
        assertTrue(plan.items.all { it.targetPath!!.count { c -> c == '/' } == 5 }, plan.items.map { it.targetPath }.toString())
    }

    @Test fun fatIllegalCharsRemoved() {
        val plan = Planner.plan(parseAll(TestData.track("/sd/dl/מרדכי בן דוד - מה? כן: לא.mp3")), s)
        val name = plan.items.single().targetPath!!.substringAfterLast('/')
        assertFalse(name.any { it in "?:*<>|\"" }, name)
    }
}

class DedupeTest {
    private val s = PlanSettings(destRoot = "/sd/Music")

    @Test fun sameSongDifferentNamesIsDuplicateAndBetterQualityKept() {
        val a = TestData.track("/sd/x/מרדכי בן דוד - רחם.mp3", dur = 200.0, br = 128, size = 3_000_000)
        val b = TestData.track("/sd/y/04_רחם_(חדש) - מרדכי בן דוד.mp3", dur = 201.0, br = 320, size = 8_000_000)
        val groups = Deduper.find(parseAll(a, b))
        assertEquals(1, groups.size)
        assertEquals(b.path, groups[0].keeper.track.path)
        assertTrue(groups[0].sure)
        val plan = Planner.plan(parseAll(a, b), s)
        val dup = plan.items.first { it.bucket == Bucket.DUPLICATE }
        assertEquals(a.path, dup.source)
        assertTrue(dup.targetPath!!.startsWith("/sd/Music/כפילויות לבדיקה/"))
    }

    @Test fun sameTitleDifferentDurationIsNotDuplicate() {
        val a = TestData.track("/sd/x/מרדכי בן דוד - רחם.mp3", dur = 200.0)
        val b = TestData.track("/sd/y/מרדכי בן דוד - רחם.mp3", dur = 400.0)
        assertTrue(Deduper.find(parseAll(a, b)).isEmpty())
    }

    @Test fun losslessBeatsMp3() {
        val a = TestData.track("/sd/x/מרדכי בן דוד - רחם.mp3", dur = 200.0, br = 320)
        val b = TestData.track("/sd/y/מרדכי בן דוד - רחם.flac", dur = 200.0, br = 900, size = 30_000_000)
        assertEquals(b.path, Deduper.find(parseAll(a, b)).single().keeper.track.path)
    }

    @Test fun unknownSingerSameTitleNeedsKnownDuration() {
        val a = TestData.track("/sd/x/שיר.mp3", dur = null)
        val b = TestData.track("/sd/y/שיר.mp3", dur = null)
        assertTrue(Deduper.find(parseAll(a, b)).isEmpty())
    }
}

class ExclusionsTest {
    private val ex = Exclusions(setOf("/sd/Private"))
    @Test fun defaultsAndUserList() {
        assertTrue(ex.isExcludedPath("/storage/emulated/0/Recordings/Call/x.mp3"))
        assertTrue(ex.isExcludedPath("/storage/emulated/0/WhatsApp/Media/WhatsApp Voice Notes/a.opus"))
        assertTrue(ex.isExcludedPath("/sd/Private/song.mp3"))
        assertFalse(ex.isExcludedPath("/storage/emulated/0/Music/song.mp3"))
        assertFalse(ex.isExcludedPath("/storage/1234-ABCD/שירים/song.mp3"))
    }
}

class ExecutorTest {
    private fun tmp(): File = Files.createTempDirectory("songsorter").toFile()

    private fun touch(f: File, text: String = "x") { f.parentFile.mkdirs(); f.writeText(text) }

    @Test fun applyThenRollbackRestoresEverything() {
        val root = tmp()
        val src = File(root, "dl/מרדכי בן דוד - ברכה.mp3").also { touch(it, "AAA") }
        val duet = File(root, "dl/אברהם פריד ויעקב שוואקי - הוא יתברך.mp3").also { touch(it, "BBB") }
        val tracks = listOf(src, duet).map { TestData.track(it.path.replace('\\', '/'), size = it.length()) }
        val plan = Planner.plan(parser.parseAll(tracks), PlanSettings(destRoot = File(root, "Music").path.replace('\\', '/')))
        val res = Executor(JvmFileOps()).apply(plan)
        assertEquals(emptyList<String>(), res.failures)
        assertEquals(2, res.moved)
        assertFalse(src.exists()); assertFalse(duet.exists())
        assertTrue(File(root, "Music/מ/מרדכי בן דוד/ברכה.mp3").readText() == "AAA")
        assertTrue(File(root, "Music/י/יעקב שוואקי/דואטים.m3u8").readText().contains("הוא יתברך.mp3"))

        val back = Executor(JvmFileOps()).rollback(Journal.fromJson(res.journal.toJson()))
        assertEquals(emptyList<String>(), back.skipped)
        assertEquals("AAA", src.readText()); assertEquals("BBB", duet.readText())
        assertFalse(File(root, "Music").exists(), "תיקיות שנוצרו צריכות להימחק")
        root.deleteRecursively()
    }

    @Test fun existingTargetIsNeverOverwritten() {
        val root = tmp()
        val src = File(root, "dl/מרדכי בן דוד - ברכה.mp3").also { touch(it, "NEW") }
        val existing = File(root, "Music/מ/מרדכי בן דוד/ברכה.mp3").also { touch(it, "OLD") }
        val plan = Planner.plan(parseAll(TestData.track(src.path.replace('\\', '/'))), PlanSettings(destRoot = File(root, "Music").path.replace('\\', '/')))
        val res = Executor(JvmFileOps()).apply(plan)
        assertEquals("OLD", existing.readText())
        assertEquals("NEW", File(root, "Music/מ/מרדכי בן דוד/ברכה (2).mp3").readText())
        assertEquals(0, res.failures.size)
        root.deleteRecursively()
    }

    @Test fun rollbackSkipsWhenUserRecreatedSource() {
        val root = tmp()
        val src = File(root, "dl/מרדכי בן דוד - ברכה.mp3").also { touch(it, "AAA") }
        val plan = Planner.plan(parseAll(TestData.track(src.path.replace('\\', '/'))), PlanSettings(destRoot = File(root, "Music").path.replace('\\', '/')))
        val res = Executor(JvmFileOps()).apply(plan)
        touch(src, "someone else")
        val back = Executor(JvmFileOps()).rollback(res.journal)
        assertEquals(1, back.skipped.size)
        assertEquals("someone else", src.readText())
        root.deleteRecursively()
    }

    @Test fun unapprovedItemsAreNotTouched() {
        val root = tmp()
        val src = File(root, "dl/song.mp3").also { touch(it) }
        val plan = Planner.plan(parseAll(TestData.track(src.path.replace('\\', '/'), artist = "Some New Singer")), PlanSettings(destRoot = File(root, "Music").path.replace('\\', '/')))
        val res = Executor(JvmFileOps()).apply(plan)
        assertEquals(0, res.moved)
        assertTrue(src.exists())
        root.deleteRecursively()
    }
}

class Id3Test {
    private fun syncsafe(n: Int) = byteArrayOf(((n shr 21) and 0x7F).toByte(), ((n shr 14) and 0x7F).toByte(), ((n shr 7) and 0x7F).toByte(), (n and 0x7F).toByte())
    private fun frame23(id: String, enc: Int, text: ByteArray): ByteArray {
        val data = byteArrayOf(enc.toByte()) + text
        return id.toByteArray() + byteArrayOf((data.size ushr 24).toByte(), (data.size ushr 16).toByte(), (data.size ushr 8).toByte(), data.size.toByte(), 0, 0) + data
    }
    private fun tag23(vararg frames: ByteArray): ByteArray {
        val body = frames.fold(ByteArray(0)) { a, b -> a + b }
        return "ID3".toByteArray() + byteArrayOf(3, 0, 0) + syncsafe(body.size) + body
    }
    /** פריים MPEG1 Layer III, 128kbps, 44.1kHz, סטריאו (417 בתים), עם כותרת Xing של 100 פריימים. */
    private fun mp3Audio(frames: Int = 100): ByteArray {
        val hdr = byteArrayOf(0xFF.toByte(), 0xFB.toByte(), 0x90.toByte(), 0x00)
        val first = ByteArray(417)
        System.arraycopy(hdr, 0, first, 0, 4)
        val xingOff = 4 + 32
        System.arraycopy("Xing".toByteArray(), 0, first, xingOff, 4)
        first[xingOff + 7] = 1
        first[xingOff + 8] = (frames ushr 24).toByte(); first[xingOff + 9] = (frames ushr 16).toByte()
        first[xingOff + 10] = (frames ushr 8).toByte(); first[xingOff + 11] = frames.toByte()
        return first + ByteArray(417 * 3)
    }

    private fun write(bytes: ByteArray): File = Files.createTempFile("t", ".mp3").toFile().also { it.writeBytes(bytes); it.deleteOnExit() }

    @Test fun readsUtf16HebrewAndTrackNumber() {
        val f = write(tag23(
            frame23("TIT2", 1, byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + "ברכה".toByteArray(Charsets.UTF_16LE)),
            frame23("TPE1", 1, byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + "מרדכי בן דוד".toByteArray(Charsets.UTF_16LE)),
            frame23("TRCK", 0, "3/12".toByteArray()),
        ) + mp3Audio())
        val t = Id3.read(f)
        assertEquals("ברכה", t.title); assertEquals("מרדכי בן דוד", t.artist); assertEquals(3, t.track)
    }

    @Test fun repairsLegacyCp1255TagText() {
        val raw = "מרדכי בן דוד".toByteArray(charset("windows-1255"))
        val f = write(tag23(frame23("TPE1", 0, raw)) + mp3Audio())
        assertEquals("מרדכי בן דוד", Id3.read(f).artist)
    }

    @Test fun durationFromXingHeader() {
        val f = write(tag23(frame23("TIT2", 3, "x".toByteArray())) + mp3Audio(frames = 100))
        val tags = Id3.read(f)
        val info = Id3.mp3Info(f, tags.tagEnd)
        assertNotNull(info.durationSec)
        assertEquals(100 * 1152 / 44100.0, info.durationSec!!, 0.01)
    }

    @Test fun cbrDurationWithoutXing() {
        val audio = ByteArray(16000 * 10) // 128kbps = 16000 B/s
        System.arraycopy(byteArrayOf(0xFF.toByte(), 0xFB.toByte(), 0x90.toByte(), 0x00), 0, audio, 0, 4)
        val f = write(audio)
        val info = Id3.mp3Info(f, 0)
        assertEquals(10.0, info.durationSec!!, 0.1)
        assertEquals(128, info.bitrateKbps)
    }

    @Test fun writerReplacesTextKeepsOtherFramesAndAudio() {
        val cover = frame23("APIC", 0, ByteArray(500) { 7 })
        val audio = mp3Audio()
        val f = write(tag23(frame23("TPE1", 0, "garbage".toByteArray()), cover) + audio)
        assertTrue(Id3Writer.write(f, TagEdit(artist = "מרדכי בן דוד", title = "ברכה")))
        val t = Id3.read(f)
        assertEquals("מרדכי בן דוד", t.artist); assertEquals("ברכה", t.title)
        val bytes = f.readBytes()
        assertTrue(String(bytes, Charsets.ISO_8859_1).contains("APIC"))
        assertTrue(bytes.copyOfRange(bytes.size - audio.size, bytes.size).contentEquals(audio), "נתוני האודיו חייבים להישאר זהים")
    }

    @Test fun writerAddsTagToFileWithoutOne() {
        val audio = mp3Audio()
        val f = write(audio)
        assertTrue(Id3Writer.write(f, TagEdit(artist = "אברהם פריד")))
        assertEquals("אברהם פריד", Id3.read(f).artist)
        assertTrue(f.readBytes().takeLast(audio.size).toByteArray().contentEquals(audio))
    }

    @Test fun writerRefusesUnsynchronisedTag() {
        val tag = tag23(frame23("TIT2", 3, "x".toByteArray()))
        tag[5] = 0x80.toByte()
        val f = write(tag + mp3Audio())
        val before = f.readBytes()
        assertFalse(Id3Writer.write(f, TagEdit(artist = "א")))
        assertTrue(f.readBytes().contentEquals(before))
    }
}

class BpmTest {
    private fun clickTrack(bpm: Double, seconds: Int, sr: Int = 11025): FloatArray {
        val out = FloatArray(sr * seconds)
        val period = (60.0 / bpm * sr).toInt()
        var pos = 0
        while (pos < out.size) {
            for (i in 0 until 1500) if (pos + i < out.size) out[pos + i] = (sin(2 * PI * 200 * i / sr) * exp(-i / 250.0)).toFloat()
            pos += period
        }
        return out
    }

    @Test fun detects120() { assertEquals(120.0, Bpm.analyze(clickTrack(120.0, 30), 11025).bpm!!, 3.0) }
    @Test fun detects100() { assertEquals(100.0, Bpm.analyze(clickTrack(100.0, 30), 11025).bpm!!, 3.0) }
    @Test fun detects140() { assertEquals(140.0, Bpm.analyze(clickTrack(140.0, 30), 11025).bpm!!, 3.0) }
    @Test fun tooShortReturnsNull() { assertEquals(null, Bpm.analyze(FloatArray(1000), 11025).bpm) }
    @Test fun moods() {
        assertEquals(Mood.RHYTHMIC, Bpm.mood(AudioFeatures(130.0, 0.3)))
        assertEquals(Mood.CALM, Bpm.mood(AudioFeatures(70.0, 0.05)))
    }
}

class ContributionTest {
    @Test fun learningUpdatesLocalDbAndBuildsMinimalPack() {
        val db = SingerDb.fromCsv("מרדכי בן דוד,מרדכי בן דוד\n")
        var store = LearnedStore()
        store = store.learn(db, fileText = "Some New Singer - Song", rawName = "SNS", singer = "זמר חדש")
        assertEquals("זמר חדש", db.lookup("זמר חדש"))
        assertEquals("זמר חדש", db.lookup("SNS"))
        val pack = store.buildPack("1.0")
        assertEquals(listOf("זמר חדש"), pack.newSingers)
        assertEquals(listOf(AliasEntry("SNS", "זמר חדש")), pack.aliases)
        assertFalse(pack.toJson().contains("/"), "החבילה לא אמורה להכיל נתיבים")
        val back = ContributionPack.fromJson(pack.toJson())
        assertEquals(pack, back)
    }

    @Test fun sharedEntriesAreNotSentTwice() {
        val db = SingerDb()
        var store = LearnedStore().learn(db, null, null, "זמר חדש")
        val pack = store.buildPack("1")
        store = store.markShared(pack)
        assertTrue(store.buildPack("1").isEmpty)
    }

    @Test fun onlySelectedEntriesAreIncluded() {
        val db = SingerDb()
        val store = LearnedStore().learn(db, null, null, "זמר א").learn(db, null, null, "זמר ב")
        val pick = store.entries.filter { it.singer == "זמר א" }.toSet()
        assertEquals(listOf("זמר א"), store.buildPack("1", pick).newSingers)
    }

    @Test fun packJsonIdentifiesTheSendingAppForTheSharedServer() {
        assertTrue(ContributionPack(newSingers = listOf("זמר א")).toJson().contains("\"source\": \"seder\""))
    }

    @Test fun packJsonAlwaysIncludesSchemaSoServerCanValidateIt() {
        val json = ContributionPack(appVersion = "1.1.2", newSingers = listOf("זמר א")).toJson()
        assertTrue(json.contains("\"schema\": 1"), json)
    }

    @Test fun offerIsNullWhenNothingPendingAndHasAllPendingOtherwise() {
        val db = SingerDb()
        assertEquals(null, LearnedStore().offer("1"))
        var store = LearnedStore().learn(db, null, null, "זמר א").learn(db, null, null, "זמר ב")
        val offer = store.offer("1")!!
        assertEquals(listOf("זמר א", "זמר ב"), offer.newSingers)
        store = store.markShared(offer)
        assertEquals(null, store.offer("1"))
    }

    @Test fun importPackAddsSingersOffline() {
        val db = SingerDb()
        val n = Packs.apply(db, ContributionPack(newSingers = listOf("זמר ג"), aliases = listOf(AliasEntry("ZG", "זמר ג"))))
        assertTrue(n >= 1)
        assertEquals("זמר ג", db.lookup("ZG"))
    }
}

class TagRoundTripTest {
    private fun mp3(): ByteArray {
        val first = ByteArray(417)
        System.arraycopy(byteArrayOf(0xFF.toByte(), 0xFB.toByte(), 0x90.toByte(), 0x00), 0, first, 0, 4)
        return first + ByteArray(417 * 3)
    }

    @Test fun taggingSkipsWhenTagsAlreadyCorrect() {
        val t = TestData.track("/sd/x/מרדכי בן דוד - ברכה.mp3", artist = "מרדכי בן דוד", title = "ברכה")
        val plan = Planner.plan(parseAll(t), PlanSettings(destRoot = "/sd/Music"))
        assertEquals(null, Tagging.edit(plan.items.single()))
    }

    @Test fun taggingFillsMissingTags() {
        val t = TestData.track("/sd/x/מרדכי בן דוד - ברכה.mp3")
        val plan = Planner.plan(parseAll(t), PlanSettings(destRoot = "/sd/Music"))
        val e = Tagging.edit(plan.items.single())!!
        assertEquals("מרדכי בן דוד", e.artist); assertEquals("ברכה", e.title)
    }

    @Test fun moveWithTagsThenRollbackRestoresBytesExactly() {
        val root = Files.createTempDirectory("songsorter-tag").toFile()
        val src = File(root, "dl/מרדכי בן דוד - ברכה.mp3").also { it.parentFile.mkdirs(); it.writeBytes(mp3()) }
        val original = src.readBytes()
        val plan = Planner.plan(parseAll(TestData.track(src.path.replace('\\', '/'))), PlanSettings(destRoot = File(root, "Music").path.replace('\\', '/')))
        val ex = Executor(JvmFileOps())
        val res = ex.apply(plan, journalId = "t1", tagger = Tagging::edit, tagBackupDir = File(root, "backup").path.replace('\\', '/'))
        assertEquals(emptyList<String>(), res.failures)
        val target = File(root, "Music/מ/מרדכי בן דוד/ברכה.mp3")
        assertEquals("מרדכי בן דוד", Id3.read(target).artist)
        assertTrue(res.journal.ops.any { it.type == OpType.TAG })

        val back = ex.rollback(res.journal)
        assertEquals(emptyList<String>(), back.skipped)
        assertTrue(src.readBytes().contentEquals(original), "אחרי שחזור הקובץ חייב להיות זהה בייט-לבייט למקור")
        root.deleteRecursively()
    }

    @Test fun journalLinesRoundTrip() {
        val op = JournalOp(OpType.MOVE, "/a/b.mp3", "/c/d.mp3")
        assertEquals(op, JournalOp.fromJsonLine(op.toJsonLine()))
    }
}
