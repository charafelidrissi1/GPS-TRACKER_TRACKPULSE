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
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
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
import com.trackpulse.app.data.ServiceLocator
import com.trackpulse.app.data.retrofitCall
import com.trackpulse.app.data.safeCall
import com.trackpulse.app.ui.ConfirmDialog
import com.trackpulse.app.ui.EmptyState
import com.trackpulse.app.ui.ErrorBar
import com.trackpulse.app.ui.LoadingRow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class DevicesViewModel(val provider: ApiProvider) : ViewModel() {
    private val _devices = MutableStateFlow<List<Device>>(emptyList())
    val devices: StateFlow<List<Device>> = _devices.asStateFlow()

    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    private val _query = MutableStateFlow("")
    val query: StateFlow<String> = _query.asStateFlow()

    var serverUrl = ""

    fun attach(url: String) {
        serverUrl = url
        if (_devices.value.isEmpty() && url.isNotBlank()) refresh()
    }

    fun setQuery(q: String) {
        _query.value = q
    }

    fun refresh() {
        if (serverUrl.isBlank()) return
        viewModelScope.launch {
            _loading.value = true
            _error.value = null
            safeCall(provider, { it.devices() }, serverUrl)
                .onSuccess { _devices.value = it.devices }
                .onFailure { _error.value = it.message }
            _loading.value = false
        }
    }

    fun add(imei: String, name: String, done: (Boolean) -> Unit) {
        viewModelScope.launch {
            val res = retrofitCall(
                provider, serverUrl,
                call = { api -> api.createDevice(mapOf("imei" to imei, "name" to name)) }
            )()
            res.onSuccess { refresh(); done(true) }
                .onFailure { _error.value = it.message; done(false) }
        }
    }

    fun rename(imei: String, name: String, done: () -> Unit) {
        viewModelScope.launch {
            val res = retrofitCall(
                provider, serverUrl,
                call = { api -> api.renameDevice(imei, mapOf("name" to name)) }
            )()
            res.onSuccess { refresh(); done() }
                .onFailure { _error.value = it.message }
        }
    }

    fun delete(imei: String) {
        viewModelScope.launch {
            runCatching {
                provider.apiFor(ApiProvider.normalizeServerUrl(serverUrl)).deleteDevice(imei)
            }
            refresh()
        }
    }

    fun clearError() {
        _error.value = null
    }
}

object DevicesVmFactory : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        val provider = ServiceLocator.provider ?: error("ServiceLocator not initialized")
        return DevicesViewModel(provider) as T
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DevicesScreen(
    vm: DevicesViewModel = viewModel(factory = DevicesVmFactory),
    onOpenExpenses: (String) -> Unit = {}
) {
    val session = LocalSession.current
    val serverUrl by session.serverUrl.collectAsState()
    val user by session.user.collectAsState()
    val devices by vm.devices.collectAsState()
    val loading by vm.loading.collectAsState()
    val error by vm.error.collectAsState()
    val query by vm.query.collectAsState()

    var showAdd by remember { mutableStateOf(false) }
    var addImei by remember { mutableStateOf("") }
    var addName by remember { mutableStateOf("") }
    var renaming by remember { mutableStateOf<Device?>(null) }
    var renameText by remember { mutableStateOf("") }
    var deleting by remember { mutableStateOf<Device?>(null) }

    LaunchedEffect(serverUrl) { vm.attach(serverUrl) }

    if (user != null && !user!!.isAdmin) {
        EmptyState("Admin only", "Device registry requires an admin account.")
        return
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Devices", fontWeight = FontWeight.Bold) },
                actions = {
                    IconButton(onClick = { vm.refresh() }) {
                        Icon(Icons.Filled.Refresh, contentDescription = "Reload")
                    }
                }
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = { showAdd = true }) {
                Icon(Icons.Filled.Add, contentDescription = "Add device")
            }
        }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (error != null) {
                ErrorBar(error!!, onRetry = { vm.refresh() }, onDismiss = { vm.clearError() })
            }
            OutlinedTextField(
                value = query, onValueChange = { vm.setQuery(it) },
                label = { Text("Search IMEI or name") }, singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)
            )
            if (loading && devices.isEmpty()) {
                LoadingRow("Loading devices…")
            }
            val visible = devices.filter {
                query.isBlank() || it.imei.contains(query, true) ||
                    (it.name ?: "").contains(query, true)
            }
            LazyColumn(modifier = Modifier.fillMaxSize()) {
                items(visible, key = { it.imei }) { d ->
                    Card(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                        elevation = CardDefaults.cardElevation(1.dp)
                    ) {
                        Column(Modifier.padding(12.dp)) {
                            Text(d.displayName, fontWeight = FontWeight.Bold)
                            Text(d.imei, style = MaterialTheme.typography.labelMedium)
                            Text(
                                "${if (d.online) "Online" else "Offline"} • last seen ${d.last_seen}",
                                style = MaterialTheme.typography.labelSmall
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                IconButton(onClick = { renaming = d; renameText = d.name ?: "" }) {
                                    Icon(Icons.Filled.Edit, contentDescription = "Rename")
                                }
                                IconButton(onClick = { deleting = d }) {
                                    Icon(Icons.Filled.Delete, contentDescription = "Delete")
                                }
                                AssistChip(
                                    onClick = { onOpenExpenses(d.imei) },
                                    label = { Text("Expenses") }
                                )
                            }
                        }
                    }
                }
                if (visible.isEmpty() && !loading) {
                    item { EmptyState("No devices match", "Try a different search.") }
                }
            }
        }
    }

    if (showAdd) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { showAdd = false },
            title = { Text("Pre-register device") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = addImei,
                        onValueChange = { addImei = it.filter { c -> c.isDigit() }.take(15) },
                        label = { Text("IMEI (15 digits)") }, singleLine = true
                    )
                    OutlinedTextField(
                        value = addName, onValueChange = { addName = it.take(60) },
                        label = { Text("Vehicle name") }, singleLine = true
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        vm.add(addImei.trim(), addName.trim()) { ok ->
                            if (ok) {
                                showAdd = false
                                addImei = ""
                                addName = ""
                            }
                        }
                    },
                    enabled = addImei.length == 15 && addName.isNotBlank()
                ) { Text("Add") }
            },
            dismissButton = {
                androidx.compose.material3.OutlinedButton(onClick = { showAdd = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    renaming?.let { d ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { renaming = null },
            title = { Text("Rename ${d.imei}") },
            text = {
                OutlinedTextField(
                    value = renameText, onValueChange = { renameText = it.take(60) },
                    label = { Text("Vehicle name") }, singleLine = true
                )
            },
            confirmButton = {
                Button(
                    onClick = { vm.rename(d.imei, renameText.trim()) { renaming = null } },
                    enabled = renameText.trim().isNotEmpty()
                ) { Text("Save") }
            },
            dismissButton = {
                androidx.compose.material3.OutlinedButton(onClick = { renaming = null }) {
                    Text("Cancel")
                }
            }
        )
    }

    deleting?.let { d ->
        ConfirmDialog(
            title = "Delete device?",
            message = "“${d.displayName}” and ALL its positions and events will be removed.",
            onConfirm = { vm.delete(d.imei); deleting = null },
            onDismiss = { deleting = null }
        )
    }
}
