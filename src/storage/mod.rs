//! SQLite storage for devices, positions, geofences, and events (Phase 3+).
//! File-based, zero-config persistence via rusqlite (bundled SQLite).

use chrono::{NaiveDateTime, Utc};
use rusqlite::{Connection, OpenFlags, OptionalExtension, params};
use std::collections::HashMap;
use std::path::Path;

/// Path to the SQLite database file.
pub const DB_PATH: &str = "gps-tracker.db";

/// Database path, overridable with `GPS_TRACKER_DB` (useful for tests).
pub fn db_path() -> String {
    std::env::var("GPS_TRACKER_DB").unwrap_or_else(|_| DB_PATH.to_string())
}

/// Standalone ESP32 snapshot retention: rows older than this are pruned on
/// every insert, bounding the table despite the ~10/min publish rate.
pub const CAN_HISTORY_DAYS: u64 = 7;

/// A GPS position record.
#[derive(Debug, Clone, serde::Serialize)]
pub struct Position {
    pub imei: String,
    pub timestamp_ms: u64,
    pub latitude: f64,
    pub longitude: f64,
    pub altitude: i16,
    pub speed: u16,
    pub angle: u16,
    pub satellites: u8,
    /// AVL ID 16 — total odometer, meters.
    #[serde(skip_serializing_if = "Option::is_none")]
    pub odometer_m: Option<i64>,
    /// AVL ID 201/210/203 — fuel level (device units, usually liters).
    #[serde(skip_serializing_if = "Option::is_none")]
    pub fuel_level: Option<f64>,
    /// AVL ID 67 — internal battery voltage, millivolts.
    #[serde(skip_serializing_if = "Option::is_none")]
    pub device_battery_mv: Option<i64>,
    /// AVL ID 66 — external / vehicle voltage, millivolts.
    #[serde(skip_serializing_if = "Option::is_none")]
    pub vehicle_battery_mv: Option<i64>,
    /// AVL ID 21 — GSM signal level (1–5).
    #[serde(skip_serializing_if = "Option::is_none")]
    pub gsm_signal: Option<i64>,
    /// AVL ID 239 — ignition (0 = off, 1 = on).
    #[serde(skip_serializing_if = "Option::is_none")]
    pub ignition: Option<i64>,
    /// ESP32 CAN: engine RPM (UDS F40C). None when missing (0xFFFF).
    #[serde(skip_serializing_if = "Option::is_none")]
    pub rpm: Option<i64>,
    /// ESP32 CAN: coolant temperature, degC (UDS PID 0x05).
    #[serde(skip_serializing_if = "Option::is_none")]
    pub coolant_c: Option<i64>,
    /// ESP32 CAN: throttle position, % (UDS PID 0x11).
    #[serde(skip_serializing_if = "Option::is_none")]
    pub tps_pct: Option<f64>,
    /// ESP32 CAN: wheel-speed, km/h (0x29C/200 smoothed). Informational:
    /// detectors keep using GPS `speed`.
    #[serde(skip_serializing_if = "Option::is_none")]
    pub spd_can: Option<f64>,
    /// ESP32 CAN: integrated odometer, km. Preferred by reports
    /// (`summarize` uses it when present, AVL `odometer_m` otherwise).
    #[serde(skip_serializing_if = "Option::is_none")]
    pub odo_can_km: Option<f64>,
    /// ESP32 CAN: parking brake (0x4F8), 0/1.
    #[serde(skip_serializing_if = "Option::is_none")]
    pub handbrake: Option<i64>,
    /// ESP32 CAN: foot brake pressed (0x350 b5 == 0xC8), 0/1.
    #[serde(skip_serializing_if = "Option::is_none")]
    pub footbrake: Option<i64>,
    /// Freshness of the CAN snapshot attached to this row: subscriber
    /// wall-clock `now - arrival_ms` at enrich time.
    #[serde(skip_serializing_if = "Option::is_none")]
    pub can_age_ms: Option<i64>,
    /// Content-freeze verdict at enrich time: true when the attached CAN
    /// snapshot's engine telemetry was a frozen repeat (parked bus asleep),
    /// not a live bus read. NULL on rows written before this column existed
    /// (= treat as usable, preserving old behavior).
    #[serde(skip_serializing_if = "Option::is_none")]
    pub can_stale: Option<bool>,
    /// Full normalized CAN snapshot (map/load/maf/rail/fuel_raw/batt/
    /// lights/turn/hazard/doors/belts/can_ok/obd_ok/seq). Absent when no
    /// fresh CAN frame existed at insert time.
    #[serde(skip_serializing_if = "Option::is_none")]
    pub can: Option<serde_json::Value>,
}

/// A device with online/offline status.
#[derive(Debug, Clone, serde::Serialize)]
pub struct Device {
    pub imei: String,
    /// Human-friendly vehicle name, set by an admin.
    pub name: Option<String>,
    pub first_seen: String,
    pub last_seen: String,
    pub online: bool,
    /// Most recent position, if the device has ever reported.
    pub latest: Option<Position>,
}

/// Aggregate platform statistics for the dashboard.
#[derive(Debug, Clone, Default, serde::Serialize)]
pub struct Stats {
    pub devices_total: i64,
    pub devices_online: i64,
    pub positions_total: i64,
    pub events_total: i64,
    pub positions_today: i64,
    pub events_today: i64,
}

/// A geofence zone. Each zone is owned by the user who created it
/// (`user_id`); admins can see every zone, viewers only their own.
/// `user_id` is `None` only for rows created before per-user ownership
/// existed (legacy global zones, visible to admins).
/// `username` is populated on reads (owner login, if still present).
#[derive(Debug, Clone, serde::Serialize, serde::Deserialize)]
pub struct Geofence {
    pub id: Option<i64>,
    pub name: String,
    pub geojson: serde_json::Value,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub user_id: Option<i64>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub username: Option<String>,
    pub created_at: String,
}

/// A tracking event / alert.
#[derive(Debug, Clone, serde::Serialize)]
pub struct Event {
    pub id: Option<i64>,
    pub imei: String,
    pub r#type: String,
    pub message: String,
    pub timestamp_ms: u64,
    pub created_at: String,
}

/// A vehicle expense entry (fuel, maintenance, fines, ...).
#[derive(Debug, Clone, serde::Serialize, serde::Deserialize)]
pub struct Expense {
    pub id: Option<i64>,
    pub imei: String,
    /// `unavoidable` | `avoidable`
    #[serde(default = "default_expense_group")]
    pub category_group: String,
    /// Fuel | Tyre | Maintenance | Breakdown | Accident | Depreciation
    /// | Financing | Fines | Toll Roads
    #[serde(default = "default_expense_category")]
    pub category: String,
    #[serde(default)]
    pub amount: f64,
    #[serde(default = "default_currency")]
    pub currency: String,
    #[serde(default)]
    pub note: Option<String>,
    #[serde(default)]
    pub timestamp_ms: u64,
    #[serde(default)]
    pub created_at: Option<String>,
}

fn default_expense_group() -> String {
    "unavoidable".to_string()
}

fn default_expense_category() -> String {
    "Fuel".to_string()
}

fn default_currency() -> String {
    "MAD".to_string()
}

pub const EXPENSE_GROUPS: &[&str] = &["unavoidable", "avoidable"];
pub const EXPENSE_CATEGORIES: &[&str] = &[
    "Fuel",
    "Tyre",
    "Maintenance",
    "Breakdown",
    "Accident",
    "Depreciation",
    "Financing",
    "Fines",
    "Toll Roads",
];

pub fn normalize_expense_group(v: &str) -> String {
    let t = v.trim().to_lowercase();
    if t == "avoidable" {
        "avoidable".to_string()
    } else {
        "unavoidable".to_string()
    }
}

pub fn normalize_expense_category(v: &str) -> String {
    for c in EXPENSE_CATEGORIES {
        if c.eq_ignore_ascii_case(v.trim()) {
            return c.to_string();
        }
    }
    "Fuel".to_string()
}

/// A platform user account.
#[derive(Debug, Clone, serde::Serialize)]
pub struct User {
    pub id: i64,
    pub username: String,
    pub role: String,
    pub active: bool,
    pub created_at: String,
    pub last_login: Option<String>,
}

/// User record plus password hash, used only during authentication.
#[derive(Debug, Clone)]
pub struct UserAuth {
    pub user: User,
    pub password_hash: String,
}

/// Platform-wide settings.
#[derive(Debug, Clone, serde::Serialize, serde::Deserialize)]
pub struct AppSettings {
    pub platform_name: String,
    pub overspeed_kmh: u16,
    pub online_timeout_seconds: i64,
    /// Minutes of continuous stationary (<=3 km/h) before an `idle` alert.
    #[serde(default = "default_idle_minutes")]
    pub idle_threshold_minutes: i64,
    /// Google Maps JavaScript API key (browser key, domain-restricted).
    /// Empty = maps show a setup hint. Never commit a real key.
    #[serde(default)]
    pub google_maps_api_key: String,
    /// Platform color theme: one of `light`, `dark`, `ocean`, `auto`.
    /// `auto` follows the visitor's OS preference. Unknown values fall
    /// back to `auto` when read.
    #[serde(default = "default_theme")]
    pub theme: String,
    /// Map stack: `osm` (default, free OpenStreetMap tiles — no key, no
    /// billing) or `google` (Google Maps JavaScript API, needs an API key).
    /// Unknown values fall back to `osm` when read.
    #[serde(default = "default_map_provider")]
    pub map_provider: String,
    /// Platform language: one of `en`, `fr`, `ar` (English, Français,
    /// العربية). Unknown values fall back to `en` when read. The admin
    /// default lives here; each browser can override it locally.
    #[serde(default = "default_language")]
    pub language: String,
}

fn default_idle_minutes() -> i64 {
    15
}

fn default_language() -> String {
    "en".to_string()
}

fn default_map_provider() -> String {
    "osm".to_string()
}

fn default_theme() -> String {
    "auto".to_string()
}

/// Theme names accepted by the settings API and the web UI.
pub const SETTING_THEMES: &[&str] = &["light", "dark", "ocean", "auto"];

/// Normalize a stored or submitted theme name; anything unknown becomes `auto`.
pub fn normalize_theme(value: &str) -> String {
    let v = value.trim().to_lowercase();
    if SETTING_THEMES.contains(&v.as_str()) {
        v
    } else {
        default_theme()
    }
}

/// Map providers accepted by the settings API and the web UI.
pub const SETTING_MAP_PROVIDERS: &[&str] = &["osm", "google"];

/// Normalize a stored or submitted provider name; unknown becomes `osm`.
pub fn normalize_map_provider(value: &str) -> String {
    let v = value.trim().to_lowercase();
    if SETTING_MAP_PROVIDERS.contains(&v.as_str()) {
        v
    } else {
        default_map_provider()
    }
}

/// Languages accepted by the settings API and the web UI.
pub const SETTING_LANGUAGES: &[&str] = &["en", "fr", "ar"];

/// Normalize a stored or submitted language name; unknown becomes `en`.
pub fn normalize_language(value: &str) -> String {
    let v = value.trim().to_lowercase();
    if SETTING_LANGUAGES.contains(&v.as_str()) {
        v
    } else {
        default_language()
    }
}

impl Default for AppSettings {
    fn default() -> Self {
        Self {
            platform_name: "TrackPulse".to_string(),
            overspeed_kmh: 80,
            online_timeout_seconds: 300,
            idle_threshold_minutes: default_idle_minutes(),
            google_maps_api_key: String::new(),
            theme: default_theme(),
            map_provider: default_map_provider(),
            language: default_language(),
        }
    }
}

