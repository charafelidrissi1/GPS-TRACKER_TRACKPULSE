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

/** Effective dark mode honoring the in-app theme setting (system/light/dark/ocean/auto). */
@androidx.compose.runtime.Composable
fun rememberAppDarkTheme(): Boolean {
    val mode by LocalSession.current.store.themeMode.collectAsState(initial = "system")
    return when (mode) {
        "light" -> false
        "dark", "ocean" -> true
        else -> androidx.compose.foundation.isSystemInDarkTheme()
    }
}

/** True when the Ocean theme is active (deep-blue dark variant). */
@androidx.compose.runtime.Composable
fun rememberOceanTheme(): Boolean {
    val mode by LocalSession.current.store.themeMode.collectAsState(initial = "system")
    return mode == "ocean"
}

// --- Navigation cursor markers ------------------------------------------------------
// Same cursor as the web maps: an arrow pointing north, spun by GPS heading.
// Rendered once per drawable and cached (rotation is applied by the map).
// Navigation cursor markers (Google Maps): rendered once per drawable and cached
// (rotation is applied by the map). Guarded + capped so background threads and
// size variants can't grow it without bound.
private val navIconCache = mutableMapOf<Int, com.google.android.gms.maps.model.BitmapDescriptor>()
private val navIconLock = Any()

fun navArrowIcon(
    context: Context,
    online: Boolean,
    selected: Boolean = false
): com.google.android.gms.maps.model.BitmapDescriptor =
    navArrowIconSized(context, online, selected, 48)

