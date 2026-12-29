#!/usr/bin/env python3
"""
SenviaOS v1.8.5 — Sovereign Multi-Arch Mariner Desktop Shell & Telemetry Server (:8096).
Runs natively with zero third-party dependencies on:
  - Raspberry Pi ARM64 (Lighthouse 64 Mariner 6.01 layered SFS architecture)
  - Lighthouse 64 Puppy Linux Mariner 6.01 (x86_64)
  - Lighthouse Pup Mariner 5.03 (32-bit x86 / i686)
"""
from __future__ import annotations

import argparse
import json
import math
import os
import platform
import shutil
import socket
import subprocess
import time
import urllib.request
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

SENVIA_VERSION = "1.8.5"
OS_RELEASE_PATHS = [
    Path("/etc/senvia/os-release.json"),
    Path(__file__).resolve().parent / "os_builder" / "senvia_os_manifest.json",
]

BRAILLE_DOTS = (
    (0, 0, 0x01), (0, 1, 0x02), (0, 2, 0x04), (0, 3, 0x40),
    (1, 0, 0x08), (1, 1, 0x10), (1, 2, 0x20), (1, 3, 0x80),
)


def render_braille_heart(columns: int = 18, rows: int = 9, scale: float = 1.0) -> str:
    """Renders the SenviaOS Healthy System State Braille Heart."""
    width, height = columns * 2, rows * 4
    pixels = []
    for py in range(height):
        row = []
        for px in range(width):
            x = (2.0 * (px + 0.5) / width - 1.0) * 1.35 / scale
            y = (1.0 - 2.0 * (py + 0.5) / height) * 1.35 / scale
            v = (x * x + y * y - 1.0) ** 3 - (x * x) * (y ** 3)
            row.append(v <= 0.0)
        pixels.append(row)
    lines = []
    for cy in range(0, height, 4):
        chars = []
        for cx in range(0, width, 2):
            mask = 0
            for dx, dy, bit in BRAILLE_DOTS:
                x, y = cx + dx, cy + dy
                if y < height and x < width and pixels[y][x]:
                    mask |= bit
            chars.append(chr(0x2800 + mask))
        lines.append("".join(chars))
    return "\n".join(lines)


def detect_os_profile() -> dict:
    for p in OS_RELEASE_PATHS:
        if p.is_file():
            try:
                data = json.loads(p.read_text(encoding="utf-8"))
                if "target_id" in data:
                    return data
            except Exception:
                pass
    mach = platform.machine().lower()
    if "aarch64" in mach or "arm" in mach:
        target = "rpi-arm64"
        base = "Lighthouse 64 Mariner 6.01 Architecture (ARM64 Native Port)"
    elif "64" in mach:
        target = "x86_64-l64-601"
        base = "Lighthouse 64 Puppy Linux Mariner 6.01 (x86_64)"
    else:
        target = "x86-lhpup-503"
        base = "Lighthouse Pup Mariner 5.03 (32-bit x86 / i686)"
    return {
        "os_name": "SenviaOS",
        "version": SENVIA_VERSION,
        "target_id": target,
        "mariner_base": base,
        "arch": platform.machine(),
        "kernel": platform.release(),
    }


def collect_cpu_cores_telemetry() -> list:
    cores = []
    cpu_count = os.cpu_count() or 1
    cpu_root = Path("/sys/devices/system/cpu")
    for i in range(cpu_count):
        cur_khz = None
        max_khz = None
        f_cur = cpu_root / f"cpu{i}" / "cpufreq" / "scaling_cur_freq"
        f_max = cpu_root / f"cpu{i}" / "cpufreq" / "cpuinfo_max_freq"
        try:
            if f_cur.is_file():
                cur_khz = int(f_cur.read_text(encoding="utf-8").strip())
            if f_max.is_file():
                max_khz = int(f_max.read_text(encoding="utf-8").strip())
        except Exception:
            pass
        cores.append({
            "core": i,
            "mhz": round(cur_khz / 1000.0, 1) if cur_khz else None,
            "max_mhz": round(max_khz / 1000.0, 1) if max_khz else None,
        })
    return cores


