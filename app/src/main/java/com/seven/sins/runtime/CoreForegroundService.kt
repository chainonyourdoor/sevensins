package com.seven.sins.runtime

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import com.seven.sins.MainActivity
import com.seven.sins.R
import java.util.Locale

class CoreForegroundService : Service() {

    companion object {
        private const val CHANNEL_ID = "agy_engine_channel"
        private const val NOTIF_ID = 1091
        private const val EXTRA_TITLE = "title"
        private const val EXTRA_BODY = "body"
        private const val EXTRA_BUSY = "busy"
        private const val EXTRA_CHANNEL_DESC = "channel_desc"

        private fun isSystemId(): Boolean =
            Locale.getDefault().language.lowercase(Locale.US) in setOf("id", "in", "ms")

        fun startOrUpdate(
            context: Context,
            title: String,
            body: String,
            busy: Boolean,
            channelDesc: String? = null
        ) {
            val intent = Intent(context, CoreForegroundService::class.java).apply {
                putExtra(EXTRA_TITLE, title)
                putExtra(EXTRA_BODY, body)
                putExtra(EXTRA_BUSY, busy)
                if (!channelDesc.isNullOrBlank()) putExtra(EXTRA_CHANNEL_DESC, channelDesc)
            }
            try {
                context.startForegroundService(intent)
            } catch (_: Throwable) {
                try {
                    context.startService(intent)
                } catch (_: Throwable) {
                }
            }
        }

        fun stop(context: Context) {
            try {
                context.stopService(Intent(context, CoreForegroundService::class.java))
            } catch (_: Throwable) {
            }
        }
    }

    private var wakeLock: PowerManager.WakeLock? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val defaultBody = if (isSystemId()) "Engine aktif" else "Engine active"
        val title = intent?.getStringExtra(EXTRA_TITLE) ?: "sevensins"
        val body = intent?.getStringExtra(EXTRA_BODY) ?: defaultBody
        val busy = intent?.getBooleanExtra(EXTRA_BUSY, false) ?: false
        val chDesc = intent?.getStringExtra(EXTRA_CHANNEL_DESC)
        if (!chDesc.isNullOrBlank()) {
            createChannel(chDesc)
        }

        updateWakeLock(busy)
        startForeground(NOTIF_ID, buildNotification(title, body, busy))
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        updateWakeLock(false)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun updateWakeLock(hold: Boolean) {
        if (hold) {
            if (wakeLock == null) {
                val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
                wakeLock = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "agy:engine_turn")
                wakeLock?.setReferenceCounted(false)
            }
            if (wakeLock?.isHeld == false) {
                wakeLock?.acquire(30 * 60 * 1000L) // 30 min max safety timeout
            }
        } else {
            if (wakeLock?.isHeld == true) {
                try {
                    wakeLock?.release()
                } catch (_: Throwable) {
                }
            }
        }
    }

    private fun createChannel(descOverride: String? = null) {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        val desc = descOverride ?: if (isSystemId()) {
            "Menjaga proses agent sevensins tetap berjalan di latar belakang"
        } else {
            "Keeps sevensins agent running in the background"
        }
        val ch = NotificationChannel(
            CHANNEL_ID,
            "sevensins Engine",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = desc
            setShowBadge(false)
        }
        nm.createNotificationChannel(ch)
    }

    private fun buildNotification(title: String, body: String, busy: Boolean): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pi = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentTitle(title)
            .setContentText(body)
            .setContentIntent(pi)
            .setOngoing(true)
            .setSilent(true)
            .setProgress(0, 0, busy)
            .build()
    }
}
