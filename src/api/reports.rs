//! Fleet report API: summary, trips, stops, daily and fleet rollups + CSV export.

use axum::{
    extract::{Query, State},
    http::StatusCode,
    response::{IntoResponse, Response},
    Extension,
};
use serde::Deserialize;

use crate::api::auth::CurrentUser;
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
    /// Override idle threshold in minutes (else Settings value).
    #[serde(default)]
    pub idle_minutes: Option<i64>,
    /// Heatmap grid in degrees (default 0.01). Only for /heatmap.
    #[serde(default)]
    pub grid: Option<f64>,
    /// Heatmap kind: `speeding` (default) or `all`.
    #[serde(default)]
    pub kind: Option<String>,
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

/// 403 unless `user` may access `imei`.
fn check_access(state: &AppState, user: &CurrentUser, imei: &str) -> Option<Response> {
    let storage = state.storage.lock().unwrap();
    if super::device_visible(&storage, user, imei) {
        None
    } else {
        Some(
            (
                StatusCode::FORBIDDEN,
                axum::Json(serde_json::json!({"error": "no access to this device"})),
            )
                .into_response(),
        )
    }
}

fn idle_secs(state: &AppState, override_min: Option<i64>) -> i64 {
    if let Some(m) = override_min {
        if (5..=180).contains(&m) {
            return m * 60;
        }
    }
    let storage = state.storage.lock().unwrap();
    storage
        .get_settings()
        .map(|s| s.idle_threshold_minutes * 60)
        .unwrap_or(reports::DEFAULT_IDLE_SECS)
}

// ---------------------------------------------------------------------------
// Summary
// ---------------------------------------------------------------------------

pub async fn summary(
    Query(q): Query<ReportQuery>,
    State(state): State<AppState>,
    Extension(user): Extension<CurrentUser>,
) -> Response {
    let Some(imei) = q.imei.clone() else {
        return axum::Json(serde_json::json!({"error": "imei is required"})).into_response();
    };
    if let Some(resp) = check_access(&state, &user, &imei) {
        return resp;
    }
    let limit = clamp_limit(q.limit);
    let pts = load_positions(&state, &imei, q.from, q.to, limit);
    let s = reports::summarize(
        &imei,
        &pts,
        q.from,
        q.to,
        threshold(&state),
        idle_secs(&state, q.idle_minutes),
    );
    if is_csv(&q) {
        let mut out = String::from("imei,points,distance_km,odometer_km,driving_time,stopped_time,trips,stops,max_speed_kmh,avg_moving_kmh,overspeed_count,fuel_used_l,idle_count,idle_time,speeding_segments,fuel_maf_l,fuel_maf_per100km,max_rpm,avg_rpm,max_coolant_c,max_rail_bar,batt_min_v,batt_max_v,rpm_points\n");
        out.push_str(&format!(
            "{},{},{:.3},{},{},{},{},{},{},{:.1},{},{},{},{},{},{},{},{},{},{},{},{},{},{}\n",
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
            s.idle_count,
            fmt_secs(s.idle_secs),
            s.speeding_segments,
            s.fuel_maf_l.map(|v| format!("{:.2}", v)).unwrap_or_default(),
            s.fuel_maf_per100km.map(|v| format!("{:.1}", v)).unwrap_or_default(),
            s.max_rpm.map(|v| v.to_string()).unwrap_or_default(),
            s.avg_rpm.map(|v| format!("{:.0}", v)).unwrap_or_default(),
            s.max_coolant_c.map(|v| v.to_string()).unwrap_or_default(),
            s.max_rail_bar.map(|v| v.to_string()).unwrap_or_default(),
            s.batt_min_mv.map(|v| format!("{:.2}", v as f64 / 1000.0)).unwrap_or_default(),
            s.batt_max_mv.map(|v| format!("{:.2}", v as f64 / 1000.0)).unwrap_or_default(),
            s.rpm_points,
        ));
        return csv_response(&format!("summary-{}.csv", imei), out);
    }
    axum::Json(s).into_response()
}

// ---------------------------------------------------------------------------
// Trips
// ---------------------------------------------------------------------------

