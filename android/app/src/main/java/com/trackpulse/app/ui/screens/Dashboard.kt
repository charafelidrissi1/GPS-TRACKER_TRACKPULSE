package com.trackpulse.app.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import com.google.android.gms.location.LocationServices
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.model.BitmapDescriptorFactory
import com.google.android.gms.maps.model.LatLng
import com.google.maps.android.compose.CameraPositionState
import com.google.maps.android.compose.Circle
import com.google.maps.android.compose.GoogleMap
import com.google.maps.android.compose.MapProperties
import com.google.maps.android.compose.MapUiSettings
import com.google.maps.android.compose.Marker
import com.google.maps.android.compose.MarkerState
import com.google.maps.android.compose.Polyline
import com.google.maps.android.compose.rememberCameraPositionState
import com.trackpulse.app.LocalSession
import com.trackpulse.app.data.Device
import com.trackpulse.app.data.Event
import com.trackpulse.app.data.HeatCell
import com.trackpulse.app.data.LiveMessage
import com.trackpulse.app.ui.EmptyState
import com.trackpulse.app.ui.ErrorBar
import com.trackpulse.app.ui.LoadingRow
import com.trackpulse.app.ui.StatChip
import com.trackpulse.app.ui.formatDateTime
import com.trackpulse.app.ui.formatKm
import com.trackpulse.app.ui.trackDistanceKm
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DashboardScreen(vm: DashboardViewModel = viewModel(factory = DashboardVmFactory)) {
    val session = LocalSession.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val branding by session.branding.collectAsState()
    val stats by session.stats.collectAsState()
    val serverUrl by session.serverUrl.collectAsState()
    val user by session.user.collectAsState()

    val devices by vm.devices.collectAsState()
    val loading by vm.loading.collectAsState()
    val error by vm.error.collectAsState()
    val selected by vm.selected.collectAsState()
    val feed by vm.feed.collectAsState()
    val heat by vm.heat.collectAsState()
    val showHeat by vm.showHeat.collectAsState()
    val follow by vm.follow.collectAsState()
    val onlineOnly by vm.onlineOnly.collectAsState()
    val query by vm.query.collectAsState()
    val wsConnected by session.ws.connected.collectAsState()
    val wsMessage by session.ws.messages.collectAsState()

    val snackbar = remember { SnackbarHostState() }
    var lastToast by remember { mutableStateOf<String?>(null) }

    val camera: CameraPositionState = rememberCameraPositionState()
    var mapReady by remember { mutableStateOf(false) }

    // Location permission for the My-Location layer.
    var locationGranted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        locationGranted = grants[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            grants[Manifest.permission.ACCESS_COARSE_LOCATION] == true
    }
    LaunchedEffect(Unit) {
        if (!locationGranted) {
            permLauncher.launch(
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION
                )
            )
        }
    }

    LaunchedEffect(serverUrl) { vm.attach(serverUrl) }

    // Live WebSocket updates: patch markers, prepend events, toast alerts.
    LaunchedEffect(wsMessage) {
        when (val m = wsMessage) {
            is LiveMessage.PositionUpdate -> vm.applyLivePosition(m.position)
            is LiveMessage.EventUpdate -> {
                vm.prependEvent(m.event)
                if (m.event.imei == selected?.imei || selected == null) {
                    lastToast = m.event.message
                    snackbar.showSnackbar(m.event.message)
                }
            }
            else -> Unit
        }
    }

    // Follow mode: keep the camera on the selected device.
    LaunchedEffect(selected?.latest?.latitude, selected?.latest?.longitude, follow) {
        val pos = selected?.latest
        if (follow && pos != null && mapReady) {
            camera.animate(CameraUpdateFactory.newLatLngZoom(LatLng(pos.latitude, pos.longitude), 15f))
        }
    }

    // Initial camera: fit first online device, else Berlin fallback.
    LaunchedEffect(devices, mapReady) {
        if (!mapReady || devices.isEmpty()) return@LaunchedEffect
        val anchor = devices.firstOrNull { it.online }?.latest
            ?: devices.firstNotNullOfOrNull { it.latest }
        if (anchor != null && camera.position.target.latitude == 0.0) {
            camera.move(CameraUpdateFactory.newLatLngZoom(LatLng(anchor.latitude, anchor.longitude), 12f))
        }
    }

    DisposableEffect(Unit) {
        onDispose { vm.detach() }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(branding.platform_name, fontWeight = FontWeight.Bold)
                        Text(
                            "${stats.devices_online}/${stats.devices_total} online" +
                                (if (wsConnected) " • live" else " • reconnecting…"),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                actions = {
                    IconButton(onClick = { vm.refresh() }) {
                        Icon(Icons.Filled.Refresh, contentDescription = "Refresh")
                    }
                }
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = {
                // Center on selected/first-online device, or device location.
                val pos = selected?.latest
                    ?: devices.firstOrNull { it.online }?.latest
                    ?: devices.firstNotNullOfOrNull { it.latest }
                if (pos != null) {
                    scope.launch {
                        camera.animate(
                            CameraUpdateFactory.newLatLngZoom(
                                LatLng(pos.latitude, pos.longitude), 15f
                            )
                        )
                    }
                } else {
                    // No positions yet: jump to device location if permitted.
                    if (locationGranted) {
                        runCatching {
                            LocationServices.getFusedLocationProviderClient(context)
                                .lastLocation.addOnSuccessListener { loc ->
                                    if (loc != null) {
                                        scope.launch {
                                            camera.animate(
                                                CameraUpdateFactory.newLatLngZoom(
                                                    LatLng(loc.latitude, loc.longitude), 13f
                                                )
                                            )
                                        }
                                    }
                                }
                        }
                    }
                }
            }) {
                Icon(Icons.Filled.MyLocation, contentDescription = "Center map")
            }
        }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (!session.mapsKeyConfigured()) {
                ErrorBar(
                    "No Google Maps API key: paste one in Settings → Maps (server) or rebuild with -PMAPS_API_KEY=…. " +
                        "The list below still updates live."
                )
            }
            if (error != null) {
                ErrorBar(error!!, onRetry = { vm.refresh() }, onDismiss = { vm.clearError() })
            }

            // Filters
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { vm.setQuery(it) },
                    label = { Text("Search") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                FilterChip(
                    selected = onlineOnly,
                    onClick = { vm.toggleOnlineOnly() },
                    label = { Text("Online") }
                )
            }
            LazyRow(
                modifier = Modifier.padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                item {
                    FilterChip(
                        selected = follow,
                        onClick = { vm.toggleFollow() },
                        label = { Text("Follow") }
                    )
                }
                item {
                    FilterChip(
                        selected = showHeat,
                        onClick = { vm.toggleHeat() },
                        label = { Text("Speed heatmap") }
                    )
                }
                item {
                    AssistChip(
                        onClick = { vm.refresh() },
                        label = { Text(if (loading) "Updating…" else "${devices.size} devices") }
                    )
                }
            }

            // Map
            Card(
                modifier = Modifier.fillMaxWidth().padding(12.dp),
                elevation = CardDefaults.cardElevation(2.dp)
            ) {
                GoogleMap(
                    modifier = Modifier.fillMaxWidth().height(300.dp),
                    cameraPositionState = camera,
                    properties = MapProperties(isMyLocationEnabled = locationGranted),
                    uiSettings = MapUiSettings(
                        zoomControlsEnabled = true,
                        myLocationButtonEnabled = false
                    ),
                    onMapLoaded = { mapReady = true }
                ) {
                    val visible = devices.filter {
                        (!onlineOnly || it.online) &&
                            (query.isBlank() ||
                                it.imei.contains(query, true) ||
                                (it.name ?: "").contains(query, true))
                    }
                    visible.forEach { d ->
                        val pos = d.latest ?: return@forEach
                        Marker(
                            state = MarkerState(LatLng(pos.latitude, pos.longitude)),
                            title = d.displayName,
                            snippet = "${pos.speed} km/h • ${if (d.online) "online" else "offline"}",
                            icon = if (d.online) {
                                BitmapDescriptorFactory.defaultMarker(BitmapDescriptorFactory.HUE_GREEN)
                            } else {
                                BitmapDescriptorFactory.defaultMarker(BitmapDescriptorFactory.HUE_ROSE)
                            },
                            onClick = { vm.select(d); false }
                        )
                    }
                    selected?.latest?.let { pos ->
                        Polyline(
                            points = listOf(LatLng(pos.latitude, pos.longitude)),
                            width = 6f
                        )
                    }
                    if (showHeat) {
                        heat.forEach { cell ->
                            Circle(
                                center = LatLng(cell.lat, cell.lon),
                                radius = 600.0,
                                fillColor = Color(0x55FF3B30),
                                strokeColor = Color(0xFFFF3B30),
                                strokeWidth = 1f
                            )
                        }
                    }
                }
            }

            if (loading && devices.isEmpty()) {
                LoadingRow("Loading devices…")
            }

            LazyColumn(modifier = Modifier.fillMaxSize()) {
                selected?.let { d ->
                    item(key = "detail-${d.imei}") {
                        DeviceDetailCard(
                            device = d,
                            feed = feed.filter { it.imei == d.imei }.take(3),
                            onClose = { vm.select(null) }
                        )
                    }
                }
                items(devices, key = { it.imei }) { d ->
                    if ((!onlineOnly || d.online) &&
                        (query.isBlank() || d.imei.contains(query, true) ||
                            (d.name ?: "").contains(query, true))
                    ) {
                        DeviceRow(
                            device = d,
                            isSelected = selected?.imei == d.imei,
                            onClick = {
                                vm.select(d)
                                val pos = d.latest
                                if (pos != null) {
                                    scope.launch {
                                        camera.animate(
                                            CameraUpdateFactory.newLatLngZoom(
                                                LatLng(pos.latitude, pos.longitude), 14f
                                            )
                                        )
                                    }
                                }
                            }
                        )
                    }
                }
                if (devices.isEmpty() && !loading) {
                    item {
                        EmptyState(
                            "No devices yet",
                            "Point a Teltonika tracker at TCP port 8082, or pre-register one in Devices."
                        )
                    }
                }
                if (feed.isNotEmpty()) {
                    item(key = "feed-header") {
                        androidx.compose.material3.Text(
                            "Activity",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                        )
                    }
                    items(feed.take(20), key = { (it.id ?: 0L).toString() + it.timestamp_ms }) { e ->
                        EventRow(event = e)
                    }
                }
            }
        }
    }
}

