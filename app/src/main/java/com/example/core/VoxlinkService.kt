package com.example.core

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
import com.example.MainActivity
import com.example.R

/**
 * Microphone foreground service. The native engine runs entirely behind this
 * service's lifetime, so the audio round-trip survives backgrounding and
 * screen lock (Android kills mic access for backgrounded apps without a
 * microphone-type foreground service).
 */
class VoxlinkService : Service() {

    companion object {
        private const val CHANNEL_ID = "voxlink_voice"
        private const val NOTIFICATION_ID = 0x564C  // 'VL'

        const val ACTION_START = "com.example.core.VoxlinkService.START"
        const val ACTION_STOP = "com.example.core.VoxlinkService.STOP"
        const val EXTRA_ROOM_NAME = "roomName"

        fun start(context: Context, roomName: String) {
            val intent = Intent(context, VoxlinkService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_ROOM_NAME, roomName)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, VoxlinkService::class.java))
        }
    }

    private var cpu: android.os.PowerManager.WakeLock? = null
    private var wifi: android.net.wifi.WifiManager.WifiLock? = null

    @Suppress("DEPRECATION", "WakelockTimeout")
    private fun keepCallActive() {
        if (cpu == null) {
            val power = getSystemService(android.os.PowerManager::class.java)
            cpu = power.newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK,"VoxLink:voice").also { it.acquire() }
        }
        if (wifi == null) {
            val manager = applicationContext.getSystemService(android.net.wifi.WifiManager::class.java)
            wifi = manager?.createWifiLock(android.net.wifi.WifiManager.WIFI_MODE_FULL_HIGH_PERF,"VoxLink:lan")?.also { it.acquire() }
        }
    }

    override fun onCreate() {
        super.onCreate()
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            else -> {
                val roomName = intent?.getStringExtra(EXTRA_ROOM_NAME) ?: "Voice Room"
                try {
                    val notification = buildNotification(roomName)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        startForeground(NOTIFICATION_ID, notification,
                            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
                    } else {
                        startForeground(NOTIFICATION_ID, notification)
                    }
                    keepCallActive()
                } catch (e: SecurityException) {
                    // Mic revoked mid-session or the notification permission
                    // posture changed — the audio session cannot legally
                    // continue, so stop cleanly instead of crashing.
                    android.util.Log.e("VL/Service", "startForeground denied", e)
                    stopSelf()
                    return START_NOT_STICKY
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        // Engine stop is owned by the ViewModel; service only tears down UI.
        cpu?.let { if (it.isHeld) it.release() }
        wifi?.let { if (it.isHeld) it.release() }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun buildNotification(roomName: String): Notification {
        val contentIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_voxlink)
            .setContentTitle("Voxlink Active")
            .setContentText("Voice room · $roomName")
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(contentIntent)
            .build()
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Voxlink Voice",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Active voice session"
                setShowBadge(false)
            }
            getSystemService(NotificationManager::class.java)
                .createNotificationChannel(channel)
        }
    }
}
