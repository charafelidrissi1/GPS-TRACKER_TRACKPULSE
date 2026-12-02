package com.trackpulse.app.ui.screens

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddLocation
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.BatteryFull
import androidx.compose.material.icons.filled.GpsFixed
import androidx.compose.material.icons.filled.Route
import androidx.compose.material.icons.filled.LocalGasStation
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Thermostat
import androidx.compose.material.icons.filled.TrendingUp
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MeetingRoom
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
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
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.viewmodel.compose.viewModel
import com.google.android.gms.location.LocationServices
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.model.LatLng
import com.google.maps.android.compose.CameraPositionState
import com.google.maps.android.compose.Circle
import com.google.maps.android.compose.GoogleMap
import com.google.maps.android.compose.MapProperties
import com.google.maps.android.compose.MapUiSettings
import com.google.maps.android.compose.Polyline
import com.google.maps.android.compose.rememberCameraPositionState
import com.trackpulse.app.LocalSession
import com.trackpulse.app.data.Device
import com.trackpulse.app.data.Event
import com.trackpulse.app.data.FleetSummary
import com.trackpulse.app.data.HeatCell
import com.trackpulse.app.data.LiveMessage
import com.trackpulse.app.data.Position
import com.trackpulse.app.ui.EmptyState
import com.trackpulse.app.ui.ErrorBar
import com.trackpulse.app.ui.LoadingRow
import com.trackpulse.app.ui.briefAddr
import com.trackpulse.app.ui.fmtDoorsPos
import com.trackpulse.app.ui.fmtFuelPos
import com.trackpulse.app.ui.fmtIgn
import com.trackpulse.app.ui.fmtLightsPos
import com.trackpulse.app.ui.fmtOdoPos
import com.trackpulse.app.ui.fmtOnOff
import com.trackpulse.app.ui.fmtVoltMv
import com.trackpulse.app.ui.fmtVoltPos
import com.trackpulse.app.ui.formatDateTime
import com.trackpulse.app.ui.formatTime
import com.trackpulse.app.ui.rememberAppDarkTheme
import com.trackpulse.app.ui.trackDistanceKm
import com.trackpulse.app.ui.tr
import kotlinx.coroutines.launch
import java.time.Instant

private fun timeAgo(ms: Long): String {
    val s = maxOf(0L, (System.currentTimeMillis() - ms) / 1000)
    if (s < 5) return "just now"
    if (s < 60) return "${s}s ago"
    val m = s / 60
    if (m < 60) return "${m}m ago"
    val h = m / 60
    if (h < 24) return "${h}h ago"
    return "${h / 24}d ago"
}

