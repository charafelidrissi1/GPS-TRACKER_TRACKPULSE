# Changelog

All notable changes are documented here. Dates are UTC.

## [0.9.0] - 2026-12-01

### Added

- Per-user geofences: `geofences.user_id` ownership, viewers list/create/edit
  only zones they created (`GET /api/geofences` is scoped, `POST` stamps the
  owner, `PUT`/`DELETE /api/geofences/{id}` return 403 for other users'
  zones). Admins see every zone with its owner `username` and may edit any.
  Detection stays global (enter/exit still fires against all zones) and trip
  place-names use the viewer's own zones. Legacy zones (NULL owner) stay
  admin-visible. Web list shows the owner badge; Android `Geofence` gains
  `user_id`/`username`. Deleting a user removes their zones.
- Trakzee app compatibility shim (`POST /mobileservice?method=X`, opt-in via
  `GPS_TRACKER_TRAKZEE=1`, see `docs/TRAKZEE.md`): the proprietary Trakzee
  Android app can log in (any credentials) and show TrackPulse devices, live
  positions, fleet counts and dashboard stats. Implements `doLogin`,
  `doLogout`, `getLiveTrackingData[V2]`, `getSingleVehicleLiveData`,
  `getUserVehicle`, `getTrakzeeObjectList`, `getVehiclesCurrentPossition`,
  `getDashboardLite`, `getAlertList`; anything else returns an honest
  empty success. Stateless and intentionally open (LAN-only). Protocol
  reverse-engineered from Trakzee 3.46.0 (`com.uffizio.trakzee`):
  uppercase `RESULT`/`MSG`/`DATA` envelope, `EnumVehicleStatus` vocabulary,
  cookie-jar sessions.

## [0.8.0] - 2026-11-27

### Added

- Free OpenStreetMap maps as an alternative to Google Maps, selectable in
  Settings → Maps (new default: no key, no billing, no quota). All web map
  pages (dashboard, replay, trip history, geofences, reports heatmap) run on
  Leaflet with OSM standard tiles, dark-mode filtered tiles, and an Esri
  satellite toggle — same nav-cursor markers, trails, heat circles,
  polygons, and tap-to-draw geofences. Google Maps stays available by
  switching the provider back (needs the API key as before).

## [0.7.10] - 2026-11-27

### Fixed

- Theme switching is now instant and atomic instead of cross-fading: on
  slower devices the per-element transitions could freeze mid-flight and
  read as flashing. Added `color-scheme` metadata so browsers with
  force-dark features stop fighting the site's own themes.

## [0.7.9] - 2026-11-27

### Fixed

- Theme switching no longer flashes white: the theme is applied in `<head>`
  before first paint (no more light-flash on load), every themed surface
  cross-fades together, and map canvases keep a dark backdrop while tiles
  reload on Dark / Ocean.

## [0.7.8] - 2026-11-27

### Added

- Platform themes: Light, Dark, Ocean, plus Auto (follows the visitor's
  OS setting). The admin default lives in Settings → Appearance and is
  served to every browser; each browser can override it from the user menu
  (stored locally). All pages, cards, tables, inputs, modals and Google
  Maps (dark map styling) follow the theme with smooth transitions, and
  online dots gently pulse. The Android app follows the same idea with a
  System / Light / Dark picker in its Settings screen.

## [0.7.7] - 2026-11-27

### Changed

- Vehicle markers on all web maps (dashboard, replay, trip history) are now
  a navigation cursor that rotates with the GPS heading: teal when online,
  grey when offline, amber when selected.

## [0.7.6] - 2026-11-27

### Fixed

- Store every record of a multi-record AVL packet instead of only the last
  one, and ACK the tracker with the record count. Batches (e.g. 19 records
  per packet) previously collapsed to a single point, leaving sparse
  straight-line tracks in replay and trip history. New tracks are now dense
  and follow the road; previously recorded history stays as-is.

## [0.7.5] - 2026-11-27

### Fixed

- Dashboard device search no longer triggers the browser's username/password
  autofill (the change-password modal's password fields made Chrome pair the
  search box as a login username). The input is now `type="search"` with
  autofill disabled and stays `readonly` until focused.

## [0.7.4] - 2026-11-27

### Fixed

- Genuine Teltonika framing (4-byte zero preamble, trailing record-count
  echo, zero pad, CRC-16/ARC) is now parsed for both Codec 8 and Codec 8
  Extended, with or without the GPS length prefix. Real FMB units sending
  this dialect (e.g. IMEI 350317170767788) were stuck in `MalformedRecord` /
  `UnsupportedCodec` resync loops and stored nothing; their packets now
  ingest on first sight, with structurally-sound non-CRC packets accepted
  leniently like before.

## [0.7.3] - 2026-11-27

### Fixed

- Replay vehicle arrow now rides the route with its pointy head instead of
  its center: custom arrow symbol anchored at the tip, so rotation swings
  the tail around the route line and the head stays glued to it.

## [0.7.2] - 2026-11-27

### Fixed

