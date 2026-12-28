#!/usr/bin/env python3
"""
SenviaOS v1.8.4 — Sovereign Multi-Node Compute Cluster Mesh, Map-Reduce Coordinator & Web Studio (:8105).

Links heterogeneous SenviaOS machines on a private RFC-1918 LAN:
  - Raspberry Pi ARM64 (`rpi-arm64`)
  - Intel Mac mini Late 2014 LTS (`macmini-lts-x64`)
  - Lighthouse 64 Mariner (`x86_64-l64-601`)
  - Legacy 32-bit Lighthouse Pup 5.03 (`x86-lhpup-503`)
  - Android Moto G Stylus / Phone (`android-arm64`)
  - macOS / Linux dev hosts (`darwin-macos` / `linux-generic`)

Security Invariants:
  - Strict loopback / RFC-1918 private LAN guard on all peer URLs & UDP beacons.
  - Shared `SENVIA_EDGE_V1` SHA-256 auth header (`SENVIA_EDGE_AUTH_TOKEN`, default `senvia-edge-lan-v175`).

Zero third-party dependencies (pure Python 3 stdlib).
"""
from __future__ import annotations

import argparse
import concurrent.futures
import hashlib
import hmac
import ipaddress
import json
import math
import os
import platform
import socket
import subprocess
import sys
import threading
import time
import urllib.error
import urllib.request
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

SENVIA_VER = "1.8.4"
DEFAULT_HTTP_PORT = 8105
DEFAULT_UDP_PORT = 17425
DEFAULT_NBNS_PORT = 13700
PRIV_NBNS_PORT = 137
DEFAULT_CLUSTER_NBNS_NAME = "SENVIA-CLUSTER"
DEFAULT_EDGE_SECRET = "senvia-edge-lan-v175"
MAX_HTTP_BODY_BYTES = 262_144
MAX_NAS_FILE_BYTES = 16 * 1024 * 1024
MAX_PEERS = 32
MAX_TOTAL_SHARDS = 256
MAX_EXEC_SHARDS = 128
MAX_SHARD_INDEX = 4095
MAX_CONCURRENT_JOBS = 4
ALLOWED_TASKS = frozenset({"quadrivium_world_sweep", "compute_bench"})
UDP_PROBE_COOLDOWN_SEC = 15.0

LINUX_DIR = Path(__file__).resolve().parent
BIOME_NAMES_3X3 = (
    "NW Alpine Tundra Ridge",
    "N Kyoto Bamboo Grove",
    "NE Red Rock Canyon Mesa",
    "W Cypress Bayou Swamp",
    "C PNW Sanctuary Forest",
    "E Sonoran Arid Desert",
    "SW Tropical Jungle Pyramid",
    "S Salish Coastal Estuary",
    "SE Volcanic Basalt Caldera",
)


def edge_secret() -> str:
    return os.environ.get("SENVIA_EDGE_AUTH_TOKEN", DEFAULT_EDGE_SECRET).strip() or DEFAULT_EDGE_SECRET


def compute_edge_v1_sig(payload: str, secret: str | None = None) -> str:
    sec = (secret or edge_secret()).strip() or DEFAULT_EDGE_SECRET
    raw = f"SENVIA_EDGE_V1|{sec}|{payload}".encode("utf-8")
    return hashlib.sha256(raw).hexdigest()


def verify_edge_v1_sig(candidate_hex: str, payload: str, secret: str | None = None) -> bool:
    if not candidate_hex or len(candidate_hex) != 64:
        return False
    expected = compute_edge_v1_sig(payload, secret=secret)
    return hmac.compare_digest(candidate_hex.lower(), expected.lower())


def is_strict_rfc1918_or_loopback(host_port: str) -> bool:
    raw = (host_port or "").strip()
    if raw.startswith("http://"):
        raw = raw[7:]
    elif raw.startswith("https://"):
        raw = raw[8:]
    raw = raw.split("/", 1)[0].strip()
    if raw.startswith("[") and "]" in raw:
        host = raw[1:raw.index("]")].lower()
    else:
        host = raw.split(":", 1)[0].lower()
    if host in ("localhost", "127.0.0.1", "::1"):
        return True
    try:
        ip = ipaddress.ip_address(host)
        return ip.is_loopback or (
            isinstance(ip, ipaddress.IPv4Address)
            and (
                ip in ipaddress.ip_network("10.0.0.0/8")
                or ip in ipaddress.ip_network("172.16.0.0/12")
                or ip in ipaddress.ip_network("192.168.0.0/16")
            )
        )
    except ValueError:
        return False


def normalize_host_port(raw: str, default_port: int = DEFAULT_HTTP_PORT) -> str:
    s = (raw or "").strip()
    if s.startswith("http://"):
        s = s[7:]
    elif s.startswith("https://"):
        s = s[8:]
    s = s.split("/", 1)[0].strip()
    if ":" not in s:
        s = f"{s}:{default_port}"
    return s


def interpret_deterministic_ip(ip_str: str) -> dict:
    clean = (ip_str or "").strip().split(":", 1)[0].split("/", 1)[0]
    parts = clean.split(".")
    octet = int(parts[3]) if len(parts) == 4 and parts[3].isdigit() else -1
    if 10 <= octet <= 19:
        role, label = "MASTER_NAS_COORDINATOR", "Master Coordinator & NAS Vault"
    elif 20 <= octet <= 29:
        role, label = "DESKTOP_CAD_WORKSTATION", "Desktop / CAD / LLM Workstation"
    elif 30 <= octet <= 39:
        role, label = "EDGE_GPIO_ROBOTICS", "Edge Raspberry Pi / GPIO PID"
    elif 40 <= octet <= 49:
        role, label = "LEGACY_COMPANION", "Legacy 32-bit Companion"
    elif 50 <= octet <= 59:
        role, label = "MOBILE_SENTIA_STYLUS", "Mobile Sentia / Stylus Node"
    else:
        role, label = "DYNAMIC_DHCP_PEER", "Dynamic DHCP Peer"
    return {"ip": clean, "last_octet": octet, "role_code": role, "label": label}


def recommend_deterministic_ip(target_id: str, subnet_prefix: str = "192.168.1", slot_offset: int = 0) -> str:
    t = (target_id or "").lower()
    if "macmini" in t or "nas" in t:
        base = 10
    elif "desktop" in t or "l64" in t or "x86_64" in t:
        base = 20
    elif "rpi" in t or "gpio" in t:
        base = 30
    elif "lhpup" in t or "i686" in t or "503" in t:
        base = 40
    elif "android" in t or "mobile" in t:
        base = 50
    else:
        base = 25
    return f"{subnet_prefix}.{base + max(0, min(9, slot_offset))}"


def deterministic_subnet_candidates(local_ip: str, port: int = DEFAULT_HTTP_PORT) -> list[str]:
    parts = (local_ip or "").strip().split(".")
    if len(parts) != 4:
        return []
    prefix = ".".join(parts[:3])
    return [f"{prefix}.{o}:{port}" for o in range(10, 60) if f"{prefix}.{o}" != local_ip]


