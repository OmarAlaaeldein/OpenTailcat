#!/usr/bin/env python3
"""Generate app/src/main/assets/country_ranges.txt from the five RIR statistics.

The Regional Internet Registries (APNIC, RIPE NCC, ARIN, LACNIC, AFRINIC)
publish "delegated" statistics files that list every allocated or assigned
IP range with an ISO 3166-1 country code. This script merges them into one
compact text asset that the app bundles. The app never looks destinations up
online: the asset is the only source, so what a country filter blocks is
exactly what is committed here and reviewable.

Output format (format 1), one line per country, sorted by code:

    # comment lines start with "#"
    CN 1.0.1.0/24 1.0.2.0/23 ... 2001:250::/30 ...
    KP 175.45.176.0/22

IPv4 prefixes come first, then IPv6, each sorted by address and collapsed to
the fewest CIDR blocks. The output is deterministic for a given input: it
contains the registries' own serial numbers and no wall-clock timestamp.

Caveat that must stay visible to users: the registries record where a
resource was first allocated, not where it is used today. CDN, anycast and
cloud ranges are registered to their operator's country. Treat the result as
a best-effort filter, never as a guarantee of where a server is.

Usage:
    python3 scripts/geoip/generate_country_ranges.py            # download + write
    python3 scripts/geoip/generate_country_ranges.py --from-dir build/geoip
        # reuse files fetched earlier (the download step saves them there)

Run it from the repository root. Needs network access unless --from-dir is
given. Only the Python standard library is used.
"""
import argparse
import hashlib
import ipaddress
import re
import sys
import urllib.request
from collections import defaultdict
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
DEFAULT_OUT = ROOT / "app/src/main/assets/country_ranges.txt"
DEFAULT_CACHE = ROOT / "build/geoip"

FORMAT_VERSION = 1

# (registry name in the file's version line, local file name, URL, md5 sidecar URL)
SOURCES = [
    ("apnic", "delegated-apnic-latest",
     "https://ftp.apnic.net/stats/apnic/delegated-apnic-latest",
     "https://ftp.apnic.net/stats/apnic/delegated-apnic-latest.md5"),
    ("ripencc", "delegated-ripencc-latest",
     "https://ftp.ripe.net/pub/stats/ripencc/delegated-ripencc-latest",
     "https://ftp.ripe.net/pub/stats/ripencc/delegated-ripencc-latest.md5"),
    ("arin", "delegated-arin-extended-latest",
     "https://ftp.arin.net/pub/stats/arin/delegated-arin-extended-latest",
     "https://ftp.arin.net/pub/stats/arin/delegated-arin-extended-latest.md5"),
    ("lacnic", "delegated-lacnic-latest",
     "https://ftp.lacnic.net/pub/stats/lacnic/delegated-lacnic-latest",
     "https://ftp.lacnic.net/pub/stats/lacnic/delegated-lacnic-latest.md5"),
    ("afrinic", "delegated-afrinic-latest",
     "https://ftp.afrinic.net/pub/stats/afrinic/delegated-afrinic-latest",
     "https://ftp.afrinic.net/pub/stats/afrinic/delegated-afrinic-latest.md5"),
]

# Mirrors the engine's validation (core-engine/country_block.go): a prefix
# shorter than these cannot be a real per-country delegation, and the engine
# refuses a list that contains one. Failing here keeps a bad asset out of git.
MIN_V4_BITS = 4
MIN_V6_BITS = 8

# Basic sanity bounds so truncated, empty, or wildly corrupted upstream files
# cannot silently overwrite the committed asset.
MAX_DOWNLOAD_BYTES = 64 * 1024 * 1024
MAX_SIDECAR_BYTES = 4096
MIN_COUNTRIES = 200
MAX_COUNTRIES = 300
MIN_TOTAL_V4 = 100_000
MAX_TOTAL_V4 = 1_000_000
MIN_TOTAL_V6 = 30_000
MAX_TOTAL_V6 = 1_000_000

