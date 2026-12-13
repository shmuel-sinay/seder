package il.songsorter.core

import kotlinx.serialization.json.Json
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.text.Normalizer

/** תוצאת בדיקה של חבילה שהורדה: חבילה נקייה, או שגיאה (ואז לא משתמשים בכלום). */
data class CommunityCheck(val pack: ContributionPack?, val error: String? = null, val dropped: Int = 0)

/** מה קרה כשהחבילה נטענה למאגר. */
data class CommunityApplied(val singers: Int, val aliases: Int, val skipped: Int) {
    val added: Int get() = singers + aliases
}

/**
 * עדכון המאגר מהקהילה (`GET /pack`). העיקרון: גם חבילה זדונית או משונה לא יכולה להזיק.
 * - גבולות קשיחים: גודל, מספר רשומות, אורך שם. חריגה = כל החבילה נדחית.
 * - כל שם עובר ניקוי; שם חשוד (נתיב, כתובת, תווי בקרה או כיווניות, ספרות בלבד) נזרק לבד.
 * - תיקוני שם-קובץ (`corrections`) לא נקראים לעולם.
 * - הכל נכנס כ"לבדיקה" (ודאות עד 70%), לא דורס כינוי קיים ולא מוסיף כינוי לזמר מאומת.
 * - הנתונים נטענים בזיכרון בכל הפעלה ולא נכתבים לתוך המאגר המאומת, ולכן ביטול = לא לטעון.
 */
object CommunityPacks {
    const val MAX_BYTES = 300_000
    const val MAX_ENTRIES = 2_000
    const val MAX_NAME = 40
    const val MAX_WORDS = 5

    private val JSON = Json { ignoreUnknownKeys = true; isLenient = false }
    private val BAD = Regex("""[<>{}\[\]\\/@|;,"`=]|https?:|www\.|\.(com|net|org|co|il)\b""", RegexOption.IGNORE_CASE)

    /** בודק את הבתים שהתקבלו מהשרת. לא זורק חריגות. */
    fun parse(bytes: ByteArray): CommunityCheck {
        if (bytes.size > MAX_BYTES) return CommunityCheck(null, "החבילה גדולה מדי")
        val text = try {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes)).toString()
        } catch (e: Exception) { return CommunityCheck(null, "קידוד לא תקין") }
        val raw = try { JSON.decodeFromString(ContributionPack.serializer(), text.removePrefix("﻿")) }
            catch (e: Exception) { return CommunityCheck(null, "מבנה לא תקין") }
        if (raw.schema != 1) return CommunityCheck(null, "גרסת חבילה לא נתמכת")
        if (raw.newSingers.size + raw.aliases.size > MAX_ENTRIES) return CommunityCheck(null, "יותר מדי רשומות")

        var dropped = 0
        val singers = LinkedHashSet<String>()
        for (n in raw.newSingers) { val c = cleanName(n); if (c == null) dropped++ else singers.add(c) }
        val aliases = LinkedHashSet<AliasEntry>()
        for (a in raw.aliases) {
            val al = cleanName(a.alias); val s = cleanName(a.singer)
            when {
                al == null || s == null -> dropped++
                Text.key(al) == Text.key(s) -> singers.add(s)
                else -> aliases.add(AliasEntry(al, s))
            }
        }
        return CommunityCheck(ContributionPack(schema = 1, appVersion = "community", source = "community",
            newSingers = singers.toList(), aliases = aliases.toList(), corrections = emptyList()), dropped = dropped)
    }

    /** שם זמר או כינוי תקין, מנורמל; null אם חשוד. */
    fun cleanName(s: String): String? {
        val n = Normalizer.normalize(s, Normalizer.Form.NFC).replace(Regex("""\s+"""), " ").trim()
        if (n.length < 2 || n.length > MAX_NAME) return null
        if (n.any { Character.isISOControl(it) || Character.getType(it) == Character.FORMAT.toInt() || Character.isSurrogate(it) }) return null
        if (BAD.containsMatchIn(n)) return null
        val words = n.split(' ')
        if (words.size > MAX_WORDS) return null
        val letters = n.count { it.isLetter() }
        if (letters < 2 || n.count { it.isDigit() } > letters) return null
        // מילה בודדת קצרה ("שיר", "אבא") תתפוס יותר מדי קבצים
        if (words.size == 1 && letters < 4) return null
        if (Text.key(n).isEmpty()) return null
        return n
    }

    /** טוען חבילה נקייה (אחרי parse) למאגר כ"לבדיקה". זמרים קודם, ואז כינויים. */
    fun apply(db: SingerDb, pack: ContributionPack): CommunityApplied {
        var singers = 0; var aliases = 0; var skipped = 0
        for (s in pack.newSingers) if (db.addReviewEntry(s, s)) singers++ else skipped++
        for (a in pack.aliases) if (db.addReviewEntry(a.alias, a.singer)) aliases++ else skipped++
        return CommunityApplied(singers, aliases, skipped)
    }
}
