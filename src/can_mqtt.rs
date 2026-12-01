//! ESP32 CAN → TrackPulse bridge (read-only MQTT subscriber).
//!
//! The EXPRESS cockpit firmware (`express_can_mqtt.ino`) keeps publishing its
//! 32-byte binary v1 frame (`0xEB 0x01 ... XOR`) to the existing Mosquitto
//! broker — this module only *subscribes*. No firmware, broker, or cockpit
//! change is required.
//!
//! Wire format (little-endian, verified against firmware `publishTelemetry`):
//! ```text
//! 0:EB(magic) 1:01(ver) 2-5:seq u32 6-9:t ms u32
//! 10-11:rpm u16 (FFFF=missing) 12-13:spd u16 kmh*10
//! 14-17:odo u32 km*10 18:fuel u8 19:clt u8 20:map u8 21:tps u8
//! 22:load u8 (FF=missing) 23-24:batt u16 mV 25-26:maf u16 (FFFF=missing)
//! 27-28:rail u16 (FFFF=missing)
//! 29:flags1 bit0 hb,1 brk,2 low,3 high,4 fogRear,5 eco,6 left,7 right
//! 30:flags2 bit0 canOk,1 obdOk,2 drv,3 pas,4 slider,5 rear,6 beltDrv,7 beltPas
//! 31:XOR of bytes 0..30
//! ```
//! A legacy JSON twin (same keys as the AP `/data` endpoint) is accepted as
//! a fallback for old captures/tests.
//!
//! Correlation: the ESP32 frame carries no IMEI and its `t` field is
//! `millis()` since boot (not wall-clock). The server maps
//! `topic -> imei` via `GPS_TRACKER_CAN_MAP` (e.g.
//! `renault/express/telemetry=867857031213783`) and keys freshness off the
//! subscriber-side arrival time.

use std::collections::HashMap;
use std::sync::{Arc, Mutex};
use std::time::{Duration, SystemTime, UNIX_EPOCH};

/// Default freshness window: CAN snapshot must have arrived within 30 s of
/// the Teltonika AVL record it enriches. 5 s was too tight for 10-60 s
/// Teltonika reporting and produced ~77% pure-GPS trips (blank CAN
/// columns in `can-*.csv`); 30 s matches the tracker period while still
/// bounding stale reuse. Buffered/replayed AVL batches are additionally
/// guarded on the GPS timestamp side in `enrich_position`.
pub const DEFAULT_MAX_AGE_MS: u64 = 30_000;

/// Binary frame constants.
pub const TELEMETRY_MAGIC: u8 = 0xEB;
pub const TELEMETRY_VERSION: u8 = 0x01;
pub const TELEMETRY_LEN: usize = 32;

/// Door states.
#[derive(Debug, Clone, Default, serde::Serialize, serde::Deserialize, PartialEq, Eq)]
pub struct CanDoors {
    pub drv: bool,
    pub pas: bool,
    pub slider: bool,
    pub rear: bool,
}

/// Seatbelt states (`true` = unbuckled, matching firmware `tf()` output).
#[derive(Debug, Clone, Default, serde::Serialize, serde::Deserialize, PartialEq, Eq)]
pub struct CanBelts {
    pub drv: bool,
    pub pas: bool,
}

/// Full normalized CAN snapshot. `arrival_ms` is subscriber wall-clock
/// (epoch ms) used only for freshness — never taken from the ESP32 `t` field.
#[derive(Debug, Clone, serde::Serialize, serde::Deserialize)]
pub struct CanSnapshot {
    pub seq: u32,
    pub fw_millis: u32,
    pub arrival_ms: u64,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub rpm: Option<u16>,
    pub spd_can: f64,
    pub odo_can_km: f64,
    pub fuel_can_raw: u8,
    pub coolant_c: u8,
    pub map_kpa: u8,
    pub tps_pct: u8,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub engine_load_pct: Option<u8>,
    pub batt_mv: u16,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub maf: Option<u16>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub rail_bar: Option<u16>,
    pub handbrake: bool,
    pub footbrake: bool,
    pub low_beam: bool,
    pub high_beam: bool,
    pub fog_rear: bool,
    pub eco_mode: bool,
    pub turn_left: bool,
    pub turn_right: bool,
    pub hazard: bool,
    pub doors: CanDoors,
    pub belts: CanBelts,
    pub can_ok: bool,
    pub obd_ok: bool,
}