pub async fn trips(
    Query(q): Query<ReportQuery>,
    State(state): State<AppState>,
    Extension(user): Extension<CurrentUser>,
) -> Response {
    let Some(imei) = q.imei.clone() else {
        return axum::Json(serde_json::json!({"error": "imei is required"})).into_response();
    };
    if let Some(resp) = check_access(&state, &user, &imei) {
        return resp;
    }
    let limit = clamp_limit(q.limit);
    let pts = load_positions(&state, &imei, q.from, q.to, limit);
    let geofences = {
        let storage = state.storage.lock().unwrap();
        storage
            .get_geofences_for_user(user.id, user.is_admin())
            .unwrap_or_default()
    };
    let place_name = |lat: f64, lon: f64| -> Option<String> {
        geofences
            .iter()
            .find(|g| crate::geo::point_in_geojson(lat, lon, &g.geojson))
            .map(|g| g.name.clone())
    };
    let mut list = reports::detect_trips(&pts);
    // Enrich with local geofence names + per-trip CAN aggregates. Positions
    // arrive ascending, so index ranges slice each trip without cloning.
    for t in &mut list {
        t.start_place = place_name(t.start_lat, t.start_lon);
        t.end_place = place_name(t.end_lat, t.end_lon);
        let lo = pts.partition_point(|p| p.timestamp_ms < t.start_ms);
        let hi = pts.partition_point(|p| p.timestamp_ms <= t.end_ms);
        if lo < hi && hi <= pts.len() {
            let stats = reports::can_trip_stats(&pts[lo..hi]);
            t.est_fuel_l = stats.est_fuel_l;
            t.avg_rpm = stats.avg_rpm;
            t.max_rpm = stats.max_rpm;
            t.max_coolant_c = stats.max_coolant_c;
        }
    }
    if is_csv(&q) {
        let mut out = String::from("imei,start,end,duration, distance_km,avg_kmh,max_kmh,start_lat,start_lon,end_lat,end_lon,points,start_place,end_place,est_fuel_l,avg_rpm,max_coolant_c\n");
        for t in &list {
            out.push_str(&format!(
                "{},{},{},{},{:.3},{:.1},{},{:.6},{:.6},{:.6},{:.6},{},{},{},{},{},{}\n",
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
                t.start_place.clone().unwrap_or_default().replace(',', " "),
                t.end_place.clone().unwrap_or_default().replace(',', " "),
                t.est_fuel_l.map(|v| format!("{:.2}", v)).unwrap_or_default(),
                t.avg_rpm.map(|v| format!("{:.0}", v)).unwrap_or_default(),
                t.max_coolant_c.map(|v| v.to_string()).unwrap_or_default(),
            ));
        }
        return csv_response(&format!("trips-{}.csv", imei), out);
    }
    axum::Json(serde_json::json!({ "trips": list })).into_response()
}

// ---------------------------------------------------------------------------
// Stops
// ---------------------------------------------------------------------------

