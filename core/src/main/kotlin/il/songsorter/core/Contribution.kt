package il.songsorter.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable data class AliasEntry(val alias: String, val singer: String)

/** תיקון שהמשתמש עשה: טקסט שם הקובץ (בלי נתיב ובלי תיקיות) והזמר שהוא שייך לו. */
@Serializable data class Correction(val fileText: String, val singer: String)

/**
 * חבילת תרומה: כל מה שנשלח לציבור. בכוונה מינימלי, בלי נתיבים, בלי שמות תיקיות, בלי מזהה מכשיר,
 * ובלי נתונים שהמשתמש לא אישר אחד אחד בתצוגה מקדימה.
 */
@Serializable
data class ContributionPack(
    val schema: Int = 1,
    val appVersion: String = "",
    /** האפליקציה השולחת: שרת הקהילה משותף לכמה אפליקציות ומבדיל ביניהן לפי השדה הזה. */
    val source: String = "seder",
    val newSingers: List<String> = emptyList(),
    val aliases: List<AliasEntry> = emptyList(),
    val corrections: List<Correction> = emptyList(),
) {
    val isEmpty: Boolean get() = newSingers.isEmpty() && aliases.isEmpty() && corrections.isEmpty()
    fun toJson(): String = JSON.encodeToString(this)

    companion object {
        private val JSON = Json { prettyPrint = true; ignoreUnknownKeys = true; encodeDefaults = true }
        fun fromJson(s: String): ContributionPack = JSON.decodeFromString(s)
    }
}

/**
 * מאגר "מה למדתי": כל תיקון ידני נשמר כאן. הוא משמש תמיד (גם בלי רשת) לעדכון המאגר המקומי,
 * והמשתמש רשאי לייצא או לשלוח אותו לציבור.
 */
@Serializable
data class LearnedEntry(val kind: Kind, val text: String, val singer: String, val shared: Boolean = false) {
    @Serializable enum class Kind { NEW_SINGER, ALIAS, CORRECTION }
}

@Serializable
data class LearnedStore(val entries: List<LearnedEntry> = emptyList()) {
    fun toJson(): String = JSON.encodeToString(this)

    /** מוסיף תיקון: אם הזמר חדש למאגר נרשם גם כזמר חדש. */
    fun learn(db: SingerDb, fileText: String?, rawName: String?, singer: String, appVersion: String = ""): LearnedStore {
        val list = entries.toMutableList()
        val isNew = db.lookup(singer) == null
        if (isNew) { db.addSinger(singer); list.add(LearnedEntry(LearnedEntry.Kind.NEW_SINGER, singer, singer)) }
        if (!rawName.isNullOrBlank() && Text.key(rawName) != Text.key(singer)) {
            db.addAlias(rawName, db.lookup(singer) ?: singer)
            list.add(LearnedEntry(LearnedEntry.Kind.ALIAS, rawName.trim(), singer))
        }
        if (!fileText.isNullOrBlank()) list.add(LearnedEntry(LearnedEntry.Kind.CORRECTION, fileText.trim(), singer))
        return LearnedStore(list.distinct())
    }

    /** בונה חבילה רק מהרשומות שנבחרו (selected) ושעוד לא נשלחו. */
    fun buildPack(appVersion: String, selected: Set<LearnedEntry> = entries.toSet()): ContributionPack {
        val pending = entries.filter { !it.shared && it in selected }
        return ContributionPack(
            appVersion = appVersion,
            newSingers = pending.filter { it.kind == LearnedEntry.Kind.NEW_SINGER }.map { it.singer }.distinct(),
            aliases = pending.filter { it.kind == LearnedEntry.Kind.ALIAS }.map { AliasEntry(it.text, it.singer) }.distinct(),
            corrections = pending.filter { it.kind == LearnedEntry.Kind.CORRECTION }.map { Correction(it.text, it.singer) }.distinct(),
        )
    }

    /** כל מה שנלמד ועוד לא נשלח, כחבילה אחת; null אם אין כלום. */
    fun offer(appVersion: String): ContributionPack? = buildPack(appVersion).takeUnless { it.isEmpty }

    fun markShared(pack: ContributionPack): LearnedStore = LearnedStore(entries.map { e ->
        val inPack = when (e.kind) {
            LearnedEntry.Kind.NEW_SINGER -> e.singer in pack.newSingers
            LearnedEntry.Kind.ALIAS -> AliasEntry(e.text, e.singer) in pack.aliases
            LearnedEntry.Kind.CORRECTION -> Correction(e.text, e.singer) in pack.corrections
        }
        if (inPack) e.copy(shared = true) else e
    })

    companion object {
        private val JSON = Json { prettyPrint = false; ignoreUnknownKeys = true }
        fun fromJson(s: String): LearnedStore = runCatching { JSON.decodeFromString<LearnedStore>(s) }.getOrDefault(LearnedStore())
    }
}

object Packs {
    /** ייבוא חבילה שהתקבלה מהקהילה (קובץ), גם באופליין מלא: מוסיף זמרים וכינויים למאגר. מחזיר כמה נוספו. */
    fun apply(db: SingerDb, pack: ContributionPack): Int {
        val before = db.size
        pack.newSingers.forEach { db.addSinger(it) }
        pack.aliases.forEach { db.addAlias(it.alias, it.singer) }
        return db.size - before + pack.aliases.size
    }
}
