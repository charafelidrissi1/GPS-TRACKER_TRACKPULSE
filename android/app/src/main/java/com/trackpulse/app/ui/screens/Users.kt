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
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.FilterChip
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
import com.google.gson.JsonObject
import com.trackpulse.app.LocalSession
import com.trackpulse.app.data.ApiProvider
import com.trackpulse.app.data.ServiceLocator
import com.trackpulse.app.data.User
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

class UsersViewModel(val provider: ApiProvider) : ViewModel() {
    private val _users = MutableStateFlow<List<User>>(emptyList())
    val users: StateFlow<List<User>> = _users.asStateFlow()

    private val _allImeis = MutableStateFlow<List<String>>(emptyList())
    val allImeis: StateFlow<List<String>> = _allImeis.asStateFlow()

    private val _assigned = MutableStateFlow<Map<Long, List<String>>>(emptyMap())
    val assigned: StateFlow<Map<Long, List<String>>> = _assigned.asStateFlow()

    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    var serverUrl = ""

    fun attach(url: String) {
        serverUrl = url
        if (_users.value.isEmpty() && url.isNotBlank()) refresh()
    }

    fun refresh() {
        if (serverUrl.isBlank()) return
        viewModelScope.launch {
            _loading.value = true
            _error.value = null
            safeCall(provider, { it.users() }, serverUrl)
                .onSuccess { _users.value = it.users }
                .onFailure { _error.value = it.message }
            val dev = safeCall(provider, { it.devices() }, serverUrl).getOrNull()
            if (dev != null) _allImeis.value = dev.devices.map { it.imei }
            _loading.value = false
        }
    }

    fun loadAssignments(userId: Long) {
        viewModelScope.launch {
            val res = safeCall(provider, { it.userDevices(userId) }, serverUrl).getOrNull()
            if (res != null) {
                _assigned.value = _assigned.value + (userId to res.devices)
            }
        }
    }

    fun toggleAssignment(userId: Long, imei: String, has: Boolean) {
        viewModelScope.launch {
            if (has) {
                runCatching {
                    provider.apiFor(ApiProvider.normalizeServerUrl(serverUrl))
                        .unassignUserDevice(userId, imei)
                }
            } else {
                runCatching {
                    provider.apiFor(ApiProvider.normalizeServerUrl(serverUrl))
                        .assignUserDevice(userId, mapOf("imei" to imei))
                }
            }
            loadAssignments(userId)
        }
    }

    fun create(username: String, password: String, role: String, done: (Boolean) -> Unit) {
        viewModelScope.launch {
            val res = retrofitCall(
                provider, serverUrl,
                call = { api ->
                    api.createUser(mapOf("username" to username, "password" to password, "role" to role))
                }
            )()
            res.onSuccess { refresh(); done(true) }
                .onFailure { _error.value = it.message; done(false) }
        }
    }

    fun setRole(u: User, role: String) {
        viewModelScope.launch {
            val body = JsonObject().apply { addProperty("role", role) }
            runCatching {
                provider.apiFor(ApiProvider.normalizeServerUrl(serverUrl)).updateUser(u.id, body)
            }
            refresh()
        }
    }

    fun setActive(u: User, active: Boolean) {
        viewModelScope.launch {
            val body = JsonObject().apply { addProperty("active", active) }
            val res = runCatching {
                provider.apiFor(ApiProvider.normalizeServerUrl(serverUrl)).updateUser(u.id, body)
            }.getOrNull()
            if (res?.isSuccessful == false) {
                _error.value = "Could not update (last admin is protected)"
            }
            refresh()
        }
    }

    fun resetPassword(u: User, password: String, done: (Boolean) -> Unit) {
        viewModelScope.launch {
            val body = JsonObject().apply { addProperty("password", password) }
            val res = runCatching {
                provider.apiFor(ApiProvider.normalizeServerUrl(serverUrl)).updateUser(u.id, body)
            }.getOrNull()
            if (res?.isSuccessful == true) done(true)
            else {
                _error.value = "Could not reset password"
                done(false)
            }
        }
    }

    fun delete(id: Long) {
        viewModelScope.launch {
            runCatching {
                provider.apiFor(ApiProvider.normalizeServerUrl(serverUrl)).deleteUser(id)
            }
            refresh()
        }
    }

    fun clearError() {
        _error.value = null
    }
}