pub async fn stops(
    Query(q): Query<ReportQuery>,
    State(state): State<AppState>,
    Extension(user): Extension<CurrentUser>,
) -> Response {
    let Some(imei) = q.imei.clone() else {
        return axum::Json(serde_json::json!({"error": "imei is required"})).into_response();
    };
    if let Some(resp) = check_access(&state, &user, &imei) {
        return resp;
    }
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

pub async fn daily(
    Query(q): Query<ReportQuery>,
    State(state): State<AppState>,
    Extension(user): Extension<CurrentUser>,
) -> Response {
    let Some(imei) = q.imei.clone() else {
        return axum::Json(serde_json::json!({"error": "imei is required"})).into_response();
    };
    if let Some(resp) = check_access(&state, &user, &imei) {
        return resp;
    }
    let limit = clamp_limit(q.limit);
    let pts = load_positions(&state, &imei, q.from, q.to, limit);
    let rows = reports::daily(
        &pts,
        threshold(&state),
        idle_secs(&state, q.idle_minutes),
    );
    if is_csv(&q) {
        let mut out = String::from("date,points,distance_km,driving_time,stopped_time,trips,stops,max_kmh,avg_moving_kmh,overspeed,idle_count\n");
        for r in &rows {
            out.push_str(&format!(
                "{},{},{:.3},{},{},{},{},{},{:.1},{},{}\n",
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
                r.idle_count,
            ));
        }
        return csv_response(&format!("daily-{}.csv", imei), out);
    }
    axum::Json(serde_json::json!({ "daily": rows })).into_response()
}

// ---------------------------------------------------------------------------
// Fleet (all devices)
// ---------------------------------------------------------------------------

pub async fn fleet(
    Query(q): Query<ReportQuery>,
    State(state): State<AppState>,
    Extension(user): Extension<CurrentUser>,
) -> Response {
    let limit = clamp_limit(q.limit);
    let th = threshold(&state);
    let idle_th = idle_secs(&state, q.idle_minutes);
    // Snapshot visible devices first to avoid holding the lock while querying.
    let devices: Vec<(String, Option<String>)> = {
        let storage = state.storage.lock().unwrap();
        storage
            .get_visible_devices(user.id, user.is_admin())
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
                idle_count: 0,
            });
            continue;
        }
        let s = reports::summarize(&imei, &pts, q.from, q.to, th, idle_th);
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
            idle_count: s.idle_count,
        });
    }
    // Most-driven first.
    rows.sort_by(|a, b| b.distance_km.partial_cmp(&a.distance_km).unwrap_or(std::cmp::Ordering::Equal));

    if is_csv(&q) {
        let mut out = String::from("imei,name,points,distance_km,driving_time,trips,stops,max_kmh,overspeed,idle_count\n");
        for r in &rows {
            out.push_str(&format!(
                "{},{},{},{:.3},{},{},{},{},{},{}\n",
                r.imei,
                r.name.clone().unwrap_or_default().replace(',', " "),
                r.points,
                r.distance_km,
                fmt_secs(r.driving_secs),
                r.trips,
                r.stops,
                r.max_speed_kmh,
                r.overspeed_count,
                r.idle_count,
            ));
        }
        return csv_response("fleet.csv", out);
    }
    axum::Json(serde_json::json!({ "fleet": rows })).into_response()
}

// ---------------------------------------------------------------------------
// Idle periods (engine-on-but-stationary)
// ---------------------------------------------------------------------------

pub async fn idle(
    Query(q): Query<ReportQuery>,
    State(state): State<AppState>,
    Extension(user): Extension<CurrentUser>,
) -> Response {
    let Some(imei) = q.imei.clone() else {
        return axum::Json(serde_json::json!({"error": "imei is required"})).into_response();
    };
    if let Some(resp) = check_access(&state, &user, &imei) {
        return resp;
    }
    let limit = clamp_limit(q.limit);
    let th_secs = idle_secs(&state, q.idle_minutes);
    let pts = load_positions(&state, &imei, q.from, q.to, limit);
    let list = reports::detect_idle(&pts, th_secs);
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
        return csv_response(&format!("idle-{}.csv", imei), out);
    }
    axum::Json(serde_json::json!({ "idle": list, "threshold_secs": th_secs })).into_response()
}

// ---------------------------------------------------------------------------
// Speeding segments (continuous runs over the limit)
// ---------------------------------------------------------------------------

pub async fn speeding(
    Query(q): Query<ReportQuery>,
    State(state): State<AppState>,
    Extension(user): Extension<CurrentUser>,
) -> Response {
    let Some(imei) = q.imei.clone() else {
        return axum::Json(serde_json::json!({"error": "imei is required"})).into_response();
    };
    if let Some(resp) = check_access(&state, &user, &imei) {
        return resp;
    }
    let limit = clamp_limit(q.limit);
    let th = threshold(&state);
    let pts = load_positions(&state, &imei, q.from, q.to, limit);
    let list = reports::detect_speeding_segments(&pts, th);
    if is_csv(&q) {
        let mut out = String::from("imei,start,end,duration,distance_km,avg_kmh,max_kmh,start_lat,start_lon,end_lat,end_lon,points\n");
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
        return csv_response(&format!("speeding-{}.csv", imei), out);
    }
    axum::Json(serde_json::json!({ "segments": list, "limit_kmh": th })).into_response()
}

