package il.songsorter.core

import kotlin.math.abs
import kotlin.math.sqrt

enum class Mood(val label: String) { CALM("שקט ורגוע"), MEDIUM("בינוני"), RHYTHMIC("קצבי ושמח") }

data class AudioFeatures(val bpm: Double?, val energy: Double)

/**
 * הערכת קצב (BPM) ואנרגיה מדגימות PCM מונו, ללא אינטרנט וללא ספריות.
 * שיטה: מעטפת התחלות (הפרש חיובי של אנרגיה בחלונות קצרים) + אוטוקורלציה בטווח 60-200 פעימות לדקה.
 */
object Bpm {
    private const val HOP = 256

    fun analyze(samples: FloatArray, sampleRate: Int): AudioFeatures {
        if (samples.size < sampleRate * 4) return AudioFeatures(null, rms(samples, 0, samples.size))
        val frames = samples.size / HOP
        val env = DoubleArray(frames)
        for (i in 0 until frames) env[i] = rms(samples, i * HOP, HOP)
        val onset = DoubleArray(frames)
        for (i in 1 until frames) onset[i] = maxOf(0.0, env[i] - env[i - 1])
        val mean = onset.average()
        for (i in onset.indices) onset[i] -= mean

        val fps = sampleRate.toDouble() / HOP
        val minLag = (fps * 60 / 200).toInt().coerceAtLeast(1)
        val maxLag = (fps * 60 / 60).toInt().coerceAtMost(frames / 2)
        var best = -1.0; var bestLag = 0
        val scores = DoubleArray(maxLag + 2)
        for (lag in minLag..maxLag) {
            var sum = 0.0
            for (i in lag until frames) sum += onset[i] * onset[i - lag]
            scores[lag] = sum / (frames - lag)
        }
        for (lag in minLag..maxLag) {
            // תמיכה גם בכפולות: פעימה אמיתית מחזקת את הכפולה שלה
            val s = scores[lag] + 0.5 * (if (lag * 2 <= maxLag) scores[lag * 2] else 0.0)
            if (s > best) { best = s; bestLag = lag }
        }
        if (bestLag == 0 || best <= 0) return AudioFeatures(null, rms(samples, 0, samples.size))
        var bpm = 60.0 * fps / bestLag
        while (bpm < 70) bpm *= 2
        while (bpm > 180) bpm /= 2
        return AudioFeatures(Math.round(bpm * 10) / 10.0, rms(samples, 0, samples.size))
    }

    private fun rms(a: FloatArray, from: Int, len: Int): Double {
        if (len <= 0) return 0.0
        var s = 0.0
        for (i in from until minOf(a.size, from + len)) s += a[i] * a[i]
        return sqrt(s / len)
    }

    fun mood(f: AudioFeatures): Mood? {
        val bpm = f.bpm ?: return null
        return when {
            bpm < 90 && f.energy < 0.2 -> Mood.CALM
            bpm < 90 -> Mood.MEDIUM
            bpm >= 120 -> Mood.RHYTHMIC
            else -> Mood.MEDIUM
        }
    }

    fun within(a: Double, b: Double, tol: Double) = abs(a - b) <= tol
}