def collect_thermal_c() -> float | None:
    for cand in (
        Path("/sys/class/thermal/thermal_zone0/temp"),
        Path("/sys/class/hwmon/hwmon0/temp1_input"),
    ):
        try:
            if cand.is_file():
                raw = int(cand.read_text(encoding="utf-8").strip())
                return round(raw / 1000.0 if raw > 200 else float(raw), 1)
        except Exception:
            pass
    return None


def collect_memory_mb() -> dict:
    meminfo = Path("/proc/meminfo")
    if meminfo.is_file():
        vals = {}
        try:
            for line in meminfo.read_text(encoding="utf-8").splitlines():
                parts = line.split()
                if len(parts) >= 2:
                    vals[parts[0].rstrip(":")] = int(parts[1])
            total = vals.get("MemTotal", 0) // 1024
            avail = vals.get("MemAvailable", vals.get("MemFree", 0)) // 1024
            return {"total_mb": total, "available_mb": avail, "used_mb": max(0, total - avail)}
        except Exception:
            pass
    return {"total_mb": 0, "available_mb": 0, "used_mb": 0}


def collect_mounted_sfs_layers() -> list:
    layers = []
    mounts = Path("/proc/mounts")
    if mounts.is_file():
        try:
            for line in mounts.read_text(encoding="utf-8").splitlines():
                parts = line.split()
                if len(parts) >= 3 and (parts[2] == "squashfs" or ".sfs" in parts[0] or "pup_ro" in parts[1]):
                    layers.append({"source": parts[0], "mountpoint": parts[1], "fstype": parts[2]})
        except Exception:
            pass
    return layers


def collect_hardware_buses() -> dict:
    dev = Path("/dev")
    i2c = sorted(p.name for p in dev.glob("i2c-*")) if dev.is_dir() else []
    spi = sorted(p.name for p in dev.glob("spidev*")) if dev.is_dir() else []
    gpio = sorted(p.name for p in dev.glob("gpiochip*")) if dev.is_dir() else []
    pwm_root = Path("/sys/class/pwm")
    pwm = sorted(p.name for p in pwm_root.glob("pwmchip*")) if pwm_root.is_dir() else []
    return {"i2c": i2c, "spi": spi, "gpio": gpio, "pwm": pwm}


def collect_system_snapshot(pid_port: int = 8095) -> dict:
    disk = shutil.disk_usage("/")
    pid_online = False
    try:
        with urllib.request.urlopen(f"http://127.0.0.1:{pid_port}/api/status", timeout=0.35) as resp:
            pid_online = (resp.status == 200)
    except Exception:
        pid_online = False
    return {
        "profile": detect_os_profile(),
        "hostname": socket.gethostname(),
        "timestamp_utc": int(time.time()),
        "ascii_state": "READY [*]",
        "healthy_heart_braille": render_braille_heart(14, 7, 1.0),
        "cpu_cores": collect_cpu_cores_telemetry(),
        "thermal_c": collect_thermal_c(),
        "memory": collect_memory_mb(),
        "disk_root_gb": {
            "total": round(disk.total / (1024 ** 3), 2),
            "free": round(disk.free / (1024 ** 3), 2),
        },
        "sfs_layers": collect_mounted_sfs_layers(),
        "hardware_buses": collect_hardware_buses(),
        "rpi_pid_bridge_online": pid_online,
        "rpi_pid_url": f"http://127.0.0.1:{pid_port}/",
    }


