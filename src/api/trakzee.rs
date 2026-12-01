//! Trakzee (Uffizio VTS) compatibility shim.
//!
//! Lets the proprietary Trakzee Android app (`com.uffizio.trakzee`) display
//! TrackPulse fleet data. The app talks to one RPC endpoint:
//!
//! ```text
//! POST {baseUrl}mobileservice?method=<MethodName>
//! ```
//!
//! * `baseUrl` comes from the app's `baseUrl` preference (default
//!   `https://vts24.uffizio.com/`); point the app at this server to use the
//!   shim (see `docs/TRAKZEE.md`).
//! * Form-encoded calls carry `method`-specific fields; a few calls send a
//!   small JSON object instead. Unknown fields are ignored.
//! * Every reply uses the Uffizio envelope (uppercase keys, verified against
//!   the app's `ApiResponse` / `ApiResponseLogin` models):
//!   `{"RESULT": "SUCCESS", "MSG": "", "DATA": ...}`.
//!   Login success is `RESULT == "SUCCESS"` (checked by `LoginActivity`).
//! * Vehicle statuses are the app's `EnumVehicleStatus` vocabulary:
//!   `RUNNING`, `STOP`, `IDLE`, `INACTIVE`, `NODATA`, `EXPIRED`.
//! * The app keeps a cookie jar (`JavaNetCookieJar`); no token header is
//!   required. The shim is stateless and intentionally open.
//!
//! The shim is **opt-in**: it only answers when `GPS_TRACKER_TRAKZEE=1`
//! (or `true`) is set. Without it, `/mobileservice` replies with a
//! `RESULT: FAIL` envelope explaining as much. Enable only on networks you
//! trust: `doLogin` accepts any credentials and data endpoints expose every
//! registered device (no per-user filtering, unlike the web API).

use std::collections::HashMap;

use axum::{
    body::Bytes,
    extract::{Query, State},
    http::{HeaderMap, StatusCode},
    response::{IntoResponse, Response},
};
use serde_json::{json, Value};
use uuid::Uuid;

use crate::ws::AppState;

/// Whether the Trakzee shim is enabled (`GPS_TRACKER_TRAKZEE=1` / `true`).
fn enabled() -> bool {
    matches!(
        std::env::var("GPS_TRACKER_TRAKZEE")
            .unwrap_or_default()
            .to_lowercase()
            .as_str(),
        "1" | "true" | "yes" | "on"
    )
}

/// Success envelope: `{"RESULT": "SUCCESS", "MSG": ..., "DATA": ...}`.
fn ok(data: Value, msg: &str) -> Response {
    (
        StatusCode::OK,
        axum::Json(json!({ "RESULT": "SUCCESS", "MSG": msg, "DATA": data })),
    )
        .into_response()
}

/// Failure envelope. The app surfaces `MSG` to the user.
fn fail(msg: &str) -> Response {
    (
        StatusCode::OK,
        axum::Json(json!({ "RESULT": "FAIL", "MSG": msg, "DATA": Value::Null })),
    )
        .into_response()
}

/// Minimal percent-decoding for `application/x-www-form-urlencoded` bodies.
fn percent_decode(input: &str) -> String {
    let mut out = String::with_capacity(input.len());
    let bytes = input.as_bytes();
    let mut i = 0;
    while i < bytes.len() {
        match bytes[i] {
            b'+' => {
                out.push(' ');
                i += 1;
            }
            b'%' if i + 2 < bytes.len() => {
                let hex = &input[i + 1..i + 3];
                if let Ok(byte) = u8::from_str_radix(hex, 16) {
                    out.push(byte as char);
                    i += 3;
                } else {
                    out.push('%');
                    i += 1;
                }
            }
            _ => {
                out.push(bytes[i] as char);
                i += 1;
            }
        }
    }
    out
}

