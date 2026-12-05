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

/// Engine telemetry frozen this long counts as stale (parked bus asleep,
/// ESP32 republishing last values on its 5-minute heartbeat).
/// 600_000 ms = 10 min = two consecutive identical 5-minute publishes.
pub const CAN_STALE_AFTER_MS: u64 = 600_000;

/// Binary `0xFF` / `0xFFFF` = sensor unanswered (never set by the firmware
/// for live readings: 255 °C, 255 % throttle and 65.5 V are impossible on a
/// 12 V K9J/K9K van, fuel raw never exceeds 102). Decodes to `None`.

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
    /// Fuel raw (0x6FB b3). None when the frame carries no reading
    /// (binary 0xFF sentinel, JSON field absent) — never a fake 42.
    #[serde(skip_serializing_if = "Option::is_none")]
    pub fuel_can_raw: Option<u8>,
    /// Coolant °C (UDS PID 0x05). None when unanswered — never a fake 94.
    #[serde(skip_serializing_if = "Option::is_none")]
    pub coolant_c: Option<u8>,
    /// Manifold kPa (UDS PID 0x0B). None when unanswered — never a fake 101.
    #[serde(skip_serializing_if = "Option::is_none")]
    pub map_kpa: Option<u8>,
    /// Throttle % (UDS PID 0x11). None when unanswered — never a fake 1.
    #[serde(skip_serializing_if = "Option::is_none")]
    pub tps_pct: Option<u8>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub engine_load_pct: Option<u8>,
    /// Vehicle battery mV. None when unanswered — never a fake 14100.
    #[serde(skip_serializing_if = "Option::is_none")]
    pub batt_mv: Option<u16>,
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
    /// Read-time staleness flag, never stored: set by
    /// [`mark_history_stale`] (history rows) or the enrich path (live
    /// positions carry it as `Position.can_stale`). True when this frame's
    /// engine telemetry is a frozen repeat, not a live bus read.
    #[serde(skip_serializing_if = "Option::is_none")]
    pub stale: Option<bool>,
    /// Read-time: arrival of the first frame of the current identical-content
    /// run (i.e. when these values were last actually observed changing).
    /// `None` = observed changing in this frame.
    #[serde(skip_serializing_if = "Option::is_none")]
    pub last_changed_at: Option<u64>,
}

impl CanSnapshot {
    /// Hash of the live engine telemetry. Ignores transport metadata
    /// (`seq`, `fw_millis`, `arrival_ms`), passive body flags (doors, brakes,
    /// lights — event-driven and valid on their own) and `obd_ok` (kept as a
    /// supporting signal, never the sole stale gate): equal fingerprints on
    /// consecutive publishes mean the bus delivered nothing new.
    /// `spd_can` is included (direct sensor read); `odo_can_km` is
    /// deliberately EXCLUDED — it integrates wheel speed, so a latched
    /// non-zero speed (stuck 21.6 km/h on a parked van) would make the odo
    /// creep forever and defeat the gate with phantom mileage. GPS speed
    /// stays the motion authority; a genuinely moving van always flips
    /// rpm/batt/coolant/tps bits within minutes.
    pub fn engine_fingerprint(&self) -> u64 {
        use std::collections::hash_map::DefaultHasher;
        use std::hash::{Hash, Hasher};
        let mut hasher = DefaultHasher::new();
        self.batt_mv.hash(&mut hasher);
        self.coolant_c.hash(&mut hasher);
        self.fuel_can_raw.hash(&mut hasher);
        self.tps_pct.hash(&mut hasher);
        self.map_kpa.hash(&mut hasher);
        self.rpm.hash(&mut hasher);
        self.maf.hash(&mut hasher);
        self.rail_bar.hash(&mut hasher);
        self.engine_load_pct.hash(&mut hasher);
        self.spd_can.to_bits().hash(&mut hasher);
        hasher.finish()
    }
}

