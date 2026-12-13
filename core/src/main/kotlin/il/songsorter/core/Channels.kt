package il.songsorter.core

/**
 * מילים שמזהות סוג של "שם ערוץ" בקבצים שהורדו מיוטיוב (שם הערוץ הוא התיקייה, והוא חוזר בתחילת כל קובץ):
 * חברת הפקה (לא זמר), שם כללי (לא זמר), וסימוני "הערוץ הרשמי" (הערוץ הוא הזמר עצמו).
 */
object ChannelWords {
    val label = setOf(
        "הפקות", "הפקת", "productions", "production", "records", "record", "recordings", "studios", "studio", "media",
        "entertainment", "music", "מיוזיק", "רקורדס", "מדיה", "תקליטים", "הוצאה", "network", "tv", "פרודקשן", "פרודקשנס",
    )
    val generic = setOf(
        "מוזיקה", "שיר", "שירים", "ישראלית", "ישראלי", "ישראליים", "עברי", "עברית", "קלאסיקה", "classics", "classic", "israeli",
        "songs", "hits", "להיטים", "אמני", "אוסף", "אוספים", "mix", "playlist", "רשימת", "קטעים", "הקלטות", "שיעורים", "חיבת", "הפיוט",
    )
    val officialWords = setOf("הערוץ", "הרשמי", "official", "channel", "vevo", "topic", "hd")

    /** "ילד הפלא בניה גרנות": התואר מעיד שמה שאחריו שם זמר, והוא לא חלק מהשם. */
    val epithet = Regex("""^(?:ה?ילד הפלא|הזמר|החזן|הכנר|המלחין)\s+""")

    private val word = Regex("""[\p{L}\p{N}]+""")

    fun words(s: String): List<String> = word.findAll(s).map { it.value }.toList()

    /** חלק שכולו מילות הפקה/ערוץ ("Productions", "הערוץ הרשמי") אינו שם זמר ואינו כותרת. */
    fun isLabelPart(p: String): Boolean {
        val w = words(p).map { it.lowercase() }
        return w.isNotEmpty() && w.all { it in label || it in officialWords }
    }
}
