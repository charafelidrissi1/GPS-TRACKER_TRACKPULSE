//! Fleet reporting engine: trips, stops, daily rollups and summaries.
//!
//! All functions take positions sorted ascending by `timestamp_ms` and are
//! pure (no DB access) so they can be unit-tested.

use chrono::{DateTime, Utc};
use serde::Serialize;

use crate::storage::Position;

/// Speed at or below which a point counts as "stopped".
pub const STOP_SPEED_KMH: u16 = 3;
/// Minimum stopped duration to qualify as a stop.
pub const MIN_STOP_SECS: i64 = 300;
/// Time gap that always splits trips (device offline / new trip).
pub const GAP_SECS: i64 = 600;
/// Minimum trip to keep (filters GPS jitter).
pub const MIN_TRIP_DISTANCE_KM: f64 = 0.1;
/// Legacy minimum duration, kept for API compat (distance + crawl filter now govern).
#[allow(dead_code)]
pub const MIN_TRIP_DURATION_SECS: i64 = 60;
/// Implied-speed sanity cap; segments faster than this are GPS jumps.
pub const MAX_PLAUSIBLE_KMH: f64 = 300.0;
/// Default idle threshold (15 min) when settings are unavailable.
pub const DEFAULT_IDLE_SECS: i64 = 900;
/// Default heatmap grid in degrees (~1.1 km at the equator for 0.01).
pub const DEFAULT_HEAT_GRID_DEG: f64 = 0.01;

#[derive(Debug, Clone, Serialize)]
pub struct Trip {
    pub imei: String,
    pub start_ms: u64,
    pub end_ms: u64,
    pub duration_secs: i64,
    pub distance_km: f64,
    pub avg_speed_kmh: f64,
    pub max_speed_kmh: u16,
    pub start_lat: f64,
    pub start_lon: f64,
    pub end_lat: f64,
    pub end_lon: f64,
    pub points: usize,
    /// Geofence name matching the trip start (resolved by the API layer
    /// against saved geofences; None = outside any geofence).
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub start_place: Option<String>,
    /// Geofence name matching the trip end.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub end_place: Option<String>,
    /// MAF-derived fuel estimate for this trip (litres), None without MAF.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub est_fuel_l: Option<f64>,
    /// Mean engine RPM over CAN-covered points of this trip.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub avg_rpm: Option<f64>,
    /// Peak engine RPM over CAN-covered points of this trip.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub max_rpm: Option<u16>,
    /// Peak coolant temperature (°C) over CAN-covered points of this trip.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub max_coolant_c: Option<i64>,
}

#[derive(Debug, Clone, Serialize)]
pub struct Stop {
    pub imei: String,
    pub latitude: f64,
    pub longitude: f64,
    pub start_ms: u64,
    pub end_ms: u64,
    pub duration_secs: i64,
    pub points: usize,
}

#[derive(Debug, Clone, Serialize, Default)]
pub struct Summary {
    pub imei: String,
    pub from_ms: Option<u64>,
    pub to_ms: Option<u64>,
    pub points: usize,
    pub distance_km: f64,
    pub odometer_km: Option<f64>,
    pub driving_secs: i64,
    pub stopped_secs: i64,
    pub trips_count: usize,
    pub stops_count: usize,
    pub max_speed_kmh: u16,
    pub avg_moving_speed_kmh: f64,
    pub overspeed_count: u64,
    pub overspeed_threshold_kmh: u16,
    pub fuel_used_l: Option<f64>,
    /// MAF-derived fuel estimate (litres) when MAF telemetry exists.
    /// Preferred over `fuel_used_l`; None without MAF coverage.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub fuel_maf_l: Option<f64>,
    /// MAF fuel per 100 km, None without MAF coverage or distance.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub fuel_maf_per100km: Option<f64>,
    /// Peak engine RPM (CAN), None without RPM coverage.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub max_rpm: Option<u16>,
    /// Mean engine RPM over CAN-covered points, None without coverage.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub avg_rpm: Option<f64>,
    /// Peak coolant temperature °C (CAN), None without coverage.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub max_coolant_c: Option<i64>,
    /// Peak fuel-rail pressure bar (CAN), None without coverage.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub max_rail_bar: Option<u16>,
    /// Peak intake manifold pressure kPa (CAN), None without coverage.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub peak_map_kpa: Option<u8>,
    /// Vehicle battery min mV (CAN `batt_mv`, falling back to AVL 66).
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub batt_min_mv: Option<i64>,
    /// Vehicle battery max mV (CAN `batt_mv`, falling back to AVL 66).
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub batt_max_mv: Option<i64>,
    /// Points carrying any engine-RPM reading in range (CAN freshness signal).
    #[serde(default)]
    pub rpm_points: usize,
    /// Stationary points inside detected idle runs with a running engine
    /// (`rpm > 400`). Zero means the idle totals are ignition-based
    /// (no CAN verification); the UI labels the two cases differently.
    #[serde(default)]
    pub idle_rpm_points: usize,
    pub idle_count: usize,
    pub idle_secs: i64,
    pub speeding_segments: usize,
}

#[derive(Debug, Clone, Serialize)]
pub struct IdlePeriod {
    pub imei: String,
    pub latitude: f64,
    pub longitude: f64,
    pub start_ms: u64,
    pub end_ms: u64,
    pub duration_secs: i64,
    pub points: usize,
}

#[derive(Debug, Clone, Serialize)]
pub struct SpeedSegment {
    pub imei: String,
    pub start_ms: u64,
    pub end_ms: u64,
    pub duration_secs: i64,
    pub distance_km: f64,
    pub max_speed_kmh: u16,
    pub avg_speed_kmh: f64,
    pub start_lat: f64,
    pub start_lon: f64,
    pub end_lat: f64,
    pub end_lon: f64,
    pub points: usize,
}

#[derive(Debug, Clone, Serialize)]
pub struct HeatCell {
    pub lat: f64,
    pub lon: f64,
    pub count: usize,
    pub max_speed_kmh: u16,
    pub avg_speed_kmh: f64,
}

#[derive(Debug, Clone, Serialize)]
pub struct DailyRow {
    pub date: String,
    pub points: usize,
    pub distance_km: f64,
    pub driving_secs: i64,
    pub stopped_secs: i64,
    pub trips: usize,
    pub stops: usize,
    pub max_speed_kmh: u16,
    pub avg_moving_speed_kmh: f64,
    pub overspeed_count: u64,
    pub idle_count: usize,
}

#[derive(Debug, Clone, Serialize)]
pub struct FleetRow {
    pub imei: String,
    pub name: Option<String>,
    pub points: usize,
    pub distance_km: f64,
    pub driving_secs: i64,
    pub trips: usize,
    pub stops: usize,
    pub max_speed_kmh: u16,
    pub overspeed_count: u64,
    pub idle_count: usize,
}

pub fn haversine_km(lat1: f64, lon1: f64, lat2: f64, lon2: f64) -> f64 {
    let r = 6371.0088_f64;
    let to_rad = std::f64::consts::PI / 180.0;
    let dlat = (lat2 - lat1) * to_rad;
    let dlon = (lon2 - lon1) * to_rad;
    let a = (dlat / 2.0).sin().powi(2)
        + (lat1 * to_rad).cos() * (lat2 * to_rad).cos() * (dlon / 2.0).sin().powi(2);
    2.0 * r * a.sqrt().asin()
}

fn seg_km(a: &Position, b: &Position) -> f64 {
    let dt_hours = (b.timestamp_ms as i64 - a.timestamp_ms as i64) as f64 / 3_600_000.0;
    let d = haversine_km(a.latitude, a.longitude, b.latitude, b.longitude);
    if dt_hours > 0.0 && d / dt_hours > MAX_PLAUSIBLE_KMH {
        return 0.0; // GPS jump, ignore
    }
    // Also ignore huge gaps entirely (offline period, not driving).
    let dt_secs = (b.timestamp_ms as i64 - a.timestamp_ms as i64) / 1000;
    if dt_secs > GAP_SECS {
        return 0.0;
    }
    d
}

/// Generic stationary detector: runs of speed <= STOP_SPEED lasting >= min_secs.
fn detect_stationary_with_threshold(positions: &[Position], min_secs: i64) -> Vec<Stop> {
    let mut stops = Vec::new();
    if positions.is_empty() {
        return stops;
    }
    let mut cluster_start: Option<usize> = None;

    let flush = |start_idx: usize, end_idx: usize, out: &mut Vec<Stop>, positions: &[Position]| {
        let first = &positions[start_idx];
        let last = &positions[end_idx];
        let dur_secs = (last.timestamp_ms as i64 - first.timestamp_ms as i64) / 1000;
        if dur_secs >= min_secs && end_idx > start_idx {
            let n = end_idx - start_idx + 1;
            let lat = positions[start_idx..=end_idx].iter().map(|p| p.latitude).sum::<f64>() / n as f64;
            let lon = positions[start_idx..=end_idx].iter().map(|p| p.longitude).sum::<f64>() / n as f64;
            out.push(Stop {
                imei: first.imei.clone(),
                latitude: lat,
                longitude: lon,
                start_ms: first.timestamp_ms,
                end_ms: last.timestamp_ms,
                duration_secs: dur_secs,
                points: n,
            });
        }
    };

    for (i, p) in positions.iter().enumerate() {
        // Gap breaks any cluster.
        if i > 0 {
            let dt = (p.timestamp_ms as i64 - positions[i - 1].timestamp_ms as i64) / 1000;
            if dt > GAP_SECS {
                if let Some(s) = cluster_start.take() {
                    flush(s, i - 1, &mut stops, positions);
                }
                continue;
            }
        }
        let stopped = p.speed <= STOP_SPEED_KMH;
        match (stopped, cluster_start) {
            (true, None) => cluster_start = Some(i),
            (true, Some(_)) => {}
            (false, Some(s)) => {
                flush(s, i - 1, &mut stops, positions);
                cluster_start = None;
            }
            (false, None) => {}
        }
    }
    if let Some(s) = cluster_start {
        let last = positions.len() - 1;
        flush(s, last, &mut stops, positions);
    }
    stops
}

