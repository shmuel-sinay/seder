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

/**
 * מדגם לבדיקה מהירה של קבוצה: עד 3 קבצים, תמיד כולל את הקובץ עם הוודאות הנמוכה ביותר (שם הכי סביר שתהיה טעות),
 * ועוד שניים אקראיים. אם כל המדגם נכון מאשרים את כל הקבוצה; אם אחד שגוי, כל הקבוצה נבדקת אחד אחד.
 * הרעיון (מדגם מכל קבוצה) מ-figchevron/SongSorter.
 */
object ReviewSamples {
    enum class Verdict { APPROVE_ALL, FULL_REVIEW }

    fun pick(group: ReviewGroup, items: List<PlanItem>, random: kotlin.random.Random = kotlin.random.Random.Default, size: Int = 3): List<PlanItem> {
        val members = group.sources.toSet()
        val inGroup = items.filter { it.source in members }.sortedWith(compareBy<PlanItem> { it.parsed.confidence }.thenBy { it.source })
        if (inGroup.size <= size) return inGroup
        return listOf(inGroup.first()) + inGroup.drop(1).shuffled(random).take(size - 1)
    }

    fun verdict(sampleOk: List<Boolean>): Verdict = if (sampleOk.isNotEmpty() && sampleOk.all { it }) Verdict.APPROVE_ALL else Verdict.FULL_REVIEW
}