fn parse_form(body: &[u8]) -> HashMap<String, String> {
    let raw = String::from_utf8_lossy(body);
    let mut map = HashMap::new();
    for pair in raw.split('&') {
        if pair.is_empty() {
            continue;
        }
        match pair.split_once('=') {
            Some((k, v)) => {
                map.insert(percent_decode(k), percent_decode(v));
            }
            None => {
                map.insert(percent_decode(pair), String::new());
            }
        }
    }
    map
}

/// Vehicle status in the app's `EnumVehicleStatus` vocabulary.
fn vehicle_status(online: bool, speed_kmh: u16, has_fix: bool) -> &'static str {
    if !has_fix {
        "NODATA"
    } else if !online {
        "INACTIVE"
    } else if speed_kmh > 3 {
        "RUNNING"
    } else {
        "STOP"
    }
}

/// Devices in a stable order (sorted by IMEI) so the integer `vehicleId`
/// values round-trip: the app sends them back to `getSingleVehicleLiveData`.
fn sorted_devices(state: &AppState) -> Vec<crate::storage::Device> {
    let storage = state.storage.lock().unwrap();
    let mut devices = storage.get_devices().unwrap_or_default();
    drop(storage);
    devices.sort_by(|a, b| a.imei.cmp(&b.imei));
    devices
}

fn device_by_id(devices: &[crate::storage::Device], id: i64) -> Option<&crate::storage::Device> {
    if id >= 1 {
        devices.get(id as usize - 1)
    } else {
        None
    }
}

fn live_model(device: &crate::storage::Device, id: i64) -> Value {
    let pos = device.latest.as_ref();
    let has_fix = pos.is_some();
    let (lat, lon, angle, speed) = match pos {
        Some(p) => (p.latitude, p.longitude, p.angle, p.speed),
        None => (0.0, 0.0, 0, 0),
    };
    let name = device
        .name
        .clone()
        .filter(|n| !n.is_empty())
        .unwrap_or_else(|| device.imei.clone());
    json!({
        "vehicleId": id,
        "vehicleNumber": name,
        "vehiclestatus": vehicle_status(device.online, speed, has_fix),
        "lat": lat,
        "lon": lon,
        "location": "",
        "angle": angle,
        "tripStatus": 0,
        "insertedTime": device.last_seen,
        "expireDate": "",
        "statusUpdate": "",
        "isAtRisk": false,
        "isExpire": false,
        "isPrivateMode": false,
        "isScrap": false,
        "isSleepMode": false,
        "isVehicleSuspend": false,
    })
}

fn vehicle_item(device: &crate::storage::Device, id: i64) -> Value {
    let pos = device.latest.as_ref();
    let has_fix = pos.is_some();
    let (lat, lon, angle, speed) = match pos {
        Some(p) => (p.latitude, p.longitude, p.angle, p.speed),
        None => (0.0, 0.0, 0, 0),
    };
    let name = device
        .name
        .clone()
        .filter(|n| !n.is_empty())
        .unwrap_or_else(|| device.imei.clone());
    json!({
        "vehicleId": id,
        "vehicleName": name,
        "vehicleNo": device.imei,
        "vehicleStatus": vehicle_status(device.online, speed, has_fix),
        "vehicleType": "",
        "latitude": lat,
        "longitude": lon,
        "angle": angle,
        "imeiNo": device.imei,
        "deviceCode": device.imei,
        "companyId": 0,
        "branchId": 0,
        "departmentId": 0,
        "objectGroupId": "",
        "macId": "",
        "lockData": "",
        "isVehicle": true,
    })
}

