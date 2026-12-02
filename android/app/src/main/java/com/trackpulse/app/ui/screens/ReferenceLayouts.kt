package com.trackpulse.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AcUnit
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.LocalShipping
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.PanTool
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayCircleFilled
import androidx.compose.material.icons.filled.SatelliteAlt
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.StopCircle
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// Exact Reference Palette
val FleetBlue = Color(0xFF1D63DC)
val FleetGreen = Color(0xFF16A34A)
val FleetRed = Color(0xFFDC2626)
val FleetAmber = Color(0xFFF59E0B)
val FleetSlate = Color(0xFF64748B)
val FleetBg = Color(0xFFF3F4F6)
val SoftBluePill = Color(0xFFDBEAFE)

// 1. TOP 4 STATUS TILES (All / Running / Stop / Idle)
@Composable
fun FleetStatusTileRow(
    totalCount: Int,
    runningCount: Int,
    stopCount: Int,
    idleCount: Int,
    selectedFilter: String?, // null = All, "MOVING", "PARKED", "IDLE"
    onSelectFilter: (String?) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        StatusSquareTile("All", totalCount, FleetBlue, selectedFilter == null, Modifier.weight(1f), Icons.Filled.Apps) { onSelectFilter(null) }
        StatusSquareTile("Running", runningCount, FleetGreen, selectedFilter == "MOVING", Modifier.weight(1f), Icons.Filled.DirectionsCar) { onSelectFilter("MOVING") }
        StatusSquareTile("Stop", stopCount, FleetRed, selectedFilter == "PARKED", Modifier.weight(1f), Icons.Filled.StopCircle) { onSelectFilter("PARKED") }
        StatusSquareTile("Idle", idleCount, FleetAmber, selectedFilter == "IDLE", Modifier.weight(1f), Icons.Filled.Schedule) { onSelectFilter("IDLE") }
    }
}

@Composable
private fun StatusSquareTile(
    label: String,
    count: Int,
    bg: Color,
    selected: Boolean,
    modifier: Modifier = Modifier,
    icon: ImageVector,
    onClick: () -> Unit
) {
    Surface(
        modifier = modifier.height(74.dp).clickable(onClick = onClick),
        shape = RoundedCornerShape(14.dp),
        color = bg,
        border = if (selected) BorderStroke(2.5.dp, Color.White) else null,
        shadowElevation = if (selected) 4.dp else 1.dp
    ) {
        Column(
            modifier = Modifier.fillMaxSize().padding(8.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                label,
                color = Color.White.copy(alpha = 0.9f),
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                softWrap = false
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    count.toString(),
                    color = Color.White,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                Box(
                    modifier = Modifier.size(24.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.25f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(14.dp))
                }
            }
        }
    }
}

// 2. FLEET VEHICLE CARD WITH CIRCULAR SPEED GAUGE & 6 STATUS ICONS
@Composable
fun ReferenceVehicleCard(
    name: String,
    speedKmh: Int,
    statusLabel: String, // "Running", "Stop", "Idle", "Offline"
    statusColor: Color,
    durationText: String, // e.g. "1:30 h"
    addressText: String,
    gpsOk: Boolean,
    ignitionOn: Boolean,
    immobilized: Boolean,
    acOrCoolantOk: Boolean,
    batteryText: String,
    obdWarning: Boolean,
    onClick: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 5.dp).clickable(onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        color = Color.White,
        shadowElevation = 2.dp
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                // Circular Speedometer Gauge (56.dp)
                Box(
                    modifier = Modifier
                        .size(56.dp)
                        .clip(CircleShape)
                        .background(Color(0xFF1F2937))
                        .border(3.5.dp, statusColor, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(speedKmh.toString(), color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold, lineHeight = 16.sp)
                        Text("km/h", color = Color.LightGray, fontSize = 9.sp, lineHeight = 10.sp)
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            name,
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp,
                            color = Color(0xFF111827),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Surface(shape = RoundedCornerShape(8.dp), color = SoftBluePill) {
                            Text(durationText, color = Color(0xFF1E3A8A), fontSize = 11.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp))
                        }
                        Spacer(Modifier.width(6.dp))
                        Text(statusLabel, color = statusColor, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        addressText,
                        color = Color(0xFF4B5563),
                        fontSize = 12.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        lineHeight = 16.sp
                    )
                }
            }
            HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp), color = Color(0xFFF3F4F6))
            // Bottom 6-Icon Telemetry Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Filled.SatelliteAlt, null, tint = if (gpsOk) FleetGreen else FleetSlate, modifier = Modifier.size(16.dp))
                Icon(Icons.Filled.Key, null, tint = if (ignitionOn) FleetGreen else FleetSlate, modifier = Modifier.size(16.dp))
                Icon(if (immobilized) Icons.Filled.Lock else Icons.Filled.LockOpen, null, tint = if (immobilized) FleetRed else FleetGreen, modifier = Modifier.size(16.dp))
                Icon(Icons.Filled.AcUnit, null, tint = if (acOrCoolantOk) FleetBlue else FleetSlate, modifier = Modifier.size(16.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.BatteryChargingFull, null, tint = FleetGreen, modifier = Modifier.size(16.dp))
                    Text(batteryText, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFF374151))
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Warning, null, tint = if (obdWarning) FleetRed else FleetGreen, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(3.dp))
                    Text(if (obdWarning) "Critical" else "OK", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = if (obdWarning) FleetRed else Color(0xFF374151))
                }
            }
        }
    }
}

