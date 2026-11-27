//! Teltonika AVL protocol implementation.
//!
//! This module implements a minimal subset of the Teltonika AVL TCP protocol
//! used by Teltonika GPS trackers (FMB, FMX, etc.).
//!
//! Packet structure (TCP stream):
//!   [Preamble: 1 byte 0x00]
//!   [Data Length: 4 bytes big-endian u32]  (covers everything after this field up to & including CRC)
//!   [Codec ID: 1 byte]                     (0x08 = Codec 8, 0x8E = Codec 8 Extended)
//!   [Number of Records: 1 byte]
//!   [Records: variable]
//!   [CRC16: 2 bytes]                       (CRC-16/CCITT-FALSE, poly 0x1021, init 0xFFFF)
//!
//! Codec 8 Extended is identical except the IO section uses 2-byte IO IDs
//! and 2-byte counts/event ID (plain Codec 8 uses 1 byte for those).
//!
//! Login sequence:
//!   Tracker connects and sends its IMEI as ASCII (e.g. "356913032041875").
//!   Server replies with 1 byte: 0x01 = OK, 0x00 = reject.

use bytes::BufMut;
use std::collections::BTreeMap;

/// A parsed GPS position coming from a tracker.
#[derive(Debug, Clone, serde::Serialize)]
pub struct Position {
    pub imei: String,
    pub timestamp_ms: u64,      // milliseconds since Unix epoch
    pub latitude: f64,          // degrees
    pub longitude: f64,         // degrees
    pub altitude: i16,          // meters
    pub speed: u16,             // km/h
    pub angle: u16,             // degrees
    pub satellites: u8,
    /// Raw Teltonika AVL IO elements (AVL ID -> value), e.g. 16=odometer,
    /// 21=GSM signal, 66=external voltage, 67=battery voltage.
    /// IDs are u16 because Codec 8 Extended supports IDs above 255.
    #[serde(skip)]
    pub io: BTreeMap<u16, i64>,
}

/// Login acknowledgment byte sent by the server.
pub const LOGIN_ACK_OK: u8 = 0x01;
pub const LOGIN_ACK_FAIL: u8 = 0x00;

/// Codec IDs.
pub const CODEC_8: u8 = 0x08;
/// Codec 8 Extended: same records, but IO IDs/counts are 2 bytes wide.
pub const CODEC_8_EXT: u8 = 0x8E;

/// Teltonika protocol preamble byte.
pub const PREAMBLE: u8 = 0x00;

/// Errors returned while parsing AVL data.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum ProtocolError {
    /// Not enough bytes in the buffer to complete a field.
    Incomplete,
    /// Bad preamble byte.
    BadPreamble,
    /// Unsupported codec id.
    UnsupportedCodec(u8),
    /// CRC mismatch between computed and stored value.
    CrcMismatch { expected: u16, found: u16 },
    /// Malformed record (bad length, truncated, etc.).
    MalformedRecord,
}

/// CRC-16/CCITT-FALSE (poly 0x1021, init 0xFFFF, no reflection).
pub fn crc16_ccitt(data: &[u8]) -> u16 {
    let mut crc: u16 = 0xFFFF;
    for &byte in data {
        crc ^= (byte as u16) << 8;
        for _ in 0..8 {
            if crc & 0x8000 != 0 {
                crc = (crc << 1) ^ 0x1021;
            } else {
                crc <<= 1;
            }
        }
    }
    crc
}

