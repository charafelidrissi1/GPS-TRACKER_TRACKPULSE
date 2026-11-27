//! Fleet report API: summary, trips, stops, daily and fleet rollups + CSV export.

use axum::{
    extract::{Query, State},
    response::{IntoResponse, Response},
};
use serde::Deserialize;

use crate::reports;
use crate::ws::AppState;

#[derive(Deserialize)]
pub struct ReportQuery {
    pub imei: Option<String>,
    #[serde(default)]
    pub from: Option<u64>,
    #[serde(default)]
    pub to: Option<u64>,
    #[serde(default = "default_limit")]
    pub limit: usize,
    #[serde(default)]
    pub format: Option<String>,
}

fn default_limit() -> usize {
    5000
}

fn clamp_limit(n: usize) -> usize {
    n.clamp(1, 50_000)
}

fn is_csv(q: &ReportQuery) -> bool {
    matches!(q.format.as_deref(), Some("csv") | Some("CSV"))
}

fn csv_response(filename: &str, body: String) -> Response {
    (
        [
            ("content-type", "text/csv; charset=utf-8"),
            (
                "content-disposition",
                &format!("attachment; filename=\"{}\"", filename)[..],
            ),
        ],
        body,
    )
        .into_response()
}

fn fmt_secs(s: i64) -> String {
    let h = s / 3600;
    let m = (s % 3600) / 60;
    format!("{}h {:02}m", h, m)
}

fn load_positions(
    state: &AppState,
    imei: &str,
    from: Option<u64>,
    to: Option<u64>,
    limit: usize,
) -> Vec<crate::storage::Position> {
    let storage = state.storage.lock().unwrap();
    storage
        .get_tracks(imei, from, to, limit)
        .unwrap_or_default()
}

fn threshold(state: &AppState) -> u16 {
    let storage = state.storage.lock().unwrap();
    storage
        .get_settings()
        .map(|s| s.overspeed_kmh)
        .unwrap_or(80)
}

// ---------------------------------------------------------------------------
// Summary
// ---------------------------------------------------------------------------

pub async fn summary(
    Query(q): Query<ReportQuery>,
    State(state): State<AppState>,
) -> Response {
    let Some(imei) = q.imei.clone() else {
        return axum::Json(serde_json::json!({"error": "imei is required"})).into_response();
    };
    let limit = clamp_limit(q.limit);
    let pts = load_positions(&state, &imei, q.from, q.to, limit);
    let s = reports::summarize(&imei, &pts, q.from, q.to, threshold(&state));
    if is_csv(&q) {
        let mut out = String::from("imei,points,distance_km,odometer_km,driving_time,stopped_time,trips,stops,max_speed_kmh,avg_moving_kmh,overspeed_count,fuel_used_l\n");
        out.push_str(&format!(
            "{},{},{:.3},{},{},{},{},{},{},{:.1},{},{}\n",
            s.imei,
            s.points,
            s.distance_km,
            s.odometer_km.map(|v| format!("{:.3}", v)).unwrap_or_default(),
            fmt_secs(s.driving_secs),
            fmt_secs(s.stopped_secs),
            s.trips_count,
            s.stops_count,
            s.max_speed_kmh,
            s.avg_moving_speed_kmh,
            s.overspeed_count,
            s.fuel_used_l.map(|v| format!("{:.2}", v)).unwrap_or_default(),
        ));
        return csv_response(&format!("summary-{}.csv", imei), out);
    }
    axum::Json(s).into_response()
}

// ---------------------------------------------------------------------------
// Trips
// ---------------------------------------------------------------------------

pub async fn trips(Query(q): Query<ReportQuery>, State(state): State<AppState>) -> Response {
    let Some(imei) = q.imei.clone() else {
        return axum::Json(serde_json::json!({"error": "imei is required"})).into_response();
    };
    let limit = clamp_limit(q.limit);
    let pts = load_positions(&state, &imei, q.from, q.to, limit);
    let list = reports::detect_trips(&pts);
    if is_csv(&q) {
        let mut out = String::from("imei,start,end,duration, distance_km,avg_kmh,max_kmh,start_lat,start_lon,end_lat,end_lon,points\n");
        for t in &list {
            out.push_str(&format!(
                "{},{},{},{},{:.3},{:.1},{},{:.6},{:.6},{:.6},{:.6},{}\n",
                t.imei,
                chrono::DateTime::from_timestamp_millis(t.start_ms as i64)
                    .map(|d| d.to_rfc3339())
                    .unwrap_or_default(),
                chrono::DateTime::from_timestamp_millis(t.end_ms as i64)
                    .map(|d| d.to_rfc3339())
                    .unwrap_or_default(),
                fmt_secs(t.duration_secs),
                t.distance_km,
                t.avg_speed_kmh,
                t.max_speed_kmh,
                t.start_lat,
                t.start_lon,
                t.end_lat,
                t.end_lon,
                t.points,
            ));
        }
        return csv_response(&format!("trips-{}.csv", imei), out);
    }
    axum::Json(serde_json::json!({ "trips": list })).into_response()
}

