package il.songsorter.core

enum class NameSource { DB, LATIN, UNKNOWN_LIST, NONE }

/**
 * תוצאת פענוח שם קובץ: זמרים (כולל כאלה שאינם במאגר), כותרת, וטקסט עזר לועזי.
 * hasNew = יש שם שלא קיים במאגר. fuzzy = נמצא בכתיב דומה בלבד. loose = נמצא בתוך טקסט חופשי.
 */
data class NameResult(
    val singers: List<String>,
    val title: String,
    val source: NameSource,
    val hasNew: Boolean = false,
    val fuzzy: Boolean = false,
    val loose: Boolean = false,
    val aux: String = "",
)

/**
 * פענוח כללי של שם קובץ, לפי מבנה ולא לפי דוגמאות:
 *  1. מפרידים: " - ", "|", "∙", ו-" _ " (קו תחתון עם רווחים).
 *  2. דו-לשוניות: חלקים לועזיים (ורצפים לועזיים בתוך חלק עברי) הם תרגום, לא כותרת. הם משמשים רק כראיה.
 *  3. חלק "זמרים" הוא רשימה (פסיק, &, ft, ו-, מארח את) שלפחות שם אחד בה מוכר במאגר. שמות אחרים ברשימה הם זמרים חדשים.
 *  4. בלי מפריד: שם מוכר בתחילת הטקסט ואחריו כותרת.
 */
class NameAnalyzer(private val db: SingerDb) {
    private val partSplit = Regex("""\s+[-–—]\s+|\s*\|\s*|\s+[∙•·‧]\s+""")
    private val listSep = Regex("""\s*(?:[,،&+]|\s[xX]\s|\b(?:ft|feat|featuring|with|vs)\.?\s|\s+עם\s|\s+מארח(?:ים)?(?:\s+את)?\s|\s+בביצוע\s|\s+בהשתתפות\s|\s+בליווי\s)\s*""", RegexOption.IGNORE_CASE)
    private val punctuation = Regex("""[-–—_.,;:|/()\[\]]""")
    private val nickname = Regex("""(\S+)\s*\(([^)\s]+)\)\s+(\S+)""")
    private val latinRun = Regex("""(?:[A-Za-z][A-Za-z'’.\-]*\s*)+""")

    private fun hasHebrew(s: String) = Text.hebrewCount(s) > 0

    // מילות יחס, כינויים ומילות כותרת נפוצות: מילה כזו בחלק מעידה שהוא כותרת ולא שם זמר
    private val titleWords = setOf(
        "של", "את", "על", "אל", "מן", "עם", "כי", "אם", "לא", "גם", "רק", "כל", "עוד", "הוא", "היא", "אני", "אתה", "אנחנו", "זה", "זו",
        "מחרוזת", "שיר", "ניגון", "מזמור", "תפילה", "ברכה", "לכבוד", "מתוך", "קבלת", "קומזיץ", "הלל", "ריקוד", "סליחות", "הכנה", "בביצוע",
    )

    /**
     * ציון "דמיון לשם זמר" לחלק: שתיים-שלוש מילים, מילה ראשונה שהיא שם פרטי של זמר במאגר, בלי מילות כותרת ובלי ספרות.
     * משמש רק כשאין התאמה במאגר: מכריע איזה חלק ב"שמאל - ימין" הוא הזמר, ורק אם ההפרש ברור.
     */
    private fun singerLikeness(raw: String): Int {
        val hasEpithet = ChannelWords.epithet.containsMatchIn(raw.trim())
        val part = raw.trim().replace(ChannelWords.epithet, "")
        val toks = part.trim().split(Regex("""\s+""")).filter { it.isNotEmpty() }
        if (toks.isEmpty() || toks.size > 4) return -5
        var score = when (toks.size) { 2, 3 -> 2; 1 -> 0; else -> -2 }
        if (hasEpithet) score += 5
        if (db.isFirstName(toks[0])) score += 3
        if (toks.size >= 2 && db.isSurname(toks[1])) score += 2
        if (toks.any { it.trim('"', '\'', ',') in titleWords }) score -= 4
        if (toks.any { t -> t.any(Char::isDigit) }) score -= 3
        return score
    }