def encode_rfc1002_netbios_name(raw_name: str, suffix: int = 0x20) -> bytes:
    cleaned = "".join(ch for ch in (raw_name or "").upper() if ch.isalnum() or ch == "-")[:15].ljust(15, " ")
    raw16 = cleaned.encode("ascii") + bytes([suffix & 0xFF])
    out = bytearray(32)
    for i, b in enumerate(raw16):
        out[i * 2] = ord("A") + ((b >> 4) & 0x0F)
        out[i * 2 + 1] = ord("A") + (b & 0x0F)
    return bytes(out)


def decode_rfc1002_netbios_name(encoded: bytes) -> tuple[str, int] | None:
    if len(encoded) != 32:
        return None
    raw = bytearray(16)
    for i in range(16):
        hi = encoded[i * 2] - ord("A")
        lo = encoded[i * 2 + 1] - ord("A")
        if not (0 <= hi <= 15 and 0 <= lo <= 15):
            return None
        raw[i] = (hi << 4) | lo
    return raw[:15].decode("ascii", errors="ignore").rstrip(" "), int(raw[15])


def build_nbns_query_packet(name: str = DEFAULT_CLUSTER_NBNS_NAME, tx_id: int = 0x5E7A) -> bytes:
    enc = encode_rfc1002_netbios_name(name, 0x20)
    hdr = bytes([(tx_id >> 8) & 0xFF, tx_id & 0xFF, 0x01, 0x10, 0x00, 0x01, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00])
    return hdr + bytes([32]) + enc + bytes([0x00, 0x00, 0x20, 0x00, 0x01])


def build_nbns_response_packet(tx_id: int, encoded_name: bytes, ipv4_str: str, ttl: int = 120) -> bytes:
    ip_bytes = socket.inet_aton(ipv4_str)
    hdr = bytes([(tx_id >> 8) & 0xFF, tx_id & 0xFF, 0x85, 0x00, 0x00, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x00])
    ans = bytes([32]) + encoded_name + bytes([0x00, 0x00, 0x20, 0x00, 0x01])
    ans += ttl.to_bytes(4, "big") + bytes([0x00, 0x06, 0x00, 0x00]) + ip_bytes
    return hdr + ans


def parse_nbns_packet(raw: bytes) -> dict | None:
    if len(raw) < 50:
        return None
    tx_id = (raw[0] << 8) | raw[1]
    flags = (raw[2] << 8) | raw[3]
    is_resp = bool(flags & 0x8000)
    if raw[12] != 32:
        return None
    enc = raw[13:45]
    decoded = decode_rfc1002_netbios_name(enc)
    if decoded is None:
        return None
    name, suffix = decoded
    info: dict = {"tx_id": tx_id, "is_response": is_resp, "name": name, "suffix": suffix, "encoded_name": enc, "ipv4": None}
    if is_resp and len(raw) >= 62:
        rd_len = (raw[54] << 8) | raw[55]
        if rd_len >= 6:
            info["ipv4"] = ".".join(str(b) for b in raw[58:62])
    return info


def _safe_nas_path(nas_dir: Path, rel_path: str) -> Path | None:
    if not rel_path or "\x00" in rel_path or "\\" in rel_path or rel_path.startswith("/"):
        return None
    parts = Path(rel_path).parts
    if any(p in ("", ".", "..") for p in parts):
        return None
    base = nas_dir.resolve()
    cand = (base / rel_path).resolve()
    try:
        cand.relative_to(base)
    except ValueError:
        return None
    return cand


def primary_local_ip() -> str:
    try:
        s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        try:
            s.connect(("10.255.255.255", 1))
            ip = s.getsockname()[0]
            if is_strict_rfc1918_or_loopback(ip):
                return ip
        finally:
            s.close()
    except OSError:
        pass
    return "127.0.0.1"