private fun fixClock(ms: Long): String = try {
    formatTime(ms)
} catch (_: Exception) { "–" }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DashboardScreen(vm: DashboardViewModel = viewModel(factory = DashboardVmFactory)) {
    val session = LocalSession.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val branding by session.branding.collectAsState()
    val useGoogleMap = (branding.map_provider.ifBlank { "osm" }) == "google"
    val stats by session.stats.collectAsState()
    val serverUrl by session.serverUrl.collectAsState()

    val devices by vm.devices.collectAsState()
    val loading by vm.loading.collectAsState()
    val error by vm.error.collectAsState()
    val selected by vm.selected.collectAsState()
    val feed by vm.feed.collectAsState()
    val heat by vm.heat.collectAsState()
    val showHeat by vm.showHeat.collectAsState()
    val showGeofences by vm.showGeofences.collectAsState()
    val geofences by vm.geofences.collectAsState()
    val follow by vm.follow.collectAsState()
    val statusFilter by vm.statusFilter.collectAsState()
    val onlineOnly by vm.onlineOnly.collectAsState()
    val query by vm.query.collectAsState()
    val address by vm.address.collectAsState()
    val wsConnected by session.ws.connected.collectAsState()
    val wsReconnecting by session.ws.reconnecting.collectAsState()
    val wsMessage by session.ws.messages.collectAsState()
    val alertsEnabled by session.store.alertsEnabled.collectAsState(initial = true)
    val criticalAlarm by session.store.criticalAlarm.collectAsState(initial = true)
    val lastAlertTs by session.store.lastAlertTs.collectAsState(initial = 0L)
    val lifecycleOwner = LocalLifecycleOwner.current

    val snackbar = remember { SnackbarHostState() }

    // Filter once per input change — reused by the maps and the device list
    // instead of re-filtering on every recomposition (e.g. each live tick).
    val visibleDevices = remember(devices, query, onlineOnly, statusFilter) {
        devices.filter { d ->
            (!onlineOnly || d.online) &&
                (statusFilter == null || vehicleStateOf(d) == statusFilter) &&
                (query.isBlank() ||
                    d.imei.contains(query, true) ||
                    (d.name ?: "").contains(query, true))
        }
    }

    // Live fleet status counts for the filter strip.
    val statusCounts = remember(devices) {
        val m = mutableMapOf<VehicleState, Int>()
        for (d in devices) {
            val s = vehicleStateOf(d)
            m[s] = (m[s] ?: 0) + 1
        }
        m
    }

    val camera: CameraPositionState = rememberCameraPositionState()
    var mapReady by remember { mutableStateOf(false) }
    var osmViewRef by remember { mutableStateOf<org.osmdroid.views.MapView?>(null) }
    var osmLocOverlay by remember { mutableStateOf<org.osmdroid.views.overlay.mylocation.MyLocationNewOverlay?>(null) }
    var osmCentered by remember { mutableStateOf(false) }

    var locationGranted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    var mapLayer by remember { mutableStateOf(MapLayer.STANDARD) }
    var showCommandSheet by remember { mutableStateOf(false) }
    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        locationGranted = grants[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            grants[Manifest.permission.ACCESS_COARSE_LOCATION] == true
    }
    val notifPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }
    LaunchedEffect(Unit) {
        if (!locationGranted) {
            permLauncher.launch(
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION
                )
            )
        }
        // Runtime notification prompt on Android 13+ (alerts default ON).
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            val granted = ContextCompat.checkSelfPermission(
                context, Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                runCatching { notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) }
            }
        }
    }

    // Deep link from notification tap: focus the device on the Live Map.
    LaunchedEffect(Unit) {
        com.trackpulse.app.data.AlertDeepLink.focusImei.collect { imei ->
            if (imei != null) {
                val target = devices.firstOrNull { it.imei == imei }
                if (target != null) {
                    vm.select(target)
                    val pos = target.latest
                    if (pos != null) {
                        if (useGoogleMap) {
                            runCatching {
                                camera.animate(
                                    CameraUpdateFactory.newLatLngZoom(
                                        LatLng(pos.latitude, pos.longitude), 15f
                                    )
                                )
                            }
                        } else {
                            osmViewRef?.controller?.animateTo(
                                org.osmdroid.util.GeoPoint(pos.latitude, pos.longitude)
                            )
                        }
                    }
                } else {
                    // Device list not loaded yet: select by IMEI stub so the
                    // row appears once devices arrive (vm.refresh merges).
                    vm.selectStub(imei)
                }
                com.trackpulse.app.data.AlertDeepLink.consume()
            }
        }
    }

    LaunchedEffect(serverUrl) { vm.attach(serverUrl, session.store) }

    // Lifecycle awareness: pause WS in background, instant live sync on resume.
    // While the monitor service is active it holds its own socket, so the
    // activity socket stays open to avoid a reconnect storm on resume.
    DisposableEffect(lifecycleOwner) {
        val obs = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_STOP -> {
                    if (!com.trackpulse.app.data.TrackPulseMonitorService.isActive) {
                        session.ws.onBackground()
                    }
                }
                Lifecycle.Event.ON_RESUME -> {
                    val cur = serverUrl.ifBlank { com.trackpulse.app.BuildConfig.DEFAULT_SERVER_URL }
                    session.ws.onForeground(cur, session.store.peekToken())
                    vm.refresh(session.store)
                    session.reconnectWs()
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }

    // Live WebSocket updates: patch markers, prepend events, toast + notify alerts.
    LaunchedEffect(wsMessage) {
        when (val m = wsMessage) {
            is LiveMessage.PositionUpdate -> vm.applyLivePosition(m.position)
            is LiveMessage.EventUpdate -> {
                vm.prependEvent(m.event)
                if (m.event.imei == selected?.imei || selected == null) {
                    snackbar.showSnackbar(m.event.message)
                }
                if (alertsEnabled) {
                    val shown = if (criticalAlarm && com.trackpulse.app.data.isCriticalAlarm(m.event)) {
                        com.trackpulse.app.data.NotificationHelper.notifyCritical(context, m.event)
                    } else {
                        com.trackpulse.app.data.NotificationHelper.notifyIfNew(context, m.event)
                    }
                    if (shown && m.event.timestamp_ms > lastAlertTs) {
                        session.store.setLastAlertTs(m.event.timestamp_ms)
                    }
                }
            }
            else -> Unit
        }
    }

    // Refresh-delivered critical events newer than the last notified timestamp.
    LaunchedEffect(feed, alertsEnabled, criticalAlarm) {
        if (!alertsEnabled || feed.isEmpty()) return@LaunchedEffect
        val fresh = feed.filter {
            com.trackpulse.app.data.isCriticalAlert(it) && it.timestamp_ms > lastAlertTs
        }.sortedBy { it.timestamp_ms }.takeLast(3)
        if (fresh.isNotEmpty()) {
            fresh.forEach {
                if (criticalAlarm && com.trackpulse.app.data.isCriticalAlarm(it)) {
                    com.trackpulse.app.data.NotificationHelper.notifyCritical(context, it)
                } else {
                    com.trackpulse.app.data.NotificationHelper.notifyIfNew(context, it)
                }
            }
            session.store.setLastAlertTs(fresh.maxOf { it.timestamp_ms })
        }
    }

    // Follow mode: keep the camera on the selected device.
    LaunchedEffect(selected?.latest?.latitude, selected?.latest?.longitude, follow) {
        val pos = selected?.latest
        if (follow && pos != null && mapReady) {
            if (useGoogleMap) {
                camera.animate(CameraUpdateFactory.newLatLngZoom(LatLng(pos.latitude, pos.longitude), 15f))
            } else {
                osmViewRef?.controller?.animateTo(org.osmdroid.util.GeoPoint(pos.latitude, pos.longitude))
            }
        }
    }

    // Initial camera: fit first online device, else Berlin fallback.
    LaunchedEffect(devices, mapReady) {
        if (!mapReady || devices.isEmpty()) return@LaunchedEffect
        val anchor = devices.firstOrNull { it.online }?.latest
            ?: devices.firstNotNullOfOrNull { it.latest }
        if (useGoogleMap) {
            if (anchor != null && camera.position.target.latitude == 0.0) {
                camera.move(CameraUpdateFactory.newLatLngZoom(LatLng(anchor.latitude, anchor.longitude), 12f))
            }
        } else if (anchor != null && !osmCentered) {
            osmViewRef?.controller?.setCenter(org.osmdroid.util.GeoPoint(anchor.latitude, anchor.longitude))
            osmViewRef?.controller?.setZoom(12.0)
            osmCentered = true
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
                            "${stats.devices_online}/${stats.devices_total} ${tr("live.devices")}" +
                                (if (wsConnected) " • live" else " • reconnecting…"),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                actions = {
                    IconButton(onClick = { vm.refresh(session.store) }) {
                        Icon(Icons.Filled.Refresh, contentDescription = "Refresh")
                    }
                    IconButton(onClick = {
                        // Fit all devices: center on fleet bounds (safe fit).
                        val pts = visibleDevices.mapNotNull { it.latest }
                        if (pts.isNotEmpty() && useGoogleMap) {
                            val b = com.google.android.gms.maps.model.LatLngBounds.builder()
                            pts.forEach { b.include(LatLng(it.latitude, it.longitude)) }
                            scope.launch { runCatching { camera.animate(CameraUpdateFactory.newLatLngBounds(b.build(), 120)) } }
                        } else if (pts.isNotEmpty()) {
                            val mv = osmViewRef
                            if (mv != null) {
                                com.trackpulse.app.ui.maps.fitBoundsSafe(
                                    mv,
                                    pts.map { org.osmdroid.util.GeoPoint(it.latitude, it.longitude) },
                                    120
                                )
                            }
                        }
                    }) {
                        Text("Fit", style = MaterialTheme.typography.labelLarge)
                    }
                }
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = {
                val pos = selected?.latest
                    ?: devices.firstOrNull { it.online }?.latest
                    ?: devices.firstNotNullOfOrNull { it.latest }
                if (pos != null) {
                    if (useGoogleMap) {
                        scope.launch {
                            camera.animate(
                                CameraUpdateFactory.newLatLngZoom(
                                    LatLng(pos.latitude, pos.longitude), 15f
                                )
                            )
                        }
                    } else {
                        osmViewRef?.controller?.animateTo(
                            org.osmdroid.util.GeoPoint(pos.latitude, pos.longitude)
                        )
                        osmViewRef?.controller?.setZoom(15.0)
                    }
                } else {
                    if (locationGranted) {
                        runCatching {
                            LocationServices.getFusedLocationProviderClient(context)
                                .lastLocation.addOnSuccessListener { loc ->
                                    if (loc != null) {
                                        if (useGoogleMap) {
                                            scope.launch {
                                                camera.animate(
                                                    CameraUpdateFactory.newLatLngZoom(
                                                        LatLng(loc.latitude, loc.longitude), 13f
                                                    )
                                                )
                                            }
                                        } else {
                                            osmViewRef?.controller?.setCenter(
                                                org.osmdroid.util.GeoPoint(loc.latitude, loc.longitude)
                                            )
                                            osmViewRef?.controller?.setZoom(13.0)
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
            if (useGoogleMap && !session.mapsKeyConfigured()) {
                ErrorBar(
                    "No Google Maps API key: switch to free OpenStreetMap in Settings → Maps (server), or add a key. " +
                        "The list below still updates live."
                )
            }
            if (error != null) {
                ErrorBar(error!!, onRetry = { vm.refresh(session.store) }, onDismiss = { vm.clearError() })
            }
            // Live connection banner (green Live vs amber Reconnecting).
            Row(modifier = Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.Start) {
                LiveBanner(connected = wsConnected, reconnecting = wsReconnecting)
                AssistChip(onClick = { vm.refresh(session.store) }, label = { Text("Refresh") })
            }
            MapLayerPill(current = mapLayer, onPick = { mapLayer = it })

            // Top 4 status cards: All / Running / Stop / Idle (tap filters list + map).
            FleetStatusCards(
                allCount = devices.size,
                movingCount = statusCounts[VehicleState.MOVING] ?: 0,
                stoppedCount = statusCounts[VehicleState.PARKED] ?: 0,
                idleCount = statusCounts[VehicleState.IDLE] ?: 0,
                selected = statusFilter,
                onSelect = { vm.toggleStatusFilter(it) }
            )
            val offlineCount = statusCounts[VehicleState.OFFLINE] ?: 0
            if (offlineCount > 0) {
                Text(
                    "$offlineCount offline • ${devices.size} total",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp)
                )
            }

            // Search bar + filter button directly below status cards.
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { vm.setQuery(it) },
                    label = { Text(tr("live.search")) },
                    singleLine = true,
                    leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                    trailingIcon = {
                        if (query.isNotEmpty()) {
                            IconButton(onClick = { vm.setQuery("") }) {
                                Icon(Icons.Filled.Close, contentDescription = "Clear")
                            }
                        }
                    },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.weight(1f)
                )
                Card(
                    shape = RoundedCornerShape(12.dp),
                    colors = if (onlineOnly) {
                        CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
                    } else {
                        CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                    },
                    elevation = CardDefaults.cardElevation(1.dp)
                ) {
                    IconButton(onClick = { vm.toggleOnlineOnly() }) {
                        Icon(
                            Icons.Filled.FilterList,
                            contentDescription = tr("live.online"),
                            tint = if (onlineOnly) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            LazyRow(
                modifier = Modifier.padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                item {
                    FilterChip(
                        selected = follow,
                        onClick = { vm.toggleFollow() },
                        label = { Text(if (follow) tr("live.following") else tr("live.follow")) }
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
                    FilterChip(
                        selected = showGeofences,
                        onClick = { vm.toggleGeofences() },
                        label = { Text("Geofences") }
                    )
                }
                item {
                    AssistChip(
                        onClick = {
                            if (!locationGranted) {
                                permLauncher.launch(
                                    arrayOf(
                                        Manifest.permission.ACCESS_FINE_LOCATION,
                                        Manifest.permission.ACCESS_COARSE_LOCATION
                                    )
                                )
                            } else {
                                runCatching {
                                    LocationServices.getFusedLocationProviderClient(context)
                                        .lastLocation.addOnSuccessListener { loc ->
                                            if (loc != null) {
                                                if (useGoogleMap) {
                                                    scope.launch {
                                                        camera.animate(
                                                            CameraUpdateFactory.newLatLngZoom(
                                                                LatLng(loc.latitude, loc.longitude), 14f
                                                            )
                                                        )
                                                    }
                                                } else {
                                                    osmViewRef?.controller?.animateTo(
                                                        org.osmdroid.util.GeoPoint(loc.latitude, loc.longitude)
                                                    )
                                                    osmViewRef?.controller?.setZoom(14.0)
                                                }
                                            }
                                        }
                                }
                            }
                        },
                        label = { Text("Me") },
                        leadingIcon = { Icon(Icons.Filled.MyLocation, contentDescription = null) }
                    )
                }
                item {
                    AssistChip(
                        onClick = { vm.refresh(session.store) },
                        label = { Text(if (loading) tr("live.updating") else "${devices.size} ${tr("live.devices")}") }
                    )
                }
            }

            // Map (Google or free OpenStreetMap, per server setting)
            val useGoogle = useGoogleMap
            val osmMarkers = remember { mutableMapOf<String, com.trackpulse.app.ui.maps.OsmDeviceOverlay>() }
            val osmHeat = remember { mutableListOf<org.osmdroid.views.overlay.Overlay>() }
            val osmGf = remember { mutableListOf<org.osmdroid.views.overlay.Overlay>() }

            // OSM overlay sync: mirrors devices/trails/heatmap/geofences into osmdroid.
            // Amber when selected (deselect refreshes tint, like web).
            LaunchedEffect(devices, showHeat, heat, selected, showGeofences, geofences) {
                val mv = osmViewRef ?: return@LaunchedEffect
                if (useGoogle) return@LaunchedEffect
                val visible = visibleDevices
                val seen = mutableSetOf<String>()
                for (d in visible) {
                    val pos = d.latest ?: continue
                    seen.add(d.imei)
                    val isSel = selected?.imei == d.imei
                    val gp = org.osmdroid.util.GeoPoint(pos.latitude, pos.longitude)
                    val entry = osmMarkers[d.imei]
                    if (entry == null) {
                        val m = com.trackpulse.app.ui.maps.navMarker(mv, context, d.online, pos.angle.toFloat(), d.displayName, selected = isSel)
                        m.position = gp
                        m.snippet = "${pos.speed} km/h • ${if (d.online) "online" else "offline"}"
                        m.setOnMarkerClickListener { _, _ -> vm.select(d); true }
                        mv.overlays.add(m)
                        val trail = org.osmdroid.views.overlay.Polyline().apply {
                            outlinePaint.color = android.graphics.Color.rgb(0x25, 0x63, 0xEB)
                            outlinePaint.alpha = 140
                            outlinePaint.strokeWidth = 6f
                        }
                        mv.overlays.add(trail)
                        osmMarkers[d.imei] = com.trackpulse.app.ui.maps.OsmDeviceOverlay(m, trail, iconKey = "")
                    } else {
                        // Re-icon on online/selected/heading-bucket change.
                        val key = "${if (d.online) 1 else 0}:${if (isSel) 1 else 0}:${(pos.angle / 10).toInt()}"
                        if (entry.iconKey != key) {
                            entry.marker.setIcon(
                                com.trackpulse.app.ui.maps.navMarker(mv, context, d.online, pos.angle.toFloat(), null, selected = isSel).icon
                            )
                            entry.iconKey = key
                        }
                    }
                    val e = osmMarkers[d.imei] ?: continue
                    // Smooth 800ms position + bearing glide (cancels in-flight).
                    com.trackpulse.app.ui.maps.animateOsmMarker(e, mv, gp, pos.angle.toFloat())
                    e.marker.snippet = "${pos.speed} km/h • ${if (d.online) "online" else "offline"}"
                    @Suppress("UNCHECKED_CAST")
                    val trailPts = (e.marker.relatedObject as? MutableList<org.osmdroid.util.GeoPoint>)
                        ?: mutableListOf<org.osmdroid.util.GeoPoint>().also { e.marker.relatedObject = it }
                    trailPts.add(gp)
                    while (trailPts.size > 50) trailPts.removeAt(0)
                    e.trail?.setPoints(trailPts)
                }
                val gone = osmMarkers.keys - seen
                for (id in gone) {
                    val e = osmMarkers.remove(id)
                    if (e != null) {
                        e.animator?.cancel()
                        mv.overlays.remove(e.marker)
                        if (e.trail != null) mv.overlays.remove(e.trail)
                    }
                }
                for (o in osmHeat) mv.overlays.remove(o)
                osmHeat.clear()
                for (o in osmGf) mv.overlays.remove(o)
                osmGf.clear()
                if (showHeat) {
                    for (cell in heat) {
                        val poly = org.osmdroid.views.overlay.Polygon().apply {
                            points = com.trackpulse.app.ui.maps.circlePoints(
                                org.osmdroid.util.GeoPoint(cell.lat, cell.lon), 600.0
                            )
                            fillPaint.color = android.graphics.Color.argb(90, 0xFF, 0x3B, 0x30)
                            outlinePaint.color = android.graphics.Color.rgb(0xFF, 0x3B, 0x30)
                            outlinePaint.strokeWidth = 2f
                        }
                        mv.overlays.add(poly)
                        osmHeat.add(poly)
                    }
                }
                if (showGeofences) {
                    for (z in geofences) {
                        val ring = geofenceRing(z)
                        if (ring.size < 3) continue
                        val poly = org.osmdroid.views.overlay.Polygon().apply {
                            points = ring.map { org.osmdroid.util.GeoPoint(it.latitude, it.longitude) }
                            fillPaint.color = android.graphics.Color.argb(51, 0x22, 0xAA, 0x55)
                            outlinePaint.color = android.graphics.Color.rgb(0x22, 0xAA, 0x55)
                            outlinePaint.strokeWidth = 2f
                            title = z.name
                        }
                        mv.overlays.add(poly)
                        osmGf.add(poly)
                    }
                }
                mv.invalidate()
            }
            Card(
                modifier = Modifier.fillMaxWidth().padding(12.dp),
                elevation = CardDefaults.cardElevation(2.dp)
            ) {
                val mapSpeed = selected?.latest?.speed
                    ?: visibleDevices.firstOrNull { it.online }?.latest?.speed
                    ?: visibleDevices.firstNotNullOfOrNull { it.latest }?.speed
                    ?: 0
                Box(modifier = Modifier.fillMaxWidth().height(300.dp)) {
                    if (useGoogle) {
                    GoogleMap(
                        modifier = Modifier.fillMaxSize(),
                        cameraPositionState = camera,
                        properties = MapProperties(
                            isMyLocationEnabled = locationGranted,
                            mapType = when (mapLayer) {
                                MapLayer.SATELLITE -> com.google.maps.android.compose.MapType.HYBRID
                                else -> com.google.maps.android.compose.MapType.NORMAL
                            }
                        ),
                        uiSettings = MapUiSettings(
                            zoomControlsEnabled = true,
                            myLocationButtonEnabled = false
                        ),
                        onMapLoaded = { mapReady = true },
                        onMapClick = { _ -> vm.select(null) }
                    ) {
                        val visible = visibleDevices
                        visible.forEach { d ->
                            if (d.latest == null) return@forEach
                            val isSel = selected?.imei == d.imei
                            SmoothDeviceMarker(
                                device = d,
                                isSelected = isSel,
                                context = context,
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
                        if (showGeofences) {
                            geofences.forEach { z ->
                                val ring = geofenceRing(z)
                                if (ring.size >= 3) {
                                    com.google.maps.android.compose.Polygon(
                                        points = ring,
                                        fillColor = Color(0x3322AA55),
                                        strokeColor = Color(0xFF22AA55),
                                        strokeWidth = 2f
                                    )
                                }
                            }
                        }
                    }
                    } else {
                        val darkMap = mapLayer == MapLayer.DARK || (!useGoogleMap && rememberAppDarkTheme())
                        androidx.compose.ui.viewinterop.AndroidView(
                            factory = { ctx ->
                                com.trackpulse.app.ui.maps.createOsmMap(ctx).also { mv ->
                                    mv.controller.setZoom(12.0)
                                    osmViewRef = mv
                                    com.trackpulse.app.ui.maps.setOsmDark(mv, darkMap)
                                    // Blue "My Location" dot (osmdroid equivalent).
                                    runCatching {
                                        val overlay = org.osmdroid.views.overlay.mylocation.MyLocationNewOverlay(
                                            org.osmdroid.views.overlay.mylocation.GpsMyLocationProvider(ctx), mv
                                        )
                                        overlay.enableMyLocation()
                                        mv.overlays.add(overlay)
                                        osmLocOverlay = overlay
                                    }
                                    mapReady = true
                                }
                            },
                            update = { mv ->
                                com.trackpulse.app.ui.maps.setOsmDark(mv, darkMap)
                                runCatching {
                                    if (locationGranted) osmLocOverlay?.enableMyLocation()
                                    else osmLocOverlay?.disableMyLocation()
                                }
                            },
                            modifier = Modifier.fillMaxSize()
                        )
                        DisposableEffect(Unit) {
                            onDispose {
                                try { osmViewRef?.onDetach() } catch (_: Exception) {}
                                osmViewRef = null
                            }
                        }
                    }
                    // Top-left speedometer pill (dark circular badge).
                    Box(
                        modifier = Modifier.align(Alignment.TopStart).padding(8.dp)
                            .size(64.dp)
                            .clip(CircleShape)
                            .background(Color(0xFF111827).copy(alpha = 0.92f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                "$mapSpeed",
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                                fontSize = 18.sp,
                                lineHeight = 18.sp
                            )
                            Text(
                                "km/h",
                                color = Color(0xFF9CA3AF),
                                fontSize = 9.sp,
                                lineHeight = 9.sp
                            )
                        }
                    }
                    // Right-side floating circular action buttons.
                    Column(
                        modifier = Modifier.align(Alignment.TopEnd).padding(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Card(
                            shape = CircleShape,
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                            elevation = CardDefaults.cardElevation(4.dp)
                        ) {
                            IconButton(onClick = {
                                mapLayer = when (mapLayer) {
                                    MapLayer.STANDARD -> MapLayer.SATELLITE
                                    MapLayer.SATELLITE -> MapLayer.DARK
                                    MapLayer.DARK -> MapLayer.STANDARD
                                }
                            }) {
                                Icon(Icons.Filled.Layers, contentDescription = "Map layers")
                            }
                        }
                        Card(
                            shape = CircleShape,
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                            elevation = CardDefaults.cardElevation(4.dp)
                        ) {
                            IconButton(onClick = {
                                if (visibleDevices.isNotEmpty()) {
                                    val idx = visibleDevices.indexOfFirst { it.imei == selected?.imei }
                                    val next = if (idx < 0) visibleDevices.firstOrNull()
                                    else visibleDevices[(idx + 1) % visibleDevices.size]
                                    if (next != null) {
                                        vm.select(next)
                                        val pos = next.latest
                                        if (pos != null) {
                                            if (useGoogleMap) {
                                                scope.launch {
                                                    runCatching {
                                                        camera.animate(
                                                            CameraUpdateFactory.newLatLngZoom(
                                                                LatLng(pos.latitude, pos.longitude), 14f
                                                            )
                                                        )
                                                    }
                                                }
                                            } else {
                                                osmViewRef?.controller?.animateTo(
                                                    org.osmdroid.util.GeoPoint(pos.latitude, pos.longitude)
                                                )
                                            }
                                        }
                                    }
                                }
                            }) {
                                Icon(Icons.Filled.List, contentDescription = "Vehicle selector")
                            }
                        }
                        Card(
                            shape = CircleShape,
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                            elevation = CardDefaults.cardElevation(4.dp)
                        ) {
                            IconButton(onClick = {
                                scope.launch {
                                    snackbar.showSnackbar(
                                        "Open Replay tab for ${selected?.displayName ?: "fleet"} — Today"
                                    )
                                }
                            }) {
                                Icon(Icons.Filled.PlayArrow, contentDescription = "Replay")
                            }
                        }
                        Card(
                            shape = CircleShape,
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                            elevation = CardDefaults.cardElevation(4.dp)
                        ) {
                            IconButton(onClick = { showCommandSheet = true }) {
                                Icon(Icons.Filled.Build, contentDescription = "Commands")
                            }
                        }
                        Card(
                            shape = CircleShape,
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                            elevation = CardDefaults.cardElevation(4.dp)
                        ) {
                            IconButton(onClick = {
                                val p = selected?.latest
                                if (p != null && selected != null) {
                                    val text = "${selected!!.displayName} • " +
                                        "${p.speed} km/h • ${formatDateTime(p.timestamp_ms)}\n" +
                                        "https://maps.google.com/?q=${p.latitude},${p.longitude}"
                                    val send = Intent(Intent.ACTION_SEND).apply {
                                        type = "text/plain"
                                        putExtra(Intent.EXTRA_TEXT, text)
                                    }
                                    runCatching {
                                        context.startActivity(Intent.createChooser(send, "Share location"))
                                    }
                                } else {
                                    scope.launch { snackbar.showSnackbar("Select a vehicle to share") }
                                }
                            }) {
                                Icon(Icons.Filled.Share, contentDescription = "Share")
                            }
                        }
                    }
                }
            }
            if (showCommandSheet && selected != null) {
                DeviceCommandSheet(
                    device = selected!!,
                    onDismiss = { showCommandSheet = false },
                    onSent = { _ -> showCommandSheet = false }
                )
            }

            if (loading && devices.isEmpty()) {
                LoadingRow("Loading devices…")
            }

            LazyColumn(modifier = Modifier.fillMaxSize()) {
                selected?.let { d ->
                    item(key = "detail-${d.imei}") {
                        VehicleBarCard(
                            device = d,
                            address = address,
                            feed = feed.filter { it.imei == d.imei }.take(3),
                            following = follow,
                            onToggleFollow = { vm.toggleFollow() },
                            onClose = { vm.select(null) }
                        )
                    }
                }
                items(visibleDevices, key = { it.imei }) { d ->
                    DeviceRow(
                        device = d,
                        isSelected = selected?.imei == d.imei,
                        onClick = {
                            vm.select(d)
                            val pos = d.latest
                            if (pos != null) {
                                scope.launch {
                                    if (useGoogleMap) {
                                        camera.animate(
                                            CameraUpdateFactory.newLatLngZoom(
                                                LatLng(pos.latitude, pos.longitude), 14f
                                            )
                                        )
                                    } else {
                                        osmViewRef?.controller?.animateTo(
                                            org.osmdroid.util.GeoPoint(pos.latitude, pos.longitude)
                                        )
                                    }
                                }
                            }
                        }
                    )
                }
                if (devices.isEmpty() && !loading) {
                    item {
                        EmptyState(
                            tr("live.no_devices"),
                            tr("live.no_devices_hint")
                        )
                    }
                }
                if (feed.isNotEmpty()) {
                    item(key = "feed-header") {
                        androidx.compose.material3.Text(
                            tr("live.activity"),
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
    val state = vehicleStateOf(device)
    val stateColor = speedGaugeColor(state)
    val pos = device.latest
    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        colors = if (isSelected) {
            CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
        } else {
            CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
        },
        elevation = CardDefaults.cardElevation(if (isSelected) 4.dp else 2.dp)
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SpeedGauge(
                    speedKmh = pos?.speed ?: 0,
                    state = state,
                    modifier = Modifier.size(54.dp)
                )
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            device.displayName,
                            fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Box(
                            modifier = Modifier.clip(RoundedCornerShape(8.dp))
                                .background(stateColor),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                fleetCardStatusLabel(state),
                                color = Color.White,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (pos != null) {
                            Box(
                                modifier = Modifier.clip(RoundedCornerShape(8.dp))
                                    .background(Color(0xFFE3F2FD)),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    timeAgo(pos.timestamp_ms),
                                    color = Color(0xFF1D63DC),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                )
                            }
                            Text(
                                device.imei,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        } else {
                            Text(
                                device.imei,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    val locationText = if (pos != null) {
                        "%.5f, %.5f".format(pos.latitude, pos.longitude)
                    } else {
                        "No positions yet"
                    }
                    Text(
                        locationText,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (pos != null) {
                        Text(
                            "${pos.speed} km/h • ${fixClock(pos.timestamp_ms)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
            if (pos != null) {
                VehicleMiniBadges(pos = pos)
            }
        }
    }
}

/**
 * Bottom vehicle bar (web map.html #vehicle-bar parity):
 * name/IMEI/status + Follow + close, tappable address (brief ↔ full),
 * fix time, odometer (AVL else CAN), speed, fuel (AVL else CAN raw),
 * power, ignition (AVL 239 else rpm-derived), plus CAN tiles
 * (RPM/coolant/throttle/handbrake/footbrake/doors/lights) with a
 * "+ CAN / I-O Details" toggle hiding empty tiles on phones.
 */
@Composable
private fun VehicleBarCard(
    device: Device,
    address: String?,
    feed: List<Event>,
    following: Boolean,
    onToggleFollow: () -> Unit,
    onClose: () -> Unit,
    summary: FleetSummary? = null
) {
    var expandedAddr by remember { mutableStateOf(false) }
    var showCommands by remember { mutableStateOf(false) }
    var showTiles by remember { mutableStateOf(false) }
    var cmdNotice by remember { mutableStateOf<String?>(null) }
    val state = vehicleStateOf(device)
    val stateColor = speedGaugeColor(state)
    val context = LocalContext.current
    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(3.dp)
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            // Enhanced header: vehicle icon + quick-action list icon.
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier.size(48.dp)
                        .clip(CircleShape)
                        .background(stateColor.copy(alpha = 0.15f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Filled.DirectionsCar,
                        contentDescription = null,
                        tint = stateColor,
                        modifier = Modifier.size(26.dp)
                    )
                }
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            device.displayName,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        AssistChip(
                            onClick = {},
                            label = { Text(fleetCardStatusLabel(state)) },
                            leadingIcon = { Text("●", color = vehicleStateColor(state)) }
                        )
                    }
                    if (device.displayName != device.imei) {
                        Text(
                            device.imei,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    val pos = device.latest
                    val seen = if (pos != null) " • ${timeAgo(pos.timestamp_ms)}" else ""
                    Text(
                        fleetCardStatusLabel(state) + seen,
                        style = MaterialTheme.typography.labelSmall,
                        color = vehicleStateColor(state)
                    )
                }
                IconButton(onClick = { showCommands = true }) {
                    Icon(Icons.Filled.List, contentDescription = "Quick actions")
                }
                IconButton(onClick = { showTiles = true }) {
                    Icon(Icons.Filled.Settings, contentDescription = "Customize tiles")
                }
                IconButton(onClick = onClose) {
                    Icon(Icons.Filled.Close, contentDescription = tr("live.close"))
                }
            }
            // Status line: colored state + duration + distance placeholders.
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    fleetCardStatusLabel(state),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = stateColor
                )
                Text("•", color = MaterialTheme.colorScheme.onSurfaceVariant)
                val posNow = device.latest
                Text(
                    if (posNow != null) timeAgo(posNow.timestamp_ms) else "•",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text("•", color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(
                    "– km",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            // Quick action pills: Navigate / Street View / Maps / Geofence / Share / Commands.
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                item {
                    FilterChip(
                        selected = following,
                        onClick = onToggleFollow,
                        label = { Text(if (following) "Following" else "Follow") }
                    )
                }
                item {
                    AssistChip(
                        onClick = {
                            val pos = device.latest
                            if (pos != null) {
                                val gmm = "google.navigation:q=${pos.latitude},${pos.longitude}"
                                val geo = "geo:${pos.latitude},${pos.longitude}?q=${pos.latitude},${pos.longitude}"
                                runCatching {
                                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(gmm)))
                                }.onFailure {
                                    runCatching {
                                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(geo)))
                                    }
                                }
                            }
                        },
                        label = { Text("Navigate") },
                        leadingIcon = { Icon(Icons.Filled.Navigation, contentDescription = null) }
                    )
                }
                item {
                    AssistChip(
                        onClick = {
                            val pos = device.latest
                            if (pos != null) {
                                val sv = "google.streetview:cbll=${pos.latitude},${pos.longitude}"
                                val maps = "https://maps.google.com/?q=${pos.latitude},${pos.longitude}&layer=c"
                                runCatching {
                                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(sv)))
                                }.onFailure {
                                    runCatching {
                                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(maps)))
                                    }
                                }
                            }
                        },
                        label = { Text("Street View") },
                        leadingIcon = { Icon(Icons.Filled.Place, contentDescription = null) }
                    )
                }
                item {
                    AssistChip(
                        onClick = {
                            val pos = device.latest
                            if (pos != null) {
                                val maps = "https://maps.google.com/?q=${pos.latitude},${pos.longitude}"
                                runCatching {
                                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(maps)))
                                }
                            }
                        },
                        label = { Text("Maps") },
                        leadingIcon = { Icon(Icons.Filled.Map, contentDescription = null) }
                    )
                }
                item {
                    AssistChip(
                        onClick = {
                            cmdNotice = "Add Geofence for ${device.displayName} — use Geofences tab"
                        },
                        label = { Text("Add Geofence") },
                        leadingIcon = { Icon(Icons.Filled.AddLocation, contentDescription = null) }
                    )
                }
                item {
                    AssistChip(
                        onClick = {
                            val p = device.latest
                            if (p != null) {
                                val text = "${device.displayName} • ${fleetCardStatusLabel(state)} • " +
                                    "${p.speed} km/h • ${formatDateTime(p.timestamp_ms)}\n" +
                                    "https://maps.google.com/?q=${p.latitude},${p.longitude}"
                                val send = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_TEXT, text)
                                }
                                runCatching {
                                    context.startActivity(Intent.createChooser(send, "Share location"))
                                }
                            }
                        },
                        label = { Text("Share") },
                        leadingIcon = { Icon(Icons.Filled.Share, contentDescription = null) }
                    )
                }
                item {
                    AssistChip(
                        onClick = { showCommands = true },
                        label = { Text("Commands") },
                        leadingIcon = { Icon(Icons.Filled.Build, contentDescription = null) }
                    )
                }
                item {
                    AssistChip(
                        onClick = { cmdNotice = "Open Replay tab for ${device.displayName} — Today" },
                        label = { Text("Replay") },
                        leadingIcon = { Icon(Icons.Filled.PlayArrow, contentDescription = null) }
                    )
                }
                item {
                    AssistChip(
                        onClick = { cmdNotice = "Open Trips tab for ${device.displayName}" },
                        label = { Text("Trips") }
                    )
                }
                item {
                    IconButton(onClick = { showCommands = true }) {
                        Icon(Icons.Filled.MoreVert, contentDescription = "More actions")
                    }
                }
            }
            if (cmdNotice != null) {
                Text(cmdNotice!!, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
            }
            val pos = device.latest
            if (pos != null) {
                Spacer(Modifier.height(4.dp))
                // Address: brief by default, tap to expand (phones).
                val fullAddr = address ?: "%.5f, %.5f".format(pos.latitude, pos.longitude)
                Text(
                    "${tr("live.addr")}: ${if (expandedAddr) fullAddr else briefAddr(fullAddr)}",
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = if (expandedAddr) Int.MAX_VALUE else 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth().clickable { expandedAddr = !expandedAddr }
                )
                Text(
                    "%.6f, %.6f • alt %dm • %d sats • GSM %s".format(
                        pos.latitude, pos.longitude, pos.altitude, pos.satellites,
                        pos.gsm_signal?.toString() ?: "–"
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    "Last updated ${timeAgo(pos.timestamp_ms)} • ${formatDateTime(pos.timestamp_ms)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    "${tr("live.fixtime")}: ${fixClock(pos.timestamp_ms)} (${timeAgo(pos.timestamp_ms)})",
                    style = MaterialTheme.typography.bodySmall
                )
                Spacer(Modifier.height(4.dp))
                TelemetryTileGrid(pos = pos)
                DailyStateBars(summary = summary, device = device)
                if (showTiles) {
                    CustomizeTilesSheet(onDismiss = { showTiles = false })
                }
            }
            if (showCommands) {
                DeviceCommandSheet(
                    device = device,
                    onDismiss = { showCommands = false },
                    onSent = { cmd -> cmdNotice = "Command sent — reply below the console" }
                )
            }
            if (feed.isNotEmpty()) {
                Spacer(Modifier.height(4.dp))
                feed.forEach { e -> EventRow(event = e) }
            }
        }
    }
}

@Composable
private fun TelemetryTileGrid(pos: Position) {
    val session = LocalSession.current
    val tilesConfig by session.store.tilesConfig.collectAsState(initial = "")
    // Labels are read in the composable scope (tr() is @Composable);
    // the def list itself is built in a plain function for remember {}.
    val lSpeed = tr("live.speed")
    val lIgn = tr("live.ign")
    val lPower = tr("live.power")
    val lOdo = tr("live.odo")
    val lFuel = tr("live.fuel")
    val lFix = tr("live.fixtime")
    val lRpm = tr("live.rpm")
    val lClt = tr("live.clt")
    val lTps = tr("live.tps")
    val lBrk = tr("live.brk")
    val lDoors = tr("live.doors")
    val lLights = tr("live.lights")
    val defs = remember(lSpeed, lIgn, lPower, lOdo, lFuel, lFix, lRpm, lClt, lTps, lBrk, lDoors, lLights) {
        buildTelemetryTileDefs(lSpeed, lIgn, lPower, lOdo, lFuel, lFix, lRpm, lClt, lTps, lBrk, lDoors, lLights)
    }
    val ordered = remember(tilesConfig, defs, pos) {
        val parsed = parseTilesConfig(tilesConfig)
        val byId = defs.associateBy { it.id }
        val list = if (parsed.isEmpty()) {
            defs.filter { it.defaultVisible }
        } else {
            parsed.mapNotNull { (id, vis) ->
                byId[id]?.takeIf { vis }?.let { it to vis }
            }.map { it.first }
        }
        list.mapNotNull { def ->
            val (v, u) = def.value(pos)
            // Hide empty CAN tiles to keep the card compact.
            if (def.isCan && v == "–") null else TileCell(def, v, u)
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ordered.chunked(2).forEach { row ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                row.forEach { t ->
                    SensorTile(
                        icon = t.def.icon,
                        label = t.def.label,
                        value = t.value,
                        unit = t.unit,
                        modifier = Modifier.weight(1f)
                    )
                }
                repeat(2 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

private data class TileCell(
    val def: TelemetryTileDef,
    val value: String,
    val unit: String
)

private data class TelemetryTileDef(
    val id: String,
    val label: String,
    val icon: androidx.compose.ui.graphics.vector.ImageVector,
    val isCan: Boolean = false,
    val defaultVisible: Boolean = true,
    val value: (Position) -> Pair<String, String>
)

private fun buildTelemetryTileDefs(
    lSpeed: String,
    lIgn: String,
    lPower: String,
    lOdo: String,
    lFuel: String,
    lFix: String,
    lRpm: String,
    lClt: String,
    lTps: String,
    lBrk: String,
    lDoors: String,
    lLights: String
): List<TelemetryTileDef> {
    fun volt(mv: Long?): Pair<String, String> =
        if (mv == null) "–" to "" else "%.2f".format(mv / 1000.0) to "V"
    return listOf(
        TelemetryTileDef("speed", lSpeed, Icons.Filled.Speed,
            value = { p -> "${p.speed}" to "km/h" }),
        TelemetryTileDef("ign", lIgn, Icons.Filled.Key,
            value = { p -> fmtIgn(p) to "" }),
        TelemetryTileDef("volt", lPower, Icons.Filled.BatteryChargingFull,
            value = { p -> volt(p.vehicle_battery_mv ?: p.device_battery_mv) }),
        TelemetryTileDef("sats", "Sats / GSM", Icons.Filled.GpsFixed,
            value = { p -> "${p.satellites} / ${p.gsm_signal?.toString() ?: "–"}" to "" }),
        TelemetryTileDef("odo", lOdo, Icons.Filled.Route,
            value = { p ->
                val v = fmtOdoPos(p)
                if (v == "–" || !v.endsWith(" km")) v to "" else v.removeSuffix(" km") to "km"
            }),
        TelemetryTileDef("fuel", lFuel, Icons.Filled.LocalGasStation,
            value = { p ->
                val v = fmtFuelPos(p)
                if (v == "–" || !v.endsWith(" L")) v to "" else v.removeSuffix(" L") to "L"
            }),
        TelemetryTileDef("fix", lFix, Icons.Filled.Schedule,
            value = { p -> fixClock(p.timestamp_ms) to "" }),
        TelemetryTileDef("batt", "Batt", Icons.Filled.BatteryFull,
            defaultVisible = false,
            value = { p -> volt(p.device_battery_mv) }),
        TelemetryTileDef("rpm", lRpm, Icons.Filled.Build, isCan = true,
            value = { p -> (p.rpm?.toString() ?: "–") to if (p.rpm == null) "" else "rpm" }),
        TelemetryTileDef("clt", lClt, Icons.Filled.Thermostat, isCan = true,
            value = { p -> (p.coolant_c?.toString() ?: "–") to if (p.coolant_c == null) "" else "°C" }),
        TelemetryTileDef("tps", lTps, Icons.Filled.TrendingUp, isCan = true,
            defaultVisible = false,
            value = { p -> (p.tps_pct?.let { "%.0f".format(it) } ?: "–") to if (p.tps_pct == null) "" else "%" }),
        TelemetryTileDef("canspd", "CAN spd", Icons.Filled.Navigation, isCan = true,
            defaultVisible = false,
            value = { p -> (p.spd_can?.let { "%.0f".format(it) } ?: "–") to if (p.spd_can == null) "" else "km/h" }),
        TelemetryTileDef("hbrk", "H-Brk", Icons.Filled.Lock, isCan = true,
            defaultVisible = false,
            value = { p -> fmtOnOff(p.handbrake) to "" }),
        TelemetryTileDef("fbrk", lBrk, Icons.Filled.DirectionsCar, isCan = true,
            defaultVisible = false,
            value = { p -> fmtOnOff(p.footbrake) to "" }),
        TelemetryTileDef("doors", lDoors, Icons.Filled.MeetingRoom, isCan = true,
            defaultVisible = false,
            value = { p -> fmtDoorsPos(p) to "" }),
        TelemetryTileDef("lights", lLights, Icons.Filled.Lightbulb, isCan = true,
            defaultVisible = false,
            value = { p -> fmtLightsPos(p) to "" }),
    )
}

/** Parse "id:1,id:0" into ordered (id, visible) pairs. */
private fun parseTilesConfig(raw: String): List<Pair<String, Boolean>> {
    if (raw.isBlank()) return emptyList()
    return raw.split(",").mapNotNull { part ->
        val kv = part.split(":")
        if (kv.size != 2) null
        else kv[0].takeIf { it.isNotBlank() }?.let { it to (kv[1] == "1") }
    }
}

private fun serializeTilesConfig(items: List<Pair<String, Boolean>>): String =
    items.joinToString(",") { (id, vis) -> "$id:${if (vis) 1 else 0}" }

@Composable
private fun SensorTile(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    value: String,
    unit: String,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(1.dp)
    ) {
        Column(
            Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(end = 4.dp))
                Text(
                    label.uppercase(),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis
                )
            }
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    value,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (unit.isNotEmpty()) {
                    Text(
                        " $unit",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CustomizeTilesSheet(onDismiss: () -> Unit) {
    val session = LocalSession.current
    val scope = rememberCoroutineScope()
    val tilesConfig by session.store.tilesConfig.collectAsState(initial = "")
    val lSpeed = tr("live.speed")
    val lIgn = tr("live.ign")
    val lPower = tr("live.power")
    val lOdo = tr("live.odo")
    val lFuel = tr("live.fuel")
    val lFix = tr("live.fixtime")
    val lRpm = tr("live.rpm")
    val lClt = tr("live.clt")
    val lTps = tr("live.tps")
    val lBrk = tr("live.brk")
    val lDoors = tr("live.doors")
    val lLights = tr("live.lights")
    val defs = remember(lSpeed, lIgn, lPower, lOdo, lFuel, lFix, lRpm, lClt, lTps, lBrk, lDoors, lLights) {
        buildTelemetryTileDefs(lSpeed, lIgn, lPower, lOdo, lFuel, lFix, lRpm, lClt, lTps, lBrk, lDoors, lLights)
    }
    val items = remember(tilesConfig, defs) {
        val parsed = parseTilesConfig(tilesConfig)
        if (parsed.isEmpty()) {
            defs.map { it.id to it.defaultVisible }.toMutableList()
        } else {
            val known = defs.map { it.id }.toSet()
            val ordered = parsed.filter { it.first in known }.toMutableList()
            // Append any new tiles added by updates.
            defs.forEach { d ->
                if (ordered.none { it.first == d.id }) ordered.add(d.id to d.defaultVisible)
            }
            ordered
        }
    }
    val byId = remember(defs) { defs.associateBy { it.id } }

    fun persist(next: List<Pair<String, Boolean>>) {
        scope.launch { session.store.setTilesConfig(serializeTilesConfig(next)) }
    }

    androidx.compose.material3.ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            Text("Customize tiles", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(
                "Toggle and reorder the sensor tiles on your vehicle card.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(8.dp))
            androidx.compose.foundation.lazy.LazyColumn {
                items(items.size) { idx ->
                    val (id, vis) = items[idx]
                    val def = byId[id] ?: return@items
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(def.icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(8.dp))
                        Text(def.label, modifier = Modifier.weight(1f),
                            color = if (vis) MaterialTheme.colorScheme.onSurface
                            else MaterialTheme.colorScheme.onSurfaceVariant)
                        IconButton(
                            onClick = {
                                if (idx > 0) {
                                    val next = items.toMutableList()
                                    val tmp = next[idx - 1]; next[idx - 1] = next[idx]; next[idx] = tmp
                                    persist(next)
                                }
                            },
                            enabled = idx > 0
                        ) { Text("↑") }
                        IconButton(
                            onClick = {
                                if (idx < items.size - 1) {
                                    val next = items.toMutableList()
                                    val tmp = next[idx + 1]; next[idx + 1] = next[idx]; next[idx] = tmp
                                    persist(next)
                                }
                            },
                            enabled = idx < items.size - 1
                        ) { Text("↓") }
                        androidx.compose.material3.Switch(
                            checked = vis,
                            onCheckedChange = {
                                val next = items.toMutableList()
                                next[idx] = id to it
                                persist(next)
                            }
                        )
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
            Button(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) { Text("Done") }
            Spacer(Modifier.height(16.dp))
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
            event.eventType.contains("ignition", true) -> Color(0xFF2563EB)
            event.eventType.contains("tow", true) || event.eventType.contains("vibration", true) -> Color(0xFFDC2626)
            event.eventType.contains("battery", true) || event.eventType.contains("power", true) -> Color(0xFFF59E0B)
            else -> MaterialTheme.colorScheme.primary
        }
        val icon = when {
            event.eventType.contains("overspeed", true) -> "⚠"
            event.eventType.contains("geofence", true) -> "⬢"
            event.eventType.contains("idle", true) -> "⏸"
            event.eventType.contains("online", true) -> "●"
            event.eventType.contains("offline", true) -> "○"
            event.eventType.contains("ignition", true) -> "🔑"
            else -> "●"
        }
        AssistChip(onClick = {}, label = { Text(icon) },
            colors = AssistChipDefaults.assistChipColors(labelColor = dot))
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Text(
                event.message.ifBlank { event.eventType },
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium
            )
            Text(
                "${event.imei} • ${formatDateTime(event.timestamp_ms)} • ${timeAgo(event.timestamp_ms)}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        AssistChip(onClick = {}, label = { Text(event.eventType.take(10)) })
    }
}

// Re-export helper so previews stay small.
@Suppress("unused")
private fun distanceFor(points: List<com.trackpulse.app.data.Position>): Double =
    trackDistanceKm(points)

@Suppress("unused")
private fun heatFor(cells: List<HeatCell>): Int = cells.size

private fun instantOf(ms: Long): Instant = Instant.ofEpochMilli(ms)
