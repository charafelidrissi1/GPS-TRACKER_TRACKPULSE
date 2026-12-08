package com.trackpulse.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.material3.Surface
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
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
        if (serverUrl.isBlank()) return
        viewModelScope.launch {
            _loading.value = true
            _error.value = null
            try {
                // Retry the device list until it succeeds — a single transient
                // failure must never wedge the Trips screen empty.
                if (_devices.value.isEmpty()) {
                    val dev = safeCall(provider, { it.devices() }, serverUrl).getOrNull()
                    if (dev != null) {
                        _devices.value = dev.devices
                        if (_imei.value == null) _imei.value = dev.devices.firstOrNull()?.imei
                    }
                }
                val id = _imei.value
                    ?: throw IllegalStateException("No devices found — tap Reload to retry.")
                val days = _fromDays.value.toLongOrNull() ?: 1L
                val from = LocalDate.now().minusDays(days)
                    .atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
                val res = safeCall(provider, { it.tracks(id, from, null, limit = 5000) }, serverUrl)
                res.onSuccess { _points.value = it.positions }
                    .onFailure { _error.value = it.message }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                _error.value = e.message
            } finally {
                _loading.value = false
            }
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
fun TracksScreen(
    vm: TracksViewModel = viewModel(factory = TracksVmFactory),
    onOpenReplay: () -> Unit = {}
) {
    val session = LocalSession.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val serverUrl by session.serverUrl.collectAsState()
    val devices by vm.devices.collectAsState()
    val imei by vm.imei.collectAsState()
    val points by vm.points.collectAsState()
    val loading by vm.loading.collectAsState()
    val error by vm.error.collectAsState()
    val fromDays by vm.fromDays.collectAsState()
    var timelineFilter by remember { mutableStateOf(0) }

    LaunchedEffect(serverUrl) { vm.attach(serverUrl) }

    val splits = remember(points) { computeReplaySplits(points) }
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
            if (points.isEmpty()) {
                if (loading) LoadingRow("Loading track…")
                else EmptyState("No points", "Choose a wider range.")
            } else {
                val first = points.first()
                val last = points.last()
                // a. Pills row: green start, grey end, blue Replay button.
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = FleetGreen,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(
                            formatTime(first.timestamp_ms),
                            color = Color.White,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(
                            formatTime(last.timestamp_ms),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                        )
                    }
                    Button(
                        onClick = onOpenReplay,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = FleetBlue,
                            contentColor = Color.White
                        )
                    ) {
                        Icon(Icons.Filled.PlayArrow, contentDescription = null)
                        Spacer(Modifier.width(4.dp))
                        Text("Replay", maxLines = 1, softWrap = false)
                    }
                }
                // b. Summary strip: distance badge + Running/Idle/Stop segmented bar.
                Card(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                    elevation = CardDefaults.cardElevation(1.dp)
                ) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.primaryContainer) {
                            Text(
                                "%.2f km".format(trackDistanceKm(points)),
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                            )
                        }
                        val total = splits.runningSecs + splits.idleSecs + splits.stopSecs
                        Row(
                            modifier = Modifier.fillMaxWidth().height(8.dp)
                                .clip(RoundedCornerShape(4.dp))
                                .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f))
                        ) {
                            if (total > 0) {
                                Box(Modifier.weight(splits.runningSecs.toFloat()).fillMaxHeight().background(FleetGreen))
                                Box(Modifier.weight(splits.idleSecs.toFloat()).fillMaxHeight().background(FleetAmber))
                                Box(Modifier.weight(splits.stopSecs.toFloat()).fillMaxHeight().background(FleetRed))
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                "Running ${fmtHm(splits.runningSecs)}",
                                color = FleetGreen,
                                fontWeight = FontWeight.SemiBold,
                                style = MaterialTheme.typography.labelMedium
                            )
                            Text(
                                "Idle ${fmtHm(splits.idleSecs)}",
                                color = FleetAmber,
                                fontWeight = FontWeight.SemiBold,
                                style = MaterialTheme.typography.labelMedium
                            )
                            Text(
                                "Stop ${fmtHm(splits.stopSecs)}",
                                color = FleetRed,
                                fontWeight = FontWeight.SemiBold,
                                style = MaterialTheme.typography.labelMedium
                            )
                        }
                    }
                }
                // c. Filter chips with counts.
                Row(
                    modifier = Modifier.fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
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
                // d. Chronological reference cards (cap 80).
                if (filtered.isEmpty()) {
                    EmptyState("No activity", "No segments match this filter.")
                } else {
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

private fun fmtHm(totalSecs: Long): String =
    "%02d:%02d".format(totalSecs / 3600, (totalSecs % 3600) / 60)