/// Single RPC dispatcher for `POST /mobileservice?method=X`.
pub(crate) async fn mobileservice(
    State(state): State<AppState>,
    Query(query): Query<HashMap<String, String>>,
    headers: HeaderMap,
    body: Bytes,
) -> Response {
    if !enabled() {
        return fail("Trakzee compatibility shim is disabled (set GPS_TRACKER_TRAKZEE=1)");
    }
    let method = query.get("method").map(String::as_str).unwrap_or("");
    // Form calls dominate; a few methods send a small JSON object instead.
    let is_json = headers
        .get(axum::http::header::CONTENT_TYPE)
        .and_then(|v| v.to_str().ok())
        .map(|ct| ct.contains("json"))
        .unwrap_or(false);
    let form: HashMap<String, String> = if is_json {
        // JSON bodies are filter objects the shim intentionally ignores
        // (it always returns the full fleet); keep them for debugging.
        HashMap::new()
    } else {
        parse_form(&body)
    };
    let _ = form;

    match method {
        "doLogin" => do_login(),
        "doLogout" => ok(Value::Null, ""),
        "getLiveTrackingData" | "getLiveTrackingDataV2" => live_data(&state),
        "getSingleVehicleLiveData" => {
            let id = if is_json {
                serde_json::from_slice::<Value>(&body)
                    .ok()
                    .and_then(|v| {
                        v.get("vehicle_id")
                            .or_else(|| v.get("vehicleId"))
                            .and_then(Value::as_i64)
                    })
                    .unwrap_or(0)
            } else {
                parse_form(&body)
                    .values()
                    .filter_map(|v| v.parse::<i64>().ok())
                    .next()
                    .unwrap_or(0)
            };
            single_live(&state, id)
        }
        "getUserVehicle" => user_vehicles(&state),
        "getTrakzeeObjectList" => ok(json!([]), ""),
        "getVehiclesCurrentPossition" => ok(
            json!({
                "USER_CURRENT_DATE": "",
                "VEHICLE_INSIDE_GEOFENCE": "",
                "vehicleOutsideGeoFence": "",
            }),
            "",
        ),
        "getDashboardLite" => dashboard_lite(&state),
        // Alerts, reports, geofences, commands, …: honest empty success so
        // the app stays on screen instead of retrying.
        _ => ok(
            Value::Null,
            "not implemented in the TrackPulse shim",
        ),
    }
}

/// Accept-any login (see module docs). Returns a session the app stores;
/// no per-request token check is performed afterwards.
fn do_login() -> Response {
    let token = Uuid::new_v4().simple().to_string();
    let now_ms = chrono::Utc::now().timestamp_millis();
    // SERVERURL/ IPADDRESS / SERVERNAME / LOGINTYPE mirror the keys the app
    // reads from the login payload to (re)point itself at the serving host
    // (see docs/TRAKZEE.md). Pointing at ourselves makes the setup
    // self-healing even if the app ever resets its stored base URL.
    let server_url = std::env::var("GPS_TRACKER_TRAKZEE_URL")
        .unwrap_or_else(|_| "http://192.168.1.80:8080/".to_string());
    let (server_name, ip_address) = split_server_url(&server_url);
    (
        StatusCode::OK,
        axum::Json(json!({
            "RESULT": "SUCCESS",
            "MSG": "",
            "DATA": [{
                "sessionToken": token,
                "serverIp": "",
                "SERVERURL": server_url,
                "SERVERNAME": server_name,
                "IPADDRESS": ip_address,
                "LOGINTYPE": "basic",
                "userid": 1,
                "username": "trackpulse",
                "userLevel": 1,
                "userAccessId": 1,
                "usertype": "admin",
                "usergroupid": 0,
                "subUserOf": "",
                "timeZone": "UTC",
                "serverTime": now_ms,
                "timeformat": "24",
                "liveTrackingInterval": 15000,
                "startDayOfWeek": 1,
                "startupscreen": "",
                "dataStorageDays": 0,
                "isNewDesign": false,
                "isShowLiteDashboard": true,
                "webSocketUrl": "",
            }],
            "LNGCODE": "",
            "LNGMSG": "",
            "title": "",
            "exittext": "",
        })),
    )
        .into_response()
}

/// Split `http://host:port/` into a display name and a host:port pair for
/// the legacy `SERVERNAME` / `IPADDRESS` login keys.
fn split_server_url(url: &str) -> (String, String) {
    let host_port = url
        .trim_start_matches("http://")
        .trim_start_matches("https://")
        .trim_end_matches('/')
        .to_string();
    (host_port.clone(), host_port)
}

