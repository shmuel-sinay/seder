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
    private var skeletonIndex: HashMap<String, MutableSet<String>>? = null

    val size: Int get() = canonicals.size
    val singers: Set<String> get() = canonicals

    fun addAlias(alias: String, canonical: String) {
        val a = Text.key(alias)
        val c = canonical.trim()
        if (a.isEmpty() || c.isEmpty()) return
        canonicals.add(c)
        aliasToCanon.putIfAbsent(a, c)
        aliasToCanon.putIfAbsent(Text.key(c), c)
        skeletonIndex = null
    }

    fun addSinger(name: String) = addAlias(name, name)

    fun merge(other: SingerDb) {
        other.aliasToCanon.forEach { (k, v) -> canonicals.add(v); aliasToCanon.putIfAbsent(k, v) }
        skeletonIndex = null
    }

    fun lookup(text: String): String? = aliasToCanon[Text.key(text)]

    /** התאמה עם סובלנות לשגיאת כתיב אחת/שתיים. מחזיר (שם, האם מדויק). */
    fun fuzzyLookup(text: String): Pair<String, Boolean>? {
        val k = Text.key(text)
        if (k.isEmpty()) return null
        aliasToCanon[k]?.let { return it to true }
        val limit = when { k.length >= 14 -> 2; k.length >= 8 -> 1; else -> 0 }
        if (limit == 0) return null
        var best: String? = null
        var bestD = limit + 1
        for ((alias, canon) in aliasToCanon) {
            if (kotlin.math.abs(alias.length - k.length) > limit) continue
            val d = Text.levenshtein(alias, k, limit)
            if (d < bestD) { bestD = d; best = canon }
        }
        return best?.let { it to false }
    }

    private val CONNECTORS = setOf("ו", "&", "+", "ft", "feat", "featuring", "עם", "with", "and", "x", "vs", "מארח", "בשיתוף", "בביצוע", "הזמר", "זמר", "הזמרים")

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

    private fun index(): HashMap<String, MutableSet<String>> {
        skeletonIndex?.let { return it }
        val idx = HashMap<String, MutableSet<String>>()
        for ((alias, canon) in aliasToCanon) {
            val words = alias.split(' ')
            if (words.size < 2 || Text.hebrewCount(alias) == 0) continue
            val sk = phraseSkeleton(words, latin = false)
            if (sk.replace(" ", "").length >= 4) idx.getOrPut(sk) { HashSet() }.add(canon)
        }
        skeletonIndex = idx
        return idx
    }

    /** מזהה זמרים בטקסט לועזי ("Mordechai Ben David") לפי שלד עיצורים. רק שמות של שתי מילים לפחות. */
    fun scanLatin(text: String): List<SingerHit> {
        val tokens = Regex("[A-Za-z]+").findAll(text).map { it.value }.toList()
        if (tokens.size < 2) return emptyList()
        val idx = index()
        val hits = ArrayList<SingerHit>()
        var i = 0
        while (i < tokens.size - 1) {
            var found = false
            for (n in minOf(4, tokens.size - i) downTo 2) {
                val sk = phraseSkeleton(tokens.subList(i, i + n), latin = true)
                if (sk.replace(" ", "").length < 4) continue
                var canon = idx[sk]?.singleOrNull()
                if (canon == null) {
                    val limit = if (sk.length >= 9) 2 else 1
                    var bestD = limit + 1
                    for ((k, v) in idx) {
                        if (k.count { it == ' ' } != n - 1 || kotlin.math.abs(k.length - sk.length) > limit) continue
                        val d = Text.levenshtein(k, sk, limit)
                        if (d < bestD && v.size == 1) { bestD = d; canon = v.first() }
                    }
                }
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