/// Encode a Codec-8 AVL packet containing one GPS record.
/// Used to build synthetic test packets for a mock tracker.
pub fn encode_codec8_packet(pos: &Position) -> Vec<u8> {
    let mut payload = bytes::BytesMut::new();

    // Codec ID
    payload.put_u8(CODEC_8);
    // Number of records
    payload.put_u8(1);

    // ---- Record ----
    // Timestamp (8 bytes, ms since epoch)
    payload.put_u64(pos.timestamp_ms);
    // Priority (1 byte)
    payload.put_u8(0);
    // GPS element length (1 byte) = bytes following this length byte
    let gps_len: u8 = 15; // lon(4)+lat(4)+alt(2)+angle(2)+sats(1)+speed(2)
    payload.put_u8(gps_len);
    // Longitude (i32, 1e-7 deg)
    payload.put_i32((pos.longitude * 1e7) as i32);
    // Latitude (i32, 1e-7 deg)
    payload.put_i32((pos.latitude * 1e7) as i32);
    // Altitude (i16, meters)
    payload.put_i16(pos.altitude);
    // Angle (u16, degrees)
    payload.put_u16(pos.angle);
    // Satellites (u8)
    payload.put_u8(pos.satellites);
    // Speed (u16, km/h)
    payload.put_u16(pos.speed);

    // IO element (Codec 8): event IO id, total count, then four size groups.
    // All values are encoded as 4-byte (N4) elements for simplicity.
    payload.put_u8(0); // event IO id (0 = periodic record)
    payload.put_u8(pos.io.len() as u8); // total IO count
    payload.put_u8(0); // N1: 1-byte values
    payload.put_u8(0); // N2: 2-byte values
    payload.put_u8(pos.io.len() as u8); // N4: 4-byte values
    for (id, value) in &pos.io {
        payload.put_u8(*id as u8); // Codec 8 IDs are 1 byte (use 8E for IDs > 255)
        payload.put_u32(*value as u32);
    }
    payload.put_u8(0); // N8: 8-byte values

    let crc = crc16_ccitt(&payload);
    payload.put_u16(crc);

    // ---- Wrap with preamble + data length ----
    let mut packet = bytes::BytesMut::new();
    packet.put_u8(PREAMBLE);
    // data length = payload bytes (codec + records + crc)
    packet.put_u32(payload.len() as u32);
    packet.extend_from_slice(&payload);

    packet.to_vec()
}

/// Encode a Codec-8-Extended AVL packet containing one GPS record.
/// Same record layout, but IO IDs and counts are 2 bytes wide.
pub fn encode_codec8e_packet(pos: &Position) -> Vec<u8> {
    let mut payload = bytes::BytesMut::new();

    payload.put_u8(CODEC_8_EXT);
    payload.put_u8(1); // number of records

    payload.put_u64(pos.timestamp_ms);
    payload.put_u8(0); // priority
    payload.put_u8(15); // GPS element length
    payload.put_i32((pos.longitude * 1e7) as i32);
    payload.put_i32((pos.latitude * 1e7) as i32);
    payload.put_i16(pos.altitude);
    payload.put_u16(pos.angle);
    payload.put_u8(pos.satellites);
    payload.put_u16(pos.speed);

    // IO element (Codec 8 Extended): 2-byte event ID, count, and group counts.
    payload.put_u16(0); // event IO id
    payload.put_u16(pos.io.len() as u16); // total IO count
    payload.put_u16(0); // N1
    payload.put_u16(0); // N2
    payload.put_u16(pos.io.len() as u16); // N4
    for (id, value) in &pos.io {
        payload.put_u16(*id);
        payload.put_u32(*value as u32);
    }
    payload.put_u16(0); // N8

    let crc = crc16_ccitt(&payload);
    payload.put_u16(crc);

    let mut packet = bytes::BytesMut::new();
    packet.put_u8(PREAMBLE);
    packet.put_u32(payload.len() as u32);
    packet.extend_from_slice(&payload);

    packet.to_vec()
}

/// Build the login acknowledgment byte.
pub fn build_login_ack(ok: bool) -> Vec<u8> {
    vec![if ok { LOGIN_ACK_OK } else { LOGIN_ACK_FAIL }]
}

/// Build the data acknowledgment sent after receiving AVL records.
/// Returns the number of records as a single byte (Teltonika expects this).
pub fn build_data_ack(num_records: u8) -> Vec<u8> {
    vec![num_records]
}