/// Detect stops: runs of speed <= STOP_SPEED lasting >= MIN_STOP_SECS.
pub fn detect_stops(positions: &[Position]) -> Vec<Stop> {
    detect_stationary_with_threshold(positions, MIN_STOP_SECS)
}

/// Detect idle periods: stationary runs lasting >= threshold_secs.
/// A point is idle-eligible when stationary (speed <= STOP_SPEED_KMH) and
/// the engine is running: an RPM reading is required to exceed RPM_RUNNING,
/// while points without any RPM coverage fall back to the legacy GPS-only
/// rule. This keeps parked key-on/engine-off stretches (rpm 0) out of idle
/// totals without changing behavior for trackers without CAN.
pub fn detect_idle(positions: &[Position], threshold_secs: i64) -> Vec<IdlePeriod> {
    let th = threshold_secs.max(60);
    let mut runs: Vec<Stop> = Vec::new();
    if positions.is_empty() {
        return runs
            .into_iter()
            .map(|s| IdlePeriod {
                imei: s.imei,
                latitude: s.latitude,
                longitude: s.longitude,
                start_ms: s.start_ms,
                end_ms: s.end_ms,
                duration_secs: s.duration_secs,
                points: s.points,
            })
            .collect();
    }
    let eligible = |p: &Position| {
        if p.speed > STOP_SPEED_KMH {
            return false;
        }
        match can_rpm(p) {
            Some(r) => r > RPM_RUNNING,
            None => true,
        }
    };
    let mut cluster_start: Option<usize> = None;

    let flush = |start_idx: usize, end_idx: usize, out: &mut Vec<Stop>, positions: &[Position]| {
        let first = &positions[start_idx];
        let last = &positions[end_idx];
        let dur_secs = (last.timestamp_ms as i64 - first.timestamp_ms as i64) / 1000;
        if dur_secs >= th && end_idx > start_idx {
            let n = end_idx - start_idx + 1;
            let lat = positions[start_idx..=end_idx].iter().map(|p| p.latitude).sum::<f64>() / n as f64;
            let lon = positions[start_idx..=end_idx].iter().map(|p| p.longitude).sum::<f64>() / n as f64;
            out.push(Stop {
                imei: first.imei.clone(),
                latitude: lat,
                longitude: lon,
                start_ms: first.timestamp_ms,
                end_ms: last.timestamp_ms,
                duration_secs: dur_secs,
                points: n,
            });
        }
    };

    for (i, p) in positions.iter().enumerate() {
        // Gap breaks any cluster.
        if i > 0 {
            let dt = (p.timestamp_ms as i64 - positions[i - 1].timestamp_ms as i64) / 1000;
            if dt > GAP_SECS {
                if let Some(s) = cluster_start.take() {
                    flush(s, i - 1, &mut runs, positions);
                }
                continue;
            }
        }
        if eligible(p) {
            if cluster_start.is_none() {
                cluster_start = Some(i);
            }
        } else if let Some(s) = cluster_start.take() {
            flush(s, i - 1, &mut runs, positions);
        }
    }
    if let Some(s) = cluster_start {
        let last = positions.len() - 1;
        flush(s, last, &mut runs, positions);
    }
    runs
        .into_iter()
        .map(|s| IdlePeriod {
            imei: s.imei,
            latitude: s.latitude,
            longitude: s.longitude,
            start_ms: s.start_ms,
            end_ms: s.end_ms,
            duration_secs: s.duration_secs,
            points: s.points,
        })
        .collect()
}

/// Detect continuous speeding runs (speed > limit, split on gaps).
pub fn detect_speeding_segments(positions: &[Position], limit_kmh: u16) -> Vec<SpeedSegment> {
    let mut out = Vec::new();
    if positions.is_empty() {
        return out;
    }
    let mut cur: Vec<usize> = Vec::new();
    let flush = |idxs: &[usize], out: &mut Vec<SpeedSegment>, positions: &[Position]| {
        if idxs.len() < 2 {
            return;
        }
        let first = &positions[idxs[0]];
        let last = &positions[*idxs.last().unwrap()];
        let dur = (last.timestamp_ms as i64 - first.timestamp_ms as i64) / 1000;
        if dur <= 0 {
            return;
        }
        let mut dist = 0.0;
        let mut max_sp = 0u16;
        let mut sum = 0u64;
        for w in idxs.windows(2) {
            dist += seg_km(&positions[w[0]], &positions[w[1]]);
        }
        for &i in idxs {
            max_sp = max_sp.max(positions[i].speed);
            sum += positions[i].speed as u64;
        }
        out.push(SpeedSegment {
            imei: first.imei.clone(),
            start_ms: first.timestamp_ms,
            end_ms: last.timestamp_ms,
            duration_secs: dur,
            distance_km: dist,
            max_speed_kmh: max_sp,
            avg_speed_kmh: sum as f64 / idxs.len() as f64,
            start_lat: first.latitude,
            start_lon: first.longitude,
            end_lat: last.latitude,
            end_lon: last.longitude,
            points: idxs.len(),
        });
    };
    for (i, p) in positions.iter().enumerate() {
        if i > 0 {
            let dt = (p.timestamp_ms as i64 - positions[i - 1].timestamp_ms as i64) / 1000;
            if dt > GAP_SECS {
                flush(&cur, &mut out, positions);
                cur.clear();
            }
        }
        if p.speed > limit_kmh {
            cur.push(i);
        } else if !cur.is_empty() {
            flush(&cur, &mut out, positions);
            cur.clear();
        }
    }
    flush(&cur, &mut out, positions);
    out
}

/// Grid-cluster positions into heat cells (for speeding heatmaps).
/// `grid_deg` e.g. 0.01 (~1.1 km). Set `only_speeding` to cluster just
/// overspeed points. Returns most-active cells first, capped at 500.
pub fn heatmap_cells(
    positions: &[Position],
    grid_deg: f64,
    only_speeding: bool,
    limit_kmh: u16,
) -> Vec<HeatCell> {
    use std::collections::HashMap;
    let g = if grid_deg.is_finite() && grid_deg >= 0.002 && grid_deg <= 0.5 {
        grid_deg
    } else {
        DEFAULT_HEAT_GRID_DEG
    };
    #[derive(Default)]
    struct Acc {
        lat_sum: f64,
        lon_sum: f64,
        count: usize,
        max_speed: u16,
        speed_sum: u64,
    }
    let mut map: HashMap<(i32, i32), Acc> = HashMap::new();
    for p in positions {
        if only_speeding && p.speed <= limit_kmh {
            continue;
        }
        let key = (
            (p.latitude / g).floor() as i32,
            (p.longitude / g).floor() as i32,
        );
        let e = map.entry(key).or_default();
        e.lat_sum += p.latitude;
        e.lon_sum += p.longitude;
        e.count += 1;
        e.max_speed = e.max_speed.max(p.speed);
        e.speed_sum += p.speed as u64;
    }
    let mut cells: Vec<HeatCell> = map
        .values()
        .map(|a| HeatCell {
            lat: a.lat_sum / a.count as f64,
            lon: a.lon_sum / a.count as f64,
            count: a.count,
            max_speed_kmh: a.max_speed,
            avg_speed_kmh: a.speed_sum as f64 / a.count as f64,
        })
        .collect();
    cells.sort_by(|a, b| b.count.cmp(&a.count));
    cells.truncate(500);
    cells
}

