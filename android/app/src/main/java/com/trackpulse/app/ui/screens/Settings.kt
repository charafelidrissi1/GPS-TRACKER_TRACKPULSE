package com.trackpulse.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.trackpulse.app.LocalSession
import com.trackpulse.app.data.ApiProvider
import com.trackpulse.app.data.AppSettings
import com.trackpulse.app.data.ServiceLocator
import com.trackpulse.app.data.safeCall
import com.trackpulse.app.ui.EmptyState
import com.trackpulse.app.ui.ErrorBar
import com.trackpulse.app.ui.LoadingRow
import com.trackpulse.app.ui.OkBanner
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class SettingsViewModel(val provider: ApiProvider) : ViewModel() {
    private val _settings = MutableStateFlow<AppSettings?>(null)
    val settings: StateFlow<AppSettings?> = _settings.asStateFlow()

    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading.asStateFlow()

    private val _saving = MutableStateFlow(false)
    val saving: StateFlow<Boolean> = _saving.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    private val _notice = MutableStateFlow<String?>(null)
    val notice: StateFlow<String?> = _notice.asStateFlow()

    var serverUrl = ""

    fun attach(url: String) {
        serverUrl = url
        if (_settings.value == null && url.isNotBlank()) load()
    }

    fun load() {
        if (serverUrl.isBlank()) return
        viewModelScope.launch {
            _loading.value = true
            _error.value = null
            safeCall(provider, { it.settings() }, serverUrl)
                .onSuccess { _settings.value = it }
                .onFailure { _error.value = it.message }
            _loading.value = false
        }
    }

    fun save(next: AppSettings) {
        if (serverUrl.isBlank()) return
        viewModelScope.launch {
            _saving.value = true
            _error.value = null
            try {
                val res = provider.apiFor(ApiProvider.normalizeServerUrl(serverUrl))
                    .updateSettings(next)
                if (res.isSuccessful && res.body() != null) {
                    _settings.value = res.body()
                    _notice.value = "Settings saved — maps need a page reload on web; Android picks the key up live."
                } else {
                    _error.value = res.errorBody()?.string() ?: "Could not save settings"
                }
            } catch (e: Exception) {
                _error.value = e.message
            }
            _saving.value = false
        }
    }

    fun clearError() {
        _error.value = null
    }

    fun clearNotice() {
        _notice.value = null
    }
}

