package il.songsorter.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CommunityPackTest {
    private fun bytes(s: String) = s.toByteArray(Charsets.UTF_8)
    private fun verified() = SingerDb.fromCsv("מרדכי בן דוד,מרדכי בן דוד\nמבד,מרדכי בן דוד\n")

    @Test fun parsesTheServerFormatAndIgnoresCorrections() {
        val json = """{"schema":1,"appVersion":"server","newSingers":["אוראל בלס"],"aliases":[{"alias":"א. בלס","singer":"אוראל בלס"}],"corrections":[{"fileText":"x","singer":"מרדכי בן דוד"}],"extra":5}"""
        val c = CommunityPacks.parse(bytes(json))
        val p = assertNotNull(c.pack, c.error)
        assertEquals(listOf("אוראל בלס"), p.newSingers)
        assertEquals(listOf(AliasEntry("א. בלס", "אוראל בלס")), p.aliases)
        assertTrue(p.corrections.isEmpty())
    }

    @Test fun rejectsWholePackWhenTooLargeOrTooManyOrWrongSchemaOrBroken() {
        assertNull(CommunityPacks.parse(ByteArray(CommunityPacks.MAX_BYTES + 1) { ' '.code.toByte() }).pack)
        val many = (1..CommunityPacks.MAX_ENTRIES + 1).joinToString(",") { "\"זמר מספר $it\"" }
        assertNull(CommunityPacks.parse(bytes("""{"schema":1,"newSingers":[$many]}""")).pack)
        assertNull(CommunityPacks.parse(bytes("""{"schema":2,"newSingers":["אוראל בלס"]}""")).pack)
        assertNull(CommunityPacks.parse(bytes("<html>oops</html>")).pack)
        assertNull(CommunityPacks.parse(bytes("""{"schema":1,"newSingers":"not a list"}""")).pack)
        assertNull(CommunityPacks.parse(byteArrayOf(0xC3.toByte(), 0x28)).pack)
    }

    @Test fun dropsSuspiciousNamesOneByOne() {
        val bad = listOf("../../etc", "http://x.y", "a@b", "אבג‮דה", "שם\u0000זמר", "12345", "שיר", "<script>", "a,b",
            "מילה ".repeat(6).trim(), "א".repeat(CommunityPacks.MAX_NAME + 1))
        val json = """{"schema":1,"newSingers":[${(bad + "אוראל בלס").joinToString(",") { "\"" + it.replace("\u0000", "\\u0000") + "\"" }}]}"""
        val c = CommunityPacks.parse(bytes(json))
        assertEquals(listOf("אוראל בלס"), c.pack!!.newSingers)
        assertEquals(bad.size, c.dropped)
    }

    @Test fun keepsNormalNames() {
        for (n in listOf("מרדכי בן דוד", "ר. אברהם", "צ'אנה רוזן", "Mordechai Ben David", "ישי ריבו", "אברהם פריד"))
            assertEquals(n, CommunityPacks.cleanName(n), n)
    }

    @Test fun neverOverridesOrAttachesToVerifiedSinger() {
        val db = verified()
        val pack = ContributionPack(newSingers = listOf("מרדכי בן דוד", "אוראל בלס"),
            aliases = listOf(AliasEntry("מבד", "אוראל בלס"), AliasEntry("שירים חדשים", "מרדכי בן דוד"), AliasEntry("א. בלס", "אוראל בלס")))
        val r = CommunityPacks.apply(db, pack)
        assertEquals(1, r.singers); assertEquals(1, r.aliases); assertEquals(3, r.skipped)
        assertEquals("מרדכי בן דוד", db.lookup("מבד"))
        assertNull(db.lookup("שירים חדשים"))
        assertFalse(db.isReviewOnly("מרדכי בן דוד"))
        assertTrue(db.isReviewOnly("אוראל בלס"))
        assertEquals("אוראל בלס", db.lookup("א. בלס"))
    }

    @Test fun communitySingerIsAlwaysForReviewAndNeverDisplacesVerified() {
        val db = verified()
        CommunityPacks.apply(db, ContributionPack(newSingers = listOf("אוראל בלס", "ניגון מיוחד")))
        val r = SongParser(db).parse(TestData.track("/m/אוראל בלס - שיר.mp3"))
        assertEquals(listOf("אוראל בלס"), r.singers)
        assertTrue(r.confidence <= 0.7, r.confidence.toString())
        val r2 = SongParser(db).parse(TestData.track("/m/מרדכי בן דוד - ניגון מיוחד.mp3"))
        assertEquals(listOf("מרדכי בן דוד"), r2.singers)
        assertFalse(db.isFirstName("ניגון"))
    }

    @Test fun userConfirmationPromotesCommunitySinger() {
        val db = verified()
        CommunityPacks.apply(db, ContributionPack(newSingers = listOf("אוראל בלס")))
        db.addSinger("אוראל בלס")
        assertFalse(db.isReviewOnly("אוראל בלס"))
    }
}
