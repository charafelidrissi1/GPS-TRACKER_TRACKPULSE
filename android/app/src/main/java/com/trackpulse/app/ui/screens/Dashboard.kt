package com.trackpulse.app.ui.screens

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddLocation
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Build
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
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
import com.trackpulse.app.data.HeatCell
import com.trackpulse.app.data.LiveMessage
import com.trackpulse.app.data.Position
import com.trackpulse.app.ui.EmptyState
import com.trackpulse.app.ui.ErrorBar
import com.trackpulse.app.ui.LoadingRow
import com.trackpulse.app.ui.formatDateTime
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DashboardScreen(
    vm: DashboardViewModel = viewModel(factory = DashboardVmFactory),
    onOpenGeofences: () -> Unit = {}
) {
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
    // v1.0.0 two-mode Live view: fleet overview list vs full-bleed single-vehicle map.
    var showMapView by remember { mutableStateOf(false) }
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

    // v1.0.0: FAB (map centering) only makes sense in full-bleed map mode.
    val fabVisible = showMapView || selected != null
    // v1.1.0: map mode hides the app bar — the floating banner takes over.
    val inMapModeTop = showMapView || selected != null

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            if (!inMapModeTop) {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        com.trackpulse.app.ui.OnlineDot(
                            online = wsConnected,
                            modifier = Modifier.padding(end = 10.dp)
                        )
                        Column {
                            Text(branding.platform_name, fontWeight = FontWeight.Bold)
                            Text(
                                "${stats.devices_online}/${stats.devices_total} ${tr("live.devices")}" +
                                    (if (wsConnected) " • live" else if (wsReconnecting) " • reconnecting…" else " • connecting…"),
                                style = MaterialTheme.typography.labelMedium,
                                color = if (wsConnected) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                                fontWeight = if (wsConnected) FontWeight.SemiBold else FontWeight.Normal
                            )
                        }
                    }
                },
                colors = androidx.compose.material3.TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                ),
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
            }
        },
        floatingActionButton = {
            if (fabVisible) {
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
            // v1.0.0: Live banner + layer pills removed (status shown in top bar;
            // layer/geofence toggles live in the floating map buttons).
            val inMapMode = inMapModeTop
            if (!inMapMode) {
            // Top 4 status tiles: All / Running / Stop / Idle (tap filters list + map).
            val statusFilterKey = when (statusFilter) {
                VehicleState.MOVING -> "MOVING"
                VehicleState.PARKED -> "PARKED"
                VehicleState.IDLE -> "IDLE"
                else -> null
            }
            FleetStatusTileRow(
                totalCount = devices.size,
                runningCount = statusCounts[VehicleState.MOVING] ?: 0,
                stopCount = statusCounts[VehicleState.PARKED] ?: 0,
                idleCount = statusCounts[VehicleState.IDLE] ?: 0,
                selectedFilter = if (statusFilter == VehicleState.OFFLINE) "OFFLINE" else statusFilterKey,
                onSelectFilter = { key ->
                    vm.toggleStatusFilter(
                        when (key) {
                            "MOVING" -> VehicleState.MOVING
                            "PARKED" -> VehicleState.PARKED
                            "IDLE" -> VehicleState.IDLE
                            else -> null
                        }
                    )
                }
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

            // Search bar + online-only toggle directly below status cards.
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { vm.setQuery(it) },
                    placeholder = { Text(tr("live.search")) },
                    singleLine = true,
                    leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                    trailingIcon = {
                        if (query.isNotEmpty()) {
                            IconButton(onClick = { vm.setQuery("") }) {
                                Icon(Icons.Filled.Close, contentDescription = "Clear")
                            }
                        }
                    },
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.weight(1f)
                )
                androidx.compose.material3.FilledTonalIconButton(
                    onClick = { vm.toggleOnlineOnly() },
                    colors = androidx.compose.material3.IconButtonDefaults.filledTonalIconButtonColors(
                        containerColor = if (onlineOnly) MaterialTheme.colorScheme.primaryContainer
                        else MaterialTheme.colorScheme.surfaceContainerHigh
                    )
                ) {
                    Icon(
                        Icons.Filled.FilterList,
                        contentDescription = tr("live.online"),
                        tint = if (onlineOnly) MaterialTheme.colorScheme.onPrimaryContainer
                        else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            } // !inMapMode: fleet header (tiles + search)
            // v1.0.0: Follow/heatmap/geofence chips removed — these toggles live
            // in the floating circular map buttons (map mode).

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
            // v1.0.0 two-mode Live view: fleet overview list vs full-bleed map.
            // Fleet mode hides the map entirely; map mode is full-bleed with overlay sheet.
            if (inMapMode) {
            // v1.1.0: true full-bleed map (no card margins).
            Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
                val mapSpeed = selected?.latest?.speed
                    ?: visibleDevices.firstOrNull { it.online }?.latest?.speed
                    ?: visibleDevices.firstNotNullOfOrNull { it.latest }?.speed
                    ?: 0
                Box(modifier = Modifier.fillMaxSize()) {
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
                    // Floating top vehicle banner (green = online, red = offline).
                    selected?.let { bannerDevice ->
                        val bannerPos = bannerDevice.latest
                        val bannerOnline = bannerDevice.online
                        Surface(
                            modifier = Modifier.align(Alignment.TopCenter).padding(12.dp).fillMaxWidth(),
                            shape = RoundedCornerShape(16.dp),
                            color = if (bannerOnline) FleetGreen else FleetRed,
                            shadowElevation = 4.dp
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                IconButton(
                                    onClick = { showMapView = false; vm.select(null) },
                                    modifier = Modifier.size(32.dp)
                                ) {
                                    Icon(Icons.Filled.ArrowBack, null, tint = Color.White)
                                }
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        bannerDevice.displayName,
                                        color = Color.White,
                                        fontWeight = FontWeight.Bold,
                                        style = MaterialTheme.typography.titleSmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        if (bannerPos != null) "updated ${timeAgo(bannerPos.timestamp_ms)}" else "no fix yet",
                                        color = Color.White.copy(alpha = 0.85f),
                                        style = MaterialTheme.typography.labelSmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = Color.Black.copy(alpha = 0.45f)
                                ) {
                                    Text(
                                        (if (bannerPos != null) timeAgo(bannerPos.timestamp_ms) else "—") + " • " +
                                            (bannerPos?.odometer_m?.let { "%.0f km".format(it / 1000.0) } ?: "—"),
                                        color = Color.White,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        softWrap = false,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                    )
                                }
                            }
                        }
                    }
                    // Left-edge speedometer pill (dark circular badge).
                    Box(
                        modifier = Modifier.align(Alignment.CenterStart).padding(start = 12.dp)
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
                    // Right-side floating buttons (v1.1.0: Layers, Share, Geofence, Commands).
                    Column(
                        modifier = Modifier.align(Alignment.TopEnd).padding(top = 76.dp, end = 12.dp),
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
                            IconButton(onClick = { onOpenGeofences() }) {
                                Icon(Icons.Filled.AddLocation, contentDescription = "Add Geofence")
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
            // Bottom card (map mode): crisp white vehicle card + daily state chart.
            selected?.let { d ->
                val selPos = d.latest
                MapBottomCard(
                    device = d,
                    onNavigate = {
                        if (selPos != null) {
                            val gmm = "google.navigation:q=${selPos.latitude},${selPos.longitude}"
                            val geo = "geo:${selPos.latitude},${selPos.longitude}?q=${selPos.latitude},${selPos.longitude}"
                            runCatching {
                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(gmm)))
                            }.onFailure {
                                runCatching {
                                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(geo)))
                                }
                            }
                        } else {
                            scope.launch { snackbar.showSnackbar("No position to navigate to") }
                        }
                    },
                    onStreetView = {
                        if (selPos != null) {
                            val sv = "google.streetview:cbll=${selPos.latitude},${selPos.longitude}"
                            val geo = "geo:${selPos.latitude},${selPos.longitude}?q=${selPos.latitude},${selPos.longitude}"
                            runCatching {
                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(sv)))
                            }.onFailure {
                                runCatching {
                                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(geo)))
                                }
                            }
                        }
                    },
                    onAddGeofence = onOpenGeofences
                )
                val selState = vehicleStateOf(d)
                val ago = if (selPos != null) timeAgo(selPos.timestamp_ms) else "—"
                DailyStateBarChartCard(
                    totalKm = selPos?.odometer_m?.let { "%.0f".format(it / 1000.0) } ?: "0",
                    runningHours = if (selState == VehicleState.MOVING) 1f else 0.15f,
                    runningLabel = if (selState == VehicleState.MOVING) ago else "00:00",
                    stopHours = if (selState == VehicleState.PARKED) 1f else 0.15f,
                    stopLabel = if (selState == VehicleState.PARKED) ago else "00:00",
                    idleHours = if (selState == VehicleState.IDLE) 1f else 0.15f,
                    idleLabel = if (selState == VehicleState.IDLE) ago else "00:00",
                    inactiveHours = if (selPos == null) 1f else 0.15f,
                    inactiveLabel = if (selPos == null) ago else "00:00"
                )
            }
            if (showCommandSheet && selected != null) {
                DeviceCommandSheet(
                    device = selected!!,
                    onDismiss = { showCommandSheet = false },
                    onSent = { _ -> showCommandSheet = false }
                )
            }
            } else {
            // ---- Fleet overview mode: scrollable vehicle cards + Map View pill.
            if (loading && devices.isEmpty()) {
                LoadingRow("Loading devices…")
            }
            LazyColumn(modifier = Modifier.fillMaxWidth().weight(1f)) {
                items(visibleDevices, key = { it.imei }) { d ->
                    DeviceRow(
                        device = d,
                        isSelected = false,
                        onClick = {
                            vm.select(d)
                            showMapView = true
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
                // v1.1.0: Activity feed removed from Fleet List (Events live
                // in the More tab) so vehicle cards own the screen cleanly.
            }
            // Floating "Map View" pill at the bottom of fleet mode.
            Button(
                onClick = { showMapView = true },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp).height(52.dp),
                shape = MaterialTheme.shapes.medium,
                elevation = androidx.compose.material3.ButtonDefaults.buttonElevation(defaultElevation = 2.dp)
            ) {
                Icon(Icons.Filled.Map, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("Map View", style = MaterialTheme.typography.titleSmall)
            }
            } // else: fleet overview mode
        }
    }
}