fn row_to_user(row: &rusqlite::Row<'_>) -> rusqlite::Result<User> {
    Ok(User {
        id: row.get(0)?,
        username: row.get(1)?,
        role: row.get(2)?,
        active: row.get::<_, i64>(3)? != 0,
        created_at: row.get(4)?,
        last_login: row.get(5)?,
    })
}

/// Read the 10 trailing CAN columns (`rpm` … `can_stale`) starting at `base`.
/// Returns `(rpm, coolant_c, tps_pct, spd_can, odo_can_km, handbrake,
/// footbrake, can_age_ms, can, can_stale)`. `can_json` text is parsed
/// leniently: invalid JSON becomes `None` rather than failing the whole row.
#[allow(clippy::type_complexity)]
fn read_can_fields(
    row: &rusqlite::Row<'_>,
    base: usize,
) -> rusqlite::Result<(
    Option<i64>,
    Option<i64>,
    Option<f64>,
    Option<f64>,
    Option<f64>,
    Option<i64>,
    Option<i64>,
    Option<i64>,
    Option<serde_json::Value>,
    Option<bool>,
)> {
    let rpm: Option<i64> = row.get(base)?;
    let coolant_c: Option<i64> = row.get(base + 1)?;
    let tps_pct: Option<f64> = row.get(base + 2)?;
    let spd_can: Option<f64> = row.get(base + 3)?;
    let odo_can_km: Option<f64> = row.get(base + 4)?;
    let handbrake: Option<i64> = row.get(base + 5)?;
    let footbrake: Option<i64> = row.get(base + 6)?;
    let can_age_ms: Option<i64> = row.get(base + 7)?;
    let can_json: Option<String> = row.get(base + 8)?;
    let can_stale: Option<i64> = row.get(base + 9)?;
    let can = can_json.and_then(|s| serde_json::from_str(&s).ok());
    Ok((
        rpm,
        coolant_c,
        tps_pct,
        spd_can,
        odo_can_km,
        handbrake,
        footbrake,
        can_age_ms,
        can,
        can_stale.map(|v| v != 0),
    ))
}

/// Add a column to an existing table if it is missing (simple migration).
fn ensure_column(conn: &Connection, table: &str, column: &str, decl: &str) -> rusqlite::Result<()> {
    let exists = {
        let mut stmt = conn.prepare(&format!("PRAGMA table_info({})", table))?;
        let mut rows = stmt.query([])?;
        let mut found = false;
        while let Some(row) = rows.next()? {
            let name: String = row.get(1)?;
            if name == column {
                found = true;
                break;
            }
        }
        found
    };

    if !exists {
        conn.execute(
            &format!("ALTER TABLE {} ADD COLUMN {} {}", table, column, decl),
            [],
        )?;
    }
    Ok(())
}

/// SQLite-backed storage.
pub struct SqliteStorage {
    conn: Connection,
}

impl SqliteStorage {
    /// Open (or create) the database file and run the schema migration.
    pub fn open(path: impl AsRef<Path>) -> rusqlite::Result<Self> {
        let conn = Connection::open_with_flags(
            path.as_ref(),
            OpenFlags::SQLITE_OPEN_READ_WRITE | OpenFlags::SQLITE_OPEN_CREATE,
        )?;

        conn.pragma_update(None, "journal_mode", &"WAL")?;
        conn.pragma_update(None, "foreign_keys", &"ON")?;
        conn.busy_timeout(std::time::Duration::from_secs(5))?;

        Self::migrate(&conn)?;
        Ok(Self { conn })
    }

    fn migrate(conn: &Connection) -> rusqlite::Result<()> {
        conn.execute_batch(
            "
            CREATE TABLE IF NOT EXISTS devices (
                imei TEXT PRIMARY KEY,
                first_seen TEXT NOT NULL DEFAULT (datetime('now')),
                last_seen TEXT NOT NULL DEFAULT (datetime('now'))
            );

            CREATE TABLE IF NOT EXISTS positions (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                imei TEXT NOT NULL,
                timestamp_ms INTEGER NOT NULL,
                latitude REAL NOT NULL,
                longitude REAL NOT NULL,
                altitude INTEGER NOT NULL,
                speed INTEGER NOT NULL,
                angle INTEGER NOT NULL,
                satellites INTEGER NOT NULL,
                odometer_m INTEGER,
                fuel_level REAL,
                device_battery_mv INTEGER,
                vehicle_battery_mv INTEGER,
                gsm_signal INTEGER,
                ignition INTEGER,
                received_at TEXT NOT NULL DEFAULT (datetime('now')),
                FOREIGN KEY (imei) REFERENCES devices(imei)
            );

            CREATE INDEX IF NOT EXISTS idx_positions_imei_time
                ON positions (imei, timestamp_ms DESC);

            -- Standalone ESP32 snapshots (no GPS fix required).
            CREATE TABLE IF NOT EXISTS can_snapshots (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                imei TEXT NOT NULL,
                arrival_ms INTEGER NOT NULL,
                snapshot_json TEXT NOT NULL
            );

            CREATE INDEX IF NOT EXISTS idx_can_imei_arrival
                ON can_snapshots (imei, arrival_ms DESC);

            CREATE TABLE IF NOT EXISTS geofences (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                name TEXT NOT NULL,
                geojson TEXT NOT NULL,
                user_id INTEGER REFERENCES users(id) ON DELETE CASCADE,
                created_at TEXT NOT NULL DEFAULT (datetime('now'))
            );

            -- NOTE: idx_geofences_user is created after the ensure_column
            -- migration below: older databases lack the user_id column until
            -- migrated, and creating the index first aborts startup there.

            CREATE TABLE IF NOT EXISTS events (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                imei TEXT NOT NULL,
                type TEXT NOT NULL,
                message TEXT NOT NULL,
                timestamp_ms INTEGER NOT NULL,
                created_at TEXT NOT NULL DEFAULT (datetime('now'))
            );

            CREATE INDEX IF NOT EXISTS idx_events_imei_time
                ON events (imei, timestamp_ms DESC);

            CREATE TABLE IF NOT EXISTS users (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                username TEXT NOT NULL UNIQUE COLLATE NOCASE,
                password_hash TEXT NOT NULL,
                role TEXT NOT NULL DEFAULT 'viewer',
                active INTEGER NOT NULL DEFAULT 1,
                created_at TEXT NOT NULL DEFAULT (datetime('now')),
                last_login TEXT
            );

            CREATE TABLE IF NOT EXISTS sessions (
                token TEXT PRIMARY KEY,
                user_id INTEGER NOT NULL,
                created_at TEXT NOT NULL DEFAULT (datetime('now')),
                expires_at INTEGER NOT NULL,
                FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE
            );

            CREATE INDEX IF NOT EXISTS idx_sessions_expires
                ON sessions (expires_at);

            CREATE TABLE IF NOT EXISTS settings (
                key TEXT PRIMARY KEY,
                value TEXT NOT NULL
            );

            CREATE TABLE IF NOT EXISTS user_devices (
                user_id INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
                imei TEXT NOT NULL REFERENCES devices(imei) ON DELETE CASCADE,
                PRIMARY KEY (user_id, imei)
            );

            CREATE INDEX IF NOT EXISTS idx_user_devices_imei
                ON user_devices (imei);

            CREATE TABLE IF NOT EXISTS expenses (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                imei TEXT NOT NULL REFERENCES devices(imei) ON DELETE CASCADE,
                category_group TEXT NOT NULL DEFAULT 'unavoidable',
                category TEXT NOT NULL DEFAULT 'Fuel',
                amount REAL NOT NULL DEFAULT 0,
                currency TEXT NOT NULL DEFAULT 'MAD',
                note TEXT,
                timestamp_ms INTEGER NOT NULL DEFAULT 0,
                created_at TEXT NOT NULL DEFAULT (datetime('now'))
            );

            CREATE INDEX IF NOT EXISTS idx_expenses_imei_time
                ON expenses (imei, timestamp_ms DESC);
            ",
        )?;

        // Older databases: ensure the expenses table exists (migrate() runs
        // CREATE TABLE IF NOT EXISTS above, this is a no-op safety net for
        // very old DBs where the batch may have predated the table).
        conn.execute_batch(
            "CREATE TABLE IF NOT EXISTS expenses (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                imei TEXT NOT NULL REFERENCES devices(imei) ON DELETE CASCADE,
                category_group TEXT NOT NULL DEFAULT 'unavoidable',
                category TEXT NOT NULL DEFAULT 'Fuel',
                amount REAL NOT NULL DEFAULT 0,
                currency TEXT NOT NULL DEFAULT 'MAD',
                note TEXT,
                timestamp_ms INTEGER NOT NULL DEFAULT 0,
                created_at TEXT NOT NULL DEFAULT (datetime('now'))
            );
            CREATE INDEX IF NOT EXISTS idx_expenses_imei_time
                ON expenses (imei, timestamp_ms DESC);",
        )?;;

        // Migrate databases created before the telemetry columns existed.
        ensure_column(conn, "positions", "odometer_m", "INTEGER")?;
        ensure_column(conn, "positions", "fuel_level", "REAL")?;
        ensure_column(conn, "positions", "device_battery_mv", "INTEGER")?;
        ensure_column(conn, "positions", "vehicle_battery_mv", "INTEGER")?;
        ensure_column(conn, "positions", "gsm_signal", "INTEGER")?;
        ensure_column(conn, "positions", "ignition", "INTEGER")?;
        ensure_column(conn, "devices", "name", "TEXT")?;
        // Per-user geofences: zones created before this column existed keep
        // user_id NULL (legacy global zones, admin-visible only).
        ensure_column(conn, "geofences", "user_id", "INTEGER")?;
        conn.execute_batch(
            "CREATE INDEX IF NOT EXISTS idx_geofences_user ON geofences (user_id);",
        )?;
        // ESP32 CAN enrichment (hybrid: typed queryable columns + can_json).
        ensure_column(conn, "positions", "rpm", "INTEGER")?;
        ensure_column(conn, "positions", "coolant_c", "INTEGER")?;
        ensure_column(conn, "positions", "tps_pct", "REAL")?;
        ensure_column(conn, "positions", "spd_can", "REAL")?;
        ensure_column(conn, "positions", "odo_can_km", "REAL")?;
        ensure_column(conn, "positions", "handbrake", "INTEGER")?;
        ensure_column(conn, "positions", "footbrake", "INTEGER")?;
        ensure_column(conn, "positions", "can_age_ms", "INTEGER")?;
        ensure_column(conn, "positions", "can_json", "TEXT")?;
        ensure_column(conn, "positions", "can_stale", "INTEGER")?;

