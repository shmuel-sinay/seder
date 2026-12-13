package il.songsorter.app

import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaCodec
import android.media.MediaMetadataRetriever
import il.songsorter.core.Acoustic
import il.songsorter.core.AudioFeatures
import il.songsorter.core.Bpm
import il.songsorter.core.Exclusions
import il.songsorter.core.Id3
import il.songsorter.core.TrackInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

object Scanner {
    private val AUDIO = setOf("mp3", "m4a", "aac", "flac", "wav", "ogg", "wma")

    /** אוסף את כל קבצי השמע תחת התיקיות, מדלג על תיקיות מוחרגות ותיקיות עם .nomedia. */
    fun listAudio(roots: List<String>, ex: Exclusions): List<File> {
        val out = ArrayList<File>()
        val stack = ArrayDeque<File>()
        roots.forEach { stack.add(File(it)) }
        while (stack.isNotEmpty()) {
            val dir = stack.removeLast()
            val children = dir.listFiles() ?: continue
            if (children.any { it.name == ".nomedia" }) continue
            for (c in children) {
                if (c.isDirectory) {
                    if (!ex.isExcludedDirName(c.name) && !ex.isExcludedPath(c.path.replace('\\', '/'))) stack.add(c)
                } else if (c.extension.lowercase() in AUDIO && c.length() > 0) out.add(c)
            }
        }
        return out
    }

    suspend fun scan(roots: List<String>, ex: Exclusions, onProgress: (done: Int, total: Int) -> Unit): List<TrackInfo> = withContext(Dispatchers.IO) {
        val files = listAudio(roots, ex)
        val done = AtomicInteger(0)
        val gate = Semaphore(4)
        onProgress(0, files.size)
        coroutineScope2 {
            files.map { f ->
                async {
                    gate.withPermit {
                        val info = runCatching { readInfo(f) }.getOrElse { TrackInfo(f.path.replace('\\', '/'), f.length()) }
                        onProgress(done.incrementAndGet(), files.size)
                        info
                    }
                }
            }.awaitAll()
        }
    }

    private suspend fun <T> coroutineScope2(block: suspend CoroutineScope.() -> T): T = kotlinx.coroutines.coroutineScope(block)

    fun readInfo(f: File): TrackInfo {
        val path = f.path.replace('\\', '/')
        if (f.extension.equals("mp3", true)) {
            val tags = Id3.read(f)
            val info = Id3.mp3Info(f, tags.tagEnd)
            val needFallback = info.durationSec == null
            val extra = if (needFallback) mmr(f) else null
            return TrackInfo(path, f.length(), info.durationSec ?: extra?.durationSec, info.bitrateKbps ?: extra?.bitrateKbps,
                tags.title, tags.artist, tags.albumArtist, tags.album, tags.track)
        }
        return mmr(f) ?: TrackInfo(path, f.length())
    }

    private fun mmr(f: File): TrackInfo? {
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(f.path)
            fun s(k: Int) = r.extractMetadata(k)?.takeIf { it.isNotBlank() }
            TrackInfo(
                f.path.replace('\\', '/'), f.length(),
                s(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?.let { it / 1000.0 },
                s(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toIntOrNull()?.let { it / 1000 },
                s(MediaMetadataRetriever.METADATA_KEY_TITLE), s(MediaMetadataRetriever.METADATA_KEY_ARTIST),
                s(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST), s(MediaMetadataRetriever.METADATA_KEY_ALBUM),
                s(MediaMetadataRetriever.METADATA_KEY_CD_TRACK_NUMBER)?.substringBefore('/')?.toIntOrNull(),
            )
        } catch (e: Exception) { null } finally { runCatching { r.release() } }
    }
}

/** פענוח קטע מהשיר ל-PCM מונו בקצב נמוך. הכל על המכשיר, בלי רשת. משמש לניתוח קצב ולהתאמה אקוסטית. */
object MoodAnalyzer {
    private const val TARGET_RATE = 11025

    class Decoded(val samples: FloatArray, val rate: Int)

    /** חלון קצר (20 שניות) ומגבלת זמן קשיחה לכל קובץ, כדי שקובץ פגום לא יתקע סריקה של אלפי שירים. */
    private const val MAX_MS_PER_FILE = 4_000L

    fun decode(path: String, startSec: Int = 25, seconds: Int = 20): Decoded? {
        val ex = MediaExtractor()
        var codec: MediaCodec? = null
        return try {
            ex.setDataSource(path)
            val idx = (0 until ex.trackCount).firstOrNull { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true } ?: return null
            ex.selectTrack(idx)
            val fmt = ex.getTrackFormat(idx)
            val durUs = if (fmt.containsKey(MediaFormat.KEY_DURATION)) fmt.getLong(MediaFormat.KEY_DURATION) else 0L
            val start = if (durUs > (startSec + seconds) * 1_000_000L) startSec * 1_000_000L else 0L
            ex.seekTo(start, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
            var sr = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var ch = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            codec = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME)!!)
            codec.configure(fmt, null, null, 0)
            codec.start()
            val info = MediaCodec.BufferInfo()
            val block = (sr / TARGET_RATE).coerceAtLeast(1)
            val out = FloatArray(TARGET_RATE * seconds)
            var n = 0
            var acc = 0f; var accN = 0
            var inputDone = false; var outputDone = false
            val deadline = System.currentTimeMillis() + MAX_MS_PER_FILE
            while (!outputDone && n < out.size && System.currentTimeMillis() < deadline) {
                if (!inputDone) {
                    val i = codec.dequeueInputBuffer(5_000)
                    if (i >= 0) {
                        val buf = codec.getInputBuffer(i)!!
                        val size = ex.readSampleData(buf, 0)
                        if (size < 0) { codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inputDone = true }
                        else { codec.queueInputBuffer(i, 0, size, ex.sampleTime, 0); ex.advance() }
                    }
                }
                val o = codec.dequeueOutputBuffer(info, 5_000)
                if (o >= 0) {
                    val buf = codec.getOutputBuffer(o)!!
                    val shorts = buf.asShortBuffer()
                    val frames = info.size / 2 / ch
                    for (f in 0 until frames) {
                        var m = 0f
                        for (c in 0 until ch) m += shorts.get(f * ch + c) / 32768f
                        acc += m / ch; accN++
                        if (accN == block) { if (n < out.size) out[n++] = acc / block; acc = 0f; accN = 0 }
                    }
                    codec.releaseOutputBuffer(o, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                } else if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val nf = codec.outputFormat
                    sr = nf.getInteger(MediaFormat.KEY_SAMPLE_RATE); ch = nf.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                }
            }
            Decoded(out.copyOf(n), sr / block)
        } catch (e: Exception) { null } finally {
            runCatching { codec?.stop() }; runCatching { codec?.release() }; runCatching { ex.release() }
        }
    }

    fun analyze(path: String): AudioFeatures? = decode(path)?.let { Bpm.analyze(it.samples, it.rate) }

    fun signature(path: String): FloatArray? = decode(path)?.let { Acoustic.signature(it.samples) }?.takeIf { it.isNotEmpty() }

    /** פענוח אחד לשני הניתוחים (חתימה + קצב), לשמירה במטמון. */
    fun analyzeAll(path: String): il.songsorter.core.AcousticEntry {
        val d = decode(path) ?: return il.songsorter.core.AcousticEntry(failed = true)
        val f = Bpm.analyze(d.samples, d.rate)
        val sig = Acoustic.signature(d.samples).takeIf { it.isNotEmpty() }?.toList()
        return il.songsorter.core.AcousticEntry(signature = sig, bpm = f.bpm, energy = f.energy)
    }
}
