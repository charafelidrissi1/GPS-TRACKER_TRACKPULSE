package com.trackpulse.app.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FitScreen
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.ShowChart
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.model.BitmapDescriptor
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.LatLngBounds
import com.google.maps.android.compose.GoogleMap
import com.google.maps.android.compose.MapProperties
import com.google.maps.android.compose.MapUiSettings
import com.google.maps.android.compose.Marker
import com.google.maps.android.compose.MarkerState
import com.google.maps.android.compose.Polyline
import com.google.maps.android.compose.rememberCameraPositionState
import com.trackpulse.app.LocalSession
import com.trackpulse.app.data.ApiProvider
import com.trackpulse.app.data.Device
import com.trackpulse.app.data.Position
import com.trackpulse.app.data.ServiceLocator
import com.trackpulse.app.data.safeCall
import com.trackpulse.app.ui.EmptyState
import com.trackpulse.app.ui.ErrorBar
import com.trackpulse.app.ui.LoadingRow
import com.trackpulse.app.ui.formatDateTime
import com.trackpulse.app.ui.navArrowIconSized
import com.trackpulse.app.ui.speedBucketColor
import com.trackpulse.app.ui.speedColorCompose
import com.trackpulse.app.ui.trackDistanceKm
import com.trackpulse.app.ui.tr
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZoneId

private val SPEEDS = listOf(1f, 2f, 5f, 10f)

/** HUD splits for the replay header: distance, running/idle/stop time, speeds, fuel. */
data class ReplaySplits(
    val distanceKm: Double,
    val runningSecs: Long,
    val idleSecs: Long,
    val stopSecs: Long,
    val maxSpeed: Int,
    val avgSpeed: Double,
    val fuelPer100: Double? = null,
    val fuelPerHour: Double? = null
)

fun computeReplaySplits(points: List<Position>): ReplaySplits {
    if (points.isEmpty()) return ReplaySplits(0.0, 0, 0, 0, 0, 0.0)
    var run = 0L; var idle = 0L; var stop = 0L
    var maxS = 0
    var speedSum = 0L
    var dist = 0.0
    for (i in points.indices) {
        val p = points[i]
        if (p.speed > maxS) maxS = p.speed
        speedSum += p.speed
        if (i == 0) continue
        val q = points[i - 1]
        val dt = ((p.timestamp_ms - q.timestamp_ms) / 1000).coerceIn(0, 600)
        dist += com.trackpulse.app.ui.haversineKm(q, p)
        when {
            p.speed > 5 -> run += dt
            (p.ignition == 1L || (p.rpm ?: 0L) > 400) -> idle += dt
            else -> stop += dt
        }
    }
    val avg = if (points.isNotEmpty()) speedSum.toDouble() / points.size else 0.0
    // Fuel from AVL level + odometer deltas when both ends are present.
    var per100: Double? = null
    var perHour: Double? = null
    val odo0 = points.firstOrNull()?.odometer_m
    val odo1 = points.lastOrNull()?.odometer_m
    val f0 = points.firstOrNull()?.fuel_level
    val f1 = points.lastOrNull()?.fuel_level
    if (odo0 != null && odo1 != null && f0 != null && f1 != null) {
        val odoKm = (odo1 - odo0) / 1000.0
        val used = f0 - f1
        if (odoKm > 0.5 && used >= 0) {
            per100 = used / odoKm * 100.0
            val hours = (run + idle + stop) / 3600.0
            if (hours > 0.01) perHour = used / hours
        }
    }
    return ReplaySplits(dist, run, idle, stop, maxS, avg, per100, perHour)
}

/** Chronological timeline segments derived from raw points (speed > 5 = moving).
 *  Stationary runs split into Idle (ignition on / rpm > 400) vs Stop. */
sealed interface TimelineSeg {
    val startMs: Long
    val endMs: Long
    data class Running(
        override val startMs: Long,
        override val endMs: Long,
        val avgKmh: Double,
        val maxKmh: Int,
        val startLat: Double,
        val startLon: Double,
        val endLat: Double,
        val endLon: Double,
        val count: Int
    ) : TimelineSeg
    data class Stationary(
        override val startMs: Long,
        override val endMs: Long,
        val lat: Double,
        val lon: Double,
        val count: Int,
        val idle: Boolean
    ) : TimelineSeg
}