object SettingsVmFactory : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        val provider = ServiceLocator.provider ?: error("ServiceLocator not initialized")
        return SettingsViewModel(provider) as T
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    onLogout: () -> Unit,
    vm: SettingsViewModel = viewModel(factory = SettingsVmFactory)
) {
    val session = LocalSession.current
    val serverUrl by session.serverUrl.collectAsState()
    val themeMode by session.store.themeMode.collectAsState(initial = "system")
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val user by session.user.collectAsState()
    val settings by vm.settings.collectAsState()
    val loading by vm.loading.collectAsState()
    val saving by vm.saving.collectAsState()
    val error by vm.error.collectAsState()
    val notice by vm.notice.collectAsState()

    var serverEdit by remember(serverUrl) { mutableStateOf(serverUrl) }
    var pwCurrent by remember { mutableStateOf("") }
    var pwNext by remember { mutableStateOf("") }
    var pwConfirm by remember { mutableStateOf("") }
    var pwMsg by remember { mutableStateOf<String?>(null) }

    var platform by remember(settings) { mutableStateOf(settings?.platform_name ?: "") }
    var overspeed by remember(settings) { mutableStateOf(settings?.overspeed_kmh?.toString() ?: "80") }
    var onlineMin by remember(settings) {
        mutableStateOf(((settings?.online_timeout_seconds ?: 300L) / 60).toString())
    }
    var idleMin by remember(settings) {
        mutableStateOf((settings?.idle_threshold_minutes ?: 15L).toString())
    }
    var mapsKey by remember(settings) { mutableStateOf(settings?.google_maps_api_key ?: "") }
    var themeAdmin by remember(settings) { mutableStateOf(settings?.theme ?: "auto") }
    var mapsProvider by remember(settings) { mutableStateOf(settings?.map_provider ?: "osm") }
    var langAdmin by remember(settings) { mutableStateOf(settings?.language ?: "en") }
    val appLang by session.store.appLang.collectAsState(initial = "system")
    val alertsEnabled by session.store.alertsEnabled.collectAsState(initial = true)
    val criticalAlarm by session.store.criticalAlarm.collectAsState(initial = true)
    val backgroundAlerts by session.store.backgroundAlertsEnabled.collectAsState(initial = false)

    LaunchedEffect(serverUrl) { vm.attach(serverUrl) }

    Scaffold(
        topBar = { TopAppBar(title = { Text("Settings", fontWeight = FontWeight.Bold) }) }
    ) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding)
                .verticalScroll(rememberScrollState()).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (error != null) {
                ErrorBar(error!!, onRetry = { vm.load() }, onDismiss = { vm.clearError() })
            }
            if (notice != null) {
                OkBanner(notice!!)
                LaunchedEffect(notice) {
                    kotlinx.coroutines.delay(3000)
                    vm.clearNotice()
                }
            }

            Card(elevation = CardDefaults.cardElevation(1.dp)) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Server", fontWeight = FontWeight.Bold)
                    Text(
                        "Signed in as ${user?.username ?: "…"} (${user?.role ?: "…"})",
                        style = MaterialTheme.typography.labelMedium
                    )
                    OutlinedTextField(
                        value = serverEdit, onValueChange = { serverEdit = it },
                        label = { Text("Server URL") }, singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { session.setServerUrl(serverEdit) },
                            enabled = serverEdit.trim() != serverUrl
                        ) { Text("Apply server URL") }
                        OutlinedButton(
                            onClick = {
                                serverEdit = com.trackpulse.app.BuildConfig.DEFAULT_SERVER_URL
                                session.setServerUrl(com.trackpulse.app.BuildConfig.DEFAULT_SERVER_URL)
                            }
                        ) { Text("Reset to default") }
                    }
                    Text(
                        "Default: ${com.trackpulse.app.BuildConfig.DEFAULT_SERVER_URL}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Card(elevation = CardDefaults.cardElevation(1.dp)) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Alert Notifications", fontWeight = FontWeight.Bold)
                    Text(
                        "System notifications for overspeed, geofence enter/exit, ignition, tow/vibration and low battery.",
                        style = MaterialTheme.typography.labelMedium
                    )
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        androidx.compose.material3.Switch(
                            checked = alertsEnabled,
                            onCheckedChange = { scope.launch { session.store.setAlertsEnabled(it) } }
                        )
                        Text(if (alertsEnabled) "On" else "Off")
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        androidx.compose.material3.Switch(
                            checked = criticalAlarm,
                            onCheckedChange = { scope.launch { session.store.setCriticalAlarm(it) } }
                        )
                        Column {
                            Text(if (criticalAlarm) "Critical Alarm Tone: On" else "Critical Alarm Tone: Off")
                            Text(
                                "Siren-grade alarm sound for tow / vibration.",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        androidx.compose.material3.Switch(
                            checked = backgroundAlerts,
                            onCheckedChange = { on ->
                                scope.launch {
                                    session.store.setBackgroundAlertsEnabled(on)
                                    val ctx = session.store.context()
                                    if (on) {
                                        com.trackpulse.app.data.TrackPulseMonitorService.start(ctx)
                                    } else {
                                        com.trackpulse.app.data.TrackPulseMonitorService.stop(ctx)
                                    }
                                }
                            }
                        )
                        Column {
                            Text(if (backgroundAlerts) "Background Alert Monitoring: On" else "Background Alert Monitoring: Off")
                            Text(
                                "Keeps a lightweight status notification active so tow, ignition and geofence alerts fire even when the app is closed or the screen is off.",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            Card(elevation = CardDefaults.cardElevation(1.dp)) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Appearance", fontWeight = FontWeight.Bold)
                    Text(
                        "App theme — System/Auto follow the OS, Ocean is deep-blue dark (web parity).",
                        style = MaterialTheme.typography.labelMedium
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("system" to "System", "auto" to "Auto", "light" to "Light", "dark" to "Dark", "ocean" to "Ocean").forEach { (value, label) ->
                            androidx.compose.material3.FilterChip(
                                selected = themeMode == value,
                                onClick = {
                                    scope.launch { session.store.setThemeMode(value) }
                                },
                                label = { Text(label) }
                            )
                        }
                    }
                }
            }

            Card(elevation = CardDefaults.cardElevation(1.dp)) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Language", fontWeight = FontWeight.Bold)
                    Text(
                        "App language (EN/FR/AR, mirrors web Settings → Language). System = English.",
                        style = MaterialTheme.typography.labelMedium
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("system" to "System", "en" to "EN", "fr" to "FR", "ar" to "ع").forEach { (value, label) ->
                            androidx.compose.material3.FilterChip(
                                selected = appLang == value,
                                onClick = {
                                    scope.launch { session.store.setAppLang(value) }
                                },
                                label = { Text(label) }
                            )
                        }
                    }
                }
            }

            Card(elevation = CardDefaults.cardElevation(1.dp)) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Change my password", fontWeight = FontWeight.Bold)
                    OutlinedTextField(
                        value = pwCurrent, onValueChange = { pwCurrent = it },
                        label = { Text("Current password") }, singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = pwNext, onValueChange = { pwNext = it },
                        label = { Text("New password (min 8)") }, singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = pwConfirm, onValueChange = { pwConfirm = it },
                        label = { Text("Confirm new password") }, singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (pwMsg != null) {
                        Text(pwMsg!!, style = MaterialTheme.typography.bodyMedium)
                    }
                    Button(
                        onClick = {
                            session.changePassword(pwCurrent, pwNext) { res ->
                                pwMsg = res.fold(
                                    onSuccess = {
                                        pwCurrent = ""
                                        pwNext = ""
                                        pwConfirm = ""
                                        "Password changed; other sessions were signed out."
                                    },
                                    onFailure = { "Failed: ${it.message}" }
                                )
                            }
                        },
                        enabled = pwCurrent.isNotEmpty() && pwNext.length >= 8 && pwNext == pwConfirm
                    ) { Text("Change password") }
                }
            }

            if (user?.isAdmin == true) {
                Card(elevation = CardDefaults.cardElevation(1.dp)) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Platform (admin)", fontWeight = FontWeight.Bold)
                        if (loading && settings == null) {
                            LoadingRow("Loading settings…")
                        } else if (settings == null) {
                            EmptyState("No settings", "Reload to try again.")
                        } else {
                            OutlinedTextField(
                                value = platform, onValueChange = { platform = it.take(60) },
                                label = { Text("Platform name") }, singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedTextField(
                                value = overspeed, onValueChange = { overspeed = it.filter { c -> c.isDigit() }.take(3) },
                                label = { Text("Overspeed threshold (km/h, 1–300)") }, singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedTextField(
                                value = onlineMin, onValueChange = { onlineMin = it.filter { c -> c.isDigit() }.take(4) },
                                label = { Text("Online timeout (minutes, 1–1440)") }, singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedTextField(
                                value = idleMin, onValueChange = { idleMin = it.filter { c -> c.isDigit() }.take(3) },
                                label = { Text("Idle threshold (minutes, 5–180)") }, singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedTextField(
                                value = mapsKey, onValueChange = { mapsKey = it.trim().take(300) },
                                label = { Text("Google Maps API key (browser key)") }, singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            Text("Map provider (OSM free, Google needs key)", fontWeight = FontWeight.Bold)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf("osm" to "OSM", "google" to "Google").forEach { (value, label) ->
                                    androidx.compose.material3.FilterChip(
                                        selected = mapsProvider == value,
                                        onClick = { mapsProvider = value },
                                        label = { Text(label) }
                                    )
                                }
                            }
                            Text("Platform theme (admin default)", fontWeight = FontWeight.Bold)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf("auto" to "Auto", "light" to "Light", "dark" to "Dark", "ocean" to "Ocean").forEach { (value, label) ->
                                    androidx.compose.material3.FilterChip(
                                        selected = themeAdmin == value,
                                        onClick = { themeAdmin = value },
                                        label = { Text(label) }
                                    )
                                }
                            }
                            Text("Platform language (admin default)", fontWeight = FontWeight.Bold)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf("en" to "EN", "fr" to "FR", "ar" to "ع").forEach { (value, label) ->
                                    androidx.compose.material3.FilterChip(
                                        selected = langAdmin == value,
                                        onClick = { langAdmin = value },
                                        label = { Text(label) }
                                    )
                                }
                            }
                            Button(
                                onClick = {
                                    vm.save(
                                        AppSettings(
                                            platform_name = platform.trim(),
                                            overspeed_kmh = overspeed.toIntOrNull()?.coerceIn(1, 300) ?: 80,
                                            online_timeout_seconds = (onlineMin.toLongOrNull()?.coerceIn(1, 1440) ?: 5L) * 60,
                                            idle_threshold_minutes = idleMin.toLongOrNull()?.coerceIn(5, 180) ?: 15L,
                                            google_maps_api_key = mapsKey.trim(),
                                            theme = themeAdmin,
                                            map_provider = mapsProvider,
                                            language = langAdmin
                                        )
                                    )
                                },
                                enabled = !saving && platform.trim().isNotEmpty()
                            ) { Text(if (saving) "Saving…" else "Save settings") }
                        }
                    }
                }
            }

            OutlinedButton(onClick = onLogout, modifier = Modifier.fillMaxWidth()) {
                Text("Sign out")
            }
        }
    }
}
