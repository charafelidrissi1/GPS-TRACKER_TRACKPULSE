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

/// Detect idle periods: stationary runs lasting >= threshold_secs
/// (engine-on-but-not-moving; default 15 min from Settings).
pub fn detect_idle(positions: &[Position], threshold_secs: i64) -> Vec<IdlePeriod> {
    let th = threshold_secs.max(60);
    detect_stationary_with_threshold(positions, th)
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
        if dur < MIN_TRIP_DURATION_SECS && dist < MIN_TRIP_DISTANCE_KM {
            return;
        }
        if dist < MIN_TRIP_DISTANCE_KM && max_sp <= STOP_SPEED_KMH {
            return;
        }
        let avg = if dur > 0 { dist / (dur as f64 / 3600.0) } else { 0.0 };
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

    // Odometer delta when the device reports AVL 16.
    let mut odo_km: Option<f64> = None;
    let with_odo: Vec<&Position> = positions.iter().filter(|p| p.odometer_m.is_some()).collect();
    if with_odo.len() >= 2 {
        let first = with_odo.first().unwrap().odometer_m.unwrap() as f64;
        let last = with_odo.last().unwrap().odometer_m.unwrap() as f64;
        if last >= first {
            odo_km = Some((last - first) / 1000.0);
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
}