/** Split points on moving vs stationary (ignition/rpm decides idle vs stop). */
fun buildTimelineSegments(points: List<Position>): List<TimelineSeg> {
    if (points.size < 2) return emptyList()
    fun isMoving(p: Position) = p.speed > 5
    fun isIdle(p: Position) = p.ignition == 1L || (p.rpm ?: 0L) > 400
    // Raw index runs: moving / idle-stationary / stopped-stationary.
    val runs = mutableListOf<Triple<Int, Int, Int>>() // start, end, kind(0 run,1 idle,2 stop)
    var s = 0
    var kind = if (isMoving(points[0])) 0 else if (isIdle(points[0])) 1 else 2
    for (i in 1 until points.size) {
        val k = if (isMoving(points[i])) 0 else if (isIdle(points[i])) 1 else 2
        if (k != kind) {
            runs.add(Triple(s, i - 1, kind))
            s = i
            kind = k
        }
    }
    runs.add(Triple(s, points.size - 1, kind))
    return runs.take(200).map { (a, b, k) ->
        val slice = points.subList(a, b + 1)
        val startMs = slice.first().timestamp_ms
        val endMs = slice.last().timestamp_ms
        if (k == 0) {
            TimelineSeg.Running(
                startMs = startMs,
                endMs = endMs,
                avgKmh = if (slice.isNotEmpty()) slice.sumOf { it.speed }.toDouble() / slice.size else 0.0,
                maxKmh = slice.maxOfOrNull { it.speed } ?: 0,
                startLat = slice.first().latitude,
                startLon = slice.first().longitude,
                endLat = slice.last().latitude,
                endLon = slice.last().longitude,
                count = slice.size
            )
        } else {
            TimelineSeg.Stationary(
                startMs = startMs,
                endMs = endMs,
                lat = slice.first().latitude,
                lon = slice.first().longitude,
                count = slice.size,
                idle = k == 1
            )
        }
    }
}

private val replayPillFmt: java.time.format.DateTimeFormatter =
    java.time.format.DateTimeFormatter.ofPattern("MMM dd", java.util.Locale.US)

/** Pill-style date used by the replay range header (Dec 02 style). */
fun formatReplayPill(ms: Long): String =
    java.time.Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(replayPillFmt)

/** One same-color run (adjacent equal buckets merged, like web buildSegGroups). */
data class SegGroup(
    val color: Color,
    val androidColor: Int,
    val pts: List<LatLng>,
    val startIdx: Int,
    val endIdx: Int
)

/** Fixed speed brackets for the heatmap mode (mountain vs highway at a glance). */
fun speedBracketColor(speed: Int): androidx.compose.ui.graphics.Color = when {
    speed <= 0 -> androidx.compose.ui.graphics.Color(0xFF64748B) // slate: stopped
    speed <= 40 -> androidx.compose.ui.graphics.Color(0xFF06B6D4) // cyan/blue: crawl
    speed <= 80 -> androidx.compose.ui.graphics.Color(0xFF22C55E) // green: cruise
    speed <= 110 -> androidx.compose.ui.graphics.Color(0xFFF59E0B) // amber: fast
    else -> androidx.compose.ui.graphics.Color(0xFFEF4444) // red: speeding
}

fun speedBracketAndroid(speed: Int): Int = when {
    speed <= 0 -> android.graphics.Color.rgb(0x64, 0x74, 0x8B)
    speed <= 40 -> android.graphics.Color.rgb(0x06, 0xB6, 0xD4)
    speed <= 80 -> android.graphics.Color.rgb(0x22, 0xC5, 0x5E)
    speed <= 110 -> android.graphics.Color.rgb(0xF5, 0x9E, 0x0B)
    else -> android.graphics.Color.rgb(0xEF, 0x44, 0x44)
}

private fun buildSegGroups(
    points: List<Position>,
    heatMode: Boolean = false
): Triple<List<SegGroup>, Int, Int> {
    if (points.size < 2) return Triple(emptyList(), 0, 0)
    var minS = Int.MAX_VALUE
    var maxS = Int.MIN_VALUE
    for (p in points) {
        if (p.speed < minS) minS = p.speed
        if (p.speed > maxS) maxS = p.speed
    }
    val groups = mutableListOf<SegGroup>()
    var curPts = mutableListOf<LatLng>()
    var curKey = ""
    var curStart = 0
    var curColor = Color.Blue
    var curAndroid = 0
    fun flush(endIdx: Int) {
        if (curPts.size > 1) {
            groups.add(SegGroup(curColor, curAndroid, curPts.toList(), curStart, endIdx))
        }
    }
    for (i in 0 until points.size - 1) {
        val (key, c, a) = if (heatMode) {
            val cc = speedBracketColor(points[i + 1].speed)
            val aa = speedBracketAndroid(points[i + 1].speed)
            Triple("b${points[i + 1].speed.coerceIn(0, 200) / 10}", cc, aa)
        } else {
            val (r, g, b) = speedBucketColor(points[i + 1].speed, minS, maxS)
            Triple("$r,$g,$b", Color(r, g, b), android.graphics.Color.rgb(r, g, b))
        }
        val p = LatLng(points[i].latitude, points[i].longitude)
        val cpt = LatLng(points[i + 1].latitude, points[i + 1].longitude)
        if (curPts.isEmpty()) {
            curPts = mutableListOf(p, cpt)
            curKey = key
            curStart = i
            curColor = c
            curAndroid = a
        } else if (key == curKey) {
            curPts.add(cpt)
        } else {
            flush(i)
            curPts = mutableListOf(p, cpt)
            curKey = key
            curStart = i
            curColor = c
            curAndroid = a
        }
    }
    flush(points.size - 1)
    return Triple(groups, minS, maxS)
}

