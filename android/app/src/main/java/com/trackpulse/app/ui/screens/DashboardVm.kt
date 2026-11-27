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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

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

    private val _query = MutableStateFlow("")
    val query: StateFlow<String> = _query.asStateFlow()

    private var serverUrl: String = ""
    private var attached = false

    fun attach(url: String) {
        serverUrl = url
        if (!attached) {
            attached = true
            refresh()
        }
    }

    fun detach() {
        attached = false
    }

    fun refresh() {
        if (serverUrl.isBlank()) return
        viewModelScope.launch {
            _loading.value = true
            _error.value = null
            val dev = safeCall(provider, { it.devices() }, serverUrl)
            dev.onSuccess { list ->
                _devices.value = list.devices
                _selected.value?.let { sel ->
                    _selected.value = list.devices.find { it.imei == sel.imei }
                }
            }.onFailure { _error.value = it.message }
            val ev = safeCall(provider, { it.events(limit = 30) }, serverUrl)
            ev.onSuccess { _feed.value = it.events }
            if (_showHeat.value) loadHeat()
            _loading.value = false
        }
    }

    fun select(device: Device?) {
        _selected.value = device
    }

    fun setQuery(q: String) {
        _query.value = q
    }

    fun toggleOnlineOnly() {
        _onlineOnly.value = !_onlineOnly.value
    }

    fun toggleFollow() {
        _follow.value = !_follow.value
    }

    fun toggleHeat() {
        _showHeat.value = !_showHeat.value
        if (_showHeat.value) loadHeat() else _heat.value = emptyList()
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
            if (sel.imei == pos.imei) _selected.value = sel.copy(latest = pos, online = true)
        }
    }

    fun prependEvent(event: Event) {
        _feed.value = (listOf(event) + _feed.value).take(50)
    }

    fun clearError() {
        _error.value = null
    }
}

object DashboardVmFactory : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        val provider = ServiceLocator.provider ?: error("ServiceLocator not initialized")
        return DashboardViewModel(provider) as T
    }
}
