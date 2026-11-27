package com.trackpulse.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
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
import com.trackpulse.app.ui.formatDateTime
import com.trackpulse.app.ui.navArrowIcon
import com.trackpulse.app.ui.trackDistanceKm
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZoneId

private val SPEEDS = listOf(0.5f, 1f, 2f, 4f, 8f, 16f, 32f, 64f)

class ReplayViewModel(val provider: ApiProvider) : ViewModel() {
    private val _devices = MutableStateFlow<List<Device>>(emptyList())
    val devices: StateFlow<List<Device>> = _devices.asStateFlow()

    private val _imei = MutableStateFlow<String?>(null)
    val imei: StateFlow<String?> = _imei.asStateFlow()

    private val _points = MutableStateFlow<List<Position>>(emptyList())
    val points: StateFlow<List<Position>> = _points.asStateFlow()

    private val _index = MutableStateFlow(0)
    val index: StateFlow<Int> = _index.asStateFlow()

    private val _playing = MutableStateFlow(false)
    val playing: StateFlow<Boolean> = _playing.asStateFlow()

    private val _speed = MutableStateFlow(8f)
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
    val camera = rememberCameraPositionState()

    LaunchedEffect(serverUrl) { vm.attach(serverUrl) }

    val trail = remember(points, index) {
        points.take((index + 1).coerceIn(0, maxOf(1, points.size))).map {
            LatLng(it.latitude, it.longitude)
        }
    }
    val current = points.getOrNull(index)

    LaunchedEffect(current?.latitude, current?.longitude, follow) {
        if (follow && current != null) {
            runCatching {
                camera.animate(CameraUpdateFactory.newLatLng(LatLng(current.latitude, current.longitude)))
            }
        }
    }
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
                title = { Text("Route replay", fontWeight = FontWeight.Bold) },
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
                    modifier = Modifier.weight(0.4f)
                )
            }
            Card(
                modifier = Modifier.fillMaxWidth().padding(12.dp),
                elevation = CardDefaults.cardElevation(2.dp)
            ) {
                if (points.isEmpty()) {
                    if (loading) LoadingRow("Loading track…")
                    else EmptyState("No track", "Pick a device and range.")
                } else if (useGoogleMap) {
                    GoogleMap(
                        modifier = Modifier.fillMaxWidth().height(320.dp),
                        cameraPositionState = camera,
                        properties = MapProperties(),
                        uiSettings = MapUiSettings(zoomControlsEnabled = true)
                    ) {
                        if (trail.size > 1) Polyline(points = trail, width = 8f)
                        current?.let {
                            Marker(
                                state = MarkerState(LatLng(it.latitude, it.longitude)),
                                title = "${it.speed} km/h",
                                snippet = formatDateTime(it.timestamp_ms),
                                icon = navArrowIcon(context, true),
                                rotation = it.angle.toFloat(),
                                anchor = androidx.compose.ui.geometry.Offset(0.5f, 0.5f)
                            )
                        }
                    }
                } else {
                    OsmReplayMap(points = points, index = index, follow = follow)
                }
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
                    FilterChip(selected = follow, onClick = { vm.toggleFollow() }, label = { Text("Follow") })
                }
                Text(
                    "${trackDistanceKm(points).let { "%.2f km".format(it) }} total • ${points.size} points",
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                )
            }
        }
    }
}

@Composable
private fun OsmReplayMap(
    points: List<com.trackpulse.app.data.Position>,
    index: Int,
    follow: Boolean
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val dark = com.trackpulse.app.ui.rememberAppDarkTheme()
    val holders = remember { mutableMapOf<String, Any>() }
    androidx.compose.ui.viewinterop.AndroidView(
        factory = { ctx ->
            com.trackpulse.app.ui.maps.createOsmMap(ctx).also { mv ->
                com.trackpulse.app.ui.maps.setOsmDark(mv, dark)
                val full = org.osmdroid.views.overlay.Polyline().apply {
                    outlinePaint.color = android.graphics.Color.rgb(0x93, 0xC5, 0xFD)
                    outlinePaint.strokeWidth = 8f
                }
                val traveled = org.osmdroid.views.overlay.Polyline().apply {
                    outlinePaint.color = android.graphics.Color.rgb(0x25, 0x63, 0xEB)
                    outlinePaint.strokeWidth = 8f
                }
                val car = com.trackpulse.app.ui.maps.navMarker(mv, ctx, true, 0f, "Vehicle")
                mv.overlays.add(full)
                mv.overlays.add(traveled)
                mv.overlays.add(car)
                holders["full"] = full
                holders["traveled"] = traveled
                holders["car"] = car
                holders["map"] = mv
                val line = points.map { org.osmdroid.util.GeoPoint(it.latitude, it.longitude) }
                if (line.size > 1) {
                    full.setPoints(line)
                    var n = 90.0; var s = -90.0; var e = -180.0; var w = 180.0
                    for (p in line) {
                        if (p.latitude > s) s = p.latitude
                        if (p.latitude < n) n = p.latitude
                        if (p.longitude > e) e = p.longitude
                        if (p.longitude < w) w = p.longitude
                    }
                    mv.zoomToBoundingBox(org.osmdroid.util.BoundingBox(n, e, s, w), false, 90)
                } else if (line.size == 1) {
                    mv.controller.setCenter(line[0])
                    mv.controller.setZoom(15.0)
                }
            }
        },
        update = { mv ->
            com.trackpulse.app.ui.maps.setOsmDark(mv, dark)
            @Suppress("UNCHECKED_CAST")
            val full = holders["full"] as? org.osmdroid.views.overlay.Polyline ?: return@AndroidView
            @Suppress("UNCHECKED_CAST")
            val traveled = holders["traveled"] as? org.osmdroid.views.overlay.Polyline ?: return@AndroidView
            @Suppress("UNCHECKED_CAST")
            val car = holders["car"] as? org.osmdroid.views.overlay.Marker ?: return@AndroidView
            val cur = points.getOrNull(index) ?: return@AndroidView
            val upto = points.take((index + 1).coerceIn(0, maxOf(1, points.size)))
                .map { org.osmdroid.util.GeoPoint(it.latitude, it.longitude) }
            traveled.setPoints(upto)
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
}
