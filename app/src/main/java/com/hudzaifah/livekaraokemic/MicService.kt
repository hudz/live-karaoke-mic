package com.hudzaifah.livekaraokemic

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.util.Log

class MicService : Service() {
    companion object {
        const val ACTION_START = "com.hudzaifah.livekaraokemic.START"
        const val ACTION_GAIN = "com.hudzaifah.livekaraokemic.GAIN"
        const val EXTRA_GAIN = "gain"
        private const val CHANNEL_ID = "live_mic"
        private const val NOTIFICATION_ID = 101
        private const val TAG = "LiveKaraokeMic"
    }

    @Volatile private var engineStarted = false

    override fun onCreate() {
        super.onCreate()
        NativeAudioEngine.initialize()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_GAIN -> NativeAudioEngine.setGain(
                intent.getIntExtra(EXTRA_GAIN, 100).coerceIn(0, 150) / 100f
            )
            ACTION_START -> startAudio()
        }
        return START_NOT_STICKY
    }

    private fun startAudio() {
        if (engineStarted) return
        createChannel()
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE or
                    android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }

        Thread({
            val result = NativeAudioEngine.start()
            if (result) {
                engineStarted = true
                Log.i(TAG, "Oboe audio engine started")
            } else {
                Log.e(TAG, "Oboe audio engine failed to start")
                stopSelf()
            }
        }, "OboeStart").start()
    }

    override fun onDestroy() {
        NativeAudioEngine.stop()
        engineStarted = false
        super.onDestroy()
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(CHANNEL_ID, "Live microphone", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CHANNEL_ID) else Notification.Builder(this)
        return builder.setContentTitle("Live Karaoke Mic")
            .setContentText("Low-latency microphone is active")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setOngoing(true)
            .build()
    }
}