        Ok(())
    }

    /// Insert a parsed position, upserting the device record (heartbeat).
    /// Stores the position unless it is an invalid no-fix (0,0) retransmit-safe:
    /// returns `true` when a new row was written, `false` when the fix was
    /// skipped (invalid coordinates or an exact duplicate of a stored row).
    /// The device heartbeat (`last_seen`) is always refreshed.
    pub fn insert_position(&self, pos: &Position) -> rusqlite::Result<bool> {
        self.conn.execute(
            "
            INSERT INTO devices (imei, first_seen, last_seen)
            VALUES (?1, datetime('now'), datetime('now'))
            ON CONFLICT(imei) DO UPDATE SET last_seen = datetime('now')
            ",
            params![pos.imei],
        )?;

        // No GPS fix (tracker sends 0,0 when it has no fix): keep the device
        // heartbeat above, but don't store or broadcast a bogus point at
        // Null Island — it draws ocean-crossing jumps on every map.
        if pos.latitude == 0.0 && pos.longitude == 0.0 {
            return Ok(false);
        }

        // De-duplicate tracker retransmits: the same fix sometimes arrives
        // twice ~10 ms apart with identical coordinates (lost data ACK or
        // double record), defeating exact-timestamp matching. Collapse rows
        // from the same second at the same spot — a real 1 Hz stream always
        // moves between seconds when driving, and dropping one of two
        // identical parked fixes loses nothing.
        let dup: i64 = self.conn.query_row(
            "
            SELECT COUNT(*) FROM positions
            WHERE imei = ?1 AND ABS(timestamp_ms - ?2) < 1000 AND latitude = ?3 AND longitude = ?4
            ",
            params![pos.imei, pos.timestamp_ms, pos.latitude, pos.longitude],
            |row| row.get(0),
        )?;
        if dup > 0 {
            return Ok(false);
        }

        self.conn.execute(
            "
            INSERT INTO positions
                (imei, timestamp_ms, latitude, longitude, altitude, speed, angle, satellites,
                 odometer_m, fuel_level, device_battery_mv, vehicle_battery_mv, gsm_signal, ignition,
                 rpm, coolant_c, tps_pct, spd_can, odo_can_km, handbrake, footbrake, can_age_ms, can_json, can_stale)
            VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11, ?12, ?13, ?14,
                    ?15, ?16, ?17, ?18, ?19, ?20, ?21, ?22, ?23, ?24)
            ",
            params![
                pos.imei,
                pos.timestamp_ms,
                pos.latitude,
                pos.longitude,
                pos.altitude,
                pos.speed,
                pos.angle,
                pos.satellites,
                pos.odometer_m,
                pos.fuel_level,
                pos.device_battery_mv,
                pos.vehicle_battery_mv,
                pos.gsm_signal,
                pos.ignition,
                pos.rpm,
                pos.coolant_c,
                pos.tps_pct,
                pos.spd_can,
                pos.odo_can_km,
                pos.handbrake,
                pos.footbrake,
                pos.can_age_ms,
                pos.can.as_ref().map(|v| v.to_string()),
                pos.can_stale.map(|b| b as i64),
            ],
        )?;

        Ok(true)
    }

    /// Standalone ESP32 CAN snapshots, stored per publish — no GPS fix
    /// required. Lets Reports/Replay show telemetry even while the tracker
    /// is asleep. Pruned to [`CAN_HISTORY_DAYS`].
    pub fn insert_can_snapshot(
        &self,
        imei: &str,
        snap: &crate::can_mqtt::CanSnapshot,
    ) -> rusqlite::Result<()> {
        let json = serde_json::to_string(snap).unwrap_or_default();
        self.conn.execute(
            "INSERT INTO can_snapshots (imei, arrival_ms, snapshot_json) VALUES (?1, ?2, ?3)",
            params![imei, snap.arrival_ms, json],
        )?;
        let cutoff = snap.arrival_ms.saturating_sub(CAN_HISTORY_DAYS as u64 * 86_400_000);
        self.conn.execute(
            "DELETE FROM can_snapshots WHERE arrival_ms < ?1",
            params![cutoff],
        )?;
        Ok(())
    }

    /// Newest-first standalone CAN snapshots for an IMEI in a time range.
    pub fn get_can_history(
        &self,
        imei: &str,
        from_ms: Option<u64>,
        to_ms: Option<u64>,
        limit: usize,
    ) -> rusqlite::Result<Vec<crate::can_mqtt::CanSnapshot>> {
        let mut query = String::from(
            "SELECT snapshot_json FROM can_snapshots WHERE imei = ?1",
        );
        let mut params: Vec<Box<dyn rusqlite::ToSql>> = vec![Box::new(imei.to_string())];
        if let Some(from) = from_ms {
            query.push_str(" AND arrival_ms >= ?");
            params.push(Box::new(from as i64));
        }
        if let Some(to) = to_ms {
            query.push_str(" AND arrival_ms <= ?");
            params.push(Box::new(to as i64));
        }
        query.push_str(" ORDER BY arrival_ms DESC LIMIT ?");
        params.push(Box::new(limit as i64));
        let mut stmt = self.conn.prepare(&query)?;
        let param_refs: Vec<&dyn rusqlite::ToSql> = params.iter().map(|p| p.as_ref()).collect();
        let rows = stmt.query_map(&param_refs[..], |row| {
            let json: String = row.get(0)?;
            Ok(json)
        })?;
        let mut out = Vec::new();
        for row in rows {
            let json: String = row?;
            if let Ok(snap) = serde_json::from_str::<crate::can_mqtt::CanSnapshot>(&json) {
                out.push(snap);
            }
        }
        Ok(out)
    }

    /// Return all devices with online/offline status and their latest position.
    /// A device is "online" if it sent a position within the configured timeout.
    pub fn get_devices(&self) -> rusqlite::Result<Vec<Device>> {
        let online_window = self.get_settings()?.online_timeout_seconds;
        let now = Utc::now().timestamp();

        let mut stmt = self.conn.prepare(
            "
            SELECT d.imei, d.name, d.first_seen, d.last_seen,
                   p.timestamp_ms, p.latitude, p.longitude,
                   p.altitude, p.speed, p.angle, p.satellites,
                   p.odometer_m, p.fuel_level, p.device_battery_mv,
                   p.vehicle_battery_mv, p.gsm_signal, p.ignition,
                   p.rpm, p.coolant_c, p.tps_pct, p.spd_can, p.odo_can_km,
                   p.handbrake, p.footbrake, p.can_age_ms, p.can_json, p.can_stale
            FROM devices d
            LEFT JOIN positions p ON p.id = (
                SELECT id FROM positions
                WHERE imei = d.imei
                ORDER BY timestamp_ms DESC, id DESC
                LIMIT 1
            )
            ORDER BY d.last_seen DESC
            ",
        )?;

        let rows = stmt.query_map([], |row| {
            let imei: String = row.get(0)?;
            let name: Option<String> = row.get(1)?;
            let first_seen: String = row.get(2)?;
            let last_seen: String = row.get(3)?;

            let online = NaiveDateTime::parse_from_str(&last_seen, "%Y-%m-%d %H:%M:%S")
                .ok()
                .map(|ndt| now - ndt.and_utc().timestamp() <= online_window)
                .unwrap_or(false);

            let latest = match row.get::<_, Option<i64>>(4)? {
                Some(ts) => {
                    let (rpm, coolant_c, tps_pct, spd_can, odo_can_km, handbrake, footbrake, can_age_ms, can, can_stale) =
                        read_can_fields(row, 17)?;
                    Some(Position {
                    imei: imei.clone(),
                    timestamp_ms: ts as u64,
                    latitude: row.get(5)?,
                    longitude: row.get(6)?,
                    altitude: row.get(7)?,
                    speed: row.get(8)?,
                    angle: row.get(9)?,
                    satellites: row.get(10)?,
                    odometer_m: row.get(11)?,
                    fuel_level: row.get(12)?,
                    device_battery_mv: row.get(13)?,
                    vehicle_battery_mv: row.get(14)?,
                    gsm_signal: row.get(15)?,
                    ignition: row.get(16)?,
                    rpm,
                    coolant_c,
                    tps_pct,
                    spd_can,
                    odo_can_km,
                    handbrake,
                    footbrake,
                    can_age_ms,
                    can,
                    can_stale,
                })
                },
                None => None,
            };

            Ok(Device {
                imei,
                name,
                first_seen,
                last_seen,
                online,
                latest,
            })
        })?;

        let mut out = Vec::new();
        for row in rows {
            out.push(row?);
        }
        Ok(out)
    }

    /// Register a device before it first connects. It stays offline until the
    /// tracker sends its first position.
    pub fn create_device(&self, imei: &str, name: &str) -> rusqlite::Result<()> {
        self.conn.execute(
            "INSERT INTO devices (imei, name, last_seen)
             VALUES (?1, ?2, '1970-01-01 00:00:00')",
            params![imei, name],
        )?;
        Ok(())
    }

    /// Rename a device. Returns false when the IMEI is not registered.
    pub fn update_device_name(&self, imei: &str, name: &str) -> rusqlite::Result<bool> {
        let changed = self.conn.execute(
            "UPDATE devices SET name = ?1 WHERE imei = ?2",
            params![name, imei],
        )?;
        Ok(changed > 0)
    }

    /// Delete a device together with its positions and events.
    pub fn delete_device(&self, imei: &str) -> rusqlite::Result<bool> {
        self.conn
            .execute("DELETE FROM positions WHERE imei = ?1", params![imei])?;
        self.conn
            .execute("DELETE FROM events WHERE imei = ?1", params![imei])?;
        let changed = self
            .conn
            .execute("DELETE FROM devices WHERE imei = ?1", params![imei])?;
        Ok(changed > 0)
    }

    /// Look up a single device (including its latest position).
    pub fn get_device(&self, imei: &str) -> rusqlite::Result<Option<Device>> {
        Ok(self
            .get_devices()?
            .into_iter()
            .find(|device| device.imei == imei))
    }

    // ------------------------------------------------------------------
    // Per-user device assignments (viewers only see assigned devices;
    // admins always see everything).
    // ------------------------------------------------------------------

    /// Assign a device to a user. Idempotent; errors on unknown user/device.
    pub fn assign_device(&self, user_id: i64, imei: &str) -> rusqlite::Result<()> {
        let user: Option<i64> = self
            .conn
            .query_row("SELECT id FROM users WHERE id = ?1", params![user_id], |r| r.get(0))
            .optional()?;
        if user.is_none() {
            return Err(rusqlite::Error::QueryReturnedNoRows);
        }
        let device: Option<String> = self
            .conn
            .query_row("SELECT imei FROM devices WHERE imei = ?1", params![imei], |r| r.get(0))
            .optional()?;
        if device.is_none() {
            return Err(rusqlite::Error::QueryReturnedNoRows);
        }
        self.conn.execute(
            "INSERT INTO user_devices (user_id, imei) VALUES (?1, ?2) ON CONFLICT DO NOTHING",
            params![user_id, imei],
        )?;
        Ok(())
    }

    /// Remove a device assignment. Returns true when a row was removed.
    pub fn unassign_device(&self, user_id: i64, imei: &str) -> rusqlite::Result<bool> {
        let changed = self.conn.execute(
            "DELETE FROM user_devices WHERE user_id = ?1 AND imei = ?2",
            params![user_id, imei],
        )?;
        Ok(changed > 0)
    }

    /// IMEIs assigned to a user, ordered for stable output.
    pub fn get_user_device_imeis(&self, user_id: i64) -> rusqlite::Result<Vec<String>> {
        let mut stmt = self
            .conn
            .prepare("SELECT imei FROM user_devices WHERE user_id = ?1 ORDER BY imei")?;
        let rows = stmt.query_map(params![user_id], |row| row.get(0))?;
        let mut out = Vec::new();
        for row in rows {
            out.push(row?);
        }
        Ok(out)
    }

    /// User IDs a device is assigned to.
    pub fn get_device_user_ids(&self, imei: &str) -> rusqlite::Result<Vec<i64>> {
        let mut stmt = self
            .conn
            .prepare("SELECT user_id FROM user_devices WHERE imei = ?1 ORDER BY user_id")?;
        let rows = stmt.query_map(params![imei], |row| row.get(0))?;
        let mut out = Vec::new();
        for row in rows {
            out.push(row?);
        }
        Ok(out)
    }

    /// Whether `user_id` may access `imei` (admins bypass assignments).
    pub fn user_can_access(&self, user_id: i64, is_admin: bool, imei: &str) -> rusqlite::Result<bool> {
        if is_admin {
            return Ok(true);
        }
        let n: i64 = self.conn.query_row(
            "SELECT COUNT(*) FROM user_devices WHERE user_id = ?1 AND imei = ?2",
            params![user_id, imei],
            |r| r.get(0),
        )?;
        Ok(n > 0)
    }

    /// Devices visible to a user: everything for admins, assignments for others.
    pub fn get_visible_devices(
        &self,
        user_id: i64,
        is_admin: bool,
    ) -> rusqlite::Result<Vec<Device>> {
        let all = self.get_devices()?;
        if is_admin {
            return Ok(all);
        }
        let allowed = self.get_user_device_imeis(user_id)?;
        Ok(all
            .into_iter()
            .filter(|d| allowed.contains(&d.imei))
            .collect())
    }

    /// Aggregate platform statistics for the dashboard.
    pub fn get_stats(&self) -> rusqlite::Result<Stats> {
        let online_window = self.get_settings()?.online_timeout_seconds;
        let devices_total = self
            .conn
            .query_row("SELECT COUNT(*) FROM devices", [], |r| r.get(0))?;
        let devices_online = self.conn.query_row(
            "SELECT COUNT(*) FROM devices
             WHERE (strftime('%s','now') - strftime('%s', last_seen)) <= ?1",
            params![online_window],
            |r| r.get(0),
        )?;
        let positions_total = self
            .conn
            .query_row("SELECT COUNT(*) FROM positions", [], |r| r.get(0))?;
        let events_total = self
            .conn
            .query_row("SELECT COUNT(*) FROM events", [], |r| r.get(0))?;
        let positions_today = self.conn.query_row(
            "SELECT COUNT(*) FROM positions WHERE date(received_at) = date('now')",
            [],
            |r| r.get(0),
        )?;
        let events_today = self.conn.query_row(
            "SELECT COUNT(*) FROM events WHERE date(created_at) = date('now')",
            [],
            |r| r.get(0),
        )?;

        Ok(Stats {
            devices_total,
            devices_online,
            positions_total,
            events_total,
            positions_today,
            events_today,
        })
    }

    // ------------------------------------------------------------------
    // Users and sessions
    // ------------------------------------------------------------------

    pub fn user_count(&self) -> rusqlite::Result<i64> {
        self.conn
            .query_row("SELECT COUNT(*) FROM users", [], |r| r.get(0))
    }

    pub fn create_user(
        &self,
        username: &str,
        password_hash: &str,
        role: &str,
    ) -> rusqlite::Result<i64> {
        self.conn.execute(
            "INSERT INTO users (username, password_hash, role) VALUES (?1, ?2, ?3)",
            params![username, password_hash, role],
        )?;
        Ok(self.conn.last_insert_rowid())
    }

    pub fn find_user_by_username(&self, username: &str) -> rusqlite::Result<Option<UserAuth>> {
        let mut stmt = self.conn.prepare(
            "SELECT id, username, role, active, created_at, last_login, password_hash
             FROM users WHERE username = ?1",
        )?;
        stmt.query_row(params![username], |row| {
            Ok(UserAuth {
                user: row_to_user(row)?,
                password_hash: row.get(6)?,
            })
        })
        .optional()
    }

    pub fn get_user(&self, id: i64) -> rusqlite::Result<Option<User>> {
        let mut stmt = self.conn.prepare(
            "SELECT id, username, role, active, created_at, last_login
             FROM users WHERE id = ?1",
        )?;
        stmt.query_row(params![id], row_to_user).optional()
    }

    pub fn list_users(&self) -> rusqlite::Result<Vec<User>> {
        let mut stmt = self.conn.prepare(
            "SELECT id, username, role, active, created_at, last_login
             FROM users ORDER BY created_at ASC, id ASC",
        )?;
        let rows = stmt.query_map([], row_to_user)?;
        let mut out = Vec::new();
        for row in rows {
            out.push(row?);
        }
        Ok(out)
    }

    pub fn update_user(
        &self,
        id: i64,
        role: Option<&str>,
        active: Option<bool>,
    ) -> rusqlite::Result<()> {
        if let Some(role) = role {
            self.conn.execute(
                "UPDATE users SET role = ?1 WHERE id = ?2",
                params![role, id],
            )?;
        }
        if let Some(active) = active {
            self.conn.execute(
                "UPDATE users SET active = ?1 WHERE id = ?2",
                params![active as i64, id],
            )?;
        }
        Ok(())
    }

    pub fn update_user_password(&self, id: i64, password_hash: &str) -> rusqlite::Result<()> {
        self.conn.execute(
            "UPDATE users SET password_hash = ?1 WHERE id = ?2",
            params![password_hash, id],
        )?;
        Ok(())
    }

    pub fn set_last_login(&self, id: i64) -> rusqlite::Result<()> {
        self.conn.execute(
            "UPDATE users SET last_login = datetime('now') WHERE id = ?1",
            params![id],
        )?;
        Ok(())
    }

    pub fn delete_user(&self, id: i64) -> rusqlite::Result<()> {
        self.conn
            .execute("DELETE FROM sessions WHERE user_id = ?1", params![id])?;
        // Owned geofences go with the account (covers pre-FK databases where
        // the column was added via ensure_column without a FK clause).
        let _ = self
            .conn
            .execute("DELETE FROM geofences WHERE user_id = ?1", params![id]);
        self.conn
            .execute("DELETE FROM users WHERE id = ?1", params![id])?;
        Ok(())
    }

    pub fn count_active_admins(&self) -> rusqlite::Result<i64> {
        self.conn.query_row(
            "SELECT COUNT(*) FROM users WHERE role = 'admin' AND active = 1",
            [],
            |r| r.get(0),
        )
    }

    pub fn create_session(
        &self,
        token: &str,
        user_id: i64,
        expires_at: i64,
    ) -> rusqlite::Result<()> {
        self.conn.execute(
            "INSERT INTO sessions (token, user_id, expires_at) VALUES (?1, ?2, ?3)",
            params![token, user_id, expires_at],
        )?;
        Ok(())
    }

    pub fn get_session_user(&self, token: &str, now: i64) -> rusqlite::Result<Option<User>> {
        let mut stmt = self.conn.prepare(
            "SELECT u.id, u.username, u.role, u.active, u.created_at, u.last_login
             FROM sessions s
             JOIN users u ON u.id = s.user_id
             WHERE s.token = ?1 AND s.expires_at > ?2 AND u.active = 1",
        )?;
        stmt.query_row(params![token, now], row_to_user).optional()
    }

    pub fn delete_session(&self, token: &str) -> rusqlite::Result<()> {
        self.conn
            .execute("DELETE FROM sessions WHERE token = ?1", params![token])?;
        Ok(())
    }

    pub fn delete_user_sessions(&self, user_id: i64) -> rusqlite::Result<()> {
        self.conn
            .execute("DELETE FROM sessions WHERE user_id = ?1", params![user_id])?;
        Ok(())
    }

    pub fn cleanup_expired_sessions(&self, now: i64) -> rusqlite::Result<()> {
        self.conn
            .execute("DELETE FROM sessions WHERE expires_at <= ?1", params![now])?;
        Ok(())
    }

    // ------------------------------------------------------------------
    // Settings
    // ------------------------------------------------------------------

    pub fn get_settings(&self) -> rusqlite::Result<AppSettings> {
        let mut stmt = self.conn.prepare("SELECT key, value FROM settings")?;
        let rows = stmt.query_map([], |row| {
            Ok((row.get::<_, String>(0)?, row.get::<_, String>(1)?))
        })?;

        let mut values = HashMap::new();
        for row in rows {
            let (key, value) = row?;
            values.insert(key, value);
        }

        let mut settings = AppSettings::default();
        if let Some(value) = values.get("platform_name") {
            if !value.trim().is_empty() {
                settings.platform_name = value.clone();
            }
        }
        if let Some(value) = values
            .get("overspeed_kmh")
            .and_then(|value| value.parse::<u16>().ok())
        {
            settings.overspeed_kmh = value;
        }
        if let Some(value) = values
            .get("online_timeout_seconds")
            .and_then(|value| value.parse::<i64>().ok())
        {
            settings.online_timeout_seconds = value;
        }
        if let Some(value) = values
            .get("idle_threshold_minutes")
            .and_then(|value| value.parse::<i64>().ok())
        {
            if (5..=180).contains(&value) {
                settings.idle_threshold_minutes = value;
            }
        }
        if let Some(value) = values.get("google_maps_api_key") {
            let v = value.trim().to_string();
            if v.len() <= 300 {
                settings.google_maps_api_key = v;
            }
        }
        if let Some(value) = values.get("theme") {
            settings.theme = normalize_theme(value);
        }
        if let Some(value) = values.get("map_provider") {
            settings.map_provider = normalize_map_provider(value);
        }
        if let Some(value) = values.get("language") {
            settings.language = normalize_language(value);
        }

        Ok(settings)
    }

    pub fn update_settings(&self, settings: &AppSettings) -> rusqlite::Result<()> {
        let entries = [
            ("platform_name", settings.platform_name.clone()),
            ("overspeed_kmh", settings.overspeed_kmh.to_string()),
            (
                "online_timeout_seconds",
                settings.online_timeout_seconds.to_string(),
            ),
            (
                "idle_threshold_minutes",
                settings.idle_threshold_minutes.to_string(),
            ),
            (
                "google_maps_api_key",
                settings.google_maps_api_key.trim().to_string(),
            ),
            ("theme", normalize_theme(&settings.theme)),
            ("map_provider", normalize_map_provider(&settings.map_provider)),
            ("language", normalize_language(&settings.language)),
        ];

        for (key, value) in entries {
            self.conn.execute(
                "INSERT INTO settings (key, value) VALUES (?1, ?2)
                 ON CONFLICT(key) DO UPDATE SET value = excluded.value",
                params![key, value],
            )?;
        }
        Ok(())
    }

    /// Return positions for a given IMEI (newest first), limited to `limit`.
    pub fn get_positions(&self, imei: &str, limit: usize) -> rusqlite::Result<Vec<Position>> {
        let mut stmt = self.conn.prepare(
            "
            SELECT timestamp_ms, latitude, longitude, altitude, speed, angle, satellites,
                   odometer_m, fuel_level, device_battery_mv, vehicle_battery_mv, gsm_signal, ignition,
                   rpm, coolant_c, tps_pct, spd_can, odo_can_km, handbrake, footbrake, can_age_ms, can_json, can_stale
            FROM positions
            WHERE imei = ?1
            ORDER BY timestamp_ms DESC
            LIMIT ?2
            ",
        )?;

        let rows = stmt.query_map(params![imei, limit as i64], |row| {
            let (rpm, coolant_c, tps_pct, spd_can, odo_can_km, handbrake, footbrake, can_age_ms, can, can_stale) =
                read_can_fields(row, 13)?;
            Ok(Position {
                imei: imei.to_string(),
                timestamp_ms: row.get(0)?,
                latitude: row.get(1)?,
                longitude: row.get(2)?,
                altitude: row.get(3)?,
                speed: row.get(4)?,
                angle: row.get(5)?,
                satellites: row.get(6)?,
                odometer_m: row.get(7)?,
                fuel_level: row.get(8)?,
                device_battery_mv: row.get(9)?,
                vehicle_battery_mv: row.get(10)?,
                gsm_signal: row.get(11)?,
                ignition: row.get(12)?,
                rpm,
                coolant_c,
                tps_pct,
                spd_can,
                odo_can_km,
                handbrake,
                footbrake,
                can_age_ms,
                can,
                can_stale,
            })
        })?;

        let mut out = Vec::new();
        for row in rows {
            out.push(row?);
        }
        Ok(out)
    }

    /// Return positions for a given IMEI within a time range (for track/trace).
    /// `from_ms` and `to_ms` are epoch milliseconds.
    pub fn get_tracks(
        &self,
        imei: &str,
        from_ms: Option<u64>,
        to_ms: Option<u64>,
        limit: usize,
    ) -> rusqlite::Result<Vec<Position>> {
        let mut query = String::from(
            "
            SELECT timestamp_ms, latitude, longitude, altitude, speed, angle, satellites,
                   odometer_m, fuel_level, device_battery_mv, vehicle_battery_mv, gsm_signal, ignition,
                   rpm, coolant_c, tps_pct, spd_can, odo_can_km, handbrake, footbrake, can_age_ms, can_json, can_stale
            FROM positions
            WHERE imei = ?1
            ",
        );
        let mut params: Vec<Box<dyn rusqlite::ToSql>> = vec![Box::new(imei.to_string())];

        if let Some(from) = from_ms {
            query.push_str(" AND timestamp_ms >= ?");
            params.push(Box::new(from as i64));
        }
        if let Some(to) = to_ms {
            query.push_str(" AND timestamp_ms <= ?");
            params.push(Box::new(to as i64));
        }

        // Fetch the newest `limit` records, then return them ascending so
        // callers can draw a track in chronological order.
        query.push_str(" ORDER BY timestamp_ms DESC LIMIT ?");
        params.push(Box::new(limit as i64));

        let mut stmt = self.conn.prepare(&query)?;
        let param_refs: Vec<&dyn rusqlite::ToSql> = params.iter().map(|p| p.as_ref()).collect();

        let rows = stmt.query_map(&param_refs[..], |row| {
            let (rpm, coolant_c, tps_pct, spd_can, odo_can_km, handbrake, footbrake, can_age_ms, can, can_stale) =
                read_can_fields(row, 13)?;
            Ok(Position {
                imei: imei.to_string(),
                timestamp_ms: row.get(0)?,
                latitude: row.get(1)?,
                longitude: row.get(2)?,
                altitude: row.get(3)?,
                speed: row.get(4)?,
                angle: row.get(5)?,
                satellites: row.get(6)?,
                odometer_m: row.get(7)?,
                fuel_level: row.get(8)?,
                device_battery_mv: row.get(9)?,
                vehicle_battery_mv: row.get(10)?,
                gsm_signal: row.get(11)?,
                ignition: row.get(12)?,
                rpm,
                coolant_c,
                tps_pct,
                spd_can,
                odo_can_km,
                handbrake,
                footbrake,
                can_age_ms,
                can,
                can_stale,
            })
        })?;

        let mut out = Vec::new();
        for row in rows {
            out.push(row?);
        }
        out.reverse();
        Ok(out)
    }

    /// Return the list of known device IMEIs.
    pub fn list_devices(&self) -> rusqlite::Result<Vec<String>> {
        let mut stmt = self
            .conn
            .prepare("SELECT imei FROM devices ORDER BY last_seen DESC")?;
        let rows = stmt.query_map([], |row| row.get(0))?;
        let mut out = Vec::new();
        for row in rows {
            out.push(row?);
        }
        Ok(out)
    }

    pub fn len(&self) -> rusqlite::Result<usize> {
        let mut stmt = self.conn.prepare("SELECT COUNT(*) FROM positions")?;
        let count: i64 = stmt.query_row([], |row| row.get(0))?;
        Ok(count as usize)
    }

    pub fn is_empty(&self) -> rusqlite::Result<bool> {
        Ok(self.len()? == 0)
    }

    /// Get the most recent position for a device.
    pub fn latest_position(&self, imei: &str) -> rusqlite::Result<Option<Position>> {
        let mut stmt = self.conn.prepare(
            "
            SELECT timestamp_ms, latitude, longitude, altitude, speed, angle, satellites,
                   odometer_m, fuel_level, device_battery_mv, vehicle_battery_mv, gsm_signal, ignition,
                   rpm, coolant_c, tps_pct, spd_can, odo_can_km, handbrake, footbrake, can_age_ms, can_json, can_stale
            FROM positions
            WHERE imei = ?1
            ORDER BY timestamp_ms DESC
            LIMIT 1
            ",
        )?;
        let row = stmt
            .query_row(params![imei], |row| {
                let (rpm, coolant_c, tps_pct, spd_can, odo_can_km, handbrake, footbrake, can_age_ms, can, can_stale) =
                    read_can_fields(row, 13)?;
                Ok(Position {
                    imei: imei.to_string(),
                    timestamp_ms: row.get(0)?,
                    latitude: row.get(1)?,
                    longitude: row.get(2)?,
                    altitude: row.get(3)?,
                    speed: row.get(4)?,
                    angle: row.get(5)?,
                    satellites: row.get(6)?,
                    odometer_m: row.get(7)?,
                    fuel_level: row.get(8)?,
                    device_battery_mv: row.get(9)?,
                    vehicle_battery_mv: row.get(10)?,
                    gsm_signal: row.get(11)?,
                    ignition: row.get(12)?,
                    rpm,
                    coolant_c,
                    tps_pct,
                    spd_can,
                    odo_can_km,
                    handbrake,
                    footbrake,
                    can_age_ms,
                    can,
                    can_stale,
                })
            })
            .optional()?;
        Ok(row)
    }

    // ------------------------------------------------------------------
    // Geofences
    // ------------------------------------------------------------------

    fn row_to_geofence(row: &rusqlite::Row<'_>) -> rusqlite::Result<Geofence> {
        Ok(Geofence {
            id: row.get(0)?,
            name: row.get(1)?,
            geojson: serde_json::from_str(&row.get::<_, String>(2)?)
                .unwrap_or(serde_json::json!({})),
            user_id: row.get(3)?,
            username: row.get(4).unwrap_or(None),
            created_at: row.get(5)?,
        })
    }

    /// Create a geofence owned by `user_id`. Ownership never changes afterwards.
    pub fn create_geofence(
        &self,
        name: &str,
        geojson: &serde_json::Value,
        user_id: i64,
    ) -> rusqlite::Result<i64> {
        self.conn.execute(
            "INSERT INTO geofences (name, geojson, user_id) VALUES (?1, ?2, ?3)",
            params![name, geojson.to_string(), user_id],
        )?;
        let id = self.conn.last_insert_rowid();
        Ok(id)
    }

    /// Every geofence in the database (all owners + legacy NULL rows).
    /// Used by the TCP detector and trip place-name enrichment so a device
    /// position is tested against all zones regardless of who drew them.
    pub fn get_geofences(&self) -> rusqlite::Result<Vec<Geofence>> {
        let mut stmt = self.conn.prepare(
            "SELECT g.id, g.name, g.geojson, g.user_id, u.username, g.created_at
             FROM geofences g LEFT JOIN users u ON u.id = g.user_id
             ORDER BY g.id DESC",
        )?;
        let rows = stmt.query_map([], Self::row_to_geofence)?;
        let mut out = Vec::new();
        for row in rows {
            out.push(row?);
        }
        Ok(out)
    }

    /// A single geofence by id (with owner info), if it exists.
    pub fn get_geofence(&self, id: i64) -> rusqlite::Result<Option<Geofence>> {
        let mut stmt = self.conn.prepare(
            "SELECT g.id, g.name, g.geojson, g.user_id, u.username, g.created_at
             FROM geofences g LEFT JOIN users u ON u.id = g.user_id
             WHERE g.id = ?1",
        )?;
        stmt.query_row(params![id], Self::row_to_geofence).optional()
    }

    /// Geofences visible to a user: everything (with owner names) for admins,
    /// only `user_id`-owned rows for everyone else. Legacy NULL rows are
    /// admin-visible only.
    pub fn get_geofences_for_user(
        &self,
        user_id: i64,
        is_admin: bool,
    ) -> rusqlite::Result<Vec<Geofence>> {
        if is_admin {
            return self.get_geofences();
        }
        let mut stmt = self.conn.prepare(
            "SELECT g.id, g.name, g.geojson, g.user_id, u.username, g.created_at
             FROM geofences g LEFT JOIN users u ON u.id = g.user_id
             WHERE g.user_id = ?1 ORDER BY g.id DESC",
        )?;
        let rows = stmt.query_map(params![user_id], Self::row_to_geofence)?;
        let mut out = Vec::new();
        for row in rows {
            out.push(row?);
        }
        Ok(out)
    }

    /// Whether `requesting_user_id` may modify the geofence: admins may touch
    /// any row, owners only their own. Legacy NULL rows are admin-only.
    pub fn geofence_editable(
        &self,
        id: i64,
        requesting_user_id: i64,
        is_admin: bool,
    ) -> rusqlite::Result<Option<bool>> {
        let owner: Option<Option<i64>> = self
            .conn
            .query_row(
                "SELECT user_id FROM geofences WHERE id = ?1",
                params![id],
                |r| r.get(0),
            )
            .optional()?;
        Ok(owner.map(|o| is_admin || o == Some(requesting_user_id)))
    }

    /// Delete a geofence, enforcing ownership (admins: any row, others: own
    /// rows only). Returns false when the row does not exist or is not
    /// editable by the requester.
    pub fn delete_geofence(
        &self,
        id: i64,
        requesting_user_id: i64,
        is_admin: bool,
    ) -> rusqlite::Result<bool> {
        let changes = if is_admin {
            self.conn
                .execute("DELETE FROM geofences WHERE id = ?1", params![id])?
        } else {
            self.conn.execute(
                "DELETE FROM geofences WHERE id = ?1 AND user_id = ?2",
                params![id, requesting_user_id],
            )?
        };
        Ok(changes > 0)
    }

    /// Rename / reshape a geofence, enforcing ownership like
    /// [`Self::delete_geofence`]. Ownership never changes.
    pub fn update_geofence(
        &self,
        id: i64,
        name: &str,
        geojson: &serde_json::Value,
        requesting_user_id: i64,
        is_admin: bool,
    ) -> rusqlite::Result<bool> {
        let changes = if is_admin {
            self.conn.execute(
                "UPDATE geofences SET name = ?1, geojson = ?2 WHERE id = ?3",
                params![name, geojson.to_string(), id],
            )?
        } else {
            self.conn.execute(
                "UPDATE geofences SET name = ?1, geojson = ?2 WHERE id = ?3 AND user_id = ?4",
                params![name, geojson.to_string(), id, requesting_user_id],
            )?
        };
        Ok(changes > 0)
    }

    // ------------------------------------------------------------------
    // Events
    // ------------------------------------------------------------------

    pub fn create_event(
        &self,
        imei: &str,
        etype: &str,
        message: &str,
        timestamp_ms: u64,
    ) -> rusqlite::Result<i64> {
        self.conn.execute(
            "INSERT INTO events (imei, type, message, timestamp_ms) VALUES (?1, ?2, ?3, ?4)",
            params![imei, etype, message, timestamp_ms as i64],
        )?;
        let id = self.conn.last_insert_rowid();
        Ok(id)
    }

    pub fn get_events(
        &self,
        imei: Option<&str>,
        limit: usize,
    ) -> rusqlite::Result<Vec<Event>> {
        let (query, params_vec): (String, Vec<Box<dyn rusqlite::ToSql>>) =
            if let Some(imei) = imei {
                (
                    "SELECT id, imei, type, message, timestamp_ms, created_at FROM events WHERE imei = ?1 ORDER BY timestamp_ms DESC LIMIT ?2".to_string(),
                    vec![Box::new(imei.to_string()), Box::new(limit as i64)],
                )
            } else {
                (
                    "SELECT id, imei, type, message, timestamp_ms, created_at FROM events ORDER BY timestamp_ms DESC LIMIT ?1".to_string(),
                    vec![Box::new(limit as i64)],
                )
            };

        let mut stmt = self.conn.prepare(&query)?;
        let param_refs: Vec<&dyn rusqlite::ToSql> = params_vec.iter().map(|p| p.as_ref()).collect();

        let rows = stmt.query_map(&param_refs[..], |row| {
            Ok(Event {
                id: row.get(0)?,
                imei: row.get(1)?,
                r#type: row.get(2)?,
                message: row.get(3)?,
                timestamp_ms: row.get::<_, i64>(4)? as u64,
                created_at: row.get(5)?,
            })
        })?;

        let mut out = Vec::new();
        for row in rows {
            out.push(row?);
        }
        Ok(out)
    }

    /// Events for an explicit IMEI set (viewer-scoped queries).
    /// An empty set returns no events.
    pub fn get_events_for_imeis(
        &self,
        imeis: &[String],
        limit: usize,
    ) -> rusqlite::Result<Vec<Event>> {
        if imeis.is_empty() {
            return Ok(Vec::new());
        }
        let placeholders = imeis.iter().map(|_| "?").collect::<Vec<_>>().join(",");
        let query = format!(
            "SELECT id, imei, type, message, timestamp_ms, created_at FROM events WHERE imei IN ({}) ORDER BY timestamp_ms DESC LIMIT ?",
            placeholders
        );
        let mut params_vec: Vec<Box<dyn rusqlite::ToSql>> =
            imeis.iter().map(|i| Box::new(i.clone()) as Box<dyn rusqlite::ToSql>).collect();
        params_vec.push(Box::new(limit as i64));
        let mut stmt = self.conn.prepare(&query)?;
        let param_refs: Vec<&dyn rusqlite::ToSql> = params_vec.iter().map(|p| p.as_ref()).collect();
        let rows = stmt.query_map(&param_refs[..], |row| {
            Ok(Event {
                id: row.get(0)?,
                imei: row.get(1)?,
                r#type: row.get(2)?,
                message: row.get(3)?,
                timestamp_ms: row.get::<_, i64>(4)? as u64,
                created_at: row.get(5)?,
            })
        })?;
        let mut out = Vec::new();
        for row in rows {
            out.push(row?);
        }
        Ok(out)
    }

    fn row_to_expense(row: &rusqlite::Row) -> rusqlite::Result<Expense> {
        Ok(Expense {
            id: row.get(0)?,
            imei: row.get(1)?,
            category_group: row.get(2)?,
            category: row.get(3)?,
            amount: row.get(4)?,
            currency: row.get(5)?,
            note: row.get(6)?,
            timestamp_ms: row.get::<_, i64>(7)? as u64,
            created_at: row.get(8)?,
        })
    }

    /// Insert an expense row. Caller must have validated device visibility.
    pub fn create_expense(
        &self,
        imei: &str,
        category_group: &str,
        category: &str,
        amount: f64,
        currency: &str,
        note: Option<&str>,
        timestamp_ms: u64,
    ) -> rusqlite::Result<i64> {
        let group = normalize_expense_group(category_group);
        let cat = normalize_expense_category(category);
        let cur = currency.trim();
        let cur = if cur.is_empty() { "MAD" } else { cur };
        self.conn.execute(
            "INSERT INTO expenses (imei, category_group, category, amount, currency, note, timestamp_ms)
             VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7)",
            params![imei, group, cat, amount, cur, note, timestamp_ms as i64],
        )?;
        Ok(self.conn.last_insert_rowid())
    }

    pub fn list_expenses(
        &self,
        imei: &str,
        limit: usize,
    ) -> rusqlite::Result<Vec<Expense>> {
        let mut stmt = self.conn.prepare(
            "SELECT id, imei, category_group, category, amount, currency, note, timestamp_ms, created_at
             FROM expenses WHERE imei = ?1 ORDER BY timestamp_ms DESC LIMIT ?2",
        )?;
        let rows = stmt.query_map(params![imei, limit as i64], Self::row_to_expense)?;
        let mut out = Vec::new();
        for row in rows {
            out.push(row?);
        }
        Ok(out)
    }

    pub fn get_expense(&self, id: i64) -> rusqlite::Result<Option<Expense>> {
        let mut stmt = self.conn.prepare(
            "SELECT id, imei, category_group, category, amount, currency, note, timestamp_ms, created_at
             FROM expenses WHERE id = ?1",
        )?;
        stmt.query_row(params![id], Self::row_to_expense).optional()
    }

    pub fn delete_expense(&self, id: i64) -> rusqlite::Result<bool> {
        let n = self.conn.execute("DELETE FROM expenses WHERE id = ?1", params![id])?;
        Ok(n > 0)
    }

    /// Platform statistics scoped to an IMEI set (viewer dashboards).
    /// An empty set yields a zeroed Stats.
    pub fn get_stats_for_imeis(&self, imeis: &[String]) -> rusqlite::Result<Stats> {
        if imeis.is_empty() {
            return Ok(Stats::default());
        }
        let online_window = self.get_settings()?.online_timeout_seconds;
        let placeholders = imeis.iter().map(|_| "?").collect::<Vec<_>>().join(",");
        let mut count_params: Vec<Box<dyn rusqlite::ToSql>> =
            imeis.iter().map(|i| Box::new(i.clone()) as Box<dyn rusqlite::ToSql>).collect();
        count_params.push(Box::new(online_window));
        let count_refs: Vec<&dyn rusqlite::ToSql> = count_params.iter().map(|p| p.as_ref()).collect();
        let devices_total = imeis.len() as i64;
        let mut stmt = self.conn.prepare(&format!(
            "SELECT COUNT(*) FROM devices WHERE imei IN ({}) AND (strftime('%s','now') - strftime('%s', last_seen)) <= ?",
            placeholders
        ))?;
        let devices_online: i64 = stmt.query_row(&count_refs[..], |r| r.get(0))?;

        let num_params: Vec<Box<dyn rusqlite::ToSql>> =
            imeis.iter().map(|i| Box::new(i.clone()) as Box<dyn rusqlite::ToSql>).collect();
        let num_refs: Vec<&dyn rusqlite::ToSql> = num_params.iter().map(|p| p.as_ref()).collect();
        let num_params2: Vec<Box<dyn rusqlite::ToSql>> =
            imeis.iter().map(|i| Box::new(i.clone()) as Box<dyn rusqlite::ToSql>).collect();
        let num_refs2: Vec<&dyn rusqlite::ToSql> = num_params2.iter().map(|p| p.as_ref()).collect();
        let today_params: Vec<Box<dyn rusqlite::ToSql>> =
            imeis.iter().map(|i| Box::new(i.clone()) as Box<dyn rusqlite::ToSql>).collect();
        let today_refs: Vec<&dyn rusqlite::ToSql> = today_params.iter().map(|p| p.as_ref()).collect();
        let today_params2: Vec<Box<dyn rusqlite::ToSql>> =
            imeis.iter().map(|i| Box::new(i.clone()) as Box<dyn rusqlite::ToSql>).collect();
        let today_refs2: Vec<&dyn rusqlite::ToSql> = today_params2.iter().map(|p| p.as_ref()).collect();
        let positions_total: i64 = self.conn.query_row(
            &format!("SELECT COUNT(*) FROM positions WHERE imei IN ({})", placeholders),
            &num_refs[..],
            |r| r.get(0),
        )?;
        let events_total: i64 = self.conn.query_row(
            &format!("SELECT COUNT(*) FROM events WHERE imei IN ({})", placeholders),
            &num_refs2[..],
            |r| r.get(0),
        )?;
        let positions_today: i64 = self.conn.query_row(
            &format!(
                "SELECT COUNT(*) FROM positions WHERE imei IN ({}) AND date(received_at) = date('now')",
                placeholders
            ),
            &today_refs[..],
            |r| r.get(0),
        )?;
        let events_today: i64 = self.conn.query_row(
            &format!(
                "SELECT COUNT(*) FROM events WHERE imei IN ({}) AND date(created_at) = date('now')",
                placeholders
            ),
            &today_refs2[..],
            |r| r.get(0),
        )?;

        Ok(Stats {
            devices_total,
            devices_online,
            positions_total,
            events_total,
            positions_today,
            events_today,
        })
    }
}