class ReplayViewModel(val provider: ApiProvider) : ViewModel() {
    private val _devices = MutableStateFlow<List<Device>>(emptyList())
    val devices: StateFlow<List<Device>> = _devices.asStateFlow()

    private val _imei = MutableStateFlow<String?>(null)
    val imei: StateFlow<String?> = _imei.asStateFlow()

    private val _points = MutableStateFlow<List<Position>>(emptyList())
    val points: StateFlow<List<Position>> = _points.asStateFlow()

    private val _stops = MutableStateFlow<List<com.trackpulse.app.data.Stop>>(emptyList())
    val stops: StateFlow<List<com.trackpulse.app.data.Stop>> = _stops.asStateFlow()

    private val _trips = MutableStateFlow<List<com.trackpulse.app.data.Trip>>(emptyList())
    val trips: StateFlow<List<com.trackpulse.app.data.Trip>> = _trips.asStateFlow()

    private val _alerts = MutableStateFlow<List<com.trackpulse.app.data.Event>>(emptyList())
    val alerts: StateFlow<List<com.trackpulse.app.data.Event>> = _alerts.asStateFlow()

    private val _index = MutableStateFlow(0)
    val index: StateFlow<Int> = _index.asStateFlow()

    private val _playing = MutableStateFlow(false)
    val playing: StateFlow<Boolean> = _playing.asStateFlow()

    // Default 1x (web dropped auto-speed; was 8x before).
    private val _speed = MutableStateFlow(1f)
    val speed: StateFlow<Float> = _speed.asStateFlow()

    private val _follow = MutableStateFlow(true)
    val follow: StateFlow<Boolean> = _follow.asStateFlow()

    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    private val _fromDays = MutableStateFlow("7")
    val fromDays: StateFlow<String> = _fromDays.asStateFlow()

    private var serverUrl = ""
    private var ticker: Job? = null

    fun attach(url: String) {
        serverUrl = url
        if (_devices.value.isEmpty() && url.isNotBlank()) {
            viewModelScope.launch {
                val dev = safeCall(provider, { it.devices() }, serverUrl).getOrNull()
                if (dev != null) {
                    _devices.value = dev.devices
                    if (_imei.value == null) _imei.value = dev.devices.firstOrNull()?.imei
                    load()
                }
            }
        }
    }

    fun setImei(v: String?) {
        _imei.value = v
        stop()
        load()
    }

    fun setFromDays(v: String) {
        _fromDays.value = v.filter { it.isDigit() }.take(4)
    }

    fun clearError() {
        _error.value = null
    }

    fun toggleFollow() {
        _follow.value = !_follow.value
    }

    fun cycleSpeed() {
        val i = SPEEDS.indexOf(_speed.value).let { if (it < 0) 1 else it }
        _speed.value = SPEEDS[(i + 1) % SPEEDS.size]
    }

