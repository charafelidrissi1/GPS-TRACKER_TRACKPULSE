package com.trackpulse.app.ui.maps

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import androidx.core.content.ContextCompat
import com.trackpulse.app.R
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.OnlineTileSourceBase
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.util.MapTileIndex
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import kotlin.math.cos
import kotlin.math.sin

/** Free-maps (OpenStreetMap) toolkit mirroring web tp-maps.js: no key, no billing. */

fun initOsm(context: Context) {
    val prefs = context.getSharedPreferences("osmdroid", Context.MODE_PRIVATE)
    Configuration.getInstance().load(context, prefs)
    Configuration.getInstance().userAgentValue = context.packageName
}

fun createOsmMap(context: Context): MapView {
    initOsm(context.applicationContext)
    return MapView(context).apply {
        setTileSource(TileSourceFactory.MAPNIK)
        setMultiTouchControls(true)
        // Zoom +/- bottom-right (mirrors web replay/dashboard OSM control).
        setBuiltInZoomControls(true)
        controller.setZoom(12.0)
        minZoomLevel = 3.0
        maxZoomLevel = 19.0
        tilesScaleFactor = 1.0f
    }
}

/** Invert OSM raster tiles for dark themes (markers/vectors unaffected). */
fun setOsmDark(map: MapView, dark: Boolean) {
    val overlay = map.overlayManager.tilesOverlay ?: return
    overlay.setColorFilter(
        if (!dark) null
        else ColorMatrixColorFilter(ColorMatrix(floatArrayOf(
            -1f, 0f, 0f, 0f, 255f,
            0f, -1f, 0f, 0f, 255f,
            0f, 0f, -1f, 0f, 255f,
            0f, 0f, 0f, 1f, 0f
        )))
    )
    map.invalidate()
}

/** Esri World Imagery (free) for the satellite toggle. */
private const val ESRI_URL = "https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile"

class EsriSatSource : OnlineTileSourceBase(
    "ESRI_SAT", 0, 19, 256, ".jpg",
    arrayOf("$ESRI_URL/")
) {
    override fun getTileURLString(pTile: Long): String {
        val z = MapTileIndex.getZoom(pTile)
        val x = MapTileIndex.getX(pTile)
        val y = MapTileIndex.getY(pTile)
        return "$ESRI_URL/$z/$y/$x.jpg"
    }
}

/** Teal (online) / grey (offline) navigation arrow, matching the web cursor.
 *  Amber tint when selected (matches web deselect-refresh tint).
 *  @param sizeDp arrow size in dp (48 dashboard, 68 replay per web OSM 68px). */
fun navMarker(
    map: MapView,
    context: Context,
    online: Boolean,
    headingDeg: Float,
    title: String? = null,
    selected: Boolean = false,
    sizeDp: Int = 48
): Marker {
    val res = if (online) R.drawable.ic_nav_arrow else R.drawable.ic_nav_arrow_offline
    val raw = ContextCompat.getDrawable(context, res)!!.mutate()
    if (selected && online) {
        raw.setTint(android.graphics.Color.rgb(0xF5, 0x9E, 0x0B))
    }
    val sizePx = (sizeDp * context.resources.displayMetrics.density).toInt()
    val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    raw.setBounds(0, 0, sizePx, sizePx)
    raw.draw(canvas)
    val m = Marker(map)
    m.icon = android.graphics.drawable.BitmapDrawable(context.resources, bitmap)
    m.setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
    m.rotation = headingDeg
    if (title != null) m.title = title
    return m
}

/** Speed-colored directional arrow (Traccar-style MapRoutePoints, web replay).
 *  Triangle colored by its own speed, rotated by GPS heading. */
fun speedArrowMarker(
    map: MapView,
    context: Context,
    headingDeg: Float,
    colorRgb: Int,
    title: String? = null,
    sizeDp: Int = 20
): Marker {
    val sizePx = (sizeDp * context.resources.displayMetrics.density).toInt()
    val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        color = colorRgb
        style = android.graphics.Paint.Style.FILL
    }
    val stroke = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.WHITE
        style = android.graphics.Paint.Style.STROKE
        strokeWidth = 3.5f * context.resources.displayMetrics.density / 2f
        strokeJoin = android.graphics.Paint.Join.ROUND
    }
    // Equilateral-ish triangle pointing up (head at top center).
    val path = android.graphics.Path().apply {
        val cx = sizePx / 2f
        val top = sizePx * 0.08f
        val bottom = sizePx * 0.88f
        val half = sizePx * 0.32f
        moveTo(cx, top)
        lineTo(cx + half, bottom)
        lineTo(cx, bottom - sizePx * 0.22f)
        lineTo(cx - half, bottom)
        close()
    }
    canvas.drawPath(path, paint)
    canvas.drawPath(path, stroke)
    val m = Marker(map)
    m.icon = android.graphics.drawable.BitmapDrawable(context.resources, bitmap)
    m.setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
    m.rotation = headingDeg
    if (title != null) m.title = title
    return m
}

