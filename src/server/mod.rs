//! Tokio TCP server for Teltonika tracker connections.
//!
//! Flow per connection:
//!   1. Read tracker IMEI (ASCII digits) from the stream.
//!   2. Reply with login ACK (0x01 = ok).
//!   3. Loop: read AVL packets (Codec 8 and Codec 8 Extended), parse them,
//!      persist positions, send data ACK, broadcast position + events
//!      (overspeed, idle, geofence enter/exit) to WebSocket dashboard clients.

use std::collections::HashMap;
use std::sync::{Arc, Mutex};
use tokio::io::{AsyncReadExt, AsyncWriteExt};
use tokio::net::{TcpListener, TcpStream};
use tokio::net::tcp::{OwnedReadHalf, OwnedWriteHalf};
use bytes::{Buf, BytesMut};
use tokio::sync::{broadcast, mpsc, oneshot};
use crate::protocol::{
    build_data_ack, build_login_ack, parse_avl_packet, parse_avl_packet_genuine,
    parse_avl_packet_lenient, ProtocolError, CODEC_8_EXT,
};
use crate::protocol::codec12;
use crate::storage::SqliteStorage;
use crate::ws::{CommandRegistry, PendingCommand, ServerMessage};

/// Address the TCP listener binds to.
pub const LISTEN_ADDR: &str = "0.0.0.0:8082";

/// TCP listen address, overridable with `GPS_TRACKER_TCP_ADDR` (useful for tests).
pub fn listen_addr() -> String {
    std::env::var("GPS_TRACKER_TCP_ADDR").unwrap_or_else(|_| LISTEN_ADDR.to_string())
}

/// Default idle threshold in minutes when settings are unavailable.
const DEFAULT_IDLE_MINUTES: i64 = 15;

/// Speed at/below which a device counts as stationary for idle detection.
const IDLE_SPEED_KMH: u16 = 3;

/// Maximum bytes to buffer while hunting for the IMEI.
const IMEI_MAX_BYTES: usize = 64;

/// Tracks whether a device is currently inside each geofence.
/// Key: (imei, geofence_id), Value: inside?
type GeofenceState = Arc<Mutex<HashMap<(String, i64), bool>>>;

/// Tracks stationary periods for live idle alerts.
/// Key: imei. Value: (start_ms, lat_sum, lon_sum, count, notified).
type IdleState = Arc<Mutex<HashMap<String, (u64, f64, f64, usize, bool)>>>;

/// Run the TCP listener forever.
pub async fn run(
    storage: Arc<Mutex<SqliteStorage>>,
    tx: broadcast::Sender<ServerMessage>,
    can_cache: crate::can_mqtt::CanCache,
    commands: CommandRegistry,
) -> Result<(), Box<dyn std::error::Error>> {
    let listen_addr = listen_addr();
    let listener = TcpListener::bind(&listen_addr).await?;
    println!("Teltonika TCP server listening on {}", listen_addr);

    let geofence_state: GeofenceState = Arc::new(Mutex::new(HashMap::new()));
    let idle_state: IdleState = Arc::new(Mutex::new(HashMap::new()));

    // Background watchdog: parked / dead trackers that never (re)connect
    // would otherwise age silently. Sweep every minute and emit one
    // `offline` event per silent device (deduped on the latest event).
    {
        let storage = Arc::clone(&storage);
        let tx = tx.clone();
        tokio::spawn(async move { offline_watchdog(storage, tx).await });
    }

    loop {
        let (socket, peer) = listener.accept().await?;
        let storage = Arc::clone(&storage);
        let tx = tx.clone();
        let gf_state = Arc::clone(&geofence_state);
        let id_state = Arc::clone(&idle_state);
        let can_cache = can_cache.clone();
        let commands = Arc::clone(&commands);
        tokio::spawn(async move {
            if let Err(e) = handle_connection(socket, storage, tx, gf_state, id_state, can_cache, commands).await {
                eprintln!("connection from {} error: {}", peer, e);
            }
        });
    }
}

/// Seconds since `devices.last_seen` (`%Y-%m-%d %H:%M:%S` UTC).
/// None when the timestamp cannot be parsed.
fn offline_age_secs(last_seen: &str, now_secs: i64) -> Option<i64> {
    chrono::NaiveDateTime::parse_from_str(last_seen, "%Y-%m-%d %H:%M:%S")
        .ok()
        .map(|ndt| now_secs - ndt.and_utc().timestamp())
}