/// Parse a single AVL packet from the front of `buf`.
///
/// Returns the parsed `Position` and the number of bytes consumed from `buf`.
/// If the buffer is incomplete, returns `Err(ProtocolError::Incomplete)`.
pub fn parse_avl_packet(buf: &[u8], imei: &str) -> Result<(Position, usize), ProtocolError> {
    // Need at least preamble + data length
    if buf.len() < 5 {
        return Err(ProtocolError::Incomplete);
    }

    if buf[0] != PREAMBLE {
        return Err(ProtocolError::BadPreamble);
    }

    let data_len = u32::from_be_bytes([buf[1], buf[2], buf[3], buf[4]]) as usize;
    // Full packet = preamble(1) + length(4) + data_len
    let total = 1 + 4 + data_len;
    if buf.len() < total {
        return Err(ProtocolError::Incomplete);
    }

    let payload = &buf[5..5 + data_len];
    // payload = [codec(1)][num_records(1)][records...][crc(2)]
    if payload.len() < 4 {
        return Err(ProtocolError::MalformedRecord);
    }

    let codec = payload[0];
    let extended = match codec {
        CODEC_8 => false,
        CODEC_8_EXT => true,
        other => return Err(ProtocolError::UnsupportedCodec(other)),
    };

    let num_records = payload[1] as usize;

    // CRC is the last 2 bytes of payload; CRC is computed over everything before it.
    let crc_region = &payload[..payload.len() - 2];
    let stored_crc = u16::from_be_bytes([payload[payload.len() - 2], payload[payload.len() - 1]]);
    let computed_crc = crc16_ccitt(crc_region);
    if computed_crc != stored_crc {
        return Err(ProtocolError::CrcMismatch {
            expected: computed_crc,
            found: stored_crc,
        });
    }

    // Parse records (Codec 8 / Codec 8 Extended share everything
    // except the IO section widths).
    let mut offset = 2; // skip codec + num_records
    let mut position: Option<Position> = None;

    for _ in 0..num_records {
        // Need timestamp(8) + priority(1) at minimum
        if offset + 9 > payload.len() - 2 {
            return Err(ProtocolError::MalformedRecord);
        }
        let timestamp_ms = u64::from_be_bytes([
            payload[offset], payload[offset + 1], payload[offset + 2], payload[offset + 3],
            payload[offset + 4], payload[offset + 5], payload[offset + 6], payload[offset + 7],
        ]);
        let _priority = payload[offset + 8];
        offset += 9;

        // GPS element
        if offset + 1 > payload.len() - 2 {
            return Err(ProtocolError::MalformedRecord);
        }
        let gps_len = payload[offset] as usize;
        offset += 1;
        if offset + gps_len > payload.len() - 2 {
            return Err(ProtocolError::MalformedRecord);
        }
        let gps = &payload[offset..offset + gps_len];
        offset += gps_len;

        // Parse GPS element (fixed 15-byte layout)
        if gps.len() < 15 {
            return Err(ProtocolError::MalformedRecord);
        }
        let longitude = i32::from_be_bytes([gps[0], gps[1], gps[2], gps[3]]) as f64 / 1e7;
        let latitude = i32::from_be_bytes([gps[4], gps[5], gps[6], gps[7]]) as f64 / 1e7;
        let altitude = i16::from_be_bytes([gps[8], gps[9]]);
        let angle = u16::from_be_bytes([gps[10], gps[11]]);
        let satellites = gps[12];
        let speed = u16::from_be_bytes([gps[13], gps[14]]);

        // IO element: event IO id + total count, then N1/N2/N4/N8 groups.
        // Codec 8 uses 1-byte IDs/counts, Codec 8 Extended uses 2 bytes.
        let id_width = if extended { 2 } else { 1 };
        let count_width = if extended { 2 } else { 1 };
        if offset + id_width + count_width > payload.len() - 2 {
            return Err(ProtocolError::MalformedRecord);
        }
        offset += id_width; // event IO id
        offset += count_width; // total IO count (validated implicitly below)

        let mut io: BTreeMap<u16, i64> = BTreeMap::new();
        for size in [1usize, 2, 4, 8] {
            if offset + count_width > payload.len() - 2 {
                return Err(ProtocolError::MalformedRecord);
            }
            let count = if extended {
                u16::from_be_bytes([payload[offset], payload[offset + 1]]) as usize
            } else {
                payload[offset] as usize
            };
            offset += count_width;

            for _ in 0..count {
                if offset + id_width + size > payload.len() - 2 {
                    return Err(ProtocolError::MalformedRecord);
                }
                let id = if extended {
                    u16::from_be_bytes([payload[offset], payload[offset + 1]])
                } else {
                    payload[offset] as u16
                };
                offset += id_width;
                let value: u64 = match size {
                    1 => payload[offset] as u64,
                    2 => u16::from_be_bytes([payload[offset], payload[offset + 1]]) as u64,
                    4 => u32::from_be_bytes([
                        payload[offset],
                        payload[offset + 1],
                        payload[offset + 2],
                        payload[offset + 3],
                    ]) as u64,
                    8 => u64::from_be_bytes([
                        payload[offset],
                        payload[offset + 1],
                        payload[offset + 2],
                        payload[offset + 3],
                        payload[offset + 4],
                        payload[offset + 5],
                        payload[offset + 6],
                        payload[offset + 7],
                    ]),
                    _ => unreachable!(),
                };
                offset += size;
                io.insert(id, value as i64);
            }
        }

        position = Some(Position {
            imei: imei.to_string(),
            timestamp_ms,
            latitude,
            longitude,
            altitude,
            speed,
            angle,
            satellites,
            io,
        });
    }

    let position = position.ok_or(ProtocolError::MalformedRecord)?;
    Ok((position, total))
}

