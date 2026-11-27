# Changelog

All notable changes are documented here. Dates are UTC.

## [0.3.0] - 2026-11-27

### Added

- Fleet reporting engine (`src/reports/`): trip detection, stop detection
  (>= 5 min), daily rollups, per-device summary, fleet comparison.
  Rules: stopped <= 3 km/h, gap split 10 min, GPS-jump guard 300 km/h.
- Report APIs with CSV export:
  `GET /api/reports/summary|trips|stops|daily|fleet` (`&format=csv`),
  plus CSV for `GET /api/tracks`.
- Rebuilt `/reports` UI: summary cards, Trips / Stops / Daily / Fleet /
  GPS Data tabs, range filters, per-tab CSV export.
- Docs: `docs/REPORTS.md`, README API table + source layout.

## [0.2.0] - 2026-11-26

- Device registry: pre-register IMEI + vehicle name, rename, delete with
  history. Names shown across dashboard, reports, replay, trips, events.
- Authentication, users, and platform settings (Argon2, sessions, roles).

## [0.1.0] - 2026-11-25

- Initial TrackPulse: Teltonika Codec 8 TCP server, SQLite storage,
  live Leaflet dashboard + WebSocket, GPS Data table, replay, trip history,
  geofences, events (overspeed / geofence / online-offline).
