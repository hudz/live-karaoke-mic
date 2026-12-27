package com.hudzaifah.livekaraokemic

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.os.Build
import android.os.IBinder
import android.os.Process
import kotlin.concurrent.thread
import kotlin.math.roundToInt

class MicService : Service() {
    companion object {
        const val ACTION_START = "com.hudzaifah.livekaraokemic.START"
        const val ACTION_GAIN = "com.hudzaifah.livekaraokemic.GAIN"
        const val EXTRA_GAIN = "gain"
        private const val CHANNEL_ID = "live_mic"
        private const val NOTIFICATION_ID = 101
    }
    @Volatile private var running = false
    @Volatile private var gain = 1.0f
    private var worker: Thread? = null
    private var recorder: AudioRecord? = null
    private var player: AudioTrack? = null
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_GAIN -> gain = (intent.getIntExtra(EXTRA_GAIN, 100).coerceIn(0, 150)) / 100f
            ACTION_START -> startAudio()
        }
        return START_NOT_STICKY
    }

    private fun startAudio() {
        if (running || worker?.isAlive == true) return
        createChannel()
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIFICATION_ID, notification,
                android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE or
                    android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        } else startForeground(NOTIFICATION_ID, notification)

        running = true
        worker = thread(name = "KaraokeAudio") {
            Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
            val sampleRate = 48000
            val inputMin = AudioRecord.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            val outputMin = AudioTrack.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
            if (inputMin <= 0 || outputMin <= 0) {
                running = false
                stopSelf()
                return@thread
            }
            val chunkSamples = 480
            try {
                val input = AudioRecord.Builder()
                    .setAudioSource(MediaRecorder.AudioSource.MIC)
                    .setAudioFormat(AudioFormat.Builder().setSampleRate(sampleRate)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_IN_MONO).build())
                    .setBufferSizeInBytes(maxOf(inputMin, chunkSamples * 2)).build()
                val output = AudioTrack.Builder()
                    .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                    .setAudioFormat(AudioFormat.Builder().setSampleRate(sampleRate)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                    .setBufferSizeInBytes(maxOf(outputMin, chunkSamples * 4))
                    .setTransferMode(AudioTrack.MODE_STREAM).build()
                recorder = input
                player = output
                input.startRecording()
                output.play()
                val buffer = ShortArray(chunkSamples)
                while (running && !Thread.currentThread().isInterrupted) {
                    val count = input.read(buffer, 0, buffer.size, AudioRecord.READ_BLOCKING)
                    if (count > 0) {
                        val currentGain = gain
                        for (i in 0 until count) {
                            buffer[i] = (buffer[i] * currentGain).roundToInt()
                                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
                        }
                        var offset = 0
                        while (offset < count && running) {
                            val written = output.write(buffer, offset, count - offset, AudioTrack.WRITE_BLOCKING)
                            if (written < 0) break
                            offset += written
                        }
                    }
                }
            } catch (_: Exception) {
            } finally {
                running = false
                try { recorder?.stop() } catch (_: Exception) {}
                try { player?.pause(); player?.flush(); player?.stop() } catch (_: Exception) {}
                recorder?.release()
                player?.release()
                recorder = null
                player = null
                stopSelf()
            }
        }
    }
    override fun onDestroy() {
        running = false
        worker?.interrupt()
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
        return builder.setContentTitle("Live Karaoke Mic").setContentText("Microphone is active")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now).setOngoing(true).build()
    }
}
