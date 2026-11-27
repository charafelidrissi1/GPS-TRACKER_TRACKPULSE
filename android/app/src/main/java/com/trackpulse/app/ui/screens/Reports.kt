package com.trackpulse.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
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
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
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
import androidx.lifecycle.viewmodel.compose.viewModel
import com.trackpulse.app.LocalSession
import com.trackpulse.app.data.DailyRow
import com.trackpulse.app.data.Device
import com.trackpulse.app.data.FleetRow
import com.trackpulse.app.data.FleetSummary
import com.trackpulse.app.data.HeatCell
import com.trackpulse.app.data.IdlePeriod
import com.trackpulse.app.data.Position
import com.trackpulse.app.data.SpeedSegment
import com.trackpulse.app.data.Stop
import com.trackpulse.app.data.Trip
import com.trackpulse.app.ui.EmptyState
import com.trackpulse.app.ui.ErrorBar
import com.trackpulse.app.ui.LoadingRow
import com.trackpulse.app.ui.csvFileName
import com.trackpulse.app.ui.formatDateTime
import com.trackpulse.app.ui.formatDuration
import com.trackpulse.app.ui.formatKm
import com.trackpulse.app.ui.shareCsv
import kotlinx.coroutines.launch
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReportsScreen(vm: ReportsViewModel = viewModel(factory = ReportsVmFactory)) {
    val session = LocalSession.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val serverUrl by session.serverUrl.collectAsState()

    val devices by vm.devices.collectAsState()
    val imei by vm.imei.collectAsState()
    val tab by vm.tab.collectAsState()
    val loading by vm.loading.collectAsState()
    val error by vm.error.collectAsState()
    val fromDays by vm.fromDays.collectAsState()
    val toDays by vm.toDays.collectAsState()

    LaunchedEffect(serverUrl) { vm.attach(serverUrl) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Fleet reports", fontWeight = FontWeight.Bold) },
                actions = {
                    IconButton(onClick = { vm.reload() }) {
                        Icon(Icons.Filled.Refresh, contentDescription = "Reload")
                    }
                    IconButton(onClick = {
                        scope.launch {
                            val bytes = vm.exportCsv()
                            if (bytes != null) {
                                shareCsv(context, csvFileName("trackpulse-${tab.name.lowercase()}", imei), bytes)
                            }
                        }
                    }) {
                        Icon(Icons.Filled.Share, contentDescription = "Export CSV")
                    }
                }
            )
        }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (error != null) {
                ErrorBar(error!!, onRetry = { vm.reload() }, onDismiss = { vm.clearError() })
            }
            // Device + range pickers
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                DevicePicker(
                    devices = devices,
                    selected = imei,
                    onSelect = { vm.setImei(it) },
                    modifier = Modifier.weight(1f)
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                RangeField("From (days ago)", fromDays, { vm.setFromDays(it) }, Modifier.weight(1f))
                RangeField("To (days ago)", toDays, { vm.setToDays(it) }, Modifier.weight(1f))
                androidx.compose.material3.AssistChip(
                    onClick = { vm.useLast24h() },
                    label = { Text("24h") }
                )
                androidx.compose.material3.AssistChip(
                    onClick = { vm.useLast7d() },
                    label = { Text("7d") }
                )
            }
            // Tabs
            androidx.compose.foundation.lazy.LazyRow(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items(ReportTab.entries) { t ->
                    FilterChip(
                        selected = tab == t,
                        onClick = { vm.setTab(t) },
                        label = { Text(t.label) }
                    )
                }
            }
            if (loading) LoadingRow("Computing report…")
            when (tab) {
                ReportTab.SUMMARY -> SummaryPane(vm.summary.collectAsState().value)
                ReportTab.TRIPS -> TripsPane(vm.trips.collectAsState().value)
                ReportTab.STOPS -> StopsPane(vm.stops.collectAsState().value)
                ReportTab.SPEEDING -> SpeedingPane(vm.speeding.collectAsState().value)
                ReportTab.IDLE -> IdlePane(vm.idle.collectAsState().value)
                ReportTab.HEATMAP -> HeatPane(vm.heat.collectAsState().value)
                ReportTab.DAILY -> DailyPane(vm.daily.collectAsState().value)
                ReportTab.FLEET -> FleetPane(vm.fleet.collectAsState().value)
                ReportTab.GPS -> GpsPane(
                    positions = vm.positions.collectAsState().value,
                    onExport = {
                        scope.launch {
                            val bytes = vm.exportCsv()
                            if (bytes != null) {
                                shareCsv(context, csvFileName("trackpulse-gps", imei), bytes)
                            }
                        }
                    }
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DevicePicker(
    devices: List<Device>,
    selected: String?,
    onSelect: (String?) -> Unit,
    modifier: Modifier = Modifier
) {
    var expanded by remember { mutableStateOf(false) }
    val label = devices.find { it.imei == selected }?.displayName ?: "Select device"
    ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = !expanded }, modifier = modifier) {
        OutlinedTextField(
            value = label, onValueChange = {},
            readOnly = true, label = { Text("Device") },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
            modifier = Modifier.menuAnchor(MenuAnchorType.PrimaryNotEditable).fillMaxWidth()
        )
        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            devices.forEach { d ->
                DropdownMenuItem(
                    text = { Text("${d.displayName} ${if (d.online) "• online" else ""}") },
                    onClick = { onSelect(d.imei); expanded = false }
                )
            }
        }
    }
}

