# VPS TCP relay — Teltonika trackers → TrackPulse (no home IP exposed)

Raw TCP path, verified end-to-end (login `01` + AVL ack + SQLite row):

```
Teltonika tracker ──TCP 6027──▶ VPS 172.82.64.154:6027 (sshd)
      ──reverse-SSH tunnel──▶ home 127.0.0.1:8082 (TrackPulse Teltonika listener)
```

## Why port 6027, not 5027

VPS port `5027` is owned by Traccar (`java`, PID 519) and must stay untouched
(Option A). Binding `0.0.0.0:5027` for a tunnel fails with
`bind: Address already in use` until that listener is freed — so the relay
uses **`0.0.0.0:6027` on the VPS**, forwarded to TrackPulse's Teltonika port
`8082` at home. Point trackers at `172.82.64.154:6027`.

## VPS prerequisites (done 2026-11-27, verified)

1. `ss -tulpn | grep 5027` → Traccar owns it (expected, do not touch).
2. `/etc/ssh/sshd_config`:
   `GatewayPorts clientspecified`, `ClientAliveInterval 30`,
   `ClientAliveCountMax 3` → `sshd -t && systemctl reload sshd`
   (reload keeps sessions alive), verified via
   `sshd -T | grep -E "gatewayports|clientalive"`.
3. No host firewall (`ufw`/`iptables`/`nft` absent). If trackers can't reach
   `:6027`, open TCP `6027` in the provider's cloud firewall panel.

## Home side — tunnel (systemd user service, no sudo needed)

`~/.config/systemd/user/trackpulse-6027-relay.service`:

```ini
[Unit]
Description=TrackPulse Teltonika relay: VPS 172.82.64.154:6027 -> home 127.0.0.1:8082 (raw TCP, no home IP exposed)
After=network-online.target
Wants=network-online.target

[Service]
ExecStart=/usr/bin/ssh -N -o BatchMode=yes -o ExitOnForwardFailure=yes -o ServerAliveInterval=30 -o ServerAliveCountMax=3 -o StrictHostKeyChecking=accept-new -R 0.0.0.0:6027:127.0.0.1:8082 root@172.82.64.154
Restart=always
RestartSec=5

[Install]
WantedBy=default.target
```

```bash
systemctl --user daemon-reload
systemctl --user enable --now trackpulse-6027-relay
systemctl --user is-active trackpulse-6027-relay   # active
# on VPS: ss -tlnp | grep 6027  →  0.0.0.0:6027 users:(("sshd",...))
```

One-shot equivalent (no service):

```bash
autossh -M 0 -N \
  -o ServerAliveInterval=30 -o ServerAliveCountMax=3 \
  -o ExitOnForwardFailure=yes -o StrictHostKeyChecking=accept-new \
  -R 0.0.0.0:6027:127.0.0.1:8082 root@172.82.64.154
```

## Testing with `nc` / raw TCP

Listener check (no data sent):

```bash
timeout 8 bash -c "</dev/tcp/172.82.64.154/6027" && echo "VPS:6027 REACHABLE"
```

Full AVL round-trip (proves TrackPulse ingest, leaves test device
`999999999999999` in the DB — delete it in Dashboard → Devices):

```bash
python3 - <<'EOF'
import socket, struct, time
LAT, LON = 33.5731, -7.5898  # test point
def crc16_ccitt(data, crc=0xFFFF):
    for b in data:
        crc ^= b << 8
        for _ in range(8):
            crc = ((crc << 1) ^ 0x1021) & 0xFFFF if crc & 0x8000 else (crc << 1) & 0xFFFF
    return crc
ts = int(time.time()*1000)
gps = struct.pack(">i", int(LON*1e7)) + struct.pack(">i", int(LAT*1e7)) \
    + struct.pack(">H", 50) + struct.pack(">H", 0) + bytes([8]) + struct.pack(">H", 0)
rec = struct.pack(">Q", ts) + bytes([0, len(gps)]) + gps + bytes([0,0,0,0,0,0])
data = bytes([0x08, 0x01]) + rec + bytes([0x01])
pkt = bytes([0x00]) + struct.pack(">I", len(data)+2) + data + struct.pack(">H", crc16_ccitt(data))
s = socket.create_connection(("172.82.64.154", 6027), timeout=15)
s.sendall(b"999999999999999\n")          # TrackPulse ASCII-digit login
assert s.recv(1) == b"\x01", "login rejected"
s.sendall(pkt)
assert int.from_bytes(s.recv(4), "big") == 1, "record not acked"
print("OK: tracker packet stored in TrackPulse")
EOF
```

## Tracker setup

Teltonika Configurator → GPRS → Server `172.82.64.154`, Port `6027`.
Watch arrival live: `journalctl --user -u gps-tracker -f`, TrackPulse
dashboard, or `GET /api/positions?imei=<15-digit-IMEI>`.

> Protocol note: this TrackPulse build speaks its own Teltonika variant
> (ASCII-digit login, 1-byte preamble, GPS length byte, length includes CRC,
> CRC-CCITT). If a genuine FMB unit logs `parse error: BadPreamble /
> CrcMismatch`, the parser in `src/protocol/mod.rs` needs a
> genuine-Teltonika compatibility fix — do not "fix" it by touching Traccar.