@Composable
private fun DeviceRow(device: Device, isSelected: Boolean, onClick: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)
            .clickable(onClick = onClick),
        colors = if (isSelected) {
            CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
        } else {
            CardDefaults.cardColors()
        }
    ) {
        Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            AssistChip(
                onClick = {},
                label = { Text(if (device.online) "●" else "○") },
                colors = AssistChipDefaults.assistChipColors(
                    labelColor = if (device.online) Color(0xFF0E9F6E) else Color.Gray
                )
            )
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(device.displayName, fontWeight = FontWeight.SemiBold)
                Text(
                    device.imei,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                val pos = device.latest
                if (pos != null) {
                    Text(
                        "${pos.speed} km/h • ${formatDateTime(pos.timestamp_ms)}",
                        style = MaterialTheme.typography.bodySmall
                    )
                } else {
                    Text("No positions yet", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

@Composable
private fun DeviceDetailCard(device: Device, feed: List<Event>, onClose: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    device.displayName,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                androidx.compose.material3.TextButton(onClick = onClose) { Text("Close") }
            }
            val pos = device.latest
            if (pos != null) {
                Text("%.6f, %.6f • alt %dm • %d sats".format(pos.latitude, pos.longitude, pos.altitude, pos.satellites))
                Spacer(Modifier.height(4.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    item { StatChip("Speed", "${pos.speed} km/h") }
                    item { StatChip("Heading", "${pos.angle}°") }
                    pos.odometer_m?.let { item { StatChip("Odo", formatKm(it / 1000.0)) } }
                    pos.fuel_level?.let { item { StatChip("Fuel", "$it") } }
                    pos.vehicle_battery_mv?.let {
                        item { StatChip("Vehicle", "%.2f V".format(it / 1000.0)) }
                    }
                    pos.device_battery_mv?.let {
                        item { StatChip("Battery", "%.2f V".format(it / 1000.0)) }
                    }
                    pos.gsm_signal?.let { item { StatChip("GSM", "$it/5") } }
                }
            }
            if (feed.isNotEmpty()) {
                Spacer(Modifier.height(4.dp))
                feed.forEach { e -> EventRow(event = e) }
            }
        }
    }
}

@Composable
fun EventRow(event: Event) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        val dot = when {
            event.eventType.contains("overspeed", true) -> Color(0xFFFF3B30)
            event.eventType.contains("idle", true) -> Color(0xFFFF9500)
            event.eventType.contains("geofence", true) -> Color(0xFFAF52DE)
            event.eventType.contains("online", true) -> Color(0xFF0E9F6E)
            event.eventType.contains("offline", true) -> Color.Gray
            else -> MaterialTheme.colorScheme.primary
        }
        AssistChip(onClick = {}, label = { Text("●") },
            colors = AssistChipDefaults.assistChipColors(labelColor = dot))
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Text(
                event.message.ifBlank { event.eventType },
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium
            )
            Text(
                "${event.imei} • ${formatDateTime(event.timestamp_ms)}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

// Re-export helper so previews stay small.
@Suppress("unused")
private fun distanceFor(points: List<com.trackpulse.app.data.Position>): Double =
    trackDistanceKm(points)

@Suppress("unused")
private fun heatFor(cells: List<HeatCell>): Int = cells.size
