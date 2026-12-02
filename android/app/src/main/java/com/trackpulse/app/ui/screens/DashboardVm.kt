package com.trackpulse.app.ui.screens

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.trackpulse.app.data.ApiProvider
import com.trackpulse.app.data.Device
import com.trackpulse.app.data.Event
import com.trackpulse.app.data.HeatCell
import com.trackpulse.app.data.Position
import com.trackpulse.app.data.ServiceLocator
import com.trackpulse.app.data.safeCall
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

class DashboardViewModel(private val provider: ApiProvider) : ViewModel() {

    private val _devices = MutableStateFlow<List<Device>>(emptyList())
    val devices: StateFlow<List<Device>> = _devices.asStateFlow()

    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    private val _selected = MutableStateFlow<Device?>(null)
    val selected: StateFlow<Device?> = _selected.asStateFlow()

    private val _feed = MutableStateFlow<List<Event>>(emptyList())
    val feed: StateFlow<List<Event>> = _feed.asStateFlow()

    private val _heat = MutableStateFlow<List<HeatCell>>(emptyList())
    val heat: StateFlow<List<HeatCell>> = _heat.asStateFlow()

    private val _showHeat = MutableStateFlow(false)
    val showHeat: StateFlow<Boolean> = _showHeat.asStateFlow()

    private val _follow = MutableStateFlow(false)
    val follow: StateFlow<Boolean> = _follow.asStateFlow()

    private val _onlineOnly = MutableStateFlow(false)
    val onlineOnly: StateFlow<Boolean> = _onlineOnly.asStateFlow()

    /** Null = All; otherwise filter map + list to this VehicleState. */
    private val _statusFilter = MutableStateFlow<VehicleState?>(null)
    val statusFilter: StateFlow<VehicleState?> = _statusFilter.asStateFlow()

    private val _query = MutableStateFlow("")
    val query: StateFlow<String> = _query.asStateFlow()

    // Reverse-geocoded address for the selected vehicle (web vehicle bar).
    // Cached per ~100m cell, throttled to one Nominatim lookup per 15s.
    private val _address = MutableStateFlow<String?>(null)
    val address: StateFlow<String?> = _address.asStateFlow()

    private val _geofences = MutableStateFlow<List<com.trackpulse.app.data.Geofence>>(emptyList())
    val geofences: StateFlow<List<com.trackpulse.app.data.Geofence>> = _geofences.asStateFlow()

    private val _showGeofences = MutableStateFlow(false)
    val showGeofences: StateFlow<Boolean> = _showGeofences.asStateFlow()

    private val addrCache = mutableMapOf<String, String>()
    private var addrLastAt = 0L
    private var addrFor = ""
    private val geoHttp = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .build()

    private var serverUrl: String = ""
    private var attached = false
    private var refreshJob: Job? = null

    fun attach(url: String, store: com.trackpulse.app.data.SessionStore? = null) {
        serverUrl = url
        if (!attached) {
            attached = true
            // Instant cold-start: render last-known fleet from local cache first.
            if (store != null) {
                viewModelScope.launch(Dispatchers.IO) {
                    runCatching {
                        val json: String = store.cachedDevicesJson.first()
                        if (json.isNotBlank()) {
                            val parsed: com.trackpulse.app.data.DeviceList? =
                                com.google.gson.Gson().fromJson(json, com.trackpulse.app.data.DeviceList::class.java)
                            val list: List<Device> = parsed?.devices ?: emptyList()
                            if (list.isNotEmpty()) _devices.value = list
                        }
                    }
                }
            }
            refresh(store)
        }
    }

    fun detach() {
        attached = false
    }

    fun refresh(store: com.trackpulse.app.data.SessionStore? = null) {
        if (serverUrl.isBlank()) return
        // Cancel an in-flight refresh (e.g. pull-to-refresh spam) and fetch
        // devices + events concurrently — roughly halves load time.
        refreshJob?.cancel()
        refreshJob = viewModelScope.launch {
            _loading.value = true
            _error.value = null
            val devDeferred = async(Dispatchers.IO) { safeCall(provider, { it.devices() }, serverUrl) }
            val evDeferred = async(Dispatchers.IO) { safeCall(provider, { it.events(limit = 30) }, serverUrl) }
            devDeferred.await().onSuccess { list ->
                _devices.value = list.devices
                _selected.value?.let { sel ->
                    _selected.value = list.devices.find { it.imei == sel.imei }
                }
                // Persist fleet snapshot for the next cold start (offline cache).
                if (store != null && list.devices.isNotEmpty()) {
                    runCatching {
                        val json = com.google.gson.Gson().toJson(
                            com.trackpulse.app.data.DeviceList(list.devices.take(200))
                        )
                        store.setCachedDevicesJson(json)
                    }
                }
            }.onFailure { _error.value = it.message }
            evDeferred.await().onSuccess { _feed.value = it.events }
            if (_showHeat.value) loadHeat()
            if (_showGeofences.value) loadGeofences()
            _loading.value = false
        }
    }

