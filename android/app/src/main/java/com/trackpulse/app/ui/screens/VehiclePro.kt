package com.trackpulse.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.trackpulse.app.data.Device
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