    /** מפרק חלק עברי לשני חלקים: העברית, והרצפים הלועזיים שבתוכו. */
    private fun splitLatinRuns(p: String): Pair<String, String> {
        val lat = latinRun.findAll(p).map { it.value.trim() }.filter { it.count(Char::isLetter) >= 2 }.toList()
        var heb = p
        lat.forEach { heb = heb.replace(it, "\u0001") }
        heb = heb.replace(Regex("""[,\u060C&+]*\s*\u0001\s*[,\u060C&+]*"""), " ").replace("\u0001", " ")
        val cleaned = heb.replace(Regex("""\s+"""), " ").trim().trimEnd(',', '&', '+', ' ')
        return cleaned to lat.joinToString(" ")
    }

    private fun looksLikeName(c: String): Boolean {
        val toks = c.trim().split(Regex("""\s+"""))
        return toks.size in 1..4 && toks.all { it.length >= 2 && it.none(Char::isDigit) } && !NoiseRules.isNoisePhrase(c) && !NoiseRules.isNoisePhrase(toks[0])
    }

    private fun startsKnownName(rest: String): Boolean {
        val first = rest.trim().split(' ').firstOrNull() ?: return false
        if (SongParser.isEnsembleWord(first)) return true
        return db.scan(rest, fuzzy = false).hits.any { it.firstToken == 0 }
    }

    /** מפצל גם "ו" צמודה (אברהם פריד ויעקב שוואקי), אבל רק כשמה שאחריה מתחיל בשם מוכר או במקהלה: כך "וינד" ו"וייס" נשארים שלמים. */
    private fun splitAtVav(r: String): List<String> {
        val toks = r.trim().split(Regex("""\s+"""))
        val out = ArrayList<String>()
        var cur = ArrayList<String>()
        for ((i, tk) in toks.withIndex()) {
            if (i >= 2 && tk.length > 2 && tk.startsWith("ו") && (startsKnownName(toks.subList(i, toks.size).joinToString(" ").substring(1)) || db.isFirstName(tk.substring(1)))) {
                out.add(cur.joinToString(" ")); cur = arrayListOf(tk.substring(1))
            } else cur.add(tk)
        }
        out.add(cur.joinToString(" "))
        // "אלירן אלבז וציון גולן": שני שמות של שתי מילים עם ו' צמודה לשם השני, גם כששניהם לא במאגר
        if (out.size == 1 && toks.size in 4..5 && toks[2].length > 2 && toks[2].startsWith("ו")) {
            return listOf(toks.take(2).joinToString(" "), (listOf(toks[2].substring(1)) + toks.drop(3)).joinToString(" "))
        }
        return out.map { it.trim() }.filter { it.isNotEmpty() }
    }

    private val creditSuffix = Regex("""\s+ו?(?:חברים|חבריו|חבורתו|ילדיו|בניו|תזמורתו|להקתו|מקהלתו)$""")

    private fun chunks(part: String) = part.split(listSep).map { it.trim().replace(creditSuffix, "").replace(ChannelWords.epithet, "") }
        .filter { it.isNotEmpty() && !ChannelWords.isLabelPart(it) }.flatMap(::splitAtVav)

    /** שם מוכר לחתיכה: כיסוי מלא, או שם מלא של שתי מילים לפחות ואחריו מילה אחת (שם משפחה שחסר במאגר). */
    private class Known(val scan: Scan, val partial: Boolean)

    private fun knownChunk(c: String): Known? {
        fun ok(s: Scan): Boolean? {
            if (s.hits.isEmpty()) return null
            if (s.coverage >= 0.99) return false
            val covered = s.hits.sumOf { it.lastToken - it.firstToken + 1 }
            if (s.coverage >= 0.6 && covered >= 2 && s.tokenCount - covered <= 1) return false
            // שם מלא מוכר בתחילת החתיכה ואחריו עד שתי מילים תיאוריות (שם משפחה חסר, מקום): חלקי, לבדיקה
            if (s.hits.first().firstToken == 0 && covered >= 2 && s.tokenCount - covered <= 2 && s.coverage >= 0.5) return true
            return null
        }
        val s = db.scan(c)
        ok(s)?.let { return Known(s, it) }
        val m = nickname.find(c) ?: return null
        val variant = c.replace(m.value, "${m.groupValues[2]} ${m.groupValues[3]}")
        val v = db.scan(variant)
        return ok(v)?.let { Known(v, it) }
    }

