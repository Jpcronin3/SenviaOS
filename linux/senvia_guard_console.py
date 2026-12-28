#!/usr/bin/env python3
"""
SenviaOS v1.7.8 — SenviaGuard Fail-Closed Network Policy & Socket Audit Console (:8102).
Mirrors SenviaGuardPolicyV3 invariants:
  - Fail-closed canonical port validation (rejects <= 0 or > 65535)
  - Destination containment check before saved ALLOW bypass
  - Live Linux /proc/net/tcp socket inspection & iptables/nftables presence audit
"""
import argparse
import json
import shutil
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

BLOCKED_DESTINATIONS = {"0.0.0.0", "169.254.169.254"}
ALLOWED_LOCAL_PORTS = {8095, 8096, 8097, 8098, 8099, 8100, 8101, 8102, 8103, 8104, 8105, 8080, 11434}


def evaluate_guard_policy(dest_host: str, port: int, saved_allow: bool = False) -> dict:
    """Pure fail-closed policy evaluator."""
    host = dest_host.strip()
    if not isinstance(port, int) or port <= 0 or port > 65535:
        return {"decision": "DENY", "reason": "INVALID_CANONICAL_PORT"}
    if not host or host in BLOCKED_DESTINATIONS:
        return {"decision": "DENY", "reason": "DESTINATION_CONTAINMENT_BLOCK"}
    if host in ("127.0.0.1", "localhost", "::1") and port in ALLOWED_LOCAL_PORTS:
        return {"decision": "ALLOW", "reason": "SENVIA_LOCAL_SERVICE_LOOPBACK"}
    if saved_allow:
        return {"decision": "ALLOW", "reason": "USER_RULE_PASSED_CONTAINMENT"}
    return {"decision": "DENY", "reason": "DEFAULT_FAIL_CLOSED"}


def inspect_linux_firewall_status() -> dict:
    tcp_count = 0
    proc_tcp = Path("/proc/net/tcp")
    if proc_tcp.is_file():
        tcp_count = max(0, len(proc_tcp.read_text(encoding="utf-8").splitlines()) - 1)
    return {
        "policy_mode": "FAIL_CLOSED_CONSERVATIVE",
        "nft_available": bool(shutil.which("nft")),
        "iptables_available": bool(shutil.which("iptables")),
        "active_tcp_sockets": tcp_count,
        "note": "Read-only audit mode until root applies nft/iptables rules explicitly.",
    }


GUARD_HTML = """<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8"/>
<title>SenviaOS v1.7.8 // SenviaGuard Firewall &amp; Audit</title>
<style>
  body { background:#040d11; color:#e2f8fb; font-family:ui-monospace,monospace; margin:0; padding:16px; }
  h1 { color:#f87171; font-size:16px; margin:0 0 10px 0; }
  .card { background:#091c22; border:1px solid #14b8a6; border-radius:12px; padding:12px; margin-bottom:10px; }
  input, button { background:#10333b; color:#e2f8fb; border:1px solid #22d3ee; border-radius:8px; padding:6px 10px; font-family:inherit; }
  pre { background:#030e12; padding:10px; border-radius:8px; }
</style>
</head>
<body>
  <h1>🛡 SENVIA OS // SENVIAGUARD FAIL-CLOSED NETWORK AUDIT (:8102)</h1>
  <div class="card">
    <strong>Test Fail-Closed Policy Evaluator:</strong>
    <div style="margin-top:8px;">
      <input id="host" value="127.0.0.1"/>
      <input id="port" type="number" value="8096" style="width:90px;"/>
      <button onclick="evalRule()">Evaluate</button>
    </div>
    <pre id="evalOut">Ready.</pre>
  </div>
  <div class="card">
    <strong>Host Firewall &amp; Socket Status</strong>
    <pre id="statOut">Loading...</pre>
  </div>
<script>
async function load(){
  const r = await fetch('/api/status');
  document.getElementById('statOut').textContent = JSON.stringify(await r.json(), null, 2);
}
async function evalRule(){
  const r = await fetch('/api/evaluate', {method:'POST', body:JSON.stringify({host:document.getElementById('host').value, port:parseInt(document.getElementById('port').value, 10)})});
  document.getElementById('evalOut').textContent = JSON.stringify(await r.json(), null, 2);
}
load();
</script>
</body>
</html>
"""


class GuardHandler(BaseHTTPRequestHandler):
    def log_message(self, fmt: str, *args) -> None:
        return

    def _json(self, obj: dict, code: int = 200) -> None:
        raw = json.dumps(obj).encode("utf-8")
        self.send_response(code)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(raw)))
        self.end_headers()
        self.wfile.write(raw)

    def do_GET(self) -> None:
        if self.path.startswith("/api/status"):
            self._json(inspect_linux_firewall_status())
            return
        raw = GUARD_HTML.encode("utf-8")
        self.send_response(200)
        self.send_header("Content-Type", "text/html; charset=utf-8")
        self.send_header("Content-Length", str(len(raw)))
        self.end_headers()
        self.wfile.write(raw)

    def do_POST(self) -> None:
        n = int(self.headers.get("Content-Length", "0") or "0")
        body = json.loads(self.rfile.read(n).decode("utf-8") or "{}") if n > 0 else {}
        if self.path.startswith("/api/evaluate"):
            self._json(evaluate_guard_policy(str(body.get("host", "")), int(body.get("port", 0)), bool(body.get("saved_allow", False))))
            return
        self._json({"error": "unknown"}, code=404)


def main() -> None:
    ap = argparse.ArgumentParser(description="SenviaOS SenviaGuard Firewall Console")
    ap.add_argument("--host", default="0.0.0.0")
    ap.add_argument("--port", type=int, default=8102)
    ap.add_argument("--self-test", action="store_true")
    args = ap.parse_args()

    if args.self_test:
        assert evaluate_guard_policy("127.0.0.1", 0)["decision"] == "DENY"
        assert evaluate_guard_policy("169.254.169.254", 80, saved_allow=True)["decision"] == "DENY"
        assert evaluate_guard_policy("127.0.0.1", 8096)["decision"] == "ALLOW"
        print("SENVIA_GUARD_CONSOLE_SELF_TEST_OK", json.dumps(inspect_linux_firewall_status()))
        return

    srv = ThreadingHTTPServer((args.host, args.port), GuardHandler)
    print(f"SenviaOS SenviaGuard Console listening on http://{args.host}:{args.port}")
    try:
        srv.serve_forever()
    except KeyboardInterrupt:
        pass


if __name__ == "__main__":
    main()
