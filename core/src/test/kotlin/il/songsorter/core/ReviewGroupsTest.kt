package il.songsorter.core

import kotlin.test.Test
import kotlin.test.assertEquals

class ReviewGroupsTest {
    private val parser = SongParser(TestData.db)
    private val s = PlanSettings(destRoot = "/sd/Music")

    @Test fun groupsReviewItemsBySingerAndFolder() {
        val tracks = listOf(
            TestData.track("/sd/dl/אלבום א/01 שיר.mp3", dur = 201.0, size = 4_100_000, artist = "Some New Singer"),
            TestData.track("/sd/dl/אלבום א/02 שיר אחר.mp3", dur = 233.0, size = 5_300_000, artist = "Some New Singer"),
            TestData.track("/sd/dl/אלבום ב/01 יחיד.mp3", dur = 187.0, size = 3_700_000, artist = "Some New Singer"),
        )
        val plan = Planner.plan(parser.parseAll(tracks), s)
        val groups = ReviewGroups.of(plan.items)
        assertEquals(1, groups.size, groups.toString())
        assertEquals(2, groups[0].sources.size)
        assertEquals("אלבום א", groups[0].folder)
    }
}
