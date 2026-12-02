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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.TrendingUp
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
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.trackpulse.app.LocalSession
import com.trackpulse.app.data.CanReport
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
import com.trackpulse.app.ui.fmtDoorsPos
import com.trackpulse.app.ui.fmtFuelPos
import com.trackpulse.app.ui.fmtIgn
import com.trackpulse.app.ui.fmtLightsPos
import com.trackpulse.app.ui.fmtOdoPos
import com.trackpulse.app.ui.fmtVoltPos
import com.trackpulse.app.ui.formatDateTime
import com.trackpulse.app.ui.formatDuration
import com.trackpulse.app.ui.formatKm
import com.trackpulse.app.ui.shareCsv
import com.trackpulse.app.ui.tr
import kotlinx.coroutines.launch

private fun tabLabel(tab: ReportTab): String = when (tab) {
    ReportTab.TRAVEL -> "Travel"
    ReportTab.SUMMARY -> "Summary"
    ReportTab.TRIPS -> "Trips"
    ReportTab.STOPS -> "Stops"
    ReportTab.SPEEDING -> "Speeding"
    ReportTab.IDLE -> "Idle"
    ReportTab.HEATMAP -> "Heatmap"
    ReportTab.DAILY -> "Daily"
    ReportTab.FLEET -> "Fleet"
    ReportTab.CAN -> "CAN"
    ReportTab.GPS -> "GPS Data"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReportsScreen(
    vm: ReportsViewModel = viewModel(factory = ReportsVmFactory),
    onOpenExpenses: (String) -> Unit = {}
) {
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
    val travelFleet by vm.travelFleet.collectAsState()
    val travelDetails by vm.travelDetails.collectAsState()
    val travelLoading by vm.travelLoading.collectAsState()

    LaunchedEffect(serverUrl) { vm.attach(serverUrl) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(tr("rep.title"), fontWeight = FontWeight.Bold) },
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
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                DevicePicker(
                    devices = devices,
                    selected = imei,
                    onSelect = { vm.setImei(it) },
                    modifier = Modifier.weight(1f)
                )
                if (imei != null) {
                    AssistChip(
                        onClick = { imei?.let(onOpenExpenses) },
                        label = { Text("Expenses") }
                    )
                }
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
            // Tabs (CAN included, web parity)
            androidx.compose.foundation.lazy.LazyRow(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items(ReportTab.entries) { t ->
                    FilterChip(
                        selected = tab == t,
                        onClick = { vm.setTab(t) },
                        label = { Text(tabLabel(t)) }
                    )
                }
            }
            if (loading) LoadingRow("Computing report…")
            when (tab) {
                ReportTab.TRAVEL -> TravelPane(
                    fleet = travelFleet,
                    details = travelDetails,
                    loading = travelLoading || loading,
                    fromDays = fromDays,
                    toDays = toDays,
                    onToday = { vm.useToday() },
                    onYesterday = { vm.useYesterday() },
                    onWeek = { vm.useThisWeek() }
                )
                ReportTab.SUMMARY -> SummaryPane(vm.summary.collectAsState().value)
                ReportTab.TRIPS -> TripsPane(vm.trips.collectAsState().value)
                ReportTab.STOPS -> StopsPane(vm.stops.collectAsState().value)
                ReportTab.SPEEDING -> SpeedingPane(vm.speeding.collectAsState().value)
                ReportTab.IDLE -> IdlePane(
                    periods = vm.idle.collectAsState().value,
                    summary = vm.summary.collectAsState().value
                )
                ReportTab.HEATMAP -> HeatPane(vm.heat.collectAsState().value)
                ReportTab.DAILY -> DailyPane(vm.daily.collectAsState().value)
                ReportTab.FLEET -> FleetPane(vm.fleet.collectAsState().value)
                ReportTab.CAN -> CanPane(vm.can.collectAsState().value)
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
        EmptyState(tr("rep.no_summary"), tr("rep.no_summary_hint"))
        return
    }
    // Honest idle label (engine-verified vs legacy, MAF dt clamp + battery
    // clamp live server-side; the app surfaces the distinction).
    val idleHint = when {
        s.idle_count == 0 && s.rpm_points > 0 -> tr("rep.idle_noeng")
        s.idle_count == 0 -> tr("rep.idle_none")
        s.idle_rpm_points > 0 -> "${formatDuration(s.idle_secs)} • ${tr("rep.idle_verified")}"
        else -> "${formatDuration(s.idle_secs)} • ${tr("rep.idle_legacy")}"
    }
    val fuelLine = if (s.fuel_maf_l != null) {
        val per100 = s.fuel_maf_per100km?.let { "%.1f L/100km".format(it) } ?: "—"
        "MAF %.1f L (%s)".format(s.fuel_maf_l, per100)
    } else if (s.fuel_used_l != null) {
        "%.2f L (%s)".format(s.fuel_used_l, tr("rep.fuel_level"))
    } else "—"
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
                    Text("Idle: ${s.idle_count} ($idleHint)")
                    Text("${tr("rep.fuel_maf")}: $fuelLine")
                    s.max_rpm?.let { Text("RPM max $it • avg ${s.avg_rpm?.let { "%.0f".format(it) } ?: "—"} • points ${s.rpm_points}") }
                        ?: Text("RPM: — (no CAN)")
                    if (s.max_coolant_c != null || s.max_rail_bar != null) {
                        Text("Engine: ${s.max_coolant_c?.let { "$it °C" } ?: "—"} • ${s.max_rail_bar?.let { "$it bar" } ?: "—"}")
                    }
                    if (s.batt_min_mv != null && s.batt_max_mv != null) {
                        // Battery clamp (7–16.5V) applied server-side; show V.
                        Text("Battery: %.1f V → %.1f V".format(s.batt_min_mv / 1000.0, s.batt_max_mv / 1000.0))
                    }
                    s.peak_map_kpa?.let { Text("Boost peak: $it kPa") }
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun TripsPane(trips: List<Trip>) {
    if (trips.isEmpty()) {
        EmptyState(tr("rep.no_trips"), tr("rep.no_trips_hint"))
        return
    }
    // 7-day distance rollup from the loaded trips (no extra API call).
    val weekly = remember(trips) {
        val zone = java.time.ZoneId.systemDefault()
        trips.groupBy { t ->
            java.time.Instant.ofEpochMilli(t.start_ms).atZone(zone).toLocalDate()
        }.toSortedMap()
            .map { (d, ts) ->
                d.format(java.time.format.DateTimeFormatter.ofPattern("MMM d")) to
                    ts.sumOf { it.distance_km }
            }.takeLast(7)
    }
    LazyColumn(modifier = Modifier.fillMaxSize()) {
        if (weekly.isNotEmpty()) {
            item(key = "trips-weekly") {
                WeeklyDistanceBarChart(entries = weekly)
            }
        }
        items(trips) { t ->
            Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
                Column(Modifier.padding(12.dp)) {
                    Text(
                        "${formatDateTime(t.start_ms)} → ${formatDateTime(t.end_ms)}",
                        fontWeight = FontWeight.SemiBold
                    )
                    Text("${formatKm(t.distance_km)} • ${formatDuration(t.duration_secs)} • avg %.1f km/h • max %d km/h".format(t.avg_speed_kmh, t.max_speed_kmh))
                    // Geofence-resolved From → To (web parity: place names).
                    val from = t.start_place?.takeIf { it.isNotBlank() } ?: "%.4f,%.4f".format(t.start_lat, t.start_lon)
                    val to = t.end_place?.takeIf { it.isNotBlank() } ?: "%.4f,%.4f".format(t.end_lat, t.end_lon)
                    Text("$from → $to • ${t.points} pts", style = MaterialTheme.typography.labelSmall)
                    // MAF fuel + engine columns (None without CAN).
                    val canBits = buildList {
                        t.est_fuel_l?.let { add("⛽ %.2f L".format(it)) }
                        t.avg_rpm?.let { add("%.0f rpm".format(it)) }
                        t.max_coolant_c?.let { add("$it °C") }
                    }
                    if (canBits.isNotEmpty()) {
                        Text(canBits.joinToString(" • "), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    }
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
private fun IdlePane(periods: List<IdlePeriod>, summary: FleetSummary?) {
    if (periods.isEmpty()) {
        val hint = if (summary?.rpm_points ?: 0 > 0) tr("rep.idle_noeng") else tr("rep.idle_none")
        EmptyState("No idle periods", "Engine-on stationary periods appear here. ($hint)")
        return
    }
    val verified = (summary?.idle_rpm_points ?: 0) > 0
    LazyColumn(modifier = Modifier.fillMaxSize()) {
        item {
            Text(
                if (verified) tr("rep.idle_verified") else tr("rep.idle_legacy"),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
            )
        }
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
private fun CanPane(report: CanReport?) {
    val cov = report?.coverage
    if (cov == null || (cov.points == 0)) {
        EmptyState(tr("rep.no_can"), tr("rep.no_can_hint"))
        return
    }
    LazyColumn(modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
        item {
            Card(modifier = Modifier.fillMaxWidth(), elevation = CardDefaults.cardElevation(1.dp)) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Coverage %.1f%% (%d/%d points)".format(cov.coverage_pct, cov.can_points, cov.points), fontWeight = FontWeight.Bold)
                    cov.eco_pct?.let { Text("ECO %.1f%% of CAN time".format(it)) }
                    Text("RPM <1500 %.1f%% • 1500–2500 %.1f%% • 2500–3500 %.1f%% • >3500 %.1f%%".format(
                        cov.bands.lt1500_pct, cov.bands.b1500_2500_pct, cov.bands.b2500_3500_pct, cov.bands.gt3500_pct
                    ), style = MaterialTheme.typography.bodySmall)
                    Text("Hard brakes ${cov.hard_brakes} • unbuckled ${formatKm(cov.unbuckled_km)} • door-ajar ${cov.door_ajar_alerts}",
                        style = MaterialTheme.typography.bodySmall)
                }
            }
            Spacer(Modifier.height(8.dp))
        }
        val trips = report.trips
        if (trips.isEmpty()) {
            item { Text("No CAN trips in range.", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(4.dp)) }
        } else {
            items(trips) { t ->
                Card(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                    Column(Modifier.padding(12.dp)) {
                        Text("#${t.trip_no} ${formatDateTime(t.start_ms)} → ${formatDateTime(t.end_ms)}", fontWeight = FontWeight.SemiBold)
                        val bits = buildList {
                            t.est_fuel_l?.let { add("%.2f L".format(it)) }
                            t.avg_rpm?.let { add("avg %.0f rpm".format(it)) }
                            t.max_rpm?.let { add("max $it") }
                            t.max_coolant_c?.let { add("$it °C") }
                            t.max_rail_bar?.let { add("$it bar") }
                            t.eco_pct?.let { add("ECO %.1f%%".format(it)) }
                            add("HB ${t.hard_brakes}")
                        }
                        Text(bits.joinToString(" • "), style = MaterialTheme.typography.bodySmall)
                    }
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
                        "${formatDateTime(p.timestamp_ms)} • ${p.speed} km/h • ${fmtIgn(p)}",
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        "%.5f, %.5f • alt %d • sats %d".format(p.latitude, p.longitude, p.altitude, p.satellites),
                        style = MaterialTheme.typography.labelSmall
                    )
                    // CAN/I-O columns (GPS Data tab parity with tracks CSV).
                    val canBits = buildList {
                        p.rpm?.let { add("$it rpm") }
                        p.coolant_c?.let { add("$it°C") }
                        p.tps_pct?.let { add("thr %.0f%%".format(it)) }
                        p.spd_can?.let { add("CAN %.0f".format(it)) }
                        p.odo_can_km?.let { add(fmtOdoPos(p)) }
                        if (p.handbrake != null || p.footbrake != null) {
                            add("HB ${p.handbrake ?: "–"}/FB ${p.footbrake ?: "–"}")
                        }
                        add(fmtVoltPos(p))
                        add(fmtFuelPos(p))
                    }
                    if (canBits.isNotEmpty()) {
                        Text(canBits.joinToString(" • "), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    val doors = fmtDoorsPos(p)
                    if (doors != "–" && doors != "Shut") {
                        Text("Doors $doors • ${fmtLightsPos(p)}", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
    }
}

// --- Travel Summary (fleet-wide per-vehicle cards) ---------------------------

@Composable
private fun TravelPane(
    fleet: List<FleetRow>,
    details: Map<String, FleetSummary>,
    loading: Boolean,
    fromDays: String,
    toDays: String,
    onToday: () -> Unit,
    onYesterday: () -> Unit,
    onWeek: () -> Unit
) {
    var query by remember { mutableStateOf("") }
    val rangeSecs = remember(fromDays, toDays) {
        val f = fromDays.toLongOrNull()
        val t = toDays.toLongOrNull()
        if (f != null && t != null && f >= t) (f - t + 1) * 86400L else 7 * 86400L
    }
    Column(Modifier.fillMaxSize()) {
        // Date selector bar: quick chips + search.
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            FilterChip(selected = false, onClick = onToday, label = { Text("Today") })
            FilterChip(selected = false, onClick = onYesterday, label = { Text("Yesterday") })
            FilterChip(selected = false, onClick = onWeek, label = { Text("This Week") })
        }
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            label = { Text("Search vehicles") },
            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)
        )
        if (loading && fleet.isEmpty()) {
            LoadingRow("Loading travel summary…")
            return
        }
        val q = query.trim().lowercase()
        val filtered = if (q.isBlank()) fleet else fleet.filter {
            (it.name?.lowercase()?.contains(q) == true) || it.imei.lowercase().contains(q)
        }
        if (filtered.isEmpty()) {
            EmptyState("No travel data", "No vehicles match this range.")
            return
        }
        LazyColumn(modifier = Modifier.fillMaxSize()) {
            items(filtered, key = { it.imei }) { row ->
                TravelVehicleCard(
                    row = row,
                    summary = details[row.imei],
                    rangeSecs = rangeSecs
                )
            }
        }
    }
}

@Composable
private fun TravelVehicleCard(row: FleetRow, summary: FleetSummary?, rangeSecs: Long) {
    var expanded by remember { mutableStateOf(true) }
    val name = row.name?.takeIf { it.isNotBlank() } ?: row.imei
    val distanceKm = summary?.distance_km ?: row.distance_km
    val running = summary?.driving_secs ?: row.driving_secs
    val idle = summary?.idle_secs ?: 0L
    val stoppedTotal = summary?.stopped_secs ?: 0L
    // stopped_secs includes idle server-side; split stop vs idle for display.
    val stop = (stoppedTotal - idle).coerceAtLeast(0L)
    val inactive = (rangeSecs - running - stop - idle).coerceAtLeast(0L)
    val total4 = (running + stop + idle + inactive).coerceAtLeast(1L)
    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
        elevation = CardDefaults.cardElevation(1.dp)
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            // Soft blue header pill.
            Row(
                modifier = Modifier.fillMaxWidth()
                    .background(Color(0xFFDBEAFE), shape = RoundedCornerShape(8.dp))
                    .clickable { expanded = !expanded }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Filled.DirectionsCar, contentDescription = null, tint = Color(0xFF1D4ED8))
                Spacer(Modifier.width(8.dp))
                Text(
                    name,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF1E3A8A),
                    modifier = Modifier.weight(1f)
                )
                Text(
                    "${"%.2f".format(distanceKm)} km >",
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF1D4ED8)
                )
                Icon(
                    if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                    contentDescription = null,
                    tint = Color(0xFF1D4ED8)
                )
            }
            Text(row.imei, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            // 4-column segmented progress bars.
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                TravelSplit(
                    label = "Running",
                    secs = running,
                    frac = running.toFloat() / total4,
                    color = Color(0xFF22C55E),
                    modifier = Modifier.weight(1f)
                )
                TravelSplit(
                    label = "Stop",
                    secs = stop,
                    frac = stop.toFloat() / total4,
                    color = Color(0xFFEF4444),
                    modifier = Modifier.weight(1f)
                )
                TravelSplit(
                    label = "Idle",
                    secs = idle,
                    frac = idle.toFloat() / total4,
                    color = Color(0xFFF59E0B),
                    modifier = Modifier.weight(1f)
                )
                TravelSplit(
                    label = "Inactive",
                    secs = inactive,
                    frac = inactive.toFloat() / total4,
                    color = Color(0xFF64748B),
                    modifier = Modifier.weight(1f)
                )
            }
            // Speed row.
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Speed, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(4.dp))
                    Text(
                        "Avg. ${"%.0f".format(summary?.avg_moving_speed_kmh ?: 0.0)} km/h",
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.TrendingUp, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(4.dp))
                    Text(
                        "Max. ${summary?.max_speed_kmh ?: row.max_speed_kmh} km/h",
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }
            if (expanded && summary != null) {
                Text(
                    "Trips ${summary.trips_count} • Stops ${summary.stops_count} • Driving ${formatDuration(summary.driving_secs)}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun TravelSplit(
    label: String,
    secs: Long,
    frac: Float,
    color: Color,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        LinearProgressIndicator(
            progress = { frac.coerceIn(0f, 1f) },
            color = color,
            trackColor = color.copy(alpha = 0.2f),
            modifier = Modifier.fillMaxWidth().height(6.dp)
        )
        Text(
            formatDuration(secs),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Medium
        )
    }
}
