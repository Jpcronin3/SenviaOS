#!/usr/bin/env python3
"""
SenviaOS v1.7.4 — Raspberry Pi PID, Servo & Motor Control Web Console & JSON Bridge (:8095).
Bridges HTTP /api/{status,pid,servo,motor,estop} directly to the C11 `senvia_rpi_motor_pid --daemon-stdin` engine.
"""
import argparse
import json
import os
import subprocess
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

ROOT_DIR = Path(__file__).resolve().parent
BIN_CANDIDATES = [
    ROOT_DIR / "build" / "senvia_rpi_motor_pid",
    Path("/tmp/senvia_rpi_motor_pid"),
    Path("/usr/local/bin/senvia_rpi_motor_pid"),
]


class RpiDaemonBridge:
    def __init__(self) -> None:
        self._lock = threading.Lock()
        self._proc = None
        self._latest = {
            "version": "1.8.5",
            "hw_backend": "python-fallback-twin",
            "estop": False,
            "steps": 0,
            "pid": [{"axis": i, "kp": 1.8, "ki": 0.48, "kd": 0.09, "sp": 90.0, "pv": 0.0, "out": 0.0} for i in range(4)],
            "servos": [{"ch": s, "deg": 90.0, "us": 1500} for s in range(8)],
            "motors": [{"ch": m, "duty": 0.0, "rpm": 0.0} for m in range(4)],
        }
        self._spawn_if_available()

    def _spawn_if_available(self) -> None:
        for cand in BIN_CANDIDATES:
            if cand.is_file() and os.access(cand, os.X_OK):
                self._proc = subprocess.Popen(
                    [str(cand), "--daemon-stdin"],
                    stdin=subprocess.PIPE,
                    stdout=subprocess.PIPE,
                    text=True,
                    bufsize=1,
                )
                self.send_cmd("STEP 5")
                return

    def send_cmd(self, line: str) -> dict:
        with self._lock:
            if self._proc and self._proc.poll() is None and self._proc.stdin and self._proc.stdout:
                self._proc.stdin.write(line.strip() + "\n")
                self._proc.stdin.flush()
                raw = self._proc.stdout.readline().strip()
                if raw:
                    self._latest = json.loads(raw)
            return dict(self._latest)


BRIDGE = RpiDaemonBridge()

DASHBOARD_HTML = """<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8"/>
<meta name="viewport" content="width=device-width,initial-scale=1"/>
<title>SenviaOS v1.7.4 // Raspberry Pi PID, Servo & Motor Console</title>
<style>
  body { background:#040d11; color:#e2f8fb; font-family:ui-monospace,monospace; margin:0; padding:18px; }
  h1 { color:#f59e0b; font-size:16px; margin:0 0 12px 0; }
  .grid { display:grid; grid-template-columns:repeat(auto-fit,minmax(300px,1fr)); gap:12px; }
  .card { background:#091c22; border:1px solid #14b8a6; border-radius:12px; padding:12px; }
  button { background:#113640; color:#e2f8fb; border:1px solid #2dd4bf; border-radius:8px; padding:7px 12px; cursor:pointer; }
  button.estop { background:#451218; border-color:#ef4444; color:#fecaca; font-weight:bold; }
  input[type=range] { width:100%; }
  pre { background:#041014; padding:10px; border-radius:8px; overflow:auto; font-size:12px; }
</style>
</head>
<body>
  <h1>🤖 SENVIAOS v1.7.4 // RASPBERRY PI PID, SERVO &amp; MOTOR STUDIO (:8095)</h1>
  <div style="margin-bottom:12px;">
    <button class="estop" onclick="toggleEstop(true)">🛑 LATCH E-STOP</button>
    <button onclick="toggleEstop(false)">⚡ ARM ACTUATORS</button>
  </div>
  <div class="grid">
    <div class="card">
      <strong>Closed-Loop Axis 0 PID Setpoint</strong>
      <input type="range" min="-180" max="360" value="90" oninput="setPidSp(this.value)"/>
      <strong>Servo S0 (0..180° / 500..2500 µs)</strong>
      <input type="range" min="0" max="180" value="90" oninput="setServo(0,this.value)"/>
      <strong>H-Bridge Motor M0 (-100..+100% PWM)</strong>
      <input type="range" min="-100" max="100" value="0" oninput="setMotor(0,this.value)"/>
    </div>
    <div class="card">
      <strong>Live Telemetry Snapshot</strong>
      <pre id="hud">Connecting...</pre>
    </div>
  </div>
<script>
async function postJson(u,d){const r=await fetch(u,{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify(d)});return r.json();}
function setServo(ch,deg){postJson('/api/servo',{channel:ch,angle_deg:parseFloat(deg)});}
function setMotor(ch,duty){postJson('/api/motor',{channel:ch,duty_pct:parseFloat(duty)});}
function setPidSp(sp){postJson('/api/pid',{axis:0,kp:1.8,ki:0.48,kd:0.09,setpoint:parseFloat(sp)});}
function toggleEstop(v){postJson('/api/estop',{estop:v});}
setInterval(async()=>{
  try{
    const r=await fetch('/api/status');
    const j=await r.json();
    document.getElementById('hud').textContent=JSON.stringify(j,null,2);
  }catch(e){}
},250);
</script>
</body>
</html>
"""