/** Small solid dot marker (vehicle position without heading arrow). */
fun dotMarker(
    map: MapView,
    context: Context,
    colorRgb: Int,
    title: String? = null,
    sizeDp: Int = 26
): Marker {
    val sizePx = (sizeDp * context.resources.displayMetrics.density).toInt()
    val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        color = colorRgb
        style = android.graphics.Paint.Style.FILL
    }
    val stroke = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.WHITE
        style = android.graphics.Paint.Style.STROKE
        strokeWidth = 3f * context.resources.displayMetrics.density
    }
    val r = sizePx / 2f - stroke.strokeWidth
    canvas.drawCircle(sizePx / 2f, sizePx / 2f, r, paint)
    canvas.drawCircle(sizePx / 2f, sizePx / 2f, r, stroke)
    val m = Marker(map)
    m.icon = android.graphics.drawable.BitmapDrawable(context.resources, bitmap)
    m.setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
    if (title != null) m.title = title
    return m
}

/** Per-device overlays for the dashboard OSM map. */
data class OsmDeviceOverlay(
    val marker: org.osmdroid.views.overlay.Marker,
    var trail: org.osmdroid.views.overlay.Polyline?,
    var iconKey: String = "",
    var animator: android.animation.ValueAnimator? = null
)

/** Animate an OSM marker position + bearing over ~800ms (cancels in-flight). */
fun animateOsmMarker(
    entry: OsmDeviceOverlay,
    map: org.osmdroid.views.MapView,
    to: GeoPoint,
    toBearing: Float
) {
    entry.animator?.cancel()
    val from = GeoPoint(entry.marker.position.latitude, entry.marker.position.longitude)
    val fromRot = entry.marker.rotation
    // Shortest-arc bearing delta.
    var dRot = ((toBearing - fromRot + 540f) % 360f) - 180f
    val anim = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 800
        interpolator = android.view.animation.LinearInterpolator()
        addUpdateListener { v ->
            val t = (v.animatedValue as Float).coerceIn(0f, 1f)
            entry.marker.position = GeoPoint(
                from.latitude + (to.latitude - from.latitude) * t,
                from.longitude + (to.longitude - from.longitude) * t
            )
            entry.marker.rotation = fromRot + dRot * t
            map.invalidate()
        }
    }
    entry.animator = anim
    anim.start()
}

/** Approximate circle as a polygon (meters, WGS84). */
fun circlePoints(center: GeoPoint, radiusM: Double, steps: Int = 48): List<GeoPoint> {
    val out = ArrayList<GeoPoint>(steps + 1)
    val latR = Math.toRadians(center.latitude)
    for (i in 0..steps) {
        val a = 2.0 * Math.PI * i / steps
        val dLat = radiusM / 111320.0
        val dLon = radiusM / (111320.0 * cos(latR))
        out.add(GeoPoint(center.latitude + dLat * sin(a), center.longitude + dLon * cos(a)))
    }
    return out
}

/**
 * Fit the map to [points] safely.
 * NEVER call zoomToBoundingBox on a not-yet-laid-out MapView (width/height 0):
 * osmdroid 6.1.x spins at 100% CPU inside Projection mercator math and ANRs.
 * Call this only after layout (width/height > 0). Degenerate boxes (all
 * points identical) are padded so the zoom math always terminates.
 */
fun fitBoundsSafe(map: MapView, points: List<GeoPoint>, paddingPx: Int = 60) {
    if (points.isEmpty()) return
    if (points.size == 1) {
        map.controller.setCenter(points[0])
        map.controller.setZoom(13.0)
        return
    }
    var n = -90.0
    var s = 90.0
    var e = -180.0
    var w = 180.0
    for (p in points) {
        if (p.latitude > s) s = p.latitude
        if (p.latitude < n) n = p.latitude
        if (p.longitude > e) e = p.longitude
        if (p.longitude < w) w = p.longitude
    }
    // Pad degenerate (zero-area) boxes: identical fixes would otherwise make
    // the zoom computation spin forever.
    if (kotlin.math.abs(n - s) < 1e-6) {
        n += 0.0005
        s -= 0.0005
    }
    if (kotlin.math.abs(e - w) < 1e-6) {
        e += 0.0005
        w -= 0.0005
    }
    n = n.coerceIn(-90.0, 90.0)
    s = s.coerceIn(-90.0, 90.0)
    e = e.coerceIn(-180.0, 180.0)
    w = w.coerceIn(-180.0, 180.0)
    if (map.width <= 0 || map.height <= 0) {
        // Not laid out yet: center now, the caller retries the fit post-layout.
        map.controller.setCenter(GeoPoint((n + s) / 2, (e + w) / 2))
        map.controller.setZoom(13.0)
        return
    }
    runCatching {
        map.zoomToBoundingBox(
            org.osmdroid.util.BoundingBox(n, e, s, w), false, paddingPx
        )
    }
}
