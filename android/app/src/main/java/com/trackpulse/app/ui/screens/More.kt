package com.trackpulse.app.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Event
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.trackpulse.app.LocalSession
import com.trackpulse.app.ui.Routes
import com.trackpulse.app.ui.StatChip

private data class Entry(val route: String, val title: String, val hint: String, val icon: ImageVector)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MoreScreen(onOpen: (String) -> Unit, onLogout: () -> Unit) {
    val session = LocalSession.current
    val user by session.user.collectAsState()
    val stats by session.stats.collectAsState()
    val branding by session.branding.collectAsState()
    val isAdmin = user?.isAdmin == true

    val entries = buildList {
        add(Entry(Routes.EVENTS, "Events", "Overspeed, idle, geofence, online/offline", Icons.Filled.Event))
        add(Entry(Routes.GEOFENCES, "Geofences", "Draw zones, enter/exit alerts", Icons.Filled.Map))
        if (isAdmin) {
            add(Entry(Routes.DEVICES, "Devices", "Pre-register, rename, delete trackers", Icons.Filled.PhoneAndroid))
            add(Entry(Routes.USERS, "Users", "Accounts, roles, device assignments", Icons.Filled.Group))
        }
        add(Entry(Routes.SETTINGS, "Settings", "Server, password, platform", Icons.Filled.Settings))
    }

    Scaffold(
        topBar = { TopAppBar(title = { Text("More", fontWeight = FontWeight.Bold) }) }
    ) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding)) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                    elevation = CardDefaults.cardElevation(1.dp)
                ) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(branding.platform_name, fontWeight = FontWeight.Bold)
                        Text(
                            "Signed in as ${user?.username ?: "…"} (${user?.role ?: "…"})",
                            style = MaterialTheme.typography.labelMedium
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            StatChip("Devices", "${stats.devices_total}")
                            StatChip("Online", "${stats.devices_online}")
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            StatChip("Positions", "${stats.positions_total}")
                            StatChip("Events", "${stats.events_total}")
                        }
                    }
                }
            }
            items(entries) { e ->
                Card(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)
                        .clickable { onOpen(e.route) }
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(e.icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Column(
                            modifier = Modifier.weight(1f).padding(horizontal = 12.dp)
                        ) {
                            Text(e.title, fontWeight = FontWeight.SemiBold)
                            Text(
                                e.hint,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Icon(Icons.Filled.ChevronRight, contentDescription = null)
                    }
                }
            }
            item {
                Card(
                    modifier = Modifier.fillMaxWidth().padding(12.dp)
                        .clickable { onLogout() }
                ) {
                    Text(
                        "Sign out",
                        modifier = Modifier.padding(14.dp),
                        color = MaterialTheme.colorScheme.error,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
}
