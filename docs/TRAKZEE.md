# Trakzee app compatibility shim

The proprietary Trakzee Android app (`com.uffizio.trakzee`, Uffizio) can
display TrackPulse fleet data through a compatibility shim built into the
TrackPulse server. No Uffizio cloud account is needed.

## Protocol (reverse-engineered from Trakzee 3.46.0, static analysis)

- Single RPC endpoint: `POST {baseUrl}mobileservice?method=<MethodName>`.
  `baseUrl` comes from the app's `baseUrl` preference (default
  `https://vts24.uffizio.com/`); the Retrofit path is exactly
  `mobileservice?method=X` (no `/vts/` prefix).
- Most calls are `application/x-www-form-urlencoded`; a few (live data v2,
  vehicle list, dashboard) send a small JSON object instead.
- Every reply uses the uppercase envelope (verified against the app's
  `ApiResponse` / `ApiResponseLogin` Gson models):
  `{"RESULT": "SUCCESS", "MSG": "...", "DATA": ...}`.
  Login succeeds iff `RESULT == "SUCCESS"` (checked by `LoginActivity`;
  `"BLOCK"` is the banned-account status).
- Sessions ride the OkHttp cookie jar; no token header is required.
- Vehicle statuses use `EnumVehicleStatus`: `RUNNING`, `STOP`, `IDLE`,
  `INACTIVE`, `NODATA`, `EXPIRED` (uppercase on the wire).
- Login credentials are obfuscated client-side (`UffizioEncoder`, randomized
  per call); the shim does not decode them (see Security below).
- Reference: endpoint inventory (`method=` names, 715 total) was extracted
  from the APK's Retrofit annotations; only the fleet-critical subset is
  implemented (anything else returns `SUCCESS` + `null` DATA with a
  "not implemented" message so the app stays on screen).

## Implemented methods

| `method` | TrackPulse source |
|---|---|
| `doLogin` | Accepts any credentials → canned `LoginBean` (+ random `sessionToken`) |
| `getLiveTrackingData`, `getLiveTrackingDataV2` | All devices → `LiveTrackingItems` (`LiveTrackingModel` per device) |
| `getSingleVehicleLiveData` | Latest position by stable `vehicleId` → `LiveVehicleResponse` |
| `getUserVehicle` | All devices → `VehicleItem[]` |
| `getTrakzeeObjectList` | Empty list |
| `getVehiclesCurrentPossition` | Empty geofence-presence object |
| `getDashboardLite` | Fleet counts → `DashboardLite` |
| `getAlertList` | Empty list |
| `doLogout` | Success envelope |

`vehicleId` values are 1-based indexes into the IMEI-sorted device list, so
they round-trip (`getSingleVehicleLiveData` resolves the same mapping).
Status mapping: no fix → `NODATA`, offline → `INACTIVE`, online at
> 3 km/h → `RUNNING`, otherwise `STOP`. Request filters (`vehicle_ids`,
`company_id`, …) are accepted and ignored — the full fleet is returned.

## Enable

```bash
GPS_TRACKER_TRAKZEE=1 ./gps-tracker
```

Without it, `/mobileservice` answers `{"RESULT": "FAIL", ...}` explaining
the shim is disabled. The web dashboard, TCP listener and auth are
unaffected.

## Point the app at your server

The Play/Uptodown APK is hard-wired to Uffizio's cloud via its `baseUrl`
preference default. To use the shim you need the app to send its
`mobileservice` calls to your server instead:

1. Patch the APK's default `baseUrl` string to `http://<your-server>:8080/`
   and re-sign it (one `const-string` change), **or**
2. Serve TrackPulse itself behind the app's expected host with a valid TLS
   certificate.

Either way the app then logs in (any credentials) and shows your devices,
live positions, and fleet counts. Reports, alerts, commands and other
`method=` calls are future work — add rows to the table above following
`src/api/trakzee.rs`.

## Security

The shim is intentionally open: it performs **no credential check** (login
field names/values are obfuscated per call and not yet reversed) and exposes
**every registered device** with no per-user filtering. Enable it only on
trusted networks (LAN/VPN), never on the public internet as-is. Hardening
path: reverse `UffizioEncoder` to recover the username, validate it against
TrackPulse users, and scope devices per user like the web API does.
