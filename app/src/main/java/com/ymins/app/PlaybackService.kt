package com.ymins.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.os.PowerManager

/** Foreground-сервис: держит процесс живым и CPU бодрым во время музыки. */
class PlaybackService : Service() {

    private var wakeLock: PowerManager.WakeLock? = null
    private var track = ""
    private var artist = ""

    companion object {
        const val CHANNEL = "ym_playback"
        const val NOTIF_ID = 42
        const val ACTION_STOP = "com.ymins.app.STOP"
        const val ACTION_NEXT = "com.ymins.app.NEXT"
        const val ACTION_PREV = "com.ymins.app.PREV"
        @Volatile var isPlaying = false
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        intent?.getStringExtra("track")?.let { track = it }
        intent?.getStringExtra("artist")?.let { artist = it }
        when (intent?.action) {
            ACTION_STOP -> { stopPlayback(); return START_NOT_STICKY }
            ACTION_NEXT -> { sendKey("NEXT_TRACK"); return START_STICKY }
            ACTION_PREV -> { sendKey("PREVIOUS_TRACK"); return START_STICKY }
            else -> startPlayback()
        }
        return START_STICKY
    }

    private fun sendKey(code: String) {
        // Через JS эмулируем нажатие next/prev в плеере Яндекса.
        // Реально для нативного нужен KeyEvent injection, это сложно.
        // Для MVP пропускаю.
    }

    private fun startPlayback() {
        isPlaying = true
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "Воспроизведение", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stop = PendingIntent.getService(
            this, 1,
            Intent(this, PlaybackService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val next = PendingIntent.getService(
            this, 2,
            Intent(this, PlaybackService::class.java).setAction(ACTION_NEXT),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val prev = PendingIntent.getService(
            this, 3,
            Intent(this, PlaybackService::class.java).setAction(ACTION_PREV),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val title = if (track.isNotEmpty() && artist.isNotEmpty()) "$track — $artist" else "YM UnCensored"
        val notif = Notification.Builder(this, CHANNEL)
            .setContentTitle(title)
            .setContentText("Играет музыка")
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(android.R.drawable.ic_media_previous, "Prev", prev).build())
            .addAction(Notification.Action.Builder(android.R.drawable.ic_media_pause, "Stop", stop).build())
            .addAction(Notification.Action.Builder(android.R.drawable.ic_media_next, "Next", next).build())
            .setOngoing(true)
            .build()
        try {
            startForeground(NOTIF_ID, notif)
        } catch (_: Exception) {
        }
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        if (wakeLock == null) {
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ym:playback")
                .apply { setReferenceCounted(false) }
        }
        if (wakeLock?.isHeld == false) wakeLock?.acquire()
    }

    private fun stopPlayback() {
        isPlaying = false
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        try { if (wakeLock?.isHeld == true) wakeLock?.release() } catch (_: Exception) {}
        wakeLock = null
        super.onDestroy()
    }
}
