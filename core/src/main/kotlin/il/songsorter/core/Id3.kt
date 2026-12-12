package il.songsorter.core

import java.io.File
import java.io.RandomAccessFile
import java.nio.charset.Charset

data class Id3Tags(
    val title: String? = null,
    val artist: String? = null,
    val albumArtist: String? = null,
    val album: String? = null,
    val track: Int? = null,
    val tagEnd: Long = 0,
    val version: Int = 0,
)

data class Mp3Info(val durationSec: Double?, val bitrateKbps: Int?)

/** קורא תגיות ID3v1/v2 (גם v2.2) ופרטי MPEG, בלי ספריות חיצוניות. טקסט עברי ישן מתוקן אוטומטית. */
object Id3 {
    private fun syncsafe(b: ByteArray, off: Int) =
        ((b[off].toInt() and 0x7F) shl 21) or ((b[off + 1].toInt() and 0x7F) shl 14) or ((b[off + 2].toInt() and 0x7F) shl 7) or (b[off + 3].toInt() and 0x7F)

    private fun be32(b: ByteArray, off: Int) =
        ((b[off].toInt() and 0xFF) shl 24) or ((b[off + 1].toInt() and 0xFF) shl 16) or ((b[off + 2].toInt() and 0xFF) shl 8) or (b[off + 3].toInt() and 0xFF)

    fun decodeText(data: ByteArray, off: Int = 0, len: Int = data.size - off): String? {
        if (len <= 0) return null
        val enc = data[off].toInt()
        val body = data.copyOfRange(off + 1, off + len)
        val s = when (enc) {
            1 -> decodeUtf16Bom(body)
            2 -> String(body, Charsets.UTF_16BE)
            3 -> String(body, Charsets.UTF_8)
            else -> Text.fixMojibake(String(body, Charsets.ISO_8859_1))
        }
        val parts = s.split('\u0000').map { it.trim() }.filter { it.isNotEmpty() }
        return parts.joinToString("; ").ifEmpty { null }
    }

    private fun decodeUtf16Bom(b: ByteArray): String {
        if (b.size >= 2) {
            val b0 = b[0].toInt() and 0xFF; val b1 = b[1].toInt() and 0xFF
            if (b0 == 0xFF && b1 == 0xFE) return String(b, 2, b.size - 2, Charsets.UTF_16LE)
            if (b0 == 0xFE && b1 == 0xFF) return String(b, 2, b.size - 2, Charsets.UTF_16BE)
        }
        return String(b, Charsets.UTF_16LE)
    }

    private val ID_MAP = mapOf(
        "TIT2" to "title", "TT2" to "title", "TPE1" to "artist", "TP1" to "artist",
        "TPE2" to "albumArtist", "TP2" to "albumArtist", "TALB" to "album", "TAL" to "album", "TRCK" to "track", "TRK" to "track",
    )

    fun read(file: File): Id3Tags = try {
        RandomAccessFile(file, "r").use { read(it) }
    } catch (e: Exception) { Id3Tags() }

    private fun read(raf: RandomAccessFile): Id3Tags {
        val fields = HashMap<String, String>()
        var tagEnd = 0L
        var version = 0
        val head = ByteArray(10)
        if (raf.length() >= 10) {
            raf.seek(0); raf.readFully(head)
            if (head[0] == 'I'.code.toByte() && head[1] == 'D'.code.toByte() && head[2] == '3'.code.toByte()) {
                version = head[3].toInt()
                val flags = head[5].toInt() and 0xFF
                val size = syncsafe(head, 6)
                tagEnd = 10L + size + (if (version == 4 && flags and 0x10 != 0) 10 else 0)
                var pos = 10L
                if (flags and 0x40 != 0) { // כותרת מורחבת
                    val ext = ByteArray(4); raf.seek(pos); raf.readFully(ext)
                    pos += if (version == 4) syncsafe(ext, 0) else be32(ext, 0) + 4
                }
                val idLen = if (version == 2) 3 else 4
                val hdrLen = if (version == 2) 6 else 10
                val limit = 10L + size
                while (pos + hdrLen <= limit) {
                    val fh = ByteArray(hdrLen); raf.seek(pos); raf.readFully(fh)
                    if (fh[0].toInt() == 0) break
                    val id = String(fh, 0, idLen, Charsets.ISO_8859_1)
                    val fsize = when (version) {
                        2 -> ((fh[3].toInt() and 0xFF) shl 16) or ((fh[4].toInt() and 0xFF) shl 8) or (fh[5].toInt() and 0xFF)
                        4 -> syncsafe(fh, 4)
                        else -> be32(fh, 4)
                    }
                    if (fsize <= 0 || pos + hdrLen + fsize > limit) break
                    val key = ID_MAP[id]
                    if (key != null && !fields.containsKey(key) && fsize < 8192) {
                        val data = ByteArray(fsize); raf.seek(pos + hdrLen); raf.readFully(data)
                        decodeText(data)?.let { fields[key] = it }
                    }
                    pos += hdrLen + fsize
                }
            }
        }
        if (raf.length() >= 128) { // ID3v1 כגיבוי
            val v1 = ByteArray(128); raf.seek(raf.length() - 128); raf.readFully(v1)
            if (v1[0] == 'T'.code.toByte() && v1[1] == 'A'.code.toByte() && v1[2] == 'G'.code.toByte()) {
                fun field(o: Int, l: Int) = Text.fixMojibake(String(v1, o, l, Charsets.ISO_8859_1)).trim('\u0000', ' ').ifEmpty { null }
                field(3, 30)?.let { fields.putIfAbsent("title", it) }
                field(33, 30)?.let { fields.putIfAbsent("artist", it) }
                field(63, 30)?.let { fields.putIfAbsent("album", it) }
            }
        }
        return Id3Tags(
            fields["title"], fields["artist"], fields["albumArtist"], fields["album"],
            fields["track"]?.substringBefore('/')?.trim()?.toIntOrNull(), tagEnd, version,
        )
    }