fun navArrowIconSized(
    context: Context,
    online: Boolean,
    selected: Boolean = false,
    sizeDp: Int = 48
): com.google.android.gms.maps.model.BitmapDescriptor {
    // Amber when selected (matches web deselect-refresh tint), else teal/grey.
    val key = (if (online) 1 else 0) * 1000 + (if (selected) 1 else 0) * 100 + sizeDp
    synchronized(navIconLock) {
        navIconCache[key]?.let { return it }
    }
    val res = if (online) com.trackpulse.app.R.drawable.ic_nav_arrow
    else com.trackpulse.app.R.drawable.ic_nav_arrow_offline
    val drawable = androidx.core.content.ContextCompat.getDrawable(context, res)!!.mutate()
    if (selected) {
        // Tint the teal arrow amber for the selected vehicle.
        val amber = android.graphics.Color.rgb(0xF5, 0x9E, 0x0B)
        drawable.setTint(amber)
    }
    val sizePx = (sizeDp * context.resources.displayMetrics.density).toInt()
    val bitmap = android.graphics.Bitmap.createBitmap(sizePx, sizePx, android.graphics.Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(bitmap)
    drawable.setBounds(0, 0, sizePx, sizePx)
    drawable.draw(canvas)
    val descriptor = com.google.android.gms.maps.model.BitmapDescriptorFactory.fromBitmap(bitmap)
    synchronized(navIconLock) {
        if (navIconCache.size > 24) navIconCache.clear()
        navIconCache[key] = descriptor
    }
    return descriptor
}

// --- Traccar-style Turbo speed coloring ---------------------------------------
// Same Turbo colormap as web replay.html (per-segment color from the segment
// endpoint's speed, normalized to the track's own min/max speed).

private val TURBO_R = doubleArrayOf(0.13572138, 4.6153926, -42.66032258, 132.13108234, -152.94239396, 59.28637943)
private val TURBO_G = doubleArrayOf(0.09140261, 2.19418839, 4.84296658, -14.18503333, 4.27729857, 2.82956604)
private val TURBO_B = doubleArrayOf(0.1066733, 12.64194608, -60.58204836, 110.36276771, -89.90310912, 27.34824973)

private fun turboChannel(t: Double, c: DoubleArray): Double {
    var v = 0.0
    var p = 1.0
    for (k in c.indices) { v += c[k] * p; p *= t }
    return v.coerceIn(0.0, 1.0)
}

/** Turbo RGB 0..255 for t in 0..1. */
fun turboRgb(t: Double): Triple<Int, Int, Int> {
    val tt = t.coerceIn(0.0, 1.0)
    return Triple(
        (255 * turboChannel(tt, TURBO_R)).toInt(),
        (255 * turboChannel(tt, TURBO_G)).toInt(),
        (255 * turboChannel(tt, TURBO_B)).toInt()
    )
}

const val SPEED_COLOR_STEPS = 24

/** Bucket a speed into one of 24 Turbo colors (adjacent equals merge). */
fun speedBucketColor(speed: Int, minS: Int, maxS: Int): Triple<Int, Int, Int> {
    if (maxS <= minS) return turboRgb(0.0)
    val t = ((speed - minS).toDouble() / (maxS - minS)).coerceIn(0.0, 1.0)
    val q = kotlin.math.round(t * (SPEED_COLOR_STEPS - 1)) / (SPEED_COLOR_STEPS - 1)
    return turboRgb(q)
}

fun speedColorCompose(speed: Int, minS: Int, maxS: Int): androidx.compose.ui.graphics.Color {
    val (r, g, b) = speedBucketColor(speed, minS, maxS)
    return androidx.compose.ui.graphics.Color(r, g, b)
}

fun speedColorAndroid(speed: Int, minS: Int, maxS: Int): Int {
    val (r, g, b) = speedBucketColor(speed, minS, maxS)
    return android.graphics.Color.rgb(r, g, b)
}

// --- Vehicle-bar helpers (mirror web map.html updateVehicleBar) ---------------

fun fmtOdoM(m: Long?): String = if (m == null) "–" else "%.1f km".format(m / 1000.0)

fun fmtVoltMv(mv: Long?): String = if (mv == null) "–" else "%.2f V".format(mv / 1000.0)

/** Vehicle voltage prefers AVL 66, falls back to device battery (web fmtVolt). */
fun fmtVoltPos(p: Position): String =
    fmtVoltMv(p.vehicle_battery_mv ?: p.device_battery_mv)

fun fmtIgn(p: Position): String = when (p.ignition) { 1L -> "ON"; 0L -> "OFF"; else -> "–" }

fun fmtOnOff(v: Long?): String = when (v) { 1L -> "ON"; 0L -> "OFF"; else -> "–" }

/** Odometer prefers AVL metres, falls back to ESP32 CAN km. */
fun fmtOdoPos(p: Position): String {
    if (p.odometer_m != null) return fmtOdoM(p.odometer_m)
    if (p.odo_can_km != null) return "%.1f km".format(p.odo_can_km)
    return "–"
}

/** Fuel prefers AVL litres, falls back to raw CAN units. */
fun fmtFuelPos(p: Position): String {
    if (p.fuel_level != null) return "%.2f L".format(p.fuel_level)
    val raw = try {
        p.can?.asJsonObject?.get("fuel_can_raw")?.asInt
    } catch (_: Exception) { null }
    if (raw != null) return "$raw"
    return "–"
}

fun fmtDoorsPos(p: Position): String {
    val o = try { p.can?.asJsonObject?.getAsJsonObject("doors") } catch (_: Exception) { null }
        ?: return "–"
    fun b(k: String) = try { o.get(k)?.asBoolean == true } catch (_: Exception) { false }
    val open = mutableListOf<String>()
    if (b("drv")) open.add("Drv")
    if (b("pas")) open.add("Pas")
    if (b("slider")) open.add("Sld")
    if (b("rear")) open.add("Rear")
    return if (open.isEmpty()) "Shut" else open.joinToString("/")
}

fun fmtLightsPos(p: Position): String {
    val o = try { p.can?.asJsonObject } catch (_: Exception) { null } ?: return "–"
    fun b(k: String) = try { o.get(k)?.asBoolean == true } catch (_: Exception) { false }
    val t = mutableListOf<String>()
    if (b("hazard")) t.add("HAZ") else {
        if (b("turn_left")) t.add("L")
        if (b("turn_right")) t.add("R")
    }
    if (b("high_beam")) t.add("HIGH") else if (b("low_beam")) t.add("LOW")
    if (b("fog_rear")) t.add("FOG")
    if (b("eco_mode")) t.add("ECO")
    return if (t.isEmpty()) "Off" else t.joinToString(" ")
}

/** Short address (street + area) for the compact bottom sheet. */
fun briefAddr(label: String?): String {
    if (label.isNullOrBlank()) return "–"
    val parts = label.split(",").map { it.trim() }.filter { it.isNotEmpty() }
    if (parts.size <= 2) return label
    return parts.take(2).joinToString(", ")
}
