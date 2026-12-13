package com.axolet.tandem

import android.app.PendingIntent
import android.content.Intent
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService

class PlaybackService : MediaSessionService() {
    private var session: MediaSession? = null

    @OptIn(UnstableApi::class)
    override fun onCreate() {
        super.onCreate()
        val launchIntent = Intent(this, MainActivity::class.java)
        val pendingIntent = PendingIntent.getActivity(this, 0, launchIntent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        session = MediaSession.Builder(this, (application as TandemApplication).player)
            .setSessionActivity(pendingIntent)
            .setCallback(object : MediaSession.Callback {
                /**
                 * The service is exported because the system's media controls reach the player
                 * through it. The library's default lets every installed app connect as well,
                 * which would let any of them read what is playing, the stream address
                 * included, and stop or replace it. Only trusted system controllers (SystemUI,
                 * Bluetooth, Auto) and this app's notification controller are let in.
                 */
                override fun onConnect(
                    session: MediaSession,
                    controller: MediaSession.ControllerInfo,
                ): MediaSession.ConnectionResult =
                    if (
                        controller.isTrusted ||
                        controller.packageName == packageName ||
                        session.isMediaNotificationController(controller)
                    ) {
                        super.onConnect(session, controller)
                    } else {
                        MediaSession.ConnectionResult.reject()
                    }
            })
            .build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        (application as TandemApplication).player.pause()
        stopSelf()
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        session?.release()
        session = null
        super.onDestroy()
    }
}
