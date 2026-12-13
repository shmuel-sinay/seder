package il.songsorter.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.PowerManager

/**
 * שירות קדמה בזמן סריקה, סידור וניתוח שמע: מונע מאנדרואיד לעצור עבודה ארוכה כשהמסך כבה.
 * הרעיון מ-figchevron/SongSorter. העבודה עצמה נשארת ב-ViewModel; השירות רק מחזיק התראה שקטה.
 */
class WorkService : Service() {
    /** מונע מהמעבד להירדם כשהמסך כבוי. משוחרר בסיום, ולכל היותר אחרי שעתיים. */
    private var wake: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        runCatching { wake?.takeIf { it.isHeld }?.release() }
        wake = null
        super.onDestroy()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            // עצירה דרך פקודה ולא stopService: כך היא תמיד מגיעה אחרי startForeground, גם בעבודה קצרה מאוד
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        val text = intent?.getStringExtra(EXTRA_TEXT) ?: "עובד..."
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "עבודה ברקע", NotificationManager.IMPORTANCE_LOW))
        val n = Notification.Builder(this, CHANNEL)
            .setContentTitle("מסדר שירים")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_menu_sort_by_size)
            .setOngoing(true)
            .build()
        startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        if (wake == null) wake = runCatching {
            (getSystemService(Context.POWER_SERVICE) as PowerManager).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "songsorter:work").apply { acquire(2 * 60 * 60 * 1000L) }
        }.getOrNull()
        return START_NOT_STICKY
    }

    companion object {
        private const val CHANNEL = "work"
        private const val ID = 4201
        private const val EXTRA_TEXT = "text"
        private const val ACTION_STOP = "il.songsorter.STOP_WORK"

        fun start(ctx: Context, text: String) {
            runCatching { ctx.startForegroundService(Intent(ctx, WorkService::class.java).putExtra(EXTRA_TEXT, text)) }
        }

        fun stop(ctx: Context) {
            runCatching { ctx.startService(Intent(ctx, WorkService::class.java).setAction(ACTION_STOP)) }
        }
    }
}