DESKTOP_HTML = """<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8"/>
<meta name="viewport" content="width=device-width,initial-scale=1"/>
<title>SenviaOS v1.8.5 // Mariner Sovereign Desktop</title>
<style>
  body { background:#030c10; color:#e2f8fb; font-family:ui-monospace,monospace; margin:0; padding:18px; }
  header { display:flex; justify-content:space-between; align-items:center; border-bottom:1px solid #14b8a6; padding-bottom:10px; margin-bottom:14px; }
  h1 { color:#22d3ee; font-size:17px; margin:0; }
  .badge { background:#0c2a33; border:1px solid #22d3ee; color:#fef08a; padding:4px 10px; border-radius:14px; font-size:12px; }
  .grid { display:grid; grid-template-columns:repeat(auto-fit,minmax(310px,1fr)); gap:12px; }
  .card { background:#081920; border:1px solid #0f766e; border-radius:12px; padding:14px; }
  .card h2 { color:#facc15; font-size:13px; margin:0 0 8px 0; letter-spacing:0.04em; }
  pre { background:#030f14; border:1px solid #134e4a; padding:10px; border-radius:8px; overflow:auto; font-size:11.5px; line-height:1.25; }
  .heart { color:#34d399; text-align:center; font-size:11px; line-height:1.05; }
  a.btn, button { display:inline-block; background:#10333b; color:#e2f8fb; border:1px solid #22d3ee; border-radius:8px; padding:7px 12px; text-decoration:none; cursor:pointer; font-family:inherit; font-size:12px; margin:3px 4px 3px 0; }
  a.btn:hover, button:hover { background:#164e63; }
</style>
</head>
<body>
  <header>
    <h1>✦ SENVIA OS v1.8.5 // MARINER SOVEREIGN DESKTOP</h1>
    <span class="badge" id="profileBadge">Booting telemetry...</span>
  </header>
  <div class="grid">
    <div class="card">
      <h2>HEALTHY SYSTEM STATE // SENVIA_ASCII_EXPRESSION_V1</h2>
      <pre class="heart" id="heartPre">Loading...</pre>
      <div>
        <a class="btn" id="pidLink" href="http://127.0.0.1:8095/" target="_blank">🤖 RPi PID (:8095)</a>
        <a class="btn" href="http://127.0.0.1:8097/" target="_blank">🌿 Grove 3D/OBJ (:8097)</a>
        <a class="btn" href="http://127.0.0.1:8098/" target="_blank">🎛 VDJ &amp; Synth (:8098)</a>
        <a class="btn" href="http://127.0.0.1:8099/" target="_blank">🧠 Sentia Mind (:8099)</a>
        <a class="btn" href="http://127.0.0.1:8100/" target="_blank">🎮 Simulators (:8100)</a>
        <a class="btn" href="http://127.0.0.1:8101/" target="_blank">🚗 OBD-II/CAN (:8101)</a>
        <a class="btn" href="http://127.0.0.1:8102/" target="_blank">🛡 SenviaGuard (:8102)</a>
        <a class="btn" href="http://127.0.0.1:8103/" target="_blank">📁 Files/CAD (:8103)</a>
      <a class="btn" href="http://127.0.0.1:8104/" target="_blank">🎵 Media &amp; 7 Themes (:8104)</a>
        <a class="btn" href="http://127.0.0.1:8105/" target="_blank">🖧 Cluster Mesh (:8105)</a>
        <button onclick="refreshNow()">↻ Refresh</button>
      </div>
    </div>
    <div class="card">
      <h2>MULTI-CORE CPU, MEMORY &amp; HARDWARE BUSES</h2>
      <pre id="hwPre">Probing cores, I2C, SPI, PWM &amp; GPIO...</pre>
    </div>
    <div class="card">
      <h2>MARINER SQUASHFS (.SFS) LAYERS &amp; PUPSAVE</h2>
      <pre id="sfsPre">Scanning union filesystem layers...</pre>
    </div>
    <div class="card">
      <h2>SENTIA LOCAL BRAIN QUICK CONSOLE</h2>
      <p style="font-size:11.5px;color:#94a3b8;margin-top:0;">Routes to local llama-server (:8080) or Ollama (:11434) when active on this SBC/PC.</p>
      <input id="promptIn" type="text" placeholder="Ask Sentia (e.g. check hardware status)..." style="width:100%;box-sizing:border-box;background:#041014;color:#e2f8fb;border:1px solid #14b8a6;border-radius:8px;padding:8px;font-family:inherit;"/>
      <div style="margin-top:8px;"><button onclick="sendSentia()">▶ Send to Sentia</button></div>
      <pre id="sentiaOut">[READY *] Waiting for local prompt.</pre>
    </div>
  </div>
<script>
async function refreshNow(){
  try{
    const r = await fetch('/api/system');
    const j = await r.json();
    document.getElementById('profileBadge').textContent = j.profile.target_id + ' • ' + j.profile.arch + ' • ' + j.ascii_state;
    document.getElementById('heartPre').textContent = j.healthy_heart_braille + '\\n\\n' + j.profile.mariner_base;
    document.getElementById('hwPre').textContent = JSON.stringify({
      hostname: j.hostname,
      thermal_c: j.thermal_c,
      memory_mb: j.memory,
      disk_root_gb: j.disk_root_gb,
      cpu_cores: j.cpu_cores,
      hardware_buses: j.hardware_buses,
      rpi_pid_online: j.rpi_pid_bridge_online
    }, null, 2);
    document.getElementById('sfsPre').textContent = j.sfs_layers.length
      ? JSON.stringify(j.sfs_layers, null, 2)
      : 'No SquashFS union layers detected on host (normal during macOS/dev testing; populated on Mariner/RPi live boot).';
  }catch(e){
    document.getElementById('profileBadge').textContent = 'Offline';
  }
}
async function sendSentia(){
  const p = document.getElementById('promptIn').value.trim();
  if(!p) return;
  document.getElementById('sentiaOut').textContent = '[...] Querying local Sentia brain...';
  const r = await fetch('/api/sentia', {method:'POST', headers:{'Content-Type':'application/json'}, body:JSON.stringify({prompt:p})});
  const j = await r.json();
  document.getElementById('sentiaOut').textContent = j.reply || JSON.stringify(j, null, 2);
}
refreshNow();
setInterval(refreshNow, 3000);
</script>
</body>
</html>
"""


