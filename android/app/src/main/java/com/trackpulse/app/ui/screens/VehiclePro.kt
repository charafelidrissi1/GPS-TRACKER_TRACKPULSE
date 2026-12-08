package com.trackpulse.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.GpsFixed
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Thermostat
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.trackpulse.app.data.Device
import com.trackpulse.app.data.FleetSummary
import com.trackpulse.app.data.Position

// ---------------------------------------------------------------------------
// Pro vehicle status: Moving / Idle / Parked / Offline (backend-field based).
// ---------------------------------------------------------------------------

enum class VehicleState { MOVING, IDLE, PARKED, OFFLINE }

fun vehicleStateOf(d: Device): VehicleState {
    if (!d.online) return VehicleState.OFFLINE
    val pos = d.latest ?: return VehicleState.OFFLINE
    if (pos.speed > 5) return VehicleState.MOVING
    // Engine running but not moving -> idle (AVL 239, else rpm fallback).
    val engOn = when (pos.ignition) { 1L -> true; 0L -> false; else -> (pos.rpm ?: 0L) > 400 }
    if (engOn) return VehicleState.IDLE
    return VehicleState.PARKED
}

fun vehicleStateLabel(s: VehicleState): String = when (s) {
    VehicleState.MOVING -> "Moving"
    VehicleState.IDLE -> "Idle"
    VehicleState.PARKED -> "Parked"
    VehicleState.OFFLINE -> "Offline"
}

fun vehicleStateColor(s: VehicleState): Color = when (s) {
    VehicleState.MOVING -> Color(0xFF0E9F6E)
    VehicleState.IDLE -> Color(0xFFF59E0B)
    VehicleState.PARKED -> Color(0xFF64748B)
    VehicleState.OFFLINE -> Color(0xFF9CA3AF)
}

/** Fleet card display label: Running / Stop / Idle / Offline. */
fun fleetCardStatusLabel(s: VehicleState): String = when (s) {
    VehicleState.MOVING -> "Running"
    VehicleState.PARKED -> "Stop"
    VehicleState.IDLE -> "Idle"
    VehicleState.OFFLINE -> "Offline"
}

/** Ring color for the speedometer gauge. */
fun speedGaugeColor(s: VehicleState): Color = when (s) {
    VehicleState.MOVING -> Color(0xFF16A34A)
    VehicleState.PARKED -> Color(0xFFDC2626)
    VehicleState.IDLE -> Color(0xFFF59E0B)
    VehicleState.OFFLINE -> Color(0xFF9CA3AF)
}

// ---------------------------------------------------------------------------
// Fleet status cards: All / Running / Stop / Idle (taps filter list + map).
// ---------------------------------------------------------------------------