/// Latest CAN snapshot per IMEI (overwrites at up to 25 Hz — keeps memory
/// bounded, no per-frame DB write).
#[derive(Debug, Clone, Default)]
pub struct CanCache {
    inner: Arc<Mutex<HashMap<String, CanSnapshot>>>,
}

impl CanCache {
    pub fn new() -> Self {
        Self {
            inner: Arc::new(Mutex::new(HashMap::new())),
        }
    }

    pub fn insert(&self, imei: String, snap: CanSnapshot) {
        if let Ok(mut guard) = self.inner.lock() {
            guard.insert(imei, snap);
        }
    }

    pub fn get(&self, imei: &str) -> Option<CanSnapshot> {
        self.inner
            .lock()
            .ok()
            .and_then(|guard| guard.get(imei).cloned())
    }

    /// Return `(snapshot, age_ms)` only when fresh:
    /// `now_ms.saturating_sub(arrival_ms) < max_age_ms`.
    pub fn lookup_fresh(&self, imei: &str, now_ms: u64, max_age_ms: u64) -> Option<(CanSnapshot, u64)> {
        let snap = self.get(imei)?;
        let age = now_ms.saturating_sub(snap.arrival_ms);
        if age < max_age_ms {
            Some((snap, age))
        } else {
            None
        }
    }

    #[cfg(test)]
    pub fn len(&self) -> usize {
        self.inner.lock().map(|g| g.len()).unwrap_or(0)
    }
}

/// Wall-clock epoch milliseconds.
pub fn now_ms() -> u64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis() as u64)
        .unwrap_or(0)
}

/// `GPS_TRACKER_MQTT_URL`, e.g. `mqtt://user:pass@172.82.64.154:1883`.
/// Unset/empty = bridge disabled (zero overhead, exact existing behavior).
pub fn mqtt_url() -> Option<String> {
    std::env::var("GPS_TRACKER_MQTT_URL")
        .ok()
        .map(|s| s.trim().to_string())
        .filter(|s| !s.is_empty())
}

/// `GPS_TRACKER_CAN_MAP`: comma-separated `topic=imei` pairs. One topic may
/// map to several IMEIs (repeat the pair): every listed vehicle gets the same
/// snapshot. Use for two trackers in one vehicle sharing a single ESP32.
/// Future vehicles use `<make>/<model>/<vin_or_imei>/telemetry`;
/// the 2023 Express keeps its legacy `renault/express/telemetry` alias.
pub fn can_map() -> HashMap<String, Vec<String>> {
    parse_can_map_str(&std::env::var("GPS_TRACKER_CAN_MAP").unwrap_or_default())
}

pub fn parse_can_map_str(s: &str) -> HashMap<String, Vec<String>> {
    let mut out: HashMap<String, Vec<String>> = HashMap::new();
    for pair in s.split(',') {
        let pair = pair.trim();
        if pair.is_empty() {
            continue;
        }
        if let Some((topic, imei)) = pair.split_once('=') {
            let topic = topic.trim().to_string();
            let imei = imei.trim().to_string();
            if !topic.is_empty() && !imei.is_empty() {
                let entry = out.entry(topic).or_default();
                if !entry.contains(&imei) {
                    entry.push(imei);
                }
            }
        }
    }
    out
}

pub fn can_max_age_ms() -> u64 {
    std::env::var("GPS_TRACKER_CAN_MAX_AGE_MS")
        .ok()
        .and_then(|s| s.trim().parse::<u64>().ok())
        .filter(|v| *v > 0)
        .unwrap_or(DEFAULT_MAX_AGE_MS)
}

