package il.songsorter.app

import android.content.Context

data class UploadResult(val ok: Boolean, val message: String)

/** גרסת "בלי אינטרנט": אין הרשאת רשת באפליקציה בכלל. תרומה אפשרית רק דרך קובץ שמעבירים ידנית. */
object Uploader {
    const val available = false
    @Suppress("UNUSED_PARAMETER")
    fun send(ctx: Context, endpoint: String, json: String, wifiOnly: Boolean) = UploadResult(false, "גרסה זו ללא אינטרנט. אפשר לייצא קובץ ולשלוח אותו ממכשיר אחר.")
}