    fun select(device: Device?) {
        _selected.value = device
        if (device?.latest != null) {
            loadAddress(device.latest!!)
        } else {
            _address.value = null
            addrFor = ""
        }
    }

    /** Select by IMEI before the device list loads (notification deep link). */
    fun selectStub(imei: String) {
        val known = _devices.value.find { it.imei == imei }
        if (known != null) {
            select(known)
            return
        }
        _selected.value = Device(imei = imei, name = null, online = false)
    }

    fun setQuery(q: String) {
        _query.value = q
    }

    fun toggleOnlineOnly() {
        _onlineOnly.value = !_onlineOnly.value
    }

    fun toggleStatusFilter(s: VehicleState?) {
        _statusFilter.value = if (_statusFilter.value == s) null else s
    }

    fun toggleFollow() {
        _follow.value = !_follow.value
    }

    fun toggleHeat() {
        _showHeat.value = !_showHeat.value
        if (_showHeat.value) loadHeat() else _heat.value = emptyList()
    }

    fun toggleGeofences() {
        _showGeofences.value = !_showGeofences.value
        if (_showGeofences.value) loadGeofences()
    }

    private fun loadGeofences() {
        viewModelScope.launch {
            val res = safeCall(provider, { it.geofences() }, serverUrl).getOrNull()
            if (res != null) _geofences.value = res.geofences
        }
    }

    private fun loadHeat() {
        viewModelScope.launch {
            val res = safeCall(
                provider,
                { it.heatmap(limit = 5000, kind = "speeding") },
                serverUrl
            ).getOrNull()
            if (res != null) _heat.value = res.cells
        }
    }

    fun applyLivePosition(pos: Position) {
        _devices.value = _devices.value.map { d ->
            if (d.imei == pos.imei) d.copy(latest = pos, online = true) else d
        }
        _selected.value?.let { sel ->
            if (sel.imei == pos.imei) {
                _selected.value = sel.copy(latest = pos, online = true)
                loadAddress(pos)
            }
        }
    }

    fun prependEvent(event: Event) {
        _feed.value = (listOf(event) + _feed.value).take(50)
    }

    fun clearError() {
        _error.value = null
    }

    /** Reverse-geocode via Nominatim (OSM usage policy: cached + throttled). */
    fun loadAddress(pos: Position) {
        val key4 = "%.4f,%.4f".format(pos.latitude, pos.longitude)
        val key3 = "%.3f,%.3f".format(pos.latitude, pos.longitude)
        val hit = addrCache[key4] ?: addrCache[key3]
        if (hit != null) {
            _address.value = hit
            return
        }
        // Fallback coords immediately; fresh lookup at most once per 15s.
        _address.value = "%.5f, %.5f".format(pos.latitude, pos.longitude)
        val now = System.currentTimeMillis()
        if (now - addrLastAt < 15_000) return
        addrLastAt = now
        val mine = "${pos.imei}@$key4"
        addrFor = mine
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val req = Request.Builder()
                    .url("https://nominatim.openstreetmap.org/reverse?format=jsonv2&lat=${pos.latitude}&lon=${pos.longitude}&zoom=16")
                    .header("User-Agent", "TrackPulse-Android/1.0")
                    .build()
                geoHttp.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@launch
                    val body = resp.body?.string() ?: return@launch
                    val label = JSONObject(body).optString("display_name", "")
                    if (label.isNotBlank()) {
                        addrCache[key4] = label
                        addrCache[key3] = label
                    }
                    if (addrFor == mine) {
                        _address.value = label.ifBlank { "%.5f, %.5f".format(pos.latitude, pos.longitude) }
                    }
                }
            } catch (_: Exception) {
                // Keep coords fallback.
            }
        }
    }
}

object DashboardVmFactory : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        val provider = ServiceLocator.provider ?: error("ServiceLocator not initialized")
        return DashboardViewModel(provider) as T
    }
}