/// Mark frozen runs in an arrival-ordered history window. Two passes:
/// 1. find maximal consecutive same-[`engine_fingerprint`] runs spanning
///    more than [`CAN_STALE_AFTER_MS`] — their fingerprints are stale;
/// 2. mark every row whose fingerprint is in the stale set (this also
///    catches single flapping frames that repeat an otherwise-frozen
///    payload, e.g. one placeholder heartbeat between live ones).
/// Non-matching rows get `stale = Some(false)` with `last_changed_at` =
/// own arrival; stale rows get the fingerprint's first arrival in the
/// window. Pure function of the window — no cache needed, so the Reports
/// status tab and CSV can label parked-bus repeats without a live lookup.
pub fn mark_history_stale(snaps: &mut [CanSnapshot]) {
    if snaps.is_empty() {
        return;
    }
    // Pass 1: fingerprints of runs that span the gate.
    let mut stale_fps: std::collections::HashSet<u64> = std::collections::HashSet::new();
    let mut run_start = 0usize;
    for i in 1..=snaps.len() {
        let boundary = i == snaps.len()
            || snaps[i].engine_fingerprint() != snaps[run_start].engine_fingerprint();
        if !boundary {
            continue;
        }
        // Order-agnostic span of the run (history arrives newest-first).
        let (mut lo, mut hi) = (u64::MAX, 0u64);
        for s in &snaps[run_start..i] {
            lo = lo.min(s.arrival_ms);
            hi = hi.max(s.arrival_ms);
        }
        if hi.saturating_sub(lo) > CAN_STALE_AFTER_MS {
            stale_fps.insert(snaps[run_start].engine_fingerprint());
        }
        run_start = i;
    }
    // Pass 2: label every row.
    let mut first_seen: std::collections::HashMap<u64, u64> = std::collections::HashMap::new();
    for s in snaps.iter() {
        let fp = s.engine_fingerprint();
        first_seen
            .entry(fp)
            .and_modify(|m| *m = (*m).min(s.arrival_ms))
            .or_insert(s.arrival_ms);
    }
    for s in snaps.iter_mut() {
        let frozen = stale_fps.contains(&s.engine_fingerprint());
        s.stale = Some(frozen);
        s.last_changed_at = Some(if frozen {
            first_seen[&s.engine_fingerprint()]
        } else {
            s.arrival_ms
        });
    }
}

/// Latest CAN snapshot per IMEI plus content-freeze tracking (overwrites
/// at up to 25 Hz — keeps memory bounded, no per-frame DB write).
/// `last_change_ms` only moves when the engine fingerprint changes, so a
/// 5-minute heartbeat republishing identical values goes stale on its own
/// without any liveness signal from the ESP32.
#[derive(Debug, Clone, Default)]
pub struct CanCache {
    inner: Arc<Mutex<HashMap<String, CanEntry>>>,
}

#[derive(Debug, Clone)]
struct CanEntry {
    snap: CanSnapshot,
    fingerprint: u64,
    last_change_ms: u64,
}

impl CanCache {
    pub fn new() -> Self {
        Self {
            inner: Arc::new(Mutex::new(HashMap::new())),
        }
    }

    pub fn insert(&self, imei: String, snap: CanSnapshot) {
        let fingerprint = snap.engine_fingerprint();
        if let Ok(mut guard) = self.inner.lock() {
            match guard.get_mut(&imei) {
                Some(e) if e.fingerprint == fingerprint => {
                    // Identical engine telemetry (seq jumps and reboots
                    // included): still frozen, keep the old change time.
                    e.snap = snap;
                }
                _ => {
                    guard.insert(
                        imei,
                        CanEntry {
                            last_change_ms: snap.arrival_ms,
                            snap,
                            fingerprint,
                        },
                    );
                }
            }
        }
    }

    pub fn get(&self, imei: &str) -> Option<CanSnapshot> {
        self.inner
            .lock()
            .ok()
            .and_then(|guard| guard.get(imei).map(|e| e.snap.clone()))
    }

    /// True when the cached engine telemetry has been byte-identical for
    /// longer than [`CAN_STALE_AFTER_MS`]. Unknown IMEI counts as not stale
    /// (no data beats wrong data).
    pub fn is_stale(&self, imei: &str, now_ms: u64) -> bool {
        let guard = match self.inner.lock() {
            Ok(g) => g,
            Err(_) => return false,
        };
        match guard.get(imei) {
            Some(e) => now_ms.saturating_sub(e.last_change_ms) > CAN_STALE_AFTER_MS,
            None => false,
        }
    }

    /// Arrival time of the first frame of the current identical-content run.
    pub fn last_changed_at(&self, imei: &str) -> Option<u64> {
        self.inner
            .lock()
            .ok()
            .and_then(|guard| guard.get(imei).map(|e| e.last_change_ms))
    }

    /// Return `(snapshot, age_ms)` only when fresh:
    /// `now_ms.saturating_sub(arrival_ms) < max_age_ms`.
    pub fn lookup_fresh(&self, imei: &str, now_ms: u64, max_age_ms: u64) -> Option<(CanSnapshot, u64)> {
        self.lookup_enrich(imei, now_ms, max_age_ms)
            .map(|(snap, age, _, _)| (snap, age))
    }

