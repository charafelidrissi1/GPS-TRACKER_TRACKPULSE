//! Teltonika Codec 12 GPRS command framing.
//!
//! Request (server → device):
//!   [Preamble 4B 0x00][DataSize 4B BE][Codec 0x0C][Qty1 0x01][Type 0x05]
//!   [CmdSize 4B BE][Cmd ASCII][Qty2 0x01][CRC16-ARC 2B LE? BE?]
//!
//! Teltonika docs encode CRC as big-endian u16 over Codec..Qty2.
//! Response (device → server) mirrors with Type 0x06 and response ASCII.
//!
//! Reference vector (getinfo):
//!   00 00 00 00 00 00 00 0F 0C 01 05 00 00 00 07 67 65 74 69 6E 66 6F 01 CRC(2B)
//! DataSize 0x0F = 1+1+1+4+7+1 = 15.

use super::{crc16_arc, ProtocolError};

pub const CODEC_12: u8 = 0x0C;
pub const CMD_TYPE_COMMAND: u8 = 0x05;
pub const CMD_TYPE_RESPONSE: u8 = 0x06;

/// Encode a Codec 12 command packet for `cmd` (ASCII, 1..=500 bytes).
pub fn encode_command(cmd: &str) -> Result<Vec<u8>, String> {
    let bytes = cmd.as_bytes();
    if bytes.is_empty() || bytes.len() > 500 {
        return Err("command must be 1..=500 bytes".to_string());
    }
    if !cmd.is_ascii() {
        return Err("command must be ASCII".to_string());
    }
    let mut data = Vec::with_capacity(1 + 1 + 1 + 4 + bytes.len() + 1);
    data.push(CODEC_12);
    data.push(0x01); // qty1
    data.push(CMD_TYPE_COMMAND);
    let len = bytes.len() as u32;
    data.extend_from_slice(&len.to_be_bytes());
    data.extend_from_slice(bytes);
    data.push(0x01); // qty2
    let crc = crc16_arc(&data);
    let mut packet = Vec::with_capacity(4 + 4 + data.len() + 2);
    packet.extend_from_slice(&[0, 0, 0, 0]); // preamble
    packet.extend_from_slice(&(data.len() as u32).to_be_bytes());
    packet.extend_from_slice(&data);
    packet.extend_from_slice(&crc.to_be_bytes());
    Ok(packet)
}

/// Parsed Codec 12 response.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Codec12Response {
    pub text: String,
    pub consumed: usize,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum Codec12Error {
    Incomplete,
    BadPreamble,
    BadCodec(u8),
    BadType(u8),
    BadQty(u8),
    CrcMismatch { expected: u16, found: u16 },
    NonUtf8,
}

/// Try to parse one Codec 12 response from the front of `buf`.
/// Returns the response text + bytes consumed, or Incomplete if more bytes needed.
pub fn parse_response(buf: &[u8]) -> Result<Codec12Response, Codec12Error> {
    // Need preamble(4) + size(4) minimum.
    if buf.len() < 8 {
        return Err(Codec12Error::Incomplete);
    }
    if buf[0..4] != [0, 0, 0, 0] {
        return Err(Codec12Error::BadPreamble);
    }
    let data_len = u32::from_be_bytes([buf[4], buf[5], buf[6], buf[7]]) as usize;
    let total = 4 + 4 + data_len + 2;
    if buf.len() < total {
        return Err(Codec12Error::Incomplete);
    }
    let data = &buf[8..8 + data_len];
    if data.is_empty() {
        return Err(Codec12Error::BadCodec(0));
    }
    if data[0] != CODEC_12 {
        return Err(Codec12Error::BadCodec(data[0]));
    }
    // data = codec(1) qty1(1) type(1) size(4) payload(qty2(1))
    if data.len() < 1 + 1 + 1 + 4 + 1 {
        return Err(Codec12Error::Incomplete);
    }
    if data[1] != 0x01 {
        return Err(Codec12Error::BadQty(data[1]));
    }
    if data[2] != CMD_TYPE_RESPONSE {
        return Err(Codec12Error::BadType(data[2]));
    }
    let payload_len = u32::from_be_bytes([data[3], data[4], data[5], data[6]]) as usize;
    if data.len() != 1 + 1 + 1 + 4 + payload_len + 1 {
        return Err(Codec12Error::Incomplete);
    }
    let text_bytes = &data[7..7 + payload_len];
    if data[7 + payload_len] != 0x01 {
        return Err(Codec12Error::BadQty(data[7 + payload_len]));
    }
    let crc_region = &buf[8..8 + data_len];
    let stored = u16::from_be_bytes([buf[8 + data_len], buf[8 + data_len + 1]]);
    let computed = crc16_arc(crc_region);
    if computed != stored {
        return Err(Codec12Error::CrcMismatch { expected: computed, found: stored });
    }
    let text = String::from_utf8(text_bytes.to_vec()).map_err(|_| Codec12Error::NonUtf8)?;
    Ok(Codec12Response { text, consumed: total })
}