/** In-memory reverse-geocode cache keyed by rounded lat/lng (Geocoder, best-effort). */
private val streetNameCache = java.util.concurrent.ConcurrentHashMap<String, String>()
private val streetNameMiss = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

/** Human-readable street/town via Android Geocoder, null when unavailable. */
@Composable
private fun rememberStreetName(lat: Double, lon: Double): String? {
    val context = LocalContext.current
    val key = "%.2f,%.2f".format(lat, lon)
    var name by remember(key) { mutableStateOf(streetNameCache[key]) }
    LaunchedEffect(key) {
        if (!streetNameCache.containsKey(key) && !streetNameMiss.contains(key)) {
            val resolved = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching {
                    if (!android.location.Geocoder.isPresent()) return@runCatching null
                    @Suppress("DEPRECATION")
                    val list = android.location.Geocoder(context).getFromLocation(lat, lon, 1)
                    val a = list?.firstOrNull() ?: return@runCatching null
                    listOfNotNull(a.thoroughfare ?: a.subLocality, a.locality ?: a.subAdminArea)
                        .joinToString(", ").takeIf { it.isNotBlank() }
                }.getOrNull()
            }
            // ConcurrentHashMap forbids null values — track misses separately.
            if (resolved != null) streetNameCache[key] = resolved
            else streetNameMiss.add(key)
            name = resolved
        }
    }
    return name
}