object UsersVmFactory : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        val provider = ServiceLocator.provider ?: error("ServiceLocator not initialized")
        return UsersViewModel(provider) as T
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UsersScreen(vm: UsersViewModel = viewModel(factory = UsersVmFactory)) {
    val session = LocalSession.current
    val serverUrl by session.serverUrl.collectAsState()
    val me by session.user.collectAsState()
    val users by vm.users.collectAsState()
    val allImeis by vm.allImeis.collectAsState()
    val assigned by vm.assigned.collectAsState()
    val loading by vm.loading.collectAsState()
    val error by vm.error.collectAsState()

    var showAdd by remember { mutableStateOf(false) }
    var addName by remember { mutableStateOf("") }
    var addPass by remember { mutableStateOf("") }
    var addRole by remember { mutableStateOf("viewer") }
    var expandedUser by remember { mutableStateOf<Long?>(null) }
    var pwFor by remember { mutableStateOf<User?>(null) }
    var pwText by remember { mutableStateOf("") }
    var deleting by remember { mutableStateOf<User?>(null) }
    var roleExpanded by remember { mutableStateOf(false) }

    LaunchedEffect(serverUrl) { vm.attach(serverUrl) }

    if (me != null && !me!!.isAdmin) {
        EmptyState("Admin only", "User management requires an admin account.")
        return
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Users", fontWeight = FontWeight.Bold) },
                actions = {
                    IconButton(onClick = { vm.refresh() }) {
                        Icon(Icons.Filled.Refresh, contentDescription = "Reload")
                    }
                }
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = { showAdd = true }) {
                Icon(Icons.Filled.Add, contentDescription = "Add user")
            }
        }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (error != null) {
                ErrorBar(error!!, onRetry = { vm.refresh() }, onDismiss = { vm.clearError() })
            }
            if (loading && users.isEmpty()) LoadingRow("Loading users…")
            LazyColumn(modifier = Modifier.fillMaxSize()) {
                items(users, key = { it.id }) { u ->
                    Card(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                        elevation = CardDefaults.cardElevation(1.dp)
                    ) {
                        Column(Modifier.padding(12.dp)) {
                            Row {
                                Column(Modifier.weight(1f)) {
                                    Text(u.username, fontWeight = FontWeight.Bold)
                                    Text(
                                        "${u.role} • ${if (u.active) "active" else "disabled"}" +
                                            (if (me?.id == u.id) " • you" else ""),
                                        style = MaterialTheme.typography.labelSmall
                                    )
                                }
                                IconButton(
                                    onClick = { deleting = u },
                                    enabled = me?.id != u.id
                                ) {
                                    Icon(Icons.Filled.Delete, contentDescription = "Delete")
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                FilterChip(
                                    selected = u.role == "admin",
                                    onClick = {
                                        vm.setRole(u, if (u.role == "admin") "viewer" else "admin")
                                    },
                                    label = { Text(if (u.role == "admin") "Admin" else "Make admin") },
                                    enabled = me?.id != u.id
                                )
                                FilterChip(
                                    selected = u.active,
                                    onClick = { vm.setActive(u, !u.active) },
                                    label = { Text(if (u.active) "Active" else "Disabled") },
                                    enabled = me?.id != u.id
                                )
                                FilterChip(
                                    selected = false,
                                    onClick = { pwFor = u; pwText = "" },
                                    label = { Text("Reset pw") },
                                    enabled = me?.id != u.id
                                )
                                FilterChip(
                                    selected = expandedUser == u.id,
                                    onClick = {
                                        if (expandedUser == u.id) expandedUser = null
                                        else {
                                            expandedUser = u.id
                                            vm.loadAssignments(u.id)
                                        }
                                    },
                                    label = { Text("Devices") }
                                )
                            }
                            if (expandedUser == u.id) {
                                val have = assigned[u.id] ?: emptyList()
                                if (allImeis.isEmpty()) {
                                    Text("No devices registered.", style = MaterialTheme.typography.labelSmall)
                                }
                                allImeis.forEach { imei ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(imei, style = MaterialTheme.typography.bodySmall)
                                        FilterChip(
                                            selected = have.contains(imei),
                                            onClick = { vm.toggleAssignment(u.id, imei, have.contains(imei)) },
                                            label = { Text(if (have.contains(imei)) "Assigned" else "Assign") }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAdd) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { showAdd = false },
            title = { Text("Create user") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = addName, onValueChange = { addName = it }, label = { Text("Username") }, singleLine = true)
                    OutlinedTextField(value = addPass, onValueChange = { addPass = it }, label = { Text("Password (min 8)") }, singleLine = true)
                    ExposedDropdownMenuBox(expanded = roleExpanded, onExpandedChange = { roleExpanded = !roleExpanded }) {
                        OutlinedTextField(
                            value = addRole, onValueChange = {}, readOnly = true,
                            label = { Text("Role") },
                            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(roleExpanded) },
                            modifier = Modifier.menuAnchor(MenuAnchorType.PrimaryNotEditable).fillMaxWidth()
                        )
                        ExposedDropdownMenu(expanded = roleExpanded, onDismissRequest = { roleExpanded = false }) {
                            DropdownMenuItem(text = { Text("viewer") }, onClick = { addRole = "viewer"; roleExpanded = false })
                            DropdownMenuItem(text = { Text("admin") }, onClick = { addRole = "admin"; roleExpanded = false })
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        vm.create(addName.trim(), addPass, addRole) { ok ->
                            if (ok) {
                                showAdd = false
                                addName = ""
                                addPass = ""
                            }
                        }
                    },
                    enabled = addName.trim().length >= 3 && addPass.length >= 8
                ) { Text("Create") }
            },
            dismissButton = {
                androidx.compose.material3.OutlinedButton(onClick = { showAdd = false }) { Text("Cancel") }
            }
        )
    }

    pwFor?.let { u ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { pwFor = null },
            title = { Text("Reset password") },
            text = {
                OutlinedTextField(
                    value = pwText, onValueChange = { pwText = it },
                    label = { Text("New password for ${u.username}") }, singleLine = true
                )
            },
            confirmButton = {
                Button(
                    onClick = { vm.resetPassword(u, pwText) { ok -> if (ok) pwFor = null } },
                    enabled = pwText.length >= 8
                ) { Text("Reset") }
            },
            dismissButton = {
                androidx.compose.material3.OutlinedButton(onClick = { pwFor = null }) { Text("Cancel") }
            }
        )
    }

    deleting?.let { u ->
        ConfirmDialog(
            title = "Delete user?",
            message = "“${u.username}” will be removed.",
            onConfirm = { vm.delete(u.id); deleting = null },
            onDismiss = { deleting = null }
        )
    }
}
