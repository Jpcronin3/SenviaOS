#!/usr/bin/env python3
"""
SenviaOS v1.8.3 — OBD-II & SocketCAN Vehicle Telemetry Diagnostics Studio (:8101).
Detects Bluetooth RFCOMM (/dev/rfcomm*), USB ELM327 (/dev/ttyUSB*, /dev/ttyACM*), and Linux
SocketCAN (/sys/class/net/can*). Stays cleanly idle unless a vehicle adapter is attached!
"""
import argparse
import json
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path


def probe_vehicle_adapters() -> list[str]:
    found = []
    dev = Path("/dev")
    if dev.is_dir():
        for pat in ("rfcomm*", "ttyUSB*", "ttyACM*"):
            found.extend(str(p) for p in sorted(dev.glob(pat)))
    net = Path("/sys/class/net")
    if net.is_dir():
        found.extend(f"socketcan:{p.name}" for p in sorted(net.glob("can*")))
    return found


def decode_obd_pid(pid_hex: str, a: int, b: int = 0) -> dict:
    p = pid_hex.upper()
    if p == "010C":
        return {"pid": p, "name": "Engine RPM", "value": round(((a * 256) + b) / 4.0, 1), "unit": "RPM"}
    if p == "010D":
        return {"pid": p, "name": "Vehicle Speed", "value": a, "unit": "km/h"}
    if p == "0105":
        return {"pid": p, "name": "Coolant Temp", "value": a - 40, "unit": "°C"}
    if p == "0111":
        return {"pid": p, "name": "Throttle Position", "value": round((a * 100.0) / 255.0, 1), "unit": "%"}
    return {"pid": p, "name": "Raw PID", "value": a, "unit": "raw"}


OBD_HTML = """<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8"/>
<title>SenviaOS v1.8.3 // OBD-II &amp; SocketCAN Studio</title>
<style>
  body { background:#040d11; color:#e2f8fb; font-family:ui-monospace,monospace; margin:0; padding:16px; }
  h1 { color:#fb923c; font-size:16px; margin:0 0 10px 0; }
  .card { background:#091c22; border:1px solid #14b8a6; border-radius:12px; padding:12px; }
  pre { background:#030e12; padding:10px; border-radius:8px; }
</style>
</head>
<body>
  <h1>🚗 SENVIA OS // OBD-II BLUETOOTH &amp; SOCKETCAN DIAGNOSTICS (:8101)</h1>
  <div class="card">
    <p style="font-size:12px;color:#94a3b8;">Auto-hides on Home HUD unless a Bluetooth ELM327 (/dev/rfcomm*), USB OBD, or SocketCAN (can0) vehicle bus is attached.</p>
    <pre id="out">Scanning vehicle buses...</pre>
  </div>
<script>
async function poll(){
  const r = await fetch('/api/status');
  document.getElementById('out').textContent = JSON.stringify(await r.json(), null, 2);
}
poll();
setInterval(poll, 3000);
</script>
</body>
</html>
"""


class ObdHandler(BaseHTTPRequestHandler):
    def log_message(self, fmt: str, *args) -> None:
        return

    def do_GET(self) -> None:
        if self.path.startswith("/api/status"):
            adapters = probe_vehicle_adapters()
            snap = {
                "connected": len(adapters) > 0,
                "status": "VEHICLE_ADAPTER_READY" if adapters else "IDLE_NO_VEHICLE_BT_FOUND",
                "adapters": adapters,
                "sample_decoders": [
                    decode_obd_pid("010C", 0x1A, 0xF8),
                    decode_obd_pid("010D", 64),
                    decode_obd_pid("0105", 128),
                ],
            }
            raw = json.dumps(snap).encode("utf-8")
            self.send_response(200)
            self.send_header("Content-Type", "application/json; charset=utf-8")
            self.send_header("Content-Length", str(len(raw)))
            self.end_headers()
            self.wfile.write(raw)
            return
        raw = OBD_HTML.encode("utf-8")
        self.send_response(200)
        self.send_header("Content-Type", "text/html; charset=utf-8")
        self.send_header("Content-Length", str(len(raw)))
        self.end_headers()
        self.wfile.write(raw)


def main() -> None:
    ap = argparse.ArgumentParser(description="SenviaOS OBD-II & SocketCAN Studio")
    ap.add_argument("--host", default="0.0.0.0")
    ap.add_argument("--port", type=int, default=8101)
    ap.add_argument("--self-test", action="store_true")
    args = ap.parse_args()

    if args.self_test:
        assert decode_obd_pid("010C", 0x0F, 0xA0)["value"] == 1000.0
        assert decode_obd_pid("0105", 130)["value"] == 90
        print("SENVIA_OBD_CAN_SELF_TEST_OK", json.dumps({"adapters": len(probe_vehicle_adapters())}))
        return

    srv = ThreadingHTTPServer((args.host, args.port), ObdHandler)
    print(f"SenviaOS OBD-II & SocketCAN Studio listening on http://{args.host}:{args.port}")
    try:
        srv.serve_forever()
    except KeyboardInterrupt:
        pass


if __name__ == "__main__":
    main()
