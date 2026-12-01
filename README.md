# TrackPulse — GPS Tracker Platform

A small, self-hosted GPS tracking platform written in Rust. It speaks the
Teltonika AVL protocol (Codec 8 + Codec 8 Extended), stores positions in
SQLite, and serves a live fleet dashboard over HTTP and WebSocket.

Maps work out of the box with **free OpenStreetMap (no key, no billing)**,
with an optional switch to **Google Maps** in Settings → Maps (see
`docs/MAPS.md`).

## Features

- **Teltonika TCP server** — IMEI login, Codec 8 **and Codec 8 Extended** AVL
  parsing, data ACKs, IO telemetry (odometer, fuel, battery/vehicle voltage,
  GSM signal, incl. IDs above 255).
- **Live dashboard** — OSM/Leaflet by default (Esri satellite toggle) or
  Google Maps, smooth marker animation, navigation-cursor markers that rotate
  with GPS heading, online/offline indicators, follow mode, device detail
  panel, activity feed (incl. idle alerts), speeding-heatmap toggle, toasts.
- **Fleet Reports** — Trips, Stops, Speeding, Idle, Heatmap, Daily, Fleet and
  GPS Data tabs with Traccar-style telemetry, range filters, deep-linkable
  tabs (`/reports?tab=gps|trips|...`) and one-click CSV export.
- **Route replay** — animated playback with play/pause, point stepping,
  timeline scrubbing, 0.5×–64× speed, follow mode, keyboard shortcuts
  (`Space`, `←`/`→`).
- **Trip history** — draw a device's route for any time range, click points
  for details.
- **Per-user geofences** — each user draws their own polygons and receives
  enter/exit events for them (viewers see only zones they created, admins see
  every zone with its owner).
- **Events** — overspeed, idle / idle-end, geofence breaches,
  online/offline, persisted to SQLite and broadcast over WebSocket.
- **Themes** — Light / Dark / Ocean / Auto (follows OS). Admin default in
  Settings → Appearance, per-browser override in the user menu. Maps follow
  the theme (dark map styling / dark-filtered OSM tiles).
- **Accounts and roles** — real login with Argon2-hashed passwords, HTTP-only
  sessions, first-run admin setup, `admin` / `viewer` roles (viewers are
  read-only).
- **Per-user devices** — admins assign devices to viewers (Users → Manage);
  viewers only see assigned devices everywhere: dashboard, reports, events,
  stats, WebSocket. Admins see everything.
- **Settings** — platform name, appearance, map provider (`osm`/`google`) +
  Google Maps API key, overspeed threshold, idle threshold (5–180 min),
  online timeout — applied live (maps need a page reload).
- **Device registry** — pre-register a 15-digit IMEI with a vehicle name,
  rename later, or delete the device with its positions and events. Names show
  everywhere: dashboard, reports, replay, trips, events.
- **Brand logo** — pin mark in the fixed glass top bar on every page; click
  returns home, also used as favicon. Rebrand by replacing
  `src/api/logo.svg`.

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
Point a Teltonika tracker at TCP port `8082`.

### Maps (no key required)

- Default provider is `osm`: free OSM tiles + Esri satellite toggle, zero
  setup. Just open `/map`.
- To use Google instead: create a Maps JavaScript API key (see
  `docs/MAPS.md`), then as admin open **Settings → Maps**, select
  `google`, paste the key, save, reload the map page.

### Native Android app

`android/` holds a native Kotlin + Jetpack Compose client covering every
server feature: live map + WebSocket, reports + CSV, replay, trips,
geofences, events, devices, users, settings. See
[`android/README.md`](android/README.md). Build with
`cd android && ./gradlew assembleDebug` (needs JDK 17 + Android SDK).

### Configuration

Environment variables override the defaults:

| Variable | Default | Description |
| --- | --- | --- |
| `GPS_TRACKER_DB` | `gps-tracker.db` | SQLite database path |
| `GPS_TRACKER_HTTP_ADDR` | `0.0.0.0:8080` | HTTP + WebSocket bind address |
| `GPS_TRACKER_TCP_ADDR` | `0.0.0.0:8082` | Teltonika TCP bind address |
| `GPS_TRACKER_TRAKZEE` | _(unset)_ | Set to `1` to enable the Trakzee app compatibility shim (`POST /mobileservice`, see `docs/TRAKZEE.md`) |
| `GPS_TRACKER_TRAKZEE_URL` | `http://192.168.1.80:8080/` | Base URL the shim advertises to the Trakzee app in its login reply (`SERVERURL`), so the app (re)points itself at this server |

## Authentication

- First visit to any page redirects to `/setup` until an admin exists.
- Passwords are Argon2-hashed; sessions live in SQLite and travel as an
  HttpOnly, SameSite=Lax `tp_session` cookie (7-day expiry).
- `admin` manages users/settings; `viewer` is read-only.
- All pages, API routes and the WebSocket require a session (except
  login/setup plus public branding/assets).
- Users change their own password from the user menu. Admins can create,
  disable, delete, re-role and reset passwords. The last active admin cannot
  be disabled, demoted or deleted.

## HTTP API

