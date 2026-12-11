package com.logbridge.service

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
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.logbridge.LogBridgeApp
import com.logbridge.MainActivity
import com.logbridge.R
import com.logbridge.log.CaptureStats
import com.logbridge.log.LogSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * Keeps the process alive while logs are being captured.
 *
 * The capture itself lives in [LogSession] (application scoped), so this service has exactly two
 * jobs: make the process a foreground process so Android does not freeze or kill it while the
 * screen is off, and give the user a way to see and stop the capture from the notification shade.
 */
class CaptureService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var logSession: LogSession
    private var statsJob: Job? = null

    /** Rebuilt lazily: the notification is refreshed often, the intents never change. */
    private var openIntent: PendingIntent? = null
    private var stopIntent: PendingIntent? = null
    private var lastPublished = 0L

    override fun onCreate() {
        super.onCreate()
        logSession = (application as LogBridgeApp).container.logSession
        createChannel()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            logSession.stop()
            stopForegroundNow()
            stopSelf()
            return START_NOT_STICKY
        }

        startAsForeground(logSession.stats.value)
        logSession.startIfNeeded()
        observeStats()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        statsJob?.cancel()
        scope.cancel()
        super.onDestroy()
    }

    private fun observeStats() {
        if (statsJob?.isActive == true) return
        statsJob = scope.launch {
            logSession.stats.collectLatest { stats -> publishNotification(stats) }
        }
    }

    private fun startAsForeground(stats: CaptureStats) {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, buildNotification(stats), type)
    }

    /**
     * Refreshes the counters at most twice a second.
     *
     * Stats change on every 80 ms flush; rebuilding a notification (and posting it) at that rate
     * is pure waste and gets throttled by the system anyway.
     */
    private fun publishNotification(stats: CaptureStats) {
        val now = SystemClock.elapsedRealtime()
        if (now - lastPublished >= NOTIFICATION_INTERVAL_MS) {
            lastPublished = now
            val manager = NotificationManagerCompat.from(this)
            if (manager.areNotificationsEnabled()) {
                runCatching { manager.notify(NOTIFICATION_ID, buildNotification(stats)) }
            }
        }
    }

    private fun buildNotification(stats: CaptureStats): Notification {
        val open = openIntent ?: PendingIntent.getActivity(
            this,
            REQUEST_OPEN,
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        ).also { openIntent = it }
        val stop = stopIntent ?: PendingIntent.getService(
            this,
            REQUEST_STOP,
            Intent(this, CaptureService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        ).also { stopIntent = it }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_terminal)
            .setContentTitle(getString(R.string.capture_notification_title))
            .setContentText(
                getString(
                    R.string.capture_notification_text,
                    formatCount(stats.receivedLines),
                    stats.linesPerSecond,
                ),
            )
            .setContentIntent(open)
            .addAction(0, getString(R.string.capture_notification_stop), stop)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    private fun formatCount(value: Long): String = String.format(java.util.Locale.US, "%,d", value)

    private fun createChannel() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.capture_channel),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = getString(R.string.capture_channel_desc)
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    private fun stopForegroundNow() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
    }

    companion object {
        private const val CHANNEL_ID = "log_capture"
        private const val NOTIFICATION_ID = 4101
        private const val NOTIFICATION_INTERVAL_MS = 500L
        private const val REQUEST_OPEN = 0
        private const val REQUEST_STOP = 1
        const val ACTION_STOP = "com.logbridge.action.STOP_CAPTURE"

        /** Starts (or refreshes) the foreground capture service. */
        fun start(context: Context) {
            ContextCompat.startForegroundService(
                context,
                Intent(context, CaptureService::class.java),
            )
        }

        /** Removes the foreground notification; the caller stops the capture itself. */
        fun stop(context: Context) {
            context.stopService(Intent(context, CaptureService::class.java))
        }
    }
}
