package il.songsorter.app

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import java.net.HttpURLConnection
import java.net.URL

data class UploadResult(val ok: Boolean, val message: String)

/**
 * שליחה אופציונלית של תרומה לציבור. נקראת רק אחרי שהמשתמש ראה את התוכן המדויק ואישר.
 * רק HTTPS, רק לכתובת שהמשתמש הגדיר בעצמו, ורק ב-Wi-Fi אם הוגדר כך.
 */
object Uploader {
    const val available = true

    fun send(ctx: Context, endpoint: String, json: String, wifiOnly: Boolean): UploadResult {
        if (!endpoint.startsWith("https://")) return UploadResult(false, "כתובת השרת חייבת להתחיל ב-https://")
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return UploadResult(false, "אין חיבור לרשת")
        if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) return UploadResult(false, "אין חיבור לאינטרנט")
        if (wifiOnly && !caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return UploadResult(false, "השליחה מוגדרת ל-Wi-Fi בלבד")
        return try {
            val c = URL(endpoint).openConnection() as HttpURLConnection
            c.requestMethod = "POST"
            c.connectTimeout = 10_000; c.readTimeout = 15_000
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            c.outputStream.use { it.write(json.toByteArray(Charsets.UTF_8)) }
            val code = c.responseCode
            c.disconnect()
            if (code in 200..299) UploadResult(true, "התרומה נשלחה. תודה!") else UploadResult(false, "השרת החזיר שגיאה ($code)")
        } catch (e: Exception) { UploadResult(false, "השליחה נכשלה: ${e.message}") }
    }
}
