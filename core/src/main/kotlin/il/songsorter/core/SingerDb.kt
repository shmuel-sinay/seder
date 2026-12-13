package il.songsorter.core

data class SingerHit(val singer: String, val firstToken: Int, val lastToken: Int, val exact: Boolean, val viaTranslit: Boolean = false)

data class Scan(val hits: List<SingerHit>, val tokenCount: Int, val coveredTokens: Int) {
    val coverage: Double get() = if (tokenCount == 0) 0.0 else coveredTokens.toDouble() / tokenCount
}

/**
 * מאגר זמרים אופליין: כינוי -> שם קנוני. תומך בשגיאות כתיב (מרחק עריכה),
 * בזיהוי שמות באותיות לועזיות לפי שלד עיצורים, ובתוספות המשתמש.
 */
class SingerDb {
    private val aliasToCanon = HashMap<String, String>()
    private val canonicals = LinkedHashSet<String>()
    /** זמרים ממאגר משלים לא מאומת: מזוהים, אבל תמיד מסומנים "לבדיקה" עד שהמשתמש מאשר אותם. */
    private val reviewOnly = HashSet<String>()
    private var skeletonIndex: HashMap<String, MutableSet<String>>? = null

    val size: Int get() = canonicals.size

    private var firstNameCache: Set<String>? = null

    /** האם המילה היא שם פרטי של זמר כלשהו במאגר (המילה הראשונה בשם). משמש להבחין בין "ושמעון" (ו' מחברת) לבין "וינד" (שם משפחה). */
    /** כתיב מלא מול חסר ("בועז"/"בעז"): מסירים ו אחרי האות הראשונה. י לא, כדי ש"לייב" לא יהפוך ל"לב". משמש רק לניקוד דמיון לשם. */
    private fun plainSpelling(w: String): String =
        if (w.isEmpty() || Text.hebrewCount(w) == 0) w else w.take(1) + w.drop(1).filter { it != 'ו' }

    fun isFirstName(token: String): Boolean {
        val set = firstNameCache ?: verifiedAliases().mapNotNull { it.split(' ').firstOrNull()?.takeIf { t -> t.length >= 2 } }.map(::plainSpelling).toSet().also { firstNameCache = it }
        return plainSpelling(Text.key(token)) in set
    }

    private var surnameCache: Set<String>? = null

    /** האם המילה מופיעה במאגר כשם משפחה (מילה שאינה ראשונה בשם של זמר כלשהו). */
    fun isSurname(token: String): Boolean {
        val set = surnameCache ?: verifiedAliases().flatMap { it.split(' ').drop(1) }.filter { it.length >= 3 }.map(::plainSpelling).toSet().also { surnameCache = it }
        return plainSpelling(Text.key(token)) in set
    }

    /**
     * מפתח שלד עיצורים לשם, בעברית או בלועזית (מילה מילה, עם ב/v/w כאות אחת). שני שמות עם אותו מפתח הם כנראה אותו שם
     * בשתי שפות (Ehud Banai / אהוד בנאי). בטוח לשימוש רק מול קבוצה קטנה של מועמדים (הזמרים שבאצווה), לא מול כל המאגר.
     */
    fun skeletonKey(name: String): String =
        name.trim().split(Regex("""\s+""")).filter { it.isNotEmpty() }
            .joinToString(" ") { w -> if (Text.hebrewCount(w) > 0) heSkeleton(Text.key(w)) else laSkeleton(w) }

    fun copy(): SingerDb = SingerDb().also { c -> c.aliasToCanon.putAll(aliasToCanon); c.canonicals.addAll(canonicals); c.reviewOnly.addAll(reviewOnly); c.knownSongs.putAll(knownSongs) }
    val singers: Set<String> get() = canonicals

    fun isReviewOnly(canonical: String): Boolean = canonical in reviewOnly

    /** כינויים של זמרים מאומתים בלבד: רשימת "לבדיקה" לא מזינה את היוריסטיקת שם פרטי ומשפחה. */
    private fun verifiedAliases(): List<String> = aliasToCanon.filterValues { it !in reviewOnly }.keys.toList()

