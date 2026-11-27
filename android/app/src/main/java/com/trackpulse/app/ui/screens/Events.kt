package com.trackpulse.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.trackpulse.app.LocalSession
import com.trackpulse.app.data.ApiProvider
import com.trackpulse.app.data.Device
import com.trackpulse.app.data.Event
import com.trackpulse.app.data.LiveMessage
import com.trackpulse.app.data.ServiceLocator
import com.trackpulse.app.data.safeCall
import com.trackpulse.app.ui.EmptyState
import com.trackpulse.app.ui.ErrorBar
import com.trackpulse.app.ui.LoadingRow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class EventsViewModel(val provider: ApiProvider) : ViewModel() {
    private val _devices = MutableStateFlow<List<Device>>(emptyList())
    val devices: StateFlow<List<Device>> = _devices.asStateFlow()

    private val _imei = MutableStateFlow<String?>(null)
    val imei: StateFlow<String?> = _imei.asStateFlow()

    private val _events = MutableStateFlow<List<Event>>(emptyList())
    val events: StateFlow<List<Event>> = _events.asStateFlow()

    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    var serverUrl = ""

    fun attach(url: String) {
        serverUrl = url
        if (_devices.value.isEmpty() && url.isNotBlank()) {
            viewModelScope.launch {
                val dev = safeCall(provider, { it.devices() }, serverUrl).getOrNull()
                if (dev != null) {
                    _devices.value = dev.devices
                    refresh()
                }
            }
        }
    }

    fun setImei(v: String?) {
        _imei.value = v
        refresh()
    }

    fun refresh() {
        if (serverUrl.isBlank()) return
        viewModelScope.launch {
            _loading.value = true
            _error.value = null
            safeCall(provider, { it.events(_imei.value, limit = 200) }, serverUrl)
                .onSuccess { _events.value = it.events }
                .onFailure { _error.value = it.message }
            _loading.value = false
        }
    }

    fun prepend(event: Event) {
        if (_imei.value != null && event.imei != _imei.value) return
        _events.value = (listOf(event) + _events.value).take(200)
    }

    fun clearError() {
        _error.value = null
    }
}

object EventsVmFactory : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        val provider = ServiceLocator.provider ?: error("ServiceLocator not initialized")
        return EventsViewModel(provider) as T
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EventsScreen(vm: EventsViewModel = viewModel(factory = EventsVmFactory)) {
    val session = LocalSession.current
    val serverUrl by session.serverUrl.collectAsState()
    val devices by vm.devices.collectAsState()
    val imei by vm.imei.collectAsState()
    val events by vm.events.collectAsState()
    val loading by vm.loading.collectAsState()
    val error by vm.error.collectAsState()
    val wsMessage by session.ws.messages.collectAsState()

    LaunchedEffect(serverUrl) { vm.attach(serverUrl) }
    LaunchedEffect(wsMessage) {
        val m = wsMessage
        if (m is LiveMessage.EventUpdate) vm.prepend(m.event)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Events", fontWeight = FontWeight.Bold) },
                actions = {
                    IconButton(onClick = { vm.refresh() }) {
                        Icon(Icons.Filled.Refresh, contentDescription = "Reload")
                    }
                }
            )
        }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (error != null) {
                ErrorBar(error!!, onRetry = { vm.refresh() }, onDismiss = { vm.clearError() })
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
                        value = devices.find { it.imei == imei }?.displayName ?: "All devices",
                        onValueChange = {}, readOnly = true,
                        label = { Text("Device filter") },
                        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
                        modifier = Modifier.menuAnchor(MenuAnchorType.PrimaryNotEditable).fillMaxWidth()
                    )
                    ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                        DropdownMenuItem(
                            text = { Text("All devices") },
                            onClick = { vm.setImei(null); expanded = false }
                        )
                        devices.forEach { d ->
                            DropdownMenuItem(
                                text = { Text(d.displayName) },
                                onClick = { vm.setImei(d.imei); expanded = false }
                            )
                        }
                    }
                }
            }
            if (loading && events.isEmpty()) {
                LoadingRow("Loading events…")
            }
            if (events.isEmpty() && !loading) {
                EmptyState(
                    "No events",
                    "Overspeed, idle, geofence and online/offline alerts appear here."
                )
            } else {
                LazyColumn(modifier = Modifier.fillMaxSize()) {
                    items(events, key = { ((it.id ?: 0L).toString() + it.timestamp_ms + it.eventType) }) { e ->
                        EventRow(event = e)
                    }
                }
            }
        }
    }
}
