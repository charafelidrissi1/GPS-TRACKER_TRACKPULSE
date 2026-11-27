# TrackPulse — GPS Tracker Platform

A small, self-hosted GPS tracking platform written in Rust. It speaks the
Teltonika AVL protocol (Codec 8), stores positions in SQLite, and serves a live
fleet dashboard over HTTP and WebSocket. Maps use Google Maps — an API key
from Google Cloud Console is pasted once in Settings → Maps (see
`docs/MAPS.md`).

## Features

- **Teltonika TCP server** — IMEI login, Codec 8 **and Codec 8 Extended** AVL parsing, data ACKs, IO
  telemetry (odometer, fuel level, battery/vehicle voltage, GSM signal, incl. IDs above 255).
- **Live dashboard** — Google Maps, smooth marker updates,
  online/offline indicators, follow mode, device detail panel, activity feed
  (incl. idle alerts), speeding-heatmap toggle, and toast notifications.
- **Fleet Reports** — Trips, Stops, Speeding, Idle, Heatmap, Daily, Fleet,
  and GPS Data tabs with Traccar-style telemetry, range filters, and
  one-click CSV export.
- **Fleet reports** — automatic trip detection, stop detection (≥5 min),
  speeding runs, idle periods, speeding heatmap, daily rollups, per-device
  summary (distance, driving/stopped time, avg/max speed, overspeed count,
  idle count, fuel used), fleet comparison, and one-click CSV export.
- **Route replay** — animated playback with play/pause, point stepping,
  timeline scrubbing, 0.5×–64× speed, follow mode, and keyboard shortcuts.
- **Trip history** — draw a device's route on Google Maps for any time range.
- **Geofences** — draw polygons on Google Maps and receive enter/exit events.
- **Events** — overspeed, idle / idle-end, geofence breaches,
  online/offline, persisted to SQLite and broadcast over WebSocket.
- **Accounts and roles** — real login with Argon2-hashed passwords, HTTP-only
  sessions, first-run admin setup, and `admin` / `viewer` roles. Viewers get
  read-only access to dashboards and reports.
- **Per-user devices** — admins assign devices to viewers (Users → Manage);
  viewers only see their own devices everywhere: dashboard, reports, events,
  stats, and the live WebSocket stream. New devices must be assigned
  explicitly; admins always see everything.
- **Settings** — admin-configurable platform name, Google Maps API key,
  overspeed threshold, idle threshold (5–180 min), and online timeout,
  applied to live tracker packets without a restart (maps need a page reload).
- **Device registry** — admins pre-register a tracker's 15-digit IMEI with a
  vehicle name, rename it later, or delete the device with its positions and
  events. Names are shown across the dashboard, reports, replay, trip history,
  and event log.
- **Brand logo** — pin mark in the fixed glass top bar on every page; clicking it
  returns to the homepage, and shows in the browser tab. To rebrand, replace one file: `src/api/logo.svg`.

## Quick start

```bash
cargo build --release
./target/release/gps-tracker
```
Then open <http://localhost:8080/setup> to create the first administrator
account. There are no default credentials. After setup, sign in at
<http://localhost:8080/login>.

| Service | Address |
| --- | --- |
| HTTP API + dashboard | `0.0.0.0:8080` |
| WebSocket live stream | `ws://localhost:8080/ws` |
| Teltonika TCP listener | `0.0.0.0:8082` |

The SQLite database (`gps-tracker.db`) is created automatically on first run.
Point a Teltonika tracker (or the mock client) at TCP port `8082`.

### Native Android app

`android/` holds a native Kotlin + Jetpack Compose client with all features:
live map + WebSocket stream, reports + CSV export, route replay, trip
history, geofences, events, devices, users, and settings. See
[`android/README.md`](android/README.md). Build with
`cd android && ./gradlew assembleDebug` (needs JDK 17 + Android SDK).

### Configuration

Environment variables override the defaults (useful for tests and multiple
instances):

| Variable | Default | Description |
| --- | --- | --- |
| `GPS_TRACKER_DB` | `gps-tracker.db` | SQLite database path |
| `GPS_TRACKER_HTTP_ADDR` | `0.0.0.0:8080` | HTTP + WebSocket bind address |
| `GPS_TRACKER_TCP_ADDR` | `0.0.0.0:8082` | Teltonika TCP bind address |

## Authentication

- The first visit to any page redirects to `/setup` until an admin exists.
- Passwords are hashed with Argon2; sessions are stored in SQLite and sent as
  an HttpOnly, SameSite=Lax `tp_session` cookie (7-day expiry).
- `admin` accounts manage users and settings; `viewer` accounts have read-only
  access to dashboards, reports, replay, trips, geofences, and events.
- All pages, API routes, and the WebSocket require a valid session (except the
  login/setup flow and public branding).
- Users can change their own password from the user menu. Admins can create,
  disable, delete, re-role, and reset passwords for other users. The last
  active admin cannot be disabled, demoted, or deleted.

## HTTP API