/// Split positions into trips. A trip is movement between stops/gaps.
pub fn detect_trips(positions: &[Position]) -> Vec<Trip> {
    let mut trips = Vec::new();
    if positions.len() < 2 {
        return trips;
    }

    // Trip boundaries: indexes where a stop covers, or a time gap occurs.
    let stops = detect_stops(positions);
    // Build a set of indexes that belong to a stop (excluded from trips).
    let mut in_stop = vec![false; positions.len()];
    for s in &stops {
        for (i, p) in positions.iter().enumerate() {
            if p.timestamp_ms >= s.start_ms && p.timestamp_ms <= s.end_ms && p.speed <= STOP_SPEED_KMH {
                in_stop[i] = true;
            }
        }
    }

    let mut cur: Vec<usize> = Vec::new();
    let mut prev_idx: Option<usize> = None;
    let close_trip = |idxs: &[usize], out: &mut Vec<Trip>, positions: &[Position]| {
        if idxs.len() < 2 {
            return;
        }
        let first = &positions[idxs[0]];
        let last = &positions[*idxs.last().unwrap()];
        let dur = (last.timestamp_ms as i64 - first.timestamp_ms as i64) / 1000;
        let mut dist = 0.0;
        let mut max_sp = 0u16;
        for w in idxs.windows(2) {
            dist += seg_km(&positions[w[0]], &positions[w[1]]);
        }
        for &i in idxs {
            max_sp = max_sp.max(positions[i].speed);
        }
        let avg = if dur > 0 { dist / (dur as f64 / 3600.0) } else { 0.0 };
        // GPS jitter / parked drift must never become a trip: hard 100 m
        // floor regardless of duration (0.02 km / 8 min with max 7 km/h
        // passed the old `dur && dist` gate). Short crawls (<0.5 km at
        // <5 km/h avg, e.g. 0.119 km / 9 min @ 0.7 km/h) are stops, not
        // trips — real short hops (0.47 km @ 20 km/h) still pass.
        if dist < MIN_TRIP_DISTANCE_KM {
            return;
        }
        if dist < 0.5 && avg < 5.0 {
            return;
        }
        out.push(Trip {
            imei: first.imei.clone(),
            start_ms: first.timestamp_ms,
            end_ms: last.timestamp_ms,
            duration_secs: dur,
            distance_km: dist,
            avg_speed_kmh: avg,
            max_speed_kmh: max_sp,
            start_lat: first.latitude,
            start_lon: first.longitude,
            end_lat: last.latitude,
            end_lon: last.longitude,
            points: idxs.len(),
            start_place: None,
            end_place: None,
            est_fuel_l: None,
            avg_rpm: None,
            max_rpm: None,
            max_coolant_c: None,
        });
    };

    for (i, p) in positions.iter().enumerate() {
        if let Some(prev) = prev_idx {
            let dt = (p.timestamp_ms as i64 - positions[prev].timestamp_ms as i64) / 1000;
            if dt > GAP_SECS {
                close_trip(&cur, &mut trips, positions);
                cur.clear();
            }
        }
        if in_stop[i] {
            close_trip(&cur, &mut trips, positions);
            cur.clear();
        } else {
            cur.push(i);
        }
        prev_idx = Some(i);
    }
    close_trip(&cur, &mut trips, positions);
    trips
}

pub fn summarize(
    imei: &str,
    positions: &[Position],
    from_ms: Option<u64>,
    to_ms: Option<u64>,
    overspeed_threshold: u16,
    idle_threshold_secs: i64,
) -> Summary {
    let mut distance_km = 0.0;
    let mut driving_secs: i64 = 0;
    let mut stopped_secs: i64 = 0;
    let mut max_speed: u16 = 0;
    let mut moving_sum: u64 = 0;
    let mut moving_n: u64 = 0;
    let mut overspeed_count: u64 = 0;

    for w in positions.windows(2) {
        distance_km += seg_km(&w[0], &w[1]);
        let dt = (w[1].timestamp_ms as i64 - w[0].timestamp_ms as i64) / 1000;
        if dt <= 0 || dt > GAP_SECS {
            continue;
        }
        // Attribute interval to driving if either endpoint is moving.
        if w[0].speed > STOP_SPEED_KMH || w[1].speed > STOP_SPEED_KMH {
            driving_secs += dt;
        } else {
            stopped_secs += dt;
        }
    }
    for p in positions {
        max_speed = max_speed.max(p.speed);
        if p.speed > STOP_SPEED_KMH {
            moving_sum += p.speed as u64;
            moving_n += 1;
        }
        if p.speed > overspeed_threshold {
            overspeed_count += 1;
        }
    }

    let trips = detect_trips(positions);
    let stops = detect_stops(positions);
    let idle_list = detect_idle(positions, idle_threshold_secs);
    let idle_secs: i64 = idle_list.iter().map(|x| x.duration_secs).sum();
    let speeding_segments = detect_speeding_segments(positions, overspeed_threshold).len();

    // Odometer delta: prefer the ESP32 CAN odometer (operator-selected
    // truth), fall back to AVL 16 when CAN coverage is missing. Stale-flagged
    // CAN points (frozen heartbeat while parked) are excluded so a freeze
    // mid-trip cannot understate the distance — AVL covers those spans.
    let mut odo_km: Option<f64> = None;
    let with_can_odo: Vec<&Position> = positions
        .iter()
        .filter(|p| p.odo_can_km.is_some() && p.can_stale != Some(true))
        .collect();
    if with_can_odo.len() >= 2 {
        let first = with_can_odo.first().unwrap().odo_can_km.unwrap();
        let last = with_can_odo.last().unwrap().odo_can_km.unwrap();
        if last >= first {
            odo_km = Some(last - first);
        }
    }
    if odo_km.is_none() {
        let with_odo: Vec<&Position> = positions
            .iter()
            .filter(|p| p.odometer_m.is_some())
            .collect();
        if with_odo.len() >= 2 {
            let first = with_odo.first().unwrap().odometer_m.unwrap() as f64;
            let last = with_odo.last().unwrap().odometer_m.unwrap() as f64;
            if last >= first {
                odo_km = Some((last - first) / 1000.0);
            }
        }
    }

    // Fuel delta (first - last, device units treated as liters like the dashboard).
    let mut fuel_used: Option<f64> = None;
    let with_fuel: Vec<&Position> = positions.iter().filter(|p| p.fuel_level.is_some()).collect();
    if with_fuel.len() >= 2 {
        let first = with_fuel.first().unwrap().fuel_level.unwrap();
        let last = with_fuel.last().unwrap().fuel_level.unwrap();
        let used = first - last;
        if used >= 0.0 {
            fuel_used = Some(used);
        }
    }

    // CAN aggregates: engine speed, temperatures, pressures, battery.
    let fuel_maf = maf_fuel_liters(positions);
    let fuel_maf_per100km = match (fuel_maf, distance_km) {
        (Some(l), d) if d > 0.0 => Some(l / d * 100.0),
        _ => None,
    };
    let mut rpm_sum: u64 = 0;
    let mut rpm_n: u64 = 0;
    let mut max_rpm: Option<u16> = None;
    let mut max_clt: Option<i64> = None;
    let mut max_rail: Option<u16> = None;
    let mut peak_map: Option<u8> = None;
    let mut batt_min: Option<i64> = None;
    let mut batt_max: Option<i64> = None;
    for p in positions {
        // Same engine-off guard as can_trip_stats: rpm 0 (key-on,
        // engine off) must not drag averages or fake coverage.
        if let Some(r) = can_rpm(p) {
            if r > RPM_RUNNING {
                rpm_sum += r as u64;
                rpm_n += 1;
                max_rpm = Some(max_rpm.map_or(r, |m: u16| m.max(r)));
            }
        }
        if let Some(c) = can_coolant_c(p) {
            max_clt = Some(max_clt.map_or(c, |m: i64| m.max(c)));
        }
        if let Some(r) = can_rail_bar(p) {
            let running = match can_rpm(p) {
                Some(rpm) => rpm > RPM_RUNNING,
                None => true,
            };
            if running {
                max_rail = Some(max_rail.map_or(r, |m: u16| m.max(r)));
            }
        }
        if let Some(m) = can_map_kpa(p) {
            peak_map = Some(peak_map.map_or(m, |x: u8| x.max(m)));
        }
        // Dropout guard: cranking dips and sensor glitches outside the
        // plausible 12 V system band must not skew the min/max.
        if let Some(b) = can_batt_mv(p) {
            if (7000..=16500).contains(&b) {
                batt_min = Some(batt_min.map_or(b, |m: i64| m.min(b)));
                batt_max = Some(batt_max.map_or(b, |m: i64| m.max(b)));
            }
        }
    }

    // How much of the detected idle is engine-verified (rpm > 400 inside
    // an idle run) vs legacy ignition-based fallback (no RPM coverage).
    let mut idle_rpm_points: usize = 0;
    for p in positions {
        if p.speed <= STOP_SPEED_KMH
            && matches!(can_rpm(p), Some(r) if r > RPM_RUNNING)
            && idle_list
                .iter()
                .any(|s| p.timestamp_ms >= s.start_ms && p.timestamp_ms <= s.end_ms)
        {
            idle_rpm_points += 1;
        }
    }

    Summary {
        imei: imei.to_string(),
        from_ms,
        to_ms,
        points: positions.len(),
        distance_km,
        odometer_km: odo_km,
        driving_secs,
        stopped_secs,
        trips_count: trips.len(),
        stops_count: stops.len(),
        max_speed_kmh: max_speed,
        avg_moving_speed_kmh: if moving_n > 0 { moving_sum as f64 / moving_n as f64 } else { 0.0 },
        overspeed_count,
        overspeed_threshold_kmh: overspeed_threshold,
        fuel_used_l: fuel_used,
        fuel_maf_l: fuel_maf,
        fuel_maf_per100km,
        max_rpm,
        avg_rpm: if rpm_n > 0 { Some(rpm_sum as f64 / rpm_n as f64) } else { None },
        max_coolant_c: max_clt,
        max_rail_bar: max_rail,
        peak_map_kpa: peak_map,
        batt_min_mv: batt_min,
        batt_max_mv: batt_max,
        rpm_points: rpm_n as usize,
        idle_rpm_points,
        idle_count: idle_list.len(),
        idle_secs,
        speeding_segments,
    }
}

