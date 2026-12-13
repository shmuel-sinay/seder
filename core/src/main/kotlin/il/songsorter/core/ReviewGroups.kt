package il.songsorter.core

/** קבוצת קבצים "לבדיקה" עם אותו זמר מוצע ואותה תיקיית מקור: מאפשרת לאשר אלבום שלם בלחיצה אחת. */
data class ReviewGroup(val singer: String, val folder: String, val sources: List<String>)

object ReviewGroups {
    /** קבוצות של שני קבצים לפחות, מהגדולה לקטנה. קבצים בלי יעד (לא ניתנים להעברה) לא נכללים. */
    fun of(items: List<PlanItem>): List<ReviewGroup> =
        items.filter { it.bucket == Bucket.REVIEW && it.targetPath != null && it.parsed.singers.isNotEmpty() }
            .groupBy { it.parsed.singers.first() to it.parsed.track.folderName }
            .filter { it.value.size >= 2 }
            .map { (k, v) -> ReviewGroup(k.first, k.second, v.map { it.source }) }
            .sortedByDescending { it.sources.size }
}
