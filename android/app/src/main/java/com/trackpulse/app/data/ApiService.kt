package com.trackpulse.app.data

import com.google.gson.JsonObject
import okhttp3.ResponseBody
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.PATCH
import retrofit2.http.POST
import retrofit2.http.Path
import retrofit2.http.Query
import retrofit2.http.Streaming

/** Retrofit mapping of every server endpoint (see README "HTTP API"). */
interface ApiService {

    // -- auth ----------------------------------------------------------------
    @GET("api/auth/status")
    suspend fun status(): AuthStatus

    @POST("api/auth/setup")
    suspend fun setup(@Body body: Map<String, String>): Response<AuthResult>

    @POST("api/auth/login")
    suspend fun login(@Body body: Map<String, String>): Response<AuthResult>

    @POST("api/auth/logout")
    suspend fun logout(): Response<OkResponse>

    @GET("api/auth/me")
    suspend fun me(): CurrentUser

    @POST("api/auth/password")
    suspend fun changePassword(@Body body: Map<String, String>): Response<OkResponse>

    @GET("api/settings/public")
    suspend fun publicSettings(): PublicSettings

    // -- fleet ----------------------------------------------------------------
    @GET("api/devices")
    suspend fun devices(): DeviceList

    @POST("api/devices")
    suspend fun createDevice(@Body body: Map<String, String>): Response<DeviceResult>

    @PATCH("api/devices/{imei}")
    suspend fun renameDevice(
        @Path("imei") imei: String,
        @Body body: Map<String, String>
    ): Response<DeviceResult>

    @DELETE("api/devices/{imei}")
    suspend fun deleteDevice(@Path("imei") imei: String): Response<OkResponse>

    @GET("api/stats")
    suspend fun stats(): Stats

    @GET("api/positions")
    suspend fun positions(
        @Query("imei") imei: String,
        @Query("limit") limit: Int = 100
    ): PositionResponse

    @GET("api/positions/{imei}")
    suspend fun positionsByImei(@Path("imei") imei: String): PositionResponse

    @GET("api/tracks")
    suspend fun tracks(
        @Query("imei") imei: String,
        @Query("from") from: Long? = null,
        @Query("to") to: Long? = null,
        @Query("limit") limit: Int = 5000
    ): PositionResponse

    @GET("api/tracks")
    @Streaming
    suspend fun tracksCsv(
        @Query("imei") imei: String,
        @Query("from") from: Long? = null,
        @Query("to") to: Long? = null,
        @Query("limit") limit: Int = 5000,
        @Query("format") format: String = "csv"
    ): Response<ResponseBody>

    // -- reports ---------------------------------------------------------------
    @GET("api/reports/summary")
    suspend fun summary(
        @Query("imei") imei: String,
        @Query("from") from: Long? = null,
        @Query("to") to: Long? = null,
        @Query("limit") limit: Int = 5000,
        @Query("idle_minutes") idleMinutes: Long? = null
    ): FleetSummary

    @GET("api/reports/summary")
    @Streaming
    suspend fun summaryCsv(
        @Query("imei") imei: String,
        @Query("from") from: Long? = null,
        @Query("to") to: Long? = null,
        @Query("format") format: String = "csv"
    ): Response<ResponseBody>

    @GET("api/reports/trips")
    suspend fun trips(
        @Query("imei") imei: String,
        @Query("from") from: Long? = null,
        @Query("to") to: Long? = null,
        @Query("limit") limit: Int = 5000
    ): TripsResponse

    @GET("api/reports/trips")
    @Streaming
    suspend fun tripsCsv(
        @Query("imei") imei: String,
        @Query("from") from: Long? = null,
        @Query("to") to: Long? = null,
        @Query("limit") limit: Int = 5000,
        @Query("format") format: String = "csv"
    ): Response<ResponseBody>

    @GET("api/reports/can")
    suspend fun can(
        @Query("imei") imei: String,
        @Query("from") from: Long? = null,
        @Query("to") to: Long? = null,
        @Query("limit") limit: Int = 5000
    ): CanReport

    @GET("api/reports/can")
    @Streaming
    suspend fun canCsv(
        @Query("imei") imei: String,
        @Query("from") from: Long? = null,
        @Query("to") to: Long? = null,
        @Query("limit") limit: Int = 5000,
        @Query("format") format: String = "csv"
    ): Response<ResponseBody>

    @GET("api/reports/stops")
    suspend fun stops(
        @Query("imei") imei: String,
        @Query("from") from: Long? = null,
        @Query("to") to: Long? = null,
        @Query("limit") limit: Int = 5000
    ): StopsResponse

    @GET("api/reports/stops")
    @Streaming
    suspend fun stopsCsv(
        @Query("imei") imei: String,
        @Query("from") from: Long? = null,
        @Query("to") to: Long? = null,
        @Query("limit") limit: Int = 5000,
        @Query("format") format: String = "csv"
    ): Response<ResponseBody>

    @GET("api/reports/daily")
    suspend fun daily(
        @Query("imei") imei: String,
        @Query("from") from: Long? = null,
        @Query("to") to: Long? = null,
        @Query("limit") limit: Int = 5000
    ): DailyResponse

    @GET("api/reports/daily")
    @Streaming
    suspend fun dailyCsv(
        @Query("imei") imei: String,
        @Query("from") from: Long? = null,
        @Query("to") to: Long? = null,
        @Query("limit") limit: Int = 5000,
        @Query("format") format: String = "csv"
    ): Response<ResponseBody>