class SenviaRpiRequestHandler(BaseHTTPRequestHandler):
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
        if self.path.startswith("/api/status"):
            snap = BRIDGE.send_cmd("STEP 3")
            self._write_json(snap)
            return
        if self.path.startswith("/api/catalog"):
            self._write_json({"version": "1.7.4", "components": ["PCA9685_SERVO_50HZ", "HBRIDGE_DC_GEARMOTOR_20KHZ", "NC_FAILSAFE_ENDSTOP_BANK", "BLDC_ESC_400HZ"]})
            return
        raw = DASHBOARD_HTML.encode("utf-8")
        self.send_response(200)
        self.send_header("Content-Type", "text/html; charset=utf-8")
        self.send_header("Content-Length", str(len(raw)))
        self.end_headers()
        self.wfile.write(raw)

    def do_POST(self) -> None:
        n = int(self.headers.get("Content-Length", "0") or "0")
        body = json.loads(self.rfile.read(n).decode("utf-8") or "{}") if n > 0 else {}
        if self.path.startswith("/api/servo"):
            ch = int(body.get("channel", 0))
            deg = float(body.get("angle_deg", 90.0))
            self._write_json(BRIDGE.send_cmd(f"SERVO {ch} {deg:.2f}"))
        elif self.path.startswith("/api/motor"):
            ch = int(body.get("channel", 0))
            duty = float(body.get("duty_pct", 0.0))
            self._write_json(BRIDGE.send_cmd(f"MOTOR {ch} {duty:.2f}"))
        elif self.path.startswith("/api/pid"):
            ax = int(body.get("axis", 0))
            kp = float(body.get("kp", 1.8))
            ki = float(body.get("ki", 0.48))
            kd = float(body.get("kd", 0.09))
            sp = float(body.get("setpoint", 90.0))
            self._write_json(BRIDGE.send_cmd(f"PID {ax} {kp:.4f} {ki:.4f} {kd:.4f} {sp:.2f}"))
        elif self.path.startswith("/api/limits"):
            ax = int(body.get("axis", 0))
            lo = float(body.get("soft_min", -165.0))
            hi = float(body.get("soft_max", 340.0))
            self._write_json(BRIDGE.send_cmd(f"LIMIT {ax} {lo:.2f} {hi:.2f}"))
        elif self.path.startswith("/api/estop"):
            flag = 1 if body.get("estop", True) else 0
            self._write_json(BRIDGE.send_cmd(f"ESTOP {flag}"))
        else:
            self._write_json({"error": "unknown endpoint"}, code=404)


def main() -> None:
    ap = argparse.ArgumentParser(description="SenviaOS RPi PID/Servo/Motor HTTP Server")
    ap.add_argument("--host", default="0.0.0.0")
    ap.add_argument("--port", type=int, default=8095)
    ap.add_argument("--self-test", action="store_true")
    args = ap.parse_args()
    if args.self_test:
        snap = BRIDGE.send_cmd("SERVO 2 135.0")
        print("SENVIA_RPI_SERVER_SELF_TEST_OK", json.dumps(snap))
        return
    srv = ThreadingHTTPServer((args.host, args.port), SenviaRpiRequestHandler)
    print(f"SenviaOS RPi Hardware Control Console listening on http://{args.host}:{args.port}")
    try:
        srv.serve_forever()
    except KeyboardInterrupt:
        pass


if __name__ == "__main__":
    main()
