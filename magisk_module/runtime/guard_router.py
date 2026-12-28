#!/usr/bin/env python3
"""COMP_091 — SSRF-safe CIDR, IPv4-mapped IPv6, multicast, CGNAT & DNS validator for SenviaOS v1.3.0."""
import ipaddress
import socket
import urllib.parse

DENY_NETS = [
    ipaddress.ip_network("0.0.0.0/8"),
    ipaddress.ip_network("10.0.0.0/8"),
    ipaddress.ip_network("100.64.0.0/10"),
    ipaddress.ip_network("127.0.0.0/8"),
    ipaddress.ip_network("169.254.0.0/16"),
    ipaddress.ip_network("172.16.0.0/12"),
    ipaddress.ip_network("192.0.0.0/24"),
    ipaddress.ip_network("192.168.0.0/16"),
    ipaddress.ip_network("198.18.0.0/15"),
    ipaddress.ip_network("224.0.0.0/4"),
    ipaddress.ip_network("240.0.0.0/4"),
    ipaddress.ip_network("::/128"),
    ipaddress.ip_network("::1/128"),
    ipaddress.ip_network("fc00::/7"),
    ipaddress.ip_network("fe80::/10"),
    ipaddress.ip_network("fec0::/10"),
    ipaddress.ip_network("ff00::/8"),
]


def _extract_host(endpoint: str) -> str:
    raw = endpoint.strip()
    if not raw:
        return ""
    if "://" in raw:
        p = urllib.parse.urlsplit(raw)
        return (p.hostname or "").split("%")[0].strip()
    auth = raw.split("/")[0].strip()
    if auth.startswith("["):
        end = auth.find("]")
        return auth[1:end].split("%")[0].strip() if end > 1 else ""
    if auth.count(":") == 1:
        return auth.split(":", 1)[0].strip()
    return auth.split("%")[0].strip()


def is_denied_ip(raw_host_or_ip: str) -> bool:
    host = _extract_host(raw_host_or_ip)
    if not host:
        return True
    low = host.lower().rstrip(".")
    if low == "localhost" or low.endswith(".localhost") or low.endswith(".local"):
        return True
    try:
        addr = ipaddress.ip_address(host)
        if isinstance(addr, ipaddress.IPv6Address) and addr.ipv4_mapped:
            addr = addr.ipv4_mapped
        return any(addr in net for net in DENY_NETS) or addr.is_multicast or addr.is_unspecified or addr.is_loopback or addr.is_private or addr.is_link_local
    except ValueError:
        pass
    try:
        infos = socket.getaddrinfo(host, None)
    except OSError:
        return True
    if not infos:
        return True
    for info in infos:
        resolved_ip = info[4][0].split("%")[0]
        if is_denied_ip(resolved_ip):
            return True
    return False


if __name__ == "__main__":
    import sys
    for arg in sys.argv[1:]:
        print(f"{arg}\tDENIED={is_denied_ip(arg)}")