    // ---------- פרטי MPEG ----------

    private val BR_V1_L3 = intArrayOf(0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320)
    private val BR_V2_L3 = intArrayOf(0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160)
    private val SR = arrayOf(intArrayOf(44100, 48000, 32000), intArrayOf(22050, 24000, 16000), intArrayOf(11025, 12000, 8000))

    fun mp3Info(file: File, tagEnd: Long): Mp3Info = try {
        RandomAccessFile(file, "r").use { raf ->
            val len = raf.length()
            val scan = ByteArray(minOf(65536L, len - tagEnd).toInt().coerceAtLeast(0))
            raf.seek(tagEnd); raf.readFully(scan)
            var i = 0
            var result = Mp3Info(null, null)
            while (i + 4 < scan.size) {
                val h = be32(scan, i)
                if ((h ushr 21) and 0x7FF == 0x7FF) {
                    val vBits = (h ushr 19) and 3; val lBits = (h ushr 17) and 3
                    val brIdx = (h ushr 12) and 15; val srIdx = (h ushr 10) and 3
                    if (vBits != 1 && lBits == 1 && brIdx in 1..14 && srIdx != 3) {
                        val v1 = vBits == 3
                        val sr = SR[if (v1) 0 else if (vBits == 2) 1 else 2][srIdx]
                        val br = (if (v1) BR_V1_L3 else BR_V2_L3)[brIdx]
                        val spf = if (v1) 1152 else 576
                        val mono = ((h ushr 6) and 3) == 3
                        val xingOff = i + 4 + if (v1) (if (mono) 17 else 32) else (if (mono) 9 else 17)
                        var frames = -1
                        if (xingOff + 12 <= scan.size) {
                            val tag = String(scan, xingOff, 4, Charsets.ISO_8859_1)
                            if ((tag == "Xing" || tag == "Info") && (scan[xingOff + 7].toInt() and 1) == 1) frames = be32(scan, xingOff + 8)
                        }
                        val audioBytes = len - tagEnd - i
                        result = if (frames > 0) {
                            val dur = frames.toDouble() * spf / sr
                            Mp3Info(dur, (audioBytes * 8 / dur / 1000).toInt())
                        } else Mp3Info(audioBytes * 8.0 / (br * 1000.0), br)
                        break
                    }
                }
                i++
            }
            result
        }
    } catch (e: Exception) { Mp3Info(null, null) }
}

data class TagEdit(val title: String? = null, val artist: String? = null, val albumArtist: String? = null, val album: String? = null)

/** כתיבת תגיות לקובצי MP3: מחליף רק את ארבע המסגרות שנבחרו ושומר כל מסגרת אחרת (כולל תמונת עטיפה) כמות שהיא. */
object Id3Writer {
    private fun syncsafeBytes(n: Int) = byteArrayOf(((n shr 21) and 0x7F).toByte(), ((n shr 14) and 0x7F).toByte(), ((n shr 7) and 0x7F).toByte(), (n and 0x7F).toByte())
    private fun be32Bytes(n: Int) = byteArrayOf((n ushr 24).toByte(), (n ushr 16).toByte(), (n ushr 8).toByte(), n.toByte())

    private class Frame(val id: String, val flags: ByteArray, val data: ByteArray)

    private fun textFrame(id: String, text: String, v4: Boolean): Frame {
        val body = if (v4) byteArrayOf(3) + text.toByteArray(Charsets.UTF_8)
        else byteArrayOf(1, 0xFF.toByte(), 0xFE.toByte()) + text.toByteArray(Charsets.UTF_16LE)
        return Frame(id, byteArrayOf(0, 0), body)
    }

    private fun replaceFile(file: File, newBytes: ByteArray): Boolean {
        // אטומי: כותבים קובץ זמני ומאמתים את גודלו, מעבירים את המקור ל-.bak, מחליפים, ורק אז מוחקים את הגיבוי.
        val tmp = File(file.parentFile, file.name + ".tmp-songsorter")
        val bak = File(file.parentFile, file.name + ".bak-songsorter")
        tmp.writeBytes(newBytes)
        if (tmp.length() != newBytes.size.toLong()) { tmp.delete(); return false }
        val modified = file.lastModified()
        bak.delete()
        if (!file.renameTo(bak)) { tmp.delete(); return false }
        if (!tmp.renameTo(file)) {
            // החזרת המקור אם ההחלפה נכשלה
            bak.renameTo(file); tmp.delete(); return false
        }
        file.setLastModified(modified)
        bak.delete()
        return true
    }