    fun load() {
        if (serverUrl.isBlank()) return
        viewModelScope.launch {
            _loading.value = true
            _error.value = null
            try {
                // Retry the device list until it succeeds — a single transient
                // failure must never wedge Replay empty.
                if (_devices.value.isEmpty()) {
                    val dev = safeCall(provider, { it.devices() }, serverUrl).getOrNull()
                    if (dev != null) {
                        _devices.value = dev.devices
                        if (_imei.value == null) _imei.value = dev.devices.firstOrNull()?.imei
                    }
                }
                val id = _imei.value
                    ?: throw IllegalStateException("No devices found — tap Reload to retry.")
                stop()
                val days = _fromDays.value.toLongOrNull() ?: 7L
                val from = LocalDate.now().minusDays(days)
                    .atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
                val res = safeCall(provider, { it.tracks(id, from, null, limit = 5000) }, serverUrl)
                res.onSuccess {
                    _points.value = it.positions
                    _index.value = 0
                }.onFailure { _error.value = it.message }
                // Stops overlay for P markers (same range, best-effort).
                runCatching {
                    safeCall(provider, { it.stops(id, from, null, limit = 5000) }, serverUrl).getOrNull()
                }.getOrNull()?.let { _stops.value = it.stops }
                // Trips + alerts for the Trips/Stops/Alerts sheet (same range).
                runCatching {
                    safeCall(provider, { it.trips(id, from, null, limit = 5000) }, serverUrl).getOrNull()
                }.getOrNull()?.let { _trips.value = it.trips }
                runCatching {
                    safeCall(provider, { it.events(id, limit = 200) }, serverUrl).getOrNull()
                }.getOrNull()?.let { ev ->
                    _alerts.value = ev.events.filter { e -> e.timestamp_ms >= from }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                _error.value = e.message
            } finally {
                _loading.value = false
            }
        }
    }

    fun play() {
        if (_points.value.size < 2 || _playing.value) return
        _playing.value = true
        ticker = viewModelScope.launch {
            while (_playing.value) {
                // ~10 base points/sec scaled by speed.
                val step = maxOf(1, (_speed.value / 4).toInt())
                val next = (_index.value + step).coerceAtMost(_points.value.size - 1)
                _index.value = next
                if (next >= _points.value.size - 1) {
                    _playing.value = false
                    break
                }
                delay(100L)
            }
        }
    }

    fun pause() {
        _playing.value = false
        ticker?.cancel()
        ticker = null
    }

    fun stop() {
        pause()
        _index.value = 0
    }

    fun stepBy(delta: Int) {
        pause()
        _index.value = (_index.value + delta).coerceIn(0, maxOf(0, _points.value.size - 1))
    }

    fun seek(fraction: Float) {
        val size = _points.value.size
        if (size == 0) return
        _index.value = ((fraction * (size - 1)).toInt()).coerceIn(0, size - 1)
    }

    /** Seek to the point nearest to a timestamp (timeline tab taps). */
    fun seekToTimestamp(ts: Long) {
        val pts = _points.value
        if (pts.isEmpty()) return
        var best = 0
        var bestD = Long.MAX_VALUE
        for (i in pts.indices) {
            val d = kotlin.math.abs(pts[i].timestamp_ms - ts)
            if (d < bestD) { bestD = d; best = i }
        }
        _index.value = best
    }

    override fun onCleared() {
        ticker?.cancel()
        super.onCleared()
    }
}

object ReplayVmFactory : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        val provider = ServiceLocator.provider ?: error("ServiceLocator not initialized")
        return ReplayViewModel(provider) as T
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReplayScreen(vm: ReplayViewModel = viewModel(factory = ReplayVmFactory)) {
    val session = LocalSession.current
    val context = androidx.compose.ui.platform.LocalContext.current
    val branding by session.branding.collectAsState()
    val useGoogleMap = (branding.map_provider.ifBlank { "osm" }) == "google"
    val serverUrl by session.serverUrl.collectAsState()
    val devices by vm.devices.collectAsState()
    val imei by vm.imei.collectAsState()
    val points by vm.points.collectAsState()
    val index by vm.index.collectAsState()
    val playing by vm.playing.collectAsState()
    val speed by vm.speed.collectAsState()
    val follow by vm.follow.collectAsState()
    val loading by vm.loading.collectAsState()
    val error by vm.error.collectAsState()
    val fromDays by vm.fromDays.collectAsState()
    var heatMode by remember { mutableStateOf(false) }
    val camera = rememberCameraPositionState()

    LaunchedEffect(serverUrl) { vm.attach(serverUrl) }

    // Route coloring: Turbo gradient (default) vs fixed speed brackets (heatmap).
    val segData = remember(points, heatMode) { buildSegGroups(points, heatMode) }
    val segGroups = segData.first
    val minS = segData.second
    val maxS = segData.third
    val current = points.getOrNull(index)
    // Traveled portion per segment (only the active one is partial).
    val traveled: List<List<LatLng>> = remember(points, index, segGroups) {
        segGroups.map { g ->
            when {
                index >= g.endIdx -> g.pts
                index >= g.startIdx -> {
                    val n = index - g.startIdx + 1
                    g.pts.take(n)
                }
                else -> emptyList()
            }
        }
    }
    // Directional speed arrows sampled along the route (max 150, like web).
    val arrows: List<Triple<LatLng, Float, Color>> = remember(points, minS, maxS) {
        if (points.size < 2) emptyList()
        else {
            val step = maxOf(1, points.size / 150)
            val out = mutableListOf<Triple<LatLng, Float, Color>>()
            var i = 0
            while (i < points.size) {
                val p = points[i]
                out.add(Triple(LatLng(p.latitude, p.longitude), p.angle.toFloat(), speedColorCompose(p.speed, minS, maxS)))
                i += step
            }
            out
        }
    }
    // 2x bigger vehicle arrow (web: OSM 68px, Google scale 1.1).
    val carIcon: BitmapDescriptor? = remember(context) {
        runCatching { navArrowIconSized(context, true, false, sizeDp = 96) }.getOrNull()
    }

    LaunchedEffect(current?.latitude, current?.longitude, follow) {
        if (follow && current != null && useGoogleMap) {
            runCatching {
                camera.animate(CameraUpdateFactory.newLatLng(LatLng(current.latitude, current.longitude)))
            }
        }
    }
    LaunchedEffect(points, useGoogleMap) {
        val first = points.firstOrNull()
        if (first != null && useGoogleMap) {
            runCatching {
                camera.move(CameraUpdateFactory.newLatLngZoom(LatLng(first.latitude, first.longitude), 13f))
            }
        }
    }

    val scope = rememberCoroutineScope()
    // v1.1.1: top filter card defaults to a compact collapsed pill so the map dominates.
    var topExpanded by remember { mutableStateOf(false) }
    var sheetCollapsed by remember { mutableStateOf(false) }
    var chartVisible by remember { mutableStateOf(false) }
    var fitSignal by remember { mutableStateOf(0) }
    // No solid header bar — the map extends edge-to-edge under the status bar.
    Box(Modifier.fillMaxSize()) {
            // 1. Full-screen map layer (bottom-most, edge-to-edge to the bottom bar).
            if (points.isEmpty()) {
                Column(
                    modifier = Modifier.fillMaxSize().padding(top = 170.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    if (loading) LoadingRow("Loading track…")
                    else EmptyState(tr("rpl.no_track"), tr("rpl.no_track_hint"))
                }
            } else if (useGoogleMap) {
                GoogleMap(
                    modifier = Modifier.fillMaxSize(),
                    cameraPositionState = camera,
                    properties = MapProperties(),
                    uiSettings = MapUiSettings(
                        zoomControlsEnabled = true,
                        myLocationButtonEnabled = false
                    ),
                    // Keep route + marker clear of the floating top/bottom cards.
                    contentPadding = PaddingValues(top = 200.dp, bottom = 270.dp),
                    onMapLoaded = { },
                    onMapClick = { }
                ) {
                    // Full route (faint) + traveled (opaque) per speed color.
                    segGroups.forEachIndexed { gi, g ->
                        if (g.pts.size > 1) {
                            Polyline(points = g.pts, width = 8f, color = g.color.copy(alpha = 0.35f))
                            val tp = traveled.getOrNull(gi).orEmpty()
                            if (tp.size > 1) Polyline(points = tp, width = 8f, color = g.color)
                        }
                    }
                    // Directional speed arrows along the route.
                    arrows.forEach { (pos, heading, col) ->
                        Marker(
                            state = MarkerState(pos),
                            title = null,
                            snippet = null,
                            icon = arrowDescriptor(context, col),
                            rotation = heading,
                            anchor = androidx.compose.ui.geometry.Offset(0.5f, 0.5f)
                        )
                    }
                    current?.let {
                        Marker(
                            state = MarkerState(LatLng(it.latitude, it.longitude)),
                            title = "${it.speed} km/h",
                            snippet = formatDateTime(it.timestamp_ms) + " • ign ${com.trackpulse.app.ui.fmtIgn(it)}",
                            icon = carIcon ?: navArrowIconSized(context, true, false, 48),
                            rotation = it.angle.toFloat(),
                            anchor = androidx.compose.ui.geometry.Offset(0.5f, 0.5f)
                        )
                    }
                    // Distinct Start / End markers.
                    points.firstOrNull()?.let { s ->
                        Marker(
                            state = MarkerState(LatLng(s.latitude, s.longitude)),
                            title = "Start",
                            snippet = formatDateTime(s.timestamp_ms)
                        )
                    }
                    if (points.size > 1) {
                        points.last().let { e ->
                            Marker(
                                state = MarkerState(LatLng(e.latitude, e.longitude)),
                                title = "End",
                                snippet = formatDateTime(e.timestamp_ms)
                            )
                        }
                    }
                }
            } else {
                OsmReplayMap(
                    points = points,
                    index = index,
                    follow = follow,
                    segGroups = segGroups,
                    minS = minS,
                    maxS = maxS,
                    fitSignal = fitSignal
                )
            }
            if (error != null) {
                Box(
                    Modifier.align(Alignment.TopCenter).padding(top = 76.dp)
                        .padding(horizontal = 12.dp)
                ) {
                    ErrorBar(error!!, onRetry = { vm.load() }, onDismiss = { vm.clearError() })
                }
            }
            // Floating circular refresh (top-right, below the pill).
            Surface(
                modifier = Modifier.align(Alignment.TopEnd).padding(top = 76.dp, end = 12.dp),
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                shadowElevation = 4.dp
            ) {
                IconButton(onClick = { vm.load() }, modifier = Modifier.size(40.dp)) {
                    Icon(Icons.Filled.Refresh, contentDescription = "Reload")
                }
            }
            // 2. Collapsible floating top pill (collapsed by default for max map).
            Surface(
                modifier = Modifier.align(Alignment.TopCenter).padding(horizontal = 12.dp, vertical = 8.dp).fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                shadowElevation = 4.dp
            ) {
                if (!topExpanded) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            (devices.find { it.imei == imei }?.displayName ?: tr("rpl.device")) +
                                " • " + (points.firstOrNull()?.let { formatReplayPill(it.timestamp_ms) } ?: "—") +
                                " – " + (points.lastOrNull()?.let { formatReplayPill(it.timestamp_ms) } ?: "—"),
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(
                            onClick = { if (playing) vm.pause() else vm.play() },
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(
                                if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                contentDescription = if (playing) "Pause" else "Play",
                                tint = FleetBlue
                            )
                        }
                        IconButton(onClick = { topExpanded = true }, modifier = Modifier.size(32.dp)) {
                            Icon(Icons.Filled.ExpandMore, contentDescription = "Expand")
                        }
                    }
                } else {
                    Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            var devExpanded by remember { mutableStateOf(false) }
                            ExposedDropdownMenuBox(
                                expanded = devExpanded,
                                onExpandedChange = { devExpanded = !devExpanded },
                                modifier = Modifier.weight(1f)
                            ) {
                                OutlinedTextField(
                                    value = devices.find { it.imei == imei }?.displayName ?: "Select device",
                                    onValueChange = {}, readOnly = true,
                                    label = { Text(tr("rpl.device")) },
                                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(devExpanded) },
                                    singleLine = true,
                                    modifier = Modifier.menuAnchor(MenuAnchorType.PrimaryNotEditable).fillMaxWidth()
                                )
                                ExposedDropdownMenu(expanded = devExpanded, onDismissRequest = { devExpanded = false }) {
                                    devices.forEach { d ->
                                        DropdownMenuItem(
                                            text = { Text(d.displayName, maxLines = 1, softWrap = false) },
                                            onClick = { vm.setImei(d.imei); devExpanded = false; topExpanded = false }
                                        )
                                    }
                                }
                            }
                            OutlinedTextField(
                                value = fromDays, onValueChange = { vm.setFromDays(it) },
                                label = { Text(tr("rpl.days")) }, singleLine = true,
                                modifier = Modifier.weight(0.35f)
                            )
                            IconButton(onClick = { vm.load() }, modifier = Modifier.size(32.dp)) {
                                Icon(Icons.Filled.Refresh, contentDescription = "Reload")
                            }
                            IconButton(onClick = { topExpanded = false }, modifier = Modifier.size(32.dp)) {
                                Icon(Icons.Filled.ExpandLess, contentDescription = "Minimize")
                            }
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = Color(0xFF22C55E),
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(
                                    points.firstOrNull()?.let { formatReplayPill(it.timestamp_ms) } ?: "—",
                                    color = Color.White,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                                )
                            }
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = Color(0xFFE5E7EB),
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(
                                    points.lastOrNull()?.let { formatReplayPill(it.timestamp_ms) } ?: "—",
                                    color = Color(0xFF374151),
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                                )
                            }
                            Button(
                                onClick = { if (playing) vm.pause() else vm.play(); topExpanded = false },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = Color(0xFF2563EB),
                                    contentColor = Color.White
                                )
                            ) {
                                Icon(
                                    if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                    contentDescription = null
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(if (playing) "Pause" else "Play", maxLines = 1, softWrap = false)
                            }
                        }
                    }
                }
            }
            // 3. Floating right-edge map controls.
            if (points.isNotEmpty()) {
                Column(
                    modifier = Modifier.align(Alignment.CenterEnd).padding(end = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Surface(
                        shape = CircleShape,
                        color = if (heatMode) MaterialTheme.colorScheme.primaryContainer
                        else MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                        shadowElevation = 4.dp
                    ) {
                        IconButton(onClick = { heatMode = !heatMode }) {
                            Icon(Icons.Filled.Layers, contentDescription = "Speed Heatmap")
                        }
                    }
                    Surface(
                        shape = CircleShape,
                        color = if (follow) MaterialTheme.colorScheme.primaryContainer
                        else MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                        shadowElevation = 4.dp
                    ) {
                        IconButton(onClick = { vm.toggleFollow() }) {
                            Icon(Icons.Filled.MyLocation, contentDescription = "Follow Vehicle")
                        }
                    }
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                        shadowElevation = 4.dp
                    ) {
                        IconButton(onClick = {
                            if (useGoogleMap) {
                                scope.launch {
                                    runCatching {
                                        val b = LatLngBounds.builder()
                                        points.forEach { b.include(LatLng(it.latitude, it.longitude)) }
                                        camera.animate(CameraUpdateFactory.newLatLngBounds(b.build(), 140))
                                    }
                                }
                            } else {
                                fitSignal++
                            }
                        }) {
                            Icon(Icons.Filled.FitScreen, contentDescription = "Fit Route Bounds")
                        }
                    }
                }
            }
            // 4. Floating collapsible bottom playback + chart sheet.
            if (points.isNotEmpty()) {
                val size = points.size
                val totalKm = trackDistanceKm(points)
                Surface(
                    modifier = Modifier.align(Alignment.BottomCenter).padding(10.dp).fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
                    shadowElevation = 6.dp
                ) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                current?.let { "${formatDateTime(it.timestamp_ms)} • ${it.speed} km/h" } ?: "",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                "%.2f km".format(totalKm),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                                softWrap = false
                            )
                            IconButton(onClick = { chartVisible = !chartVisible }, modifier = Modifier.size(32.dp)) {
                                Icon(
                                    Icons.Filled.ShowChart,
                                    contentDescription = "Chart",
                                    tint = if (chartVisible) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            IconButton(
                                onClick = { sheetCollapsed = !sheetCollapsed },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(
                                    if (sheetCollapsed) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                                    contentDescription = "Collapse"
                                )
                            }
                        }
                        AnimatedVisibility(visible = chartVisible && !sheetCollapsed) {
                            SpeedTelemetryChart(
                                points = points,
                                index = index,
                                chartHeight = 140.dp,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        if (!sheetCollapsed) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                IconButton(onClick = { vm.stepBy(-10) }, modifier = Modifier.size(40.dp)) {
                                    Icon(Icons.Filled.SkipPrevious, contentDescription = "Back")
                                }
                                IconButton(onClick = { if (playing) vm.pause() else vm.play() }, modifier = Modifier.size(40.dp)) {
                                    Icon(
                                        if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                        contentDescription = if (playing) "Pause" else "Play"
                                    )
                                }
                                Slider(
                                    value = if (size > 1) index.toFloat() / (size - 1) else 0f,
                                    onValueChange = { vm.seek(it) },
                                    modifier = Modifier.weight(1f)
                                )
                                FilterChip(
                                    selected = false,
                                    onClick = { vm.cycleSpeed() },
                                    label = { Text("${speed}×", maxLines = 1, softWrap = false) }
                                )
                                IconButton(onClick = { vm.stepBy(10) }, modifier = Modifier.size(40.dp)) {
                                    Icon(Icons.Filled.SkipNext, contentDescription = "Forward")
                                }
                            }
                        }
                    }
                }
            }
        }
    }