/// Background watchdog: emit one `offline` event per device silent longer
/// than the configured online timeout, so parked / dead trackers surface in
/// the activity feed and over WebSocket instead of aging silently.
/// Dedups on the latest stored event (no repeat while still silent); the next
/// login emits `online` again as before.
async fn offline_watchdog(
    storage: Arc<Mutex<SqliteStorage>>,
    tx: broadcast::Sender<ServerMessage>,
) {
    let mut interval = tokio::time::interval(std::time::Duration::from_secs(60));
    loop {
        interval.tick().await;
        let due: Vec<(String, String, Option<i64>)> = {
            let guard = storage.lock().unwrap();
            match guard.get_devices() {
                Ok(devs) => devs
                    .into_iter()
                    .filter(|d| !d.online)
                    .filter(|d| {
                        // Already flagged while silent: stay quiet until it
                        // reconnects (login emits `online`) or new data lands.
                        guard
                            .get_events(Some(&d.imei), 1)
                            .map(|evs| {
                                evs.first().map(|e| e.r#type.as_str()) != Some("offline")
                            })
                            .unwrap_or(true)
                    })
                    .map(|d| {
                        let now = chrono::Utc::now().timestamp();
                        let age = offline_age_secs(&d.last_seen, now);
                        (d.imei, d.last_seen, age)
                    })
                    .collect(),
                Err(e) => {
                    eprintln!("offline watchdog: get_devices failed: {}", e);
                    vec![]
                }
            }
        };
        if due.is_empty() {
            continue;
        }
        let now_ms = chrono::Utc::now().timestamp_millis() as u64;
        for (imei, last_seen, age) in due {
            let message = match age {
                Some(s) if s >= 0 && !last_seen.starts_with("1970-") => {
                    let m = s / 60;
                    let age_txt = if m >= 60 {
                        format!("{}h {}m", m / 60, m % 60)
                    } else if m >= 1 {
                        format!("{}m", m)
                    } else {
                        format!("{}s", s.max(0))
                    };
                    format!(
                        "Device {} silent for {} (tracker offline, last seen {})",
                        imei, age_txt, last_seen
                    )
                }
                _ => format!(
                    "Device {} registered but never connected (tracker offline)",
                    imei
                ),
            };
            emit_event(&storage, &tx, &imei, "offline", &message, now_ms);
            println!("[{}] tracker offline (watchdog)", imei);
        }
    }
}

/// Persist an event and broadcast it to WebSocket clients.
fn emit_event(
    storage: &Arc<Mutex<SqliteStorage>>,
    tx: &broadcast::Sender<ServerMessage>,
    imei: &str,
    etype: &str,
    message: &str,
    timestamp_ms: u64,
) {
    {
        let guard = storage.lock().unwrap();
        let _ = guard.create_event(imei, etype, message, timestamp_ms);
    }
    let evt = serde_json::json!({
        "type": "event",
        "data": {
            "imei": imei,
            "type": etype,
            "message": message,
            "timestamp_ms": timestamp_ms,
            "created_at": chrono::Utc::now().to_rfc3339()
        }
    });
    let _ = tx.send(ServerMessage::Event {
        imei: imei.to_string(),
        payload: evt.to_string(),
    });
}

/// Check geofences for enter/exit transitions and emit events.
fn check_geofences(
    storage: &Arc<Mutex<SqliteStorage>>,
    tx: &broadcast::Sender<ServerMessage>,
    gf_state: &GeofenceState,
    imei: &str,
    lat: f64,
    lon: f64,
    timestamp_ms: u64,
) {
    // Load geofences from storage.
    let geofences = {
        let guard = storage.lock().unwrap();
        guard.get_geofences().unwrap_or_default()
    };

    for gf in geofences {
        let Some(id) = gf.id else { continue };
        let inside = crate::geo::point_in_geojson(lat, lon, &gf.geojson);

        let key = (imei.to_string(), id);
        let prev = {
            let mut states = gf_state.lock().unwrap();
            let prev = states.get(&key).copied();
            states.insert(key, inside);
            prev
        };

        // Only emit on a transition. First observation inside counts as "enter".
        let transitioned = match prev {
            Some(p) => p != inside,
            None => inside,
        };
        if transitioned {
            if inside {
                emit_event(
                    storage,
                    tx,
                    imei,
                    "geofence_enter",
                    &format!("Entered geofence '{}'", gf.name),
                    timestamp_ms,
                );
            } else if prev == Some(true) {
                emit_event(
                    storage,
                    tx,
                    imei,
                    "geofence_exit",
                    &format!("Exited geofence '{}'", gf.name),
                    timestamp_ms,
                );
            }
        }
    }
}

/// Check stationary time and emit idle / idle_end events.
fn check_idle(
    storage: &Arc<Mutex<SqliteStorage>>,
    tx: &broadcast::Sender<ServerMessage>,
    idle_state: &IdleState,
    imei: &str,
    lat: f64,
    lon: f64,
    speed: u16,
    timestamp_ms: u64,
    threshold_minutes: i64,
) {
    let threshold_ms = (threshold_minutes.max(5).min(180) as u64) * 60_000;
    if speed > IDLE_SPEED_KMH {
        let had_alert = {
            let mut states = idle_state.lock().unwrap();
            states.remove(imei).map(|(_, _, _, _, notified)| notified)
        };
        if had_alert == Some(true) {
            emit_event(
                storage,
                tx,
                imei,
                "idle_end",
                &format!("Device {} moving again after idle", imei),
                timestamp_ms,
            );
        }
        return;
    }
    let (start_ms, notified) = {
        let mut states = idle_state.lock().unwrap();
        let entry = states
            .entry(imei.to_string())
            .or_insert((timestamp_ms, 0.0, 0.0, 0, false));
        entry.1 += lat;
        entry.2 += lon;
        entry.3 += 1;
        // Guard against out-of-order tracker timestamps.
        if timestamp_ms < entry.0 {
            entry.0 = timestamp_ms;
        }
        (entry.0, entry.4)
    };
    let elapsed = timestamp_ms.saturating_sub(start_ms);
    if !notified && elapsed >= threshold_ms {
        {
            let mut states = idle_state.lock().unwrap();
            if let Some(e) = states.get_mut(imei) {
                e.4 = true;
            }
        }
        let mins = elapsed / 60_000;
        emit_event(
            storage,
            tx,
            imei,
            "idle",
            &format!(
                "Idle alert: {} stationary for {} min near {:.5},{:.5}",
                imei, mins, lat, lon
            ),
            timestamp_ms,
        );
    }
}

/// Attach the latest fresh ESP32 CAN snapshot (if any) to a Teltonika GPS
/// position. GPS fields (`lat/lon/alt/angle/sats/speed`, AVL `odometer_m`,
/// `fuel_level`, voltages, `gsm_signal`) always win; CAN only fills the
/// `can_*` columns + `can` JSON. AVL ignition (`239`) is authoritative and
/// never synthesized: a missing 239 stays missing so no display ever shows
/// a guessed ignition state.
pub(crate) fn enrich_position(
    pos: &mut crate::storage::Position,
    imei: &str,
    can_cache: &crate::can_mqtt::CanCache,
) {
    let max_age = crate::can_mqtt::can_max_age_ms();
    let now = crate::can_mqtt::now_ms();
    // Buffered AVL batches carry old GPS timestamps: a current CAN snapshot
    // must not be fanned out across minutes of history (it froze
    // avg_rpm to one value for whole trips, e.g. trip 25 avg==max==1845).
    // Only live points get CAN; replayed history stays pure-GPS.
    if now.saturating_sub(pos.timestamp_ms) > max_age {
        return;
    }
    let Some((snap, age, stale, _changed)) =
        can_cache.lookup_enrich(imei, now, max_age)
    else {
        return;
    };
    pos.can_stale = Some(stale);
    if stale {
        // Frozen heartbeat (parked bus asleep): the engine telemetry is a
        // latched repeat, not a live read. Expose the last-known odometer
        // (RENAULT has no AVL odo) but redact every engine field so no UI
        // or report can render 14.1 V / 94 °C as current state. Wheel speed
        // is dropped from the JSON too — a latched non-zero speed (stuck
        // 21.6 km/h from the smoothing filter) must never override the GPS
        // speed, which stays the motion authority.
        let mut redacted = snap.clone();
        redacted.rpm = None;
        redacted.batt_mv = None;
        redacted.coolant_c = None;
        redacted.fuel_can_raw = None;
        redacted.tps_pct = None;
        redacted.map_kpa = None;
        redacted.engine_load_pct = None;
        redacted.maf = None;
        redacted.rail_bar = None;
        redacted.stale = Some(true);
        let mut redacted_json = serde_json::to_value(&redacted).ok();
        if let Some(obj) = redacted_json
            .as_mut()
            .and_then(|v| v.as_object_mut())
        {
            obj.remove("spd_can");
        }
        pos.odo_can_km = Some(redacted.odo_can_km);
        pos.can_age_ms = Some(age as i64);
        pos.can = redacted_json;
        return;
    }
    pos.rpm = snap.rpm.map(|v| v as i64);
    pos.coolant_c = snap.coolant_c.map(|v| v as i64);
    pos.tps_pct = snap.tps_pct.map(|v| v as f64);
    pos.spd_can = Some(snap.spd_can);
    pos.odo_can_km = Some(snap.odo_can_km);
    pos.handbrake = Some(if snap.handbrake { 1 } else { 0 });
    pos.footbrake = Some(if snap.footbrake { 1 } else { 0 });
    pos.can_age_ms = Some(age as i64);
    pos.can = serde_json::to_value(&snap).ok();
}

/// Persist every record of a parsed AVL packet: store each position, run
/// overspeed/idle/geofence detection, broadcast to WebSocket clients, then
/// ACK the tracker once with the record count (Teltonika flow control).
/// Previously only the last record of a batch was kept, which left sparse
/// straight-line tracks in replay and history.
async fn handle_records(
    proto_positions: Vec<crate::protocol::Position>,
    storage: &Arc<Mutex<SqliteStorage>>,
    tx: &broadcast::Sender<ServerMessage>,
    gf_state: &GeofenceState,
    idle_state: &IdleState,
    imei: &str,
    writer: &Arc<tokio::sync::Mutex<OwnedWriteHalf>>,
    can_cache: &crate::can_mqtt::CanCache,
) -> Result<(), Box<dyn std::error::Error>> {
    let count = proto_positions.len().min(255) as u8;
    for proto_pos in &proto_positions {
        // Convert protocol::Position -> storage::Position,
        // extracting the telemetry IO elements we care about.
        let io = &proto_pos.io;
        let mut pos = crate::storage::Position {
            imei: proto_pos.imei.clone(),
            timestamp_ms: proto_pos.timestamp_ms,
            latitude: proto_pos.latitude,
            longitude: proto_pos.longitude,
            altitude: proto_pos.altitude,
            speed: proto_pos.speed,
            angle: proto_pos.angle,
            satellites: proto_pos.satellites,
            odometer_m: io.get(&16).copied(),
            fuel_level: io
                .get(&201)
                .or_else(|| io.get(&210))
                .or_else(|| io.get(&203))
                .or_else(|| io.get(&212))
                .or_else(|| io.get(&214))
                .map(|v| *v as f64),
            device_battery_mv: io.get(&67).copied(),
            vehicle_battery_mv: io.get(&66).copied(),
            gsm_signal: io.get(&21).copied(),
            ignition: io.get(&239).copied(),
            rpm: None,
            coolant_c: None,
            tps_pct: None,
            spd_can: None,
            odo_can_km: None,
            handbrake: None,
            footbrake: None,
            can_age_ms: None,
            can_stale: None,
            can: None,
        };
        // Server-side CAN merge: no hardware/firmware change required.
        enrich_position(&mut pos, imei, can_cache);

        // Persist position (updates device heartbeat) and read the
        // current thresholds from platform settings. Invalid no-fix (0,0)
        // and exact retransmits are skipped: they are ACKed but neither
        // stored nor broadcast, so maps don't jump or stutter.
        let (overspeed_kmh, idle_minutes, stored) = {
            let guard = storage.lock().unwrap();
            let stored = guard.insert_position(&pos).unwrap_or(false);
            let s = guard.get_settings().unwrap_or_default();
            (s.overspeed_kmh, s.idle_threshold_minutes, stored)
        };

        if !stored {
            continue;
        }

        println!(
            "[{}] position lat={:.6} lon={:.6} speed={}kmh sats={}",
            imei, pos.latitude, pos.longitude, pos.speed, pos.satellites
        );

        // Broadcast position to all WebSocket dashboard clients
        let _ = tx.send(ServerMessage::Position(pos.clone()));

        // Overspeed detection
        if pos.speed > overspeed_kmh {
            emit_event(
                storage,
                tx,
                imei,
                "overspeed",
                &format!(
                    "Overspeed: {} km/h exceeds limit {} km/h",
                    pos.speed, overspeed_kmh
                ),
                pos.timestamp_ms,
            );
        }

        // Live idle detection (stationary >= threshold).
        check_idle(
            storage,
            tx,
            idle_state,
            imei,
            pos.latitude,
            pos.longitude,
            pos.speed,
            pos.timestamp_ms,
            if idle_minutes <= 0 {
                DEFAULT_IDLE_MINUTES
            } else {
                idle_minutes
            },
        );

        // Geofence enter/exit detection
        check_geofences(
            storage,
            tx,
            gf_state,
            imei,
            pos.latitude,
            pos.longitude,
            pos.timestamp_ms,
        );
    }

    // ACK: all records of the packet received
    {
        let mut w = writer.lock().await;
        w.write_all(&build_data_ack(count)).await?;
        w.flush().await?;
    }
    Ok(())
}

/// Handle a single tracker connection.
/// Multiplexes AVL telemetry with Codec 12 GPRS command replies:
/// the socket is split so AVL ACKs and Codec 12 commands share one writer,
/// while the reader drains Codec 12 `0x06` responses to the pending command
/// and AVL packets to storage. Only one in-flight command per device.
async fn handle_connection(
    socket: TcpStream,
    storage: Arc<Mutex<SqliteStorage>>,
    tx: broadcast::Sender<ServerMessage>,
    gf_state: GeofenceState,
    idle_state: IdleState,
    can_cache: crate::can_mqtt::CanCache,
    commands: CommandRegistry,
) -> Result<(), Box<dyn std::error::Error>> {
    let mut buf = BytesMut::new();

    // ---- Phase 1: IMEI login (single stream, no commands yet) ----
    let mut login_socket = socket;
    let imei = read_imei(&mut login_socket, &mut buf).await?;
    login_socket.write_all(&build_login_ack(true)).await?;
    login_socket.flush().await?;
    println!("[{}] tracker logged in", imei);

    // Split for concurrent AVL ACKs + Codec 12 command writes.
    let (mut reader, writer) = login_socket.into_split();
    let writer = Arc::new(tokio::sync::Mutex::new(writer));

    // Register this device's command channel.
    let (cmd_tx, mut cmd_rx) = mpsc::unbounded_channel::<PendingCommand>();
    {
        commands.lock().unwrap().insert(imei.clone(), cmd_tx);
    }

    emit_event(
        &storage,
        &tx,
        &imei,
        "online",
        &format!("Device {} connected", imei),
        chrono::Utc::now().timestamp_millis() as u64,
    );

    // ---- Phase 2: AVL data stream + Codec 12 replies ----
    let mut lenient_warned = false;
    let mut dump_warned = false;
    let mut pending: Option<oneshot::Sender<Result<String, String>>> = None;
    // Deadline for the in-flight command reply (cleared on response).
    let mut cmd_deadline = tokio::time::Instant::now();

    loop {
        tokio::select! {
            // --- GPRS command from HTTP API ---
            cmd = cmd_rx.recv() => {
                match cmd {
                    Some(PendingCommand { command, responder }) => {
                        if pending.is_some() {
                            let _ = responder.send(Err("device busy: another command in flight".to_string()));
                            continue;
                        }
                        let pkt = match codec12::encode_command(&command) {
                            Ok(p) => p,
                            Err(e) => {
                                let _ = responder.send(Err(e));
                                continue;
                            }
                        };
                        let write_res = {
                            let mut w = writer.lock().await;
                            async {
                                w.write_all(&pkt).await?;
                                w.flush().await?;
                                Ok::<(), std::io::Error>(())
                            }.await
                        };
                        if let Err(e) = write_res {
                            let _ = responder.send(Err(format!("write failed: {}", e)));
                            continue;
                        }
                        pending = Some(responder);
                        cmd_deadline = tokio::time::Instant::now() + std::time::Duration::from_secs(12);
                    }
                    None => break, // registry dropped; close connection
                }
            }
            // --- Tracker bytes ---
            res = reader.read_buf(&mut buf) => {
                let n = res?;
                if n == 0 {
                    break;
                }
                // Drain all complete frames from the buffer.
                loop {
                    if buf.is_empty() {
                        break;
                    }
                    // Codec 12 responses start with a 4-byte zero preamble.
                    if buf.len() >= 8 && buf[0..4] == [0, 0, 0, 0] {
                        // Peek: genuine AVL (5 zeros) vs Codec 12 (codec 0x0C at offset 8).
                        let looks_codec12 = buf.len() > 8 && buf[8] == codec12::CODEC_12;
                        if looks_codec12 {
                            match codec12::parse_response(&buf) {
                                Ok(r) => {
                                    buf.advance(r.consumed);
                                    if let Some(tx_resp) = pending.take() {
                                        let _ = tx_resp.send(Ok(r.text));
                                    }
                                    continue;
                                }
                                Err(codec12::Codec12Error::Incomplete) => break, // need more bytes
                                Err(_) => {
                                    // Corrupt Codec 12 framing: drop one byte and resync.
                                    buf.advance(1);
                                    continue;
                                }
                            }
                        }
                    }
                    match parse_avl_packet(&buf, &imei) {
                        Ok((proto_positions, consumed)) => {
                            buf.advance(consumed);
                            handle_records(proto_positions, &storage, &tx, &gf_state, &idle_state, &imei, &writer, &can_cache)
                                .await?;
                            continue;
                        }
                        Err(ProtocolError::Incomplete) => break, // need more bytes
                        Err(e) => {
                            let mut accepted = false;
                            if matches!(e, ProtocolError::CrcMismatch { .. })
                                && buf.len() > 5
                                && buf[5] == CODEC_8_EXT
                            {
                                match parse_avl_packet_lenient(&buf, &imei) {
                                    Ok((proto_positions, consumed)) => {
                                        buf.advance(consumed);
                                        if !lenient_warned {
                                            eprintln!(
                                                "[{}] accepted Codec 8 Extended packet with non-standard CRC; continuing leniently",
                                                imei
                                            );
                                            lenient_warned = true;
                                        }
                                        handle_records(
                                            proto_positions, &storage, &tx, &gf_state, &idle_state, &imei,
                                            &writer, &can_cache,
                                        )
                                        .await?;
                                        accepted = true;
                                    }
                                    Err(_) => {}
                                }
                            }
                            if accepted {
                                continue;
                            }
                            if !accepted && buf.len() >= 9 && buf.starts_with(&[0, 0, 0, 0, 0]) {
                                match parse_avl_packet_genuine(&buf, &imei) {
                                    Ok((proto_positions, consumed)) => {
                                        buf.advance(consumed);
                                        handle_records(
                                            proto_positions, &storage, &tx, &gf_state, &idle_state, &imei,
                                            &writer, &can_cache,
                                        )
                                        .await?;
                                        accepted = true;
                                    }
                                    Err(ProtocolError::Incomplete) => break, // need more bytes
                                    Err(_) => {}
                                }
                            }
                            if accepted {
                                continue;
                            }
                            eprintln!("[{}] parse error: {:?}; resyncing", imei, e);
                            if !dump_warned {
                                dump_warned = true;
                                let n = buf.len().min(96);
                                let hex: String = buf[..n]
                                    .iter()
                                    .map(|b| format!("{:02x}", b))
                                    .collect::<Vec<_>>()
                                    .join(" ");
                                eprintln!("[{}] rejected bytes ({}): {}", imei, n, hex);
                            }
                            if !buf.is_empty() {
                                buf.advance(1);
                                continue;
                            } else {
                                break;
                            }
                        }
                    }
                }
            }
            // --- Command reply timeout: fail the pending command so the next one can run ---
            _ = tokio::time::sleep_until(cmd_deadline), if pending.is_some() => {
                if let Some(tx_resp) = pending.take() {
                    let _ = tx_resp.send(Err("device response timeout".to_string()));
                }
            }
        }
    }

    // Device went offline: unregister, fail any pending command, record offline.
    {
        commands.lock().unwrap().remove(&imei);
        idle_state.lock().unwrap().remove(&imei);
    }
    if let Some(tx_resp) = pending.take() {
        let _ = tx_resp.send(Err("device disconnected".to_string()));
    }
    {
        idle_state.lock().unwrap().remove(&imei);
    }
    emit_event(
        &storage,
        &tx,
        &imei,
        "offline",
        &format!("Device {} disconnected", imei),
        chrono::Utc::now().timestamp_millis() as u64,
    );

    println!("[{}] tracker disconnected", imei);
    Ok(())
}

/// Parse one login frame from the head of `buf`.
/// Returns `(imei, bytes_to_consume)` when a complete frame is present,
/// `None` when more bytes are needed.
///
/// Accepted framings (both seen in the wild):
/// - Standard Teltonika binary: 2-byte big-endian length (10..=16) followed
///   by that many ASCII IMEI digits.
/// - Plain ASCII digits, optionally terminated by `\n`, `\r` or `\0`.
fn parse_login_frame(buf: &[u8]) -> Option<(String, usize)> {
    // Binary Teltonika login first: unambiguous length prefix.
    if buf.len() >= 2 {
        let n = u16::from_be_bytes([buf[0], buf[1]]) as usize;
        if (10..=16).contains(&n) {
            if buf.len() < 2 + n {
                return None; // wait for the rest of the IMEI
            }
            if buf[2..2 + n].iter().all(|b| b.is_ascii_digit()) {
                return Some((
                    String::from_utf8_lossy(&buf[2..2 + n]).to_string(),
                    2 + n,
                ));
            }
            // Length-plausible but non-digit payload: not a binary login,
            // fall through to the ASCII scan below.
        }
    }

    let mut imei_len = 0;
    for &b in buf.iter() {
        if b.is_ascii_digit() {
            imei_len += 1;
        } else {
            break;
        }
    }

    let has_imei = imei_len >= 10 && imei_len <= 16;
    let has_delimiter = buf
        .iter()
        .any(|b| *b == b'\n' || *b == b'\r' || *b == b'\0');

    if has_imei || (has_delimiter && imei_len > 0) {
        let imei = String::from_utf8_lossy(&buf[..imei_len]).trim().to_string();
        let end = if imei_len < buf.len() {
            let delim = buf[imei_len..]
                .iter()
                .position(|b| *b == b'\n' || *b == b'\r' || *b == b'\0')
                .unwrap_or(0);
            imei_len + delim
        } else {
            imei_len
        };
        return Some((imei, end));
    }

    None
}

/// Read the tracker IMEI from the stream.
async fn read_imei(
    socket: &mut TcpStream,
    buf: &mut BytesMut,
) -> Result<String, Box<dyn std::error::Error>> {
    loop {
        if let Some((imei, end)) = parse_login_frame(buf) {
            buf.advance(end);
            return Ok(imei);
        }

        if buf.len() > IMEI_MAX_BYTES {
            return Err("IMEI too long / malformed login".into());
        }

        let n = socket.read_buf(buf).await?;
        if n == 0 {
            return Err("tracker disconnected during login".into());
        }
    }
}

#[cfg(test)]
mod login_tests {
    use super::parse_login_frame;

    #[test]
    fn binary_teltonika_login() {
        // Standard hardware framing: u16 BE length + ASCII IMEI.
        let mut buf = vec![0x00, 0x0F];
        buf.extend_from_slice(b"867857031213783");
        let (imei, used) = parse_login_frame(&buf).expect("binary login parses");
        assert_eq!(imei, "867857031213783");
        assert_eq!(used, 17);
    }

    #[test]
    fn binary_login_waits_for_full_imei() {
        assert!(parse_login_frame(&[0x00, 0x0F, b'8', b'6']).is_none());
    }

    #[test]
    fn ascii_login_with_newline() {
        let (imei, used) = parse_login_frame(b"350317170767788\n").expect("ascii login parses");
        assert_eq!(imei, "350317170767788");
        assert_eq!(used, 15);
    }

    #[test]
    fn ascii_login_bare_digits() {
        let (imei, _) =
            parse_login_frame(b"867857031213783").expect("bare digits parse");
        assert_eq!(imei, "867857031213783");
    }

    #[test]
    fn garbage_waits_or_rejects_without_panic() {
        // Must not parse, must not panic — caller keeps reading / errors on cap.
        assert!(parse_login_frame(b"\x00\x00").is_none());
        assert!(parse_login_frame(b"abc").is_none());
    }
}

#[cfg(test)]
mod enrich_tests {
    use super::enrich_position;
    use crate::can_mqtt::{now_ms, CanCache, CanSnapshot};

    fn avl_position() -> crate::storage::Position {
        crate::storage::Position {
            imei: "867857031213783".to_string(),
            timestamp_ms: now_ms(),
            latitude: 31.97,
            longitude: -6.57,
            altitude: 50,
            speed: 42,
            angle: 90,
            satellites: 9,
            odometer_m: Some(115_488_039),
            fuel_level: Some(30.0),
            device_battery_mv: Some(4000),
            vehicle_battery_mv: Some(14200),
            gsm_signal: Some(4),
            ignition: None,
            rpm: None,
            coolant_c: None,
            tps_pct: None,
            spd_can: None,
            odo_can_km: None,
            handbrake: None,
            footbrake: None,
            can_age_ms: None,
            can_stale: None,
            can: None,
        }
    }

    fn snap(arrival_ms: u64) -> CanSnapshot {
        let mut s = crate::can_mqtt::decode_binary(&crate::can_mqtt::build_test_frame(), arrival_ms)
            .expect("golden frame");
        s.arrival_ms = arrival_ms;
        s
    }

    #[test]
    fn fresh_snapshot_enriches_typed_columns() {
        let cache = CanCache::new();
        let t = now_ms();
        cache.insert("867857031213783".to_string(), snap(t));
        let mut pos = avl_position();
        enrich_position(&mut pos, "867857031213783", &cache);
        // GPS/AVL fields win.
        assert_eq!(pos.latitude, 31.97);
        assert_eq!(pos.speed, 42);
        assert_eq!(pos.odometer_m, Some(115_488_039));
        // CAN fills typed columns.
        assert_eq!(pos.rpm, Some(1980));
        assert_eq!(pos.coolant_c, Some(94));
        assert_eq!(pos.tps_pct, Some(32.0));
        assert_eq!(pos.spd_can, Some(74.0));
        assert_eq!(pos.handbrake, Some(1));
        assert_eq!(pos.footbrake, Some(0));
        assert!(pos.can_age_ms.unwrap() < 30_000);
        assert!(pos.can.is_some());
        // AVL 239 absent → stays missing, never synthesized from CAN.
        assert_eq!(pos.ignition, None);
        assert_eq!(pos.can.as_ref().unwrap()["seq"], serde_json::json!(1234));
    }

    #[test]
    fn avl_ignition_wins_over_can() {
        let cache = CanCache::new();
        let t = now_ms();
        cache.insert("867857031213783".to_string(), snap(t));
        let mut pos = avl_position();
        pos.ignition = Some(0);
        enrich_position(&mut pos, "867857031213783", &cache);
        assert_eq!(pos.ignition, Some(0));
    }

    #[test]
    fn stale_snapshot_ignored() {
        let cache = CanCache::new();
        let t = now_ms().saturating_sub(60_000);
        cache.insert("867857031213783".to_string(), snap(t));
        let mut pos = avl_position();
        enrich_position(&mut pos, "867857031213783", &cache);
        assert_eq!(pos.rpm, None);
        assert_eq!(pos.can, None);
        assert_eq!(pos.can_age_ms, None);
        assert_eq!(pos.ignition, None);
    }

    #[test]
    fn buffered_gps_batch_not_enriched_with_live_can() {
        // Tracker replaying 10 min old fixes must not inherit the live
        // CAN snapshot (previously froze avg_rpm for whole trips).
        let cache = CanCache::new();
        let t = now_ms();
        cache.insert("867857031213783".to_string(), snap(t));
        let mut pos = avl_position();
        pos.timestamp_ms = t.saturating_sub(600_000);
        enrich_position(&mut pos, "867857031213783", &cache);
        assert_eq!(pos.rpm, None);
        assert_eq!(pos.can, None);
    }

    #[test]
    fn unknown_imei_not_enriched() {
        let cache = CanCache::new();
        let t = now_ms();
        cache.insert("other".to_string(), snap(t));
        let mut pos = avl_position();
        enrich_position(&mut pos, "867857031213783", &cache);
        assert_eq!(pos.rpm, None);
    }

    #[test]
    fn frozen_heartbeat_redacts_engine_fields_but_keeps_odo() {
        use crate::can_mqtt::CAN_STALE_AFTER_MS;
        let cache = CanCache::new();
        let t = now_ms();
        // Three identical heartbeats 5.5 min apart, newest arrival-fresh:
        // content frozen for 11 min > 10 min gate, arrival age ~0.
        for i in 0..3 {
            let a = t.saturating_sub((2 - i) as u64 * 330_000);
            let s = snap(a);
            cache.insert("867857031213783".to_string(), s);
        }
        assert!(cache.is_stale("867857031213783", t));
        let mut pos = avl_position();
        pos.timestamp_ms = t;
        enrich_position(&mut pos, "867857031213783", &cache);
        // Last-known odo survives (RENAULT has no AVL odo); engine fields
        // must not render as live.
        assert_eq!(pos.can_stale, Some(true));
        assert_eq!(pos.odo_can_km, Some(141920.0));
        assert_eq!(pos.coolant_c, None);
        assert_eq!(pos.rpm, None);
        assert_eq!(pos.tps_pct, None);
        let can = pos.can.expect("stale attach keeps context json");
        assert_eq!(can.get("coolant_c"), None);
        assert_eq!(can.get("batt_mv"), None);
        assert_eq!(can.get("spd_can"), None);
        assert_eq!(can.get("odo_can_km"), Some(&serde_json::json!(141920.0)));
        assert_eq!(can.get("stale"), Some(&serde_json::json!(true)));
        assert!(CAN_STALE_AFTER_MS >= 600_000);
    }

    #[test]
    fn ghost_odo_does_not_refresh_freeze() {
        use crate::can_mqtt::{CAN_STALE_AFTER_MS, CanSnapshot};
        // A latched speed integrator creeps the odo while parked (ghost
        // mileage). odo is excluded from the fingerprint, so the engine
        // freeze is still detected.
        let cache = CanCache::new();
        let t = now_ms();
        for i in 0..3 {
            let a = t.saturating_sub((2 - i) as u64 * 330_000);
            let mut s: CanSnapshot = snap(a);
            s.odo_can_km = 142816.7 + i as f64 * 1.8;
            cache.insert("867857031213783".to_string(), s);
        }
        assert!(cache.is_stale("867857031213783", t));
        // ...while a real change (coolant moves a degree) refreshes it.
        let mut live = snap(t);
        live.coolant_c = Some(65);
        cache.insert("867857031213783".to_string(), live);
        assert!(!cache.is_stale("867857031213783", t));
        assert_eq!(
            cache.last_changed_at("867857031213783"),
            Some(t),
            "gate={CAN_STALE_AFTER_MS}"
        );
    }
}

#[cfg(test)]
mod commands_tests {
    use super::*;
    use crate::ws::{CommandRegistry, PendingCommand};

    fn empty_registry() -> CommandRegistry {
        Arc::new(Mutex::new(HashMap::new()))
    }

    #[test]
    fn offline_lookup_yields_none() {
        let reg = empty_registry();
        assert!(reg.lock().unwrap().get("867857031213783").is_none());
    }

    #[test]
    fn offline_age_parses_last_seen() {
        // 2026-12-03 18:42:32 UTC -> 2026-12-05 11:44:55 UTC = 148943 s.
        let then = chrono::NaiveDateTime::parse_from_str(
            "2026-12-03 18:42:32",
            "%Y-%m-%d %H:%M:%S",
        )
        .unwrap()
        .and_utc()
        .timestamp();
        let now = chrono::NaiveDateTime::parse_from_str(
            "2026-12-05 11:44:55",
            "%Y-%m-%d %H:%M:%S",
        )
        .unwrap()
        .and_utc()
        .timestamp();
        assert_eq!(offline_age_secs("2026-12-03 18:42:32", now), Some(now - then));
        assert_eq!(offline_age_secs("not-a-time", now), None);
        assert_eq!(offline_age_secs("2026-12-05 11:44:55", now), Some(0));
    }

    #[test]
    fn register_and_unregister_device() {
        let reg = empty_registry();
        let (tx, _rx) = mpsc::unbounded_channel::<PendingCommand>();
        reg.lock()
            .unwrap()
            .insert("867857031213783".to_string(), tx);
        assert!(reg.lock().unwrap().contains_key("867857031213783"));
        reg.lock().unwrap().remove("867857031213783");
        assert!(reg.lock().unwrap().get("867857031213783").is_none());
    }

    #[test]
    fn encode_rejects_bad_commands_before_socket() {
        assert!(codec12::encode_command("").is_err());
        assert!(codec12::encode_command(&"x".repeat(501)).is_err());
    }

    #[tokio::test]
    async fn pending_command_times_out_without_reply() {
        let (_tx, rx) = oneshot::channel::<Result<String, String>>();
        // No reply ever sent: 50ms timeout stands in for the 10s API timeout.
        let res =
            tokio::time::timeout(std::time::Duration::from_millis(50), rx).await;
        assert!(res.is_err());
    }

    #[tokio::test]
    async fn pending_command_resolves_on_reply() {
        let (tx, rx) = oneshot::channel::<Result<String, String>>();
        tx.send(Ok("getinfo reply".to_string())).unwrap();
        let res =
            tokio::time::timeout(std::time::Duration::from_secs(1), rx).await;
        assert_eq!(
            res.expect("no timeout")
                .expect("sender alive")
                .expect("ok reply"),
            "getinfo reply"
        );
    }
}