    /// [`lookup_fresh`] plus the content-freeze verdict: `(snapshot,
    /// age_ms, stale, last_changed_ms)`.
    pub fn lookup_enrich(
        &self,
        imei: &str,
        now_ms: u64,
        max_age_ms: u64,
    ) -> Option<(CanSnapshot, u64, bool, u64)> {
        let guard = self.inner.lock().ok()?;
        let e = guard.get(imei)?;
        let age = now_ms.saturating_sub(e.snap.arrival_ms);
        if age < max_age_ms {
            let stale = now_ms.saturating_sub(e.last_change_ms) > CAN_STALE_AFTER_MS;
            Some((e.snap.clone(), age, stale, e.last_change_ms))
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
    // 0xFF / 0xFFFF = sensor unanswered (bus asleep / gateway silent):
    // decode to None so parked vans never render placeholders as live.
    let fuel_can_raw = match frame[18] {
        0xFF => None,
        v => Some(v),
    };
    let coolant_c = match frame[19] {
        0xFF => None,
        v => Some(v),
    };
    let map_kpa = match frame[20] {
        0xFF => None,
        v => Some(v),
    };
    let tps_pct = match frame[21] {
        0xFF => None,
        v => Some(v),
    };
    let load_raw = frame[22];
    let batt_raw = le_u16(frame, 23);
    let batt_mv = match batt_raw {
        0xFFFF => None,
        v => Some(v),
    };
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
        stale: None,
        last_changed_at: None,
    })
}

