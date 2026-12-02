package com.trackpulse.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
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
import com.google.gson.JsonParser
import com.google.maps.android.compose.GoogleMap
import com.google.maps.android.compose.MapProperties
import com.google.maps.android.compose.MapUiSettings
import com.google.maps.android.compose.Marker
import com.google.maps.android.compose.MarkerState
import com.google.maps.android.compose.Polygon
import com.google.maps.android.compose.rememberCameraPositionState
import com.trackpulse.app.LocalSession
import com.trackpulse.app.data.ApiProvider
import com.trackpulse.app.data.Geofence
import com.trackpulse.app.data.ServiceLocator
import com.trackpulse.app.data.safeCall
import com.trackpulse.app.ui.ConfirmDialog
import com.trackpulse.app.ui.EmptyState
import com.trackpulse.app.ui.ErrorBar
import com.trackpulse.app.ui.LoadingRow
import com.trackpulse.app.ui.OkBanner
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class GeofencesViewModel(val provider: ApiProvider) : ViewModel() {
    private val _zones = MutableStateFlow<List<Geofence>>(emptyList())
    val zones: StateFlow<List<Geofence>> = _zones.asStateFlow()

    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    private val _notice = MutableStateFlow<String?>(null)
    val notice: StateFlow<String?> = _notice.asStateFlow()

    var serverUrl = ""

    fun attach(url: String) {
        serverUrl = url
        if (_zones.value.isEmpty() && url.isNotBlank()) refresh()
    }

    fun refresh() {
        if (serverUrl.isBlank()) return
        viewModelScope.launch {
            _loading.value = true
            _error.value = null
            safeCall(provider, { it.geofences() }, serverUrl)
                .onSuccess { _zones.value = it.geofences }
                .onFailure { _error.value = it.message }
            _loading.value = false
        }
    }

    fun create(name: String, ring: List<LatLng>, done: () -> Unit) {
        if (serverUrl.isBlank()) return
        viewModelScope.launch {
            _error.value = null
            val closed = if (ring.firstOrNull() == ring.lastOrNull()) ring else ring + ring.first()
            val coords = closed.map { listOf(it.longitude, it.latitude) }
            val geojson = mapOf<String, Any>(
                "type" to "Feature",
                "geometry" to mapOf(
                    "type" to "Polygon",
                    "coordinates" to listOf(coords)
                ),
                "properties" to mapOf("name" to name)
            )
            val body = mapOf<String, Any>("name" to name, "geojson" to geojson)
            val res = runCatching {
                provider.apiFor(ApiProvider.normalizeServerUrl(serverUrl))
                    .createGeofence(body)
            }.getOrNull()
            if (res?.isSuccessful == true) {
                _notice.value = "Geofence “$name” created"
                refresh()
                done()
            } else {
                _error.value = "Could not create geofence"
            }
        }
    }

    /** Circle geofence: builds a 64-gon Polygon around center+radius and POSTs it. */
    fun createCircle(name: String, center: LatLng, radiusM: Double, done: () -> Unit) {
        val ring = (0..64).map { i ->
            val a = 2.0 * Math.PI * i / 64
            val dLat = radiusM / 111320.0
            val dLon = radiusM / (111320.0 * Math.cos(Math.toRadians(center.latitude)))
            LatLng(center.latitude + dLat * Math.sin(a), center.longitude + dLon * Math.cos(a))
        }
        create(name, ring, done)
    }

    fun delete(id: Long) {
        if (serverUrl.isBlank()) return
        viewModelScope.launch {
            runCatching {
                provider.apiFor(ApiProvider.normalizeServerUrl(serverUrl)).deleteGeofence(id)
            }
            refresh()
        }
    }

    fun clearError() {
        _error.value = null
    }

    fun clearNotice() {
        _notice.value = null
    }
}

object GeofencesVmFactory : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        val provider = ServiceLocator.provider ?: error("ServiceLocator not initialized")
        return GeofencesViewModel(provider) as T
    }
}