    /** מוסיף זמרים מרשימה משלימה לא מאומתת. שם שכבר קיים במאגר הרגיל (בכל כתיב) לא משתנה. */
    fun addReviewCsv(csv: String) {
        csv.removePrefix("﻿").lineSequence().forEach { line ->
            val l = line.trim()
            if (l.isEmpty()) return@forEach
            val idx = l.lastIndexOf(',')
            val alias = if (idx < 0) l else l.substring(0, idx)
            val canon = (if (idx < 0) l else l.substring(idx + 1)).trim()
            if (lookup(alias) != null || lookup(canon) != null) return@forEach
            addAlias(alias, canon)
            reviewOnly.add(canon)
        }
    }

    /**
     * רשומה לא מאומתת אחת (למשל מחבילת הקהילה). לא נוגעת בשום דבר מאומת: כינוי שכבר קיים לא משתנה,
     * וכינוי לזמר מאומת קיים נדחה (הוא היה מקבל ודאות גבוהה בלי בדיקה). מותר כינוי לזמר שגם הוא "לבדיקה".
     * מחזיר true אם נוסף.
     */
    fun addReviewEntry(alias: String, canonical: String): Boolean {
        if (Text.key(alias).isEmpty() || canonical.isBlank()) return false
        if (lookup(alias) != null) return false
        val existing = lookup(canonical)
        if (existing != null && existing !in reviewOnly) return false
        val target = existing ?: canonical.trim()
        addAlias(alias, target)
        reviewOnly.add(target)
        return true
    }

    private val knownSongs = HashMap<String, String>()

    /** מפת "כותרת שיר מוכרת,זמר" לקבצים בערוצים כלליים. כל התאמה ממנה היא תמיד "לבדיקה". */
    fun addKnownSongsCsv(csv: String) {
        csv.removePrefix("﻿").lineSequence().forEach { line ->
            val l = line.trim()
            val idx = l.lastIndexOf(',')
            if (l.isEmpty() || l.startsWith("#") || idx <= 0) return@forEach
            val key = Text.key(l.substring(0, idx))
            val singer = l.substring(idx + 1).trim()
            if (key.isNotEmpty() && singer.isNotEmpty()) knownSongs.putIfAbsent(key, singer)
        }
    }

    fun knownSongSinger(title: String): String? = knownSongs[Text.key(title)]

    fun addAlias(alias: String, canonical: String) {
        val a = Text.key(alias)
        val c = canonical.trim()
        if (a.isEmpty() || c.isEmpty()) return
        reviewOnly.remove(c)
        canonicals.add(c)
        aliasToCanon.putIfAbsent(a, c)
        aliasToCanon.putIfAbsent(Text.key(c), c)
        skeletonIndex = null
        tokenCache = null
        firstNameCache = null
        surnameCache = null
    }

    fun addSinger(name: String) = addAlias(name, name)

    fun merge(other: SingerDb) {
        other.aliasToCanon.forEach { (k, v) -> canonicals.add(v); aliasToCanon.putIfAbsent(k, v) }
        skeletonIndex = null
        tokenCache = null
    }

    fun lookup(text: String): String? = aliasToCanon[Text.key(text)]

    /** מה שהמשתמש הקליד כזמר: השם הקנוני אם הוא במאגר, אחרת הטקסט עצמו כשם חדש. null כשהשדה ריק. */
    fun resolveTyped(input: String): String? = input.trim().ifBlank { null }?.let { lookup(it) ?: it }

    private var tokenCache: List<Triple<List<String>, String, String>>? = null

    private fun aliasTokens(): List<Triple<List<String>, String, String>> =
        tokenCache ?: aliasToCanon.map { (alias, canon) -> Triple(alias.split(' '), alias, canon) }.also { tokenCache = it }

