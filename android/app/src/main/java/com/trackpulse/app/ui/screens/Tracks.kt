package com.trackpulse.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.google.android.gms.maps.CameraUpdateFactory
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
import com.trackpulse.app.ui.csvFileName
import com.trackpulse.app.ui.formatDateTime
import com.trackpulse.app.ui.formatTime
import com.trackpulse.app.ui.navArrowIcon
import com.trackpulse.app.ui.shareCsv
import com.trackpulse.app.ui.trackDistanceKm
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZoneId

class TracksViewModel(val provider: ApiProvider) : ViewModel() {
    private val _devices = MutableStateFlow<List<Device>>(emptyList())
    val devices: StateFlow<List<Device>> = _devices.asStateFlow()

    private val _imei = MutableStateFlow<String?>(null)
    val imei: StateFlow<String?> = _imei.asStateFlow()

    private val _points = MutableStateFlow<List<Position>>(emptyList())
    val points: StateFlow<List<Position>> = _points.asStateFlow()

    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    private val _fromDays = MutableStateFlow("1")
    val fromDays: StateFlow<String> = _fromDays.asStateFlow()

    private var serverUrl = ""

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
        load()
    }

    fun setFromDays(v: String) {
        _fromDays.value = v.filter { it.isDigit() }.take(4)
    }

    fun clearError() {
        _error.value = null
    }

    fun load() {
        val id = _imei.value ?: return
        if (serverUrl.isBlank()) return
        viewModelScope.launch {
            _loading.value = true
            _error.value = null
            val days = _fromDays.value.toLongOrNull() ?: 1L
            val from = LocalDate.now().minusDays(days)
                .atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
            val res = safeCall(provider, { it.tracks(id, from, null, limit = 5000) }, serverUrl)
            res.onSuccess { _points.value = it.positions }
                .onFailure { _error.value = it.message }
            _loading.value = false
        }
    }

    suspend fun exportCsv(): ByteArray? {
        val id = _imei.value ?: return null
        if (serverUrl.isBlank()) return null
        val days = _fromDays.value.toLongOrNull() ?: 1L
        val from = LocalDate.now().minusDays(days)
            .atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        return try {
            val res = provider.apiFor(ApiProvider.normalizeServerUrl(serverUrl))
                .tracksCsv(id, from, null)
            if (res.isSuccessful) res.body()?.bytes() else null
        } catch (_: Exception) {
            null
        }
    }
}

