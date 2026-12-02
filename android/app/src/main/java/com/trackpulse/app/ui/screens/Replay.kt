package com.trackpulse.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CalendarToday
import androidx.compose.material.icons.filled.LocalShipping
import androidx.compose.material.icons.filled.PanTool
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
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
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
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
import com.trackpulse.app.ui.formatDuration
import com.trackpulse.app.ui.navArrowIconSized
import com.trackpulse.app.ui.speedBucketColor
import com.trackpulse.app.ui.speedColorCompose
import com.trackpulse.app.ui.trackDistanceKm
import com.trackpulse.app.ui.tr
import com.trackpulse.app.ui.turboRgb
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
    java.time.format.DateTimeFormatter.ofPattern("MM-dd-yyyy hh:mm a", java.util.Locale.US)

/** Pill-style date used by the replay range header (06-01-2021 12:00 AM style). */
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
        val id = _imei.value ?: return
        if (serverUrl.isBlank()) return
        viewModelScope.launch {
            _loading.value = true
            _error.value = null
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
            _loading.value = false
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
    val stops by vm.stops.collectAsState()
    val trips by vm.trips.collectAsState()
    val alerts by vm.alerts.collectAsState()
    var heatMode by remember { mutableStateOf(false) }
    var sheetTab by remember { mutableStateOf(0) }
    var timelineFilter by remember { mutableStateOf(0) } // 0 All, 1 Running, 2 Idle, 3 Stop
    val camera = rememberCameraPositionState()
    // Chronological activity segments (running vs idle/stop), capped at 200.
    val timelineSegs = remember(points) { buildTimelineSegments(points) }
    val headerSplits = remember(points) { computeReplaySplits(points) }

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

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(tr("rpl.title"), fontWeight = FontWeight.Bold) },
                actions = {
                    IconButton(onClick = { vm.load() }) {
                        Icon(Icons.Filled.Refresh, contentDescription = "Reload")
                    }
                }
            )
        }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (error != null) {
                ErrorBar(error!!, onRetry = { vm.load() }, onDismiss = { vm.clearError() })
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                var expanded by remember { mutableStateOf(false) }
                ExposedDropdownMenuBox(
                    expanded = expanded,
                    onExpandedChange = { expanded = !expanded },
                    modifier = Modifier.weight(1f)
                ) {
                    OutlinedTextField(
                        value = devices.find { it.imei == imei }?.displayName ?: "Select device",
                        onValueChange = {}, readOnly = true,
                        label = { Text(tr("rpl.device")) },
                        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
                        modifier = Modifier.menuAnchor(MenuAnchorType.PrimaryNotEditable).fillMaxWidth()
                    )
                    ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                        devices.forEach { d ->
                            DropdownMenuItem(
                                text = { Text(d.displayName) },
                                onClick = { vm.setImei(d.imei); expanded = false }
                            )
                        }
                    }
                }
                OutlinedTextField(
                    value = fromDays, onValueChange = { vm.setFromDays(it) },
                    label = { Text(tr("rpl.days")) }, singleLine = true,
                    modifier = Modifier.weight(0.4f)
                )
            }
            // Range pills: green start, grey end, solid blue Play Replay.
            ReplayRangePills(
                startMs = points.firstOrNull()?.timestamp_ms,
                endMs = points.lastOrNull()?.timestamp_ms,
                playing = playing,
                onPlay = { if (playing) vm.pause() else vm.play() }
            )
            Card(
                modifier = Modifier.fillMaxWidth().padding(12.dp),
                elevation = CardDefaults.cardElevation(2.dp)
            ) {
                if (points.isEmpty()) {
                    if (loading) LoadingRow("Loading track…")
                    else EmptyState(tr("rpl.no_track"), tr("rpl.no_track_hint"))
                } else if (useGoogleMap) {
                    GoogleMap(
                        modifier = Modifier.fillMaxWidth().height(320.dp),
                        cameraPositionState = camera,
                        properties = MapProperties(),
                        // Zoom +/- bottom-right (web parity).
                        uiSettings = MapUiSettings(zoomControlsEnabled = true)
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
                        // Distinct Start / End markers + Stop P markers with duration.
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
                        // Stop P markers (stops ≥5 min) with duration labels.
                        stops.take(50).forEach { s ->
                            Marker(
                                state = MarkerState(LatLng(s.latitude, s.longitude)),
                                title = "P • ${com.trackpulse.app.ui.formatDuration(s.duration_secs)}",
                                snippet = formatDateTime(s.start_ms)
                            )
                        }
                    }
                } else {
                    OsmReplayMap(points = points, index = index, follow = follow, segGroups = segGroups, minS = minS, maxS = maxS)
                }
            }
            // Summary strip: distance + alerts badges with running/idle/stop bars.
            if (points.isNotEmpty()) {
                ReplaySummaryStrip(splits = headerSplits, alertCount = alerts.size)
            }
            // Speed legend: Turbo gradient (default) vs fixed brackets (heatmap).
            if (points.isNotEmpty()) {
                if (heatMode) SpeedBracketLegend() else SpeedLegend(minS = minS, maxS = maxS)
                SpeedTelemetryChart(points = points, index = index)
            }
            if (points.isNotEmpty()) {
                val size = points.size
                Text(
                    current?.let {
                        "${formatDateTime(it.timestamp_ms)} • ${it.speed} km/h • ${index + 1}/$size"
                    } ?: "",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(horizontal = 16.dp)
                )
                Slider(
                    value = if (size > 1) index.toFloat() / (size - 1) else 0f,
                    onValueChange = { vm.seek(it) },
                    modifier = Modifier.padding(horizontal = 16.dp)
                )
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = { vm.stepBy(-10) }) {
                        Icon(Icons.Filled.SkipPrevious, contentDescription = "Back")
                    }
                    IconButton(onClick = { if (playing) vm.pause() else vm.play() }) {
                        Icon(
                            if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                            contentDescription = if (playing) "Pause" else "Play"
                        )
                    }
                    IconButton(onClick = { vm.stepBy(10) }) {
                        Icon(Icons.Filled.SkipNext, contentDescription = "Forward")
                    }
                    FilterChip(selected = false, onClick = { vm.cycleSpeed() }, label = { Text("${speed}×") })
                    FilterChip(selected = follow, onClick = { vm.toggleFollow() }, label = { Text(if (follow) "Following" else "Follow") })
                    FilterChip(selected = heatMode, onClick = { heatMode = !heatMode }, label = { Text("Speed Heatmap") })
                }
                Text(
                    "${trackDistanceKm(points).let { "%.2f km".format(it) }} total • ${points.size} points",
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                )
                if (points.isNotEmpty()) {
                    ReplayHudCard(splits = remember(points) { computeReplaySplits(points) })
                    ReplayTimelineSheet(
                        tab = sheetTab,
                        onTab = { sheetTab = it },
                        trips = trips,
                        stops = stops,
                        alerts = alerts,
                        onSeekTo = { ts -> vm.seekToTimestamp(ts) }
                    )
                    // Chronological trip & stop timeline (4-filter activity log).
                    ReplayActivityTimeline(
                        segments = timelineSegs,
                        filter = timelineFilter,
                        onFilter = { timelineFilter = it },
                        alerts = alerts,
                        onSeekTo = { ts -> vm.seekToTimestamp(ts) }
                    )
                }
            }
        }
    }
}