// Cache colored arrow descriptors by Turbo bucket (24 max, avoids 150 bitmaps).
private val arrowCache = mutableMapOf<String, BitmapDescriptor>()
private fun arrowDescriptor(context: android.content.Context, color: Color): BitmapDescriptor {
    val key = "${(color.red * 255).toInt()},${(color.green * 255).toInt()},${(color.blue * 255).toInt()}"
    return arrowCache.getOrPut(key) {
        val sizePx = (20 * context.resources.displayMetrics.density).toInt()
        val bitmap = android.graphics.Bitmap.createBitmap(sizePx, sizePx, android.graphics.Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bitmap)
        val r = (color.red * 255).toInt()
        val g = (color.green * 255).toInt()
        val b = (color.blue * 255).toInt()
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            this.color = android.graphics.Color.rgb(r, g, b)
            style = android.graphics.Paint.Style.FILL
        }
        val stroke = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            this.color = android.graphics.Color.WHITE
            style = android.graphics.Paint.Style.STROKE
            strokeWidth = 2f * context.resources.displayMetrics.density
            strokeJoin = android.graphics.Paint.Join.ROUND
        }
        val path = android.graphics.Path().apply {
            val cx = sizePx / 2f
            moveTo(cx, sizePx * 0.08f)
            lineTo(cx + sizePx * 0.32f, sizePx * 0.88f)
            lineTo(cx, sizePx * 0.66f)
            lineTo(cx - sizePx * 0.32f, sizePx * 0.88f)
            close()
        }
        canvas.drawPath(path, paint)
        canvas.drawPath(path, stroke)
        com.google.android.gms.maps.model.BitmapDescriptorFactory.fromBitmap(bitmap)
    }
}

