package com.trackpulse.app.data

import android.content.Context
import com.google.gson.GsonBuilder
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.util.concurrent.TimeUnit

private const val SESSION_COOKIE = "tp_session"

/** Adds `Cookie: tp_session=...` to every request when logged in. */
private class AuthInterceptor(private val store: SessionStore) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val token = store.tokenBlocking()
        if (token.isNullOrBlank() || request.header("Cookie")?.contains(SESSION_COOKIE) == true) {
            return chain.proceed(request)
        }
        return chain.proceed(
            request.newBuilder().addHeader("Cookie", "$SESSION_COOKIE=$token").build()
        )
    }
}

/** Captures the session cookie from login/setup/password-change responses. */
private class SessionCaptureInterceptor(private val store: SessionStore) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val response = chain.proceed(chain.request())
        response.headers("Set-Cookie").forEach { header ->
            val token = header.split(";").map { it.trim() }
                .firstOrNull { it.startsWith("$SESSION_COOKIE=") }
                ?.substringAfter("=")
            if (!token.isNullOrEmpty()) {
                if (header.contains("Max-Age=0")) {
                    runCatching {
                        kotlinx.coroutines.runBlocking { store.setToken(null) }
                    }
                } else {
                    runCatching {
                        kotlinx.coroutines.runBlocking { store.setToken(token) }
                    }
                }
            }
        }
        return response
    }
}

/** Builds Retrofit/OkHttp clients bound to the configured server URL. */
class ApiProvider(private val store: SessionStore) {

    @Volatile private var baseUrl: String = ""
    @Volatile private var api: ApiService? = null
    @Volatile private var http: OkHttpClient? = null

    val gson = GsonBuilder().create()

    @Synchronized
    fun clientFor(base: String): OkHttpClient {
        val normalized = base.trim().trimEnd('/') + "/"
        val existing = http
        if (existing != null && baseUrl == normalized) return existing
        val logging = HttpLoggingInterceptor().apply {
            level = HttpLoggingInterceptor.Level.BASIC
        }
        val client = OkHttpClient.Builder()
            .addInterceptor(AuthInterceptor(store))
            .addInterceptor(SessionCaptureInterceptor(store))
            .addInterceptor(logging)
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build()
        http = client
        baseUrl = normalized
        api = Retrofit.Builder()
            .baseUrl(normalized)
            .client(client)
            .addConverterFactory(GsonConverterFactory.create(gson))
            .build()
            .create(ApiService::class.java)
        return client
    }

    @Synchronized
    fun apiFor(base: String): ApiService {
        clientFor(base)
        return api!!
    }

    companion object {
        fun normalizeServerUrl(raw: String): String {
            var url = raw.trim().trimEnd('/')
            if (!url.startsWith("http://") && !url.startsWith("https://")) {
                url = "http://$url"
            }
            return url
        }

        fun wsUrl(serverUrl: String): String {
            val base = normalizeServerUrl(serverUrl)
            return (base.replaceFirst("http://", "ws://").replaceFirst("https://", "wss://")) + "/ws"
        }
    }
}

/** Friendly error text for API failures (parses the server's {error} body). */
suspend fun <T> safeCall(
    provider: ApiProvider,
    call: suspend (ApiService) -> T,
    serverUrl: String,
    parseError: (String) -> String = { it }
): Result<T> {
    return try {
        Result.success(call(provider.apiFor(ApiProvider.normalizeServerUrl(serverUrl))))
    } catch (e: retrofit2.HttpException) {
        val body = try {
            e.response()?.errorBody()?.string()
        } catch (_: Exception) {
            null
        }
        val message = body?.let {
            try {
                provider.gson.fromJson(it, ErrorBody::class.java)?.error ?: it
            } catch (_: Exception) {
                it
            }
        } ?: "Request failed (${e.code()})"
        Result.failure(Exception(parseError(message.ifBlank { "Request failed (${e.code()})" })))
    } catch (e: java.net.ConnectException) {
        Result.failure(Exception("Cannot reach the server at $serverUrl. Check the address and network."))
    } catch (e: java.net.SocketTimeoutException) {
        Result.failure(Exception("The server took too long to respond."))
    } catch (e: java.net.UnknownHostException) {
        Result.failure(Exception("Unknown host. Check the server address."))
    } catch (e: Exception) {
        Result.failure(Exception(e.message ?: "Request failed"))
    }
}

fun <T> retrofitCall(
    provider: ApiProvider,
    serverUrl: String,
    call: suspend (ApiService) -> retrofit2.Response<T>,
    onOk: (T) -> Unit = {},
    onErrorBody: (String) -> String = { it }
): suspend () -> Result<T> = {
    try {
        val response = call(provider.apiFor(ApiProvider.normalizeServerUrl(serverUrl)))
        if (response.isSuccessful) {
            val body = response.body()
            if (body != null) {
                onOk(body)
                Result.success(body)
            } else {
                Result.failure(Exception("Empty response from server"))
            }
        } else {
            val raw = try {
                response.errorBody()?.string()
            } catch (_: Exception) {
                null
            }
            val message = raw?.let {
                try {
                    provider.gson.fromJson(it, ErrorBody::class.java)?.error ?: it
                } catch (_: Exception) {
                    it
                }
            } ?: "Request failed (${response.code()})"
            Result.failure(Exception(onErrorBody(message.ifBlank { "Request failed (${response.code()})" })))
        }
    } catch (e: Exception) {
        Result.failure(Exception(e.message ?: "Request failed"))
    }
}

/** Shared holder so screens can reuse one instance per process. */
object ServiceLocator {
    @Volatile var store: SessionStore? = null
    @Volatile var provider: ApiProvider? = null

    fun init(context: Context): Pair<SessionStore, ApiProvider> {
        val s = store ?: SessionStore(context.applicationContext).also { store = it }
        val p = provider ?: ApiProvider(s).also { provider = it }
        return s to p
    }
}