/// Minimal `mqtt(s)://[user[:pass]@]host[:port]` parse (no extra dep).
/// Returns `(host, port, user, pass)`.
pub fn parse_mqtt_url(url: &str) -> Result<(String, u16, Option<String>, Option<String>), String> {
    let url = url.trim();
    let rest = url
        .strip_prefix("mqtt://")
        .or_else(|| url.strip_prefix("tcp://"))
        .or_else(|| url.strip_prefix("mqtts://"))
        .or_else(|| url.strip_prefix("ssl://"))
        .ok_or_else(|| format!("MQTT URL must start with mqtt:// (got {:?})", url))?;
    // Split credentials from host part at the last '@'.
    let (creds, hostpart) = match rest.rfind('@') {
        Some(i) => (Some(&rest[..i]), &rest[i + 1..]),
        None => (None, rest),
    };
    let (user, pass) = match creds {
        Some(c) => match c.split_once(':') {
            Some((u, p)) => (Some(u.to_string()), Some(p.to_string())),
            None => (Some(c.to_string()), None),
        },
        None => (None, None),
    };
    // Strip trailing path (e.g. `/mqtt`).
    let hostpart = hostpart.split('/').next().unwrap_or(hostpart);
    let (host, port) = match hostpart.rsplit_once(':') {
        Some((h, p)) => {
            let port: u16 = p
                .parse()
                .map_err(|_| format!("bad MQTT port in {:?}", url))?;
            (h.to_string(), port)
        }
        None => (hostpart.to_string(), 1883),
    };
    if host.is_empty() {
        return Err(format!("empty MQTT host in {:?}", url));
    }
    Ok((host, port, user, pass))
}

fn le_u16(b: &[u8], off: usize) -> u16 {
    (b[off] as u16) | ((b[off + 1] as u16) << 8)
}

fn le_u32(b: &[u8], off: usize) -> u32 {
    (b[off] as u32)
        | ((b[off + 1] as u32) << 8)
        | ((b[off + 2] as u32) << 16)
        | ((b[off + 3] as u32) << 24)
}

/// Decode a 32-byte binary v1 frame. `arrival_ms` is subscriber wall-clock.
pub fn decode_binary(frame: &[u8], arrival_ms: u64) -> Result<CanSnapshot, &'static str> {
    if frame.len() != TELEMETRY_LEN {
        return Err("bad length");
    }
    if frame[0] != TELEMETRY_MAGIC {
        return Err("bad magic");
    }
    if frame[1] != TELEMETRY_VERSION {
        return Err("bad version");
    }
    let mut xor: u8 = 0;
    for b in &frame[0..31] {
        xor ^= *b;
    }
    if xor != frame[31] {
        return Err("bad checksum");
    }

    let seq = le_u32(frame, 2);
    let fw_millis = le_u32(frame, 6);
    let rpm_raw = le_u16(frame, 10);
    let spd10 = le_u16(frame, 12);
    let odo10 = le_u32(frame, 14);
    let fuel_can_raw = frame[18];
    let coolant_c = frame[19];
    let map_kpa = frame[20];
    let tps_pct = frame[21];
    let load_raw = frame[22];
    let batt_mv = le_u16(frame, 23);
    let maf_raw = le_u16(frame, 25);
    let rail_raw = le_u16(frame, 27);
    let flags1 = frame[29];
    let flags2 = frame[30];

    let handbrake = flags1 & 0x01 != 0;
    let footbrake = flags1 & 0x02 != 0;
    let low_beam = flags1 & 0x04 != 0;
    let high_beam = flags1 & 0x08 != 0;
    let fog_rear = flags1 & 0x10 != 0;
    let eco_mode = flags1 & 0x20 != 0;
    let turn_left = flags1 & 0x40 != 0;
    let turn_right = flags1 & 0x80 != 0;

    Ok(CanSnapshot {
        seq,
        fw_millis,
        arrival_ms,
        rpm: if rpm_raw == 0xFFFF { None } else { Some(rpm_raw) },
        spd_can: spd10 as f64 / 10.0,
        odo_can_km: odo10 as f64 / 10.0,
        fuel_can_raw,
        coolant_c,
        map_kpa,
        tps_pct,
        engine_load_pct: if load_raw == 0xFF { None } else { Some(load_raw) },
        batt_mv,
        maf: if maf_raw == 0xFFFF { None } else { Some(maf_raw) },
        rail_bar: if rail_raw == 0xFFFF { None } else { Some(rail_raw) },
        handbrake,
        footbrake,
        low_beam,
        high_beam,
        fog_rear,
        eco_mode,
        turn_left,
        turn_right,
        hazard: turn_left && turn_right,
        doors: CanDoors {
            drv: flags2 & 0x04 != 0,
            pas: flags2 & 0x08 != 0,
            slider: flags2 & 0x10 != 0,
            rear: flags2 & 0x20 != 0,
        },
        belts: CanBelts {
            drv: flags2 & 0x40 != 0,
            pas: flags2 & 0x80 != 0,
        },
        can_ok: flags2 & 0x01 != 0,
        obd_ok: flags2 & 0x02 != 0,
    })
}

