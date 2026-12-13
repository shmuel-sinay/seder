package il.songsorter.core

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/** כלי טקסט: נרמול לצורכי התאמה, תיקון ג'יבריש, ניקוי שמות קבצים. */
object Text {
    /** נתיב לתצוגה בממשק RTL: כיוון כללי משמאל לימין, וכל קטע מבודד כדי שעברית ולועזית לא יתערבבו. */
    fun bidiPath(path: String): String =
        "⁦" + path.replace('\\', '/').split('/').joinToString("/") { if (it.isEmpty()) it else "⁨$it⁩" } + "⁩"

    private val NIQQUD = Regex("[\\u0591-\\u05C7]")
    private val QUOTES = Regex("[\"'`‘’“”׳״´]")
    private val SEPARATORS = Regex("[._\\-–—‒,;:|/\\\\()\\[\\]{}]+")
    private val SPACES = Regex("\\s+")
    private val ILLEGAL = Regex("[<>:\"/\\\\|?*\\u0000-\\u001F]")

    fun isHebrew(c: Char) = c in 'א'..'ת'
    fun hebrewCount(s: String) = s.count(::isHebrew)

    fun stripNiqqud(s: String) = s.replace(NIQQUD, "")

    /**
     * שמות קבצים מכילים לא פעם רווח קשיח (NBSP) וסימוני כיוון בלתי נראים. \\s ב-Java לא תופס NBSP,
     * ולכן מילים נדבקות זו לזו. כאן כל סוגי הרווח הופכים לרווח רגיל, ותווי עיצוב בלתי נראים נמחקים.
     */
    /**
     * צורות ברוחב מלא (｜ ＂ ： ？ מיוטיוב/yt-dlp) הופכות לרגילות (NFKC), וסמלים ואימוג'י (🎵 🎗 ♪) נמחקים.
     * בלי זה "｜" לא מפריד ו"＂" לא נחשב מרכאות.
     */
    fun normalizeSymbols(s: String): String {
        val n = java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFKC)
        val sb = StringBuilder(n.length)
        var i = 0
        while (i < n.length) {
            val cp = n.codePointAt(i)
            val t = Character.getType(cp)
            val drop = t == Character.OTHER_SYMBOL.toInt() || t == Character.SURROGATE.toInt() || cp in 0xFE00..0xFE0F || cp == 0x200D || cp in 0x1F000..0x1FAFF
            if (!drop) sb.appendCodePoint(cp)
            i += Character.charCount(cp)
        }
        return sb.toString()
    }

    fun normalizeSpaces(s: String): String {
        val sb = StringBuilder(s.length)
        for (c in s) {
            val t = Character.getType(c)
            when {
                t == Character.FORMAT.toInt() -> {}
                t == Character.SPACE_SEPARATOR.toInt() || c == '\t' -> sb.append(' ')
                else -> sb.append(c)
            }
        }
        return sb.toString()
    }

    private fun foldFinals(c: Char) = when (c) {
        'ך' -> 'כ'; 'ם' -> 'מ'; 'ן' -> 'נ'
        'ף' -> 'פ'; 'ץ' -> 'צ'; else -> c
    }

    /** מפתח השוואה: בלי ניקוד, גרשיים, אותיות סופיות, כפל ו'/י', רווחים אחידים, אותיות קטנות. */
    fun key(s: String): String {
        val noMarks = stripNiqqud(normalizeSpaces(s)).replace(QUOTES, "")
        val folded = buildString(noMarks.length) { noMarks.forEach { append(foldFinals(it)) } }
        return folded
            .lowercase()
            .replace(SEPARATORS, " ")
            .replace("וו", "ו")
            .replace("יי", "י")
            .replace(SPACES, " ")
            .trim()
    }

    /** שם בטוח למערכות קבצים של כרטיסי SD (FAT/exFAT). */
    fun sanitizeFileName(name: String, maxLen: Int = 120): String {
        var s = name.replace('"', '\'').replace(':', '-').replace('/', '-').replace('\\', '-')
            .replace(ILLEGAL, "")
            .replace(SPACES, " ")
            .trim()
        s = s.trimEnd('.', ' ')
        if (s.length > maxLen) s = s.substring(0, maxLen).trimEnd('.', ' ')
        return s.ifEmpty { "ללא שם" }
    }

    /** תיקיית האות: אות עברית ראשונה, "ABC" ללועזית, "אחר" לכל השאר. */
    fun letterBucket(singer: String): String {
        val s = stripNiqqud(singer)
        val first = s.firstOrNull { it.isLetterOrDigit() } ?: return "אחר"
        return when {
            isHebrew(first) -> foldFinals(first).toString()
            first in 'A'..'Z' || first in 'a'..'z' -> "ABC"
            else -> "אחר"
        }
    }

    // ---------- ג'יבריש ----------

    private val CP1255: Charset? = runCatching { Charset.forName("windows-1255") }.getOrNull()
    private val CP1252: Charset? = runCatching { Charset.forName("windows-1252") }.getOrNull()

    private fun toBytes(token: String): ByteArray? {
        val out = ByteArray(token.length)
        val enc = CP1252?.newEncoder()
        for ((i, c) in token.withIndex()) {
            out[i] = when {
                c.code <= 0xFF -> c.code.toByte()
                enc != null && enc.canEncode(c) -> enc.encode(java.nio.CharBuffer.wrap(charArrayOf(c))).get()
                else -> return null
            }
        }
        return out
    }

    private fun hebrewRatio(s: String): Double {
        val letters = s.count { it.isLetter() }
        return if (letters == 0) 0.0 else hebrewCount(s).toDouble() / letters
    }

    private fun looksLikeMojibake(token: String) =
        token.none(::isHebrew) && token.any { it.code in 0x80..0xFF || it.code in 0x2018..0x203A || it.code == 0x0152 || it.code == 0x0153 || it.code == 0x0160 || it.code == 0x017D || it.code == 0x2DC }

    private fun fixToken(token: String): String {
        if (token.length < 2 || !looksLikeMojibake(token)) return token
        val bytes = toBytes(token) ?: return token
        // UTF-8 שנקרא כ-Latin-1: פענוח קפדני מצליח רק על רצף אמיתי
        val utf8 = runCatching {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes)).toString()
        }.getOrNull()
        if (utf8 != null && hebrewCount(utf8) >= 1 && hebrewRatio(utf8) >= 0.8) return utf8
        // windows-1255 שנקרא כ-Latin-1
        val cp = CP1255 ?: return token
        val heb = try {
            String(bytes, cp)
        } catch (e: CharacterCodingException) {
            return token
        }
        return if (hebrewCount(heb) >= 2 && hebrewRatio(heb) >= 0.8) heb else token
    }

    /** מתקן ג'יבריש שנוצר מקידוד עברי שנקרא בטעות כ-Latin-1 (windows-1255 או UTF-8). */
    fun fixMojibake(s: String): String {
        if (s.isEmpty() || s.none { it.code >= 0x80 }) return s
        return s.split(' ').joinToString(" ") { fixToken(it) }
    }

    fun levenshtein(a: String, b: String, limit: Int = Int.MAX_VALUE): Int {
        if (a == b) return 0
        if (kotlin.math.abs(a.length - b.length) > limit) return limit + 1
        var prev = IntArray(b.length + 1) { it }
        var cur = IntArray(b.length + 1)
        for (i in 1..a.length) {
            cur[0] = i
            var rowMin = cur[0]
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + cost)
                if (cur[j] < rowMin) rowMin = cur[j]
            }
            if (rowMin > limit) return limit + 1
            val t = prev; prev = cur; cur = t
        }
        return prev[b.length]
    }
}