/** Extract outer polygon ring (lon/lat pairs) from a GeoJSON Polygon. */
fun geofenceRing(g: Geofence): List<LatLng> {
    return try {
        val el = g.geojson ?: return emptyList()
        val obj = if (el.isJsonObject) el.asJsonObject else JsonParser.parseString(el.toString()).asJsonObject
        val geom = obj.getAsJsonObject("geometry") ?: obj
        val coords = geom.getAsJsonArray("coordinates")?.get(0)?.asJsonArray ?: return emptyList()
        coords.mapNotNull { pt ->
            val arr = pt.asJsonArray
            if (arr.size() >= 2) LatLng(arr[1].asDouble, arr[0].asDouble) else null
        }
    } catch (_: Exception) {
        emptyList()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GeofencesScreen(vm: GeofencesViewModel = viewModel(factory = GeofencesVmFactory)) {
    val session = LocalSession.current
    val branding by session.branding.collectAsState()
    val useGoogleMap = (branding.map_provider.ifBlank { "osm" }) == "google"
    val serverUrl by session.serverUrl.collectAsState()
    val zones by vm.zones.collectAsState()
    val loading by vm.loading.collectAsState()
    val error by vm.error.collectAsState()
    val notice by vm.notice.collectAsState()
    val camera = rememberCameraPositionState()

    var name by remember { mutableStateOf("") }
    var creating by remember { mutableStateOf(false) }
    var shapeMode by remember { mutableStateOf("Circle") }
    var circleCenter by remember { mutableStateOf<LatLng?>(null) }
    var circleRadius by remember { mutableStateOf(300f) }
    val draft = remember { mutableStateListOf<LatLng>() }
    var pendingDelete by remember { mutableStateOf<Geofence?>(null) }

    LaunchedEffect(serverUrl) { vm.attach(serverUrl) }
    var osmGfMap by remember { mutableStateOf<org.osmdroid.views.MapView?>(null) }
    LaunchedEffect(zones) {
        val ring = zones.firstOrNull()?.let { geofenceRing(it) }
        val first = ring?.firstOrNull()
        if (first != null) {
            if (useGoogleMap) {
                runCatching {
                    camera.move(CameraUpdateFactory.newLatLngZoom(first, 13f))
                }
            } else {
                osmGfMap?.controller?.setCenter(org.osmdroid.util.GeoPoint(first.latitude, first.longitude))
                osmGfMap?.controller?.setZoom(13.0)
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Geofences", fontWeight = FontWeight.Bold) },
                actions = {
                    IconButton(onClick = { vm.refresh() }) {
                        Icon(Icons.Filled.Refresh, contentDescription = "Reload")
                    }
                }
            )
        }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (error != null) {
                ErrorBar(error!!, onRetry = { vm.refresh() }, onDismiss = { vm.clearError() })
            }
            if (notice != null) {
                OkBanner(notice!!)
                LaunchedEffect(notice) {
                    kotlinx.coroutines.delay(2500)
                    vm.clearNotice()
                }
            }
            Card(
                modifier = Modifier.fillMaxWidth().padding(12.dp),
                elevation = CardDefaults.cardElevation(2.dp)
            ) {
                Column {
                    if (useGoogleMap) {
                    GoogleMap(
                        modifier = Modifier.fillMaxWidth().height(300.dp),
                        cameraPositionState = camera,
                        properties = MapProperties(),
                        uiSettings = MapUiSettings(zoomControlsEnabled = true),
                        onMapClick = { latLng ->
                            if (creating) {
                                if (shapeMode == "Circle") {
                                    circleCenter = latLng
                                    runCatching {
                                        camera.move(CameraUpdateFactory.newLatLng(latLng))
                                    }
                                } else {
                                    draft.add(latLng)
                                    runCatching {
                                        camera.move(CameraUpdateFactory.newLatLng(latLng))
                                    }
                                }
                            }
                        }
                    ) {
                        zones.forEach { z ->
                            val ring = geofenceRing(z)
                            if (ring.size >= 3) {
                                Polygon(points = ring, fillColor = androidx.compose.ui.graphics.Color(0x3322AA55))
                            }
                            ring.firstOrNull()?.let {
                                Marker(
                                    state = MarkerState(it),
                                    title = z.name
                                )
                            }
                        }
                        if (shapeMode == "Circle") {
                            circleCenter?.let { c ->
                                com.google.maps.android.compose.Circle(
                                    center = c,
                                    radius = circleRadius.toDouble(),
                                    fillColor = androidx.compose.ui.graphics.Color(0x441A73E8),
                                    strokeColor = androidx.compose.ui.graphics.Color(0xFF1A73E8),
                                    strokeWidth = 2f
                                )
                                Marker(state = MarkerState(c), title = "Center")
                            }
                        } else {
                            if (draft.size >= 3) {
                                Polygon(points = draft.toList(), fillColor = androidx.compose.ui.graphics.Color(0x441A73E8))
                            }
                            draft.forEachIndexed { i, pt ->
                                Marker(state = MarkerState(pt), title = "P${i + 1}")
                            }
                        }
                    }
                    } else {
                        OsmGeofencesMap(
                            zones = zones,
                            draft = if (shapeMode == "Circle") emptyList() else draft.toList(),
                            circleCenter = if (shapeMode == "Circle") circleCenter else null,
                            circleRadiusM = circleRadius.toDouble(),
                            creating = creating,
                            onMapTap = { latLng ->
                                if (creating) {
                                    if (shapeMode == "Circle") circleCenter = latLng
                                    else draft.add(latLng)
                                }
                            },
                            onMapReady = { osmGfMap = it }
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (!creating) {
                            Button(onClick = { creating = true; draft.clear(); circleCenter = null }) {
                                Icon(Icons.Filled.Add, contentDescription = null)
                                Text("  Create geofence")
                            }
                            Text(
                                "Circles + polygons; enter/exit events land in Events.",
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.weight(1f)
                            )
                        } else {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    androidx.compose.material3.FilterChip(
                                        selected = shapeMode == "Circle",
                                        onClick = { shapeMode = "Circle" },
                                        label = { Text("Circle") }
                                    )
                                    androidx.compose.material3.FilterChip(
                                        selected = shapeMode == "Polygon",
                                        onClick = { shapeMode = "Polygon" },
                                        label = { Text("Polygon") }
                                    )
                                }
                                OutlinedTextField(
                                    value = name, onValueChange = { name = it },
                                    label = { Text("Zone name") }, singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                if (shapeMode == "Circle") {
                                    Text(
                                        "Radius: ${circleRadius.toInt()} m (50–5000). Tap map to set center.",
                                        style = MaterialTheme.typography.labelMedium
                                    )
                                    androidx.compose.material3.Slider(
                                        value = circleRadius,
                                        onValueChange = { circleRadius = it },
                                        valueRange = 50f..5000f,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                            }
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Button(
                                    onClick = {
                                        if (shapeMode == "Circle") {
                                            val c = circleCenter ?: return@Button
                                            vm.createCircle(name.trim(), c, circleRadius.toDouble()) {
                                                creating = false
                                                name = ""
                                                circleCenter = null
                                            }
                                        } else {
                                            vm.create(name.trim(), draft.toList()) {
                                                creating = false
                                                name = ""
                                                draft.clear()
                                            }
                                        }
                                    },
                                    enabled = name.trim().isNotEmpty() && (
                                        (shapeMode == "Circle" && circleCenter != null) ||
                                            (shapeMode == "Polygon" && draft.size >= 3)
                                        )
                                ) {
                                    Text(if (shapeMode == "Circle") "Save circle" else "Save (${draft.size})")
                                }
                                Button(onClick = { creating = false; draft.clear(); circleCenter = null }) {
                                    Text("Cancel")
                                }
                            }
                        }
                    }
                    if (creating && shapeMode == "Polygon" && draft.isNotEmpty()) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(onClick = { if (draft.isNotEmpty()) draft.removeAt(draft.lastIndex) }) {
                                Text("Undo point")
                            }
                            Text(
                                "Need ≥3 points; polygon auto-closes.",
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                    }
                }
            }
            if (loading && zones.isEmpty()) {
                LoadingRow("Loading geofences…")
            }
            LazyColumn(modifier = Modifier.fillMaxSize()) {
                items(zones, key = { it.id ?: it.name }) { z ->
                    Card(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(z.name, fontWeight = FontWeight.SemiBold)
                                Text(
                                    buildString {
                                        append("${geofenceRing(z).size} points • ${z.created_at}")
                                        z.username?.takeIf { it.isNotBlank() }?.let { append(" • $it") }
                                    },
                                    style = MaterialTheme.typography.labelSmall
                                )
                            }
                            IconButton(onClick = { pendingDelete = z }) {
                                Icon(Icons.Filled.Delete, contentDescription = "Delete")
                            }
                        }
                    }
                }
                if (zones.isEmpty() && !loading) {
                    item {
                        EmptyState("No geofences", "Draw a polygon above to create one.")
                    }
                }
            }
        }
    }

    pendingDelete?.let { z ->
        ConfirmDialog(
            title = "Delete geofence?",
            message = "“${z.name}” will be removed.",
            onConfirm = {
                z.id?.let { vm.delete(it) }
                pendingDelete = null
            },
            onDismiss = { pendingDelete = null }
        )
    }
}