// 3. DAILY STATE 4-BAR CHART (Running / Stop / Idle / Inactive + Total km)
@Composable
fun DailyStateBarChartCard(
    totalKm: String,
    runningHours: Float, runningLabel: String,
    stopHours: Float, stopLabel: String,
    idleHours: Float, idleLabel: String,
    inactiveHours: Float, inactiveLabel: String
) {
    val maxH = maxOf(runningHours, stopHours, idleHours, inactiveHours, 0.1f)
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
        shape = RoundedCornerShape(16.dp),
        color = Color.White,
        shadowElevation = 2.dp
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalAlignment = Alignment.Bottom
        ) {
            Column(modifier = Modifier.weight(0.32f)) {
                Icon(Icons.Filled.DirectionsCar, null, tint = FleetBlue, modifier = Modifier.size(28.dp))
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(totalKm, fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Color(0xFF111827))
                    Spacer(Modifier.width(3.dp))
                    Text("km", fontSize = 12.sp, color = FleetSlate, modifier = Modifier.padding(bottom = 3.dp))
                }
            }
            Row(
                modifier = Modifier.weight(0.68f),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.Bottom
            ) {
                StateBarCol(runningLabel, "Running", (runningHours / maxH).coerceIn(0.08f, 1f), FleetGreen)
                StateBarCol(stopLabel, "Stop", (stopHours / maxH).coerceIn(0.08f, 1f), FleetRed)
                StateBarCol(idleLabel, "Idle", (idleHours / maxH).coerceIn(0.08f, 1f), FleetAmber)
                StateBarCol(inactiveLabel, "Inactive", (inactiveHours / maxH).coerceIn(0.08f, 1f), FleetSlate)
            }
        }
    }
}

@Composable
private fun StateBarCol(topTime: String, label: String, fraction: Float, barColor: Color) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(topTime, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color(0xFF111827))
        Spacer(Modifier.height(4.dp))
        Box(
            modifier = Modifier
                .width(26.dp)
                .height((64f * fraction).dp)
                .clip(RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp))
                .background(barColor)
        )
        Spacer(Modifier.height(4.dp))
        Text(label, fontSize = 11.sp, color = Color(0xFF374151))
    }
}

// 4. TRAVEL REPORT VEHICLE CARD (Soft-blue header pill + 4 progress bars + Avg/Max speed)
@Composable
fun ReferenceTravelSummaryCard(
    vehicleName: String,
    totalKm: String,
    runningText: String, runningFrac: Float,
    stopText: String, stopFrac: Float,
    idleText: String, idleFrac: Float,
    inactiveText: String, inactiveFrac: Float,
    avgSpeed: Int,
    maxSpeed: Int,
    driverName: String = "Driver not defined",
    onClick: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp).clickable(onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        color = Color.White,
        shadowElevation = 2.dp
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = SoftBluePill,
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        vehicleName,
                        color = FleetBlue,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                    )
                }
                Spacer(Modifier.width(10.dp))
                Text("$totalKm km >", color = FleetBlue, fontWeight = FontWeight.Bold, fontSize = 15.sp)
            }
            Spacer(Modifier.height(12.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MiniProgressCol("Running", runningText, runningFrac, FleetGreen, Modifier.weight(1f))
                MiniProgressCol("Stop", stopText, stopFrac, FleetRed, Modifier.weight(1f))
                MiniProgressCol("Idle", idleText, idleFrac, FleetAmber, Modifier.weight(1f))
                MiniProgressCol("Inactive", inactiveText, inactiveFrac, FleetBlue, Modifier.weight(1f))
            }
            HorizontalDivider(modifier = Modifier.padding(vertical = 10.dp), color = Color(0xFFF3F4F6))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Speed, null, tint = FleetSlate, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Avg. $avgSpeed km/h", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFF1F2937))
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Speed, null, tint = FleetSlate, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Max. $maxSpeed km/h", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFF1F2937))
                }
            }
            HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp), color = Color(0xFFF3F4F6))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Person, null, tint = FleetSlate, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(driverName, fontSize = 12.sp, color = Color(0xFF374151))
            }
        }
    }
}

