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

## Summary

`summarize()` over a range:

- `distance_km`: sum of valid haversine segments.
- `odometer_km`: last − first AVL 16, if the device reports it.
- `driving_secs` / `stopped_secs`: per-interval attribution, gaps ignored.
- `trips_count` / `stops_count`, `max_speed_kmh`, `avg_moving_speed_kmh`.
- `overspeed_count`: points with `speed > overspeed_threshold`
  (from Settings, default 80 km/h).
- `fuel_used_l`: first − last fuel level, if reported and non-negative.

## Daily

`daily()` groups positions by UTC date (`%Y-%m-%d`) and summarizes each day.

## Fleet

`/api/reports/fleet` runs `summarize()` per device and sorts most-driven
first. Devices with no points in range are included with zeros.

## API

All report endpoints require auth (session cookie). `from`/`to` are epoch
milliseconds. `limit` defaults to 5000, clamped to `1..=50000`.

| Endpoint | Example |
| --- | --- |
| `GET /api/reports/summary?imei=X&from=&to=` | single-device summary |
| `GET /api/reports/trips?imei=X&from=&to=` | `{"trips": [...]}` |
| `GET /api/reports/stops?imei=X&from=&to=` | `{"stops": [...]}` |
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

`/reports` tabs: Trips, Stops, Daily, Fleet, GPS Data.
Filters: device, from/to date, point limit. Export button downloads the
active tab as CSV. Fleet tab works with no device selected.
GPS tab shows the newest 2000 rows in-browser; export for the full set.