pub fn daily(
    positions: &[Position],
    overspeed_threshold: u16,
    idle_threshold_secs: i64,
) -> Vec<DailyRow> {
    use std::collections::BTreeMap;
    let mut groups: BTreeMap<String, Vec<Position>> = BTreeMap::new();
    for p in positions {
        let dt: DateTime<Utc> = DateTime::from_timestamp_millis(p.timestamp_ms as i64)
            .unwrap_or_else(Utc::now);
        let day = dt.format("%Y-%m-%d").to_string();
        groups.entry(day).or_default().push(p.clone());
    }
    let mut rows = Vec::new();
    for (day, mut pts) in groups {
        pts.sort_by_key(|p| p.timestamp_ms);
        let s = summarize(
            &pts[0].imei,
            &pts,
            None,
            None,
            overspeed_threshold,
            idle_threshold_secs,
        );
        let trips = detect_trips(&pts).len();
        let stops = detect_stops(&pts).len();
        rows.push(DailyRow {
            date: day,
            points: s.points,
            distance_km: s.distance_km,
            driving_secs: s.driving_secs,
            stopped_secs: s.stopped_secs,
            trips,
            stops,
            max_speed_kmh: s.max_speed_kmh,
            avg_moving_speed_kmh: s.avg_moving_speed_kmh,
            overspeed_count: s.overspeed_count,
            idle_count: s.idle_count,
        });
    }
    rows
}

/// RPM above which the engine counts as running for true-engine idle.
/// Stationary points at or below this (key-on, engine off) are excluded
/// from idle runs when an RPM reading exists — pure GPS fallback otherwise.
pub const RPM_RUNNING: u16 = 400;

/// Diesel mass-air-flow fuel model: grams of air summed over time, divided
/// by the air-fuel ratio and fuel density to yield litres.
pub const MAF_AFR: f64 = 18.5;
pub const DIESEL_DENSITY_G_L: f64 = 835.0;

/// Hard-brake event: GPS speed drop of at least this much while the CAN
/// foot brake is pressed (rising edge counted once). Teltonika tracks
/// typically report every 10-60 s, so a 5 s window never fires — allow up
/// to 30 s and accept the brake flag on either endpoint of the interval.
/// GPS and CAN wheel-speed drops are both accepted.
pub const HARD_BRAKE_DV_KMH: f64 = 15.0;
pub const HARD_BRAKE_DT_SECS: i64 = 30;

/// Speed above which an open seatbelt counts as unbuckled driving (CAN km/h).
pub const UNBUCKLED_MIN_SPD_CAN: f64 = 10.0;

// ---------------------------------------------------------------------------
// CAN telemetry accessors (typed columns first, raw can_json fallback).
// ---------------------------------------------------------------------------

fn can_value(p: &Position, key: &str) -> Option<serde_json::Value> {
    p.can.as_ref()?.get(key).cloned()
}

fn can_u64(p: &Position, key: &str) -> Option<u64> {
    can_value(p, key)?.as_u64()
}

fn can_f64(p: &Position, key: &str) -> Option<f64> {
    can_value(p, key)?.as_f64()
}

fn can_bool(p: &Position, key: &str) -> bool {
    matches!(can_value(p, key), Some(serde_json::Value::Bool(true)))
}

/// Engine RPM (UDS F40C). Typed column first, raw `can.rpm` fallback.
pub fn can_rpm(p: &Position) -> Option<u16> {
    p.rpm
        .map(|v| v as u16)
        .or_else(|| can_u64(p, "rpm").map(|v| v as u16))
}

/// Coolant temperature °C (UDS PID 0x05).
pub fn can_coolant_c(p: &Position) -> Option<i64> {
    p.coolant_c.or_else(|| can_u64(p, "coolant_c").map(|v| v as i64))
}

/// Mass air flow (UDS F410, device units treated as g/s). can_json only.
pub fn can_maf(p: &Position) -> Option<u16> {
    can_u64(p, "maf").map(|v| v as u16)
}

/// Fuel-rail pressure bar (UDS F423). can_json only.
pub fn can_rail_bar(p: &Position) -> Option<u16> {
    can_u64(p, "rail_bar").map(|v| v as u16)
}

/// Intake manifold pressure kPa (UDS PID 0x0B). can_json only.
pub fn can_map_kpa(p: &Position) -> Option<u8> {
    can_u64(p, "map_kpa").map(|v| v as u8)
}

/// Vehicle battery mV: CAN `batt_mv` first, AVL 66 (`vehicle_battery_mv`)
/// fallback.
pub fn can_batt_mv(p: &Position) -> Option<i64> {
    can_u64(p, "batt_mv")
        .map(|v| v as i64)
        .or(p.vehicle_battery_mv)
}

/// Wheel-speed km/h (ESP32 CAN): typed column first, raw fallback.
pub fn can_spd(p: &Position) -> Option<f64> {
    p.spd_can.or_else(|| can_f64(p, "spd_can"))
}

/// Foot brake pressed: typed column (0/1) first, raw flag fallback.
pub fn can_footbrake(p: &Position) -> bool {
    p.footbrake.map(|v| v != 0).unwrap_or_else(|| can_bool(p, "footbrake"))
}

/// ECO mode lamp (CAN), false when unknown.
pub fn can_eco(p: &Position) -> bool {
    can_bool(p, "eco_mode")
}

fn can_doors(p: &Position) -> Option<&serde_json::Map<String, serde_json::Value>> {
    p.can.as_ref()?.get("doors")?.as_object()
}

fn can_belts(p: &Position) -> Option<&serde_json::Map<String, serde_json::Value>> {
    p.can.as_ref()?.get("belts")?.as_object()
}

fn flag_on(map: Option<&serde_json::Map<String, serde_json::Value>>, key: &str) -> bool {
    matches!(map.and_then(|m| m.get(key)), Some(serde_json::Value::Bool(true)))
}

/// True when any known door reads open; false when CAN doors are absent.
pub fn can_any_door_open(p: &Position) -> bool {
    let d = can_doors(p);
    flag_on(d, "drv") || flag_on(d, "pas") || flag_on(d, "slider") || flag_on(d, "rear")
}

/// True when any occupied seatbelt reads unbuckled; false when unknown.
pub fn can_any_belt_open(p: &Position) -> bool {
    let b = can_belts(p);
    flag_on(b, "drv") || flag_on(b, "pas")
}

// ---------------------------------------------------------------------------
// MAF-derived fuel estimate.
// ---------------------------------------------------------------------------

/// Diesel fuel integration window cap (seconds). MAF is an instantaneous
/// rate, so a single stale reading must never be extrapolated across a
/// multi-minute tracking gap; longer intervals are clamped to this.
/// 15 s (not 60 s) matches typical 10-30 s Teltonika reporting and bounds
/// the error from one bad MAF sample to a fraction of a litre.
pub const MAF_MAX_DT_SECS: f64 = 15.0;

/// Plausible MAF ceiling for a ~1.5 L diesel (g/s). A 1.5 dCi peaks near
/// 100-150 g/s; anything above this is a scaling/unit fault (e.g. kg/h
/// misread as g/s, raw ADC) and must not be integrated — it produced
/// 400+ L "trip fuel" in production (trip 25: 413 L in 51 min).
pub const MAF_MAX_G_S: f64 = 350.0;

/// Estimate diesel used from mass-air-flow telemetry:
/// `sum(maf_g_s * min(dt_s, 15)) / (AFR * density)`. Intervals with
/// non-positive or over-gap dt are skipped, as are intervals whose leading
/// point does not show a running engine (`rpm > RPM_RUNNING`) or whose
/// MAF is missing/out of range — a parked engine moves no air, so a stale
/// MAF reading must not be integrated. Both endpoints must carry a
/// running-engine RPM reading so one stale snapshot cannot be stretched
/// across an engine-off stretch. Returns None when no coverable interval
/// exists.
pub fn maf_fuel_liters(positions: &[Position]) -> Option<f64> {
    let mut grams_air = 0.0;
    let mut covered = false;
    for w in positions.windows(2) {
        let dt = (w[1].timestamp_ms as i64 - w[0].timestamp_ms as i64) as f64 / 1000.0;
        if dt <= 0.0 || dt > GAP_SECS as f64 {
            continue;
        }
        // Engine must be running on the leading point (and not stopped on
        // the trailing one) — otherwise skip stale MAF.
        if !matches!(can_rpm(&w[0]), Some(r) if r > RPM_RUNNING) {
            continue;
        }
        if matches!(can_rpm(&w[1]), Some(0)) {
            continue;
        }
        if let Some(maf) = can_maf(&w[0]) {
            let g_s = maf as f64;
            if !(0.0..=MAF_MAX_G_S).contains(&g_s) {
                continue;
            }
            // Trailing MAF present but out of range also invalidates the
            // interval (sensor fault, not driving).
            if let Some(m1) = can_maf(&w[1]) {
                if (m1 as f64) > MAF_MAX_G_S {
                    continue;
                }
            }
            grams_air += g_s * dt.min(MAF_MAX_DT_SECS);
            covered = true;
        }
    }
    if covered {
        Some(grams_air / (MAF_AFR * DIESEL_DENSITY_G_L))
    } else {
        None
    }
}

