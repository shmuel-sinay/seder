package il.songsorter.app

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import il.songsorter.core.CommunityCheck
import il.songsorter.core.CommunityPacks
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * הורדת רשימת הזמרים שאושרה בשרת הקהילה (`GET /pack`). רק כשהמשתמש לוחץ, לא ברקע.
 * הכתובת נגזרת מכתובת השליחה שנקבעה בבנייה, ולכן אי אפשר להפנות את האפליקציה לשרת אחר.
 * HTTPS בלבד, בלי מעקב אחרי הפניות, קריאה עד גבול גודל קשיח, ובדיקת החבילה בליבה (CommunityPacks.parse).
 */
object CommunityUpdater {
    /** כתובת החבילה: אותו שרת, `/pack` במקום `/contributions`. ריק אם לא הוגדר. */
    internal fun packUrl(endpoint: String): String =
        if (endpoint.endsWith("/contributions")) endpoint.removeSuffix("/contributions") + "/pack" else ""

    val url: String get() = packUrl(BuildConfig.COMMUNITY_URL)
    val configured: Boolean get() = url.isNotBlank()

    fun fetch(ctx: Context): CommunityCheck {
        if (!configured) return CommunityCheck(null, "שרת הקהילה לא הוגדר")
        if (!Uploader.allowed(url, BuildConfig.DEBUG)) return CommunityCheck(null, "כתובת השרת חייבת להתחיל ב-https://")
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return CommunityCheck(null, "אין חיבור לרשת")
        if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) return CommunityCheck(null, "אין חיבור לאינטרנט")
        return try {
            val c = URL(url).openConnection() as HttpURLConnection
            try {
                c.instanceFollowRedirects = false
                // השרת החינמי "ישן" ומתעורר תוך עד דקה
                c.connectTimeout = 15_000; c.readTimeout = 60_000
                c.setRequestProperty("Accept", "application/json")
                val code = c.responseCode
                if (code != 200) return CommunityCheck(null, "השרת החזיר שגיאה ($code)")
                if (c.url.host != URL(url).host) return CommunityCheck(null, "תשובה מכתובת לא צפויה")
                val type = c.contentType.orEmpty()
                if (!type.startsWith("application/json")) return CommunityCheck(null, "תשובה לא צפויה מהשרת")
                if (c.contentLengthLong > CommunityPacks.MAX_BYTES) return CommunityCheck(null, "החבילה גדולה מדי")
                val bytes = readLimited(c, CommunityPacks.MAX_BYTES) ?: return CommunityCheck(null, "החבילה גדולה מדי")
                CommunityPacks.parse(bytes)
            } finally { c.disconnect() }
        } catch (e: Exception) { CommunityCheck(null, "ההורדה נכשלה: ${e.message}") }
    }

    /** קורא עד max בתים; null אם יש יותר. */
    private fun readLimited(c: HttpURLConnection, max: Int): ByteArray? {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        c.inputStream.use { input ->
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                if (out.size() + n > max) return null
                out.write(buf, 0, n)
            }
        }
        return out.toByteArray()
    }
}
