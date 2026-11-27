package com.trackpulse.app.ui

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.trackpulse.app.LocalSession
import com.trackpulse.app.data.Position
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

// --- formatting ---------------------------------------------------------------

private val dateTimeFmt: DateTimeFormatter =
    DateTimeFormatter.ofPattern("MMM d, HH:mm", Locale.getDefault())
private val dateFmt: DateTimeFormatter =
    DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.getDefault())
private val timeFmt: DateTimeFormatter =
    DateTimeFormatter.ofPattern("HH:mm:ss", Locale.getDefault())

fun formatTime(ms: Long): String =
    Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(timeFmt)

fun formatDateTime(ms: Long): String =
    Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(dateTimeFmt)

fun formatDate(ms: Long): String =
    Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(dateFmt)

fun formatDuration(totalSecs: Long): String {
    val h = totalSecs / 3600
    val m = (totalSecs % 3600) / 60
    return if (h > 0) "${h}h ${m}m" else "${m}m"
}

fun formatKm(km: Double): String =
    if (km >= 100) "%.1f km".format(Locale.US, km) else "%.2f km".format(Locale.US, km)

fun dayStartMs(date: LocalDate, zone: ZoneId = ZoneId.systemDefault()): Long =
    date.atStartOfDay(zone).toInstant().toEpochMilli()

fun haversineKm(a: Position, b: Position): Double {
    val r = 6371.0088
    val toRad = Math.PI / 180.0
    val dLat = (b.latitude - a.latitude) * toRad
    val dLon = (b.longitude - a.longitude) * toRad
    val s = sin(dLat / 2) * sin(dLat / 2) +
        cos(a.latitude * toRad) * cos(b.latitude * toRad) *
        sin(dLon / 2) * sin(dLon / 2)
    return 2 * r * atan2(sqrt(s), sqrt(1 - s))
}

fun trackDistanceKm(points: List<Position>): Double {
    var total = 0.0
    for (i in 1 until points.size) total += haversineKm(points[i - 1], points[i])
    return total
}

// --- CSV sharing -----------------------------------------------------------------

fun shareCsv(context: Context, fileName: String, bytes: ByteArray) {
    val dir = File(context.cacheDir, "exports").apply { mkdirs() }
    val file = File(dir, fileName)
    file.writeBytes(bytes)
    val uri = FileProvider.getUriForFile(
        context, "${context.packageName}.fileprovider", file
    )
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/csv"
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(intent, "Share $fileName"))
}

fun csvFileName(prefix: String, imei: String?): String {
    val stamp = java.text.SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(java.util.Date())
    val who = imei?.takeIf { it.isNotBlank() }?.let { "-$it" } ?: ""
    return "$prefix$who-$stamp.csv"
}

/** Effective dark mode honoring the in-app theme setting (system/light/dark). */
@androidx.compose.runtime.Composable
fun rememberAppDarkTheme(): Boolean {
    val mode by LocalSession.current.store.themeMode.collectAsState(initial = "system")
    return when (mode) {
        "light" -> false
        "dark" -> true
        else -> androidx.compose.foundation.isSystemInDarkTheme()
    }
}

// --- Navigation cursor markers ------------------------------------------------------
// Same cursor as the web maps: an arrow pointing north, spun by GPS heading.
// Rendered once per drawable and cached (rotation is applied by the map).
private val navIconCache = mutableMapOf<Int, com.google.android.gms.maps.model.BitmapDescriptor>()

fun navArrowIcon(context: Context, online: Boolean): com.google.android.gms.maps.model.BitmapDescriptor {
    val res = if (online) com.trackpulse.app.R.drawable.ic_nav_arrow
    else com.trackpulse.app.R.drawable.ic_nav_arrow_offline
    return navIconCache.getOrPut(res) {
        val drawable = androidx.core.content.ContextCompat.getDrawable(context, res)!!
        val sizePx = (48 * context.resources.displayMetrics.density).toInt()
        val bitmap = android.graphics.Bitmap.createBitmap(sizePx, sizePx, android.graphics.Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bitmap)
        drawable.setBounds(0, 0, sizePx, sizePx)
        drawable.draw(canvas)
        com.google.android.gms.maps.model.BitmapDescriptorFactory.fromBitmap(bitmap)
    }
}
