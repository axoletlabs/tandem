package com.axolet.cinepair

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
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat

/**
 * Keeps a LAN room alive while Cinepair is backgrounded.
 *
 * The room itself lives in [com.axolet.cinepair.sync.WatchRoom]; this service only holds the
 * process in a foreground state (and shows the quiet "Room open" notification Android requires)
 * so the host's TCP listener is not frozen or reclaimed the moment the app loses focus.
 */
class RoomService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startInForeground()
        return START_STICKY
    }

    /**
     * Android 15 caps a dataSync foreground service at six hours a day. A room that nobody has
     * touched for that long is dormant anyway, so stop cleanly instead of letting the system
     * kill the process under it. The room rebinds from the persisted session on the next launch.
     */
    override fun onTimeout(startId: Int) {
        stopSelf(startId)
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        stopSelf(startId)
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // The process is going away with the task; the room will rebind on the next launch from
        // the persisted session rather than keep an empty notification forever.
        stopSelf()
        super.onTaskRemoved(rootIntent)
    }

    private fun startInForeground() {
        val manager = getSystemService(NotificationManager::class.java)
        if (manager != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Open rooms",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "Keeps a watch-together room reachable in the background."
                setShowBadge(false)
            }
            manager.createNotificationChannel(channel)
        }

        val open = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_cinepair_notification)
            .setContentTitle("Room open")
            .setContentText("Guests can still join Cinepair while the app is in the background.")
            .setContentIntent(open)
            .setOngoing(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .build()

        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, type)
    }

    companion object {
        private const val CHANNEL_ID = "cinepair.room"
        private const val NOTIFICATION_ID = 4202

        fun start(context: Context) {
            runCatching {
                val intent = Intent(context, RoomService::class.java)
                // From Android 8 a service started while the app is in the background must go
                // foreground within seconds; start it explicitly that way.
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            }
        }

        fun stop(context: Context) {
            runCatching {
                context.stopService(Intent(context, RoomService::class.java))
            }
        }
    }
}