- Replay page showed no map (blank canvas, no tiles, no errors): its `#map`
  used `position: fixed`, which the current Maps JS API rewrites to
  `position: relative`, collapsing the container to zero height so the
  renderer never starts. Replay now uses the same in-flow flex layout as the
  dashboard (`#main` wrapper, `#map{flex:1;height:100%;position:relative}`).
  Verified with headless Chromium: tiles flow and the route/markers paint on
  all route spans (0 m–15 km), matching the dashboard.

## [0.7.1] - 2026-11-27

### Fixed

- Lenient Codec 8 Extended ingest for trackers with non-validating CRC
  (e.g. IMEI `867857031213783`): real captures use no GPS length byte, no N1
  pad, a 2-byte `00 00` suffix per record, and a 1-byte record-count
  trailer. The lenient parser now tries all 8 layout combinations with the
  observed `no-len / no-pad / suffix` dialect first, so 1-record and
  3-record packets parse (positions + telemetry + overspeed/idle/geofence
  handling + data ACK) instead of `MalformedRecord; resyncing`.
- Removed temporary `dbg_dialect` debug test; kept the two real-capture
  regression tests (`pkt70` 1-record, `pkt186` 3-record).

## [0.7.0] - 2026-11-27

### Added

- Codec 8 Extended (`0x8E`) parsing: IO IDs/counts are 2 bytes wide, so
  trackers sending extended packets (and IO IDs above 255) are now accepted.
  IO IDs widened to u16 throughout. Real trackers that were stuck in
  `UnsupportedCodec(142); resyncing` with zero stored positions now ingest
  normally (verified live: positions + telemetry + overspeed events).

## [0.6.3] - 2026-11-27

### Fixed

- Replay page nav had Trip History and Replay in swapped order vs every
  other page; order is now identical everywhere.
- Settings/Users static navs were missing the Devices link (it only appeared
  after auth.js ran, which also duplicated Settings/Users). Devices is now in
  the static nav and auth.js only adds admin links that are absent.

## [0.6.2] - 2026-11-27

### Added

- Browser tab icon: the logo now appears in the tab via
  `GET /favicon.ico` (public, SVG) plus `rel="icon"` / apple-touch-icon /
  theme-color tags on all 11 pages.

## [0.6.1] - 2026-11-27

### Fixed

- Unified navigation naming: every header links to **Fleet Reports** (was a
  mix of "GPS Data" and "Fleet Reports" pointing at the same page, so the
  GPS table seemed to "flip" to fleet content).
- Report tabs are deep-linkable: `/reports?tab=gps|trips|stops|speeding|idle|heatmap|daily|fleet`
  opens that tab directly, and switching tabs updates the URL.

## [0.6.0] - 2026-11-27

### Added

- Per-user devices: `user_devices` mapping, admin assignment APIs
  (`GET|POST /api/users/{id}/devices`, `DELETE .../{imei}`), Users → Manage
  modal with per-device checkboxes and assignment counts.
- Access enforcement: viewers only see assigned devices in `/api/devices`,
  positions, tracks, reports (incl. fleet/heatmap), events, stats, and the
  live `/ws` stream (assignment set refreshed every 60 s). Unassigned access
  returns 403. Admins bypass everything.
- New devices must be assigned explicitly; deleting a device or user cleans
  up its assignments.

## [0.5.2] - 2026-11-27

### Changed

- Top bar is now fixed (stays visible on scroll) and more elegant on all
  pages: glass blur, gradient, refined pill nav with glowing active state,
  gradient brand name. Trip History, Geofences and Events pages upgraded
  from the minimal 48px header to the full 58px top bar with navigation.

## [0.5.1] - 2026-11-27

### Added

- Brand logo (`GET /logo.svg`, public, no auth): gradient map-pin mark
  shown in every page header. Clicking it returns to the homepage (`/`).
  Dynamic platform name still applies via `.brand-name` (auth.js, Settings).

## [0.5.0] - 2026-11-27

### Changed

- Maps moved from Leaflet + OpenStreetMap to the **Google Maps JavaScript
  API** on all pages: live dashboard, trip history, route replay, geofence
  editor (DrawingManager polygons), reports heatmap.
- New `google_maps_api_key` setting (Settings → Maps, 10–300 chars),
  exposed via `GET /api/settings/public` for map pages. Pages show a setup
  hint until a key is saved. "Open map" links now point to Google Maps.
- Docs: `docs/MAPS.md` (key creation, referrer restrictions, rotation),
  README + source layout updated.

## [0.4.0] - 2026-11-27

### Added

- Speeding heatmap: grid-clustered hotspots (`GET /api/reports/heatmap`,
  `kind=speeding|all`, `grid` in degrees), `/reports` Heatmap tab with
  Leaflet map + table, map dashboard toggle (last 7 days), CSV export.
- Idle alerts: live `idle` / `idle_end` events from the TCP server when a
  device is stationary (<= 3 km/h) for `idle_threshold_minutes`
  (Settings, default 15, range 5–180). Historical
  `GET /api/reports/idle`, Idle tab in `/reports`, summary/daily/fleet
  `idle_count`, event badges in `/events` and live toasts on `/map`.
- Speeding runs: `GET /api/reports/speeding` continuous overspeed segments,
  Speeding tab in `/reports`, `speeding_segments` in summary.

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