| Method | Path | Description |
| --- | --- | --- |
| GET | `/setup` | First-run admin setup page |
| GET | `/login` | Sign-in page |
| POST | `/api/auth/setup` | Create first admin (`{username, password}`) |
| POST | `/api/auth/login` | Sign in (`{username, password}`) |
| POST | `/api/auth/logout` | Sign out |
| GET | `/api/auth/me` | Current user |
| GET | `/api/auth/status` | Setup/auth status |
| POST | `/api/auth/password` | Change own password |
| GET | `/map` | Live fleet dashboard |
| GET | `/reports` | Fleet reports + CSV |
| GET | `/replay` | Route replay |
| GET | `/tracks` | Trip history |
| GET | `/geofences` | Geofence editor |
| GET | `/events` | Event log |
| GET | `/devices` | Device registry (admin) |
| GET | `/users` | User management (admin) |
| GET | `/settings` | Platform settings (admin) |
| GET | `/api/devices` | Visible devices (viewers: assigned only) with online status + latest position |
| POST | `/api/devices` | Pre-register device (`{imei, name}`, admin) |
| PATCH | `/api/devices/{imei}` | Rename device (admin) |
| DELETE | `/api/devices/{imei}` | Delete device + history (admin) |
| GET | `/api/stats` | Aggregate stats |
| GET | `/api/positions?imei=X&limit=N` | Latest positions |
| GET | `/api/tracks?imei=X&from=&to=&limit=N` | Trace (epoch ms, `&format=csv` for export) |
| GET | `/api/reports/summary?imei=X&from=&to=` | Distance, driving/stopped, trips/stops, speeding, idle, fuel |
| GET | `/api/reports/trips?imei=X&from=&to=` | Trips between stops/gaps |
| GET | `/api/reports/stops?imei=X&from=&to=` | Stops ≥5 min |
| GET | `/api/reports/speeding?imei=X&from=&to=` | Overspeed runs |
| GET | `/api/reports/idle?imei=X&from=&to=` | Idle periods (`&idle_minutes=`) |
| GET | `/api/reports/heatmap?from=&to=&kind=&grid=` | Hotspots (`kind=speeding\|all`) |
| GET | `/api/reports/daily?imei=X&from=&to=` | Per-day rollup |
| GET | `/api/reports/fleet?from=&to=` | All-devices comparison |
| GET | `/api/geofences` | List own geofences (admin: all, with owner) |
| POST | `/api/geofences` | Create owned geofence (`{name, geojson}`) |
| PUT | `/api/geofences/{id}` | Rename/reshape own geofence (admin: any) |
| DELETE | `/api/geofences/{id}` | Delete own geofence (admin: any) |
| GET | `/api/events?imei=X&limit=N` | Event log |
| GET | `/api/users` | List users (admin) |
| POST | `/api/users` | Create user (admin) |
| PATCH | `/api/users/{id}` | Update role/active/password (admin) |
| DELETE | `/api/users/{id}` | Delete user (admin) |
| GET | `/api/users/{id}/devices` | Assigned IMEIs (admin) |
| POST | `/api/users/{id}/devices` | Assign device (admin) |
| DELETE | `/api/users/{id}/devices/{imei}` | Unassign (admin) |
| GET | `/api/settings` | Read settings (admin) |
| POST | `/api/settings` | Update settings (admin) |
| GET | `/api/settings/public` | Public branding + theme + map provider (no auth) |
| GET | `/ws` | Live positions/events (viewers: assigned only) |

## Teltonika protocol

- Tracker sends IMEI as ASCII; server replies `0x01` (accepted) / `0x00`.
- AVL Codec 8 (`0x08`) and Codec 8 Extended (`0x8E`), CRC-16/CCITT-FALSE.
- Extended IO IDs/counts are 2 bytes (IDs >255 supported); N1/N2/N4/N8 groups.
- Structurally-sound non-CRC packets accepted via strict fallback (Codec 8
  Extended only), else rejected. Each valid packet is ACKed.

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
cargo test          # protocol, storage, geofence, reports, users/sessions/settings
cargo build --release
```

Source layout:

```
src/
  main.rs          wiring and startup
  protocol/        Teltonika Codec 8 parser/encoder + CRC16
  server/         Tokio TCP tracker server
  storage/        SQLite storage and queries
  reports/        trip/stop/daily/summary engine (pure functions + tests)
  api/            Axum routes + embedded HTML pages
    reports.rs    /api/reports/* JSON + CSV handlers
  ws.rs           WebSocket broadcast
  geo.rs          point-in-polygon geofence checks
docs/
  REPORTS.md      reporting rules, API, CSV examples
  MAPS.md         map provider + Google key setup
  RELAY.md        relay / tunnel notes
CHANGELOG.md      release history
```

## Notes

- DB and build output are git-ignored.
- Overspeed (default 80 km/h), idle (default 15 min), online timeout
  (default 5 min), platform name, theme and map provider live in Settings
  (SQLite); no restart needed except a page reload for maps/theme default.
- Reporting rules + CSV examples: `docs/REPORTS.md`.
- Maps: `docs/MAPS.md`.
- Releases: `CHANGELOG.md`. Current version: `0.9.0` (`Cargo.toml`).
