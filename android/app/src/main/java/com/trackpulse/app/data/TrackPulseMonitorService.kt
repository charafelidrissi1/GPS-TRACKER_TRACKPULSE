package com.trackpulse.app.data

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
import androidx.core.content.ContextCompat
import com.trackpulse.app.BuildConfig
import com.trackpulse.app.MainActivity
import com.trackpulse.app.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

const val MONITOR_CHANNEL_ID = "trackpulse_monitor"
private const val MONITOR_NOTIF_ID = 1001

/**
 * Optional background alert monitoring (default OFF).
 * Keeps a lightweight low-priority status notification active and holds its own
 * authenticated WebSocket so critical alerts (tow, ignition, geofence, …)
 * fire even when the app is closed or the screen is off.
 */
class TrackPulseMonitorService : Service() {

    companion object {
        @Volatile var isActive = false
            private set

        const val ACTION_STOP = "com.trackpulse.app.STOP_MONITOR"

        fun start(ctx: Context) {
            ContextCompat.startForegroundService(
                ctx, Intent(ctx, TrackPulseMonitorService::class.java)
            )
        }

        fun stop(ctx: Context) {
            ctx.stopService(Intent(ctx, TrackPulseMonitorService::class.java))
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var client: WsLiveClient? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureMonitorChannel()
        startForegroundStatus()
        isActive = true
        scope.launch { runLoop() }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    override fun onDestroy() {
        isActive = false
        runCatching { client?.stop() }
        client = null
        scope.cancel()
        super.onDestroy()
    }

    private fun ensureMonitorChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val mgr = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (mgr.getNotificationChannel(MONITOR_CHANNEL_ID) == null) {
                mgr.createNotificationChannel(
                    NotificationChannel(
                        MONITOR_CHANNEL_ID,
                        "TrackPulse monitor",
                        NotificationManager.IMPORTANCE_LOW
                    ).apply {
                        description = "Background fleet alert monitoring status"
                    }
                )
            }
        }
    }

    private fun startForegroundStatus() {
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getService(
            this, 1,
            Intent(this, TrackPulseMonitorService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notif = NotificationCompat.Builder(this, MONITOR_CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("Monitoring fleet alerts")
            .setContentText("Tow, ignition and geofence alerts stay active")
            .setOngoing(true)
            .setContentIntent(open)
            .addAction(0, "Stop", stop)
            .build()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(
                MONITOR_NOTIF_ID, notif,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            @Suppress("DEPRECATION")
            startForeground(MONITOR_NOTIF_ID, notif)
        }
    }

    private suspend fun runLoop() {
        val (store, provider) = ServiceLocator.init(applicationContext)
        val token = store.peekToken() ?: runCatching { store.tokenFlow.first() }.getOrNull()
        if (token.isNullOrBlank()) {
            stopSelf()
            return
        }
        val url = runCatching { store.currentServerUrl() }.getOrNull()
            ?: BuildConfig.DEFAULT_SERVER_URL
        val ws = WsLiveClient(provider.clientFor(url), provider.gson)
        client = ws
        ws.start(url, token)
        ws.messages.collect { msg ->
            if (msg is LiveMessage.EventUpdate) {
                val enabled = runCatching { store.alertsEnabled.first() }.getOrDefault(true)
                if (!enabled) return@collect
                val e = msg.event
                val useAlarm = runCatching { store.criticalAlarm.first() }.getOrDefault(true) &&
                    isCriticalAlarm(e)
                if (useAlarm) {
                    NotificationHelper.notifyCritical(applicationContext, e)
                } else {
                    NotificationHelper.notifyIfNew(applicationContext, e)
                }
                if (e.timestamp_ms > 0) {
                    runCatching { store.setLastAlertTs(e.timestamp_ms) }
                }
            }
        }
    }
}