@Composable
private fun SpeedBracketLegend() {
    val items = listOf(
        Color(0xFF64748B) to "0",
        Color(0xFF06B6D4) to "1–40",
        Color(0xFF22C55E) to "41–80",
        Color(0xFFF59E0B) to "81–110",
        Color(0xFFEF4444) to ">110"
    )
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items.forEach { (c, label) ->
                androidx.compose.foundation.layout.Box(
                    Modifier.weight(1f).height(8.dp)
                        .background(c, shape = androidx.compose.foundation.shape.RoundedCornerShape(4.dp))
                )
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("0", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("km/h brackets", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(">110", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun ReplayHudCard(splits: ReplaySplits) {
    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
        elevation = CardDefaults.cardElevation(1.dp)
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "%.2f km".format(splits.distanceKm),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
                Spacer(Modifier.weight(1f))
                Text(
                    "max ${splits.maxSpeed} • avg %.0f km/h".format(splits.avgSpeed),
                    style = MaterialTheme.typography.labelMedium
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                HudSplit("Running", splits.runningSecs, Color(0xFF22C55E))
                HudSplit("Idle", splits.idleSecs, Color(0xFFF59E0B))
                HudSplit("Stopped", splits.stopSecs, Color(0xFF64748B))
            }
            Text(
                splits.fuelPer100?.let { "⛽ %.1f L/100km".format(it) +
                    (splits.fuelPerHour?.let { h -> " • %.1f L/h".format(h) } ?: "") }
                    ?: "⛽ fuel —",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary
            )
        }
    }
}

@Composable
private fun HudSplit(label: String, secs: Long, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("●", color = color)
        Spacer(Modifier.width(4.dp))
        Text(
            "$label ${formatDuration(secs)}",
            style = MaterialTheme.typography.labelMedium
        )
    }
}

@Composable
private fun ReplayTimelineSheet(
    tab: Int,
    onTab: (Int) -> Unit,
    trips: List<com.trackpulse.app.data.Trip>,
    stops: List<com.trackpulse.app.data.Stop>,
    alerts: List<com.trackpulse.app.data.Event>,
    onSeekTo: (Long) -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
        elevation = CardDefaults.cardElevation(1.dp)
    ) {
        Column(Modifier.padding(12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("Trips", "Stops", "Alerts").forEachIndexed { i, label ->
                    FilterChip(
                        selected = tab == i,
                        onClick = { onTab(i) },
                        label = {
                            val n = when (i) {
                                0 -> trips.size
                                1 -> stops.size
                                else -> alerts.size
                            }
                            Text("$label ($n)")
                        }
                    )
                }
            }
            Spacer(Modifier.height(4.dp))
            androidx.compose.foundation.lazy.LazyColumn(
                modifier = Modifier.fillMaxWidth().height(170.dp)
            ) {
                when (tab) {
                    0 -> items(trips.size) { i ->
                        val t = trips[i]
                        TimelineRow(
                            dot = Color(0xFF22C55E),
                            title = "${formatDateTime(t.start_ms)} → ${formatDateTime(t.end_ms)}",
                            sub = "%.1f km • %s • max %d".format(
                                t.distance_km, formatDuration(t.duration_secs), t.max_speed_kmh
                            ),
                            onClick = { onSeekTo(t.start_ms) }
                        )
                    }
                    1 -> items(stops.size) { i ->
                        val s = stops[i]
                        TimelineRow(
                            dot = Color(0xFF64748B),
                            title = "P • ${formatDateTime(s.start_ms)} (${formatDuration(s.duration_secs)})",
                            sub = "%.5f, %.5f".format(s.latitude, s.longitude),
                            onClick = { onSeekTo(s.start_ms) }
                        )
                    }
                    else -> items(alerts.size) { i ->
                        val e = alerts[i]
                        val c = when {
                            e.eventType.contains("overspeed", true) -> Color(0xFFEF4444)
                            e.eventType.contains("geofence", true) -> Color(0xFFAF52DE)
                            e.eventType.contains("idle", true) -> Color(0xFFF59E0B)
                            else -> MaterialTheme.colorScheme.primary
                        }
                        TimelineRow(
                            dot = c,
                            title = e.message.ifBlank { e.eventType },
                            sub = formatDateTime(e.timestamp_ms),
                            onClick = { onSeekTo(e.timestamp_ms) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TimelineRow(dot: Color, title: String, sub: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
            .clickable(onClick = onClick),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text("●", color = dot)
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(sub, style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

// --- Chronological Trip & Stop Timeline (redesign) ---------------------------

@Composable
private fun ReplayRangePills(
    startMs: Long?,
    endMs: Long?,
    playing: Boolean,
    onPlay: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier.weight(1f)
                .background(Color(0xFF22C55E), shape = RoundedCornerShape(8.dp))
                .padding(horizontal = 10.dp, vertical = 8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.CalendarToday, contentDescription = null, tint = Color.White)
                Spacer(Modifier.width(6.dp))
                Text(
                    startMs?.let { formatReplayPill(it) } ?: "—",
                    style = MaterialTheme.typography.labelMedium,
                    color = Color.White,
                    maxLines = 1
                )
            }
        }
        Box(
            modifier = Modifier.weight(1f)
                .background(Color(0xFFE5E7EB), shape = RoundedCornerShape(8.dp))
                .padding(horizontal = 10.dp, vertical = 8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.CalendarToday, contentDescription = null, tint = Color(0xFF374151))
                Spacer(Modifier.width(6.dp))
                Text(
                    endMs?.let { formatReplayPill(it) } ?: "—",
                    style = MaterialTheme.typography.labelMedium,
                    color = Color(0xFF374151),
                    maxLines = 1
                )
            }
        }
        androidx.compose.material3.Button(
            onClick = onPlay,
            colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                containerColor = Color(0xFF2563EB),
                contentColor = Color.White
            )
        ) {
            Icon(
                if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                contentDescription = null
            )
            Spacer(Modifier.width(4.dp))
            Text("Play")
        }
    }
}

@Composable
private fun ReplaySummaryStrip(splits: ReplaySplits, alertCount: Int) {
    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
        elevation = CardDefaults.cardElevation(1.dp)
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .background(Color(0xFFDBEAFE), shape = RoundedCornerShape(8.dp))
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Text(
                        "%.0f km".format(splits.distanceKm),
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFF1D4ED8)
                    )
                }
                Box(
                    modifier = Modifier
                        .background(Color(0xFFFEE2E2), shape = RoundedCornerShape(8.dp))
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Text(
                        "$alertCount Alert(s)",
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFFB91C1C)
                    )
                }
            }
            val total = (splits.runningSecs + splits.idleSecs + splits.stopSecs).coerceAtLeast(1L)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ReplayStripBar("Running", splits.runningSecs, splits.runningSecs.toFloat() / total, Color(0xFF22C55E), Modifier.weight(1f))
                ReplayStripBar("Stop", splits.stopSecs, splits.stopSecs.toFloat() / total, Color(0xFFEF4444), Modifier.weight(1f))
                ReplayStripBar("Idle", splits.idleSecs, splits.idleSecs.toFloat() / total, Color(0xFFF59E0B), Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun ReplayStripBar(
    label: String,
    secs: Long,
    frac: Float,
    color: Color,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        LinearProgressIndicator(
            progress = { frac.coerceIn(0f, 1f) },
            color = color,
            trackColor = color.copy(alpha = 0.2f),
            modifier = Modifier.fillMaxWidth().height(6.dp)
        )
        Text(formatDuration(secs), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun ReplayActivityTimeline(
    segments: List<TimelineSeg>,
    filter: Int,
    onFilter: (Int) -> Unit,
    alerts: List<com.trackpulse.app.data.Event>,
    onSeekTo: (Long) -> Unit
) {
    val filtered = remember(segments, filter) {
        when (filter) {
            1 -> segments.filterIsInstance<TimelineSeg.Running>()
            2 -> segments.filterIsInstance<TimelineSeg.Stationary>().filter { it.idle }
            3 -> segments.filterIsInstance<TimelineSeg.Stationary>().filter { !it.idle }
            else -> segments
        }
    }
    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
        elevation = CardDefaults.cardElevation(1.dp)
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Vehicle Timeline", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("All", "Running", "Idle", "Stop").forEachIndexed { i, label ->
                    val n = when (i) {
                        1 -> segments.count { it is TimelineSeg.Running }
                        2 -> segments.count { it is TimelineSeg.Stationary && it.idle }
                        3 -> segments.count { it is TimelineSeg.Stationary && !it.idle }
                        else -> segments.size
                    }
                    FilterChip(
                        selected = filter == i,
                        onClick = { onFilter(i) },
                        label = { Text("$label ($n)") }
                    )
                }
            }
            if (filtered.isEmpty()) {
                EmptyState("No activity", "No segments match this filter.")
            } else {
                androidx.compose.foundation.lazy.LazyColumn(
                    modifier = Modifier.fillMaxWidth().height(340.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(filtered.size) { idx ->
                        when (val seg = filtered[idx]) {
                            is TimelineSeg.Running -> {
                                val inRange = alerts.count { it.timestamp_ms in seg.startMs..seg.endMs }
                                RunningTimelineCard(seg = seg, alertsInRange = inRange, onSeekTo = onSeekTo)
                            }
                            is TimelineSeg.Stationary -> StationaryTimelineCard(seg = seg, onSeekTo = onSeekTo)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RunningTimelineCard(
    seg: TimelineSeg.Running,
    alertsInRange: Int,
    onSeekTo: (Long) -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth().clickable { onSeekTo(seg.startMs) },
        elevation = CardDefaults.cardElevation(1.dp)
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.LocalShipping, contentDescription = null, tint = Color(0xFF22C55E))
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        "${formatDateTime(seg.startMs)} → ${formatDateTime(seg.endMs)}",
                        fontWeight = FontWeight.SemiBold,
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Text(
                        formatDuration((seg.endMs - seg.startMs).coerceAtLeast(0L) / 1000),
                        style = MaterialTheme.typography.labelMedium,
                        color = Color(0xFFB45309)
                    )
                }
                IconButton(onClick = { onSeekTo(seg.startMs) }) {
                    Icon(Icons.Filled.PlayCircle, contentDescription = "Jump to segment", tint = Color(0xFF2563EB))
                }
            }
            // Start → End vertical dot-connector.
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    "● Start %.5f, %.5f".format(seg.startLat, seg.startLon),
                    style = MaterialTheme.typography.labelMedium
                )
                Text(
                    "│",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 4.dp)
                )
                Text(
                    "● End %.5f, %.5f".format(seg.endLat, seg.endLon),
                    style = MaterialTheme.typography.labelMedium
                )
            }
            Text(
                "Avg %.0f km/h • Max %d km/h • %d alert(s) • %d pts".format(seg.avgKmh, seg.maxKmh, alertsInRange, seg.count),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun StationaryTimelineCard(seg: TimelineSeg.Stationary, onSeekTo: (Long) -> Unit) {
    val idle = seg.idle
    val tint = if (idle) Color(0xFFF59E0B) else Color(0xFFEF4444)
    Card(
        modifier = Modifier.fillMaxWidth().clickable { onSeekTo(seg.startMs) },
        elevation = CardDefaults.cardElevation(1.dp)
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Filled.PanTool,
                    contentDescription = null,
                    tint = tint
                )
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        "${if (idle) "Idle" else "Stop"} ${formatDateTime(seg.startMs)} → ${formatDateTime(seg.endMs)}",
                        fontWeight = FontWeight.SemiBold,
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Text(
                        formatDuration((seg.endMs - seg.startMs).coerceAtLeast(0L) / 1000),
                        style = MaterialTheme.typography.labelMedium,
                        color = tint
                    )
                }
                IconButton(onClick = { onSeekTo(seg.startMs) }) {
                    Icon(Icons.Filled.Place, contentDescription = "Jump to stop", tint = Color(0xFF2563EB))
                }
            }
            Text(
                "● %.5f, %.5f • %d pts".format(seg.lat, seg.lon, seg.count),
                style = MaterialTheme.typography.labelMedium
            )
        }
    }
}

@Composable
private fun SpeedLegend(minS: Int, maxS: Int) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        val stops = remember {
            (0..8).map { i ->
                val (r, g, b) = turboRgb(i / 8.0)
                Color(r, g, b)
            }
        }
        Box(
            Modifier.fillMaxWidth().height(8.dp)
                .background(Brush.horizontalGradient(stops), shape = androidx.compose.foundation.shape.RoundedCornerShape(4.dp))
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("$minS km/h", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("speed", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("$maxS km/h", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
    maxS: Int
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
                    90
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
        modifier = Modifier.fillMaxWidth().height(320.dp)
    )
    androidx.compose.runtime.DisposableEffect(Unit) {
        onDispose {
            try { (holders["map"] as? org.osmdroid.views.MapView)?.onDetach() } catch (_: Exception) {}
            holders.clear()
        }
    }
    } // key(track)
}
