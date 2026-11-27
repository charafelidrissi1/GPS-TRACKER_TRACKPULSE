# Fleet Reports

TrackPulse derives fleet reports from raw GPS positions stored in SQLite.
Engine: `src/reports/mod.rs`. API: `src/api/reports.rs`. UI: `/reports`
(`src/api/reports.html`).

## Concepts

Positions must be sorted ascending by `timestamp_ms` (the API does this via
`get_tracks`). All calculations ignore GPS jumps:

- Segment distance uses haversine. Segments with implied speed
  `> 300 km/h` or time gap `> 10 min` contribute `0 km`.
- `STOP_SPEED_KMH = 3`, `MIN_STOP_SECS = 300` (5 min),
  `GAP_SECS = 600` (10 min),
  `MIN_TRIP_DISTANCE_KM = 0.1`, `MIN_TRIP_DURATION_SECS = 60`.
- Idle default `DEFAULT_IDLE_SECS = 900` (15 min, configurable via
  Settings `idle_threshold_minutes` 5–180). Heatmap default
  `DEFAULT_HEAT_GRID_DEG = 0.01` (~1.1 km).

## Trips

`detect_trips()` = movement between stops/gaps.

1. Detect stops first.
2. Exclude stopped indexes from trips.
3. Split on gaps `> GAP_SECS`.
4. Drop segments shorter than `MIN_TRIP_DISTANCE_KM` with only stopped speeds.

Each trip: `start_ms/end_ms`, `duration_secs`, `distance_km`,
`avg_speed_kmh`, `max_speed_kmh`, start/end lat/lon, `points`.

## Stops

`detect_stops()` = runs of `speed <= 3 km/h` lasting `>= 5 min`.
Gaps `> 10 min` break a cluster. Output is the mean lat/lon,
`start_ms/end_ms`, `duration_secs`, `points`.

## Idle

`detect_idle(positions, threshold_secs)` = stationary runs lasting
`>= threshold_secs` (Settings value, default 900 s). Live alerts come from
`src/server/mod.rs` `check_idle()`: per-device stationary tracking,
`idle` event after the threshold, `idle_end` when movement resumes,
cleared on disconnect. Historical query: `GET /api/reports/idle`
(`&idle_minutes=` overrides Settings).

## Speeding

`detect_speeding_segments(positions, limit)` = continuous runs with
`speed > limit` (Settings `overspeed_kmh`, default 80), split on gaps.
`GET /api/reports/speeding` returns `{"segments": [...], "limit_kmh": N}`.
Summary adds `speeding_segments` count.

## Heatmap

`heatmap_cells(positions, grid_deg, only_speeding, limit)` grid-clusters
points into cells (`lat/lon` = mean, `count`, `max/avg speed`), most-active
first, capped at 500. `GET /api/reports/heatmap` accepts
`?imei=` (or all devices), `&kind=speeding|all`, `&grid=` (0.002–0.5).
The `/map` dashboard toggle loads last-7-days speeding hotspots; the
`/reports` Heatmap tab shows map + table.

## Summary

`summarize()` over a range:

- `distance_km`: sum of valid haversine segments.
- `odometer_km`: last − first AVL 16, if the device reports it.
- `driving_secs` / `stopped_secs`: per-interval attribution, gaps ignored.
- `trips_count` / `stops_count`, `max_speed_kmh`, `avg_moving_speed_kmh`.
- `overspeed_count`: points with `speed > overspeed_threshold`
  (from Settings, default 80 km/h).
- `fuel_used_l`: first − last fuel level, if reported and non-negative.
- `idle_count` / `idle_secs`: idle periods in range.
- `speeding_segments`: continuous overspeed runs.

## Daily

`daily()` groups positions by UTC date (`%Y-%m-%d`) and summarizes each day
(includes `idle_count`).

## Fleet

`/api/reports/fleet` runs `summarize()` per device and sorts most-driven
first. Devices with no points in range are included with zeros (includes
`idle_count`).

## API

All report endpoints require auth (session cookie). `from`/`to` are epoch
milliseconds. `limit` defaults to 5000, clamped to `1..=50000`.

| Endpoint | Example |
| --- | --- |
| `GET /api/reports/summary?imei=X&from=&to=` | single-device summary (+idle/speeding) |
| `GET /api/reports/trips?imei=X&from=&to=` | `{"trips": [...]}` |
| `GET /api/reports/stops?imei=X&from=&to=` | `{"stops": [...]}` |
| `GET /api/reports/speeding?imei=X&from=&to=` | `{"segments": [...], "limit_kmh": N}` |
| `GET /api/reports/idle?imei=X&from=&to=` | `{"idle": [...], "threshold_secs": N}` |
| `GET /api/reports/heatmap?imei=X&from=&to=&kind=&grid=` | `{"cells": [...], ...}` |
| `GET /api/reports/daily?imei=X&from=&to=` | `{"daily": [...]}` |
| `GET /api/reports/fleet?from=&to=` | `{"fleet": [...]}` |
| `GET /api/tracks?imei=X&from=&to=` | raw track (ascending) |

Append `&format=csv` to any of the above for CSV download:

```bash
curl -b cookies.txt \
  "http://localhost:8080/api/reports/trips?imei=356913032041875&from=1698796800000&to=1761609599000&format=csv" \
  -o trips.csv
```

## UI

`/reports` tabs: Trips, Stops, Speeding, Idle, Heatmap, Daily, Fleet,
GPS Data. Filters: device, from/to date, point limit. Export button
downloads the active tab as CSV. Fleet/Heatmap work with no device selected.
GPS tab shows the newest 2000 rows in-browser; export for the full set.
`/map` has a Speed heatmap toggle; `/events` shows `idle`/`idle_end` badges;
`/settings` edits the idle threshold.