@Composable
private fun DeviceRow(device: Device, isSelected: Boolean, onClick: () -> Unit) {
    // v1.1.0: exact reference card (56.dp speed ring + 6-icon telemetry row).
    val state = vehicleStateOf(device)
    val pos = device.latest
    val (label, color) = when (state) {
        VehicleState.MOVING -> "Running" to FleetGreen
        VehicleState.PARKED -> "Stop" to FleetRed
        VehicleState.IDLE -> "Idle" to FleetAmber
        VehicleState.OFFLINE -> "Offline" to FleetSlate
    }
    val addr = if (pos != null) {
        rememberStreetName(pos.latitude, pos.longitude)
            ?.let { "$it • ${device.imei}" }
            ?: "%.5f, %.5f • %s".format(pos.latitude, pos.longitude, device.imei)
    } else {
        "${device.imei} • No positions yet"
    }
    ReferenceVehicleCard(
        name = device.displayName,
        speedKmh = pos?.speed ?: 0,
        statusLabel = label,
        statusColor = color,
        durationText = if (pos != null) timeAgo(pos.timestamp_ms) else "—",
        addressText = addr,
        gpsOk = (pos?.satellites ?: 0) > 0,
        ignitionOn = pos?.ignition == 1L || (pos?.rpm ?: 0L) > 400L,
        immobilized = pos?.handbrake == 1L || pos?.footbrake == 1L,
        acOrCoolantOk = pos?.coolant_c != null,
        batteryText = pos?.vehicle_battery_mv?.let { "%.1fV".format(it / 1000.0) } ?: "–",
        obdWarning = (pos?.rpm ?: 0L) > 4000L,
        onClick = onClick
    )
}