def detect_free_ram_mb() -> int:
    meminfo = Path("/proc/meminfo")
    if meminfo.is_file():
        try:
            for line in meminfo.read_text(encoding="utf-8", errors="ignore").splitlines():
                if line.startswith("MemAvailable:"):
                    return max(64, int(line.split()[1]) // 1024)
        except Exception:
            pass
    if sys.platform == "darwin":
        try:
            out = subprocess.check_output(["vm_stat"], text=True, timeout=1.5)
            page_sz = 4096
            pages = 0
            for line in out.splitlines():
                if "page size of" in line:
                    page_sz = int("".join(ch for ch in line if ch.isdigit()) or "4096")
                elif line.startswith(("Pages free:", "Pages inactive:", "Pages speculative:")):
                    num = line.split(":", 1)[1].strip().rstrip(".")
                    if num.isdigit():
                        pages += int(num)
            if pages > 0:
                return max(64, (pages * page_sz) // (1024 * 1024))
        except Exception:
            pass
    return 1024


def detect_target_id() -> str:
    rel = Path("/etc/senvia/os-release.json")
    if rel.is_file():
        try:
            data = json.loads(rel.read_text(encoding="utf-8"))
            if data.get("target_id"):
                return str(data["target_id"])
        except Exception:
            pass
    if sys.platform == "darwin":
        return "darwin-macos"
    mach = platform.machine().lower()
    if "aarch64" in mach or "arm" in mach:
        return "rpi-arm64"
    if "64" in mach:
        return "x86_64-l64-601"
    return "x86-lhpup-503"


def probe_local_tcp(port: int, timeout: float = 0.12) -> bool:
    s = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
    s.settimeout(timeout)
    try:
        return s.connect_ex(("127.0.0.1", port)) == 0
    except OSError:
        return False
    finally:
        s.close()


def node_compute_score(node: dict) -> float:
    cores = max(1.0, float(node.get("cores", 1)))
    load = max(0.0, min(0.95, float(node.get("load_1m", 0.0)) / cores))
    latency = max(0.0, float(node.get("latency_ms", 0.0)))
    target = str(node.get("target", ""))
    arch_factor = 1.35 if "macmini" in target or "darwin" in target else (
        1.20 if "x86_64" in target else (0.70 if "503" in target else 1.0)
    )
    return max(0.15, cores * arch_factor * (1.0 - 0.65 * load) / (1.0 + latency / 80.0))


def plan_weighted_shards(nodes: list[dict], total_shards: int) -> list[int]:
    if not nodes or total_shards <= 0:
        return []
    scores = [node_compute_score(n) for n in nodes]
    s_sum = sum(scores) or 1.0
    exact = [total_shards * (sc / s_sum) for sc in scores]
    counts = [int(math.floor(x)) for x in exact]
    rems = [x - c for x, c in zip(exact, counts)]
    left = total_shards - sum(counts)
    used: set[int] = set()
    while left > 0:
        best_i = -1
        best_r = -1.0
        for i, r in enumerate(rems):
            if i in used:
                continue
            if r > best_r + 1e-12 or (abs(r - best_r) <= 1e-12 and best_i >= 0 and scores[i] > scores[best_i]):
                best_r = r
                best_i = i
        if best_i < 0:
            used.clear()
            continue
        counts[best_i] += 1
        used.add(best_i)
        left -= 1
    return counts


def execute_local_shard(task: str, shard_indices: list[int], params: dict, node_id: str) -> dict:
    t0 = time.perf_counter()
    results = []
    if task == "quadrivium_world_sweep":
        # Reuse senvia_grove_3d_studio when importable for exact Quadrivium parity
        grove_nodes = 115
        try:
            if str(LINUX_DIR) not in sys.path:
                sys.path.insert(0, str(LINUX_DIR))
            import senvia_grove_3d_studio as g3d  # type: ignore
            snap = g3d.build_quadrivium_snapshot(max_depth=12)
            grove_nodes = int(snap.get("nodes", 115))
        except Exception:
            pass
        now_hour = (time.time() / 3600.0) % 24.0
        for idx in shard_indices:
            si = int(idx) % 9
            sx = (si % 3) - 1
            sz = (si // 3) - 1
            lon_deg = -122.4 + sx * 12.0
            lat_deg = 48.75 - sz * 14.0
            # Normalized S^3 glome sky quaternion (w, x, y, z)
            half_lat = math.radians(lat_deg) * 0.5
            half_lon = math.radians(lon_deg) * 0.5
            qw = math.cos(half_lat) * math.cos(half_lon)
            qx = math.sin(half_lat) * math.cos(half_lon)
            qy = math.cos(half_lat) * math.sin(half_lon)
            qz = math.sin(half_lat) * math.sin(half_lon)
            q_norm = math.sqrt(qw * qw + qx * qx + qy * qy + qz * qz)
            sun_elev = math.degrees(math.asin(max(-1.0, min(1.0, math.sin(math.radians(lat_deg)) * 0.25 + math.cos(math.radians(lat_deg)) * math.cos(math.radians((now_hour - 12.0) * 15.0 + lon_deg * 0.05))))))
            digest = hashlib.sha256(f"{si}:{sx},{sz}:{BIOME_NAMES_3X3[si]}:{grove_nodes}:{q_norm:.6f}".encode("utf-8")).hexdigest()[:16]
            results.append({
                "sector_idx": si,
                "coords": [sx, sz],
                "biome": BIOME_NAMES_3X3[si],
                "nodes": grove_nodes,
                "glome_q_norm": round(q_norm, 9),
                "sun_elev_deg": round(sun_elev, 2),
                "sector_sha": digest,
            })
        elapsed_ms = (time.perf_counter() - t0) * 1000.0
        return {
            "ok": True,
            "node_id": node_id,
            "task": task,
            "shard_count": len(shard_indices),
            "elapsed_ms": round(elapsed_ms, 2),
            "results": results,
        }

    # Default: deterministic SHA-256 chain + harmonic RK4 integration compute_bench
    iters = max(200, min(50000, int(params.get("iterations", 3000))))
    for idx in shard_indices:
        si = int(idx)
        h = hashlib.sha256(f"senvia-bench:{si}".encode("utf-8")).digest()
        y = 1.0 + si * 0.01
        v = 0.0
        dt = 0.01
        for k in range(iters):
            if (k & 31) == 0:
                h = hashlib.sha256(h).digest()
            k1y = v; k1v = -y
            k2y = v + 0.5 * dt * k1v; k2v = -(y + 0.5 * dt * k1y)
            k3y = v + 0.5 * dt * k2v; k3v = -(y + 0.5 * dt * k2y)
            k4y = v + dt * k3v; k4v = -(y + dt * k3y)
            y += (dt / 6.0) * (k1y + 2.0 * k2y + 2.0 * k3y + k4y)
            v += (dt / 6.0) * (k1v + 2.0 * k2v + 2.0 * k3v + k4v)
        results.append({
            "shard_idx": si,
            "ops_completed": iters,
            "rk4_energy": round(0.5 * (y * y + v * v), 6),
            "result_sha256": h.hex()[:16],
        })
    elapsed_ms = (time.perf_counter() - t0) * 1000.0
    return {
        "ok": True,
        "node_id": node_id,
        "task": task,
        "shard_count": len(shard_indices),
        "elapsed_ms": round(elapsed_ms, 2),
        "results": results,
    }


def http_json(url: str, method: str = "GET", body: dict | None = None, timeout: float = 4.0) -> dict:
    parsed_hp = url.split("://", 1)[-1].split("/", 1)[0]
    if not is_strict_rfc1918_or_loopback(parsed_hp):
        raise ValueError(f"Blocked non-private LAN destination: {parsed_hp}")
    path = "/" + url.split("://", 1)[-1].split("/", 1)[1] if "/" in url.split("://", 1)[-1] else "/"
    data = json.dumps(body).encode("utf-8") if body is not None else None
    headers = {
        "User-Agent": f"SenviaOS-Cluster/{SENVIA_VER}",
        "X-Senvia-Edge-Auth": compute_edge_v1_sig(f"{method}:{path}"),
    }
    if data is not None:
        headers["Content-Type"] = "application/json"
    req = urllib.request.Request(url, data=data, headers=headers, method=method)
    with urllib.request.urlopen(req, timeout=timeout) as resp:
        return json.loads(resp.read().decode("utf-8"))


class ClusterMeshNode:
    def __init__(
        self,
        host: str,
        port: int,
        node_id: str | None = None,
        target_override: str | None = None,
        advertise_ip: str | None = None,
        nas_dir: Path | None = None,
        nbns_name: str = DEFAULT_CLUSTER_NBNS_NAME,
    ):
        self.bind_host = host
        self.port = port
        self.advertise_ip = advertise_ip or (host if host not in ("0.0.0.0", "") else primary_local_ip())
        self.target = target_override or detect_target_id()
        short_host = socket.gethostname().split(".")[0][:18]
        self.node_id = node_id or f"{self.target}-{short_host}-{port}"
        self.nas_dir = (nas_dir or (Path.home() / ".senvia" / "cluster_nas")).resolve()
        self.nas_dir.mkdir(parents=True, exist_ok=True)
        self.nbns_name = (nbns_name or DEFAULT_CLUSTER_NBNS_NAME).upper()[:15]
        self.lock = threading.Lock()
        self.peers: dict[str, dict] = {}
        self.udp_probe_last_ts: dict[str, float] = {}
        self.job_semaphore = threading.BoundedSemaphore(MAX_CONCURRENT_JOBS)
        self.last_job: dict | None = None

    def nas_list_files(self) -> list[dict]:
        items: list[dict] = []
        base = self.nas_dir.resolve()
        for fp in sorted(base.rglob("*")):
            if not fp.is_file() or fp.name.endswith(".tmp"):
                continue
            try:
                rel = fp.relative_to(base).as_posix()
                data = fp.read_bytes()
                sha = hashlib.sha256(data).hexdigest()
                items.append({"path": rel, "size": len(data), "sha256": sha, "mtime": round(fp.stat().st_mtime, 2)})
            except OSError:
                continue
        return items

    def self_info(self) -> dict:
        try:
            load_1m = round(os.getloadavg()[0], 2)
        except OSError:
            load_1m = 0.0
        has_llama = probe_local_tcp(8080)
        has_ollama = probe_local_tcp(11434)
        llm_url = (
            f"http://{self.advertise_ip}:8080/v1" if has_llama
            else (f"http://{self.advertise_ip}:11434/v1" if has_ollama else "")
        )
        return {
            "node_id": self.node_id,
            "host_port": f"{self.advertise_ip}:{self.port}",
            "target": self.target,
            "arch": platform.machine(),
            "cores": os.cpu_count() or 1,
            "free_ram_mb": detect_free_ram_mb(),
            "load_1m": load_1m,
            "latency_ms": 0.0,
            "has_llm": has_llama or has_ollama,
            "llm_url": llm_url,
            "has_gpio_pid": probe_local_tcp(8095),
            "has_grove_3d": probe_local_tcp(8097),
            "using_default_lan_token": edge_secret() == DEFAULT_EDGE_SECRET,
            "version": SENVIA_VER,
            "last_seen": time.time(),
            "is_self": True,
        }

    def add_or_probe_peer(self, raw_hp: str) -> dict:
        hp = normalize_host_port(raw_hp)
        if not is_strict_rfc1918_or_loopback(hp):
            raise ValueError(f"BLOCKED: '{hp}' is not loopback or RFC-1918 private LAN")
        if hp == f"{self.advertise_ip}:{self.port}" or (self.advertise_ip == "127.0.0.1" and hp == f"127.0.0.1:{self.port}"):
            return self.self_info()
        with self.lock:
            if hp not in self.peers and len(self.peers) >= MAX_PEERS:
                raise ValueError(f"BLOCKED: peer table full (max {MAX_PEERS} peers)")
        t0 = time.perf_counter()
        info = http_json(f"http://{hp}/api/cluster/node", method="GET", timeout=2.5)
        info["host_port"] = hp
        info["latency_ms"] = round((time.perf_counter() - t0) * 1000.0, 2)
        info["last_seen"] = time.time()
        info["is_self"] = False
        with self.lock:
            self.peers[hp] = info
        return info

    def refresh_peers(self) -> list[dict]:
        with self.lock:
            hps = list(self.peers.keys())
        online: list[dict] = []
        for hp in hps:
            try:
                info = self.add_or_probe_peer(hp)
                online.append(info)
            except Exception:
                with self.lock:
                    if hp in self.peers:
                        self.peers[hp]["offline"] = True
        return online

    def active_cluster_nodes(self) -> list[dict]:
        nodes = [self.self_info()]
        for p in self.refresh_peers():
            if not p.get("offline"):
                nodes.append(p)
        return nodes

    def pick_best_llm_route(self) -> dict:
        nodes = self.active_cluster_nodes()
        cands = [n for n in nodes if n.get("has_llm") and n.get("llm_url")]
        if not cands:
            return {"ok": False, "message": "No live :8080 llama-server or :11434 Ollama found in cluster", "nodes_checked": len(nodes)}
        cands.sort(key=lambda n: node_compute_score(n) + (n.get("free_ram_mb", 0) / 1024.0) * 1.5, reverse=True)
        best = cands[0]
        return {"ok": True, "node_id": best["node_id"], "target": best["target"], "llm_url": best["llm_url"], "candidates": len(cands)}

    def submit_distributed_job(self, task: str, total_shards: int | None = None, params: dict | None = None) -> dict:
        t0 = time.perf_counter()
        params = params or {}
        if total_shards is None:
            total_shards = 9 if task == "quadrivium_world_sweep" else max(8, len(self.active_cluster_nodes()) * 4)
        nodes = self.active_cluster_nodes()
        counts = plan_weighted_shards(nodes, total_shards)

        assignments: list[tuple[dict, list[int]]] = []
        cursor = 0
        for n, cnt in zip(nodes, counts):
            if cnt <= 0:
                continue
            shards = list(range(cursor, cursor + cnt))
            cursor += cnt
            assignments.append((n, shards))

        def run_one(node: dict, shards: list[int]) -> dict:
            if node.get("is_self"):
                res = execute_local_shard(task, shards, params, self.node_id)
                res["executed_on"] = self.node_id
                res["stolen"] = False
                return res
            hp = node["host_port"]
            try:
                res = http_json(
                    f"http://{hp}/api/cluster/exec_shard",
                    method="POST",
                    body={"task": task, "shards": shards, "params": params},
                    timeout=8.0,
                )
                res["executed_on"] = res.get("node_id", node["node_id"])
                res["stolen"] = False
                return res
            except Exception as exc:
                # Fault-tolerant work stealing: rerun failed remote shard locally
                stolen = execute_local_shard(task, shards, params, self.node_id)
                stolen["executed_on"] = self.node_id
                stolen["stolen"] = True
                stolen["stolen_from"] = node["node_id"]
                stolen["steal_reason"] = str(exc)[:100]
                return stolen

        reports = []
        with concurrent.futures.ThreadPoolExecutor(max_workers=max(1, len(assignments))) as pool:
            futs = [pool.submit(run_one, n, sh) for n, sh in assignments]
            for fut in futs:
                reports.append(fut.result())

        merged: list[dict] = []
        key_field = "sector_idx" if task == "quadrivium_world_sweep" else "shard_idx"
        for rep in reports:
            for item in rep.get("results", []):
                item_copy = dict(item)
                item_copy["executed_on"] = rep.get("executed_on")
                merged.append(item_copy)
        merged.sort(key=lambda x: int(x.get(key_field, 0)))

        quorum_sha = hashlib.sha256(json.dumps(merged, sort_keys=True).encode("utf-8")).hexdigest()[:24]
        total_ms = (time.perf_counter() - t0) * 1000.0
        out = {
            "ok": True,
            "coordinator": self.node_id,
            "task": task,
            "total_shards": total_shards,
            "nodes_participating": len({r["executed_on"] for r in reports}),
            "pooled_cores": sum(int(n.get("cores", 1)) for n in nodes),
            "pooled_ram_mb": sum(int(n.get("free_ram_mb", 0)) for n in nodes),
            "elapsed_ms": round(total_ms, 2),
            "quorum_sha256": quorum_sha,
            "per_node": [
                {
                    "node_id": r.get("executed_on"),
                    "shard_count": r.get("shard_count"),
                    "elapsed_ms": r.get("elapsed_ms"),
                    "stolen": r.get("stolen", False),
                }
                for r in reports
            ],
            "results": merged,
        }
        self.last_job = out
        return out

    def broadcast_udp_beacon(self, udp_port: int = DEFAULT_UDP_PORT) -> None:
        info = self.self_info()
        payload = json.dumps({"node_id": info["node_id"], "host_port": info["host_port"], "target": info["target"], "cores": info["cores"]})
        sig = compute_edge_v1_sig(f"UDP:{payload}")
        packet = json.dumps({"type": "SENVIA_CLUSTER_BEACON", "payload": payload, "sig": sig}).encode("utf-8")
        sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        try:
            sock.setsockopt(socket.SOL_SOCKET, socket.SO_BROADCAST, 1)
            sock.sendto(packet, ("255.255.255.255", udp_port))
        except OSError:
            pass
        finally:
            sock.close()


def dashboard_html(node: ClusterMeshNode) -> str:
    tok = compute_edge_v1_sig("POST:/api/cluster/submit")
    return f"""<!doctype html>
<html><head><meta charset="utf-8"/><meta name="viewport" content="width=device-width,initial-scale=1"/>
<title>SenviaOS v{SENVIA_VER} // Sovereign Compute Cluster (:8105)</title>
<style>
body{{background:#050f14;color:#e6f6fa;font-family:ui-monospace,Menlo,monospace;margin:0;padding:18px}}
.card{{background:#0b1f27;border:1px solid #1d5a66;border-radius:12px;padding:14px;margin-bottom:14px}}
h1{{color:#38f8ff;font-size:17px;margin:0 0 6px}} h2{{color:#facc15;font-size:13px;margin:0 0 8px}}
button{{background:#0e2e38;color:#38f8ff;border:1px solid #38f8ff;border-radius:8px;padding:7px 11px;margin:3px;cursor:pointer;font-family:inherit}}
input{{background:#041116;color:#e6f6fa;border:1px solid #1d5a66;border-radius:8px;padding:7px;font-family:inherit}}
table{{width:100%;border-collapse:collapse;font-size:12px}} td,th{{border-bottom:1px solid #163d47;padding:6px;text-align:left}}
pre{{background:#030c10;border:1px solid #15404a;border-radius:8px;padding:10px;overflow:auto;font-size:11px;max-height:280px}}
</style></head><body>
<div class="card"><h1>&#128423; SENVIA OS v{SENVIA_VER} // SOVEREIGN COMPUTE CLUSTER MESH (:{node.port})</h1>
<div id="summary">Loading cluster telemetry...</div></div>
<div class="card"><h2>CLUSTER ACTIONS (RFC-1918 PRIVATE LAN • SENVIA_EDGE_V1 SIGNED)</h2>
<input id="peerIp" placeholder="192.168.1.50:8105" size="22"/>
<button onclick="joinPeer()">+ Join Peer</button>
<button onclick="beacon()">LAN Beacon</button>
<button onclick="runJob('quadrivium_world_sweep')">9-Biome World Sweep</button>
<button onclick="runJob('compute_bench')">Multi-Node Benchmark</button>
<button onclick="llmRoute()">Best LLM Route</button>
</div>
<div class="card"><h2>LIVE NODE ROSTER</h2><table><thead><tr><th>Node ID</th><th>Host:Port</th><th>OS Target</th><th>Cores</th><th>Free RAM</th><th>LLM</th><th>GPIO</th><th>RTT</th></tr></thead><tbody id="roster"></tbody></table></div>
<div class="card"><h2>JOB / QUORUM LOG</h2><pre id="log">Ready.</pre></div>
<script>
const localTok = {json.dumps(tok)};
async function refresh(){{
  const r = await fetch('/api/cluster/peers'); const d = await r.json();
  document.getElementById('summary').textContent = 'Coordinator: ' + d.self.node_id + ' | Nodes: ' + d.nodes.length + ' | Pooled Cores: ' + d.pooled_cores + ' | Pooled Free RAM: ' + d.pooled_ram_mb + ' MB';
  const tb = document.getElementById('roster'); tb.innerHTML = '';
  for(const n of d.nodes){{
    const tr = document.createElement('tr');
    tr.innerHTML = `<td>${{n.node_id}}</td><td>${{n.host_port}}</td><td>${{n.target}}</td><td>${{n.cores}}</td><td>${{n.free_ram_mb}} MB</td><td>${{n.has_llm?'YES':'-'}}</td><td>${{n.has_gpio_pid?'YES':'-'}}</td><td>${{n.latency_ms}} ms</td>`;
    tb.appendChild(tr);
  }}
}}
async function joinPeer(){{
  const peer = document.getElementById('peerIp').value.trim(); if(!peer) return;
  const r = await fetch('/api/cluster/join',{{method:'POST',headers:{{'Content-Type':'application/json','X-Senvia-Edge-Auth':localTok}},body:JSON.stringify({{peer}})}});
  document.getElementById('log').textContent = JSON.stringify(await r.json(),null,2); refresh();
}}
async function beacon(){{
  const r = await fetch('/api/cluster/beacon',{{method:'POST',headers:{{'X-Senvia-Edge-Auth':localTok}}}});
  document.getElementById('log').textContent = JSON.stringify(await r.json(),null,2);
}}
async function runJob(task){{
  const r = await fetch('/api/cluster/submit',{{method:'POST',headers:{{'Content-Type':'application/json','X-Senvia-Edge-Auth':localTok}},body:JSON.stringify({{task}})}});
  document.getElementById('log').textContent = JSON.stringify(await r.json(),null,2); refresh();
}}
async function llmRoute(){{
  const r = await fetch('/api/cluster/llm_route');
  document.getElementById('log').textContent = JSON.stringify(await r.json(),null,2);
}}
refresh(); setInterval(refresh, 5000);
</script></body></html>"""


def make_handler(node: ClusterMeshNode, udp_port: int):
    class Handler(BaseHTTPRequestHandler):
        timeout = 10.0

        def log_message(self, fmt: str, *args) -> None:
            return

        def _send_json(self, code: int, obj: dict) -> None:
            raw = json.dumps(obj).encode("utf-8")
            self.send_response(code)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(raw)))
            self.end_headers()
            self.wfile.write(raw)

        def _check_lan_client(self) -> bool:
            return is_strict_rfc1918_or_loopback(self.client_address[0])

        def _check_auth(self, method: str, path: str) -> bool:
            client_ip = self.client_address[0]
            if not self._check_lan_client():
                return False
            hdr = self.headers.get("X-Senvia-Edge-Auth", "").strip()
            if verify_edge_v1_sig(hdr, f"{method}:{path}"):
                return True
            # Local browser dashboard convenience token (loopback only)
            if client_ip in ("127.0.0.1", "::1") and verify_edge_v1_sig(hdr, "POST:/api/cluster/submit"):
                return True
            return False

        def do_GET(self) -> None:
            if not self._check_lan_client():
                self._send_json(403, {"ok": False, "error": "non_lan_peer_blocked"})
                return
            path = self.path.split("?", 1)[0]
            if path == "/" or path == "/index.html":
                html = dashboard_html(node).encode("utf-8")
                self.send_response(200)
                self.send_header("Content-Type", "text/html; charset=utf-8")
                self.send_header("Content-Length", str(len(html)))
                self.end_headers()
                self.wfile.write(html)
                return
            if path == "/health" or path == "/api/cluster/node":
                self._send_json(200, node.self_info())
                return
            if path == "/api/cluster/peers":
                nodes = node.active_cluster_nodes()
                self._send_json(200, {
                    "ok": True,
                    "self": node.self_info(),
                    "nodes": nodes,
                    "pooled_cores": sum(int(n.get("cores", 1)) for n in nodes),
                    "pooled_ram_mb": sum(int(n.get("free_ram_mb", 0)) for n in nodes),
                })
                return
            if path == "/api/cluster/llm_route":
                self._send_json(200, node.pick_best_llm_route())
                return
            if path == "/api/cluster/topology":
                self._send_json(200, {
                    "ok": True,
                    "node_id": node.node_id,
                    "nbns_name": node.nbns_name,
                    "nbns_port": DEFAULT_NBNS_PORT,
                    "deterministic_role": interpret_deterministic_ip(node.advertise_ip),
                    "recommended_ip": recommend_deterministic_ip(node.target),
                    "nas_dir": str(node.nas_dir),
                    "nas_files_count": len(node.nas_list_files()),
                })
                return
            if path == "/api/cluster/nas/list":
                self._send_json(200, {"ok": True, "files": node.nas_list_files()})
                return
            if path == "/api/cluster/nas/get":
                from urllib.parse import parse_qs, urlparse
                qs = parse_qs(urlparse(self.path).query)
                rel = qs.get("path", [""])[0]
                target = _safe_nas_path(node.nas_dir, rel)
                if target is None or not target.is_file():
                    self._send_json(404, {"ok": False, "error": "nas_file_not_found_or_invalid_path"})
                    return
                raw = target.read_bytes()
                sha = hashlib.sha256(raw).hexdigest()
                self.send_response(200)
                self.send_header("Content-Type", "application/octet-stream")
                self.send_header("Content-Length", str(len(raw)))
                self.send_header("X-Senvia-Sha256", sha)
                self.end_headers()
                self.wfile.write(raw)
                return
            self._send_json(404, {"ok": False, "error": "not_found"})

        def do_POST(self) -> None:
            path = self.path.split("?", 1)[0]
            if not self._check_auth("POST", path):
                self._send_json(403, {"ok": False, "error": "invalid_edge_auth_or_non_lan_peer"})
                return
            try:
                ln = int(self.headers.get("Content-Length", "0") or "0")
            except ValueError:
                self._send_json(400, {"ok": False, "error": "invalid_content_length"})
                return
            if path == "/api/cluster/nas/put":
                from urllib.parse import parse_qs, urlparse
                if ln < 0 or ln > MAX_NAS_FILE_BYTES:
                    self._send_json(413, {"ok": False, "error": f"nas_file_too_large_max_{MAX_NAS_FILE_BYTES}"})
                    return
                qs = parse_qs(urlparse(self.path).query)
                rel = qs.get("path", [""])[0]
                target = _safe_nas_path(node.nas_dir, rel)
                if target is None:
                    self._send_json(400, {"ok": False, "error": "invalid_nas_path"})
                    return
                data = self.rfile.read(ln) if ln > 0 else b""
                target.parent.mkdir(parents=True, exist_ok=True)
                tmp = target.with_suffix(target.suffix + ".tmp")
                tmp.write_bytes(data)
                tmp.replace(target)
                sha = hashlib.sha256(data).hexdigest()
                self._send_json(200, {"ok": True, "path": rel, "size": len(data), "sha256": sha})
                return
            if ln < 0 or ln > MAX_HTTP_BODY_BYTES:
                self._send_json(413, {"ok": False, "error": f"payload_too_large_max_{MAX_HTTP_BODY_BYTES}"})
                return
            raw = self.rfile.read(ln) if ln > 0 else b"{}"
            try:
                body = json.loads(raw.decode("utf-8"))
                if not isinstance(body, dict):
                    body = {}
            except Exception:
                self._send_json(400, {"ok": False, "error": "invalid_json_body"})
                return
            if path == "/api/cluster/join":
                peer_raw = str(body.get("peer", "")).strip()
                try:
                    info = node.add_or_probe_peer(peer_raw)
                    self._send_json(200, {"ok": True, "peer": info})
                except Exception as exc:
                    self._send_json(400, {"ok": False, "error": str(exc)})
                return
            if path == "/api/cluster/beacon":
                node.broadcast_udp_beacon(udp_port)
                self._send_json(200, {"ok": True, "udp_port": udp_port})
                return
            if path == "/api/cluster/exec_shard":
                task = str(body.get("task", "compute_bench"))
                if task not in ALLOWED_TASKS:
                    self._send_json(400, {"ok": False, "error": f"unsupported_task:{task}"})
                    return
                raw_shards = body.get("shards", [0])
                if not isinstance(raw_shards, list) or not (1 <= len(raw_shards) <= MAX_EXEC_SHARDS):
                    self._send_json(400, {"ok": False, "error": f"invalid_shard_list_max_{MAX_EXEC_SHARDS}"})
                    return
                try:
                    shards = [int(s) for s in raw_shards]
                except (TypeError, ValueError):
                    self._send_json(400, {"ok": False, "error": "non_integer_shard_index"})
                    return
                if any(s < 0 or s > MAX_SHARD_INDEX for s in shards):
                    self._send_json(400, {"ok": False, "error": f"shard_index_out_of_range_0_{MAX_SHARD_INDEX}"})
                    return
                params = body.get("params", {})
                if not isinstance(params, dict):
                    params = {}
                if not node.job_semaphore.acquire(blocking=False):
                    self._send_json(429, {"ok": False, "error": "cluster_worker_busy"})
                    return
                try:
                    self._send_json(200, execute_local_shard(task, shards, params, node.node_id))
                finally:
                    node.job_semaphore.release()
                return
            if path == "/api/cluster/submit":
                task = str(body.get("task", "quadrivium_world_sweep"))
                if task not in ALLOWED_TASKS:
                    self._send_json(400, {"ok": False, "error": f"unsupported_task:{task}"})
                    return
                total_shards_raw = body.get("total_shards")
                total_shards_val: int | None = None
                if total_shards_raw is not None:
                    try:
                        total_shards_val = int(total_shards_raw)
                    except (TypeError, ValueError):
                        self._send_json(400, {"ok": False, "error": "invalid_total_shards"})
                        return
                    if not (1 <= total_shards_val <= MAX_TOTAL_SHARDS):
                        self._send_json(400, {"ok": False, "error": f"total_shards_out_of_range_1_{MAX_TOTAL_SHARDS}"})
                        return
                params = body.get("params", {})
                if not isinstance(params, dict):
                    params = {}
                if not node.job_semaphore.acquire(blocking=False):
                    self._send_json(429, {"ok": False, "error": "cluster_coordinator_busy"})
                    return
                try:
                    rep = node.submit_distributed_job(task, total_shards=total_shards_val, params=params)
                    self._send_json(200, rep)
                finally:
                    node.job_semaphore.release()
                return
            self._send_json(404, {"ok": False, "error": "not_found"})
    return Handler


def accept_udp_beacon_packet(node: ClusterMeshNode, raw_bytes: bytes, sender_ip: str, now_ts: float | None = None) -> tuple[bool, str]:
    """Validates a UDP cluster beacon (RFC-1918, constant-time sig, sender-IP match, rate limit)."""
    if not is_strict_rfc1918_or_loopback(sender_ip):
        return False, "non_lan_sender"
    try:
        msg = json.loads(raw_bytes.decode("utf-8"))
        if msg.get("type") != "SENVIA_CLUSTER_BEACON":
            return False, "wrong_type"
        payload = str(msg.get("payload", ""))
        sig = str(msg.get("sig", ""))
        if not verify_edge_v1_sig(sig, f"UDP:{payload}"):
            return False, "bad_sig"
        pinfo = json.loads(payload)
        hp = normalize_host_port(str(pinfo.get("host_port", "")))
        adv_ip = hp.split(":", 1)[0]
        if not hp or not is_strict_rfc1918_or_loopback(hp) or adv_ip != sender_ip:
            return False, "ip_mismatch_anti_ssrf"
        if hp == f"{node.advertise_ip}:{node.port}":
            return False, "self_beacon"
        ts = time.monotonic() if now_ts is None else now_ts
        with node.lock:
            prev = node.udp_probe_last_ts.get(sender_ip, -999.0)
            if ts - prev < UDP_PROBE_COOLDOWN_SEC:
                return False, "rate_limited"
            node.udp_probe_last_ts[sender_ip] = ts
        return True, hp
    except Exception:
        return False, "malformed"


def start_udp_listener(node: ClusterMeshNode, udp_port: int, stop_event: threading.Event) -> None:
    def loop() -> None:
        sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        try:
            sock.bind(("", udp_port))
            sock.settimeout(1.0)
        except OSError:
            sock.close()
            return
        while not stop_event.is_set():
            try:
                data, addr = sock.recvfrom(4096)
                ok, hp_or_reason = accept_udp_beacon_packet(node, data, addr[0])
                if ok:
                    try:
                        node.add_or_probe_peer(hp_or_reason)
                    except Exception:
                        pass
            except socket.timeout:
                continue
            except Exception:
                continue
        sock.close()

    t = threading.Thread(target=loop, daemon=True, name="senvia-cluster-udp")
    t.start()


def start_nbns_listener(node: ClusterMeshNode, nbns_port: int, stop_event: threading.Event) -> None:
    def loop() -> None:
        sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        try:
            sock.bind(("", nbns_port))
            sock.settimeout(1.0)
        except OSError:
            sock.close()
            return
        while not stop_event.is_set():
            try:
                data, addr = sock.recvfrom(1024)
                if not is_strict_rfc1918_or_loopback(addr[0]):
                    continue
                parsed = parse_nbns_packet(data)
                if parsed and not parsed["is_response"] and parsed["name"] in (DEFAULT_CLUSTER_NBNS_NAME, node.nbns_name):
                    resp = build_nbns_response_packet(parsed["tx_id"], parsed["encoded_name"], node.advertise_ip)
                    sock.sendto(resp, addr)
            except socket.timeout:
                continue
            except Exception:
                continue
        sock.close()

    threading.Thread(target=loop, daemon=True, name=f"senvia-nbns-{nbns_port}").start()


def run_self_test() -> None:
    import tempfile
    # 1) RFC-1918 guard + Deterministic IP + RFC 1002 NetBIOS NBNS codec tests
    assert is_strict_rfc1918_or_loopback("127.0.0.1:8105")
    assert is_strict_rfc1918_or_loopback("192.168.1.50:8105")
    assert not is_strict_rfc1918_or_loopback("8.8.8.8:8105")
    assert not is_strict_rfc1918_or_loopback("172.32.0.1:8105")
    assert interpret_deterministic_ip("192.168.1.12")["role_code"] == "MASTER_NAS_COORDINATOR"
    assert interpret_deterministic_ip("192.168.1.33")["role_code"] == "EDGE_GPIO_ROBOTICS"
    assert interpret_deterministic_ip("192.168.1.54")["role_code"] == "MOBILE_SENTIA_STYLUS"
    assert recommend_deterministic_ip("macmini-lts-x64") == "192.168.1.10"
    assert len(deterministic_subnet_candidates("192.168.1.50")) == 49
    enc = encode_rfc1002_netbios_name("SENVIA-CLUSTER", 0x20)
    assert len(enc) == 32 and decode_rfc1002_netbios_name(enc) == ("SENVIA-CLUSTER", 0x20)
    q_pkt = build_nbns_query_packet("SENVIA-CLUSTER", 0x5E7A)
    q_parsed = parse_nbns_packet(q_pkt)
    assert q_parsed and not q_parsed["is_response"] and q_parsed["name"] == "SENVIA-CLUSTER"
    r_pkt = build_nbns_response_packet(q_parsed["tx_id"], q_parsed["encoded_name"], "192.168.1.12")
    r_parsed = parse_nbns_packet(r_pkt)
    assert r_parsed and r_parsed["is_response"] and r_parsed["ipv4"] == "192.168.1.12"

    # 2) Live 2-node socket cluster sweep + compute_bench + NAS put/list/get
    tmp_nas_a = Path(tempfile.mkdtemp(prefix="senvia_nas_a_"))
    tmp_nas_b = Path(tempfile.mkdtemp(prefix="senvia_nas_b_"))
    srv_a = ThreadingHTTPServer(("127.0.0.1", 0), None)  # type: ignore
    port_a = srv_a.server_address[1]
    node_a = ClusterMeshNode("127.0.0.1", port_a, node_id="node-macmini", target_override="macmini-lts-x64", advertise_ip="127.0.0.1", nas_dir=tmp_nas_a)
    srv_a.RequestHandlerClass = make_handler(node_a, DEFAULT_UDP_PORT)

    srv_b = ThreadingHTTPServer(("127.0.0.1", 0), None)  # type: ignore
    port_b = srv_b.server_address[1]
    node_b = ClusterMeshNode("127.0.0.1", port_b, node_id="node-rpi5", target_override="rpi-arm64", advertise_ip="127.0.0.1", nas_dir=tmp_nas_b)
    srv_b.RequestHandlerClass = make_handler(node_b, DEFAULT_UDP_PORT)

    ta = threading.Thread(target=srv_a.serve_forever, daemon=True)
    tb = threading.Thread(target=srv_b.serve_forever, daemon=True)
    ta.start()
    tb.start()
    try:
        join_res = http_json(f"http://127.0.0.1:{port_a}/api/cluster/join", method="POST", body={"peer": f"127.0.0.1:{port_b}"})
        assert join_res["ok"] is True

        sweep = http_json(f"http://127.0.0.1:{port_a}/api/cluster/submit", method="POST", body={"task": "quadrivium_world_sweep"})
        assert sweep["ok"] is True and len(sweep["results"]) == 9 and sweep["nodes_participating"] == 2
        assert len(sweep["quorum_sha256"]) == 24

        bench = http_json(
            f"http://127.0.0.1:{port_a}/api/cluster/submit",
            method="POST",
            body={"task": "compute_bench", "total_shards": 8, "params": {"iterations": 400}},
        )
        assert bench["ok"] is True and len(bench["results"]) == 8 and bench["nodes_participating"] == 2

        # 3) Security audit assertions: bad auth -> 403, invalid task -> 400, >256KB body -> 413, UDP IP spoof rejected
        bad_req = urllib.request.Request(
            f"http://127.0.0.1:{port_a}/api/cluster/submit",
            data=b'{"task":"compute_bench"}',
            headers={"Content-Type": "application/json", "X-Senvia-Edge-Auth": "0" * 64},
            method="POST",
        )
        try:
            urllib.request.urlopen(bad_req, timeout=2.0)
            raise AssertionError("Bad signature must return 403")
        except urllib.error.HTTPError as e:
            assert e.code == 403

        try:
            http_json(f"http://127.0.0.1:{port_a}/api/cluster/submit", method="POST", body={"task": "evil_shell"})
            raise AssertionError("Invalid task must return 400")
        except urllib.error.HTTPError as e:
            assert e.code == 400

        oversize_len = MAX_HTTP_BODY_BYTES + 32
        import http.client
        conn = http.client.HTTPConnection("127.0.0.1", port_a, timeout=2.0)
        conn.putrequest("POST", "/api/cluster/submit")
        conn.putheader("Content-Type", "application/json")
        conn.putheader("Content-Length", str(oversize_len))
        conn.putheader("X-Senvia-Edge-Auth", compute_edge_v1_sig("POST:/api/cluster/submit"))
        conn.endheaders()
        resp = conn.getresponse()
        assert resp.status == 413, f"Expected 413, got {resp.status}"
        conn.close()

        spoof_payload = json.dumps({"node_id": "spoof", "host_port": "192.168.1.99:8105", "target": "rpi-arm64", "cores": 4})
        spoof_pkt = json.dumps({"type": "SENVIA_CLUSTER_BEACON", "payload": spoof_payload, "sig": compute_edge_v1_sig(f"UDP:{spoof_payload}")}).encode("utf-8")
        ok_sp, reason_sp = accept_udp_beacon_packet(node_a, spoof_pkt, "192.168.1.10", now_ts=100.0)
        assert not ok_sp and reason_sp == "ip_mismatch_anti_ssrf"

        ok_legit_payload = json.dumps({"node_id": "legit", "host_port": "192.168.1.10:8105", "target": "rpi-arm64", "cores": 4})
        ok_legit_pkt = json.dumps({"type": "SENVIA_CLUSTER_BEACON", "payload": ok_legit_payload, "sig": compute_edge_v1_sig(f"UDP:{ok_legit_payload}")}).encode("utf-8")
        ok_l1, _ = accept_udp_beacon_packet(node_a, ok_legit_pkt, "192.168.1.10", now_ts=100.0)
        ok_l2, reason_l2 = accept_udp_beacon_packet(node_a, ok_legit_pkt, "192.168.1.10", now_ts=105.0)
        assert ok_l1 and (not ok_l2 and reason_l2 == "rate_limited")

        # 4) Sovereign NAS round-trip (put -> list -> get + path-traversal blocked)
        nas_bytes = b"SenviaOS v1.8.4 NAS Test Payload\n"
        put_req = urllib.request.Request(
            f"http://127.0.0.1:{port_a}/api/cluster/nas/put?path=test_vault.txt",
            data=nas_bytes,
            headers={"Content-Type": "application/octet-stream", "X-Senvia-Edge-Auth": compute_edge_v1_sig("POST:/api/cluster/nas/put")},
            method="POST",
        )
        put_resp = json.loads(urllib.request.urlopen(put_req, timeout=2.0).read().decode("utf-8"))
        assert put_resp["ok"] and put_resp["sha256"] == hashlib.sha256(nas_bytes).hexdigest()
        lst = http_json(f"http://127.0.0.1:{port_a}/api/cluster/nas/list")
        assert any(f["path"] == "test_vault.txt" for f in lst["files"])
        got = urllib.request.urlopen(f"http://127.0.0.1:{port_a}/api/cluster/nas/get?path=test_vault.txt", timeout=2.0).read()
        assert got == nas_bytes
        try:
            bad_nas = urllib.request.Request(
                f"http://127.0.0.1:{port_a}/api/cluster/nas/put?path=../escape.txt",
                data=b"nope",
                headers={"X-Senvia-Edge-Auth": compute_edge_v1_sig("POST:/api/cluster/nas/put")},
                method="POST",
            )
            urllib.request.urlopen(bad_nas, timeout=2.0)
            raise AssertionError("Path traversal must fail")
        except urllib.error.HTTPError as e:
            assert e.code == 400

        print("SENVIA_CLUSTER_MESH_SELF_TEST_OK", json.dumps({
            "version": SENVIA_VER,
            "nodes": 2,
            "sweep_sectors": len(sweep["results"]),
            "bench_shards": len(bench["results"]),
            "quorum_sha": sweep["quorum_sha256"][:16],
            "nbns_roundtrip": True,
            "nas_roundtrip_sha256": put_resp["sha256"][:16],
            "security_audit": {
                "constant_time_auth": True,
                "max_body_bytes": MAX_HTTP_BODY_BYTES,
                "max_nas_file_bytes": MAX_NAS_FILE_BYTES,
                "max_concurrent_jobs": MAX_CONCURRENT_JOBS,
                "udp_anti_ssrf_ip_pin": True,
                "nas_path_traversal_blocked": True,
                "using_default_lan_token": edge_secret() == DEFAULT_EDGE_SECRET,
            },
        }))
    finally:
        import shutil
        srv_a.shutdown(); srv_b.shutdown()
        srv_a.server_close(); srv_b.server_close()
        shutil.rmtree(tmp_nas_a, ignore_errors=True)
        shutil.rmtree(tmp_nas_b, ignore_errors=True)


def main() -> None:
    ap = argparse.ArgumentParser(description=f"SenviaOS v{SENVIA_VER} Sovereign Compute Cluster Mesh (:8105)")
    ap.add_argument("--host", default="0.0.0.0")
    ap.add_argument("--port", type=int, default=DEFAULT_HTTP_PORT)
    ap.add_argument("--udp-port", type=int, default=DEFAULT_UDP_PORT)
    ap.add_argument("--nbns-port", type=int, default=DEFAULT_NBNS_PORT)
    ap.add_argument("--nbns-name", default=DEFAULT_CLUSTER_NBNS_NAME)
    ap.add_argument("--nas-dir", default=None, help="Directory for Sovereign Cluster NAS vault")
    ap.add_argument("--node-id", default=None)
    ap.add_argument("--target", default=None)
    ap.add_argument("--seed", action="append", default=[], help="Initial RFC-1918 peer host:port to join")
    ap.add_argument("--no-udp", action="store_true")
    ap.add_argument("--self-test", action="store_true")
    args = ap.parse_args()

    if args.self_test:
        run_self_test()
        return

    nas_path = Path(args.nas_dir) if args.nas_dir else None
    node = ClusterMeshNode(args.host, args.port, node_id=args.node_id, target_override=args.target, nas_dir=nas_path, nbns_name=args.nbns_name)
    stop_ev = threading.Event()
    if not args.no_udp:
        start_udp_listener(node, args.udp_port, stop_ev)
        start_nbns_listener(node, args.nbns_port, stop_ev)
        node.broadcast_udp_beacon(args.udp_port)
    for seed in args.seed:
        try:
            node.add_or_probe_peer(seed)
        except Exception as exc:
            print(f"[WARN] Could not join seed {seed}: {exc}")

    srv = ThreadingHTTPServer((args.host, args.port), make_handler(node, args.udp_port))
    print(f"SenviaOS Cluster Mesh v{SENVIA_VER} listening on http://{node.advertise_ip}:{args.port} (node_id={node.node_id})")
    try:
        srv.serve_forever()
    except KeyboardInterrupt:
        pass
    finally:
        stop_ev.set()
        srv.server_close()


if __name__ == "__main__":
    main()