    private class ArtistPart(val names: List<Pair<String, Boolean>>, val fuzzy: Boolean, val anyKnown: Boolean, val rest: String = "")

    private fun artistPart(p: String, standalone: Boolean = false): ArtistPart? {
        val ch = chunks(p)
        if (ch.isEmpty()) return null
        val names = ArrayList<Pair<String, Boolean>>()
        var fuzzy = false
        var anyKnown = false
        val tail = ArrayList<String>()
        var tailStarted = false
        for (c in ch) {
            val lk = if (standalone) leadingKnown(c) else null
            if (lk != null && lk.second.split(' ').size >= 2) {
                lk.first.forEach { names.add(it to true) }; fuzzy = true; anyKnown = true; tail.add(lk.second); tailStarted = true
                continue
            }
            val kc = knownChunk(c)
            if (kc != null) {
                val sc = kc.scan
                // הרכב (מקהלה, להקה) שנמצא בכתיב דומה: משאירים את הכתיב מהקובץ, ולא "מתקנים" לשם אחר מהמאגר
                if (sc.hits.size == 1 && !sc.hits[0].exact && SongParser.isEnsemble(sc.hits[0].singer)) names.add(c to true)
                else sc.hits.forEach { names.add(it.singer to true); if (!it.exact) fuzzy = true }
                if (kc.partial) fuzzy = true
                anyKnown = true
            } else if (looksLikeName(c) && c.trim().split(' ').size <= 3) names.add(c to false)
            else if (leadingKnown(c) != null) { val (lk, rest) = leadingKnown(c)!!; lk.forEach { names.add(it to true) }; fuzzy = true; anyKnown = true; tail.add(rest); tailStarted = true }
            else if (anyKnown) { tail.add(c); tailStarted = true }
            else return null
            if (tailStarted && kc != null) return null // שם אחרי תיאור: המבנה לא ברור
        }
        return ArtistPart(names, fuzzy, anyKnown, tail.joinToString(" "))
    }

    /** שם מוכר (או רצף שמות) בתחילת טקסט שאין בו פיסוק, ואחריו שאר הטקסט כתיאור/כותרת. */
    private fun leadingKnown(text: String): Pair<List<String>, String>? {
        if (punctuation.containsMatchIn(text)) return null
        val sc = db.scan(text, fuzzy = false)
        val first = sc.hits.firstOrNull() ?: return null
        if (first.firstToken != 0 || first.lastToken < 1) return null
        var end = first.lastToken
        val chain = arrayListOf(first.singer)
        for (h in sc.hits.drop(1)) if (h.firstToken <= end + 2) { chain.add(h.singer); end = h.lastToken } else break
        val toks = text.split(Regex("""\s+"""))
        if (end + 1 >= toks.size) return null
        return chain.distinct() to toks.drop(end + 1).joinToString(" ")
    }

