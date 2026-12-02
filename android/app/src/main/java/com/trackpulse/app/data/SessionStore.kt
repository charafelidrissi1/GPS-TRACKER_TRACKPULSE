package com.trackpulse.app.data

import android.content.Context
import androidx.datastore.preferences.core.edit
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

    private val tokenKey = stringPreferencesKey("session_token")
    private val themeModeKey = stringPreferencesKey("theme_mode")
    private val langKey = stringPreferencesKey("app_lang")

    /** In-memory mirror so OkHttp interceptors can read the token synchronously. */
    @Volatile var token: String? = null
        private set

    /** Hardcoded server URL — no server/region picker in the app.
     *  Change DEFAULT_SERVER_URL in app/build.gradle.kts to point at production. */
    val serverUrl: Flow<String> = kotlinx.coroutines.flow.flowOf(BuildConfig.DEFAULT_SERVER_URL)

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

    suspend fun currentServerUrl(): String = BuildConfig.DEFAULT_SERVER_URL

    /** Must be called once at startup to warm the in-memory token. */
    fun loadSyncHint() = Unit

    /** Must be called once at startup to warm the in-memory token. */
    suspend fun load() {
        token = appContext.dataStore.data.first()[tokenKey]
    }

    /** No-op: server URL is hardcoded (see DEFAULT_SERVER_URL). Kept so
     *  existing callers don't break. */
    suspend fun setServerUrl(@Suppress("UNUSED_PARAMETER") url: String) {
    }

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