/// Upper bound for an IO group element count; larger values indicate a
/// misaligned parse rather than real tracker data.
const MAX_IO_COUNT: usize = 64;

/// A fully parsed record (imei attached by the caller).
#[derive(Debug, Clone)]
struct RawRecord {
    timestamp_ms: u64,
    latitude: f64,
    longitude: f64,
    altitude: i16,
    speed: u16,
    angle: u16,
    satellites: u8,
    io: BTreeMap<u16, i64>,
}

/// Parse `num_records` Codec 8 Extended records from `data` (positioned just
/// after codec + record count), consuming only structurally valid bytes.
///
/// `no_len_gps`: the GPS element has no length prefix — some devices send the
/// fixed 15 bytes directly (lon/lat/alt/angle/sats/speed). Otherwise a
/// 1-byte length (which must be 15) is expected.
///
/// `skip_pad`: skip 2 bytes after the N1 group (firmware quirk observed in
/// the wild: a 2-byte pad between N1 entries and the N2 count).
///
/// `suffix_zeros`: consume a 2-byte `00 00` suffix after the N8 group of
/// every record (firmware quirk observed in real captures from IMEI
/// 867857031213783: each 56-byte record carries 2 trailing zero bytes,
/// making 58 bytes on the wire, followed by a 1-byte record-count trailer).
///
/// Every structural fact is validated (counts, GPS range, exact consumption);
/// anything off returns `MalformedRecord`.
fn parse_records_ext(
    data: &[u8],
    num_records: usize,
    no_len_gps: bool,
    skip_pad: bool,
    suffix_zeros: bool,
) -> Result<(Vec<RawRecord>, usize), ProtocolError> {
    if num_records == 0 || num_records > 255 {
        return Err(ProtocolError::MalformedRecord);
    }
    let end = data.len();
    let mut offset = 0;
    let mut out = Vec::with_capacity(num_records.min(16));

    for _ in 0..num_records {
        // timestamp(8) + priority(1)
        if offset + 9 > end {
            return Err(ProtocolError::MalformedRecord);
        }
        let timestamp_ms = u64::from_be_bytes([
            data[offset],
            data[offset + 1],
            data[offset + 2],
            data[offset + 3],
            data[offset + 4],
            data[offset + 5],
            data[offset + 6],
            data[offset + 7],
        ]);
        offset += 9; // priority byte skipped

        // GPS element: fixed 15-byte layout (lon/lat/alt/angle/sats/speed).
        let gps: &[u8] = if no_len_gps {
            if offset + 15 > end {
                return Err(ProtocolError::MalformedRecord);
            }
            let g = &data[offset..offset + 15];
            offset += 15;
            g
        } else {
            if offset + 1 > end {
                return Err(ProtocolError::MalformedRecord);
            }
            if data[offset] as usize != 15 {
                return Err(ProtocolError::MalformedRecord);
            }
            offset += 1;
            if offset + 15 > end {
                return Err(ProtocolError::MalformedRecord);
            }
            let g = &data[offset..offset + 15];
            offset += 15;
            g
        };
        let longitude = i32::from_be_bytes([gps[0], gps[1], gps[2], gps[3]]) as f64 / 1e7;
        let latitude = i32::from_be_bytes([gps[4], gps[5], gps[6], gps[7]]) as f64 / 1e7;
        if !(-90.0..=90.0).contains(&latitude) || !(-180.0..=180.0).contains(&longitude) {
            return Err(ProtocolError::MalformedRecord);
        }
        let altitude = i16::from_be_bytes([gps[8], gps[9]]);
        let angle = u16::from_be_bytes([gps[10], gps[11]]);
        let satellites = gps[12];
        let speed = u16::from_be_bytes([gps[13], gps[14]]);

        // IO element: 2-byte event id, total, and per-group counts.
        if offset + 4 > end {
            return Err(ProtocolError::MalformedRecord);
        }
        offset += 2; // event IO id
        let total = u16::from_be_bytes([data[offset], data[offset + 1]]) as usize;
        offset += 2;
        if total > MAX_IO_COUNT {
            return Err(ProtocolError::MalformedRecord);
        }

        let mut io: BTreeMap<u16, i64> = BTreeMap::new();
        let mut counted = 0;
        for size in [1usize, 2, 4, 8] {
            if offset + 2 > end {
                return Err(ProtocolError::MalformedRecord);
            }
            let count = u16::from_be_bytes([data[offset], data[offset + 1]]) as usize;
            offset += 2;
            if count > MAX_IO_COUNT || counted + count > total {
                return Err(ProtocolError::MalformedRecord);
            }
            counted += count;

            for _ in 0..count {
                if offset + 2 + size > end {
                    return Err(ProtocolError::MalformedRecord);
                }
                let id = u16::from_be_bytes([data[offset], data[offset + 1]]);
                offset += 2;
                let value: u64 = match size {
                    1 => data[offset] as u64,
                    2 => u16::from_be_bytes([data[offset], data[offset + 1]]) as u64,
                    4 => u32::from_be_bytes([
                        data[offset],
                        data[offset + 1],
                        data[offset + 2],
                        data[offset + 3],
                    ]) as u64,
                    8 => u64::from_be_bytes([
                        data[offset],
                        data[offset + 1],
                        data[offset + 2],
                        data[offset + 3],
                        data[offset + 4],
                        data[offset + 5],
                        data[offset + 6],
                        data[offset + 7],
                    ]),
                    _ => unreachable!(),
                };
                offset += size;
                io.insert(id, value as i64);
            }

            // Firmware quirk: 2 pad bytes between the N1 group and N2 count.
            if skip_pad && size == 1 {
                if offset + 2 > end {
                    return Err(ProtocolError::MalformedRecord);
                }
                offset += 2;
            }
        }
        if counted != total {
            return Err(ProtocolError::MalformedRecord);
        }
        // Firmware quirk: 2 zero bytes after the N8 group of every record.
        if suffix_zeros {
            if offset + 2 > end {
                return Err(ProtocolError::MalformedRecord);
            }
            if data[offset] != 0 || data[offset + 1] != 0 {
                return Err(ProtocolError::MalformedRecord);
            }
            offset += 2;
        }

        out.push(RawRecord {
            timestamp_ms,
            latitude,
            longitude,
            altitude,
            speed,
            angle,
            satellites,
            io,
        });
    }

    Ok((out, offset))
}