@Composable
private fun MiniProgressCol(label: String, value: String, frac: Float, color: Color, modifier: Modifier) {
    Column(modifier = modifier) {
        Text(label, fontSize = 11.sp, color = FleetSlate)
        Spacer(Modifier.height(4.dp))
        Box(modifier = Modifier.fillMaxWidth().height(5.dp).clip(CircleShape).background(Color(0xFFE5E7EB))) {
            Box(modifier = Modifier.fillMaxWidth(frac.coerceIn(0.05f, 1f)).fillMaxHeight().clip(CircleShape).background(color))
        }
        Spacer(Modifier.height(4.dp))
        Text(value, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color(0xFF111827))
    }
}

// 5. TIMELINE TRIP & STOP ACTIVITY CARDS
@Composable
fun ReferenceTimelineTripCard(
    timeRange: String, // "07:10 - 07:11"
    durationText: String, // "00:01 hrs"
    startAddress: String,
    endAddress: String,
    avgSpeed: Int,
    maxSpeed: Int,
    alertCount: Int,
    onJumpMap: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 5.dp).clickable(onClick = onJumpMap),
        shape = RoundedCornerShape(16.dp),
        color = Color.White,
        shadowElevation = 2.dp
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(modifier = Modifier.size(28.dp).clip(CircleShape).background(FleetGreen), contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.LocalShipping, null, tint = Color.White, modifier = Modifier.size(16.dp))
                }
                Spacer(Modifier.width(8.dp))
                Text(timeRange, fontWeight = FontWeight.Bold, fontSize = 14.sp, modifier = Modifier.weight(1f))
                Text(durationText, color = FleetAmber, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                Spacer(Modifier.width(8.dp))
                IconButton(onClick = onJumpMap, modifier = Modifier.size(28.dp)) {
                    Icon(Icons.Filled.PlayCircleFilled, null, tint = FleetBlue)
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(modifier = Modifier.fillMaxWidth()) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(top = 4.dp, end = 10.dp)) {
                    Box(modifier = Modifier.size(10.dp).clip(CircleShape).background(FleetSlate))
                    Box(modifier = Modifier.width(1.5.dp).height(26.dp).background(Color(0xFFD1D5DB)))
                    Box(modifier = Modifier.size(10.dp).border(2.dp, FleetSlate, CircleShape))
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(startAddress, fontSize = 12.sp, color = Color(0xFF4B5563), maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(10.dp))
                    Text(endAddress, fontSize = 12.sp, color = Color(0xFF4B5563), maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp), color = Color(0xFFF3F4F6))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("$avgSpeed km/h", color = FleetBlue, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                Text("$maxSpeed km/h", color = Color(0xFF6D28D9), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                Text("$alertCount Alert", color = FleetRed, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
fun ReferenceTimelineStopCard(
    timeRange: String, // "07:11 - 07:21"
    durationText: String, // "00:10 hrs"
    address: String,
    onJumpMap: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 5.dp).clickable(onClick = onJumpMap),
        shape = RoundedCornerShape(16.dp),
        color = Color.White,
        shadowElevation = 2.dp
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(modifier = Modifier.size(28.dp).clip(CircleShape).background(FleetRed), contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.PanTool, null, tint = Color.White, modifier = Modifier.size(15.dp))
                }
                Spacer(Modifier.width(8.dp))
                Text(timeRange, fontWeight = FontWeight.Bold, fontSize = 14.sp, modifier = Modifier.weight(1f))
                Text(durationText, color = FleetRed, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                Spacer(Modifier.width(8.dp))
                IconButton(onClick = onJumpMap, modifier = Modifier.size(28.dp)) {
                    Icon(Icons.Filled.LocationOn, null, tint = FleetRed)
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(modifier = Modifier.size(10.dp).clip(CircleShape).background(FleetSlate))
                Spacer(Modifier.width(10.dp))
                Text(address, fontSize = 12.sp, color = Color(0xFF4B5563), maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