COUNTRY = re.compile(r"^[A-Z]{2}$")
# Matches both BSD (`MD5 (file) = <32hex>`) and GNU (`<32hex>  file`) sidecars.
MD5_LINE_RE = re.compile(r"^(?:MD5\s*\([^)]+\)\s*=\s*([0-9a-fA-F]{32})|([0-9a-fA-F]{32})\s+\S+)$")


def parse_md5_sidecar(text: str, label: str) -> str:
    lines = [line.strip() for line in text.splitlines() if line.strip()]
    if len(lines) != 1:
        raise SystemExit(f"{label}: expected 1 non-empty MD5 line, got {len(lines)}")
    m = MD5_LINE_RE.match(lines[0])
    if not m:
        raise SystemExit(f"{label}: unrecognized MD5 sidecar format {lines[0]!r}")
    return (m.group(1) or m.group(2)).lower()


def verify_md5(data: bytes, expected_hex: str, label: str) -> None:
    actual = hashlib.md5(data).hexdigest()
    if actual != expected_hex:
        raise SystemExit(f"{label}: MD5 mismatch (expected {expected_hex}, got {actual})")


def download_bounded(url: str, max_bytes: int) -> bytes:
    request = urllib.request.Request(url, headers={"User-Agent": "opentailcat-geoip-generator"})
    with urllib.request.urlopen(request, timeout=300) as response:
        data = response.read(max_bytes + 1)
    if len(data) > max_bytes:
        raise SystemExit(f"{url}: response exceeded {max_bytes} bytes")
    return data


def fetch(cache_dir: Path) -> None:
    cache_dir.mkdir(parents=True, exist_ok=True)
    for name, filename, url, md5_url in SOURCES:
        print(f"fetching {url}", file=sys.stderr)
        data = download_bounded(url, MAX_DOWNLOAD_BYTES)
        print(f"fetching {md5_url}", file=sys.stderr)
        sidecar = download_bounded(md5_url, MAX_SIDECAR_BYTES)
        expected = parse_md5_sidecar(sidecar.decode("ascii", errors="strict"), md5_url)
        verify_md5(data, expected, filename)
        (cache_dir / filename).write_bytes(data)
        (cache_dir / f"{filename}.md5").write_bytes(sidecar)


def parse(path: Path, registry: str, v4, v6):
    """Adds one file's allocated/assigned records to the per-country lists.

    Returns the file's version line fields for the output header.
    """
    version = None
    summary_counts = {}
    seen_counts = defaultdict(int)
    with path.open(encoding="ascii", errors="replace") as handle:
        for raw in handle:
            line = raw.strip()
            if not line or line.startswith("#"):
                continue
            fields = line.split("|")
            if version is None:
                # version|registry|serial|records|startdate|enddate|UTCoffset
                if len(fields) < 7 or fields[1] != registry:
                    raise SystemExit(f"{path}: unexpected version line {line!r}")
                version = fields
                continue
            if len(fields) >= 6 and fields[0] == registry and fields[1] == "*" and fields[5] == "summary":
                if fields[2] in ("asn", "ipv4", "ipv6"):
                    summary_counts[fields[2]] = int(fields[4])
                continue
            if len(fields) < 7 or fields[0] != registry:
                continue
            _, country, kind, start, value, _, status = fields[:7]
            if kind in ("asn", "ipv4", "ipv6"):
                seen_counts[kind] += 1
            if kind not in ("ipv4", "ipv6") or status not in ("allocated", "assigned"):
                continue
            if not COUNTRY.match(country) or country == "ZZ":
                continue
            if kind == "ipv4":
                first = ipaddress.IPv4Address(start)
                count = int(value)
                if count <= 0:
                    raise SystemExit(f"{path}: non-positive IPv4 count {value!r} for {start}")
                last = ipaddress.IPv4Address(int(first) + count - 1)
                v4[country].extend(ipaddress.summarize_address_range(first, last))
            else:
                v6[country].append(ipaddress.IPv6Network(f"{start}/{value}"))
    if version is None:
        raise SystemExit(f"{path}: empty or unrecognized statistics file")
    for kind in ("ipv4", "ipv6"):
        if kind in summary_counts and seen_counts[kind] != summary_counts[kind]:
            raise SystemExit(
                f"{path}: {kind} record count {seen_counts[kind]} != summary {summary_counts[kind]}"
            )
    return version


