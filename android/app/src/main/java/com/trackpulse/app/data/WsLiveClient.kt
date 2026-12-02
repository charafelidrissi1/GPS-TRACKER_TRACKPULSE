package com.trackpulse.app.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject

/** Live-stream event surfaced to the UI. */
sealed interface LiveMessage {
    data object Hello : LiveMessage
    data class PositionUpdate(val position: Position) : LiveMessage
    data class EventUpdate(val event: Event, val raw: String) : LiveMessage
    data class Notice(val text: String) : LiveMessage
}

/**
 * WebSocket client for `GET /ws` (authenticated with the `tp_session` cookie).
 * Viewers only receive their assigned devices — enforced server-side.
 * Auto-reconnects with backoff while [running] is true.
 */
class WsLiveClient(
    private val http: OkHttpClient,
    private val gson: com.google.gson.Gson
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _connected = MutableStateFlow(false)
    val connected: StateFlow<Boolean> = _connected.asStateFlow()

    private val _messages = MutableStateFlow<LiveMessage?>(null)
    val messages: StateFlow<LiveMessage?> = _messages.asStateFlow()

    private val _events = MutableStateFlow<List<Event>>(emptyList())
    val recentEvents: StateFlow<List<Event>> = _events.asStateFlow()

    @Volatile private var running = false
    @Volatile private var socket: WebSocket? = null
    @Volatile private var reconnectAttempt = 0
    @Volatile private var backgrounded = false

    private val _reconnecting = MutableStateFlow(false)
    val reconnecting: StateFlow<Boolean> = _reconnecting.asStateFlow()

    fun start(serverUrl: String, token: String?) {
        if (running) return
        running = true
        reconnectAttempt = 0
        connect(serverUrl, token)
    }

    fun stop() {
        running = false
        runCatching { socket?.close(1000, "bye") }
        socket = null
        _connected.value = false
    }

    fun updateToken(serverUrl: String, token: String?) {
        if (!running) return
        runCatching { socket?.close(1000, "re-auth") }
        socket = null
        connect(serverUrl, token)
    }

    /** Lifecycle awareness: pause socket work when the app goes to background
     *  (saves battery), keep the running flag so foreground resumes instantly. */
    fun onBackground() {
        backgrounded = true
        runCatching { socket?.close(1000, "background") }
        socket = null
        _connected.value = false
    }

    /** Foreground: reconnect immediately (reset backoff) for instant live sync. */
    fun onForeground(serverUrl: String, token: String?) {
        backgrounded = false
        if (!running) return
        reconnectAttempt = 0
        _reconnecting.value = false
        runCatching { socket?.close(1000, "foreground-refresh") }
        socket = null
        connect(serverUrl, token)
    }

    private fun connect(serverUrl: String, token: String?) {
        if (!running || backgrounded) return
        val request = Request.Builder()
            .url(ApiProvider.wsUrl(serverUrl))
            .apply {
                if (!token.isNullOrBlank()) addHeader("Cookie", "tp_session=$token")
            }
            .build()
        socket = http.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                _connected.value = true
                _reconnecting.value = false
                reconnectAttempt = 0
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                handle(text)
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                _connected.value = false
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                _connected.value = false
                scheduleReconnect(serverUrl, token)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                _connected.value = false
                scheduleReconnect(serverUrl, token)
            }
        })
    }

    private fun scheduleReconnect(serverUrl: String, token: String?) {
        if (!running || backgrounded) return
        reconnectAttempt++
        _reconnecting.value = true
        // Exponential backoff with jitter: 2s, 4s, 8s… capped at 30s.
        // Saves battery instead of hammering a dead server on a fixed delay.
        val exp = (2000L shl (reconnectAttempt - 1).coerceAtMost(4)).coerceAtMost(30_000L)
        val waitMs = exp + (Math.random() * 1000L).toLong()
        scope.launch {
            delay(waitMs)
            if (running) connect(serverUrl, token)
        }
    }

    private fun handle(text: String) {
        try {
            val json = JSONObject(text)
            when (json.optString("type")) {
                "hello" -> _messages.value = LiveMessage.Hello
                "position" -> {
                    val data = json.optJSONObject("data")?.toString() ?: return
                    val pos = gson.fromJson(data, Position::class.java)
                    _messages.value = LiveMessage.PositionUpdate(pos)
                }
                else -> {
                    // Event payloads carry imei/message/timestamp_ms at top level.
                    if (json.has("message") || json.has("imei")) {
                        val event = Event(
                            imei = json.optString("imei"),
                            eventType = json.optString("type", "event"),
                            message = json.optString("message", text),
                            timestamp_ms = json.optLong("timestamp_ms", System.currentTimeMillis())
                        )
                        _events.value = (listOf(event) + _events.value).take(50)
                        _messages.value = LiveMessage.EventUpdate(event, text)
                    } else {
                        _messages.value = LiveMessage.Notice(text)
                    }
                }
            }
        } catch (_: Exception) {
            _messages.value = LiveMessage.Notice(text)
        }
    }

    fun clearRecentEvents() {
        _events.value = emptyList()
    }
}