def query_local_llm(prompt: str) -> str:
    # Try local llama.cpp server (:8080) OpenAI-compatible endpoint first
    for url, payload in (
        ("http://127.0.0.1:8080/v1/chat/completions", {
            "model": "local",
            "messages": [
                {"role": "system", "content": "You are Sentia inside SenviaOS Mariner Linux. Be concise."},
                {"role": "user", "content": prompt},
            ],
            "max_tokens": 256,
        }),
        ("http://127.0.0.1:11434/api/generate", {"model": "llama3.2:1b", "prompt": prompt, "stream": False}),
    ):
        try:
            req = urllib.request.Request(
                url,
                data=json.dumps(payload).encode("utf-8"),
                headers={"Content-Type": "application/json"},
                method="POST",
            )
            with urllib.request.urlopen(req, timeout=2.5) as resp:
                data = json.loads(resp.read().decode("utf-8"))
                if "choices" in data and data["choices"]:
                    return "[OK] " + data["choices"][0]["message"]["content"].strip()
                if "response" in data:
                    return "[OK] " + str(data["response"]).strip()
        except Exception:
            continue
    return (
        "[~] No local LLM daemon running on :8080 (llama-server) or :11434 (Ollama).\n"
        "Start llama-server with your GGUF model to activate offline Sentia reasoning on this Mariner node."
    )


