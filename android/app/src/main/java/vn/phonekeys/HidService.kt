package vn.phonekeys

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder

/** Giữ một thiết bị HID duy nhất cho cả app, sống cùng dịch vụ nền. */
object Hub {
    @SuppressLint("StaticFieldLeak")
    private var dev: HidDevice? = null

    fun hid(ctx: Context): HidDevice = dev ?: HidDevice(ctx.applicationContext).also { dev = it }

    fun release() {
        dev?.stop()
        dev = null
    }
}

/**
 * Dịch vụ nền (có thông báo) giữ kết nối Bluetooth khi tắt màn hình hoặc chuyển app.
 * Không có nó, Android có thể ngắt thiết bị ảo khi app bị đưa xuống nền.
 */
class HidService : Service() {

    companion object {
        const val ACTION_STOP = "vn.phonekeys.STOP"
        const val ACTION_STOPPED = "vn.phonekeys.STOPPED"
        private const val CHANNEL = "hid"

        fun start(ctx: Context) {
            ctx.startForegroundService(Intent(ctx, HidService::class.java))
        }

        fun stop(ctx: Context) {
            ctx.startService(Intent(ctx, HidService::class.java).setAction(ACTION_STOP))
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            Hub.release()
            sendBroadcast(Intent(ACTION_STOPPED).setPackage(packageName))
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        val n = buildNotification()
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
            } else {
                startForeground(1, n)
            }
        } catch (e: Exception) {
            // Thiếu quyền Bluetooth → không chạy nền được, app vẫn dùng được khi mở
            stopSelf()
            return START_NOT_STICKY
        }
        Hub.hid(this).start()
        return START_STICKY
    }

    private fun buildNotification(): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Kết nối Bluetooth", NotificationManager.IMPORTANCE_LOW)
        )
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, HidService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentTitle("PhoneKeys đang giữ kết nối")
            .setContentText("Bàn phím, chuột và tay cầm vẫn nối khi tắt màn hình")
            .setOngoing(true)
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, "Thoát", stop).build())
            .build()
    }
}