@Composable
fun FleetStatusCards(
    allCount: Int,
    movingCount: Int,
    stoppedCount: Int,
    idleCount: Int,
    selected: VehicleState?,
    onSelect: (VehicleState?) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        FleetStatusCard(
            label = "All",
            count = allCount,
            color = Color(0xFF1D63DC),
            isSelected = selected == null,
            onClick = { onSelect(null) },
            modifier = Modifier.weight(1f)
        )
        FleetStatusCard(
            label = "Running",
            count = movingCount,
            color = Color(0xFF16A34A),
            isSelected = selected == VehicleState.MOVING,
            onClick = { onSelect(VehicleState.MOVING) },
            modifier = Modifier.weight(1f)
        )
        FleetStatusCard(
            label = "Stop",
            count = stoppedCount,
            color = Color(0xFFDC2626),
            isSelected = selected == VehicleState.PARKED,
            onClick = { onSelect(VehicleState.PARKED) },
            modifier = Modifier.weight(1f)
        )
        FleetStatusCard(
            label = "Idle",
            count = idleCount,
            color = Color(0xFFF59E0B),
            isSelected = selected == VehicleState.IDLE,
            onClick = { onSelect(VehicleState.IDLE) },
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun FleetStatusCard(
    label: String,
    count: Int,
    color: Color,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier.clickable(onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = color),
        border = if (isSelected) BorderStroke(2.dp, Color.White) else null,
        elevation = CardDefaults.cardElevation(if (isSelected) 6.dp else 2.dp)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp, horizontal = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                "$count",
                color = Color.White,
                fontWeight = FontWeight.Bold,
                fontSize = 20.sp,
                textAlign = TextAlign.Center
            )
            Text(
                label,
                color = Color.White.copy(alpha = 0.92f),
                style = MaterialTheme.typography.labelMedium,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (isSelected) {
                Box(
                    modifier = Modifier.size(width = 18.dp, height = 3.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(Color.White)
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Circular speedometer gauge (54.dp): colored ring + bold speed + km/h.
// ---------------------------------------------------------------------------

@Composable
fun SpeedGauge(
    speedKmh: Int,
    state: VehicleState,
    modifier: Modifier = Modifier
) {
    val ring = speedGaugeColor(state)
    val track = MaterialTheme.colorScheme.outlineVariant
    val progress = (speedKmh.coerceAtLeast(0).toFloat() / 120f).coerceIn(0f, 1f)
    Box(
        modifier = modifier.size(54.dp),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.size(54.dp)) {
            val strokeW = 6.dp.toPx()
            // Track ring.
            drawArc(
                color = track,
                startAngle = 135f,
                sweepAngle = 270f,
                useCenter = false,
                style = Stroke(width = strokeW, cap = StrokeCap.Round)
            )
            // Progress ring in state color.
            drawArc(
                color = ring,
                startAngle = 135f,
                sweepAngle = 270f * progress,
                useCenter = false,
                style = Stroke(width = strokeW, cap = StrokeCap.Round)
            )
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                "$speedKmh",
                fontWeight = FontWeight.Bold,
                fontSize = 15.sp,
                color = MaterialTheme.colorScheme.onSurface,
                lineHeight = 15.sp
            )
            Text(
                "km/h",
                fontSize = 8.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                lineHeight = 8.sp
            )
        }
    }
}

// ---------------------------------------------------------------------------
// Compact telemetry badge strip for vehicle cards (null-safe).
// ---------------------------------------------------------------------------

@Composable
fun VehicleMiniBadges(pos: Position) {
    val scroll = rememberScrollState()
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(scroll),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        MiniBadge(
            icon = Icons.Filled.GpsFixed,
            tint = Color(0xFF2563EB),
            text = "${pos.satellites} sats"
        )
        val ignTxt = when (pos.ignition) { 1L -> "ON"; 0L -> "OFF"; else -> "–" }
        MiniBadge(
            icon = Icons.Filled.Key,
            tint = if (pos.ignition == 1L) Color(0xFF16A34A) else Color(0xFF6B7280),
            text = "IGN $ignTxt"
        )
        val lockTxt = when {
            pos.handbrake == 1L -> "HB ON"
            pos.footbrake == 1L -> "FB ON"
            pos.handbrake == 0L && pos.footbrake == 0L -> "OPEN"
            pos.handbrake == 0L || pos.footbrake == 0L -> "OFF"
            else -> "–"
        }
        MiniBadge(
            icon = Icons.Filled.Lock,
            tint = if (lockTxt.endsWith("ON")) Color(0xFFDC2626) else Color(0xFF6B7280),
            text = "IMMO $lockTxt"
        )
        MiniBadge(
            icon = Icons.Filled.Thermostat,
            tint = Color(0xFFEA580C),
            text = pos.coolant_c?.let { "$it°C" } ?: "–°C"
        )
        val battTxt = pos.vehicle_battery_mv?.let { "%.1fV".format(it / 1000.0) } ?: "–V"
        MiniBadge(
            icon = Icons.Filled.BatteryChargingFull,
            tint = Color(0xFF16A34A),
            text = battTxt
        )
        MiniBadge(
            icon = Icons.Filled.Build,
            tint = Color(0xFF7C3AED),
            text = pos.rpm?.let { "$it rpm" } ?: "OBD –"
        )
    }
}

@Composable
private fun MiniBadge(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    tint: Color,
    text: String
) {
    AssistChip(
        onClick = {},
        label = {
            Text(
                text,
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1
            )
        },
        leadingIcon = {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(14.dp))
        }
    )
}

// ---------------------------------------------------------------------------
// Daily state bar chart: Running / Stop / Idle / Inactive + total distance.
// ---------------------------------------------------------------------------

@Composable
fun DailyStateBars(
    runningH: Double,
    stopH: Double,
    idleH: Double,
    inactiveH: Double,
    totalKm: Double
) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            "Today • %.1f km".format(totalKm),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.Bottom
        ) {
            DayBar(
                label = "Run",
                hours = runningH,
                maxH = maxOf(runningH, stopH, idleH, inactiveH, 0.1),
                color = Color(0xFF16A34A),
                modifier = Modifier.weight(1f)
            )
            DayBar(
                label = "Stop",
                hours = stopH,
                maxH = maxOf(runningH, stopH, idleH, inactiveH, 0.1),
                color = Color(0xFFDC2626),
                modifier = Modifier.weight(1f)
            )
            DayBar(
                label = "Idle",
                hours = idleH,
                maxH = maxOf(runningH, stopH, idleH, inactiveH, 0.1),
                color = Color(0xFFF59E0B),
                modifier = Modifier.weight(1f)
            )
            DayBar(
                label = "Inact",
                hours = inactiveH,
                maxH = maxOf(runningH, stopH, idleH, inactiveH, 0.1),
                color = Color(0xFF64748B),
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun DayBar(
    label: String,
    hours: Double,
    maxH: Double,
    color: Color,
    modifier: Modifier = Modifier
) {
    val frac = (hours / maxH).coerceIn(0.05, 1.0)
    val barH = (frac * 80).dp
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(
            "%.1fh".format(hours),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1
        )
        Box(
            modifier = Modifier.height(80.dp),
            contentAlignment = Alignment.BottomCenter
        ) {
            Box(
                modifier = Modifier.size(width = 26.dp, height = barH)
                    .clip(RoundedCornerShape(8.dp))
                    .background(color)
            )
        }
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Medium
        )
    }
}

/** Null-safe overload: uses FleetSummary when available, else demo values. */
@Composable
fun DailyStateBars(
    summary: FleetSummary?,
    device: Device
) {
    if (summary != null) {
        val runH = summary.driving_secs / 3600.0
        val stopH = summary.stopped_secs / 3600.0
        val idleH = summary.idle_secs / 3600.0
        val used = runH + stopH + idleH
        val inactiveH = (24.0 - used).coerceIn(0.0, 24.0)
        DailyStateBars(runH, stopH, idleH, inactiveH, summary.distance_km)
    } else {
        // Demo fallback with slight per-device variation (keeps UI meaningful offline).
        val jitter = ((device.imei.hashCode() and 7) * 0.2)
        val runH = 5.5 + jitter
        val stopH = 2.3 + jitter / 2
        val idleH = 1.2
        val inactiveH = (24.0 - runH - stopH - idleH).coerceIn(0.0, 24.0)
        val totalKm = 120.0 + (device.latest?.speed ?: 0) + jitter * 5
        DailyStateBars(runH, stopH, idleH, inactiveH, totalKm)
    }
}

// ---------------------------------------------------------------------------
// Live connection banner: green "Live" vs amber "Reconnecting…".
// ---------------------------------------------------------------------------

@Composable
fun LiveBanner(connected: Boolean, reconnecting: Boolean) {
    val (dot, label) = when {
        connected -> Color(0xFF0E9F6E) to "Live"
        reconnecting -> Color(0xFFF59E0B) to "Reconnecting…"
        else -> Color(0xFF9CA3AF) to "Connecting…"
    }
    AssistChip(
        onClick = {},
        label = { Text(label) },
        leadingIcon = { Text("●", color = dot) },
        colors = AssistChipDefaults.assistChipColors(),
        modifier = Modifier.padding(horizontal = 12.dp)
    )
}

// ---------------------------------------------------------------------------
// Map layer pill: Standard / Satellite / Dark (Google + OSM aware).
// ---------------------------------------------------------------------------

enum class MapLayer { STANDARD, SATELLITE, DARK }
@Composable
fun MapLayerPill(current: MapLayer, onPick: (MapLayer) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(horizontal = 12.dp)) {
        FilterChip(selected = current == MapLayer.STANDARD, onClick = { onPick(MapLayer.STANDARD) }, label = { Text("Standard") })
        FilterChip(selected = current == MapLayer.SATELLITE, onClick = { onPick(MapLayer.SATELLITE) }, label = { Text("Satellite") })
        FilterChip(selected = current == MapLayer.DARK, onClick = { onPick(MapLayer.DARK) }, label = { Text("Dark") })
    }
}

