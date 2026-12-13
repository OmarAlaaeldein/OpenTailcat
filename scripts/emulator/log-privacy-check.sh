#!/usr/bin/env bash
# Log privacy check (review: engine logs held public IPs). With Debug failure
# reports off, restart the session and look for IP addresses in the engine's
# logcat lines (tag GoLog) for WAIT seconds (default 40). Addresses of the
# fixed public services the engine probes (Cloudflare 1.1.1.1 / 1.0.0.1 and
# their IPv6) and tunnel-internal addresses (100.64.x, fd7a:115c:a1e0::/48)
# are allowed. Output shows only masked lines and counts.
# Exits 1 if any other address appears.
set -euo pipefail
source "$(dirname "$0")/lib.sh"
WAIT=${WAIT:-40}

adb logcat -c
adb shell am force-stop "$PKG"
"$(dirname "$0")/connect.sh" >/dev/null || { echo "could not reconnect" >&2; exit 2; }
sleep "$WAIT"

adb logcat -d -v tag -s GoLog | tr -d '\r' | python3 -c '
import ipaddress, re, sys

allowed_ips = {
    ipaddress.ip_address("1.1.1.1"),
    ipaddress.ip_address("1.0.0.1"),
    ipaddress.ip_address("2606:4700:4700::1111"),
    ipaddress.ip_address("2606:4700:4700::1001"),
}
# Addresses inside the tunnel (the VPN address and Tailcat per-session ULA)
# do not reveal the device network.
tunnel_nets = (
    ipaddress.ip_network("100.64.0.0/16"),
    ipaddress.ip_network("fd7a:115c:a1e0::/48"),
)

v4_re = re.compile(r"(?<![0-9.])(?:\d{1,3}\.){3}\d{1,3}(?![0-9.])")
# Matches bracketed ([2001:db8::1]:443) and bare compressed/full IPv6 tokens,
# including optional %zone suffixes; candidates are validated via ipaddress.
v6_re = re.compile(
    r"\[([0-9A-Fa-f:.]+(?:%[^\]\s]+)?)\]"
    r"|(?<![0-9A-Za-z:])([0-9A-Fa-f:.]*:[0-9A-Fa-f:.]*(?:%[A-Za-z0-9_.-]+)?)(?![0-9A-Za-z:])"
)
token_re = re.compile(r"\btc[A-Za-z0-9_-]{16,}\b")
key_re = re.compile(r"\b(?:nodekey|discokey|privkey):[0-9a-fA-F]{16,}\b")

def parse_v4(raw):
    try:
        return ipaddress.IPv4Address(raw)
    except ValueError:
        return None

def parse_v6(raw):
    host = raw.split("%", 1)[0]
    if host.count(":") < 2:
        return None
    try:
        return ipaddress.IPv6Address(host)
    except ValueError:
        return None

def is_permitted(addr):
    if addr in allowed_ips:
        return True
    if getattr(addr, "ipv4_mapped", None) is not None and addr.ipv4_mapped in allowed_ips:
        return True
    return any(addr in net for net in tunnel_nets)

def redact_line(line):
    def mask_v6(m):
        raw = m.group(1) if m.group(1) is not None else m.group(2)
        if parse_v6(raw) is None:
            return m.group(0)
        return "[<ip6>]" if m.group(1) is not None else "<ip6>"
    def mask_v4(m):
        return "<ip4>" if parse_v4(m.group(0)) is not None else m.group(0)
    line = v6_re.sub(mask_v6, line)
    line = v4_re.sub(mask_v4, line)
    line = token_re.sub("<token>", line)
    line = key_re.sub("<key>", line)
    return line

lines = [l for l in sys.stdin if re.match(r"[VDIWEF]/GoLog", l)]
bad = []
for l in lines:
    found = []
    for m in v4_re.finditer(l):
        addr = parse_v4(m.group(0))
        if addr is not None and not is_permitted(addr):
            found.append(addr)
    for m in v6_re.finditer(l):
        raw = m.group(1) if m.group(1) is not None else m.group(2)
        addr = parse_v6(raw)
        if addr is not None and not is_permitted(addr):
            found.append(addr)
    if found:
        bad.append(redact_line(l.rstrip()))

print(f"GoLog lines: {len(lines)}, lines with other IP addresses: {len(bad)}")
for l in bad[:20]:
    print("  " + l)
sys.exit(1 if bad else 0)
'
