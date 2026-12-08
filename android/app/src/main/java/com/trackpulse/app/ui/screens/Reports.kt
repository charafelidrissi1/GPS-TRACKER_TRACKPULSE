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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Refresh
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
import com.trackpulse.app.ui.formatTime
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
    val timelinePoints by vm.timelinePoints.collectAsState()
    val timelineLoading by vm.timelineLoading.collectAsState()

    LaunchedEffect(serverUrl) { vm.attach(serverUrl) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(tr("rep.title"), fontWeight = FontWeight.Bold) },
                colors = androidx.compose.material3.TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                ),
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
            // Device + range pickers (hidden on Travel: it has its own single clean row).
            if (tab != ReportTab.TRAVEL) {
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
            }
            // Tabs (CAN included, web parity)
            androidx.compose.foundation.lazy.LazyRow(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items(ReportTab.entries) { t ->
                    FilterChip(
                        selected = tab == t,
                        onClick = { vm.setTab(t) },
                        label = { Text(tabLabel(t)) },
                        leadingIcon = if (tab == t) {
                            { Icon(Icons.Filled.DirectionsCar, contentDescription = null, modifier = Modifier.size(16.dp)) }
                        } else null,
                        colors = androidx.compose.material3.FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer
                        ),
                        border = androidx.compose.material3.FilterChipDefaults.filterChipBorder(
                            enabled = true,
                            selected = tab == t,
                            borderColor = MaterialTheme.colorScheme.outlineVariant,
                            selectedBorderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)
                        )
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
                    setFromDays = { vm.setFromDays(it) },
                    setToDays = { vm.setToDays(it) },
                    onToday = { vm.useToday() },
                    onYesterday = { vm.useYesterday() },
                    onWeek = { vm.useThisWeek() },
                    timelinePoints = timelinePoints,
                    timelineLoading = timelineLoading,
                    onLoadTimeline = { vm.loadTimeline(it) },
                    onOpenExpenses = onOpenExpenses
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
            shape = MaterialTheme.shapes.medium,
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
        shape = MaterialTheme.shapes.medium,
        modifier = modifier
    )
}

/** Unified bordered report card (theme-aware in Light/Dark/Ocean). */
@Composable
private fun ReportCard(content: @Composable () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(1.dp),
        border = androidx.compose.foundation.BorderStroke(
            1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
        )
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            content()
        }
    }
}