    private fun currentTagEnd(bytes: ByteArray): Int {
        if (bytes.size < 10 || bytes[0] != 'I'.code.toByte() || bytes[1] != 'D'.code.toByte() || bytes[2] != '3'.code.toByte()) return 0
        val size = ((bytes[6].toInt() and 0x7F) shl 21) or ((bytes[7].toInt() and 0x7F) shl 14) or ((bytes[8].toInt() and 0x7F) shl 7) or (bytes[9].toInt() and 0x7F)
        val footer = if (bytes[3].toInt() == 4 && (bytes[5].toInt() and 0x10) != 0) 10 else 0
        return (10 + size + footer).coerceAtMost(bytes.size)
    }

    /** מחזיר את אזור התגית הישנה מהגיבוי: מחליף את התגית הנוכחית בה (או מסיר תגית אם הגיבוי ריק). */
    fun restore(file: File, backup: File): Boolean {
        if (!file.isFile || !backup.isFile) return false
        val bytes = file.readBytes()
        return replaceFile(file, backup.readBytes() + bytes.copyOfRange(currentTagEnd(bytes), bytes.size))
    }

    /** מחזיר true אם נכתב. מסרב (false) לתגיות v2.2 ולתגיות עם unsynchronisation, כדי לא לפגוע בקובץ. אם backupTo ניתן, התגית הישנה נשמרת בו. */
    fun write(file: File, edit: TagEdit, backupTo: File? = null): Boolean {
        val bytes = file.readBytes()
        var version = 3
        var oldEnd = 0
        val kept = ArrayList<Frame>()
        if (bytes.size >= 10 && bytes[0] == 'I'.code.toByte() && bytes[1] == 'D'.code.toByte() && bytes[2] == '3'.code.toByte()) {
            version = bytes[3].toInt()
            val flags = bytes[5].toInt() and 0xFF
            if (version !in 3..4 || flags and 0x80 != 0 || flags and 0x40 != 0) return false
            val size = ((bytes[6].toInt() and 0x7F) shl 21) or ((bytes[7].toInt() and 0x7F) shl 14) or ((bytes[8].toInt() and 0x7F) shl 7) or (bytes[9].toInt() and 0x7F)
            oldEnd = 10 + size + (if (version == 4 && flags and 0x10 != 0) 10 else 0)
            if (oldEnd > bytes.size) return false
            var pos = 10
            val limit = 10 + size
            while (pos + 10 <= limit) {
                if (bytes[pos].toInt() == 0) break
                val id = String(bytes, pos, 4, Charsets.ISO_8859_1)
                val fsize = if (version == 4) ((bytes[pos + 4].toInt() and 0x7F) shl 21) or ((bytes[pos + 5].toInt() and 0x7F) shl 14) or ((bytes[pos + 6].toInt() and 0x7F) shl 7) or (bytes[pos + 7].toInt() and 0x7F)
                else ((bytes[pos + 4].toInt() and 0xFF) shl 24) or ((bytes[pos + 5].toInt() and 0xFF) shl 16) or ((bytes[pos + 6].toInt() and 0xFF) shl 8) or (bytes[pos + 7].toInt() and 0xFF)
                if (fsize < 0 || pos + 10 + fsize > limit) return false
                kept.add(Frame(id, bytes.copyOfRange(pos + 8, pos + 10), bytes.copyOfRange(pos + 10, pos + 10 + fsize)))
                pos += 10 + fsize
            }
        }
        val v4 = version == 4
        val replace = mapOf("TIT2" to edit.title, "TPE1" to edit.artist, "TPE2" to edit.albumArtist, "TALB" to edit.album).filterValues { !it.isNullOrBlank() }
        val frames = kept.filter { it.id !in replace.keys }.toMutableList()
        replace.forEach { (id, v) -> frames.add(textFrame(id, v!!, v4)) }

        val body = java.io.ByteArrayOutputStream()
        for (f in frames) {
            body.write(f.id.toByteArray(Charsets.ISO_8859_1))
            body.write(if (v4) syncsafeBytes(f.data.size) else be32Bytes(f.data.size))
            body.write(f.flags)
            body.write(f.data)
        }
        val out = java.io.ByteArrayOutputStream()
        out.write(byteArrayOf('I'.code.toByte(), 'D'.code.toByte(), '3'.code.toByte(), version.toByte(), 0, 0))
        out.write(syncsafeBytes(body.size()))
        out.write(body.toByteArray())
        out.write(bytes, oldEnd, bytes.size - oldEnd)

        if (backupTo != null) { backupTo.parentFile?.mkdirs(); backupTo.writeBytes(bytes.copyOfRange(0, oldEnd)) }
        return replaceFile(file, out.toByteArray())
    }
}