/// Lenient Codec 8 Extended parse for devices whose CRC does not validate
/// (observed in the wild: otherwise well-formed packets with zero/garbage
/// CRC). The layout must still validate structurally: exact consumption,
/// trailing record count matching the header, sane GPS and IO counts.
///
/// Tries the standard layout (GPS length byte) and the no-length-prefix
/// dialect, with and without the N1/N2 pad quirk and with and without the
/// 2-byte zero record suffix. Returns the last record
/// as `Position` plus bytes consumed.
pub fn parse_avl_packet_lenient(buf: &[u8], imei: &str) -> Result<(Position, usize), ProtocolError> {
    if buf.len() < 5 {
        return Err(ProtocolError::Incomplete);
    }
    if buf[0] != PREAMBLE {
        return Err(ProtocolError::BadPreamble);
    }
    let data_len = u32::from_be_bytes([buf[1], buf[2], buf[3], buf[4]]) as usize;
    let total = 1 + 4 + data_len;
    if buf.len() < total {
        return Err(ProtocolError::Incomplete);
    }
    let payload = &buf[5..5 + data_len];
    if payload.len() < 2 || payload[0] != CODEC_8_EXT {
        return Err(ProtocolError::MalformedRecord);
    }
    let num_records = payload[1] as usize;
    if num_records == 0 {
        return Err(ProtocolError::MalformedRecord);
    }

    // Prefer the layout matching the GPS length hint (0x0F = standard).
    // Real-world capture (IMEI 867857031213783) is no-len GPS, no N1 pad,
    // 2-byte zero suffix per record, so try that combination first.
    let no_len_first = payload.get(11).map(|b| *b != 15).unwrap_or(true);
    let mut layouts = [
        (false, false, false),
        (false, false, true),
        (false, true, false),
        (false, true, true),
        (true, false, false),
        (true, false, true),
        (true, true, false),
        (true, true, true),
    ];
    if no_len_first {
        layouts = [
            (true, false, true),
            (true, false, false),
            (true, true, false),
            (true, true, true),
            (false, false, false),
            (false, false, true),
            (false, true, false),
            (false, true, true),
        ];
    }

    let mut last_err = ProtocolError::MalformedRecord;
    for (no_len_gps, skip_pad, suffix_zeros) in layouts {
        match parse_records_ext(
            &payload[2..],
            num_records,
            no_len_gps,
            skip_pad,
            suffix_zeros,
        ) {
            Ok((records, used)) => {
                // Trailing bytes must be empty, a Number-of-Data trailer echoing
                // the record count (1 byte, or 2-byte big-endian), or that
                // trailer plus a trailing 2-byte CRC which this dialect does
                // not validate.
                let tail = &payload[2 + used..];
                let ok = match tail {
                    [] => true,
                    [a] => *a as usize == num_records,
                    [hi, lo] => u16::from_be_bytes([*hi, *lo]) as usize == num_records,
                    [a, b, _, _] => u16::from_be_bytes([*a, *b]) as usize == num_records,
                    _ => false,
                };
                if !ok {
                    continue;
                }
                if let Some(r) = records.last() {
                    return Ok((
                        Position {
                            imei: imei.to_string(),
                            timestamp_ms: r.timestamp_ms,
                            latitude: r.latitude,
                            longitude: r.longitude,
                            altitude: r.altitude,
                            speed: r.speed,
                            angle: r.angle,
                            satellites: r.satellites,
                            io: r.io.clone(),
                        },
                        total,
                    ));
                }
            }
            Err(e) => last_err = e,
        }
    }
    Err(last_err)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn sample_position() -> Position {
        Position {
            imei: "356913032041875".to_string(),
            timestamp_ms: 1_700_000_000_000,
            latitude: 52.5200,
            longitude: 13.4050,
            altitude: 45,
            speed: 60,
            angle: 90,
            satellites: 8,
            io: BTreeMap::new(),
        }
    }

    #[test]
    fn io_elements_roundtrip() {
        let mut pos = sample_position();
        pos.io.insert(16, 115_488_039); // total odometer, meters
        pos.io.insert(21, 4); // GSM signal
        pos.io.insert(66, 14_250); // external voltage, mV
        pos.io.insert(67, 4_000); // battery voltage, mV
        pos.io.insert(201, 30); // fuel level

        let packet = encode_codec8_packet(&pos);
        let (decoded, _) = parse_avl_packet(&packet, &pos.imei).unwrap();

        assert_eq!(decoded.io.len(), 5);
        assert_eq!(decoded.io.get(&16), Some(&115_488_039));
        assert_eq!(decoded.io.get(&21), Some(&4));
        assert_eq!(decoded.io.get(&66), Some(&14_250));
        assert_eq!(decoded.io.get(&67), Some(&4_000));
        assert_eq!(decoded.io.get(&201), Some(&30));
    }

    #[test]
    fn crc16_known_values() {
        // CRC-16/CCITT-FALSE of "123456789" is 0x29B1
        assert_eq!(crc16_ccitt(b"123456789"), 0x29B1);
        assert_eq!(crc16_ccitt(b""), 0xFFFF);
    }

    #[test]
    fn extended_codec_roundtrip_with_wide_io_ids() {
        let mut pos = sample_position();
        pos.io.insert(16, 115_488_039);
        pos.io.insert(300, 7); // IO IDs above 255 only exist in Codec 8E
        pos.io.insert(1024, 14_250);

        let packet = encode_codec8e_packet(&pos);
        assert_eq!(packet[5], CODEC_8_EXT);
        let (decoded, consumed) = parse_avl_packet(&packet, &pos.imei).unwrap();
        assert_eq!(consumed, packet.len());
        assert_eq!(decoded.io.len(), 3);
        assert_eq!(decoded.io.get(&16), Some(&115_488_039));
        assert_eq!(decoded.io.get(&300), Some(&7));
        assert_eq!(decoded.io.get(&1024), Some(&14_250));
        assert!((decoded.latitude - pos.latitude).abs() < 1e-6);
        assert_eq!(decoded.speed, pos.speed);
    }

    #[test]
    fn extended_codec_rejects_truncated_io() {
        let pos = sample_position();
        let mut packet = encode_codec8e_packet(&pos);
        packet.truncate(packet.len() - 3); // chop into the CRC/IO area
        assert!(parse_avl_packet(&packet, &pos.imei).is_err());
    }

    /// Decode a hex string (whitespace ignored) for embedding real captures.
    fn unhex(s: &str) -> Vec<u8> {
        let h: String = s.chars().filter(|c| !c.is_whitespace()).collect();
        assert!(h.len() % 2 == 0);
        (0..h.len())
            .step_by(2)
            .map(|i| u8::from_str_radix(&h[i..i + 2], 16).unwrap())
            .collect()
    }

    /// Real-world Codec 8 Extended packet from a tracker whose CRC does not
    /// validate: 1 record, no GPS length byte, 2-byte zero suffix per record,
    /// 1-byte record count trailer. Strict parsing must reject it (bad CRC);
    /// lenient parsing must recover the position (Morocco, parked, 12.3 V
    /// vehicle battery).
    #[test]
    fn lenient_accepts_real_dialect_packet() {
        let buf = unhex(concat!(
            "00 00 00 00 3d 8e 01 00 00 01 a2 1b be 96 c8 01 fc 15 5e 54 13 0e 72 0a 05 6a 01 4f 0e 00 00 00 00 00 06 00 04 00 ef 01 00 01 00 00 02 00 00 71",
            "64 00 02 00 42 30 13 03 84 00 4e 00 00 00 00 00 00 01 00 00 dc 3d"
        ));
        assert_eq!(buf.len(), 70);

        // Strict parsing rejects it: the trailing CRC bytes do not match.
        assert!(matches!(
            parse_avl_packet(&buf, "867857031213783").unwrap_err(),
            ProtocolError::CrcMismatch { .. }
        ));

        let (pos, consumed) = parse_avl_packet_lenient(&buf, "867857031213783").unwrap();
        assert_eq!(consumed, 66); // 1 + 4 + 61, trailing bytes left for resync
        assert_eq!(pos.imei, "867857031213783");
        assert!((pos.latitude - 31.9713802).abs() < 1e-4);
        assert!((pos.longitude - (-6.5708460)).abs() < 1e-4);
        assert_eq!(pos.satellites, 14);
        assert_eq!(pos.speed, 0);
        assert_eq!(pos.io.get(&66), Some(&12307)); // vehicle voltage, mV
        assert_eq!(pos.io.get(&900), Some(&78));
        assert_eq!(pos.io.get(&239), Some(&1));
        assert_eq!(pos.io.get(&1), Some(&0));
    }

    /// Same dialect, 3-record packet: all records parse with increasing
    /// timestamps and near-identical GPS (parked device).
    #[test]
    fn lenient_accepts_real_dialect_multi_record() {
        let buf = unhex(concat!(
            "00 00 00 00 b1 8e 03 00 00 01 a2 1b bb eb 30 01 fc 15 5c 4c 13 0e 6f f4 05 5f 01 10 11 00 00 00 00 00 06 00 04 00 ef 01 00 01 00 00 02 00 00 71",
            "64 00 02 00 42 30 2d 03 84 00 4e 00 00 00 00 00 00 00 00 01 a2 1b bc d5 90 01 fc 15 5c 4c 13 0e 6f f4 05 5f 01 10 11 00 00 00 00 00 06 00 04 00",
            "ef 01 00 01 00 00 02 00 00 71 64 00 02 00 42 30 37 03 84 00 4e 00 00 00 00 00 00 00 00 01 a2 1b bd 4e a8 01 fc 15 5c 4c 13 0e 6f f4 05 5f 01 10",
            "10 00 00 00 00 00 06 00 04 00 ef 01 00 01 00 00 02 00 00 71 64 00 02 00 42 2f 60 03 84 00 4e 00 00 00 00 00 00 03 00 00 f4 a6"
        ));
        assert_eq!(buf.len(), 186);
        // Not asserted on strict (CRC mismatch expected); lenient must parse.
        let (pos, consumed) = parse_avl_packet_lenient(&buf, "867857031213783").unwrap();
        assert_eq!(consumed, 182); // 1 + 4 + 177
        // Last of the three records wins, like the strict parser.
        assert!(pos.timestamp_ms > 1_700_000_000_000);
        assert!((pos.latitude - 31.97).abs() < 0.05);
        assert!((pos.longitude - (-6.57)).abs() < 0.05);
        assert!(pos.io.get(&66).is_some());
    }

    #[test]
    fn lenient_rejects_garbage() {
        // Bad preamble.
        assert!(parse_avl_packet_lenient(&[0xAA, 0, 0, 0, 5, 0x8E], "x").is_err());
        // Truncated packet claims more than available.
        assert_eq!(
            parse_avl_packet_lenient(&[0x00, 0, 0, 0, 61, 0x8E, 0x01], "x").unwrap_err(),
            ProtocolError::Incomplete
        );
        // Wrong codec must not be force-parsed as 8E.
        let mut pkt = encode_codec8_packet(&sample_position());
        assert!(parse_avl_packet_lenient(&pkt, "x").is_err());
        pkt[5] = 0xFF;
        assert!(parse_avl_packet_lenient(&pkt, "x").is_err());
        // Codec 8 with corrupt CRC stays rejected even leniently
        // (lenient path is 8E-only).
        let mut pkt8 = encode_codec8_packet(&sample_position());
        *pkt8.last_mut().unwrap() ^= 0xFF;
        assert!(parse_avl_packet_lenient(&pkt8, "x").is_err());
    }

    #[test]
    fn encode_then_decode_roundtrip() {
        let pos = sample_position();
        let packet = encode_codec8_packet(&pos);

        let (decoded, consumed) = parse_avl_packet(&packet, &pos.imei).unwrap();
        assert_eq!(consumed, packet.len());
        assert_eq!(decoded.imei, pos.imei);
        assert_eq!(decoded.timestamp_ms, pos.timestamp_ms);
        assert!((decoded.latitude - pos.latitude).abs() < 1e-6);
        assert!((decoded.longitude - pos.longitude).abs() < 1e-6);
        assert_eq!(decoded.altitude, pos.altitude);
        assert_eq!(decoded.speed, pos.speed);
        assert_eq!(decoded.angle, pos.angle);
        assert_eq!(decoded.satellites, pos.satellites);
    }

    #[test]
    fn bad_preamble_rejected() {
        let mut buf = vec![0xAA, 0, 0, 0, 0];
        assert_eq!(
            parse_avl_packet(&buf, "imei").unwrap_err(),
            ProtocolError::BadPreamble
        );
    }

    #[test]
    fn incomplete_buffer() {
        let packet = encode_codec8_packet(&sample_position());
        // Feed only the first half
        let half = &packet[..packet.len() / 2];
        assert_eq!(
            parse_avl_packet(half, "imei").unwrap_err(),
            ProtocolError::Incomplete
        );
    }

    #[test]
    fn crc_mismatch_rejected() {
        let pos = sample_position();
        let mut packet = encode_codec8_packet(&pos);
        // Corrupt the CRC (last byte)
        *packet.last_mut().unwrap() ^= 0xFF;
        assert!(matches!(
            parse_avl_packet(&packet, &pos.imei).unwrap_err(),
            ProtocolError::CrcMismatch { .. }
        ));
    }

    #[test]
    fn login_ack_bytes() {
        assert_eq!(build_login_ack(true), vec![0x01]);
        assert_eq!(build_login_ack(false), vec![0x00]);
        assert_eq!(build_data_ack(3), vec![0x03]);
    }
}