    @GET("api/reports/fleet")
    suspend fun fleet(
        @Query("from") from: Long? = null,
        @Query("to") to: Long? = null,
        @Query("limit") limit: Int = 5000
    ): FleetResponse

    @GET("api/reports/fleet")
    @Streaming
    suspend fun fleetCsv(
        @Query("from") from: Long? = null,
        @Query("to") to: Long? = null,
        @Query("format") format: String = "csv"
    ): Response<ResponseBody>

    @GET("api/reports/idle")
    suspend fun idle(
        @Query("imei") imei: String,
        @Query("from") from: Long? = null,
        @Query("to") to: Long? = null,
        @Query("limit") limit: Int = 5000,
        @Query("idle_minutes") idleMinutes: Long? = null
    ): IdleResponse

    @GET("api/reports/idle")
    @Streaming
    suspend fun idleCsv(
        @Query("imei") imei: String,
        @Query("from") from: Long? = null,
        @Query("to") to: Long? = null,
        @Query("limit") limit: Int = 5000,
        @Query("idle_minutes") idleMinutes: Long? = null,
        @Query("format") format: String = "csv"
    ): Response<ResponseBody>

    @GET("api/reports/speeding")
    suspend fun speeding(
        @Query("imei") imei: String,
        @Query("from") from: Long? = null,
        @Query("to") to: Long? = null,
        @Query("limit") limit: Int = 5000
    ): SpeedingResponse

    @GET("api/reports/speeding")
    @Streaming
    suspend fun speedingCsv(
        @Query("imei") imei: String,
        @Query("from") from: Long? = null,
        @Query("to") to: Long? = null,
        @Query("limit") limit: Int = 5000,
        @Query("format") format: String = "csv"
    ): Response<ResponseBody>

    @GET("api/reports/heatmap")
    suspend fun heatmap(
        @Query("imei") imei: String? = null,
        @Query("from") from: Long? = null,
        @Query("to") to: Long? = null,
        @Query("limit") limit: Int = 5000,
        @Query("grid") grid: Double? = null,
        @Query("kind") kind: String? = null
    ): HeatmapResponse

    @GET("api/reports/heatmap")
    @Streaming
    suspend fun heatmapCsv(
        @Query("imei") imei: String? = null,
        @Query("from") from: Long? = null,
        @Query("to") to: Long? = null,
        @Query("limit") limit: Int = 5000,
        @Query("grid") grid: Double? = null,
        @Query("kind") kind: String? = null,
        @Query("format") format: String = "csv"
    ): Response<ResponseBody>

    // -- geofences ---------------------------------------------------------------
    @GET("api/geofences")
    suspend fun geofences(): GeofenceList

    @POST("api/geofences")
    suspend fun createGeofence(@Body body: Map<String, @JvmSuppressWildcards Any>): Response<OkResponse>

    @DELETE("api/geofences/{id}")
    suspend fun deleteGeofence(@Path("id") id: Long): Response<OkResponse>

    // -- events ------------------------------------------------------------------
    @GET("api/events")
    suspend fun events(
        @Query("imei") imei: String? = null,
        @Query("limit") limit: Int = 100
    ): EventList

    // -- users (admin) -------------------------------------------------------------
    @GET("api/users")
    suspend fun users(): UserList

    @POST("api/users")
    suspend fun createUser(@Body body: Map<String, String>): Response<UserResult>

    @PATCH("api/users/{id}")
    suspend fun updateUser(
        @Path("id") id: Long,
        @Body body: JsonObject
    ): Response<UserResult>

    @DELETE("api/users/{id}")
    suspend fun deleteUser(@Path("id") id: Long): Response<OkResponse>

    @GET("api/users/{id}/devices")
    suspend fun userDevices(@Path("id") id: Long): AssignedDevices

    @POST("api/users/{id}/devices")
    suspend fun assignUserDevice(
        @Path("id") id: Long,
        @Body body: Map<String, String>
    ): Response<OkResponse>

    @DELETE("api/users/{id}/devices/{imei}")
    suspend fun unassignUserDevice(
        @Path("id") id: Long,
        @Path("imei") imei: String
    ): Response<OkResponse>

    // -- expenses (per-device cost tracker) ---------------------------------------
    @GET("api/devices/{imei}/expenses")
    suspend fun expenses(@Path("imei") imei: String): ExpenseList

    @POST("api/devices/{imei}/expenses")
    suspend fun createExpense(
        @Path("imei") imei: String,
        @Body body: Map<String, @JvmSuppressWildcards Any>
    ): Response<ResponseBody>

    @DELETE("api/devices/{imei}/expenses/{id}")
    suspend fun deleteExpense(
        @Path("imei") imei: String,
        @Path("id") id: Long
    ): Response<OkResponse>

    // -- commands (Teltonika Codec 12 GPRS) ---------------------------------------
    @POST("api/devices/{imei}/command")
    suspend fun sendCommand(
        @Path("imei") imei: String,
        @Body body: Map<String, String>
    ): retrofit2.Response<CommandResult>

    // -- settings (admin) ------------------------------------------------------------
    @GET("api/settings")
    suspend fun settings(): AppSettings

    @POST("api/settings")
    suspend fun updateSettings(@Body body: AppSettings): Response<AppSettings>
}