class SenviaOsShellHandler(BaseHTTPRequestHandler):
    pid_port = 8095

    def _write_json(self, obj: dict, code: int = 200) -> None:
        raw = json.dumps(obj).encode("utf-8")
        self.send_response(code)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(raw)))
        self.end_headers()
        self.wfile.write(raw)

    def log_message(self, fmt: str, *args) -> None:
        return

    def do_GET(self) -> None:
        if self.path.startswith("/api/system"):
            self._write_json(collect_system_snapshot(self.pid_port))
            return
        raw = DESKTOP_HTML.encode("utf-8")
        self.send_response(200)
        self.send_header("Content-Type", "text/html; charset=utf-8")
        self.send_header("Content-Length", str(len(raw)))
        self.end_headers()
        self.wfile.write(raw)

    def do_POST(self) -> None:
        n = int(self.headers.get("Content-Length", "0") or "0")
        body = json.loads(self.rfile.read(n).decode("utf-8") or "{}") if n > 0 else {}
        if self.path.startswith("/api/sentia"):
            prompt = str(body.get("prompt", "")).strip()
            self._write_json({"reply": query_local_llm(prompt) if prompt else "[?] Enter a prompt."})
            return
        self._write_json({"error": "unknown endpoint"}, code=404)


def epistemic_self_discovery() -> dict:
    """Passive Who Am I / Where Am I / What Could I Do check without probing hardware pins blindly."""
    import os
    import platform
    return {
        "who_am_i": {
            "identity": f"SenviaOS v{SENVIA_VERSION} Linux Shell",
            "arch": platform.machine() or "unknown",
            "cores": os.cpu_count() or 1,
            "certainty": "VERIFIED_PASSIVE",
        },
        "where_am_i": {
            "physical_pose": "UNKNOWN (no active pose/cliff telemetry)",
            "display_ladder": ["128x64", "160x128", "320x240", "480x320", "800x480", "1280x720", "1920x1080", "2560x1440", "3840x2160"],
            "certainty": "UNDETERMINED_ABSTAIN",
        },
        "what_could_i_do": [
            "passive_telemetry",
            "sub_480p_oled_render",
            "offline_library_and_predicate_timelines",
            "cab01_verification",
        ],
        "assumptions_refused": [
            "No blind GPIO/PWM pin toggling without verified hardware manifest",
            "No open-loop actuation without deadman watchdog and cliff E-stop",
        ],
    }


def main() -> None:
    ap = argparse.ArgumentParser(description="SenviaOS Multi-Arch Mariner Sovereign Desktop Shell")
    ap.add_argument("--host", default="0.0.0.0")
    ap.add_argument("--port", type=int, default=8096)
    ap.add_argument("--pid-port", type=int, default=8095)
    ap.add_argument("--self-test", action="store_true")
    ap.add_argument("--status", action="store_true")
    args = ap.parse_args()

    if args.self_test:
        snap = collect_system_snapshot(args.pid_port)
        assert snap["profile"]["version"] == SENVIA_VERSION
        assert len(snap["cpu_cores"]) >= 1
        assert "\u28ff" in snap["healthy_heart_braille"] or len(snap["healthy_heart_braille"]) > 40
        triad = epistemic_self_discovery()
        assert triad["where_am_i"]["certainty"] == "UNDETERMINED_ABSTAIN"
        assert "128x64" in triad["where_am_i"]["display_ladder"]
        assert len(triad["assumptions_refused"]) >= 2
        print("SENVIA_OS_SHELL_SELF_TEST_OK", json.dumps({
            "target": snap["profile"]["target_id"],
            "cores": len(snap["cpu_cores"]),
            "ascii_state": snap["ascii_state"],
            "epistemic_abstain": triad["where_am_i"]["certainty"],
        }))
        return

    if args.status:
        print(json.dumps(collect_system_snapshot(args.pid_port), indent=2))
        return

    SenviaOsShellHandler.pid_port = args.pid_port
    srv = ThreadingHTTPServer((args.host, args.port), SenviaOsShellHandler)
    print(f"SenviaOS v{SENVIA_VERSION} Mariner Desktop Shell listening on http://{args.host}:{args.port}")
    try:
        srv.serve_forever()
    except KeyboardInterrupt:
        pass


if __name__ == "__main__":
    main()