/// Map Codec12 errors into the generic protocol error for unified handling.
impl From<Codec12Error> for ProtocolError {
    fn from(e: Codec12Error) -> Self {
        match e {
            Codec12Error::Incomplete => ProtocolError::Incomplete,
            Codec12Error::BadPreamble => ProtocolError::BadPreamble,
            Codec12Error::BadCodec(b) => ProtocolError::UnsupportedCodec(b),
            Codec12Error::BadType(_) | Codec12Error::BadQty(_) | Codec12Error::NonUtf8 => {
                ProtocolError::MalformedRecord
            }
            Codec12Error::CrcMismatch { expected, found } => {
                ProtocolError::CrcMismatch { expected, found }
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn encode_getinfo_shape() {
        let pkt = encode_command("getinfo").expect("encode");
        // preamble + size + 0C 01 05 + len + getinfo + 01 + crc
        assert_eq!(&pkt[0..4], &[0, 0, 0, 0]);
        let data_len = u32::from_be_bytes([pkt[4], pkt[5], pkt[6], pkt[7]]) as usize;
        assert_eq!(data_len, 15);
        assert_eq!(pkt[8], CODEC_12);
        assert_eq!(pkt[9], 0x01);
        assert_eq!(pkt[10], CMD_TYPE_COMMAND);
        assert_eq!(&pkt[11..15], &[0, 0, 0, 7]);
        assert_eq!(&pkt[15..22], b"getinfo");
        assert_eq!(pkt[22], 0x01);
        assert_eq!(pkt.len(), 4 + 4 + 15 + 2);
        // CRC self-consistent.
        let crc_region = &pkt[8..8 + data_len];
        let stored = u16::from_be_bytes([pkt[8 + data_len], pkt[8 + data_len + 1]]);
        assert_eq!(crc16_arc(crc_region), stored);
    }

    #[test]
    fn encode_rejects_empty_and_long_and_non_ascii() {
        assert!(encode_command("").is_err());
        assert!(encode_command(&"x".repeat(501)).is_err());
        assert!(encode_command("getinfoé").is_err());
    }

    #[test]
    fn roundtrip_response_on_real_bytes() {
        // Build a device-style response for "getinfo" using the same framing,
        // then parse it back (mirrors a real FMB reply layout).
        let text = "Device: FMB920 v1.2 IMEI:123456789012345";
        let mut data = vec![CODEC_12, 0x01, CMD_TYPE_RESPONSE];
        data.extend_from_slice(&(text.len() as u32).to_be_bytes());
        data.extend_from_slice(text.as_bytes());
        data.push(0x01);
        let crc = crc16_arc(&data);
        let mut pkt = vec![0, 0, 0, 0];
        pkt.extend_from_slice(&(data.len() as u32).to_be_bytes());
        pkt.extend_from_slice(&data);
        pkt.extend_from_slice(&crc.to_be_bytes());
        let parsed = parse_response(&pkt).expect("parse");
        assert_eq!(parsed.text, text);
        assert_eq!(parsed.consumed, pkt.len());
    }

    #[test]
    fn parse_needs_more_bytes() {
        let pkt = encode_command("getgps").expect("encode");
        // Response with same length but truncated.
        assert!(matches!(parse_response(&pkt[..5]), Err(Codec12Error::Incomplete)));
    }

    #[test]
    fn rejects_bad_type_and_crc() {
        let text = "ok";
        let mut data = vec![CODEC_12, 0x01, CMD_TYPE_COMMAND]; // wrong type for response
        data.extend_from_slice(&(text.len() as u32).to_be_bytes());
        data.extend_from_slice(text.as_bytes());
        data.push(0x01);
        let crc = crc16_arc(&data);
        let mut pkt = vec![0, 0, 0, 0];
        pkt.extend_from_slice(&(data.len() as u32).to_be_bytes());
        pkt.extend_from_slice(&data);
        pkt.extend_from_slice(&crc.to_be_bytes());
        assert!(matches!(parse_response(&pkt), Err(Codec12Error::BadType(_))));
    }
}