// ---------------------------------------------------------------------------
// Per-trip CAN aggregates.
// ---------------------------------------------------------------------------

/// CAN aggregates over an arbitrary position slice (one trip, one range).
#[derive(Debug, Clone, Serialize, Default)]
pub struct CanTripStats {
    pub est_fuel_l: Option<f64>,
    pub avg_rpm: Option<f64>,
    pub max_rpm: Option<u16>,
    pub max_coolant_c: Option<i64>,
    pub max_rail_bar: Option<u16>,
    pub eco_pct: Option<f64>,
    pub hard_brakes: usize,
}

/// Count hard-brake events: speed drop of at least HARD_BRAKE_DV_KMH
/// within HARD_BRAKE_DT_SECS while the CAN foot brake is pressed.
/// GPS and CAN wheel-speed drops are both accepted; the brake flag on
/// either endpoint counts (snapshots may sit on the leading point only).
/// Consecutive qualifying pairs count as a single event (rising edge).
pub fn count_hard_brakes(positions: &[Position]) -> usize {
    let mut n = 0;
    let mut in_event = false;
    for w in positions.windows(2) {
        let dt = (w[1].timestamp_ms as i64 - w[0].timestamp_ms as i64) / 1000;
        let gps_drop = w[0].speed as f64 - w[1].speed as f64;
        let can_drop = match (can_spd(&w[0]), can_spd(&w[1])) {
            (Some(a), Some(b)) => a - b,
            _ => f64::NEG_INFINITY,
        };
        let drop = gps_drop.max(can_drop);
        let active = dt > 0
            && dt <= HARD_BRAKE_DT_SECS
            && drop >= HARD_BRAKE_DV_KMH
            && (can_footbrake(&w[0]) || can_footbrake(&w[1]));
        if active && !in_event {
            n += 1;
        }
        in_event = active;
    }
    n
}

/// Aggregate CAN telemetry over a slice. Every field degrades to None/0
/// without CAN coverage; GPS-derived trip geometry is untouched.
pub fn can_trip_stats(positions: &[Position]) -> CanTripStats {
    let mut out = CanTripStats::default();
    if positions.is_empty() {
        return out;
    }
    out.est_fuel_l = maf_fuel_liters(positions);

    let mut rpm_sum: u64 = 0;
    let mut rpm_n: u64 = 0;
    let mut max_rpm: Option<u16> = None;
    let mut max_clt: Option<i64> = None;
    let mut max_rail: Option<u16> = None;
    for p in positions {
        // Engine-off (rpm 0 / missing) carries no RPM signal: exclude it
        // so key-on/engine-off stretches don't report avg_rpm 0 (trips
        // 23/24 in production). Only running-engine readings count.
        if let Some(r) = can_rpm(p) {
            if r > RPM_RUNNING {
                rpm_sum += r as u64;
                rpm_n += 1;
                max_rpm = Some(max_rpm.map_or(r, |m: u16| m.max(r)));
            }
        }
        if let Some(c) = can_coolant_c(p) {
            max_clt = Some(max_clt.map_or(c, |m: i64| m.max(c)));
        }
        // Residual rail (~50 bar) with the engine off is not fuel pressure:
        // only record rail when the engine is running (or RPM unknown).
        if let Some(r) = can_rail_bar(p) {
            let running = match can_rpm(p) {
                Some(rpm) => rpm > RPM_RUNNING,
                None => true,
            };
            if running {
                max_rail = Some(max_rail.map_or(r, |m: u16| m.max(r)));
            }
        }
    }
    if rpm_n > 0 {
        out.avg_rpm = Some(rpm_sum as f64 / rpm_n as f64);
        out.max_rpm = max_rpm;
    }
    out.max_coolant_c = max_clt;
    out.max_rail_bar = max_rail;

    // ECO share: dt-weighted over intervals with CAN coverage on the
    // leading point (gaps excluded like the fuel model).
    let mut eco_dt = 0.0;
    let mut cov_dt = 0.0;
    for w in positions.windows(2) {
        let dt = (w[1].timestamp_ms as i64 - w[0].timestamp_ms as i64) as f64 / 1000.0;
        if dt <= 0.0 || dt > GAP_SECS as f64 {
            continue;
        }
        if w[0].can.is_some() {
            cov_dt += dt;
            if can_eco(&w[0]) {
                eco_dt += dt;
            }
        }
    }
    if cov_dt > 0.0 {
        out.eco_pct = Some(eco_dt / cov_dt * 100.0);
    }

    out.hard_brakes = count_hard_brakes(positions);
    out
}

// ---------------------------------------------------------------------------
// Fleet-wide CAN coverage report.
// ---------------------------------------------------------------------------

/// Share of CAN-covered drive time spent in each RPM band (dt-weighted,
/// attributed to the leading point's RPM; gaps excluded).
#[derive(Debug, Clone, Serialize, Default)]
pub struct RpmBands {
    pub lt1500_pct: f64,
    pub b1500_2500_pct: f64,
    pub b2500_3500_pct: f64,
    pub gt3500_pct: f64,
}

#[derive(Debug, Clone, Serialize, Default)]
pub struct CanCoverage {
    pub points: usize,
    pub can_points: usize,
    pub coverage_pct: f64,
    pub eco_pct: Option<f64>,
    pub bands: RpmBands,
    pub hard_brakes: usize,
    pub unbuckled_km: f64,
    pub door_ajar_alerts: usize,
}

/// Coverage, RPM distribution and safety counters over a position slice.
/// Pure GPS rows (no `can`) contribute distance but never CAN fields.
pub fn can_coverage(positions: &[Position]) -> CanCoverage {
    let mut out = CanCoverage::default();
    out.points = positions.len();
    if positions.is_empty() {
        return out;
    }
    out.can_points = positions.iter().filter(|p| p.can.is_some()).count();
    out.coverage_pct = out.can_points as f64 / out.points as f64 * 100.0;
    out.hard_brakes = count_hard_brakes(positions);

    let mut band_dt = [0.0f64; 4];
    let mut band_total = 0.0;
    let mut eco_dt = 0.0;
    let mut eco_total = 0.0;
    let mut unbuckled_km = 0.0;
    for w in positions.windows(2) {
        let dt = (w[1].timestamp_ms as i64 - w[0].timestamp_ms as i64) as f64 / 1000.0;
        if dt <= 0.0 || dt > GAP_SECS as f64 {
            continue;
        }
        // RPM bands: needs an RPM reading on the leading point.
        if let Some(r) = can_rpm(&w[0]) {
            let idx = if r < 1500 {
                0
            } else if r < 2500 {
                1
            } else if r < 3500 {
                2
            } else {
                3
            };
            band_dt[idx] += dt;
            band_total += dt;
        }
        // ECO share: needs any CAN snapshot on the leading point.
        if w[0].can.is_some() {
            eco_total += dt;
            if can_eco(&w[0]) {
                eco_dt += dt;
            }
        }
        // Unbuckled driving: belts open while CAN speed exceeds the limit.
        if can_any_belt_open(&w[0]) {
            if let Some(s) = can_spd(&w[0]) {
                if s > UNBUCKLED_MIN_SPD_CAN {
                    unbuckled_km += seg_km(&w[0], &w[1]);
                }
            }
        }
    }
    if band_total > 0.0 {
        out.bands = RpmBands {
            lt1500_pct: band_dt[0] / band_total * 100.0,
            b1500_2500_pct: band_dt[1] / band_total * 100.0,
            b2500_3500_pct: band_dt[2] / band_total * 100.0,
            gt3500_pct: band_dt[3] / band_total * 100.0,
        };
    }
    if eco_total > 0.0 {
        out.eco_pct = Some(eco_dt / eco_total * 100.0);
    }
    out.unbuckled_km = unbuckled_km;

    // Door-ajar-while-moving alerts: rising edges of (doors open && moving).
    let mut alerts = 0;
    let mut in_alert = false;
    for p in positions {
        let active = can_any_door_open(p) && p.speed > STOP_SPEED_KMH;
        if active && !in_alert {
            alerts += 1;
        }
        in_alert = active;
    }
    out.door_ajar_alerts = alerts;
    out
}

/// One row of the CAN / Engine per-trip breakdown.
#[derive(Debug, Clone, Serialize)]
pub struct CanTripRow {
    pub trip_no: usize,
    pub start_ms: u64,
    pub end_ms: u64,
    pub est_fuel_l: Option<f64>,
    pub avg_rpm: Option<f64>,
    pub max_rpm: Option<u16>,
    pub max_coolant_c: Option<i64>,
    pub max_rail_bar: Option<u16>,
    pub eco_pct: Option<f64>,
    pub hard_brakes: usize,
}

/// Full CAN / Engine report: coverage plus one row per detected trip.
#[derive(Debug, Clone, Serialize)]
pub struct CanReport {
    pub imei: String,
    pub coverage: CanCoverage,
    pub trips: Vec<CanTripRow>,
}