fn json_bool(v: &serde_json::Value) -> bool {
    match v {
        serde_json::Value::Bool(b) => *b,
        serde_json::Value::Number(n) => n.as_i64().map(|i| i != 0).unwrap_or(false),
        _ => false,
    }
}

fn json_u8(v: Option<&serde_json::Value>, dflt: u8) -> u8 {
    v.and_then(|x| x.as_u64()).map(|n| n as u8).unwrap_or(dflt)
}

fn json_f64(v: Option<&serde_json::Value>, dflt: f64) -> f64 {
    v.and_then(|x| x.as_f64()).unwrap_or(dflt)
}

/// Legacy JSON twin fallback (same keys as the AP `/data` endpoint).
pub fn decode_json(payload: &[u8], arrival_ms: u64) -> Result<CanSnapshot, &'static str> {
    let v: serde_json::Value = serde_json::from_slice(payload).map_err(|_| "bad json")?;
    if !v.is_object() {
        return Err("bad json");
    }
    let doors = v.get("doors");
    let belts = v.get("belts");
    let left = json_bool(&v["left"]);
    let right = json_bool(&v["right"]);
    // `batt` is volts in JSON (e.g. 14.2) → mV.
    let batt_mv = match v.get("batt") {
        Some(serde_json::Value::Number(n)) => {
            let volts = n.as_f64().unwrap_or(14.1);
            // Heuristic: values > 100 are already mV (some loggers).
            if volts > 100.0 {
                volts as u16
            } else {
                (volts * 1000.0).round() as u16
            }
        }
        _ => 14100,
    };
    Ok(CanSnapshot {
        seq: v
            .get("seq")
            .and_then(|x| x.as_u64())
            .unwrap_or(0) as u32,
        fw_millis: v.get("t").and_then(|x| x.as_u64()).unwrap_or(0) as u32,
        arrival_ms,
        rpm: v.get("rpm").and_then(|x| x.as_u64()).map(|n| n as u16),
        spd_can: json_f64(v.get("spd"), 0.0),
        odo_can_km: json_f64(v.get("odo"), 0.0),
        fuel_can_raw: json_u8(v.get("fuel"), 42),
        coolant_c: json_u8(v.get("clt"), 94),
        map_kpa: json_u8(v.get("map"), 101),
        tps_pct: json_u8(v.get("tps"), 1),
        engine_load_pct: v.get("load").and_then(|x| x.as_u64()).map(|n| n as u8),
        batt_mv,
        maf: v.get("maf").and_then(|x| x.as_u64()).map(|n| n as u16),
        rail_bar: v.get("rail").and_then(|x| x.as_u64()).map(|n| n as u16),
        handbrake: json_bool(&v["hb"]),
        footbrake: json_bool(&v["brk"]),
        low_beam: json_bool(&v["low"]),
        high_beam: json_bool(&v["high"]),
        fog_rear: json_bool(&v["fogRear"]),
        eco_mode: json_bool(&v["eco"]),
        turn_left: left,
        turn_right: right,
        hazard: left && right,
        doors: CanDoors {
            drv: doors.map(|d| json_bool(&d["drv"])).unwrap_or(false),
            pas: doors.map(|d| json_bool(&d["pas"])).unwrap_or(false),
            slider: doors.map(|d| json_bool(&d["slider"])).unwrap_or(false),
            rear: doors.map(|d| json_bool(&d["rear"])).unwrap_or(false),
        },
        belts: CanBelts {
            drv: belts.map(|b| json_bool(&b["drv"])).unwrap_or(false),
            pas: belts.map(|b| json_bool(&b["pas"])).unwrap_or(false),
        },
        can_ok: v.get("canOk").map(json_bool).unwrap_or(true),
        obd_ok: json_bool(&v["obdOk"]),
    })
}