// ---------------------------------------------------------------------------
// Teltonika GPRS command console (live): POST /api/devices/{imei}/command.
// Presets + custom input, confirmation for immobilizer-class commands,
// spinner while awaiting the device reply, raw response box, 409 handling.
// ---------------------------------------------------------------------------

private val CMD_PRESETS = listOf("getinfo", "getgps", "getio", "cpureset", "setdigout 1", "setdigout 0")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DeviceCommandSheet(
    device: Device,
    onDismiss: () -> Unit,
    onSent: (String) -> Unit
) {
    val session = com.trackpulse.app.LocalSession.current
    val serverUrl by session.serverUrl.collectAsState()
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var preset by remember { mutableStateOf(CMD_PRESETS[0]) }
    var custom by remember { mutableStateOf("") }
    var expanded by remember { mutableStateOf(false) }
    var confirmDestructive by remember { mutableStateOf(false) }
    var challengeCode by remember { mutableStateOf("") }
    var codeInput by remember { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    var reply by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val history = remember { androidx.compose.runtime.mutableStateListOf<Pair<String, String>>() }
    val command = custom.ifBlank { preset }
    val destructive = command.trim().let {
        it.startsWith("setdigout", ignoreCase = true) || it.equals("cpureset", ignoreCase = true)
    }

    fun record(cmd: String, result: String) {
        history.add(0, cmd to result)
        while (history.size > 5) history.removeAt(history.size - 1)
    }

    fun doSend(cmd: String) {
        sending = true; reply = null; error = null
        scope.launch {
            try {
                val provider = com.trackpulse.app.data.ServiceLocator.provider
                if (provider == null) {
                    error = "API not ready"; sending = false; return@launch
                }
                val url = serverUrl.ifBlank { com.trackpulse.app.BuildConfig.DEFAULT_SERVER_URL }
                val res = provider.apiFor(com.trackpulse.app.data.ApiProvider.normalizeServerUrl(url))
                    .sendCommand(device.imei, mapOf("command" to cmd))
                if (res.isSuccessful) {
                    val body = res.body()
                    if (body != null && body.ok && body.response != null) {
                        reply = body.response
                        record(cmd, body.response.take(160))
                        onSent(cmd)
                    } else {
                        error = body?.error ?: "empty response"
                        record(cmd, "ERR: $error")
                    }
                } else {
                    val raw = runCatching { res.errorBody()?.string() }.getOrNull() ?: ""
                    error = when (res.code()) {
                        409 -> "device offline (no live TCP socket)"
                        504 -> "device response timeout (10s)"
                        503 -> "device busy (another command in flight)"
                        403 -> "admin access required"
                        else -> raw.ifBlank { "request failed (${res.code()})" }
                    }
                    record(cmd, "ERR: $error")
                }
            } catch (e: Exception) {
                error = e.message ?: "request failed"
                record(cmd, "ERR: $error")
            }
            sending = false
        }
    }

    if (!confirmDestructive) {
        Card(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            elevation = CardDefaults.cardElevation(2.dp)
        ) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Send command — ${device.displayName}", fontWeight = FontWeight.Bold)
                Text(
                    "Live Teltonika Codec 12 GPRS via POST /api/devices/{imei}/command (admin, 10s timeout).",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = !expanded }) {
                    OutlinedTextField(
                        value = preset, onValueChange = {}, readOnly = true,
                        label = { Text("Preset") },
                        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
                        modifier = Modifier.menuAnchor().fillMaxWidth()
                    )
                    ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                        CMD_PRESETS.forEach {
                            DropdownMenuItem(text = { Text(it) }, onClick = { preset = it; expanded = false })
                        }
                    }
                }
                OutlinedTextField(
                    value = custom, onValueChange = { custom = it },
                    label = { Text("Custom command (optional override)") },
                    singleLine = true, modifier = Modifier.fillMaxWidth()
                )
                if (sending) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        androidx.compose.material3.CircularProgressIndicator(modifier = Modifier.padding(4.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Awaiting device reply…", style = MaterialTheme.typography.bodyMedium)
                    }
                }
                if (reply != null) {
                    OutlinedTextField(
                        value = reply!!, onValueChange = {}, readOnly = true,
                        label = { Text("Device reply (raw)") },
                        modifier = Modifier.fillMaxWidth(), minLines = 3
                    )
                }
                if (error != null) {
                    Text(error!!, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                }
                if (history.isNotEmpty()) {
                    Text(
                        "Last ${history.size} commands",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    history.forEach { (cmd, res) ->
                        Text(
                            "> $cmd\n$res",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = onDismiss) { Text("Close") }
                    Button(
                        onClick = {
                            if (destructive) {
                                challengeCode = (1000..9999).random().toString()
                                codeInput = ""
                                confirmDestructive = true
                            } else doSend(command)
                        },
                        enabled = command.isNotBlank() && !sending
                    ) { Text(if (sending) "Sending…" else "Send") }
                }
            }
        }
    } else {
        AlertDialog(
            onDismissRequest = { confirmDestructive = false },
            title = { Text("Destructive command") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("“$command” can immobilize or restart ${device.displayName}. Type $challengeCode to confirm.")
                    OutlinedTextField(
                        value = codeInput, onValueChange = { codeInput = it.filter { c -> c.isDigit() }.take(4) },
                        label = { Text("Confirmation code") }, singleLine = true,
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                            keyboardType = androidx.compose.ui.text.input.KeyboardType.NumberPassword
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = { confirmDestructive = false; doSend(command) },
                    enabled = codeInput == challengeCode
                ) { Text("Confirm & send") }
            },
            dismissButton = { TextButton(onClick = { confirmDestructive = false }) { Text("Back") } }
        )
    }
}