pub fn can_report(imei: &str, positions: &[Position]) -> CanReport {
    // Positions arrive ascending (see storage::get_tracks); slice each trip
    // by index range instead of cloning.
    let trips = detect_trips(positions);
    let mut rows = Vec::with_capacity(trips.len());
    for (i, t) in trips.iter().enumerate() {
        let lo = positions.partition_point(|p| p.timestamp_ms < t.start_ms);
        let hi = positions.partition_point(|p| p.timestamp_ms <= t.end_ms);
        let stats = if lo < hi && hi <= positions.len() {
            can_trip_stats(&positions[lo..hi])
        } else {
            CanTripStats::default()
        };
        rows.push(CanTripRow {
            trip_no: i + 1,
            start_ms: t.start_ms,
            end_ms: t.end_ms,
            est_fuel_l: stats.est_fuel_l,
            avg_rpm: stats.avg_rpm,
            max_rpm: stats.max_rpm,
            max_coolant_c: stats.max_coolant_c,
            max_rail_bar: stats.max_rail_bar,
            eco_pct: stats.eco_pct,
            hard_brakes: stats.hard_brakes,
        });
    }
    CanReport {
        imei: imei.to_string(),
        coverage: can_coverage(positions),
        trips: rows,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn p(imei: &str, ts: u64, lat: f64, lon: f64, speed: u16) -> Position {
        Position {
            imei: imei.into(),
            timestamp_ms: ts,
            latitude: lat,
            longitude: lon,
            altitude: 0,
            speed,
            angle: 0,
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
    fn haversine_berlin() {
        let d = haversine_km(52.52, 13.405, 52.53, 13.405);
        assert!((d - 1.11).abs() < 0.05, "got {}", d);
    }

    #[test]
    fn stop_detection() {
        let imei = "1";
        let mut pts = vec![];
        let base = 1_700_000_000_000u64;
        // 7 minutes stopped, 1 point per minute
        for i in 0..8 {
            pts.push(p(imei, base + i * 60_000, 52.52, 13.405, 0));
        }
        // then moving
        pts.push(p(imei, base + 8 * 60_000, 52.53, 13.415, 50));
        let stops = detect_stops(&pts);
        assert_eq!(stops.len(), 1);
        assert!(stops[0].duration_secs >= 400);
    }

    #[test]
    fn short_pause_is_not_stop() {
        let imei = "1";
        let base = 1_700_000_000_000u64;
        let pts = vec![
            p(imei, base, 52.52, 13.405, 50),
            p(imei, base + 60_000, 52.521, 13.406, 0),
            p(imei, base + 120_000, 52.522, 13.407, 50),
        ];
        assert!(detect_stops(&pts).is_empty());
    }

    #[test]
    fn trip_split_by_stop() {
        let imei = "1";
        let base = 1_700_000_000_000u64;
        let mut pts = vec![];
        // trip 1: 3 moving points
        pts.push(p(imei, base, 52.52, 13.405, 50));
        pts.push(p(imei, base + 60_000, 52.53, 13.415, 55));
        pts.push(p(imei, base + 120_000, 52.54, 13.425, 60));
        // 6-min stop
        for i in 3..10 {
            pts.push(p(imei, base + i * 60_000, 52.54, 13.425, 0));
        }
        // trip 2
        pts.push(p(imei, base + 10 * 60_000, 52.55, 13.435, 50));
        pts.push(p(imei, base + 11 * 60_000, 52.56, 13.445, 50));
        let trips = detect_trips(&pts);
        assert_eq!(trips.len(), 2, "got {:?}", trips);
    }

    #[test]
    fn jitter_and_crawl_are_not_trips() {
        let imei = "1";
        let base = 1_700_000_000_000u64;
        // 20 m drift over 8 min, max 7 km/h (production trip #3): not a trip.
        let mut pts = vec![];
        for i in 0..9 {
            pts.push(p(
                imei,
                base + i * 60_000,
                52.52 + i as f64 * 0.000002,
                13.405,
                if i == 4 { 7 } else { 0 },
            ));
        }
        assert!(detect_trips(&pts).is_empty(), "jitter became a trip");
        // 119 m over 9 min @ 0.7 km/h avg (production trip #26): stop, not trip.
        let mut crawl = vec![];
        for i in 0..10 {
            crawl.push(p(
                imei,
                base + i * 60_000,
                52.52 + i as f64 * 0.00001,
                13.405,
                5,
            ));
        }
        assert!(detect_trips(&crawl).is_empty(), "crawl became a trip");
        // Real short hop: 470 m @ ~20 km/h avg must still count.
        let hop = vec![
            p(imei, base, 52.52, 13.405, 10),
            p(imei, base + 60_000, 52.522, 13.407, 26),
            p(imei, base + 82_000, 52.524, 13.409, 20),
        ];
        assert_eq!(detect_trips(&hop).len(), 1);
    }

    #[test]
    fn summary_counts() {
        let imei = "1";
        let base = 1_700_000_000_000u64;
        let pts = vec![
            p(imei, base, 52.52, 13.405, 0),
            p(imei, base + 60_000, 52.521, 13.406, 60),
            p(imei, base + 120_000, 52.522, 13.407, 100),
        ];
        let s = summarize(imei, &pts, None, None, 80, DEFAULT_IDLE_SECS);
        assert_eq!(s.points, 3);
        assert_eq!(s.max_speed_kmh, 100);
        assert_eq!(s.overspeed_count, 1);
        assert!(s.distance_km > 0.0);
    }

    #[test]
    fn idle_needs_longer_than_stop() {
        let imei = "1";
        let base = 1_700_000_000_000u64;
        let mut pts = vec![];
        for i in 0..8 {
            pts.push(p(imei, base + i * 60_000, 52.52, 13.405, 0));
        }
        // 7 min: a stop, but not a 15-min idle.
        assert_eq!(detect_stops(&pts).len(), 1);
        assert!(detect_idle(&pts, 900).is_empty());
        // 16 min stationary -> idle.
        for i in 8..17 {
            pts.push(p(imei, base + i * 60_000, 52.52, 13.405, 0));
        }
        let idle = detect_idle(&pts, 900);
        assert_eq!(idle.len(), 1);
        assert!(idle[0].duration_secs >= 900);
    }

    #[test]
    fn speeding_segments_split() {
        let imei = "1";
        let base = 1_700_000_000_000u64;
        let pts = vec![
            p(imei, base, 52.52, 13.405, 50),
            p(imei, base + 60_000, 52.521, 13.406, 95),
            p(imei, base + 120_000, 52.522, 13.407, 100),
            p(imei, base + 180_000, 52.523, 13.408, 40),
            p(imei, base + 240_000, 52.524, 13.409, 90),
            p(imei, base + 300_000, 52.525, 13.410, 92),
        ];
        let segs = detect_speeding_segments(&pts, 80);
        assert_eq!(segs.len(), 2);
        assert_eq!(segs[0].max_speed_kmh, 100);
        assert_eq!(segs[1].points, 2);
    }

    #[test]
    fn heatmap_groups_speeding() {
        let imei = "1";
        let base = 1_700_000_000_000u64;
        let mut pts = vec![];
        for i in 0..5 {
            pts.push(p(
                imei,
                base + i * 60_000,
                52.520 + i as f64 * 0.0001,
                13.405,
                95,
            ));
        }
        pts.push(p(imei, base + 600_000, 52.60, 13.50, 95));
        let cells = heatmap_cells(&pts, 0.01, true, 80);
        assert_eq!(cells.len(), 2);
        assert_eq!(cells[0].count, 5);
    }

    fn can_pos(
        imei: &str,
        ts: u64,
        lat: f64,
        lon: f64,
        speed: u16,
        can: serde_json::Value,
    ) -> Position {
        let mut q = p(imei, ts, lat, lon, speed);
        q.rpm = can.get("rpm").and_then(|v| v.as_u64()).map(|v| v as i64);
        q.coolant_c = can
            .get("coolant_c")
            .and_then(|v| v.as_u64())
            .map(|v| v as i64);
        q.can = Some(can);
        q
    }

    fn snap(
        rpm: Option<u16>,
        maf: Option<u16>,
        eco: bool,
        footbrake: bool,
        extra: serde_json::Value,
    ) -> serde_json::Value {
        let mut m = serde_json::Map::new();
        if let Some(r) = rpm {
            m.insert("rpm".to_string(), serde_json::json!(r));
        }
        if let Some(f) = maf {
            m.insert("maf".to_string(), serde_json::json!(f));
        }
        m.insert("eco_mode".to_string(), serde_json::json!(eco));
        m.insert("footbrake".to_string(), serde_json::json!(footbrake));
        if let Some(obj) = extra.as_object() {
            for (k, v) in obj {
                m.insert(k.clone(), v.clone());
            }
        }
        serde_json::Value::Object(m)
    }

    #[test]
    fn maf_fuel_estimate_math() {
        // maf=120 g/s for 10 s with the engine turning
        // => 1200 g air / (18.5*835) = 0.0777 L.
        let a = can_pos(
            "1",
            1_700_000_000_000,
            52.52,
            13.405,
            50,
            snap(Some(1500), Some(120), false, false, serde_json::json!({})),
        );
        let b = can_pos(
            "1",
            1_700_000_010_000,
            52.521,
            13.406,
            50,
            snap(Some(1500), Some(120), false, false, serde_json::json!({})),
        );
        let l = maf_fuel_liters(&[a, b]).unwrap();
        assert!((l - 1200.0 / (18.5 * 835.0)).abs() < 1e-9, "got {}", l);
        // Out-of-range MAF (unit fault, e.g. kg/h misread as g/s) -> None.
        let o1 = can_pos(
            "1",
            1_700_000_000_000,
            52.52,
            13.405,
            50,
            snap(Some(1500), Some(2000), false, false, serde_json::json!({})),
        );
        let o2 = can_pos(
            "1",
            1_700_000_010_000,
            52.521,
            13.406,
            50,
            snap(Some(1500), Some(2000), false, false, serde_json::json!({})),
        );
        assert!(maf_fuel_liters(&[o1, o2]).is_none());
        // No MAF anywhere -> None.
        let c = p("1", 1_700_000_000_000, 52.52, 13.405, 50);
        let d = p("1", 1_700_000_010_000, 52.521, 13.406, 50);
        assert!(maf_fuel_liters(&[c, d]).is_none());
        // MAF present but engine off (rpm 0) -> skipped.
        let e = can_pos(
            "1",
            1_700_000_000_000,
            52.52,
            13.405,
            0,
            snap(Some(0), Some(120), false, false, serde_json::json!({})),
        );
        let f = can_pos(
            "1",
            1_700_000_010_000,
            52.52,
            13.405,
            0,
            snap(Some(0), Some(120), false, false, serde_json::json!({})),
        );
        assert!(maf_fuel_liters(&[e, f]).is_none());
        // Cranking (rpm 200, below RPM_RUNNING) -> skipped.
        let e2 = can_pos(
            "1",
            1_700_000_000_000,
            52.52,
            13.405,
            0,
            snap(Some(200), Some(120), false, false, serde_json::json!({})),
        );
        let f2 = can_pos(
            "1",
            1_700_000_010_000,
            52.52,
            13.405,
            0,
            snap(Some(200), Some(120), false, false, serde_json::json!({})),
        );
        assert!(maf_fuel_liters(&[e2, f2]).is_none());
        // Over-gap intervals are skipped entirely.
        let g = can_pos(
            "1",
            1_700_000_000_000,
            52.52,
            13.405,
            0,
            snap(Some(1500), Some(100), false, false, serde_json::json!({})),
        );
        let h = can_pos(
            "1",
            1_700_000_700_000,
            52.52,
            13.405,
            0,
            snap(Some(1500), Some(100), false, false, serde_json::json!({})),
        );
        assert!(maf_fuel_liters(&[g, h]).is_none());
    }

    #[test]
    fn maf_long_interval_is_clamped() {
        // 300 s at maf=200 with the engine on: only 15 s may count.
        // 200*15/15447.5 = 0.1942 L (vs 3.8845 L unclamped).
        let a = can_pos(
            "1",
            1_700_000_000_000,
            52.52,
            13.405,
            0,
            snap(Some(850), Some(200), false, false, serde_json::json!({})),
        );
        let b = can_pos(
            "1",
            1_700_000_300_000,
            52.52,
            13.405,
            0,
            snap(Some(850), Some(200), false, false, serde_json::json!({})),
        );
        let l = maf_fuel_liters(&[a, b]).unwrap();
        assert!((l - 200.0 * 15.0 / (18.5 * 835.0)).abs() < 1e-9, "got {}", l);
    }

    #[test]
    fn idle_requires_running_engine_when_rpm_present() {
        let imei = "1";
        let base = 1_700_000_000_000u64;
        // 16 min stationary, engine off (rpm 0): not idle.
        let mut pts = vec![];
        for i in 0..17 {
            pts.push(can_pos(
                imei,
                base + i * 60_000,
                52.52,
                13.405,
                0,
                snap(Some(0), None, false, false, serde_json::json!({})),
            ));
        }
        assert!(detect_idle(&pts, 900).is_empty());
        // Same stretch, engine idling (rpm 850): idle.
        let mut pts2 = vec![];
        for i in 0..17 {
            pts2.push(can_pos(
                imei,
                base + i * 60_000,
                52.52,
                13.405,
                0,
                snap(Some(850), None, false, false, serde_json::json!({})),
            ));
        }
        let idle = detect_idle(&pts2, 900);
        assert_eq!(idle.len(), 1);
        assert!(idle[0].duration_secs >= 900);
        // No RPM coverage at all: legacy GPS-only fallback still idles.
        let mut pts3 = vec![];
        for i in 0..17 {
            pts3.push(p(imei, base + i * 60_000, 52.52, 13.405, 0));
        }
        assert_eq!(detect_idle(&pts3, 900).len(), 1);
    }

    #[test]
    fn can_trip_stats_aggregates() {
        let base = 1_700_000_000_000u64;
        let a = can_pos(
            "1",
            base,
            52.52,
            13.405,
            60,
            snap(Some(1500), Some(120), true, false, serde_json::json!({"coolant_c": 80, "rail_bar": 300})),
        );
        let b = can_pos(
            "1",
            base + 60_000,
            52.53,
            13.415,
            40,
            snap(Some(3000), Some(120), false, true, serde_json::json!({"coolant_c": 90, "rail_bar": 1400})),
        );
        let c = can_pos(
            "1",
            base + 62_000,
            52.531,
            13.416,
            20,
            snap(Some(3000), Some(120), false, true, serde_json::json!({"coolant_c": 90, "rail_bar": 1400})),
        );
        let s = can_trip_stats(&[a, b, c]);
        assert_eq!(s.max_rpm, Some(3000));
        assert!((s.avg_rpm.unwrap() - 2500.0).abs() < 1e-9);
        assert_eq!(s.max_coolant_c, Some(90));
        assert_eq!(s.max_rail_bar, Some(1400));
        assert!(s.est_fuel_l.unwrap() > 0.0);
        assert!(s.eco_pct.unwrap() > 0.0 && s.eco_pct.unwrap() < 100.0);
        // 60 -> 40 km/h in 60 s is not abrupt; 40 -> 20 in 2 s with brake is.
        assert_eq!(s.hard_brakes, 1);
        // No CAN at all degrades to None/0.
        let d = p("1", base, 52.52, 13.405, 50);
        let e = p("1", base + 60_000, 52.53, 13.415, 50);
        let s2 = can_trip_stats(&[d, e]);
        assert!(s2.est_fuel_l.is_none());
        assert!(s2.avg_rpm.is_none());
        assert_eq!(s2.hard_brakes, 0);
    }

    #[test]
    fn engine_off_trip_reports_no_rpm_no_fuel_no_rail() {
        // Trips 23/24 in production: key-on/engine-off (rpm 0, rail 57).
        let base = 1_700_000_000_000u64;
        let a = can_pos(
            "1",
            base,
            52.52,
            13.405,
            0,
            snap(Some(0), Some(120), false, false, serde_json::json!({"coolant_c": 65, "rail_bar": 57})),
        );
        let b = can_pos(
            "1",
            base + 60_000,
            52.521,
            13.406,
            0,
            snap(Some(0), Some(120), false, false, serde_json::json!({"coolant_c": 65, "rail_bar": 57})),
        );
        let s = can_trip_stats(&[a, b]);
        assert!(s.avg_rpm.is_none());
        assert!(s.max_rpm.is_none());
        assert!(s.est_fuel_l.is_none());
        // Residual rail with engine off must not be reported.
        assert!(s.max_rail_bar.is_none());
        // Coolant is still a valid temperature reading.
        assert_eq!(s.max_coolant_c, Some(65));
    }

    #[test]
    fn hard_brake_fires_on_sparse_gps_with_brake() {
        // 20 km/h drop over 25 s with footbrake: sparse Teltonika sampling
        // must still count (old 5 s window never fired -> always 0).
        let base = 1_700_000_000_000u64;
        let a = can_pos(
            "1",
            base,
            52.52,
            13.405,
            60,
            snap(Some(1500), None, false, true, serde_json::json!({})),
        );
        let b = can_pos(
            "1",
            base + 25_000,
            52.521,
            13.406,
            40,
            snap(Some(1500), None, false, true, serde_json::json!({})),
        );
        assert_eq!(count_hard_brakes(&[a, b]), 1);
        // Same drop without brake -> no event.
        let c = can_pos(
            "1",
            base,
            52.52,
            13.405,
            60,
            snap(Some(1500), None, false, false, serde_json::json!({})),
        );
        let d = can_pos(
            "1",
            base + 25_000,
            52.521,
            13.406,
            40,
            snap(Some(1500), None, false, false, serde_json::json!({})),
        );
        assert_eq!(count_hard_brakes(&[c, d]), 0);
    }

    #[test]
    fn can_coverage_bands_and_safety() {
        let base = 1_700_000_000_000u64;
        // 60 s at 1000 rpm (eco), 60 s at 2000, 60 s at 3000, then 4000.
        let rpms = [1000u16, 2000, 3000, 4000];
        let mut pts = vec![];
        for (i, r) in rpms.iter().enumerate() {
            let eco = *r == 1000;
            pts.push(can_pos(
                "1",
                base + i as u64 * 60_000,
                52.52 + i as f64 * 0.001,
                13.405,
                50,
                snap(Some(*r), None, eco, false, serde_json::json!({"spd_can": 50.0, "belts": {"drv": true, "pas": false}})),
            ));
        }
        // Door open + moving on the last point only.
        pts.push(can_pos(
            "1",
            base + 240_000,
            52.524,
            13.405,
            50,
            snap(Some(4000), None, false, false, serde_json::json!({"spd_can": 50.0, "doors": {"drv": true, "pas": false, "slider": false, "rear": false}})),
        ));
        let cov = can_coverage(&pts);
        assert_eq!(cov.points, 5);
        assert_eq!(cov.can_points, 5);
        assert!((cov.coverage_pct - 100.0).abs() < 1e-9);
        // dt-weighted: 60 s per band over 240 s of intervals.
        assert!((cov.bands.lt1500_pct - 25.0).abs() < 1e-9);
        assert!((cov.bands.b1500_2500_pct - 25.0).abs() < 1e-9);
        assert!((cov.bands.b2500_3500_pct - 25.0).abs() < 1e-9);
        assert!((cov.bands.gt3500_pct - 25.0).abs() < 1e-9);
        // ECO on first interval only: 60/240.
        assert!((cov.eco_pct.unwrap() - 25.0).abs() < 1e-9);
        // Belts open at 50 km/h CAN speed across 4 intervals -> distance > 0.
        assert!(cov.unbuckled_km > 0.0);
        // Door opens while moving once.
        assert_eq!(cov.door_ajar_alerts, 1);
        // Pure GPS input: zeros, no CAN fields.
        let g = vec![
            p("1", base, 52.52, 13.405, 50),
            p("1", base + 60_000, 52.53, 13.415, 50),
        ];
        let cov2 = can_coverage(&g);
        assert!((cov2.coverage_pct).abs() < 1e-9);
        assert!(cov2.eco_pct.is_none());
        assert_eq!(cov2.hard_brakes, 0);
        assert_eq!(cov2.door_ajar_alerts, 0);
    }

    #[test]
    fn summary_carries_can_fields() {
        let base = 1_700_000_000_000u64;
        let mut b = can_pos(
            "1",
            base + 60_000,
            52.521,
            13.406,
            60,
            snap(Some(2500), Some(120), false, false, serde_json::json!({"coolant_c": 90, "rail_bar": 1400, "map_kpa": 180, "batt_mv": 14200})),
        );
        b.vehicle_battery_mv = Some(13800);
        // Point a has no battery reading at all; give it an AVL-only value
        // so min exercises the AVL fallback and max the CAN value.
        let mut a = can_pos(
            "1",
            base,
            52.52,
            13.405,
            0,
            snap(Some(800), Some(120), false, false, serde_json::json!({"coolant_c": 85, "rail_bar": 900, "map_kpa": 120})),
        );
        a.vehicle_battery_mv = Some(13500);
        let s = summarize("1", &[a, b], None, None, 80, DEFAULT_IDLE_SECS);
        assert_eq!(s.max_rpm, Some(2500));
        assert!((s.avg_rpm.unwrap() - 1650.0).abs() < 1e-9);
        assert_eq!(s.max_coolant_c, Some(90));
        assert_eq!(s.max_rail_bar, Some(1400));
        assert_eq!(s.peak_map_kpa, Some(180));
        assert_eq!(s.batt_min_mv, Some(13500));
        assert_eq!(s.batt_max_mv, Some(14200));
        assert_eq!(s.rpm_points, 2);
        assert!(s.fuel_maf_l.unwrap() > 0.0);
        assert!(s.fuel_maf_per100km.unwrap() > 0.0);
        // No CAN -> all None, legacy fields intact.
        let c = p("1", base, 52.52, 13.405, 0);
        let d = p("1", base + 60_000, 52.521, 13.406, 60);
        let s2 = summarize("1", &[c, d], None, None, 80, DEFAULT_IDLE_SECS);
        assert!(s2.max_rpm.is_none());
        assert!(s2.fuel_maf_l.is_none());
        assert_eq!(s2.rpm_points, 0);
        assert_eq!(s2.max_speed_kmh, 60);
    }

    #[test]
    fn summary_prefers_can_odometer() {
        let base = 1_700_000_000_000u64;
        // Both sources present: CAN wins (10.5 km, not the AVL 8.0 km).
        let mut a = p("1", base, 52.52, 13.405, 50);
        a.odometer_m = Some(100_000_000);
        a.odo_can_km = Some(142_700.0);
        let mut b = p("1", base + 600_000, 52.53, 13.415, 55);
        b.odometer_m = Some(100_008_000);
        b.odo_can_km = Some(142_710.5);
        let s = summarize("1", &[a, b], None, None, 80, DEFAULT_IDLE_SECS);
        assert!((s.odometer_km.unwrap() - 10.5).abs() < 1e-9);
        // CAN absent: AVL fallback (8.0 km).
        let mut c = p("1", base, 52.52, 13.405, 50);
        c.odometer_m = Some(100_000_000);
        let mut d = p("1", base + 600_000, 52.53, 13.415, 55);
        d.odometer_m = Some(100_008_000);
        let s2 = summarize("1", &[c, d], None, None, 80, DEFAULT_IDLE_SECS);
        assert!((s2.odometer_km.unwrap() - 8.0).abs() < 1e-9);
        // Neither source: None.
        let s3 = summarize(
            "1",
            &[
                p("1", base, 52.52, 13.405, 50),
                p("1", base + 600_000, 52.53, 13.415, 55),
            ],
            None,
            None,
            80,
            DEFAULT_IDLE_SECS,
        );
        assert!(s3.odometer_km.is_none());
    }

    #[test]
    fn summary_ignores_stale_can_odo() {
        let base = 1_700_000_000_000u64;
        // Frozen mid-trip CAN (same value, flagged stale) must not shrink
        // the delta: AVL fallback (2.0 km) wins over the stale CAN pair.
        let mut a = p("1", base, 52.52, 13.405, 50);
        a.odometer_m = Some(100_000_000);
        a.odo_can_km = Some(142_700.0);
        a.can_stale = Some(true);
        let mut b = p("1", base + 600_000, 52.53, 13.415, 55);
        b.odometer_m = Some(100_002_000);
        b.odo_can_km = Some(142_700.0);
        b.can_stale = Some(true);
        let s = summarize("1", &[a, b], None, None, 80, DEFAULT_IDLE_SECS);
        assert!((s.odometer_km.unwrap() - 2.0).abs() < 1e-9);
    }

    #[test]
    fn battery_outliers_are_clamped() {
        let base = 1_700_000_000_000u64;
        // Cranking dropout 2.9 V and over-voltage spike: both excluded.
        let mut pts = vec![];
        for (i, mv) in [2900i64, 13800, 14200, 17000].iter().enumerate() {
            let mut q = can_pos(
                "1",
                base + i as u64 * 60_000,
                52.52,
                13.405,
                0,
                snap(Some(800), None, false, false, serde_json::json!({"batt_mv": *mv})),
            );
            q.vehicle_battery_mv = None;
            pts.push(q);
        }
        let s = summarize("1", &pts, None, None, 80, DEFAULT_IDLE_SECS);
        assert_eq!(s.batt_min_mv, Some(13800));
        assert_eq!(s.batt_max_mv, Some(14200));
        // All readings invalid -> None, not a skewed value.
        let bad: Vec<Position> = [2900i64, 17000]
            .iter()
            .enumerate()
            .map(|(i, mv)| {
                can_pos(
                    "1",
                    base + i as u64 * 60_000,
                    52.52,
                    13.405,
                    0,
                    snap(Some(800), None, false, false, serde_json::json!({"batt_mv": *mv})),
                )
            })
            .collect();
        let s2 = summarize("1", &bad, None, None, 80, DEFAULT_IDLE_SECS);
        assert!(s2.batt_min_mv.is_none());
        assert!(s2.batt_max_mv.is_none());
    }

    #[test]
    fn idle_verified_flag_tracks_rpm_evidence() {
        let base = 1_700_000_000_000u64;
        // 16 min stationary with running engine: verified.
        let mut pts = vec![];
        for i in 0..17 {
            pts.push(can_pos(
                "1",
                base + i * 60_000,
                52.52,
                13.405,
                0,
                snap(Some(900), None, false, false, serde_json::json!({})),
            ));
        }
        let s = summarize("1", &pts, None, None, 80, 900);
        assert_eq!(s.idle_count, 1);
        assert!(s.idle_rpm_points > 0);
        // Same stretch, no RPM anywhere: counted (legacy) but not verified.
        let mut legacy = vec![];
        for i in 0..17 {
            legacy.push(p("1", base + i * 60_000, 52.52, 13.405, 0));
        }
        let s2 = summarize("1", &legacy, None, None, 80, 900);
        assert_eq!(s2.idle_count, 1);
        assert_eq!(s2.idle_rpm_points, 0);
    }
}