@Composable
private fun RangeField(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    OutlinedTextField(
        value = value, onValueChange = onChange,
        label = { Text(label) }, singleLine = true,
        modifier = modifier
    )
}

@Composable
private fun SummaryPane(s: FleetSummary?) {
    if (s == null) {
        EmptyState("No summary", "Pick a device and range, then reload.")
        return
    }
    LazyColumn(modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
        item {
            Card(modifier = Modifier.fillMaxWidth(), elevation = CardDefaults.cardElevation(1.dp)) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(s.imei, fontWeight = FontWeight.Bold)
                    Text("Points: ${s.points} • Trips: ${s.trips_count} • Stops: ${s.stops_count}")
                    Text("Distance: ${formatKm(s.distance_km)}")
                    s.odometer_km?.let { Text("Odometer: ${formatKm(it)}") }
                    Text("Driving: ${formatDuration(s.driving_secs)} • Stopped: ${formatDuration(s.stopped_secs)}")
                    Text("Max: ${s.max_speed_kmh} km/h • Avg moving: %.1f km/h".format(s.avg_moving_speed_kmh))
                    Text("Overspeed (>${s.overspeed_threshold_kmh}): ${s.overspeed_count} • Segments: ${s.speeding_segments}")
                    Text("Idle: ${s.idle_count} (${formatDuration(s.idle_secs)})")
                    s.fuel_used_l?.let { Text("Fuel used: %.2f L".format(it)) }
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun TripsPane(trips: List<Trip>) {
    if (trips.isEmpty()) {
        EmptyState("No trips", "Movement between stops/gaps appears here.")
        return
    }
    LazyColumn(modifier = Modifier.fillMaxSize()) {
        items(trips) { t ->
            Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
                Column(Modifier.padding(12.dp)) {
                    Text(
                        "${formatDateTime(t.start_ms)} → ${formatDateTime(t.end_ms)}",
                        fontWeight = FontWeight.SemiBold
                    )
                    Text("${formatKm(t.distance_km)} • ${formatDuration(t.duration_secs)} • avg %.1f km/h • max %d km/h".format(t.avg_speed_kmh, t.max_speed_kmh))
                    Text(
                        "(%.4f, %.4f) → (%.4f, %.4f) • %d pts".format(t.start_lat, t.start_lon, t.end_lat, t.end_lon, t.points),
                        style = MaterialTheme.typography.labelSmall
                    )
                }
            }
        }
    }
}

@Composable
private fun StopsPane(stops: List<Stop>) {
    if (stops.isEmpty()) {
        EmptyState("No stops", "Stops ≥5 min appear here.")
        return
    }
    LazyColumn(modifier = Modifier.fillMaxSize()) {
        items(stops) { s ->
            Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
                Column(Modifier.padding(12.dp)) {
                    Text(
                        "${formatDateTime(s.start_ms)} → ${formatDateTime(s.end_ms)} (${formatDuration(s.duration_secs)})",
                        fontWeight = FontWeight.SemiBold
                    )
                    Text("%.6f, %.6f • %d pts".format(s.latitude, s.longitude, s.points))
                }
            }
        }
    }
}

@Composable
private fun SpeedingPane(segments: List<SpeedSegment>) {
    if (segments.isEmpty()) {
        EmptyState("No speeding", "Continuous runs over the limit appear here.")
        return
    }
    LazyColumn(modifier = Modifier.fillMaxSize()) {
        items(segments) { s ->
            Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
                Column(Modifier.padding(12.dp)) {
                    Text(
                        "${formatDateTime(s.start_ms)} • max ${s.max_speed_kmh} km/h",
                        fontWeight = FontWeight.SemiBold
                    )
                    Text("${formatKm(s.distance_km)} • ${formatDuration(s.duration_secs)} • avg %.1f km/h • %d pts".format(s.avg_speed_kmh, s.points))
                }
            }
        }
    }
}