@Composable
private fun OsmGeofencesMap(
    zones: List<com.trackpulse.app.data.Geofence>,
    draft: List<com.google.android.gms.maps.model.LatLng>,
    circleCenter: com.google.android.gms.maps.model.LatLng? = null,
    circleRadiusM: Double = 300.0,
    creating: Boolean,
    onMapTap: (com.google.android.gms.maps.model.LatLng) -> Unit,
    onMapReady: (org.osmdroid.views.MapView) -> Unit
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val dark = com.trackpulse.app.ui.rememberAppDarkTheme()
    val tapRef = remember { mutableListOf<(com.google.android.gms.maps.model.LatLng) -> Unit>() }
    tapRef.clear()
    tapRef.add(onMapTap)
    val holders = remember { mutableMapOf<String, Any>() }
    androidx.compose.ui.viewinterop.AndroidView(
        factory = { ctx ->
            com.trackpulse.app.ui.maps.createOsmMap(ctx).also { mv ->
                com.trackpulse.app.ui.maps.setOsmDark(mv, dark)
                mv.overlays.add(object : org.osmdroid.views.overlay.MapEventsOverlay(
                    object : org.osmdroid.events.MapEventsReceiver {
                        override fun singleTapConfirmedHelper(p: org.osmdroid.util.GeoPoint): Boolean {
                            val cb = tapRef.firstOrNull() ?: return false
                            cb(com.google.android.gms.maps.model.LatLng(p.latitude, p.longitude))
                            return true
                        }
                        override fun longPressHelper(p: org.osmdroid.util.GeoPoint): Boolean = false
                    }
                ) {})
                holders["map"] = mv
                holders["dyn"] = mutableListOf<org.osmdroid.views.overlay.Overlay>()
                onMapReady(mv)
            }
        },
        update = { mv ->
            com.trackpulse.app.ui.maps.setOsmDark(mv, dark)
            @Suppress("UNCHECKED_CAST")            val dyn = holders["dyn"] as? MutableList<org.osmdroid.views.overlay.Overlay> ?: return@AndroidView
            for (o in dyn) mv.overlays.remove(o)
            dyn.clear()
            for (z in zones) {
                val ring = geofenceRing(z)
                if (ring.size < 3) continue
                val poly = org.osmdroid.views.overlay.Polygon().apply {
                    points = ring.map { org.osmdroid.util.GeoPoint(it.latitude, it.longitude) }
                    fillPaint.color = android.graphics.Color.argb(38, 0xDC, 0x26, 0x2C)
                    outlinePaint.color = android.graphics.Color.rgb(0xDC, 0x26, 0x2C)
                    outlinePaint.strokeWidth = 3f
                    title = z.name
                }
                mv.overlays.add(poly)
                dyn.add(poly)
            }
            if (draft.size >= 1) {
                val pts = draft.map { org.osmdroid.util.GeoPoint(it.latitude, it.longitude) }
                val line = org.osmdroid.views.overlay.Polyline().apply {
                    setPoints(pts)
                    outlinePaint.color = android.graphics.Color.rgb(0x25, 0x63, 0xEB)
                    outlinePaint.strokeWidth = 5f
                }
                mv.overlays.add(line)
                dyn.add(line)
                if (draft.size >= 3) {
                    val closed = pts + pts.first()
                    val poly = org.osmdroid.views.overlay.Polygon().apply {
                        points = closed
                        fillPaint.color = android.graphics.Color.argb(65, 0x1A, 0x73, 0xE8)
                        outlinePaint.color = android.graphics.Color.rgb(0x25, 0x63, 0xEB)
                        outlinePaint.strokeWidth = 3f
                    }
                    mv.overlays.add(poly)
                    dyn.add(poly)
                }
                for ((i, p) in pts.withIndex()) {
                    val dot = org.osmdroid.views.overlay.Marker(mv).apply {
                        position = p
                        title = "P${i + 1}"
                        setAnchor(org.osmdroid.views.overlay.Marker.ANCHOR_CENTER, org.osmdroid.views.overlay.Marker.ANCHOR_CENTER)
                    }
                    mv.overlays.add(dot)
                    dyn.add(dot)
                }
            }
            circleCenter?.let { c ->
                val gp = org.osmdroid.util.GeoPoint(c.latitude, c.longitude)
                val poly = org.osmdroid.views.overlay.Polygon().apply {
                    points = com.trackpulse.app.ui.maps.circlePoints(gp, circleRadiusM)
                    fillPaint.color = android.graphics.Color.argb(65, 0x1A, 0x73, 0xE8)
                    outlinePaint.color = android.graphics.Color.rgb(0x1A, 0x73, 0xE8)
                    outlinePaint.strokeWidth = 3f
                    title = "Radius ${circleRadiusM.toInt()} m"
                }
                mv.overlays.add(poly)
                dyn.add(poly)
                val dot = org.osmdroid.views.overlay.Marker(mv).apply {
                    position = gp
                    title = "Center"
                    setAnchor(org.osmdroid.views.overlay.Marker.ANCHOR_CENTER, org.osmdroid.views.overlay.Marker.ANCHOR_CENTER)
                }
                mv.overlays.add(dot)
                dyn.add(dot)
            }
            mv.invalidate()
        },
        modifier = Modifier.fillMaxWidth().height(300.dp)
    )
    androidx.compose.runtime.DisposableEffect(Unit) {
        onDispose {
            try { (holders["map"] as? org.osmdroid.views.MapView)?.onDetach() } catch (_: Exception) {}
            holders.clear()
        }
    }
}