// ---------------------------------------------------------------------------
// Stops
// ---------------------------------------------------------------------------

pub async fn stops(Query(q): Query<ReportQuery>, State(state): State<AppState>) -> Response {
    let Some(imei) = q.imei.clone() else {
        return axum::Json(serde_json::json!({"error": "imei is required"})).into_response();
    };
    let limit = clamp_limit(q.limit);
    let pts = load_positions(&state, &imei, q.from, q.to, limit);
    let list = reports::detect_stops(&pts);
    if is_csv(&q) {
        let mut out = String::from("imei,start,end,duration,latitude,longitude,points\n");
        for s in &list {
            out.push_str(&format!(
                "{},{},{},{},{:.6},{:.6},{}\n",
                s.imei,
                chrono::DateTime::from_timestamp_millis(s.start_ms as i64)
                    .map(|d| d.to_rfc3339())
                    .unwrap_or_default(),
                chrono::DateTime::from_timestamp_millis(s.end_ms as i64)
                    .map(|d| d.to_rfc3339())
                    .unwrap_or_default(),
                fmt_secs(s.duration_secs),
                s.latitude,
                s.longitude,
                s.points,
            ));
        }
        return csv_response(&format!("stops-{}.csv", imei), out);
    }
    axum::Json(serde_json::json!({ "stops": list })).into_response()
}

// ---------------------------------------------------------------------------
// Daily
// ---------------------------------------------------------------------------

pub async fn daily(Query(q): Query<ReportQuery>, State(state): State<AppState>) -> Response {
    let Some(imei) = q.imei.clone() else {
        return axum::Json(serde_json::json!({"error": "imei is required"})).into_response();
    };
    let limit = clamp_limit(q.limit);
    let pts = load_positions(&state, &imei, q.from, q.to, limit);
    let rows = reports::daily(&pts, threshold(&state));
    if is_csv(&q) {
        let mut out = String::from("date,points,distance_km,driving_time,stopped_time,trips,stops,max_kmh,avg_moving_kmh,overspeed\n");
        for r in &rows {
            out.push_str(&format!(
                "{},{},{:.3},{},{},{},{},{},{:.1},{}\n",
                r.date,
                r.points,
                r.distance_km,
                fmt_secs(r.driving_secs),
                fmt_secs(r.stopped_secs),
                r.trips,
                r.stops,
                r.max_speed_kmh,
                r.avg_moving_speed_kmh,
                r.overspeed_count,
            ));
        }
        return csv_response(&format!("daily-{}.csv", imei), out);
    }
    axum::Json(serde_json::json!({ "daily": rows })).into_response()
}

// ---------------------------------------------------------------------------
// Fleet (all devices)
// ---------------------------------------------------------------------------

pub async fn fleet(Query(q): Query<ReportQuery>, State(state): State<AppState>) -> Response {
    let limit = clamp_limit(q.limit);
    let th = threshold(&state);
    // Snapshot device list first to avoid holding the lock while querying tracks.
    let devices: Vec<(String, Option<String>)> = {
        let storage = state.storage.lock().unwrap();
        storage
            .get_devices()
            .unwrap_or_default()
            .into_iter()
            .map(|d| (d.imei, d.name))
            .collect()
    };
    let mut rows: Vec<reports::FleetRow> = Vec::new();
    for (imei, name) in devices {
        let pts = load_positions(&state, &imei, q.from, q.to, limit);
        if pts.is_empty() {
            rows.push(reports::FleetRow {
                imei,
                name,
                points: 0,
                distance_km: 0.0,
                driving_secs: 0,
                trips: 0,
                stops: 0,
                max_speed_kmh: 0,
                overspeed_count: 0,
            });
            continue;
        }
        let s = reports::summarize(&imei, &pts, q.from, q.to, th);
        rows.push(reports::FleetRow {
            imei: s.imei,
            name,
            points: s.points,
            distance_km: s.distance_km,
            driving_secs: s.driving_secs,
            trips: s.trips_count,
            stops: s.stops_count,
            max_speed_kmh: s.max_speed_kmh,
            overspeed_count: s.overspeed_count,
        });
    }
    // Most-driven first.
    rows.sort_by(|a, b| b.distance_km.partial_cmp(&a.distance_km).unwrap_or(std::cmp::Ordering::Equal));

    if is_csv(&q) {
        let mut out = String::from("imei,name,points,distance_km,driving_time,trips,stops,max_kmh,overspeed\n");
        for r in &rows {
            out.push_str(&format!(
                "{},{},{},{:.3},{},{},{},{},{}\n",
                r.imei,
                r.name.clone().unwrap_or_default().replace(',', " "),
                r.points,
                r.distance_km,
                fmt_secs(r.driving_secs),
                r.trips,
                r.stops,
                r.max_speed_kmh,
                r.overspeed_count,
            ));
        }
        return csv_response("fleet.csv", out);
    }
    axum::Json(serde_json::json!({ "fleet": rows })).into_response()
}