impl Drop for SqliteStorage {
    fn drop(&mut self) {
        let _ = self.conn.execute_batch("PRAGMA wal_checkpoint(TRUNCATE);");
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn sample_position() -> Position {
        Position {
            imei: "356913032041875".to_string(),
            timestamp_ms: 1_700_000_000_000,
            latitude: 52.5200,
            longitude: 13.4050,
            altitude: 45,
            speed: 60,
            angle: 90,
            satellites: 8,
            odometer_m: None,
            fuel_level: None,
            device_battery_mv: None,
            vehicle_battery_mv: None,
            gsm_signal: None,
            ignition: None,
            rpm: None,
            coolant_c: None,
            tps_pct: None,
            spd_can: None,
            odo_can_km: None,
            handbrake: None,
            footbrake: None,
            can_age_ms: None,
            can_stale: None,
            can: None,
        }
    }

    #[test]
    fn can_snapshots_store_without_gps_and_prune() {
        let storage = SqliteStorage::open(":memory:").unwrap();
        let mk = |arrival: u64| {
            crate::can_mqtt::decode_binary(&crate::can_mqtt::build_test_frame(), arrival)
                .unwrap()
        };
        // Two snapshots 10 minutes apart, no GPS rows at all.
        storage
            .insert_can_snapshot("356913032041875", &mk(1_700_000_000_000))
            .unwrap();
        storage
            .insert_can_snapshot("356913032041875", &mk(1_700_000_600_000))
            .unwrap();
        let hist = storage
            .get_can_history("356913032041875", None, None, 10)
            .unwrap();
        assert_eq!(hist.len(), 2);
        assert_eq!(hist[0].arrival_ms, 1_700_000_600_000); // newest first
        assert_eq!(hist[0].rpm, Some(1980));
        // Range filter keeps only the older one.
        let hist = storage
            .get_can_history(
                "356913032041875",
                Some(1_700_000_000_000),
                Some(1_700_000_000_000),
                10,
            )
            .unwrap();
        assert_eq!(hist.len(), 1);
        // A much newer snapshot prunes everything older than 7 days.
        storage
            .insert_can_snapshot(
                "356913032041875",
                &mk(1_700_000_000_000 + 8 * 86_400_000),
            )
            .unwrap();
        let hist = storage
            .get_can_history("356913032041875", None, None, 10)
            .unwrap();
        assert_eq!(hist.len(), 1);
        assert_eq!(hist[0].arrival_ms, 1_700_000_000_000 + 8 * 86_400_000);
    }

    #[test]
    fn insert_and_retrieve() {
        let storage = SqliteStorage::open(":memory:").unwrap();
        let mut pos = sample_position();
        pos.odometer_m = Some(115_488_039);
        pos.fuel_level = Some(30.0);
        pos.device_battery_mv = Some(4_000);
        pos.vehicle_battery_mv = Some(14_250);
        pos.gsm_signal = Some(4);
        pos.ignition = Some(1);
        pos.rpm = Some(1980);
        pos.coolant_c = Some(94);
        pos.tps_pct = Some(32.0);
        pos.spd_can = Some(74.0);
        pos.odo_can_km = Some(141920.0);
        pos.handbrake = Some(0);
        pos.footbrake = Some(1);
        pos.can_age_ms = Some(250);
        pos.can_stale = Some(true);
        pos.can = Some(serde_json::json!({"rpm":1980,"seq":1234}));
        storage.insert_position(&pos).unwrap();

        let positions = storage.get_positions("356913032041875", 10).unwrap();
        assert_eq!(positions.len(), 1);
        assert_eq!(positions[0].latitude, 52.5200);
        assert_eq!(positions[0].longitude, 13.4050);
        assert_eq!(positions[0].odometer_m, Some(115_488_039));
        assert_eq!(positions[0].fuel_level, Some(30.0));
        assert_eq!(positions[0].device_battery_mv, Some(4_000));
        assert_eq!(positions[0].vehicle_battery_mv, Some(14_250));
        assert_eq!(positions[0].gsm_signal, Some(4));
        assert_eq!(positions[0].ignition, Some(1));
        assert_eq!(positions[0].rpm, Some(1980));
        assert_eq!(positions[0].coolant_c, Some(94));
        assert_eq!(positions[0].tps_pct, Some(32.0));
        assert_eq!(positions[0].spd_can, Some(74.0));
        assert_eq!(positions[0].odo_can_km, Some(141920.0));
        assert_eq!(positions[0].handbrake, Some(0));
        assert_eq!(positions[0].footbrake, Some(1));
        assert_eq!(positions[0].can_age_ms, Some(250));
        assert_eq!(positions[0].can_stale, Some(true));
        assert_eq!(positions[0].can.as_ref().unwrap()["seq"], serde_json::json!(1234));

        // Tracks + latest carry CAN too.
        let tracks = storage.get_tracks("356913032041875", None, None, 10).unwrap();
        assert_eq!(tracks.len(), 1);
        assert_eq!(tracks[0].rpm, Some(1980));
        assert_eq!(tracks[0].can_stale, Some(true));
        let latest = storage.latest_position("356913032041875").unwrap().unwrap();
        assert_eq!(latest.rpm, Some(1980));
        assert_eq!(latest.can_age_ms, Some(250));
        assert_eq!(latest.can_stale, Some(true));

        let devices = storage.get_devices().unwrap();
        assert_eq!(devices.len(), 1);
        assert_eq!(devices[0].imei, "356913032041875");
        assert_eq!(devices[0].latest.as_ref().unwrap().rpm, Some(1980));
    }

    #[test]
    fn jittered_retransmit_collapses() {
        // Same fix re-sent ~10 ms later with identical coords (lost ACK /
        // double record) must not create a second row.
        let storage = SqliteStorage::open(":memory:").unwrap();
        let mut pos = sample_position();
        assert!(storage.insert_position(&pos).unwrap());
        pos.timestamp_ms += 10;
        assert!(!storage.insert_position(&pos).unwrap());
        assert_eq!(storage.get_positions("356913032041875", 10).unwrap().len(), 1);
        // ...but distinct fixes one second apart are kept, even parked.
        pos.timestamp_ms += 1000;
        assert!(storage.insert_position(&pos).unwrap());
        // ...and a moved fix in the same second is kept too.
        pos.timestamp_ms += 10;
        pos.latitude += 0.001;
        assert!(storage.insert_position(&pos).unwrap());
        assert_eq!(storage.get_positions("356913032041875", 10).unwrap().len(), 3);
    }

    #[test]
    fn legacy_rows_without_can_read_as_none() {
        // Rows written before the CAN migration (NULL can_*) must read back
        // as None and serialize without `can` keys (existing API unchanged).
        let storage = SqliteStorage::open(":memory:").unwrap();
        let mut pos = sample_position();
        storage.insert_position(&pos).unwrap();
        // Simulate a legacy row: clear CAN columns directly.
        storage
            .conn
            .execute(
                "UPDATE positions SET rpm=NULL, coolant_c=NULL, tps_pct=NULL, spd_can=NULL, odo_can_km=NULL, handbrake=NULL, footbrake=NULL, can_age_ms=NULL, can_json=NULL WHERE imei=?1",
                params![pos.imei],
            )
            .unwrap();
        let got = storage.get_positions(&pos.imei, 10).unwrap();
        assert_eq!(got.len(), 1);
        assert_eq!(got[0].rpm, None);
        assert_eq!(got[0].can, None);
        assert_eq!(got[0].can_age_ms, None);
        let json = serde_json::to_value(&got[0]).unwrap();
        assert!(json.get("rpm").is_none());
        assert!(json.get("can").is_none());
        assert!(json.get("latitude").is_some());
        // Enriched insert after migration still works on the same DB.
        pos.rpm = Some(1500);
        pos.timestamp_ms += 1000;
        storage.insert_position(&pos).unwrap();
        assert_eq!(storage.get_positions(&pos.imei, 10).unwrap().len(), 2);
    }

    #[test]
    fn geofence_crud() {
        let storage = SqliteStorage::open(":memory:").unwrap();
        let owner = storage.create_user("owner", "h", "viewer").unwrap();
        let geojson = serde_json::json!({
            "type": "Feature",
            "geometry": {
                "type": "Polygon",
                "coordinates": [[[13.4, 52.5], [13.41, 52.5], [13.41, 52.51], [13.4, 52.51], [13.4, 52.5]]]
            }
        });
        let id = storage.create_geofence("Zone A", &geojson, owner).unwrap();
        let geofences = storage.get_geofences().unwrap();
        assert_eq!(geofences.len(), 1);
        assert_eq!(geofences[0].id, Some(id));
        assert_eq!(geofences[0].name, "Zone A");
        assert_eq!(geofences[0].user_id, Some(owner));

        let geojson2 = serde_json::json!({
            "type": "Feature",
            "geometry": {
                "type": "Polygon",
                "coordinates": [[[13.5, 52.5], [13.51, 52.5], [13.51, 52.51], [13.5, 52.51], [13.5, 52.5]]]
            }
        });
        assert!(storage.update_geofence(id, "Zone B", &geojson2, owner, false).unwrap());
        let updated = storage.get_geofences().unwrap();
        assert_eq!(updated[0].name, "Zone B");

        assert!(storage.delete_geofence(id, owner, false).unwrap());
        assert_eq!(storage.get_geofences().unwrap().len(), 0);
    }

    #[test]
    fn geofences_are_per_user() {
        let storage = SqliteStorage::open(":memory:").unwrap();
        let alice = storage.create_user("alice", "h", "viewer").unwrap();
        let bob = storage.create_user("bob", "h", "viewer").unwrap();
        let admin = storage.create_user("root", "h", "admin").unwrap();
        let geojson = serde_json::json!({
            "type": "Feature",
            "geometry": {
                "type": "Polygon",
                "coordinates": [[[13.4, 52.5], [13.41, 52.5], [13.41, 52.51], [13.4, 52.51], [13.4, 52.5]]]
            }
        });
        let id_a = storage.create_geofence("Alice zone", &geojson, alice).unwrap();
        let id_b = storage.create_geofence("Bob zone", &geojson, bob).unwrap();

        // Visibility: each viewer sees only their own, admins see everything.
        assert_eq!(storage.get_geofences_for_user(alice, false).unwrap().len(), 1);
        assert_eq!(storage.get_geofences_for_user(alice, false).unwrap()[0].id, Some(id_a));
        assert_eq!(storage.get_geofences_for_user(bob, false).unwrap().len(), 1);
        assert_eq!(storage.get_geofences_for_user(bob, false).unwrap()[0].id, Some(id_b));
        assert_eq!(storage.get_geofences_for_user(admin, true).unwrap().len(), 2);
        // Detector still sees all zones regardless of owner.
        assert_eq!(storage.get_geofences().unwrap().len(), 2);

        // Ownership enforcement: Bob cannot touch Alice's zone.
        assert_eq!(storage.geofence_editable(id_a, bob, false).unwrap(), Some(false));
        assert_eq!(storage.geofence_editable(id_a, alice, false).unwrap(), Some(true));
        assert_eq!(storage.geofence_editable(id_a, admin, true).unwrap(), Some(true));
        assert_eq!(storage.geofence_editable(99999, alice, false).unwrap(), None);
        assert!(!storage.update_geofence(id_a, "Hijacked", &geojson, bob, false).unwrap());
        assert!(!storage.delete_geofence(id_a, bob, false).unwrap());
        // Owner and admins can.
        assert!(storage.update_geofence(id_a, "Alice v2", &geojson, alice, false).unwrap());
        assert!(storage.delete_geofence(id_b, admin, true).unwrap());
        assert_eq!(storage.get_geofences_for_user(bob, false).unwrap().len(), 0);

        // Deleting a user removes their zones.
        storage.delete_user(alice).unwrap();
        assert!(storage.get_geofences().unwrap().is_empty());
    }

    #[test]
    fn legacy_geofence_table_migrates() {
        // Simulate a pre-0.9.0 database: geofences without user_id.
        let dir = std::env::temp_dir();
        let path = dir.join(format!("tp-legacy-geofence-{}.db", std::process::id()));
        let _ = std::fs::remove_file(&path);
        {
            let conn = rusqlite::Connection::open(&path).unwrap();
            conn.execute_batch(
                "CREATE TABLE devices (imei TEXT PRIMARY KEY,
                    first_seen TEXT NOT NULL DEFAULT (datetime('now')),
                    last_seen TEXT NOT NULL DEFAULT (datetime('now')));
                 CREATE TABLE positions (id INTEGER PRIMARY KEY AUTOINCREMENT,
                    imei TEXT NOT NULL, timestamp_ms INTEGER NOT NULL,
                    latitude REAL NOT NULL, longitude REAL NOT NULL,
                    altitude INTEGER NOT NULL, speed INTEGER NOT NULL,
                    angle INTEGER NOT NULL, satellites INTEGER NOT NULL,
                    received_at TEXT NOT NULL DEFAULT (datetime('now')));
                 CREATE TABLE geofences (id INTEGER PRIMARY KEY AUTOINCREMENT,
                    name TEXT NOT NULL, geojson TEXT NOT NULL,
                    created_at TEXT NOT NULL DEFAULT (datetime('now')));
                 INSERT INTO geofences (name, geojson) VALUES ('Legacy zone', '{}');",
            )
            .unwrap();
        }
        // Opening with the new code must migrate (not fail on the index).
        let storage = SqliteStorage::open(&path).unwrap();
        let all = storage.get_geofences().unwrap();
        assert_eq!(all.len(), 1);
        assert_eq!(all[0].name, "Legacy zone");
        assert_eq!(all[0].user_id, None); // stays admin-visible
        let admin = storage.create_user("root", "h", "admin").unwrap();
        let viewer = storage.create_user("v", "h", "viewer").unwrap();
        assert_eq!(storage.get_geofences_for_user(admin, true).unwrap().len(), 1);
        assert!(storage.get_geofences_for_user(viewer, false).unwrap().is_empty());
        let _ = std::fs::remove_file(&path);
    }