@Composable
private fun OsmReplayMap(
    points: List<Position>,
    index: Int,
    follow: Boolean,
    segGroups: List<SegGroup>,
    minS: Int,
    maxS: Int,
    fitSignal: Int = 0
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val dark = com.trackpulse.app.ui.rememberAppDarkTheme()
    val holders = remember { mutableMapOf<String, Any>() }
    // Rebuild overlays when the track changes (new device/range).
    androidx.compose.runtime.key(points.size, points.firstOrNull()?.timestamp_ms, points.lastOrNull()?.timestamp_ms) {
    androidx.compose.ui.viewinterop.AndroidView(
        factory = { ctx ->
            com.trackpulse.app.ui.maps.createOsmMap(ctx).also { mv ->
                com.trackpulse.app.ui.maps.setOsmDark(mv, dark)
                // Traccar-style Turbo segments: faint full + opaque traveled.
                val fulls = mutableListOf<org.osmdroid.views.overlay.Polyline>()
                val travs = mutableListOf<org.osmdroid.views.overlay.Polyline>()
                // Rebuild LatLng groups into GeoPoints via seg index ranges.
                val bounds = points.map { org.osmdroid.util.GeoPoint(it.latitude, it.longitude) }
                // For OSM we re-derive groups from indices (same bucketing).
                var gi = 0
                for (g in segGroups) {
                    val gp = g.pts.map { org.osmdroid.util.GeoPoint(it.latitude, it.longitude) }
                    val full = org.osmdroid.views.overlay.Polyline().apply {
                        outlinePaint.color = g.androidColor
                        outlinePaint.alpha = 90
                        outlinePaint.strokeWidth = 8f
                    }
                    full.setPoints(gp)
                    val trav = org.osmdroid.views.overlay.Polyline().apply {
                        outlinePaint.color = g.androidColor
                        outlinePaint.alpha = 255
                        outlinePaint.strokeWidth = 8f
                    }
                    trav.setPoints(emptyList())
                    mv.overlays.add(full)
                    mv.overlays.add(trav)
                    fulls.add(full)
                    travs.add(trav)
                    gi++
                }
                // Directional speed arrows (max 150, static along route).
                val arrowOverlays = mutableListOf<org.osmdroid.views.overlay.Marker>()
                if (points.size >= 2) {
                    val step = maxOf(1, points.size / 150)
                    var i = 0
                    while (i < points.size) {
                        val p = points[i]
                        val col = com.trackpulse.app.ui.speedColorAndroid(p.speed, minS, maxS)
                        val m = com.trackpulse.app.ui.maps.speedArrowMarker(mv, ctx, p.angle.toFloat(), col, "${p.speed} km/h")
                        m.position = org.osmdroid.util.GeoPoint(p.latitude, p.longitude)
                        mv.overlays.add(m)
                        arrowOverlays.add(m)
                        i += step
                    }
                }
                // 2x bigger vehicle arrow (web OSM 68px).
                val car = com.trackpulse.app.ui.maps.navMarker(mv, ctx, true, 0f, "Vehicle", sizeDp = 68)
                mv.overlays.add(car)
                holders["fulls"] = fulls
                holders["travs"] = travs
                holders["car"] = car
                holders["map"] = mv
                holders["fitted"] = false
                if (bounds.size > 1) {
                    // Center now; the bounds fit runs post-layout in update{}
                    // (zoomToBoundingBox on a zero-size view spins the CPU).
                    mv.controller.setCenter(bounds[bounds.size / 2])
                    mv.controller.setZoom(13.0)
                } else if (bounds.size == 1) {
                    mv.controller.setCenter(bounds[0])
                    mv.controller.setZoom(15.0)
                }
            }
        },
        update = { mv ->
            com.trackpulse.app.ui.maps.setOsmDark(mv, dark)
            // Deferred bounds fit: once per track, after layout, guarding the ANR.
            if (holders["fitted"] != true && points.size > 1 && mv.width > 0 && mv.height > 0) {
                holders["fitted"] = true
                com.trackpulse.app.ui.maps.fitBoundsSafe(
                    mv,
                    points.map { org.osmdroid.util.GeoPoint(it.latitude, it.longitude) },
                    140
                )
            }
            // Manual re-fit from the floating Fit button (wider padding for the
            // floating top bar + bottom sheet).
            if (fitSignal != (holders["fitDone"] as? Int ?: 0) && points.size > 1 && mv.width > 0 && mv.height > 0) {
                holders["fitDone"] = fitSignal
                com.trackpulse.app.ui.maps.fitBoundsSafe(
                    mv,
                    points.map { org.osmdroid.util.GeoPoint(it.latitude, it.longitude) },
                    140
                )
            }
            @Suppress("UNCHECKED_CAST")
            val fulls = holders["fulls"] as? List<org.osmdroid.views.overlay.Polyline> ?: return@AndroidView
            @Suppress("UNCHECKED_CAST")
            val travs = holders["travs"] as? List<org.osmdroid.views.overlay.Polyline> ?: return@AndroidView
            val car = holders["car"] as? org.osmdroid.views.overlay.Marker ?: return@AndroidView
            val cur = points.getOrNull(index) ?: return@AndroidView
            // Reveal traveled portion per segment.
            for ((gi, g) in segGroups.withIndex()) {
                val trav = travs.getOrNull(gi) ?: continue
                val full = fulls.getOrNull(gi) ?: continue
                val want: List<org.osmdroid.util.GeoPoint> = when {
                    index >= g.endIdx -> full.points
                    index >= g.startIdx -> {
                        val n = index - g.startIdx + 1
                        g.pts.take(n).map { org.osmdroid.util.GeoPoint(it.latitude, it.longitude) }
                    }
                    else -> emptyList()
                }
                trav.setPoints(want)
            }
            val gp = org.osmdroid.util.GeoPoint(cur.latitude, cur.longitude)
            car.position = gp
            car.rotation = cur.angle.toFloat()
            car.title = "${cur.speed} km/h"
            car.snippet = com.trackpulse.app.ui.formatDateTime(cur.timestamp_ms)
            if (follow) mv.controller.animateTo(gp)
            mv.invalidate()
        },
        modifier = Modifier.fillMaxSize()
    )
    androidx.compose.runtime.DisposableEffect(Unit) {
        onDispose {
            try { (holders["map"] as? org.osmdroid.views.MapView)?.onDetach() } catch (_: Exception) {}
            holders.clear()
        }
    }
    } // key(track)
}