@Composable
private fun IdlePane(periods: List<IdlePeriod>) {
    if (periods.isEmpty()) {
        EmptyState("No idle periods", "Engine-on stationary periods appear here.")
        return
    }
    LazyColumn(modifier = Modifier.fillMaxSize()) {
        items(periods) { p ->
            Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
                Column(Modifier.padding(12.dp)) {
                    Text(
                        "${formatDateTime(p.start_ms)} • ${formatDuration(p.duration_secs)}",
                        fontWeight = FontWeight.SemiBold
                    )
                    Text("%.6f, %.6f • %d pts".format(p.latitude, p.longitude, p.points))
                }
            }
        }
    }
}

@Composable
private fun HeatPane(cells: List<HeatCell>) {
    if (cells.isEmpty()) {
        EmptyState("No hotspots", "Speeding/all clusters appear here.")
        return
    }
    LazyColumn(modifier = Modifier.fillMaxSize()) {
        items(cells.take(200)) { c ->
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("%.4f, %.4f".format(c.lat, c.lon), fontWeight = FontWeight.Medium)
                Text("${c.count}× • max ${c.max_speed_kmh} • avg %.0f".format(c.avg_speed_kmh))
            }
        }
    }
}

@Composable
private fun DailyPane(rows: List<DailyRow>) {
    if (rows.isEmpty()) {
        EmptyState("No daily data", "Per-day rollups appear here.")
        return
    }
    LazyColumn(modifier = Modifier.fillMaxSize()) {
        items(rows) { r ->
            Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
                Column(Modifier.padding(12.dp)) {
                    Text(r.date, fontWeight = FontWeight.Bold)
                    Text("${formatKm(r.distance_km)} • ${r.points} pts • ${r.trips} trips • ${r.stops} stops")
                    Text("Driving ${formatDuration(r.driving_secs)} • max ${r.max_speed_kmh} km/h • overspeed ${r.overspeed_count} • idle ${r.idle_count}")
                }
            }
        }
    }
}

@Composable
private fun FleetPane(rows: List<FleetRow>) {
    if (rows.isEmpty()) {
        EmptyState("No fleet data", "All-devices comparison appears here.")
        return
    }
    LazyColumn(modifier = Modifier.fillMaxSize()) {
        items(rows) { r ->
            Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
                Column(Modifier.padding(12.dp)) {
                    Text(r.name?.takeIf { it.isNotBlank() } ?: r.imei, fontWeight = FontWeight.Bold)
                    Text(r.imei, style = MaterialTheme.typography.labelSmall)
                    Text("${formatKm(r.distance_km)} • ${formatDuration(r.driving_secs)} • ${r.trips} trips • ${r.stops} stops")
                    Text("Max ${r.max_speed_kmh} km/h • overspeed ${r.overspeed_count} • idle ${r.idle_count}")
                }
            }
        }
    }
}

@Composable
private fun GpsPane(positions: List<Position>, onExport: () -> Unit) {
    if (positions.isEmpty()) {
        EmptyState("No GPS data", "Latest telemetry rows appear here.")
        return
    }
    Column(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            AssistChip(onClick = {}, label = { Text("${positions.size} points") })
            Button(onClick = onExport) {
                Icon(Icons.Filled.Share, contentDescription = null)
                Spacer(Modifier.padding(2.dp))
                Text("CSV")
            }
        }
        LazyColumn(modifier = Modifier.fillMaxSize()) {
            items(positions.take(500)) { p ->
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
                    Text(
                        "${formatDateTime(p.timestamp_ms)} • ${p.speed} km/h",
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        "%.5f, %.5f • alt %d • sats %d".format(p.latitude, p.longitude, p.altitude, p.satellites),
                        style = MaterialTheme.typography.labelSmall
                    )
                }
            }
        }
    }
}