fn live_data(state: &AppState) -> Response {
    let devices = sorted_devices(state);
    let mut running = 0;
    let mut stop = 0;
    let mut inactive = 0;
    let mut nodata = 0;
    let mut list = Vec::with_capacity(devices.len());
    for (i, d) in devices.iter().enumerate() {
        let id = i as i64 + 1;
        let has_fix = d.latest.is_some();
        let speed = d.latest.as_ref().map(|p| p.speed).unwrap_or(0);
        match vehicle_status(d.online, speed, has_fix) {
            "RUNNING" => running += 1,
            "STOP" => stop += 1,
            "INACTIVE" => inactive += 1,
            _ => nodata += 1,
        }
        list.push(live_model(d, id));
    }
    let total = devices.len();
    ok(
        json!({
            "vehicleList": list,
            "running": running.to_string(),
            "stop": stop.to_string(),
            "idle": "0",
            "inactive": inactive.to_string(),
            "nodata": nodata.to_string(),
            "expired": "0",
            "total": total.to_string(),
            "noTripVehicles": 0,
            "offTripVehicles": 0,
            "onTripVehicles": 0,
        }),
        "",
    )
}

fn single_live(state: &AppState, id: i64) -> Response {
    let devices = sorted_devices(state);
    match device_by_id(&devices, id) {
        Some(d) => {
            let pos = d.latest.as_ref();
            let has_fix = pos.is_some();
            let speed = pos.map(|p| p.speed).unwrap_or(0);
            ok(
                json!({
                    "lat": pos.map(|p| p.latitude).unwrap_or(0.0),
                    "lng": pos.map(|p| p.longitude).unwrap_or(0.0),
                    "vehicleStatus": vehicle_status(d.online, speed, has_fix),
                }),
                "",
            )
        }
        None => fail("unknown vehicle"),
    }
}

fn user_vehicles(state: &AppState) -> Response {
    let devices = sorted_devices(state);
    let list: Vec<Value> = devices
        .iter()
        .enumerate()
        .map(|(i, d)| vehicle_item(d, i as i64 + 1))
        .collect();
    ok(Value::Array(list), "")
}

fn dashboard_lite(state: &AppState) -> Response {
    let devices = sorted_devices(state);
    let mut running = 0;
    let mut stop = 0;
    let mut inactive = 0;
    let mut nodata = 0;
    for d in &devices {
        let has_fix = d.latest.is_some();
        let speed = d.latest.as_ref().map(|p| p.speed).unwrap_or(0);
        match vehicle_status(d.online, speed, has_fix) {
            "RUNNING" => running += 1,
            "STOP" => stop += 1,
            "INACTIVE" => inactive += 1,
            _ => nodata += 1,
        }
    }
    ok(
        json!({
            "alerts": 0,
            "running": running,
            "stop": stop,
            "idle": 0,
            "inactive": inactive,
            "nodata": nodata,
            "total": devices.len(),
            "alertLabel": "",
            "runningLabel": "",
            "stopLabel": "",
            "idleLabel": "",
            "inactiveLabel": "",
            "noDataLabel": "",
            "totalLabel": "",
            "allowShowAlert": false,
        }),
        "",
    )
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn form_parsing_decodes_pairs() {
        let map = parse_form(b"a=1&b=hello+world&c=%26%3D&flag");
        assert_eq!(map.get("a").map(String::as_str), Some("1"));
        assert_eq!(map.get("b").map(String::as_str), Some("hello world"));
        assert_eq!(map.get("c").map(String::as_str), Some("&="));
        assert_eq!(map.get("flag").map(String::as_str), Some(""));
    }

    #[test]
    fn status_vocabulary_matches_app_enum() {
        assert_eq!(vehicle_status(false, 0, false), "NODATA");
        assert_eq!(vehicle_status(false, 0, true), "INACTIVE");
        assert_eq!(vehicle_status(true, 0, true), "STOP");
        assert_eq!(vehicle_status(true, 42, true), "RUNNING");
    }
}