| Method | Path | Description |
| --- | --- | --- |
| GET | `/setup` | First-run admin setup page |
| GET | `/login` | Sign-in page |
| POST | `/api/auth/setup` | Create the first admin (`{username, password}`) |
| POST | `/api/auth/login` | Sign in (`{username, password}`) |
| POST | `/api/auth/logout` | Sign out |
| GET | `/api/auth/me` | Current user |
| GET | `/api/auth/status` | Setup/authentication status |
| POST | `/api/auth/password` | Change own password (`{current_password, new_password}`) |
| GET | `/map` | Live fleet dashboard |
| GET | `/reports` | Fleet reports: trips, stops, speeding, idle, heatmap, daily, fleet, GPS Data + CSV |
| GET | `/replay` | Route replay |
| GET | `/tracks` | Trip history |
| GET | `/geofences` | Geofence editor |
| GET | `/events` | Event log |
| GET | `/devices` | Device registry (admin only) |
| GET | `/users` | User management (admin only) |
| GET | `/settings` | Platform settings (admin only) |
| GET | `/api/devices` | Visible devices (assigned only for viewers) with online status and latest position |
| POST | `/api/devices` | Pre-register a device (`{imei, name}`, admin only) |
| PATCH | `/api/devices/{imei}` | Rename a device (`{name}`, admin only) |
| DELETE | `/api/devices/{imei}` | Delete a device with its positions and events (admin only) |
| GET | `/api/stats` | Aggregate platform statistics |
| GET | `/api/positions?imei=X&limit=N` | Latest positions |
| GET | `/api/tracks?imei=X&from=&to=&limit=N` | Track trace (epoch ms, `&format=csv` for export) |
| GET | `/api/reports/summary?imei=X&from=&to=` | Trip summary: distance, driving/stopped, trips/stops, speeding, idle, fuel |
| GET | `/api/reports/trips?imei=X&from=&to=` | Detected trips (movement between stops/gaps) |
| GET | `/api/reports/stops?imei=X&from=&to=` | Detected stops ≥5 min with avg position |
| GET | `/api/reports/speeding?imei=X&from=&to=` | Continuous overspeed runs over the limit |
| GET | `/api/reports/idle?imei=X&from=&to=` | Idle periods ≥ idle threshold (`&idle_minutes=`) |
| GET | `/api/reports/heatmap?imei=&from=&to=&kind=&grid=` | Speeding/all hotspots (`kind=speeding|all`) |
| GET | `/api/reports/daily?imei=X&from=&to=` | Per-day rollup |
| GET | `/api/reports/fleet?from=&to=` | All-devices comparison (most-driven first) |
| GET | `/api/geofences` | List geofences |
| POST | `/api/geofences` | Create geofence (`{name, geojson}`) |
| DELETE | `/api/geofences/{id}` | Delete geofence |
| GET | `/api/events?imei=X&limit=N` | Event log |
| GET | `/api/users` | List users (admin only) |
| POST | `/api/users` | Create user (`{username, password, role}`) |
| PATCH | `/api/users/{id}` | Update role/active/password (admin only) |
| DELETE | `/api/users/{id}` | Delete user (admin only) |
| GET | `/api/users/{id}/devices` | Assigned IMEIs (admin only) |
| POST | `/api/users/{id}/devices` | Assign device (`{imei}`, admin only) |
| DELETE | `/api/users/{id}/devices/{imei}` | Unassign device (admin only) |
| GET | `/api/settings` | Read settings (admin only) |
| POST | `/api/settings` | Update settings (admin only) |
| GET | `/api/settings/public` | Public branding (`platform_name`) |
| GET | `/ws` | Authenticated position/event stream (viewers: assigned devices only) |

## Teltonika protocol

- Tracker sends its IMEI as ASCII; the server replies with `0x01` (accepted)
  or `0x00` (rejected).
- AVL packets use Codec 8 (`0x08`) or Codec 8 Extended (`0x8E`), with CRC-16/CCITT-FALSE.
- Codec 8 Extended carries 2-byte IO IDs/counts (IDs above 255 supported).
- The parser handles the N1/N2/N4/N8 IO element groups.
- Trackers with a non-validating CRC are still ingested via a strict
  structural fallback (Codec 8 Extended only): no GPS length byte, optional
  N1 pad, optional 2-byte zero record suffix, and a 1-byte record-count
  trailer must all validate, otherwise the packet is rejected.
- Each valid data packet is acknowledged with `0x01`.

Relevant AVL IO IDs:

| ID | Meaning | Unit |
| --- | --- | --- |
| 16 | Total odometer | m |
| 21 | GSM signal | 1–5 |
| 66 | External / vehicle voltage | mV |
| 67 | Internal battery voltage | mV |
| 201/210 | Fuel level | device units |

## Development

```bash
cargo test          # protocol, storage, geofence, reports, users/sessions/settings tests
cargo build --release
```

Source layout:

```
src/
  main.rs          wiring and startup
  protocol/        Teltonika Codec 8 parser/encoder + CRC16
  server/          Tokio TCP tracker server
  storage/         SQLite storage and queries
  reports/         trip/stop/daily/summary engine (pure functions + tests)
  api/             Axum routes + embedded HTML pages
    reports.rs     /api/reports/* JSON + CSV handlers
  ws.rs            WebSocket broadcast
  geo.rs           point-in-polygon geofence checks
docs/
  REPORTS.md       reporting rules, API, and CSV examples
  MAPS.md          Google Maps API key setup
CHANGELOG.md       release history
```

## Notes

- The database and build output are intentionally ignored by git.
- Overspeed threshold, idle threshold, online timeout, and platform name are
  managed in the Settings page and stored in SQLite; the defaults are 80 km/h,
  15 min idle, 5 minutes online, and `TrackPulse`.
- Bind addresses and the database path can be overridden with the environment
  variables listed above.
- Reporting rules and CSV examples: see `docs/REPORTS.md`.
- Google Maps key setup: see `docs/MAPS.md`.
- Release history: see `CHANGELOG.md`. Current version: `0.7.10`
  (`Cargo.toml`).
