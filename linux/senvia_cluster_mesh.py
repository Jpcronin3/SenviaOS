#!/usr/bin/env python3
"""
SenviaOS v1.8.1 — Sovereign Multi-Node Compute Cluster Mesh, Map-Reduce Coordinator & Web Studio (:8105).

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

SENVIA_VER = "1.8.1"
DEFAULT_HTTP_PORT = 8105
DEFAULT_UDP_PORT = 17425
DEFAULT_EDGE_SECRET = "senvia-edge-lan-v175"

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
    def __init__(self, host: str, port: int, node_id: str | None = None, target_override: str | None = None, advertise_ip: str | None = None):
        self.bind_host = host
        self.port = port
        self.advertise_ip = advertise_ip or (host if host not in ("0.0.0.0", "") else primary_local_ip())
        self.target = target_override or detect_target_id()
        short_host = socket.gethostname().split(".")[0][:18]
        self.node_id = node_id or f"{self.target}-{short_host}-{port}"
        self.lock = threading.Lock()
        self.peers: dict[str, dict] = {}
        self.last_job: dict | None = None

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
        def log_message(self, fmt: str, *args) -> None:
            return

        def _send_json(self, code: int, obj: dict) -> None:
            raw = json.dumps(obj).encode("utf-8")
            self.send_response(code)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(raw)))
            self.end_headers()
            self.wfile.write(raw)

        def _check_auth(self, method: str, path: str) -> bool:
            client_ip = self.client_address[0]
            if not is_strict_rfc1918_or_loopback(client_ip):
                return False
            hdr = self.headers.get("X-Senvia-Edge-Auth", "").strip()
            if hdr == compute_edge_v1_sig(f"{method}:{path}"):
                return True
            # Local browser dashboard convenience token (loopback only)
            if client_ip in ("127.0.0.1", "::1") and hdr == compute_edge_v1_sig("POST:/api/cluster/submit"):
                return True
            return False

        def do_GET(self) -> None:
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
            self._send_json(404, {"ok": False, "error": "not_found"})

        def do_POST(self) -> None:
            path = self.path.split("?", 1)[0]
            if not self._check_auth("POST", path):
                self._send_json(403, {"ok": False, "error": "invalid_edge_auth_or_non_lan_peer"})
                return
            ln = int(self.headers.get("Content-Length", "0") or "0")
            raw = self.rfile.read(ln) if ln > 0 else b"{}"
            try:
                body = json.loads(raw.decode("utf-8"))
            except Exception:
                body = {}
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
                shards = list(body.get("shards", [0]))
                params = dict(body.get("params", {}))
                self._send_json(200, execute_local_shard(task, shards, params, node.node_id))
                return
            if path == "/api/cluster/submit":
                task = str(body.get("task", "quadrivium_world_sweep"))
                total_shards = body.get("total_shards")
                params = dict(body.get("params", {}))
                rep = node.submit_distributed_job(task, total_shards=int(total_shards) if total_shards else None, params=params)
                self._send_json(200, rep)
                return
            self._send_json(404, {"ok": False, "error": "not_found"})
    return Handler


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
                if not is_strict_rfc1918_or_loopback(addr[0]):
                    continue
                msg = json.loads(data.decode("utf-8"))
                if msg.get("type") != "SENVIA_CLUSTER_BEACON":
                    continue
                payload = str(msg.get("payload", ""))
                sig = str(msg.get("sig", ""))
                if sig != compute_edge_v1_sig(f"UDP:{payload}"):
                    continue
                pinfo = json.loads(payload)
                hp = str(pinfo.get("host_port", ""))
                if hp and is_strict_rfc1918_or_loopback(hp) and hp != f"{node.advertise_ip}:{node.port}":
                    try:
                        node.add_or_probe_peer(hp)
                    except Exception:
                        pass
            except socket.timeout:
                continue
            except Exception:
                continue
        sock.close()

    t = threading.Thread(target=loop, daemon=True, name="senvia-cluster-udp")
    t.start()


def run_self_test() -> None:
    # 1) RFC-1918 guard tests
    assert is_strict_rfc1918_or_loopback("127.0.0.1:8105")
    assert is_strict_rfc1918_or_loopback("192.168.1.50:8105")
    assert not is_strict_rfc1918_or_loopback("8.8.8.8:8105")
    assert not is_strict_rfc1918_or_loopback("172.32.0.1:8105")

    # 2) Live 2-node socket cluster sweep + compute_bench
    srv_a = ThreadingHTTPServer(("127.0.0.1", 0), None)  # type: ignore
    port_a = srv_a.server_address[1]
    node_a = ClusterMeshNode("127.0.0.1", port_a, node_id="node-macmini", target_override="macmini-lts-x64", advertise_ip="127.0.0.1")
    srv_a.RequestHandlerClass = make_handler(node_a, DEFAULT_UDP_PORT)

    srv_b = ThreadingHTTPServer(("127.0.0.1", 0), None)  # type: ignore
    port_b = srv_b.server_address[1]
    node_b = ClusterMeshNode("127.0.0.1", port_b, node_id="node-rpi5", target_override="rpi-arm64", advertise_ip="127.0.0.1")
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
        print("SENVIA_CLUSTER_MESH_SELF_TEST_OK", json.dumps({
            "version": SENVIA_VER,
            "nodes": 2,
            "sweep_sectors": len(sweep["results"]),
            "bench_shards": len(bench["results"]),
            "quorum_sha": sweep["quorum_sha256"][:16],
        }))
    finally:
        srv_a.shutdown(); srv_b.shutdown()
        srv_a.server_close(); srv_b.server_close()


def main() -> None:
    ap = argparse.ArgumentParser(description=f"SenviaOS v{SENVIA_VER} Sovereign Compute Cluster Mesh (:8105)")
    ap.add_argument("--host", default="0.0.0.0")
    ap.add_argument("--port", type=int, default=DEFAULT_HTTP_PORT)
    ap.add_argument("--udp-port", type=int, default=DEFAULT_UDP_PORT)
    ap.add_argument("--node-id", default=None)
    ap.add_argument("--target", default=None)
    ap.add_argument("--seed", action="append", default=[], help="Initial RFC-1918 peer host:port to join")
    ap.add_argument("--no-udp", action="store_true")
    ap.add_argument("--self-test", action="store_true")
    args = ap.parse_args()

    if args.self_test:
        run_self_test()
        return

    node = ClusterMeshNode(args.host, args.port, node_id=args.node_id, target_override=args.target)
    stop_ev = threading.Event()
    if not args.no_udp:
        start_udp_listener(node, args.udp_port, stop_ev)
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