/** Crisp white bottom card for single-vehicle map mode: driver row, street
 *  address, 3 outlined action pills + daily state chart (rendered by caller). */
@Composable
private fun MapBottomCard(
    device: Device,
    onNavigate: () -> Unit,
    onStreetView: () -> Unit,
    onAddGeofence: () -> Unit
) {
    val pos = device.latest
    val state = vehicleStateOf(device)
    val stateColor = when (state) {
        VehicleState.MOVING -> FleetGreen
        VehicleState.PARKED -> FleetRed
        VehicleState.IDLE -> FleetAmber
        VehicleState.OFFLINE -> FleetSlate
    }
    val street = if (pos != null) rememberStreetName(pos.latitude, pos.longitude) else null
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = 6.dp,
        border = androidx.compose.foundation.BorderStroke(
            1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
        )
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier.size(40.dp).clip(CircleShape).background(stateColor),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Filled.DirectionsCar, null, tint = Color.White, modifier = Modifier.size(22.dp))
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        device.displayName,
                        fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        device.imei,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text(
                    when (state) {
                        VehicleState.MOVING -> "Running"
                        VehicleState.PARKED -> "Stop"
                        VehicleState.IDLE -> "Idle"
                        VehicleState.OFFLINE -> "Offline"
                    },
                    color = stateColor,
                    fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.labelMedium
                )
            }
            Text(
                street ?: pos?.let { "%.5f, %.5f".format(it.latitude, it.longitude) } ?: "No positions yet",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            if (pos != null) {
                Text(
                    "Last updated ${timeAgo(pos.timestamp_ms)} • ${formatDateTime(pos.timestamp_ms)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onNavigate, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Filled.Navigation, null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Navigate", maxLines = 1, softWrap = false)
                }
                OutlinedButton(onClick = onStreetView, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Filled.Place, null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Street View", maxLines = 1, softWrap = false)
                }
                OutlinedButton(onClick = onAddGeofence, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Filled.AddLocation, null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Geofence", maxLines = 1, softWrap = false)
                }
            }
        }
    }
}

@Composable
fun EventRow(event: Event, deviceName: String? = null) {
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
                event.message.ifBlank { eventChipLabel(event.eventType) },
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                "${deviceName?.takeIf { it.isNotBlank() } ?: event.imei} • ${formatDateTime(event.timestamp_ms)} • ${timeAgo(event.timestamp_ms)}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        AssistChip(
            onClick = {},
            label = {
                Text(
                    eventChipLabel(event.eventType),
                    maxLines = 1,
                    softWrap = false
                )
            }
        )
    }
}

/** Clean event-type chip labels (never clipped): Geofence Enter, Idle Start, ... */
private fun eventChipLabel(type: String): String {
    val t = type.lowercase()
    return when {
        t.contains("geofence") && (t.contains("enter") || t.contains("entry")) -> "Geofence Enter"
        t.contains("geofence") && (t.contains("exit") || t.contains("leave")) -> "Geofence Exit"
        t.contains("geofence") -> "Geofence"
        t.contains("idle") && (t.contains("end") || t.contains("stop")) -> "Idle End"
        t.contains("idle") -> "Idle Start"
        t.contains("overspeed") || t.contains("speeding") -> "Overspeed"
        t.contains("offline") -> "Offline"
        t.contains("online") -> "Online"
        t.contains("ignition") && (t.contains("off") || t.contains("0")) -> "Ignition Off"
        t.contains("ignition") -> "Ignition On"
        t.contains("tow") || t.contains("vibration") -> "Tow Alarm"
        t.contains("battery") || t.contains("power") -> "Battery"
        t.contains("command") -> "Command"
        else -> type.replace('_', ' ').trim().take(18).ifBlank { "Event" }
            .replaceFirstChar { c -> c.uppercase() }
    }
}

// Re-export helper so previews stay small.
@Suppress("unused")
private fun distanceFor(points: List<com.trackpulse.app.data.Position>): Double =
    trackDistanceKm(points)

@Suppress("unused")
private fun heatFor(cells: List<HeatCell>): Int = cells.size

private fun instantOf(ms: Long): Instant = Instant.ofEpochMilli(ms)