def build(input_dir: Path, check_bounds: bool = True) -> str:
    v4, v6 = defaultdict(list), defaultdict(list)
    sources = []
    for registry, filename, _, _ in SOURCES:
        path = input_dir / filename
        if not path.is_file():
            raise SystemExit(f"missing {path}; run without --from-dir to download it")
        md5_path = input_dir / f"{filename}.md5"
        if md5_path.is_file():
            expected = parse_md5_sidecar(md5_path.read_text(encoding="ascii"), str(md5_path))
            verify_md5(path.read_bytes(), expected, str(path))
        version = parse(path, registry, v4, v6)
        sources.append(f"{registry} serial={version[2]} end={version[5]} records={version[3]}")

    lines = [
        f"# OpenTailcat country ranges, format {FORMAT_VERSION}",
        "# One line per country: ISO 3166-1 alpha-2 code, then space-separated CIDR prefixes",
        "# (IPv4 first, then IPv6), merged across registries and collapsed to the fewest blocks.",
        "# Source: RIR delegated statistics (allocated and assigned records only). They show where",
        "# a range was first allocated, not where it is used: this is a best-effort filter.",
        "# APNIC: files freely available for use; no responsibility for loss or damage from use.",
    ]
    lines += [f"# source: {text}" for text in sources]
    lines.append("# Generated by scripts/geoip/generate_country_ranges.py; do not edit by hand.")

    countries = sorted(set(v4) | set(v6))
    total4 = total6 = 0
    for country in countries:
        prefixes = []
        for net in sorted(ipaddress.collapse_addresses(v4[country])):
            if net.prefixlen < MIN_V4_BITS:
                raise SystemExit(f"{country}: IPv4 prefix {net} is shorter than /{MIN_V4_BITS}")
            prefixes.append(str(net))
            total4 += 1
        for net in sorted(ipaddress.collapse_addresses(v6[country])):
            if net.prefixlen < MIN_V6_BITS:
                raise SystemExit(f"{country}: IPv6 prefix {net} is shorter than /{MIN_V6_BITS}")
            prefixes.append(str(net))
            total6 += 1
        lines.append(f"{country} {' '.join(prefixes)}")
    if check_bounds:
        if not (MIN_COUNTRIES <= len(countries) <= MAX_COUNTRIES):
            raise SystemExit(
                f"country count {len(countries)} outside sanity bounds [{MIN_COUNTRIES}, {MAX_COUNTRIES}]"
            )
        if not (MIN_TOTAL_V4 <= total4 <= MAX_TOTAL_V4):
            raise SystemExit(
                f"IPv4 prefix count {total4} outside sanity bounds [{MIN_TOTAL_V4}, {MAX_TOTAL_V4}]"
            )
        if not (MIN_TOTAL_V6 <= total6 <= MAX_TOTAL_V6):
            raise SystemExit(
                f"IPv6 prefix count {total6} outside sanity bounds [{MIN_TOTAL_V6}, {MAX_TOTAL_V6}]"
            )
    print(f"{len(lines)} lines; {len(countries)} countries; {total4} IPv4 and {total6} IPv6 prefixes", file=sys.stderr)
    return "\n".join(lines) + "\n"


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    parser.add_argument("--from-dir", type=Path,
                        help="read already-downloaded statistics files instead of fetching them")
    parser.add_argument("--cache-dir", type=Path, default=DEFAULT_CACHE,
                        help="where downloaded files are saved (default: build/geoip)")
    parser.add_argument("--out", type=Path, default=DEFAULT_OUT)
    args = parser.parse_args()

    input_dir = args.from_dir
    if input_dir is None:
        fetch(args.cache_dir)
        input_dir = args.cache_dir
    text = build(input_dir)
    args.out.parent.mkdir(parents=True, exist_ok=True)
    args.out.write_text(text, encoding="ascii")
    print(f"wrote {args.out} ({len(text)} bytes)", file=sys.stderr)


if __name__ == "__main__":
    main()
