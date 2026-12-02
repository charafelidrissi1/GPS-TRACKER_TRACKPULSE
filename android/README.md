# TrackPulse — native Android app

A 100% native Kotlin + Jetpack Compose client for the TrackPulse GPS Tracker
Platform (the Rust server in the repo root). It talks to the same HTTP API and
WebSocket live stream as the web dashboard, so **every feature is covered**:

| Server feature | Android screen |
| --- | --- |
| First-run setup / login / sessions / roles | Setup, Login, Splash (`ui/screens/Auth.kt`) |
| Live dashboard + WebSocket positions/events | Live (`Dashboard.kt`) — map, follow, heatmap, bottom vehicle bar (address/fix/odo/speed/fuel/power/ignition + CAN), feed |
| Trips / Stops / Speeding / Idle / Heatmap / Daily / Fleet / CAN / GPS Data + per-tab CSV export | Reports (`Reports.kt`) — MAF fuel, engine-verified idle, trip places + CAN, CAN/Engine tab |
| Route replay (play/pause/step/scrub/1× default/follow, Turbo speed colors + legend + arrows, 2× arrow, zoom +/-) | Replay (`Replay.kt`) |
| Trip history + CSV export + CAN summary | Trips (`Tracks.kt`) |
| Geofence list / draw-on-map create / delete | Geofences (`Geofences.kt`) |
| Event log + live toasts | Events (`Events.kt`) |
| Device registry add/rename/delete (admin) | Devices (`Devices.kt`) |
| Users + roles + per-user device assignment (admin) | Users (`Users.kt`) |
| Platform settings, Maps provider/key, theme (System/Auto/Light/Dark/Ocean), language (EN/FR/AR), change password | Settings (`Settings.kt`) |
| Brand + online stats + EN/FR/AR bottom tabs | Every screen (`SessionViewModel`, `Lang.kt`) |

## Prerequisites

- JDK 17 (`JAVA_HOME` must point at it)
- Android SDK with platform 35 + build-tools 35 (set `ANDROID_HOME` or
  `ANDROID_SDK_ROOT`, or edit `local.properties`)
- The TrackPulse server running somewhere reachable, e.g.
  `cargo run --release` on your machine (HTTP on port `8080`)

## Build

```bash
cd android
export JAVA_HOME=/path/to/jdk17
export ANDROID_HOME=/path/to/Android/Sdk
./gradlew assembleDebug
# APK: app/build/outputs/apk/debug/app-debug.apk
```

Current version: **v0.2.0** (`versionCode 7`) — the "fast & elegant" release:
pooled HTTP connections shared by REST + WebSocket, zero blocking I/O on
network threads, concurrent dashboard loads, cancellable report loads,
memoized device filtering, R8 full-mode shrinking, resConfigs `en/fr/ar`,
and a refined Material3 theme (expanded color roles, rounded shapes,
launch splash without the white flash).

With a Google Maps key baked in (optional — also configurable server-side):

```bash
./gradlew assembleDebug -PMAPS_API_KEY=AIza...
```

## Run

1. Install the APK on a device/emulator.
2. Open the app and sign in (default server `https://trackpulse.giggty.com`;
   change it on Login/Setup/Settings if you self-host — `http://10.0.2.2:8080`
   is `localhost` from an emulator, or use a LAN IP on a real phone).
3. First run opens **Setup** (same as `/setup` on web): create the admin.
   Afterwards use **Login** (same users/roles as web; viewers only see
   assigned devices everywhere, enforced server-side).

## Notes

- Auth uses the server's `tp_session` cookie, persisted on-device; logout
  clears it both sides.
- Live updates use `ws://…/ws` with the session cookie; the app reconnects
  with backoff and refreshes viewer assignments without restarting.
- Maps: OpenStreetMap (osmdroid) by default — free, no key, follows the
  server's Settings → Maps provider choice and the app theme (dark map at
  night). Switch the server to Google to use the Google Maps SDK instead;
  its key can come from the server or be baked in at build time (see above).
- CSV exports (`format=csv` endpoints) are shared via Android's share sheet.
- `local.properties` (your SDK path) is machine-local and ignored by git.
- `minSdk 26`, `target/compileSdk 35`, Kotlin 2.0, Compose BOM 2024.09.00.