object TracksVmFactory : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        val provider = ServiceLocator.provider ?: error("ServiceLocator not initialized")
        return TracksViewModel(provider) as T
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TracksScreen(vm: TracksViewModel = viewModel(factory = TracksVmFactory)) {
    val session = LocalSession.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val branding by session.branding.collectAsState()
    val useGoogleMap = (branding.map_provider.ifBlank { "osm" }) == "google"
    val serverUrl by session.serverUrl.collectAsState()
    val devices by vm.devices.collectAsState()
    val imei by vm.imei.collectAsState()
    val points by vm.points.collectAsState()
    val loading by vm.loading.collectAsState()
    val error by vm.error.collectAsState()
    val fromDays by vm.fromDays.collectAsState()
    val camera = rememberCameraPositionState()
    var timelineFilter by remember { mutableStateOf(0) }
    var focusTs by remember { mutableStateOf<Long?>(null) }

    LaunchedEffect(serverUrl) { vm.attach(serverUrl) }
    LaunchedEffect(points) {
        val first = points.firstOrNull()
        if (first != null) {
            runCatching {
                camera.move(CameraUpdateFactory.newLatLngZoom(LatLng(first.latitude, first.longitude), 13f))
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Trip history", fontWeight = FontWeight.Bold) },
                actions = {
                    IconButton(onClick = { vm.load() }) {
                        Icon(Icons.Filled.Refresh, contentDescription = "Reload")
                    }
                }
            )
        }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())) {
            if (error != null) {
                ErrorBar(error!!, onRetry = { vm.load() }, onDismiss = { vm.clearError() })
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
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
                        label = { Text("Device") },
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
                    label = { Text("Days") }, singleLine = true,
                    modifier = Modifier.weight(0.35f)
                )
                IconButton(onClick = {
                    scope.launch {
                        val bytes = vm.exportCsv()
                        if (bytes != null) {
                            shareCsv(context, csvFileName("trackpulse-track", imei), bytes)
                        }
                    }
                }) {
                    Icon(Icons.Filled.Share, contentDescription = "Export CSV")
                }
            }
            Card(
                modifier = Modifier.fillMaxWidth().padding(12.dp),
                elevation = CardDefaults.cardElevation(2.dp)
            ) {
                if (points.isEmpty()) {
                    if (loading) LoadingRow("Loading track…")
                    else EmptyState("No points", "Choose a wider range.")
                } else if (useGoogleMap) {
                    GoogleMap(
                        modifier = Modifier.fillMaxWidth().height(340.dp),
                        cameraPositionState = camera,
                        properties = MapProperties(),
                        // Zoom +/- bottom-right (web parity).
                        uiSettings = MapUiSettings(zoomControlsEnabled = true)
                    ) {
                        val line = points.map { LatLng(it.latitude, it.longitude) }
                        if (line.size > 1) Polyline(points = line, width = 8f)
                        points.firstOrNull()?.let {
                            Marker(
                                state = MarkerState(LatLng(it.latitude, it.longitude)),
                                title = "Start",
                                snippet = formatDateTime(it.timestamp_ms)
                            )
                        }
                        if (points.size > 1) {
                            points.last().let {
                                Marker(
                                    state = MarkerState(LatLng(it.latitude, it.longitude)),
                                    title = "End",
                                    snippet = formatDateTime(it.timestamp_ms),
                                    // 2x bigger vehicle arrow (web replay parity).
                                    icon = com.trackpulse.app.ui.navArrowIconSized(context, true, false, 96),
                                    rotation = it.angle.toFloat(),
                                    anchor = androidx.compose.ui.geometry.Offset(0.5f, 0.5f)
                                )
                            }
                        }
                    }
                } else {
                    OsmTracksMap(points = points, focusTs = focusTs)
                }
            }
            if (points.isNotEmpty()) {
                val segments = remember(points) { buildTimelineSegments(points) }
                val runCount = segments.count { it is TimelineSeg.Running }
                val idleCount = segments.count { it is TimelineSeg.Stationary && it.idle }
                val stopCount = segments.count { it is TimelineSeg.Stationary && !it.idle }
                val filtered = remember(segments, timelineFilter) {
                    when (timelineFilter) {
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
                                    1 -> runCount
                                    2 -> idleCount
                                    3 -> stopCount
                                    else -> segments.size
                                }
                                FilterChip(
                                    selected = timelineFilter == i,
                                    onClick = { timelineFilter = i },
                                    label = { Text("$label ($n)") }
                                )
                            }
                        }
                        if (filtered.isEmpty()) {
                            EmptyState("No activity", "No segments match this filter.")
                        } else {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                filtered.take(80).forEach { seg ->
                                    when (seg) {
                                        is TimelineSeg.Running -> {
                                            val secs = ((seg.endMs - seg.startMs).coerceAtLeast(0L) / 1000)
                                            ReferenceTimelineTripCard(
                                                timeRange = "${formatTime(seg.startMs)} - ${formatTime(seg.endMs)}",
                                                durationText = "%02d:%02d hrs".format(secs / 3600, (secs % 3600) / 60),
                                                startAddress = "%.5f, %.5f".format(seg.startLat, seg.startLon),
                                                endAddress = "%.5f, %.5f".format(seg.endLat, seg.endLon),
                                                avgSpeed = seg.avgKmh.toInt(),
                                                maxSpeed = seg.maxKmh,
                                                alertCount = 0,
                                                onJumpMap = { focusTs = seg.startMs }
                                            )
                                        }
                                        is TimelineSeg.Stationary -> {
                                            val secs = ((seg.endMs - seg.startMs).coerceAtLeast(0L) / 1000)
                                            ReferenceTimelineStopCard(
                                                timeRange = "${formatTime(seg.startMs)} - ${formatTime(seg.endMs)}",
                                                durationText = "%02d:%02d hrs".format(secs / 3600, (secs % 3600) / 60),
                                                address = "%.5f, %.5f".format(seg.lat, seg.lon),
                                                onJumpMap = { focusTs = seg.startMs }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            if (points.isNotEmpty()) {
                val first = points.first()
                val last = points.last()
                val canN = points.count { it.rpm != null }
                val maxRpm = points.mapNotNull { it.rpm }.maxOrNull()
                Text(
                    "${points.size} points • ${"%.2f km".format(trackDistanceKm(points))} • " +
                        "${formatDateTime(first.timestamp_ms)} → ${formatDateTime(last.timestamp_ms)}",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                )
                if (canN > 0) {
                    Text(
                        "CAN $canN/${points.size} pts • max ${maxRpm ?: "—"} rpm • ign ${last.ignition?.let { if (it == 1L) "ON" else "OFF" } ?: "–"}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp)
                    )
                }
                Button(
                    onClick = { vm.load() },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp)
                ) {
                    Text("Reload")
                }
            }
        }
    }
}

@Composable
private fun OsmTracksMap(points: List<com.trackpulse.app.data.Position>, focusTs: Long? = null) {
    val context = LocalContext.current
    val dark = com.trackpulse.app.ui.rememberAppDarkTheme()
    // Rebuild overlays when the track changes: AndroidView factories run once,
    // so without this key a track that loads after first composition would
    // never get its polyline/markers (empty blue map).
    androidx.compose.runtime.key(
        points.size,
        points.firstOrNull()?.timestamp_ms,
        points.lastOrNull()?.timestamp_ms
    ) {
        val fitted = remember { mutableStateOf(false) }
        var mapRef by remember { mutableStateOf<org.osmdroid.views.MapView?>(null) }
        LaunchedEffect(focusTs) {
            val target = points.firstOrNull { it.timestamp_ms == focusTs }
                ?: points.minByOrNull { kotlin.math.abs(it.timestamp_ms - (focusTs ?: 0L)) }
            val mv = mapRef
            if (target != null && focusTs != null && mv != null) {
                mv.controller.animateTo(org.osmdroid.util.GeoPoint(target.latitude, target.longitude))
                mv.controller.setZoom(15.0)
            }
        }
    androidx.compose.ui.viewinterop.AndroidView(
        factory = { ctx ->
            com.trackpulse.app.ui.maps.createOsmMap(ctx).also { mv ->
                com.trackpulse.app.ui.maps.setOsmDark(mv, dark)
                val line = points.map { org.osmdroid.util.GeoPoint(it.latitude, it.longitude) }
                if (line.size > 1) {
                    val poly = org.osmdroid.views.overlay.Polyline().apply {
                        setPoints(line)
                        outlinePaint.color = android.graphics.Color.rgb(0x25, 0x63, 0xEB)
                        outlinePaint.strokeWidth = 8f
                    }
                    mv.overlays.add(poly)
                    // Center now; the bounds fit runs post-layout in update{}
                    // (zoomToBoundingBox on a zero-size view spins the CPU).
                    mv.controller.setCenter(line[line.size / 2])
                    mv.controller.setZoom(13.0)
                } else if (line.size == 1) {
                    mv.controller.setCenter(line[0])
                    mv.controller.setZoom(13.0)
                }
                points.firstOrNull()?.let {
                    val m = org.osmdroid.views.overlay.Marker(mv)
                    m.position = org.osmdroid.util.GeoPoint(it.latitude, it.longitude)
                    m.title = "Start"
                    m.snippet = formatDateTime(it.timestamp_ms)
                    m.setAnchor(org.osmdroid.views.overlay.Marker.ANCHOR_CENTER, org.osmdroid.views.overlay.Marker.ANCHOR_BOTTOM)
                    mv.overlays.add(m)
                }
                if (points.size > 1) {
                    points.last().let {
                        // 2x bigger vehicle arrow (web OSM 68px parity).
                        val m = com.trackpulse.app.ui.maps.navMarker(mv, ctx, true, it.angle.toFloat(), "End", sizeDp = 68)
                        m.position = org.osmdroid.util.GeoPoint(it.latitude, it.longitude)
                        m.snippet = formatDateTime(it.timestamp_ms)
                        mv.overlays.add(m)
                    }
                }
                fitted.value = false
                mapRef = mv
                mv.invalidate()
            }
        },
        update = { mv ->
            com.trackpulse.app.ui.maps.setOsmDark(mv, dark)
            // Deferred bounds fit: once per track, after layout (guards the ANR).
            if (!fitted.value && points.size > 1 && mv.width > 0 && mv.height > 0) {
                fitted.value = true
                com.trackpulse.app.ui.maps.fitBoundsSafe(
                    mv,
                    points.map { org.osmdroid.util.GeoPoint(it.latitude, it.longitude) },
                    60
                )
            }
        },
        modifier = Modifier.fillMaxWidth().height(340.dp)
    )
    androidx.compose.runtime.DisposableEffect(Unit) {
        onDispose {
            try { mapRef?.onDetach() } catch (_: Exception) {}
            mapRef = null
        }
    }
    }
}
