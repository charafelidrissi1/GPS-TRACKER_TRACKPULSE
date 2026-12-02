package com.trackpulse.app.data

import com.google.gson.JsonElement
import com.google.gson.annotations.SerializedName

// ---------------------------------------------------------------------------
// Mirrors of the Rust server's JSON shapes (see src/storage + src/reports).
// Nullable + defaulted so the app tolerates server evolution.
// CAN / ignition fields added in 0.8.x (server-side ESP32 merge, AVL 239).
// ---------------------------------------------------------------------------

data class Position(
    val imei: String = "",
    val timestamp_ms: Long = 0L,
    val latitude: Double = 0.0,
    val longitude: Double = 0.0,
    val altitude: Int = 0,
    val speed: Int = 0,
    val angle: Int = 0,
    val satellites: Int = 0,
    val odometer_m: Long? = null,
    val fuel_level: Double? = null,
    val device_battery_mv: Long? = null,
    val vehicle_battery_mv: Long? = null,
    val gsm_signal: Long? = null,
    // AVL ID 239 — ignition (0 = off, 1 = on). Falls back to rpm>0 server-side.
    val ignition: Long? = null,
    // ESP32 CAN (typed columns) — None when no fresh snapshot at insert time.
    val rpm: Long? = null,
    val coolant_c: Long? = null,
    val tps_pct: Double? = null,
    val spd_can: Double? = null,
    val odo_can_km: Double? = null,
    val handbrake: Long? = null,
    val footbrake: Long? = null,
    val can_age_ms: Long? = null,
    // Full normalized CAN snapshot (map/load/maf/rail/fuel_raw/batt/
    // lights/doors/belts/can_ok/obd_ok/seq). Absent without fresh CAN.
    val can: JsonElement? = null
) {
    val ignitionOn: Boolean? get() = when (ignition) { 1L -> true; 0L -> false; else -> null }
    val rpmInt: Int? get() = rpm?.toInt()
    val coolantInt: Int? get() = coolant_c?.toInt()
}

data class Device(
    val imei: String = "",
    val name: String? = null,
    val first_seen: String = "",
    val last_seen: String = "",
    val online: Boolean = false,
    val latest: Position? = null
) {
    val displayName: String get() = name?.takeIf { it.isNotBlank() } ?: imei
}

data class Stats(
    val devices_total: Int = 0,
    val devices_online: Int = 0,
    val positions_total: Long = 0L,
    val events_total: Long = 0L,
    val positions_today: Long = 0L,
    val events_today: Long = 0L
)

data class Event(
    val id: Long? = null,
    val imei: String = "",
    @SerializedName("type") val eventType: String = "",
    val message: String = "",
    val timestamp_ms: Long = 0L,
    val created_at: String = ""
)

data class Geofence(
    val id: Long? = null,
    val name: String = "",
    val geojson: JsonElement? = null,
    val user_id: Long? = null,
    val username: String? = null,
    val created_at: String = ""
)

data class User(
    val id: Long = 0L,
    val username: String = "",
    val role: String = "viewer",
    val active: Boolean = true,
    val created_at: String = "",
    val last_login: String? = null
) {
    val isAdmin: Boolean get() = role == "admin"
}

data class AppSettings(
    val platform_name: String = "TrackPulse",
    val overspeed_kmh: Int = 80,
    val online_timeout_seconds: Long = 300L,
    val idle_threshold_minutes: Long = 15L,
    val google_maps_api_key: String = "",
    val theme: String = "auto",
    val map_provider: String = "osm",
    val language: String = "en"
)

data class PublicSettings(
    val platform_name: String = "TrackPulse",
    val google_maps_api_key: String = "",
    val map_provider: String = "osm",
    val theme: String = "auto",
    val language: String = "en"
)

data class CurrentUser(
    val id: Long = 0L,
    val username: String = "",
    val role: String = "viewer"
) {
    val isAdmin: Boolean get() = role == "admin"
}

data class AuthStatus(
    val setup_required: Boolean = false,
    val authenticated: Boolean = false,
    val user: CurrentUser? = null
)