fn json_bool(v: &serde_json::Value) -> bool {
    match v {
        serde_json::Value::Bool(b) => *b,
        serde_json::Value::Number(n) => n.as_i64().map(|i| i != 0).unwrap_or(false),
        _ => false,
    }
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
    // `batt` is volts in JSON (e.g. 14.2) → mV. Absent = unanswered bus:
    // None, never a fake 14100 the way a parked van would otherwise wear
    // a permanent "charging" badge.
    let batt_mv: Option<u16> = match v.get("batt") {
        Some(serde_json::Value::Number(n)) => {
            let volts = n.as_f64().unwrap_or(0.0);
            // Heuristic: values > 100 are already mV (some loggers).
            Some(if volts > 100.0 {
                volts as u16
            } else {
                (volts * 1000.0).round() as u16
            })
        }
        _ => None,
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
        fuel_can_raw: v.get("fuel").and_then(|x| x.as_u64()).map(|n| n as u8),
        coolant_c: v.get("clt").and_then(|x| x.as_u64()).map(|n| n as u8),
        map_kpa: v.get("map").and_then(|x| x.as_u64()).map(|n| n as u8),
        tps_pct: v.get("tps").and_then(|x| x.as_u64()).map(|n| n as u8),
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
        stale: None,
        last_changed_at: None,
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
        assert_eq!(s.fuel_can_raw, Some(42));
        assert_eq!(s.coolant_c, Some(94));
        assert_eq!(s.map_kpa, Some(164));
        assert_eq!(s.tps_pct, Some(32));
        assert_eq!(s.engine_load_pct, Some(58));
        assert_eq!(s.batt_mv, Some(14200));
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
        assert_eq!(s.batt_mv, Some(14200));
        assert_eq!(s.fuel_can_raw, Some(40));
        assert_eq!(s.coolant_c, Some(90));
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
    fn binary_sentinels_decode_to_none() {
        // Parked-bus frame: firmware sends 0xFF/0xFFFF for unanswered UDS.
        let mut f = build_test_frame();
        f[18] = 0xFF; // fuel
        f[19] = 0xFF; // coolant
        f[20] = 0xFF; // map
        f[21] = 0xFF; // tps
        f[22] = 0xFF; // load
        f[23..25].copy_from_slice(&0xFFFFu16.to_le_bytes()); // batt
        let mut xor: u8 = 0;
        for x in &f[0..31] {
            xor ^= *x;
        }
        f[31] = xor;
        let s = decode_binary(&f, 0).unwrap();
        assert_eq!(s.fuel_can_raw, None);
        assert_eq!(s.coolant_c, None);
        assert_eq!(s.map_kpa, None);
        assert_eq!(s.tps_pct, None);
        assert_eq!(s.engine_load_pct, None);
        assert_eq!(s.batt_mv, None);
        // Live fields survive: odo/spd/seq still decode.
        assert!((s.odo_can_km - 141920.0).abs() < 1e-9);
        assert_eq!(s.seq, 1234);
    }

    #[test]
    fn json_missing_fields_decode_to_none_not_defaults() {
        // A heartbeat with only transport fields must not fabricate a hot
        // charging engine (the old 14100/94/42/1 defaults did exactly that).
        let s = decode_json(br#"{"seq":7,"spd":0.0,"odo":142816.7}"#, 999).unwrap();
        assert_eq!(s.batt_mv, None);
        assert_eq!(s.coolant_c, None);
        assert_eq!(s.fuel_can_raw, None);
        assert_eq!(s.tps_pct, None);
        assert_eq!(s.map_kpa, None);
        assert_eq!(s.rpm, None);
        assert!(!s.obd_ok);
        assert!((s.odo_can_km - 142816.7).abs() < 1e-9);
    }

    #[test]
    fn freeze_detection_flags_identical_runs() {
        let cache = CanCache::new();
        let t0 = 1_700_000_000_000u64;
        // Three identical 5-minute heartbeats: last change stays at t0.
        for i in 0..3 {
            let mut s = decode_binary(&build_test_frame(), t0 + i * 300_000).unwrap();
            s.arrival_ms = t0 + i * 300_000;
            cache.insert("v".to_string(), s);
        }
        assert_eq!(cache.last_changed_at("v"), Some(t0));
        assert!(!cache.is_stale("v", t0 + CAN_STALE_AFTER_MS));
        assert!(cache.is_stale("v", t0 + CAN_STALE_AFTER_MS + 1));
        // One changed frame refreshes the run...
        let mut changed = decode_binary(&build_test_frame(), t0 + 900_000).unwrap();
        changed.arrival_ms = t0 + 900_000;
        changed.coolant_c = Some(91);
        cache.insert("v".to_string(), changed);
        assert_eq!(cache.last_changed_at("v"), Some(t0 + 900_000));
        assert!(!cache.is_stale("v", t0 + 900_000 + CAN_STALE_AFTER_MS - 1));
        // ...and a seq reset with identical content does NOT refresh it.
        let mut reboot = decode_binary(&build_test_frame(), t0 + 1_200_000).unwrap();
        reboot.arrival_ms = t0 + 1_200_000;
        reboot.seq = 1;
        reboot.coolant_c = Some(91);
        cache.insert("v".to_string(), reboot);
        assert_eq!(cache.last_changed_at("v"), Some(t0 + 900_000));
        assert!(cache.is_stale("v", t0 + 900_000 + CAN_STALE_AFTER_MS + 1));
    }

    #[test]
    fn history_marking_labels_frozen_runs() {
        let t0 = 1_700_000_000_000u64;
        let mut snaps: Vec<CanSnapshot> = (0..4)
            .map(|i| {
                let mut s = decode_binary(&build_test_frame(), t0 + i * 300_000).unwrap();
                s.arrival_ms = t0 + i * 300_000;
                s
            })
            .collect();
        // 15-minute identical run (4 x 5 min) exceeds the 10-minute gate.
        mark_history_stale(&mut snaps);
        assert!(snaps.iter().all(|s| s.stale == Some(true)));
        assert!(snaps.iter().all(|s| s.last_changed_at == Some(t0)));
        // A changed tail frame stays fresh.
        let mut tail = decode_binary(&build_test_frame(), t0 + 1_200_000).unwrap();
        tail.arrival_ms = t0 + 1_200_000;
        tail.coolant_c = Some(80);
        snaps.push(tail);
        mark_history_stale(&mut snaps);
        assert_eq!(snaps.last().unwrap().stale, Some(false));
    }

    #[test]
    fn history_cross_matching_flags_flapping_placeholders() {
        let t0 = 1_700_000_000_000u64;
        // Long frozen run, then two live frames, then ONE placeholder frame
        // flapping back to the frozen payload (session dropout): the loan
        // row matches a known-stale fingerprint, so it is labeled too.
        let mut snaps: Vec<CanSnapshot> = (0..4)
            .map(|i| {
                let mut s = decode_binary(&build_test_frame(), t0 + i * 300_000).unwrap();
                s.arrival_ms = t0 + i * 300_000;
                s
            })
            .collect();
        for i in 4..6 {
            let mut s = decode_binary(&build_test_frame(), t0 + i * 300_000).unwrap();
            s.arrival_ms = t0 + i * 300_000;
            s.coolant_c = Some(80);
            s.batt_mv = Some(13300);
            snaps.push(s);
        }
        let mut flap = decode_binary(&build_test_frame(), t0 + 1_800_000).unwrap();
        flap.arrival_ms = t0 + 1_800_000;
        snaps.push(flap);
        mark_history_stale(&mut snaps);
        assert_eq!(snaps[5].stale, Some(false));
        assert_eq!(snaps[6].stale, Some(true));
        assert_eq!(snaps[6].last_changed_at, Some(t0));
    }

    #[test]
    fn fingerprint_ignores_odo_creep() {
        let mut a = decode_binary(&build_test_frame(), 1000).unwrap();
        let mut b = decode_binary(&build_test_frame(), 2000).unwrap();
        assert_eq!(a.engine_fingerprint(), b.engine_fingerprint());
        // Ghost mileage must not refresh the freeze verdict...
        b.odo_can_km = 142831.1;
        assert_eq!(a.engine_fingerprint(), b.engine_fingerprint());
        // ...but any real engine change must.
        b.coolant_c = Some(65);
        assert_ne!(a.engine_fingerprint(), b.engine_fingerprint());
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
