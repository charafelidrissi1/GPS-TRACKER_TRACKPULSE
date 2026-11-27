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

/** Teal (online) / grey (offline) navigation arrow, matching the web cursor. */
fun navMarker(map: MapView, context: Context, online: Boolean, headingDeg: Float, title: String? = null): Marker {
    val res = if (online) R.drawable.ic_nav_arrow else R.drawable.ic_nav_arrow_offline
    val drawable = ContextCompat.getDrawable(context, res)!!
    val sizePx = (48 * context.resources.displayMetrics.density).toInt()
    val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    drawable.setBounds(0, 0, sizePx, sizePx)
    drawable.draw(canvas)
    val m = Marker(map)
    m.icon = android.graphics.drawable.BitmapDrawable(context.resources, bitmap)
    m.setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
    m.rotation = headingDeg
    if (title != null) m.title = title
    return m
}

/** Per-device overlays for the dashboard OSM map. */
data class OsmDeviceOverlay(
    val marker: org.osmdroid.views.overlay.Marker,
    var trail: org.osmdroid.views.overlay.Polyline?,
    var iconKey: String = ""
)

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