data class AuthResult(
    val ok: Boolean = false,
    val user: CurrentUser? = null
)

// --- report rows (see src/reports/mod.rs) ----------------------------------

data class Trip(
    val imei: String = "",
    val start_ms: Long = 0L,
    val end_ms: Long = 0L,
    val duration_secs: Long = 0L,
    val distance_km: Double = 0.0,
    val avg_speed_kmh: Double = 0.0,
    val max_speed_kmh: Int = 0,
    val start_lat: Double = 0.0,
    val start_lon: Double = 0.0,
    val end_lat: Double = 0.0,
    val end_lon: Double = 0.0,
    val points: Int = 0,
    // Geofence names matching trip start/end (None = outside any geofence).
    val start_place: String? = null,
    val end_place: String? = null,
    // MAF-derived fuel estimate (litres), None without MAF coverage.
    val est_fuel_l: Double? = null,
    // Mean engine RPM over CAN-covered points of this trip.
    val avg_rpm: Double? = null,
    val max_rpm: Int? = null,
    val max_coolant_c: Long? = null
)

data class Stop(
    val imei: String = "",
    val latitude: Double = 0.0,
    val longitude: Double = 0.0,
    val start_ms: Long = 0L,
    val end_ms: Long = 0L,
    val duration_secs: Long = 0L,
    val points: Int = 0
)

data class FleetSummary(
    val imei: String = "",
    val from_ms: Long? = null,
    val to_ms: Long? = null,
    val points: Int = 0,
    val distance_km: Double = 0.0,
    val odometer_km: Double? = null,
    val driving_secs: Long = 0L,
    val stopped_secs: Long = 0L,
    val trips_count: Int = 0,
    val stops_count: Int = 0,
    val max_speed_kmh: Int = 0,
    val avg_moving_speed_kmh: Double = 0.0,
    val overspeed_count: Long = 0L,
    val overspeed_threshold_kmh: Int = 80,
    val fuel_used_l: Double? = null,
    // MAF-derived fuel (preferred over fuel_used_l when present).
    val fuel_maf_l: Double? = null,
    val fuel_maf_per100km: Double? = null,
    val max_rpm: Int? = null,
    val avg_rpm: Double? = null,
    val max_coolant_c: Long? = null,
    val max_rail_bar: Int? = null,
    val peak_map_kpa: Int? = null,
    val batt_min_mv: Long? = null,
    val batt_max_mv: Long? = null,
    val rpm_points: Int = 0,
    // Stationary points inside idle runs with running engine (rpm > 400).
    // Zero = legacy ignition-based idle (no CAN verification).
    val idle_rpm_points: Int = 0,
    val idle_count: Int = 0,
    val idle_secs: Long = 0L,
    val speeding_segments: Int = 0
) {
    /** True when any CAN/RPM coverage exists (engine-verified idle). */
    val hasCan: Boolean get() = rpm_points > 0
    /** True when idle totals are engine-verified (rpm > 400 inside runs). */
    val idleEngineVerified: Boolean get() = idle_rpm_points > 0
}

data class IdlePeriod(
    val imei: String = "",
    val latitude: Double = 0.0,
    val longitude: Double = 0.0,
    val start_ms: Long = 0L,
    val end_ms: Long = 0L,
    val duration_secs: Long = 0L,
    val points: Int = 0
)

data class SpeedSegment(
    val imei: String = "",
    val start_ms: Long = 0L,
    val end_ms: Long = 0L,
    val duration_secs: Long = 0L,
    val distance_km: Double = 0.0,
    val max_speed_kmh: Int = 0,
    val avg_speed_kmh: Double = 0.0,
    val start_lat: Double = 0.0,
    val start_lon: Double = 0.0,
    val end_lat: Double = 0.0,
    val end_lon: Double = 0.0,
    val points: Int = 0
)

data class HeatCell(
    val lat: Double = 0.0,
    val lon: Double = 0.0,
    val count: Int = 0,
    val max_speed_kmh: Int = 0,
    val avg_speed_kmh: Double = 0.0
)

