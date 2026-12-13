package il.songsorter.core

/** שיעורי תורה, הרצאות והקלטות אישיות אינם שירים: מזהים אותם לפי הנתיב, שם הקובץ ותאריך עברי, ולא מנסים לשייך אותם לזמר. */
object NonMusic {
    private val lecturePath = Regex("""(?i)(שיעורים|שיעור|הרצאות|הרצאה|חבורות|חבורה|פרשת|דף יומי|גמרא|קול הלשון|kol ?halashon|shiur|torah class)""")
    private val lectureWord = Regex("""(שיעור|חבורה|פרשת|שיחה|הלכה יומית|הלכות|מסכת|דף יומי|פרק [א-ת]|ברכת הכל)""")
    private val hebrewYear = Regex("""(?<![א-ת])ת[שר][א-ת]{1,2}(?![א-ת])""")
    private val hebrewDate = Regex("""[א-ת]{1,2}['״"׳]\s*(?:אב|אדר|אייר|ניסן|סיון|תמוז|אלול|תשרי|חשון|חשוון|כסלו|טבת|שבט)""")
    private val rabbiAcronym = Regex("""(?<![א-ת])הגר["״'׳]*[א-ת]""")
    private val rabbiBlessing = Regex("""(?<![א-ת])(?:זצ["״'׳]*ל|זצוק["״'׳]*ל|שליט["״'׳]*א|ז["״'׳]ל|הי["״'׳]*ד)(?![א-ת])|(?<![א-ת])(?:הגאון|האדמו["״']ר|הרה["״']ג|הגה["״']צ)(?![א-ת])""")
    private val kolHalashonName = Regex("""(?i)קול[ -]?הלשון|kol ?halashon""")
    private val kolHalashonId = Regex("""-\d{6,8}$""")
    private val timestampName = Regex("""^\s*(?:\d{4}[-_.]\d{2}[-_.]\d{2}[ _T-]+\d{2}[.\-:]\d{2}|(?:AUD|PTT|VN|REC|VOICE|IMG|VID)[-_ ]?\d)""", RegexOption.IGNORE_CASE)

    fun isRecording(stem: String) = timestampName.containsMatchIn(stem)

    /** ציון "נראה כשיעור": 3 ומעלה = שיעור. */
    fun lectureScore(path: String, stem: String, durationSec: Double?, tagArtist: String?): Int {
        var score = 0
        if (kolHalashonName.containsMatchIn(path)) score += 5
        if (lecturePath.containsMatchIn(path.substringBeforeLast('/'))) score += 3
        if (lectureWord.containsMatchIn(stem)) score += 2
        if (hebrewYear.containsMatchIn(stem) || hebrewDate.containsMatchIn(stem)) score += 2
        if (rabbiAcronym.containsMatchIn(stem)) score += 3
        if (rabbiBlessing.containsMatchIn(path)) score += 2
        if (kolHalashonId.containsMatchIn(stem)) score += 2
        if (Regex("""(?<![א-ת])הרב(?![א-ת])""").containsMatchIn(path) || tagArtist?.contains("הרב") == true) score += 3
        if (durationSec != null && durationSec > 600) score += 1
        return score
    }

    fun isLecture(path: String, stem: String, durationSec: Double?, tagArtist: String?) = lectureScore(path, stem, durationSec, tagArtist) >= 3
}