// ---------------------------------------------------------------------------
// Pro trip card extras (distance / driving / idle / max / fuel).
// ---------------------------------------------------------------------------

@Composable
fun TripProCard(
    title: String,
    distanceKm: Double,
    drivingSecs: Long,
    idleSecs: Long,
    maxKmh: Int,
    fuelL: Double?
) {
    Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, fontWeight = FontWeight.SemiBold)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("%.2f km".format(distanceKm), fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                Text("drive ${com.trackpulse.app.ui.formatDuration(drivingSecs)}")
                Text("idle ${com.trackpulse.app.ui.formatDuration(idleSecs)}")
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("max $maxKmh km/h", style = MaterialTheme.typography.labelMedium)
                Text(
                    fuelL?.let { "⛽ %.2f L".format(it) } ?: "fuel —",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }
    }
}

@Composable
fun EventSeverityRow(imei: String, type: String, message: String, ts: Long) {
    val dot = when {
        type.contains("overspeed", true) -> Color(0xFFFF3B30)
        type.contains("geofence", true) -> Color(0xFFAF52DE)
        type.contains("idle", true) -> Color(0xFFFF9500)
        type.contains("offline", true) -> Color.Gray
        type.contains("online", true) -> Color(0xFF0E9F6E)
        type.contains("ignition", true) -> Color(0xFF2563EB)
        type.contains("tow", true) || type.contains("vibration", true) -> Color(0xFFDC2626)
        type.contains("battery", true) -> Color(0xFFF59E0B)
        else -> MaterialTheme.colorScheme.primary
    }
    Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("●", color = dot)
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Text(message.ifBlank { type }, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            Text("$imei • ${com.trackpulse.app.ui.formatDateTime(ts)}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        AssistChip(onClick = {}, label = { Text(type.take(12)) })
    }
}

// ---------------------------------------------------------------------------
// Smooth marker animation: per-device 800ms lat/lng + bearing interpolation.
// Cancels in-flight animation when a new WebSocket position arrives.
// ---------------------------------------------------------------------------

private fun lerp(a: Double, b: Double, t: Float): Double = a + (b - a) * t

private fun shortestBearingDelta(from: Float, to: Float): Float =
    ((to - from + 540f) % 360f) - 180f

@Composable
fun SmoothDeviceMarker(
    device: Device,
    isSelected: Boolean,
    context: android.content.Context,
    onClick: () -> Boolean
) {
    val pos = device.latest ?: return
    val target = com.google.android.gms.maps.model.LatLng(pos.latitude, pos.longitude)
    val targetRot = pos.angle.toFloat()
    var current by remember(device.imei) { mutableStateOf(target) }
    var rotation by remember(device.imei) { mutableStateOf(targetRot) }
    androidx.compose.runtime.LaunchedEffect(target, targetRot) {
        val start = current
        val startRot = rotation
        val dLat = target.latitude - start.latitude
        val dLng = target.longitude - start.longitude
        val dRot = shortestBearingDelta(startRot, targetRot)
        // ~800ms, 16 frames.
        repeat(16) { i ->
            val t = (i + 1) / 16f
            current = com.google.android.gms.maps.model.LatLng(
                start.latitude + dLat * t, start.longitude + dLng * t
            )
            rotation = startRot + dRot * t
            kotlinx.coroutines.delay(50)
        }
        current = target
        rotation = targetRot
    }
    com.google.maps.android.compose.Marker(
        state = com.google.maps.android.compose.MarkerState(position = current),
        title = device.displayName,
        snippet = "${pos.speed} km/h • ${if (device.online) "online" else "offline"}",
        icon = com.trackpulse.app.ui.navArrowIcon(context, device.online, isSelected),
        rotation = rotation,
        anchor = androidx.compose.ui.geometry.Offset(0.5f, 0.5f),
        onClick = { onClick() }
    )
}
