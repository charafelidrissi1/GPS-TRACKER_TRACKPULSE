package com.trackpulse.app.data

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.trackpulse.app.MainActivity
import com.trackpulse.app.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

const val ALERTS_CHANNEL_ID = "trackpulse_alerts"
const val CRITICAL_ALARM_CHANNEL_ID = "trackpulse_critical_alarm"

/** Deep link: tapping a notification focuses this IMEI on the Live Map. */
object AlertDeepLink {
    private val _focusImei = MutableStateFlow<String?>(null)
    val focusImei: StateFlow<String?> = _focusImei.asStateFlow()
    fun requestFocus(imei: String) { _focusImei.value = imei }
    fun consume(): String? {
        val v = _focusImei.value
        _focusImei.value = null
        return v
    }
}

/** Critical events that deserve the alarm tone (tow / vibration). */
fun isCriticalAlarm(e: Event): Boolean {
    val t = e.eventType.lowercase()
    return t.contains("tow") || t.contains("vibration")
}

/** Critical event types that trigger a system notification (opt-in, default ON). */
fun isCriticalAlert(e: Event): Boolean {
    val t = e.eventType.lowercase()
    return t.contains("overspeed")
        || t.contains("geofence_enter")
        || t.contains("geofence_exit")
        || t.contains("ignition_on")
        || t == "ignition_on"
        || t.contains("tow")
        || t.contains("vibration")
        || t.contains("low_battery")
        || t.contains("battery")
}

fun alertTitle(e: Event): String = when {
    e.eventType.contains("overspeed", true) -> "Overspeed ${e.imei}"
    e.eventType.contains("geofence_enter", true) -> "Entered geofence"
    e.eventType.contains("geofence_exit", true) -> "Exited geofence"
    e.eventType.contains("ignition", true) -> "Ignition ${e.imei}"
    e.eventType.contains("tow", true) -> "Tow alarm ${e.imei}"
    e.eventType.contains("vibration", true) -> "Vibration ${e.imei}"
    e.eventType.contains("battery", true) -> "Low battery ${e.imei}"
    else -> "TrackPulse alert"
}

object NotificationHelper {
    private val seenKeys = LinkedHashSet<String>()
    private const val MAX_KEYS = 500

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val mgr = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (mgr.getNotificationChannel(ALERTS_CHANNEL_ID) == null) {
                mgr.createNotificationChannel(
                    NotificationChannel(
                        ALERTS_CHANNEL_ID,
                        "TrackPulse alerts",
                        NotificationManager.IMPORTANCE_HIGH
                    ).apply {
                        description = "Critical fleet alerts: overspeed, geofence, ignition, tow, battery"
                    }
                )
            }
        }
    }

    fun ensureCriticalChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val mgr = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (mgr.getNotificationChannel(CRITICAL_ALARM_CHANNEL_ID) == null) {
                val alarmSound = android.media.RingtoneManager.getDefaultUri(
                    android.media.RingtoneManager.TYPE_ALARM
                ) ?: android.media.RingtoneManager.getDefaultUri(
                    android.media.RingtoneManager.TYPE_NOTIFICATION
                )
                mgr.createNotificationChannel(
                    NotificationChannel(
                        CRITICAL_ALARM_CHANNEL_ID,
                        "TrackPulse critical alarm",
                        NotificationManager.IMPORTANCE_HIGH
                    ).apply {
                        description = "Siren-grade alarm tone for tow / vibration"
                        setSound(
                            alarmSound,
                            android.media.AudioAttributes.Builder()
                                .setUsage(android.media.AudioAttributes.USAGE_ALARM)
                                .build()
                        )
                    }
                )
            }
        }
    }

    private fun dedupKey(e: Event): String =
        "${e.imei}|${e.timestamp_ms}|${e.eventType}|${e.message.take(64)}"

    /** Notify once per unique event. Returns true if a notification was shown. */
    fun notifyIfNew(context: Context, e: Event): Boolean {
        if (!isCriticalAlert(e)) return false
        val key = dedupKey(e)
        synchronized(seenKeys) {
            if (!seenKeys.add(key)) return false
            while (seenKeys.size > MAX_KEYS) {
                val it = seenKeys.iterator()
                it.next(); it.remove()
            }
        }
        ensureChannel(context)
        val intent = Intent(context, MainActivity::class.java).apply {
            action = "com.trackpulse.app.FOCUS_DEVICE"
            putExtra("focus_imei", e.imei)
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pi = PendingIntent.getActivity(
            context, e.imei.hashCode(), intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notif = NotificationCompat.Builder(context, ALERTS_CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(alertTitle(e))
            .setContentText(if (e.message.isNotBlank()) e.message else e.eventType)
            .setStyle(NotificationCompat.BigTextStyle().bigText(if (e.message.isNotBlank()) e.message else e.eventType))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setDefaults(NotificationCompat.DEFAULT_ALL)
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()
        return try {
            NotificationManagerCompat.from(context).notify(e.imei.hashCode() xor e.timestamp_ms.hashCode(), notif)
            true
        } catch (_: SecurityException) {
            false
        }
    }

    /** Siren-grade alarm for tow/vibration on the dedicated alarm channel. */
    fun notifyCritical(context: Context, e: Event): Boolean {
        if (!isCriticalAlarm(e)) return false
        val key = "crit|" + dedupKey(e)
        synchronized(seenKeys) {
            if (!seenKeys.add(key)) return false
            while (seenKeys.size > MAX_KEYS) {
                val it = seenKeys.iterator()
                it.next(); it.remove()
            }
        }
        ensureChannel(context)
        ensureCriticalChannel(context)
        val intent = Intent(context, MainActivity::class.java).apply {
            action = "com.trackpulse.app.FOCUS_DEVICE"
            putExtra("focus_imei", e.imei)
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pi = PendingIntent.getActivity(
            context, e.imei.hashCode() xor 0xC411, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val alarmSound = android.media.RingtoneManager.getDefaultUri(
            android.media.RingtoneManager.TYPE_ALARM
        )
        val notif = NotificationCompat.Builder(context, CRITICAL_ALARM_CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("🚨 " + alertTitle(e))
            .setContentText(if (e.message.isNotBlank()) e.message else e.eventType)
            .setStyle(NotificationCompat.BigTextStyle().bigText(if (e.message.isNotBlank()) e.message else e.eventType))
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setSound(alarmSound)
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()
        return try {
            NotificationManagerCompat.from(context).notify(
                (e.imei.hashCode() xor e.timestamp_ms.hashCode()) + 1, notif
            )
            true
        } catch (_: SecurityException) {
            false
        }
    }
}