@Composable
private fun MetricRow(label: String, value: String, highlight: Boolean = false) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            color = if (highlight) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
        )
    }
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
    LazyColumn(modifier = Modifier.fillMaxSize()) {
        item {
            ReportCard {
                Text(s.imei, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleSmall)
                Text(
                    "${s.points} pts • ${s.trips_count} trips • ${s.stops_count} stops",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                androidx.compose.material3.HorizontalDivider(
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
                )
                MetricRow("Distance", formatKm(s.distance_km), highlight = true)
                s.odometer_km?.let { MetricRow("Odometer", formatKm(it)) }
                MetricRow("Driving", formatDuration(s.driving_secs))
                MetricRow("Stopped", formatDuration(s.stopped_secs))
                MetricRow("Max / Avg", "${s.max_speed_kmh} km/h / %.1f km/h".format(s.avg_moving_speed_kmh))
                MetricRow("Overspeed (>${s.overspeed_threshold_kmh})", "${s.overspeed_count} • ${s.speeding_segments} segs")
                MetricRow("Idle", "${s.idle_count} ($idleHint)")
                androidx.compose.material3.Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            tr("rep.fuel_maf"),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        Text(
                            fuelLine,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                }
                s.max_rpm?.let { MetricRow("RPM", "max $it • avg ${s.avg_rpm?.let { "%.0f".format(it) } ?: "—"} • ${s.rpm_points} pts") }
                    ?: MetricRow("RPM", "— (no CAN)")
                if (s.max_coolant_c != null || s.max_rail_bar != null) {
                    MetricRow("Engine", "${s.max_coolant_c?.let { "$it °C" } ?: "—"} • ${s.max_rail_bar?.let { "$it bar" } ?: "—"}")
                }
                if (s.batt_min_mv != null && s.batt_max_mv != null) {
                    // Battery clamp (7–16.5V) applied server-side; show V.
                    MetricRow("Battery", "%.1f V → %.1f V".format(s.batt_min_mv / 1000.0, s.batt_max_mv / 1000.0))
                }
                s.peak_map_kpa?.let { MetricRow("Boost peak", "$it kPa") }
            }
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
            val secs = t.duration_secs
            ReferenceTimelineTripCard(
                timeRange = "${formatTime(t.start_ms)} - ${formatTime(t.end_ms)}",
                durationText = "%02d:%02d hrs".format(secs / 3600, (secs % 3600) / 60),
                startAddress = t.start_place?.takeIf { it.isNotBlank() }
                    ?: "%.5f, %.5f".format(t.start_lat, t.start_lon),
                endAddress = t.end_place?.takeIf { it.isNotBlank() }
                    ?: "%.5f, %.5f".format(t.end_lat, t.end_lon),
                avgSpeed = t.avg_speed_kmh.toInt(),
                maxSpeed = t.max_speed_kmh,
                alertCount = 0,
                onJumpMap = {}
            )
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
            ReportCard {
                Text(
                    "${formatDateTime(s.start_ms)} → ${formatTime(s.end_ms)}",
                    fontWeight = FontWeight.SemiBold,
                    style = MaterialTheme.typography.titleSmall
                )
                MetricRow("Duration", formatDuration(s.duration_secs), highlight = true)
                MetricRow("Position", "%.5f, %.5f".format(s.latitude, s.longitude))
                MetricRow("Fixes", "${s.points} pts")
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
            ReportCard {
                Text(
                    "${formatDateTime(s.start_ms)} • max ${s.max_speed_kmh} km/h",
                    fontWeight = FontWeight.SemiBold,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.error
                )
                MetricRow("Distance", formatKm(s.distance_km), highlight = true)
                MetricRow("Duration", formatDuration(s.duration_secs))
                MetricRow("Avg speed", "%.1f km/h".format(s.avg_speed_kmh))
                MetricRow("Fixes", "${s.points} pts")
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
            androidx.compose.material3.Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)
            ) {
                Text(
                    if (verified) tr("rep.idle_verified") else tr("rep.idle_legacy"),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                )
            }
        }
        items(periods) { p ->
            ReportCard {
                Text(
                    "${formatDateTime(p.start_ms)} • ${formatDuration(p.duration_secs)}",
                    fontWeight = FontWeight.SemiBold,
                    style = MaterialTheme.typography.titleSmall
                )
                MetricRow("Position", "%.5f, %.5f".format(p.latitude, p.longitude))
                MetricRow("Fixes", "${p.points} pts")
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
            ReportCard {
                MetricRow(
                    "%.4f, %.4f".format(c.lat, c.lon),
                    "${c.count}× • max ${c.max_speed_kmh}",
                    highlight = true
                )
                Text(
                    "avg %.0f km/h".format(c.avg_speed_kmh),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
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
            ReportCard {
                Text(r.date, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleSmall)
                MetricRow("Distance", formatKm(r.distance_km), highlight = true)
                MetricRow("Activity", "${r.points} pts • ${r.trips} trips • ${r.stops} stops")
                MetricRow("Driving", "${formatDuration(r.driving_secs)} • max ${r.max_speed_kmh} km/h")
                MetricRow("Alerts", "overspeed ${r.overspeed_count} • idle ${r.idle_count}")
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
            ReportCard {
                Text(
                    r.name?.takeIf { it.isNotBlank() } ?: r.imei,
                    fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.titleSmall
                )
                Text(
                    r.imei,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                MetricRow("Distance", formatKm(r.distance_km), highlight = true)
                MetricRow("Driving", "${formatDuration(r.driving_secs)} • ${r.trips} trips • ${r.stops} stops")
                MetricRow("Alerts", "max ${r.max_speed_kmh} km/h • overspeed ${r.overspeed_count} • idle ${r.idle_count}")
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
            ReportCard {
                Text(
                    "Coverage %.1f%% (%d/%d points)".format(cov.coverage_pct, cov.can_points, cov.points),
                    fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.titleSmall
                )
                cov.eco_pct?.let { MetricRow("ECO", "%.1f%% of CAN time".format(it), highlight = true) }
                Text(
                    "RPM <1500 %.1f%% • 1500–2500 %.1f%% • 2500–3500 %.1f%% • >3500 %.1f%%".format(
                        cov.bands.lt1500_pct, cov.bands.b1500_2500_pct, cov.bands.b2500_3500_pct, cov.bands.gt3500_pct
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                MetricRow(
                    "Safety",
                    "HB ${cov.hard_brakes} • unbuckled ${formatKm(cov.unbuckled_km)} • doors ${cov.door_ajar_alerts}"
                )
            }
            Spacer(Modifier.height(4.dp))
        }
        val trips = report.trips
        if (trips.isEmpty()) {
            item { Text("No CAN trips in range.", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(4.dp)) }
        } else {
            items(trips) { t ->
                ReportCard {
                    Text(
                        "#${t.trip_no} ${formatDateTime(t.start_ms)} → ${formatTime(t.end_ms)}",
                        fontWeight = FontWeight.SemiBold,
                        style = MaterialTheme.typography.titleSmall
                    )
                    val bits = buildList {
                        t.est_fuel_l?.let { add("%.2f L".format(it)) }
                        t.avg_rpm?.let { add("avg %.0f rpm".format(it)) }
                        t.max_rpm?.let { add("max $it") }
                        t.max_coolant_c?.let { add("$it °C") }
                        t.max_rail_bar?.let { add("$it bar") }
                        t.eco_pct?.let { add("ECO %.1f%%".format(it)) }
                        add("HB ${t.hard_brakes}")
                    }
                    Text(
                        bits.joinToString(" • "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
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
                ReportCard {
                    Text(
                        "${formatDateTime(p.timestamp_ms)} • ${p.speed} km/h • ${fmtIgn(p)}",
                        fontWeight = FontWeight.Medium,
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Text(
                        "%.5f, %.5f • alt %d • sats %d".format(p.latitude, p.longitude, p.altitude, p.satellites),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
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
@OptIn(ExperimentalMaterial3Api::class)
private fun TravelPane(
    fleet: List<FleetRow>,
    details: Map<String, FleetSummary>,
    loading: Boolean,
    fromDays: String,
    toDays: String,
    setFromDays: (String) -> Unit,
    setToDays: (String) -> Unit,
    onToday: () -> Unit,
    onYesterday: () -> Unit,
    onWeek: () -> Unit,
    timelinePoints: List<Position>,
    timelineLoading: Boolean,
    onLoadTimeline: (String) -> Unit,
    onOpenExpenses: (String) -> Unit = {}
) {
    var rangeMenu by remember { mutableStateOf(false) }
    var showCustom by remember { mutableStateOf(false) }
    var expandedImei by remember { mutableStateOf<String?>(null) }
    var timelineFilter by remember(expandedImei) { mutableStateOf(0) }
    LaunchedEffect(expandedImei) {
        expandedImei?.let { onLoadTimeline(it) }
    }
    // Label reflects the active VM range (useToday=1/0, useYesterday=2/1, useThisWeek=7/0).
    val rangeLabel = when {
        fromDays == "1" && toDays == "0" -> "Today"
        fromDays == "2" && toDays == "1" -> "Yesterday"
        fromDays == "7" && toDays == "0" -> "This Week"
        else -> "Custom"
    }
    val rangeSecs = remember(fromDays, toDays) {
        val f = fromDays.toLongOrNull()
        val t = toDays.toLongOrNull()
        if (f != null && t != null && f >= t) (f - t + 1) * 86400L else 7 * 86400L
    }
    Column(Modifier.fillMaxSize()) {
        // Single clean top row: range dropdown + Expenses shortcut.
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ExposedDropdownMenuBox(
                expanded = rangeMenu,
                onExpandedChange = { rangeMenu = !rangeMenu },
                modifier = Modifier.weight(1f)
            ) {
                OutlinedTextField(
                    value = rangeLabel, onValueChange = {}, readOnly = true,
                    label = { Text("Range") },
                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(rangeMenu) },
                    modifier = Modifier.menuAnchor(MenuAnchorType.PrimaryNotEditable).fillMaxWidth()
                )
                ExposedDropdownMenu(expanded = rangeMenu, onDismissRequest = { rangeMenu = false }) {
                    DropdownMenuItem(
                        text = { Text("Today") },
                        onClick = { onToday(); showCustom = false; rangeMenu = false }
                    )
                    DropdownMenuItem(
                        text = { Text("Yesterday") },
                        onClick = { onYesterday(); showCustom = false; rangeMenu = false }
                    )
                    DropdownMenuItem(
                        text = { Text("This Week") },
                        onClick = { onWeek(); showCustom = false; rangeMenu = false }
                    )
                    DropdownMenuItem(
                        text = { Text("Custom") },
                        onClick = { showCustom = !showCustom; rangeMenu = false }
                    )
                }
            }
            val expensesTarget = expandedImei ?: fleet.firstOrNull()?.imei
            AssistChip(
                onClick = {
                    if (!expensesTarget.isNullOrBlank()) onOpenExpenses(expensesTarget)
                },
                enabled = !expensesTarget.isNullOrBlank(),
                label = { Text("Expenses") }
            )
        }
        if (showCustom || rangeLabel == "Custom") {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                RangeField("From (days ago)", fromDays, setFromDays, Modifier.weight(1f))
                RangeField("To (days ago)", toDays, setToDays, Modifier.weight(1f))
            }
        }
        if (loading && fleet.isEmpty()) {
            LoadingRow("Loading travel summary…")
            return
        }
        if (fleet.isEmpty()) {
            EmptyState("No travel data", "No vehicles match this range.")
            return
        }
        LazyColumn(modifier = Modifier.fillMaxSize()) {
            items(fleet, key = { it.imei }) { row ->
                val summary = details[row.imei]
                val name = row.name?.takeIf { it.isNotBlank() } ?: row.imei
                val distanceKm = summary?.distance_km ?: row.distance_km
                val running = summary?.driving_secs ?: row.driving_secs
                val idle = summary?.idle_secs ?: 0L
                val stoppedTotal = summary?.stopped_secs ?: 0L
                val stop = (stoppedTotal - idle).coerceAtLeast(0L)
                val inactive = (rangeSecs - running - stop - idle).coerceAtLeast(0L)
                val total4 = (running + stop + idle + inactive).coerceAtLeast(1L).toFloat()
                ReferenceTravelSummaryCard(
                    vehicleName = name,
                    totalKm = "%.2f".format(distanceKm),
                    runningText = formatDuration(running),
                    runningFrac = running.toFloat() / total4,
                    stopText = formatDuration(stop),
                    stopFrac = stop.toFloat() / total4,
                    idleText = formatDuration(idle),
                    idleFrac = idle.toFloat() / total4,
                    inactiveText = formatDuration(inactive),
                    inactiveFrac = inactive.toFloat() / total4,
                    avgSpeed = (summary?.avg_moving_speed_kmh ?: 0.0).toInt(),
                    maxSpeed = summary?.max_speed_kmh ?: row.max_speed_kmh,
                    onClick = {
                        expandedImei = if (expandedImei == row.imei) null else row.imei
                    }
                )
                if (expandedImei == row.imei) {
                    Card(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                        elevation = CardDefaults.cardElevation(1.dp)
                    ) {
                        Column(
                            Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                row.imei,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            if (summary != null) {
                                Text(
                                    "Trips ${summary.trips_count} • Stops ${summary.stops_count} • Driving ${formatDuration(summary.driving_secs)}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            AssistChip(
                                onClick = { onOpenExpenses(row.imei) },
                                label = { Text("Expenses") }
                            )
                            // Vehicle Timeline (v1.0.1): track segments for the expanded vehicle.
                            Text(
                                "Vehicle Timeline",
                                fontWeight = FontWeight.Bold,
                                style = MaterialTheme.typography.titleSmall
                            )
                            if (timelineLoading) {
                                LoadingRow("Loading timeline…")
                            } else {
                                val segments = remember(timelinePoints, row.imei) {
                                    buildTimelineSegments(timelinePoints.filter { it.imei == row.imei })
                                }
                                val filteredSegs = remember(segments, timelineFilter) {
                                    when (timelineFilter) {
                                        1 -> segments.filterIsInstance<TimelineSeg.Running>()
                                        2 -> segments.filterIsInstance<TimelineSeg.Stationary>().filter { it.idle }
                                        3 -> segments.filterIsInstance<TimelineSeg.Stationary>().filter { !it.idle }
                                        else -> segments
                                    }
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    listOf("All", "Running", "Idle", "Stop").forEachIndexed { i, label ->
                                        val n = when (i) {
                                            1 -> segments.count { it is TimelineSeg.Running }
                                            2 -> segments.count { it is TimelineSeg.Stationary && it.idle }
                                            3 -> segments.count { it is TimelineSeg.Stationary && !it.idle }
                                            else -> segments.size
                                        }
                                        FilterChip(
                                            selected = timelineFilter == i,
                                            onClick = { timelineFilter = i },
                                            label = { Text("$label ($n)") }
                                        )
                                    }
                                }
                                if (filteredSegs.isEmpty()) {
                                    Text(
                                        "No timeline activity in this range.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                } else {
                                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        filteredSegs.take(60).forEach { seg ->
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
                                                        onJumpMap = {}
                                                    )
                                                }
                                                is TimelineSeg.Stationary -> {
                                                    val secs = ((seg.endMs - seg.startMs).coerceAtLeast(0L) / 1000)
                                                    ReferenceTimelineStopCard(
                                                        timeRange = "${formatTime(seg.startMs)} - ${formatTime(seg.endMs)}",
                                                        durationText = "%02d:%02d hrs".format(secs / 3600, (secs % 3600) / 60),
                                                        address = "%.5f, %.5f".format(seg.lat, seg.lon),
                                                        onJumpMap = {}
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                }
            }
        }
    }
}
