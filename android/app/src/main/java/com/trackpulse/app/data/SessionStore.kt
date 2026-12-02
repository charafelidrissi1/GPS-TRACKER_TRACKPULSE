package com.trackpulse.app.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.trackpulse.app.BuildConfig
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking

private val Context.dataStore by preferencesDataStore(name = "trackpulse")

/** Persists the server URL + session cookie token across restarts. */
class SessionStore(private val appContext: Context) {

    private val serverUrlKey = stringPreferencesKey("server_url")
    private val tokenKey = stringPreferencesKey("session_token")
    private val cachedDevicesKey = stringPreferencesKey("cached_devices_json")
    private val themeModeKey = stringPreferencesKey("theme_mode")
    private val langKey = stringPreferencesKey("app_lang")
    private val alertsEnabledKey = booleanPreferencesKey("alerts_enabled")
    private val lastAlertTsKey = longPreferencesKey("last_alert_ts")
    private val tilesConfigKey = stringPreferencesKey("tiles_config")
    private val criticalAlarmKey = booleanPreferencesKey("critical_alarm")
    private val backgroundAlertsKey = booleanPreferencesKey("background_alerts")

    /** In-memory mirror so OkHttp interceptors can read the token synchronously. */
    @Volatile var token: String? = null
        private set

    /** Configurable server URL — user can change it on Login/Setup/Settings.
     *  Defaults to DEFAULT_SERVER_URL in app/build.gradle.kts. */
    val serverUrl: Flow<String> = appContext.dataStore.data.map { prefs ->
        prefs[serverUrlKey]?.takeIf { it.isNotBlank() } ?: BuildConfig.DEFAULT_SERVER_URL
    }

    val tokenFlow: Flow<String?> = appContext.dataStore.data.map { prefs -> prefs[tokenKey] }

    /** UI theme: "system" (default), "light", "dark", "ocean", "auto".
     *  "system" and "auto" both follow the OS; "ocean" is a deep-blue dark
     *  theme (mirrors web Settings → Appearance). */
    val themeMode: Flow<String> =
        appContext.dataStore.data.map { prefs -> prefs[themeModeKey] ?: "system" }

    suspend fun setThemeMode(value: String) {
        val v = if (value in setOf("system", "auto", "light", "dark", "ocean")) value else "system"
        appContext.dataStore.edit { it[themeModeKey] = v }
    }

    /** App language: "system" (default = English), "en", "fr", "ar".
     *  Mirrors web Settings → Language + per-browser override. */
    val appLang: Flow<String> =
        appContext.dataStore.data.map { prefs -> prefs[langKey] ?: "system" }

    suspend fun setAppLang(value: String) {
        val v = if (value in setOf("system", "en", "fr", "ar")) value else "system"
        appContext.dataStore.edit { it[langKey] = v }
    }

    suspend fun currentServerUrl(): String = serverUrl.first()

    /** Must be called once at startup to warm the in-memory token. */
    suspend fun load() {
        token = appContext.dataStore.data.first()[tokenKey]
    }

    suspend fun setServerUrl(url: String) {
        appContext.dataStore.edit { it[serverUrlKey] = url.trim().trimEnd('/') }
    }

    /** Last-known device list JSON for instant cold-start render (offline cache).
     *  Best-effort: empty on first run or parse failure. */
    val cachedDevicesJson: Flow<String> =
        appContext.dataStore.data.map { prefs -> prefs[cachedDevicesKey] ?: "" }

    suspend fun setCachedDevicesJson(json: String) {
        // Cap size to avoid bloating DataStore (~200KB is plenty for a fleet list).
        val v = if (json.length > 200_000) "" else json
        appContext.dataStore.edit { it[cachedDevicesKey] = v }
    }

    /** Alert notifications toggle (default ON). */
    val alertsEnabled: Flow<Boolean> =
        appContext.dataStore.data.map { prefs -> prefs[alertsEnabledKey] ?: true }

    suspend fun setAlertsEnabled(v: Boolean) {
        appContext.dataStore.edit { it[alertsEnabledKey] = v }
    }

    /** Newest critical-event timestamp already notified (dedup across refreshes). */
    val lastAlertTs: Flow<Long> =
        appContext.dataStore.data.map { prefs -> prefs[lastAlertTsKey] ?: 0L }

    suspend fun setLastAlertTs(ts: Long) {
        appContext.dataStore.edit { prefs ->
            val cur = prefs[lastAlertTsKey] ?: 0L
            if (ts > cur) prefs[lastAlertTsKey] = ts
        }
    }

    /** Telemetry tile layout: "id:1,id:0,..." in display order (1=visible).
     *  Empty = app default. */
    val tilesConfig: Flow<String> =
        appContext.dataStore.data.map { prefs -> prefs[tilesConfigKey] ?: "" }

    suspend fun setTilesConfig(v: String) {
        appContext.dataStore.edit { it[tilesConfigKey] = v.take(2000) }
    }

    /** Critical alarm tone (tow/vibration) on a dedicated alarm channel. */
    val criticalAlarm: Flow<Boolean> =
        appContext.dataStore.data.map { prefs -> prefs[criticalAlarmKey] ?: true }

    suspend fun setCriticalAlarm(v: Boolean) {
        appContext.dataStore.edit { it[criticalAlarmKey] = v }
    }

    /** Background alert monitoring via foreground service (default OFF). */
    val backgroundAlertsEnabled: Flow<Boolean> =
        appContext.dataStore.data.map { prefs -> prefs[backgroundAlertsKey] ?: false }

    suspend fun setBackgroundAlertsEnabled(v: Boolean) {
        appContext.dataStore.edit { it[backgroundAlertsKey] = v }
    }

    /** Application context for starting services from UI code. */
    fun context(): android.content.Context = appContext

    suspend fun setToken(value: String?) {
        token = value
        appContext.dataStore.edit { prefs ->
            if (value.isNullOrBlank()) prefs.remove(tokenKey) else prefs[tokenKey] = value
        }
    }

    /** Non-blocking memory write for OkHttp interceptors (persistence happens
     *  separately via [setToken]). Never blocks a network thread. */
    fun setTokenMemory(value: String?) {
        token = value
    }

    /** Synchronous, allocation-free read for interceptors. Never touches disk:
     *  the in-memory mirror is warmed at startup (see TrackPulseApp). */
    fun peekToken(): String? = token

    /** Synchronous read for interceptors. */
    fun tokenBlocking(): String? = token ?: runBlocking {
        runCatching { appContext.dataStore.data.first()[tokenKey] }.getOrNull().also {
            token = it
        }
    }
}