/// Route one MQTT publish to the cache. Returns `true` when stored.
/// A topic may fan out to several IMEIs (two trackers, one ESP32).
/// When `storage` is present the snapshot is also archived standalone
/// (no GPS fix required) for the Reports status history.
pub fn handle_publish(
    cache: &CanCache,
    topic_map: &HashMap<String, Vec<String>>,
    topic: &str,
    payload: &[u8],
    arrival_ms: u64,
    storage: Option<&crate::storage::SqliteStorage>,
) -> bool {
    let imeis = match topic_map.get(topic) {
        Some(list) if !list.is_empty() => list.clone(),
        _ => {
            eprintln!("[can_mqtt] unmapped topic {:?} ({} bytes ignored)", topic, payload.len());
            return false;
        }
    };
    // Binary first (starts with 0xEB, never `{`), JSON fallback second.
    let snap = if payload.len() == TELEMETRY_LEN && payload[0] == TELEMETRY_MAGIC {
        match decode_binary(payload, arrival_ms) {
            Ok(s) => s,
            Err(e) => {
                eprintln!("[can_mqtt] binary reject {}: {}", topic, e);
                return false;
            }
        }
    } else {
        match decode_json(payload, arrival_ms) {
            Ok(s) => s,
            Err(e) => {
                eprintln!("[can_mqtt] json reject {}: {}", topic, e);
                return false;
            }
        }
    };
    // Sequence-gap observability (u32 wrap-aware), tracked per vehicle.
    for imei in &imeis {
        if let Some(prev) = cache.get(imei) {
            let expected = prev.seq.wrapping_add(1);
            if snap.seq != expected && prev.seq != 0 {
                eprintln!(
                    "[can_mqtt] seq gap {} ({}): {} -> {}",
                    topic, imei, prev.seq, snap.seq
                );
            }
        }
        cache.insert(imei.clone(), snap.clone());
        if let Some(storage) = storage {
            if let Err(e) = storage.insert_can_snapshot(imei, &snap) {
                eprintln!("[can_mqtt] snapshot archive failed ({}): {}", imei, e);
            }
        }
    }
    true
}

/// Long-running subscriber. Never panics; reconnects with backoff.
/// Returns only on unrecoverable config error (empty map).
pub async fn run(cache: CanCache, storage: std::sync::Arc<std::sync::Mutex<crate::storage::SqliteStorage>>) {
    use rumqttc::{AsyncClient, Event, MqttOptions, Packet, QoS};
    let url = match mqtt_url() {
        Some(u) => u,
        None => return,
    };
    let (host, port, user, pass) = match parse_mqtt_url(&url) {
        Ok(v) => v,
        Err(e) => {
            eprintln!("[can_mqtt] {}", e);
            return;
        }
    };
    let topic_map = can_map();
    if topic_map.is_empty() {
        eprintln!("[can_mqtt] GPS_TRACKER_CAN_MAP empty — subscriber idle");
        return;
    }
    let topics: Vec<String> = topic_map.keys().cloned().collect();
    println!(
        "[can_mqtt] subscribing {} topic(s) on {}:{}",
        topics.len(),
        host,
        port
    );
    let mut backoff = Duration::from_secs(1);
    loop {
        let mut opts = MqttOptions::new(
            format!("trackpulse-can-{}-{}", std::process::id(), now_ms() % 100000),
            host.clone(),
            port,
        );
        opts.set_keep_alive(Duration::from_secs(15));
        opts.set_max_packet_size(65536, 65536);
        if let Some(u) = user.clone() {
            opts.set_credentials(u, pass.clone().unwrap_or_default());
        }
        let (client, mut eventloop) = AsyncClient::new(opts, 32);
        let mut subscribed = true;
        for t in &topics {
            if let Err(e) = client.subscribe(t, QoS::AtMostOnce).await {
                eprintln!("[can_mqtt] subscribe {:?} failed: {}", t, e);
                subscribed = false;
                break;
            }
        }
        if !subscribed {
            tokio::time::sleep(backoff).await;
            backoff = (backoff * 2).min(Duration::from_secs(60));
            continue;
        }
        backoff = Duration::from_secs(1);
        loop {
            match eventloop.poll().await {
                Ok(Event::Incoming(Packet::Publish(p))) => {
                    let now = now_ms();
                    let storage = storage.lock().ok();
                    let storage_ref = storage.as_deref();
                    handle_publish(&cache, &topic_map, &p.topic, &p.payload, now, storage_ref);
                }
                Ok(_) => {}
                Err(e) => {
                    eprintln!("[can_mqtt] connection error: {} — reconnecting", e);
                    break;
                }
            }
        }
        tokio::time::sleep(backoff).await;
        backoff = (backoff * 2).min(Duration::from_secs(60));
    }
}