data class DailyRow(
    val date: String = "",
    val points: Int = 0,
    val distance_km: Double = 0.0,
    val driving_secs: Long = 0L,
    val stopped_secs: Long = 0L,
    val trips: Int = 0,
    val stops: Int = 0,
    val max_speed_kmh: Int = 0,
    val avg_moving_speed_kmh: Double = 0.0,
    val overspeed_count: Long = 0L,
    val idle_count: Int = 0
)

data class FleetRow(
    val imei: String = "",
    val name: String? = null,
    val points: Int = 0,
    val distance_km: Double = 0.0,
    val driving_secs: Long = 0L,
    val trips: Int = 0,
    val stops: Int = 0,
    val max_speed_kmh: Int = 0,
    val overspeed_count: Long = 0L,
    val idle_count: Int = 0
)

// --- CAN / Engine report (see src/reports/mod.rs can_report) ---------------

data class RpmBands(
    val lt1500_pct: Double = 0.0,
    val b1500_2500_pct: Double = 0.0,
    val b2500_3500_pct: Double = 0.0,
    val gt3500_pct: Double = 0.0
)

data class CanCoverage(
    val points: Int = 0,
    val can_points: Int = 0,
    val coverage_pct: Double = 0.0,
    val eco_pct: Double? = null,
    val bands: RpmBands = RpmBands(),
    val hard_brakes: Int = 0,
    val unbuckled_km: Double = 0.0,
    val door_ajar_alerts: Int = 0
)

data class CanTripRow(
    val trip_no: Int = 0,
    val start_ms: Long = 0L,
    val end_ms: Long = 0L,
    val est_fuel_l: Double? = null,
    val avg_rpm: Double? = null,
    val max_rpm: Int? = null,
    val max_coolant_c: Long? = null,
    val max_rail_bar: Int? = null,
    val eco_pct: Double? = null,
    val hard_brakes: Int = 0
)

data class CanReport(
    val imei: String = "",
    val coverage: CanCoverage? = null,
    val trips: List<CanTripRow> = emptyList()
)

// --- response wrappers ------------------------------------------------------

data class DeviceList(val devices: List<Device> = emptyList())
data class PositionResponse(val positions: List<Position> = emptyList())
data class EventList(val events: List<Event> = emptyList())
data class GeofenceList(val geofences: List<Geofence> = emptyList())
data class UserList(val users: List<User> = emptyList())
data class TripsResponse(val trips: List<Trip> = emptyList())
data class StopsResponse(val stops: List<Stop> = emptyList())
data class DailyResponse(val daily: List<DailyRow> = emptyList())
data class FleetResponse(val fleet: List<FleetRow> = emptyList())
data class IdleResponse(
    @SerializedName("idle") val periods: List<IdlePeriod> = emptyList(),
    val threshold_secs: Long = 900L
)
data class SpeedingResponse(
    val segments: List<SpeedSegment> = emptyList(),
    val limit_kmh: Int = 80
)
data class HeatmapResponse(
    val cells: List<HeatCell> = emptyList(),
    val grid_deg: Double = 0.01,
    val kind: String = "speeding",
    val limit_kmh: Int = 80,
    val points_scanned: Int = 0
)
data class OkResponse(val ok: Boolean = false)
data class CommandResult(
    val ok: Boolean = false,
    val response: String? = null,
    val error: String? = null
)
data class DeviceResult(val ok: Boolean = false, val device: Device? = null)
data class UserResult(val ok: Boolean = false, val user: User? = null)
data class AssignedDevices(val devices: List<String> = emptyList())
data class ErrorBody(val error: String? = null)

// --- expense tracker (see server "api/devices/{imei}/expenses") ----------------
// Tolerates missing fields so the app keeps working if the backend lags behind.

data class Expense(
    val id: Long? = null,
    val imei: String = "",
    val category_group: String = "unavoidable",
    val category: String = "Fuel",
    val amount: Double = 0.0,
    val currency: String = "MAD",
    val note: String? = "",
    val timestamp_ms: Long = 0L,
    val created_at: String = ""
)

data class ExpenseList(val expenses: List<Expense> = emptyList())