    fun analyze(base: String): NameResult {
        val rawParts = base.split(partSplit).map { it.trim() }.filter { it.isNotEmpty() }.filterNot(ChannelWords::isLabelPart)
        if (rawParts.isEmpty()) return NameResult(emptyList(), base, NameSource.NONE)
        val anyHebrew = rawParts.any(::hasHebrew)

        // דו-לשוניות: לועזית בצד כראיה בלבד
        val main = ArrayList<String>()
        val aux = ArrayList<String>()
        for (p in rawParts) {
            when {
                !anyHebrew -> main.add(p)
                !hasHebrew(p) -> aux.add(p)
                else -> { val (heb, lat) = splitLatinRuns(p); if (heb.isNotBlank()) main.add(heb); if (lat.isNotBlank()) aux.add(lat) }
            }
        }
        if (main.isEmpty()) main.addAll(rawParts)
        val auxText = aux.joinToString(" - ")

        // 3. חלקי זמרים
        val titleParts = ArrayList<String>()
        val names = ArrayList<Pair<String, Boolean>>()
        var fuzzy = false
        var found = false
        for (p in main) {
            val ap = artistPart(p, standalone = main.size == 1)
            if (ap != null && ap.anyKnown) { names.addAll(ap.names); fuzzy = fuzzy || ap.fuzzy; found = true; if (ap.rest.isNotBlank()) titleParts.add(ap.rest) } else titleParts.add(p)
        }
        if (found) return NameResult(names.map { it.first }.distinct(), titleParts.joinToString(" - "), NameSource.DB, names.any { !it.second }, fuzzy, aux = auxText)

        // 4. בלי מפריד: שם מוכר בתחילת הטקסט ואחריו כותרת
        if (main.size == 1) {
            leadingKnown(main[0])?.let { (who, title) -> return NameResult(who, title, NameSource.DB, aux = auxText) }
        }

        // זמר בתוך טקסט חופשי (שם בן שתי מילים לפחות)
        val loose = db.scan(main.joinToString(" - ")).hits.filter { it.lastToken > it.firstToken }
        if (loose.isNotEmpty()) return NameResult(loose.map { it.singer }.distinct(), main.joinToString(" - "), NameSource.DB, loose = true, aux = auxText)

        // שמות לועזיים לפי שלד עיצורים: בחלק לועזי שלם, או בטקסט העזר
        val latinSource = if (anyHebrew) listOf(auxText) else rawParts
        val latinSingerParts = latinSource.filter { p ->
            val h = db.scanLatin(p)
            h.isNotEmpty() && Regex("[A-Za-z]+").findAll(p).count() == h.sumOf { it.lastToken - it.firstToken + 1 }
        }
        val latinHits = if (latinSingerParts.isNotEmpty()) latinSingerParts.flatMap { db.scanLatin(it) } else db.scanLatin(latinSource.joinToString(" - "))
        if (latinHits.isNotEmpty()) {
            val title = if (anyHebrew) main.joinToString(" - ") else (rawParts - latinSingerParts.toSet()).joinToString(" - ").ifBlank { base }
            return NameResult(latinHits.map { it.singer }.distinct(), title, NameSource.LATIN, aux = auxText)
        }

        // רשימת שמות לא מוכרת ("A, B ומקהלת C - כותרת"): רק כשיש חלק נוסף שהוא הכותרת
        if (main.size >= 2) {
            for (i in main.indices.reversed()) {
                val ch = chunks(main[i])
                val ensemble = ch.any { SongParser.isEnsemble(it) }
                if ((ch.size >= 2 || ensemble) && ch.all(::looksLikeName)) {
                    val rest = main.filterIndexed { j, _ -> j != i }
                    return NameResult(ch, rest.joinToString(" - "), NameSource.UNKNOWN_LIST, hasNew = true, aux = auxText)
                }
            }
        }
        // רשימה מבנית לא הצליחה: מנסים לזהות את חלק הזמר לפי דמיון לשם (רק אם יש חלק אחד ברור)
        if (main.size >= 2) {
            val scored = main.map { it to singerLikeness(it) }.sortedByDescending { it.second }
            val best = scored[0]
            val second = scored[1]
            // "זמר - כותרת" הוא הסדר הנפוץ בהרבה: בתיקו, או כשההפרש קטן אבל הצד הראשון נראה כשם, בוחרים בו (לבדיקה)
            val first = scored.first { it.first == main[0] }
            val pick = when {
                best.second >= 4 && best.second - second.second >= 3 -> best.first
                first.second >= 3 && first.second >= best.second && looksLikeName(main[0]) && main.size == 2 -> main[0]
                else -> null
            }
            if (pick != null && looksLikeName(pick.replace(ChannelWords.epithet, ""))) {
                val rest = main.filter { it != pick }
                return NameResult(listOf(pick.replace(ChannelWords.epithet, "")), rest.joinToString(" - "), NameSource.UNKNOWN_LIST, hasNew = true, aux = auxText)
            }
        }
        return NameResult(emptyList(), main.joinToString(" - "), NameSource.NONE, aux = auxText)
    }
}