    /**
     * התאמה עם סובלנות לשגיאת כתיב, מילה מול מילה: לכל היותר מילה אחת שונה, באורך 5 ומעלה (עד 2 עריכות מ-7 תווים).
     * מילים קצרות, כמו שמות פרטיים (ארי/אבי), חייבות להתאים בדיוק, כדי שלא נקבל זמר אחר.
     */
    fun fuzzyLookup(text: String): Pair<String, Boolean>? {
        val k = Text.key(text)
        if (k.isEmpty()) return null
        aliasToCanon[k]?.let { return it to true }
        val q = k.split(' ')
        if (q.size < 2) return null
        var best: String? = null
        var bestCost = Int.MAX_VALUE
        for ((toks, _, canon) in aliasTokens()) {
            if (toks.size != q.size) continue
            var cost = 0
            var mismatches = 0
            var ok = true
            for (i in q.indices) {
                if (toks[i] == q[i]) continue
                val len = maxOf(toks[i].length, q[i].length)
                // שם פרטי (המילה הראשונה) קצר חייב להיות זהה (ארי/אבי); בשאר המילים מותרת שגיאת כתיב אחת מ-3 תווים
                val limit = if (len >= 7) 2 else if (len >= 5) 1 else if (i > 0 && len >= 3) 1 else 0
                if (limit == 0) { ok = false; break }
                val d = Text.levenshtein(toks[i], q[i], limit)
                if (d > limit) { ok = false; break }
                mismatches++; cost += d
            }
            if (!ok || mismatches > 1) continue
            if (cost < bestCost) { bestCost = cost; best = canon }
        }
        return best?.let { it to false }
    }

    private val CONNECTORS = setOf("ו", "&", "+", "ft", "feat", "featuring", "עם", "with", "and", "x", "vs", "מארח", "בשיתוף", "בהשתתפות", "בליווי", "בביצוע", "הזמר", "זמר", "הזמרים")

    /** סריקת טקסט עברי: מחפש רצפי מילים (עד 5) שהם שם זמר, כולל "ו" צמודה בתחילת מילה. */
    fun scan(text: String, fuzzy: Boolean = true): Scan {
        val tokens = Text.key(text).split(' ').filter { it.isNotEmpty() }
        val hits = ArrayList<SingerHit>()
        var covered = 0
        var i = 0
        while (i < tokens.size) {
            var matched = false
            for (n in minOf(5, tokens.size - i) downTo 1) {
                val phrase = tokens.subList(i, i + n).joinToString(" ")
                var canon = aliasToCanon[phrase]
                var exact = true
                if (canon == null && tokens[i].length > 2 && tokens[i].startsWith("ו")) {
                    val stripped = (listOf(tokens[i].substring(1)) + tokens.subList(i + 1, i + n)).joinToString(" ")
                    canon = aliasToCanon[stripped]
                }
                if (canon == null && fuzzy && n >= 2) {
                    val f = fuzzyLookup(phrase)
                    if (f != null) { canon = f.first; exact = false }
                }
                if (canon != null) {
                    hits.add(SingerHit(canon, i, i + n - 1, exact))
                    covered += n
                    i += n
                    matched = true
                    break
                }
            }
            if (!matched) {
                if (tokens[i] in CONNECTORS && hits.isNotEmpty()) covered++
                i++
            }
        }
        return Scan(hits, tokens.size, covered)
    }

    // ---------- שמות לועזיים לפי שלד עיצורים ----------

    private fun heSkeleton(word: String): String {
        val sb = StringBuilder()
        for (c in Text.stripNiqqud(word)) {
            val m = when (c) {
                'ב' -> "B"; 'ג' -> "G"; 'ד' -> "D"; 'ז', 'צ', 'ץ' -> "Z"; 'ח', 'כ', 'ך', 'ק' -> "K"
                'ט', 'ת' -> "T"; 'ל' -> "L"; 'מ', 'ם' -> "M"; 'נ', 'ן' -> "N"; 'ס', 'ש' -> "S"
                'פ', 'ף' -> "P"; 'ר' -> "R"; else -> ""
            }
            if (m.isNotEmpty() && (sb.isEmpty() || sb.last() != m[0])) sb.append(m)
        }
        return sb.toString()
    }