// ---------------------------------------------------------------------------
// Speeding heatmap (grid-clustered hotspots)
// ---------------------------------------------------------------------------

pub async fn heatmap(
    Query(q): Query<ReportQuery>,
    State(state): State<AppState>,
    Extension(user): Extension<CurrentUser>,
) -> Response {
    let limit = clamp_limit(q.limit);
    let th = threshold(&state);
    let grid = q.grid.unwrap_or(reports::DEFAULT_HEAT_GRID_DEG);
    let only_speeding = !matches!(q.kind.as_deref(), Some("all") | Some("ALL"));
    let mut pts: Vec<crate::storage::Position> = Vec::new();
    if let Some(imei) = q.imei.clone() {
        if let Some(resp) = check_access(&state, &user, &imei) {
            return resp;
        }
        pts = load_positions(&state, &imei, q.from, q.to, limit);
    } else {
        let imeis: Vec<String> = {
            let storage = state.storage.lock().unwrap();
            storage
                .get_visible_devices(user.id, user.is_admin())
                .unwrap_or_default()
                .into_iter()
                .map(|d| d.imei)
                .collect()
        };
        for imei in imeis {
            let mut p = load_positions(&state, &imei, q.from, q.to, limit.min(5000));
            pts.append(&mut p);
            if pts.len() >= 20_000 {
                break;
            }
        }
    }
    let cells = reports::heatmap_cells(&pts, grid, only_speeding, th);
    if is_csv(&q) {
        let mut out = String::from("lat,lon,count,max_kmh,avg_kmh\n");
        for c in &cells {
            out.push_str(&format!(
                "{:.6},{:.6},{},{},{:.1}\n",
                c.lat, c.lon, c.count, c.max_speed_kmh, c.avg_speed_kmh
            ));
        }
        return csv_response("heatmap.csv", out);
    }
    axum::Json(
        serde_json::json!({ "cells": cells, "grid_deg": grid,
            "kind": if only_speeding { "speeding" } else { "all" },
            "limit_kmh": th, "points_scanned": pts.len() }),
    )
    .into_response()
}

// ---------------------------------------------------------------------------
// CAN / Engine report (coverage, RPM bands, safety counters, per-trip rows)
// ---------------------------------------------------------------------------

pub async fn can(
    Query(q): Query<ReportQuery>,
    State(state): State<AppState>,
    Extension(user): Extension<CurrentUser>,
) -> Response {
    let Some(imei) = q.imei.clone() else {
        return axum::Json(serde_json::json!({"error": "imei is required"})).into_response();
    };
    if let Some(resp) = check_access(&state, &user, &imei) {
        return resp;
    }
    let limit = clamp_limit(q.limit);
    let pts = load_positions(&state, &imei, q.from, q.to, limit);
    let report = reports::can_report(&imei, &pts);
    if is_csv(&q) {
        let mut out = String::from("trip_no,start,end,est_fuel_l,avg_rpm,max_rpm,max_coolant_c,max_rail_bar,eco_pct,hard_brakes\n");
        for t in &report.trips {
            out.push_str(&format!(
                "{},{},{},{},{},{},{},{},{},{}\n",
                t.trip_no,
                chrono::DateTime::from_timestamp_millis(t.start_ms as i64)
                    .map(|d| d.to_rfc3339())
                    .unwrap_or_default(),
                chrono::DateTime::from_timestamp_millis(t.end_ms as i64)
                    .map(|d| d.to_rfc3339())
                    .unwrap_or_default(),
                t.est_fuel_l.map(|v| format!("{:.2}", v)).unwrap_or_default(),
                t.avg_rpm.map(|v| format!("{:.0}", v)).unwrap_or_default(),
                t.max_rpm.map(|v| v.to_string()).unwrap_or_default(),
                t.max_coolant_c.map(|v| v.to_string()).unwrap_or_default(),
                t.max_rail_bar.map(|v| v.to_string()).unwrap_or_default(),
                t.eco_pct.map(|v| format!("{:.1}", v)).unwrap_or_default(),
                t.hard_brakes,
            ));
        }
        return csv_response(&format!("can-{}.csv", imei), out);
    }
    axum::Json(report).into_response()
}