/// Build a golden 32-byte test frame (mirrors firmware packing).
#[cfg(test)]
pub fn build_test_frame() -> Vec<u8> {
    let mut b = vec![0u8; 32];
    b[0] = 0xEB;
    b[1] = 0x01;
    // seq=1234 LE, t=5678 LE
    b[2..6].copy_from_slice(&1234u32.to_le_bytes());
    b[6..10].copy_from_slice(&5678u32.to_le_bytes());
    b[10..12].copy_from_slice(&1980u16.to_le_bytes()); // rpm
    b[12..14].copy_from_slice(&740u16.to_le_bytes()); // 74.0 kmh
    b[14..18].copy_from_slice(&1419200u32.to_le_bytes()); // 141920.0 km
    b[18] = 42; // fuel
    b[19] = 94; // clt
    b[20] = 164; // map
    b[21] = 32; // tps
    b[22] = 58; // load
    b[23..25].copy_from_slice(&14200u16.to_le_bytes()); // batt
    b[25..27].copy_from_slice(&0xFFFFu16.to_le_bytes()); // maf missing
    b[27..29].copy_from_slice(&0xFFFFu16.to_le_bytes()); // rail missing
    b[29] = 0x01 | 0x04 | 0x40; // hb + low + left
    b[30] = 0x01 | 0x02 | 0x04; // canOk + obdOk + drv door
    let mut xor: u8 = 0;
    for x in &b[0..31] {
        xor ^= *x;
    }
    b[31] = xor;
    b
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn golden_binary_frame_decodes() {
        let f = build_test_frame();
        let s = decode_binary(&f, 1_700_000_000_000).unwrap();
        assert_eq!(s.seq, 1234);
        assert_eq!(s.fw_millis, 5678);
        assert_eq!(s.rpm, Some(1980));
        assert!((s.spd_can - 74.0).abs() < 1e-9);
        assert!((s.odo_can_km - 141920.0).abs() < 1e-9);
        assert_eq!(s.fuel_can_raw, 42);
        assert_eq!(s.coolant_c, 94);
        assert_eq!(s.map_kpa, 164);
        assert_eq!(s.tps_pct, 32);
        assert_eq!(s.engine_load_pct, Some(58));
        assert_eq!(s.batt_mv, 14200);
        assert_eq!(s.maf, None);
        assert_eq!(s.rail_bar, None);
        assert!(s.handbrake);
        assert!(!s.footbrake);
        assert!(s.low_beam);
        assert!(!s.high_beam);
        assert!(s.turn_left);
        assert!(!s.turn_right);
        assert!(!s.hazard);
        assert!(s.doors.drv);
        assert!(s.can_ok);
        assert!(s.obd_ok);
    }

    #[test]
    fn bad_xor_rejected() {
        let mut f = build_test_frame();
        f[31] ^= 0xFF;
        assert!(decode_binary(&f, 0).is_err());
    }

    #[test]
    fn bad_magic_rejected() {
        let mut f = build_test_frame();
        f[0] = 0x00;
        // fix xor so the failure is the magic, not the checksum
        let mut xor: u8 = 0;
        for x in &f[0..31] {
            xor ^= *x;
        }
        f[31] = xor;
        assert_eq!(decode_binary(&f, 0).unwrap_err(), "bad magic");
    }

    #[test]
    fn wrong_length_rejected() {
        assert!(decode_binary(&[0xEB; 31], 0).is_err());
    }

    #[test]
    fn hazard_when_both_indicators() {
        let mut f = build_test_frame();
        f[29] |= 0x40 | 0x80; // left + right
        let mut xor: u8 = 0;
        for x in &f[0..31] {
            xor ^= *x;
        }
        f[31] = xor;
        let s = decode_binary(&f, 0).unwrap();
        assert!(s.hazard);
    }

    #[test]
    fn json_fallback_decodes() {
        let payload = br#"{"rpm":1500,"spd":50.5,"odo":100.0,"fuel":40,"clt":90,"map":100,"tps":20,"load":40,"batt":14.2,"hb":true,"brk":false,"low":true,"high":false,"left":false,"right":true,"doors":{"drv":false,"pas":true,"slider":false,"rear":false},"belts":{"drv":false,"pas":false}}"#;
        let s = decode_json(payload, 999).unwrap();
        assert_eq!(s.rpm, Some(1500));
        assert!((s.spd_can - 50.5).abs() < 1e-9);
        assert_eq!(s.batt_mv, 14200);
        assert!(s.handbrake);
        assert!(s.low_beam);
        assert!(s.turn_right);
        assert!(!s.hazard);
        assert!(s.doors.pas);
        assert_eq!(s.arrival_ms, 999);
    }

    #[test]
    fn json_rejects_garbage() {
        assert!(decode_json(b"not json", 0).is_err());
        assert!(decode_json(b"[1,2]", 0).is_err());
    }

    #[test]
    fn stale_snapshot_rejected() {
        let cache = CanCache::new();
        let mut f = build_test_frame();
        let _ = &mut f;
        let mut snap = decode_binary(&build_test_frame(), 1000).unwrap();
        snap.arrival_ms = 1000;
        cache.insert("imei1".to_string(), snap);
        assert!(cache.lookup_fresh("imei1", 1000 + DEFAULT_MAX_AGE_MS - 1, DEFAULT_MAX_AGE_MS).is_some());
        assert!(cache.lookup_fresh("imei1", 1000 + DEFAULT_MAX_AGE_MS, DEFAULT_MAX_AGE_MS).is_none());
        assert!(cache.lookup_fresh("imei1", 999, DEFAULT_MAX_AGE_MS).is_some()); // clock skew → age 0
        assert!(cache.lookup_fresh("unknown", 2000, DEFAULT_MAX_AGE_MS).is_none());
    }

    #[test]
    fn unmapped_topic_ignored() {
        let cache = CanCache::new();
        let map = parse_can_map_str("a/b=111");
        assert!(!handle_publish(&cache, &map, "other/topic", &build_test_frame(), 0, None));
        assert_eq!(cache.len(), 0);
    }

    #[test]
    fn mapped_topic_stored() {
        let cache = CanCache::new();
        let map = parse_can_map_str("renault/express/telemetry=867857031213783");
        let storage = crate::storage::SqliteStorage::open(":memory:").unwrap();
        assert!(handle_publish(
            &cache,
            &map,
            "renault/express/telemetry",
            &build_test_frame(),
            5000,
            Some(&storage)
        ));
        let (snap, age) = cache.lookup_fresh("867857031213783", 6000, 5000).unwrap();
        assert_eq!(age, 1000);
        assert_eq!(snap.rpm, Some(1980));
        let hist = storage
            .get_can_history("867857031213783", None, None, 10)
            .unwrap();
        assert_eq!(hist.len(), 1);
        assert_eq!(hist[0].seq, snap.seq);
    }

    #[test]
    fn one_topic_fans_out_to_two_imeis() {
        let cache = CanCache::new();
        let map = parse_can_map_str(
            "renault/express/telemetry=867857031213783,renault/express/telemetry=350317170767788",
        );
        let storage = crate::storage::SqliteStorage::open(":memory:").unwrap();
        assert!(handle_publish(
            &cache,
            &map,
            "renault/express/telemetry",
            &build_test_frame(),
            5000,
            Some(&storage)
        ));
        assert!(cache.lookup_fresh("867857031213783", 6000, 5000).is_some());
        assert!(cache.lookup_fresh("350317170767788", 6000, 5000).is_some());
        assert_eq!(
            storage
                .get_can_history("867857031213783", None, None, 10)
                .unwrap()
                .len(),
            1
        );
        assert_eq!(
            storage
                .get_can_history("350317170767788", None, None, 10)
                .unwrap()
                .len(),
            1
        );
    }

    #[test]
    fn can_map_parsing() {
        let m = parse_can_map_str("renault/express/telemetry=867857031213783, renault/express/350317170767788/telemetry = 350317170767788");
        assert_eq!(m.len(), 2);
        assert_eq!(m.get("renault/express/telemetry").unwrap(), &vec!["867857031213783".to_string()]);
        assert!(parse_can_map_str("").is_empty());
        assert!(parse_can_map_str("noequals").is_empty());
    }

    #[test]
    fn mqtt_url_parsing() {
        let (h, p, u, pw) = parse_mqtt_url("mqtt://express:secret@172.82.64.154:1883").unwrap();
        assert_eq!(h, "172.82.64.154");
        assert_eq!(p, 1883);
        assert_eq!(u, Some("express".to_string()));
        assert_eq!(pw, Some("secret".to_string()));
        let (h, p, u, _) = parse_mqtt_url("mqtt://127.0.0.1").unwrap();
        assert_eq!(h, "127.0.0.1");
        assert_eq!(p, 1883);
        assert_eq!(u, None);
        assert!(parse_mqtt_url("http://x").is_err());
    }
}
