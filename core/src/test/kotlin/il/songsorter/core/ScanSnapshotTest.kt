package il.songsorter.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ScanSnapshotTest {
    private val snap = ScanSnapshot(
        savedAt = 1_000_000L, sources = listOf("/a", "/b"),
        tracks = listOf(TestData.track("/a/x.mp3", artist = "מרדכי בן דוד")),
        overrides = mapOf("/a/x.mp3" to listOf("מרדכי בן דוד")), approvals = setOf("/a/x.mp3"), rejections = setOf("/a/y.mp3"), titles = mapOf("/a/x.mp3" to "שם"),
    )

    @Test fun jsonRoundTrip() {
        assertEquals(snap, ScanSnapshot.fromJson(snap.toJson()))
    }

    @Test fun freshOnlyWithinAnHour() {
        assertTrue(snap.isFresh(snap.savedAt + ScanSnapshot.MAX_AGE_MS - 1))
        assertFalse(snap.isFresh(snap.savedAt + ScanSnapshot.MAX_AGE_MS + 1))
        assertFalse(snap.isFresh(snap.savedAt - 1), "clock moved back")
    }

    @Test fun matchesOnlySameSources() {
        assertTrue(snap.matches(listOf("/a", "/b")))
        assertFalse(snap.matches(listOf("/a")))
        assertFalse(snap.matches(listOf("/b", "/a", "/c")))
    }

    @Test fun garbageIsNull() {
        assertNull(ScanSnapshot.fromJson("not json"))
        assertNull(ScanSnapshot.fromJson(""))
    }
}
