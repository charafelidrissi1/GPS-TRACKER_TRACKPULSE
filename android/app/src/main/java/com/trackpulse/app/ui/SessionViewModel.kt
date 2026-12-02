package com.trackpulse.app.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.trackpulse.app.BuildConfig
import com.trackpulse.app.data.ApiProvider
import com.trackpulse.app.data.CurrentUser
import com.trackpulse.app.data.PublicSettings
import com.trackpulse.app.data.SessionStore
import com.trackpulse.app.data.Stats
import com.trackpulse.app.data.WsLiveClient
import com.trackpulse.app.data.retrofitCall
import com.trackpulse.app.data.safeCall
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Process-wide session: server URL, auth token, current user, branding,
 * platform stats, and the shared WebSocket live client.
 */
class SessionViewModel(
    app: Application,
    val store: SessionStore,
    val provider: ApiProvider
) : AndroidViewModel(app) {

    private val _serverUrl = MutableStateFlow("")
    val serverUrl: StateFlow<String> = _serverUrl.asStateFlow()

    private val _booting = MutableStateFlow(true)
    val booting: StateFlow<Boolean> = _booting.asStateFlow()

    private val _setupRequired = MutableStateFlow(false)
    val setupRequired: StateFlow<Boolean> = _setupRequired.asStateFlow()

    private val _user = MutableStateFlow<CurrentUser?>(null)
    val user: StateFlow<CurrentUser?> = _user.asStateFlow()

    private val _branding = MutableStateFlow(PublicSettings())
    val branding: StateFlow<PublicSettings> = _branding.asStateFlow()

    private val _stats = MutableStateFlow(Stats())
    val stats: StateFlow<Stats> = _stats.asStateFlow()

    private val _authBusy = MutableStateFlow(false)
    val authBusy: StateFlow<Boolean> = _authBusy.asStateFlow()

    private val _authError = MutableStateFlow<String?>(null)
    val authError: StateFlow<String?> = _authError.asStateFlow()

    val ws: WsLiveClient by lazy {
        WsLiveClient(provider.clientFor(_serverUrl.value.ifBlank { BuildConfig.DEFAULT_SERVER_URL }), provider.gson)
    }

    init {
        viewModelScope.launch {
            val url = BuildConfig.DEFAULT_SERVER_URL
            _serverUrl.value = url
            refreshStatus()
            _booting.value = false
        }
    }

    /** No-op: server is hardcoded. Kept for compatibility. */
    fun setServerUrl(@Suppress("UNUSED_PARAMETER") url: String) {
        viewModelScope.launch {
            _serverUrl.value = BuildConfig.DEFAULT_SERVER_URL
            refreshStatus()
        }
    }

    suspend fun refreshStatus() {
        val url = _serverUrl.value.ifBlank { store.currentServerUrl() }
        _serverUrl.value = url
        val status = safeCall(provider, { it.status() }, url).getOrNull()
        if (status != null) {
            _setupRequired.value = status.setup_required
            _user.value = status.user
            if (status.authenticated && status.user != null && store.peekToken() != null) {
                ensureWs()
            }
        }
        val pub = safeCall(provider, { it.publicSettings() }, url).getOrNull()
        if (pub != null) _branding.value = pub
        refreshStats()
    }

    fun refreshStats() {
        viewModelScope.launch {
            val url = _serverUrl.value.ifBlank { return@launch }
            val stats = safeCall(provider, { it.stats() }, url).getOrNull()
            if (stats != null) _stats.value = stats
        }
    }

    fun clearAuthError() {
        _authError.value = null
    }

    fun login(username: String, password: String, onDone: (Boolean) -> Unit) {
        viewModelScope.launch {
            _authBusy.value = true
            _authError.value = null
            val url = _serverUrl.value
            val result = retrofitCall(
                provider, url,
                call = { api -> api.login(mapOf("username" to username.trim(), "password" to password)) }
            )()
            result.onSuccess { auth ->
                _user.value = auth.user
                _setupRequired.value = false
                ensureWs()
                refreshStats()
                onDone(true)
            }.onFailure { e ->
                _authError.value = e.message
                onDone(false)
            }
            _authBusy.value = false
        }
    }

    fun setup(username: String, password: String, onDone: (Boolean) -> Unit) {
        viewModelScope.launch {
            _authBusy.value = true
            _authError.value = null
            val url = _serverUrl.value
            val result = retrofitCall(
                provider, url,
                call = { api -> api.setup(mapOf("username" to username.trim(), "password" to password)) }
            )()
            result.onSuccess { auth ->
                _user.value = auth.user
                _setupRequired.value = false
                ensureWs()
                refreshStats()
                onDone(true)
            }.onFailure { e ->
                _authError.value = e.message
                onDone(false)
            }
            _authBusy.value = false
        }
    }

    fun logout(onDone: () -> Unit = {}) {
        viewModelScope.launch {
            val url = _serverUrl.value
            runCatching { provider.apiFor(ApiProvider.normalizeServerUrl(url)).logout() }
            store.setToken(null)
            ws.stop()
            _user.value = null
            refreshStatus()
            onDone()
        }
    }

    fun changePassword(current: String, next: String, onDone: (Result<Unit>) -> Unit) {
        viewModelScope.launch {
            val url = _serverUrl.value
            val result = retrofitCall(
                provider, url,
                call = { api ->
                    api.changePassword(mapOf("current_password" to current, "new_password" to next))
                }
            )()
            onDone(result.map { })
        }
    }

    private fun ensureWs() {
        val token = store.peekToken()
        val url = _serverUrl.value
        try {
            ws.start(url, token)
        } catch (_: Exception) {
        }
    }

    fun reconnectWs() {
        try {
            ws.updateToken(_serverUrl.value, store.peekToken())
        } catch (_: Exception) {
        }
    }

    fun mapsKeyConfigured(): Boolean =
        _branding.value.google_maps_api_key.isNotBlank() ||
            com.trackpulse.app.BuildConfig.MAPS_API_KEY.isNotBlank()

    override fun onCleared() {
        ws.stop()
        super.onCleared()
    }
}

class SessionViewModelFactory(
    private val app: Application,
    private val store: SessionStore,
    private val provider: ApiProvider
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        return SessionViewModel(app, store, provider) as T
    }
}