    #[test]
    fn events_crud() {
        let storage = SqliteStorage::open(":memory:").unwrap();
        storage
            .create_event("356913032041875", "overspeed", "Speed 95 km/h exceeds limit 80", 1_700_000_000_000)
            .unwrap();
        storage
            .create_event("356913032041875", "online", "Device came online", 1_700_000_001_000)
            .unwrap();

        let events = storage.get_events(Some("356913032041875"), 10).unwrap();
        assert_eq!(events.len(), 2);
        assert_eq!(events[0].r#type, "online");
        assert_eq!(events[1].r#type, "overspeed");
    }

    #[test]
    fn users_sessions_and_settings() {
        let storage = SqliteStorage::open(":memory:").unwrap();
        assert_eq!(storage.user_count().unwrap(), 0);

        let admin_id = storage
            .create_user("admin", "hash-one", "admin")
            .unwrap();
        let viewer_id = storage
            .create_user("viewer", "hash-two", "viewer")
            .unwrap();
        assert_eq!(storage.user_count().unwrap(), 2);

        let found = storage.find_user_by_username("admin").unwrap().unwrap();
        assert_eq!(found.user.id, admin_id);
        assert_eq!(found.user.role, "admin");
        assert_eq!(found.password_hash, "hash-one");
        assert!(found.user.active);
        assert_eq!(storage.count_active_admins().unwrap(), 1);

        // Usernames are case-insensitive.
        let found = storage.find_user_by_username("ADMIN").unwrap().unwrap();
        assert_eq!(found.user.id, admin_id);

        let users = storage.list_users().unwrap();
        assert_eq!(users.len(), 2);
        assert_eq!(users[0].username, "admin");
        assert_eq!(users[1].username, "viewer");

        // Role and active flags can be updated independently.
        storage.update_user(viewer_id, Some("admin"), None).unwrap();
        assert_eq!(storage.count_active_admins().unwrap(), 2);
        storage.update_user(viewer_id, Some("viewer"), Some(false)).unwrap();
        assert_eq!(storage.count_active_admins().unwrap(), 1);
        let viewer = storage.get_user(viewer_id).unwrap().unwrap();
        assert_eq!(viewer.role, "viewer");
        assert!(!viewer.active);

        // Sessions are valid until they expire.
        let now = 1_700_000_000;
        storage.create_session("token-a", admin_id, now + 60).unwrap();
        let session_user = storage.get_session_user("token-a", now).unwrap().unwrap();
        assert_eq!(session_user.id, admin_id);
        assert!(storage.get_session_user("token-a", now + 61).unwrap().is_none());
        assert!(storage.get_session_user("missing", now).unwrap().is_none());

        // Disabled users cannot use an existing session.
        storage.create_session("token-b", viewer_id, now + 60).unwrap();
        assert!(storage.get_session_user("token-b", now).unwrap().is_none());

        storage.delete_session("token-a").unwrap();
        assert!(storage.get_session_user("token-a", now).unwrap().is_none());

        storage.create_session("token-c", admin_id, now - 1).unwrap();
        storage.cleanup_expired_sessions(now).unwrap();
        assert!(storage.get_session_user("token-c", now).unwrap().is_none());

        // Deleting a user removes their sessions.
        storage.create_session("token-d", viewer_id, now + 60).unwrap();
        storage.delete_user_sessions(viewer_id).unwrap();
        assert!(storage.get_session_user("token-d", now).unwrap().is_none());
        storage.update_user_password(admin_id, "hash-three").unwrap();
        assert_eq!(
            storage.find_user_by_username("admin").unwrap().unwrap().password_hash,
            "hash-three"
        );
        storage.delete_user(viewer_id).unwrap();
        assert_eq!(storage.user_count().unwrap(), 1);
        assert!(storage.get_user(viewer_id).unwrap().is_none());

        // Settings default values and round-trip.
        let settings = storage.get_settings().unwrap();
        assert_eq!(settings.platform_name, "TrackPulse");
        assert_eq!(settings.overspeed_kmh, 80);
        assert_eq!(settings.online_timeout_seconds, 300);
        assert_eq!(settings.idle_threshold_minutes, 15);
        assert_eq!(settings.google_maps_api_key, "");
        assert_eq!(settings.theme, "auto");
        assert_eq!(settings.map_provider, "osm");
        assert_eq!(settings.language, "en");

        let custom = AppSettings {
            platform_name: "Acme Fleet".to_string(),
            overspeed_kmh: 110,
            online_timeout_seconds: 900,
            idle_threshold_minutes: 20,
            google_maps_api_key: "AIza-test-key".to_string(),
            theme: "ocean".to_string(),
            map_provider: "google".to_string(),
            language: "fr".to_string(),
        };
        storage.update_settings(&custom).unwrap();
        let loaded = storage.get_settings().unwrap();
        assert_eq!(loaded.platform_name, "Acme Fleet");
        assert_eq!(loaded.overspeed_kmh, 110);
        assert_eq!(loaded.online_timeout_seconds, 900);
        assert_eq!(loaded.idle_threshold_minutes, 20);
        assert_eq!(loaded.google_maps_api_key, "AIza-test-key");
        assert_eq!(loaded.theme, "ocean");
        assert_eq!(loaded.map_provider, "google");
        assert_eq!(loaded.language, "fr");

        // Unknown theme/provider/language names fall back to auto/osm/en.
        let mut weird = custom.clone();
        weird.theme = "neon".to_string();
        weird.map_provider = "yandex".to_string();
        weird.language = "DEUTSCH".to_string();
        storage.update_settings(&weird).unwrap();
        assert_eq!(storage.get_settings().unwrap().theme, "auto");
        assert_eq!(storage.get_settings().unwrap().map_provider, "osm");
        assert_eq!(storage.get_settings().unwrap().language, "en");
    }

    #[test]
    fn device_registry_crud() {
        let storage = SqliteStorage::open(":memory:").unwrap();
        let imei = "356913032041875";

        // Pre-register a device before it ever connects: it is offline, has no
        // latest position, and keeps the sentinel last_seen value.
        storage.create_device(imei, "Delivery van 01").unwrap();
        let device = storage.get_device(imei).unwrap().unwrap();
        assert_eq!(device.name.as_deref(), Some("Delivery van 01"));
        assert!(!device.online);
        assert!(device.latest.is_none());
        assert_eq!(device.last_seen, "1970-01-01 00:00:00");

        // IMEIs are unique.
        assert!(storage.create_device(imei, "Duplicate").is_err());

        // Renaming works, and unknown IMEIs are reported.
        assert!(storage.update_device_name(imei, "Van One").unwrap());
        assert_eq!(
            storage.get_device(imei).unwrap().unwrap().name.as_deref(),
            Some("Van One")
        );
        assert!(!storage.update_device_name("999999999999999", "Ghost").unwrap());

        // The first packet keeps the pre-registered name.
        let mut pos = sample_position();
        pos.imei = imei.to_string();
        storage.insert_position(&pos).unwrap();
        let device = storage.get_device(imei).unwrap().unwrap();
        assert_eq!(device.name.as_deref(), Some("Van One"));
        assert_eq!(device.latest.as_ref().unwrap().latitude, pos.latitude);

        // Devices registered automatically by a packet have no name until set.
        storage.insert_position(&Position {
            imei: "111111111111111".to_string(),
            ..sample_position()
        }).unwrap();
        assert_eq!(
            storage.get_device("111111111111111").unwrap().unwrap().name,
            None
        );

        // Deleting a device also removes its positions and events.
        storage
            .create_event(imei, "online", "Device came online", pos.timestamp_ms)
            .unwrap();
        assert!(storage.delete_device(imei).unwrap());
        assert!(storage.get_device(imei).unwrap().is_none());
        assert!(storage.get_positions(imei, 10).unwrap().is_empty());
        assert!(storage.get_events(Some(imei), 10).unwrap().is_empty());
        assert!(!storage.delete_device(imei).unwrap());

        // Other devices and their history are untouched.
        assert!(storage.get_device("111111111111111").unwrap().is_some());
    }

    #[test]
    fn settings_apply_to_online_stats() {
        let storage = SqliteStorage::open(":memory:").unwrap();
        storage.insert_position(&sample_position()).unwrap();

        let stats = storage.get_stats().unwrap();
        assert_eq!(stats.devices_total, 1);
        assert_eq!(stats.devices_online, 1);

        let devices = storage.get_devices().unwrap();
        assert_eq!(devices.len(), 1);
        assert!(devices[0].online);
    }

    #[test]
    fn user_device_assignments() {
        let storage = SqliteStorage::open(":memory:").unwrap();
        let admin_id = storage.create_user("admin", "h", "admin").unwrap();
        let viewer_id = storage.create_user("viewer", "h", "viewer").unwrap();
        let imei_a = "111111111111111";
        let imei_b = "222222222222222";
        storage.create_device(imei_a, "Van A").unwrap();
        storage.create_device(imei_b, "Van B").unwrap();

        // Unknown user/device are rejected.
        assert!(storage.assign_device(9999, imei_a).is_err());
        assert!(storage.assign_device(viewer_id, "000000000000000").is_err());

        // Assign is idempotent.
        storage.assign_device(viewer_id, imei_a).unwrap();
        storage.assign_device(viewer_id, imei_a).unwrap();
        assert_eq!(storage.get_user_device_imeis(viewer_id).unwrap(), vec![imei_a.to_string()]);
        assert_eq!(storage.get_device_user_ids(imei_a).unwrap(), vec![viewer_id]);

        // Access rules: admins bypass, viewers need an assignment.
        assert!(storage.user_can_access(admin_id, true, imei_b).unwrap());
        assert!(storage.user_can_access(viewer_id, false, imei_a).unwrap());
        assert!(!storage.user_can_access(viewer_id, false, imei_b).unwrap());

        // Visible-device filtering.
        assert_eq!(storage.get_visible_devices(admin_id, true).unwrap().len(), 2);
        let visible = storage.get_visible_devices(viewer_id, false).unwrap();
        assert_eq!(visible.len(), 1);
        assert_eq!(visible[0].imei, imei_a);

        // Unassign removes access; unknown pairs report false.
        assert!(storage.unassign_device(viewer_id, imei_a).unwrap());
        assert!(!storage.unassign_device(viewer_id, imei_a).unwrap());
        assert!(storage.get_visible_devices(viewer_id, false).unwrap().is_empty());

        // Scoped events/stats follow assignments.
        storage.assign_device(viewer_id, imei_a).unwrap();
        storage.create_event(imei_a, "overspeed", "fast", 1_700_000_000_000).unwrap();
        storage.create_event(imei_b, "overspeed", "fast", 1_700_000_000_001).unwrap();
        let evts = storage.get_events_for_imeis(&[imei_a.to_string()], 10).unwrap();
        assert_eq!(evts.len(), 1);
        assert_eq!(evts[0].imei, imei_a);
        assert!(storage.get_events_for_imeis(&[], 10).unwrap().is_empty());
        let stats = storage.get_stats_for_imeis(&[imei_a.to_string()]).unwrap();
        assert_eq!(stats.devices_total, 1);
        assert_eq!(stats.events_total, 1);
        assert_eq!(storage.get_stats_for_imeis(&[]).unwrap().devices_total, 0);

        // Deleting a device or user cleans up its assignments.
        assert!(storage.delete_device(imei_a).unwrap());
        assert!(storage.get_user_device_imeis(viewer_id).unwrap().is_empty());
        storage.assign_device(viewer_id, imei_b).unwrap();
        storage.delete_user(viewer_id).unwrap();
        assert!(storage.get_device_user_ids(imei_b).unwrap().is_empty());
    }
}
