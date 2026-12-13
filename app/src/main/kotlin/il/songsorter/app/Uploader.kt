package il.songsorter.app

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import java.net.HttpURLConnection
import java.net.URL

data class UploadResult(val ok: Boolean, val message: String)

/**
 * שליחת לקחים לשרת הקהילה. נקראת רק אחרי שהמשתמש אישר בסוף סידור.
 * HTTPS בלבד (בגרסת debug מותר גם שרת מקומי באמולטור). הכתובת נקבעת בבנייה (BuildConfig.COMMUNITY_URL).
 */
object Uploader {
    val endpoint: String get() = BuildConfig.COMMUNITY_URL
    val configured: Boolean get() = endpoint.isNotBlank()

    internal fun allowed(url: String, debug: Boolean): Boolean =
        url.startsWith("https://") || (debug && (url.startsWith("http://10.0.2.2") || url.startsWith("http://localhost")))

    fun send(ctx: Context, json: String): UploadResult {
        if (!configured) return UploadResult(false, "שרת הקהילה עדיין לא הוגדר")
        if (!allowed(endpoint, BuildConfig.DEBUG)) return UploadResult(false, "כתובת השרת חייבת להתחיל ב-https://")
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return UploadResult(false, "אין חיבור לרשת")
        if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) return UploadResult(false, "אין חיבור לאינטרנט")
        return try {
            val c = URL(endpoint).openConnection() as HttpURLConnection
            c.requestMethod = "POST"
            c.connectTimeout = 10_000; c.readTimeout = 15_000
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            c.outputStream.use { it.write(json.toByteArray(Charsets.UTF_8)) }
            val code = c.responseCode
            c.disconnect()
            if (code in 200..299) UploadResult(true, "נשלח. תודה שעזרת!") else UploadResult(false, "השרת החזיר שגיאה ($code)")
        } catch (e: Exception) { UploadResult(false, "השליחה נכשלה: ${e.message}") }
    }
}