    private fun laSkeleton(word: String): String {
        var w = word.lowercase().filter { it in 'a'..'z' }
        for ((from, to) in listOf("sch" to "S", "sh" to "S", "ch" to "K", "kh" to "K", "tz" to "Z", "ts" to "Z", "ph" to "P", "th" to "T", "ck" to "K", "gh" to "", "x" to "KS")) {
            w = w.replace(from, to.lowercase().ifEmpty { "-" })
        }
        val sb = StringBuilder()
        for (c in w) {
            val m = when (c) {
                'b', 'v', 'w' -> 'B'; 'g' -> 'G'; 'd' -> 'D'; 'z' -> 'Z'; 'k', 'c', 'q' -> 'K'
                't' -> 'T'; 'l' -> 'L'; 'm' -> 'M'; 'n' -> 'N'; 's' -> 'S'; 'p', 'f' -> 'P'; 'r' -> 'R'
                else -> null
            } ?: continue
            if (sb.isEmpty() || sb.last() != m) sb.append(m)
        }
        return sb.toString()
    }

    private fun phraseSkeleton(words: List<String>, latin: Boolean) =
        words.joinToString(" ") { if (latin) laSkeleton(it) else heSkeleton(it) }

    /** בלי B, ואז איחוד אותיות זהות סמוכות (DBD ו-DD של David/דוד שניהם D), באותה צורה בשני הצדדים. */
    private fun noB(sk: String): String {
        val sb = StringBuilder()
        for (c in sk) if (c != 'B' && (sb.isEmpty() || sb.last() != c)) sb.append(c)
        return sb.toString()
    }

    private fun index(): HashMap<String, MutableSet<String>> {
        skeletonIndex?.let { return it }
        val idx = HashMap<String, MutableSet<String>>()
        for ((alias, canon) in aliasToCanon) {
            val words = alias.split(' ')
            if (words.size < 2 || Text.hebrewCount(alias) == 0) continue
            val ws = words.map { noB(heSkeleton(it)) }
            if (ws.any { it.isEmpty() }) continue
            val sk = ws.joinToString(" ")
            if (sk.replace(" ", "").length >= 4) idx.getOrPut(sk) { HashSet() }.add(canon)
        }
        skeletonIndex = idx
        return idx
    }

    /**
     * מזהה זמרים בטקסט לועזי ("Mordechai Ben David") לפי שלד עיצורים. רק שמות של שתי מילים לפחות, והתאמה מדויקת:
     * אות ב/v/w נשמטת משני הצדדים כי היא לא עקבית בין העברית ללועזית (David/דוד, Avraham/אברהם).
     * שגיאות כתיב לועזיות לא מתוקנות בכוונה: ניחוש רופף נותן זמר שגוי, ואין לו תיקון אוטומטי.
     */
    fun scanLatin(text: String): List<SingerHit> {
        val tokens = Regex("[A-Za-z]+").findAll(text).map { it.value }.toList()
        if (tokens.size < 2) return emptyList()
        val idx = index()
        val hits = ArrayList<SingerHit>()
        var i = 0
        while (i < tokens.size - 1) {
            var found = false
            for (n in minOf(4, tokens.size - i) downTo 2) {
                val ws = tokens.subList(i, i + n).map { noB(laSkeleton(it)) }
                if (ws.any { it.isEmpty() }) continue
                val sk = ws.joinToString(" ")
                if (sk.replace(" ", "").length < 4) continue
                val canon = idx[sk]?.singleOrNull()
                if (canon != null) {
                    hits.add(SingerHit(canon, i, i + n - 1, exact = false, viaTranslit = true))
                    i += n
                    found = true
                    break
                }
            }
            if (!found) i++
        }
        return hits
    }

    // ---------- טעינה ושמירה ----------

    fun toCsv(): String = buildString {
        aliasToCanon.entries.sortedBy { it.value }.forEach { (a, c) -> append(a).append(',').append(c).append('\n') }
    }

    companion object {
        /** פורמט: "כינוי,שם קנוני" בכל שורה. */
        fun fromCsv(csv: String): SingerDb {
            val db = SingerDb()
            csv.removePrefix("﻿").lineSequence().forEach { line ->
                val l = line.trim()
                if (l.isEmpty()) return@forEach
                val idx = l.lastIndexOf(',')
                if (idx < 0) db.addSinger(l) else db.addAlias(l.substring(0, idx), l.substring(idx + 1))
            }
            return db
        }
    }
}
