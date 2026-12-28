#!/usr/bin/env python3
"""
SenviaOS v1.8.4 — Sentia Situational Mind, User State, Artifact Pinning & ASCII Expression Studio (:8099).
Ports SentiaSituationalMindAndUserState, SentiaAsciiSpatialEngine (SENVIA_ASCII_EXPRESSION_V1),
SenviaPhysicalObjectSchema ("Is the Tea hot?"), and Grove Artifact Pinning / Domain Filtering
natively to Raspberry Pi ARM64 & Lighthouse Mariner XFCE4 with zero external dependencies!
"""
import argparse
import json
import math
import time
import urllib.request
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
import sys

ROOT_DIR = Path(__file__).resolve().parent
if str(ROOT_DIR) not in sys.path:
    sys.path.insert(0, str(ROOT_DIR))

import senvia_glyphstream_bus as glyphstream
import potos_biometric_hub as potos_hub

ASCII_LEXICON = {
    "READY":     ("READY [*]",     "  .---.\n  | * |\n  '---'"),
    "THINKING":  ("THINKING [...]", "  .---.\n ( ... )\n  '---'"),
    "CURIOUS":   ("CURIOUS [?]",   "   ?]\n  / | \\\n    ^"),
    "CONFIRMED": ("CONFIRMED [OK]", "  \\ o /\n   \\|/\n    |"),
    "WARNING":   ("WARNING [!]",   "   /!\\\n  / ! \\\n '-----'"),
    "UNCERTAIN": ("UNCERTAIN [~]", "  .~~~.\n (  ~  )\n  '~~~'"),
    "IDLE":      ("IDLE [.]",      "  .....\n  .. ..\n  ....."),
}

GROVE_ARTIFACTS = [
    {"id": "quadrivium:shunya-eka-phi-pi", "domain": "MATH", "title": "Shunya-Eka-Phi-Pi 12-Level Growth Kernel", "summary": "Deterministic 3D phyllotaxis branching & SHA-256 integrity gate."},
    {"id": "euclid:I.Post.1", "domain": "MATH", "title": "Euclid Elements Book I Postulate 1", "summary": "To draw a straight line from any point to any point."},
    {"id": "sanctuary:salish-seashore", "domain": "ECOLOGY", "title": "Salish Sanctuary Coastal Estuary", "summary": "Gerstner wave biome, cedar canopy, sea otters & seasonal phenology."},
    {"id": "sanctuary:steward-tea", "domain": "PHYSICS", "title": "Sanctuary Matcha Tea Thermal Schema", "summary": "Ceramic chawan (0.38 kg, Newton cooling curve from 82C to ambient 18C)."},
    {"id": "hardware:pid-pca9685", "domain": "HARDWARE", "title": "RPi 100Hz C11 PID & PCA9685 Servo Controller", "summary": "4 closed-loop axes, 8 RC servos, 4 H-bridge motors & hardware E-STOP."},
    {"id": "mariner:sfs-overlay", "domain": "SYSTEM", "title": "Lighthouse Mariner Layered SquashFS Architecture", "summary": "RAM-loaded read-only .sfs layers unioned over persistent pupsave."},
    {"id": "audio:vdj-16bar-sampler", "domain": "AUDIO", "title": "Split L/R 16-Bar Quantized Beat-Chop Sampler", "summary": "Live Q-Snap pad triggers, dual-deck crossfader & independent synth rate."},
    {"id": "security:guard-v3", "domain": "SECURITY", "title": "SenviaGuard Fail-Closed Policy Evaluator", "summary": "Strict port & destination containment with Glyphstream audit trail."},
]


class SentiaMindState:
    def __init__(self) -> None:
        self.user_state = "ACTIVE"
        self.ascii_state = "READY"
        self.comm_style = "neutral_balanced"
        self.potos_provenance = potos_hub.PROVENANCE_SIMULATED_OR_PREDEFINED
        self.pinned_ids: list[str] = ["sanctuary:steward-tea", "mariner:sfs-overlay"]
        self.active_domain: str = "ALL"
        self.tea_temp_c: float = 78.5
        self.ambient_c: float = 19.0
        self.last_tea_ts: float = time.time()

    def current_tea_temp_c(self) -> float:
        dt_min = max(0.0, (time.time() - self.last_tea_ts) / 60.0)
        # Newton's law of cooling (k ~ 0.045 / min for ceramic chawan)
        return round(self.ambient_c + (self.tea_temp_c - self.ambient_c) * math.exp(-0.045 * dt_min), 1)

    def reheat_tea(self) -> float:
        self.tea_temp_c = 84.0
        self.last_tea_ts = time.time()
        return self.tea_temp_c

    def toggle_pin(self, art_id: str) -> list[str]:
        if art_id in self.pinned_ids:
            self.pinned_ids.remove(art_id)
        else:
            self.pinned_ids.append(art_id)
        return list(self.pinned_ids)

    def recall_artifacts(self, query: str = "", domain: str = "ALL") -> list[dict]:
        q = query.strip().lower()
        out = []
        # Pinned artifacts always stay in context first!
        for a in GROVE_ARTIFACTS:
            if a["id"] in self.pinned_ids:
                out.append({**a, "pinned": True})
        for a in GROVE_ARTIFACTS:
            if a["id"] in self.pinned_ids:
                continue
            if domain != "ALL" and a["domain"] != domain:
                continue
            if q and q not in (a["title"] + " " + a["summary"] + " " + a["id"]).lower():
                continue
            out.append({**a, "pinned": False})
        return out

    def answer_prompt(self, prompt: str) -> dict:
        low = prompt.lower()
        tea_c = self.current_tea_temp_c()
        if "tea" in low and ("hot" in low or "temp" in low or "warm" in low):
            self.ascii_state = "CONFIRMED"
            verdict = "hot and steaming" if tea_c >= 62.0 else ("warm" if tea_c >= 42.0 else "cooled near room temperature")
            reply = f"The Sanctuary chawan tea is {tea_c:.1f}°C ({verdict}; ambient {self.ambient_c:.1f}°C)."
            glyphstream.emit_event("sentia_brain", "OBJECT_QUERY", reply, {"tea_c": tea_c})
            return {"ascii": ASCII_LEXICON[self.ascii_state][1], "tag": ASCII_LEXICON[self.ascii_state][0], "reply": reply}

        # Try local llama-server (:8080) or Ollama (:11434) with pinned/filtered Grove context injected!
        ctx_items = self.recall_artifacts(prompt, self.active_domain)[:4]
        ctx_block = "\n".join(f"[{a['id']}] {a['title']}: {a['summary']}" for a in ctx_items)
        potos_dir = potos_hub.build_sentia_directive(self.comm_style, self.potos_provenance, None)
        sys_msg = (
            f"You are Sentia in SenviaOS Mariner Linux. UserState={self.user_state}. "
            f"TeaTemp={tea_c:.1f}C. {potos_dir}\nActive Context:\n{ctx_block}"
        )
        for url, payload in (
            ("http://127.0.0.1:8080/v1/chat/completions", {
                "model": "local",
                "messages": [{"role": "system", "content": sys_msg}, {"role": "user", "content": prompt}],
                "max_tokens": 256,
            }),
            ("http://127.0.0.1:11434/api/generate", {"model": "llama3.2:1b", "prompt": sys_msg + "\nUser: " + prompt, "stream": False}),
        ):
            try:
                req = urllib.request.Request(url, data=json.dumps(payload).encode("utf-8"), headers={"Content-Type": "application/json"}, method="POST")
                with urllib.request.urlopen(req, timeout=2.5) as resp:
                    data = json.loads(resp.read().decode("utf-8"))
                    txt = data["choices"][0]["message"]["content"].strip() if "choices" in data else str(data.get("response", "")).strip()
                    self.ascii_state = "CONFIRMED"
                    return {"ascii": ASCII_LEXICON[self.ascii_state][1], "tag": ASCII_LEXICON[self.ascii_state][0], "reply": txt}
            except Exception:
                continue

        self.ascii_state = "CURIOUS"
        return {
            "ascii": ASCII_LEXICON[self.ascii_state][1],
            "tag": ASCII_LEXICON[self.ascii_state][0],
            "reply": (
                f"Offline Sentia Mind active (User={self.user_state}, Domain={self.active_domain}, "
                f"Pinned={len(self.pinned_ids)}, Tea={tea_c:.1f}°C).\n"
                f"Matched context:\n{ctx_block}\n\n"
                "Start local llama-server (:8080) or Ollama (:11434) for full generative replies."
            ),
        }


MIND = SentiaMindState()

HTML = """<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8"/>
<title>SenviaOS v1.8.4 // Sentia Situational Mind &amp; Brain</title>
<style>
  body { background:#030d12; color:#e2f8fb; font-family:ui-monospace,monospace; margin:0; padding:16px; }
  h1 { color:#38bdf8; font-size:16px; margin:0 0 12px 0; }
  .grid { display:grid; grid-template-columns:1.1fr 1fr; gap:12px; }
  .card { background:#081a22; border:1px solid #14b8a6; border-radius:12px; padding:12px; margin-bottom:10px; }
  pre { background:#020a0e; border:1px solid #134e4a; border-radius:8px; padding:10px; overflow:auto; font-size:12px; }
  button, select, input { background:#10333b; color:#e2f8fb; border:1px solid #22d3ee; border-radius:8px; padding:6px 10px; font-family:inherit; font-size:12px; cursor:pointer; }
  .pill { display:inline-block; padding:4px 8px; margin:2px; border-radius:6px; border:1px solid #14b8a6; font-size:11px; cursor:pointer; }
  .pill.pin { background:#0e4f5c; border-color:#facc15; color:#fef08a; }
</style>
</head>
<body>
  <h1>🧠 SENVIA OS // SENTIA SITUATIONAL MIND, ARTIFACT PINNING &amp; ASCII ENGINE (:8099)</h1>
  <div class="grid">
    <div>
      <div class="card">
        <strong>Situational User State &amp; Physical Schema ("Is the Tea hot?")</strong>
        <div style="margin-top:8px;">
          <select id="uState" onchange="setState()">
            <option>ACTIVE</option><option>FOCUSED</option><option>RESTING</option><option>MEDIA</option><option>FIELD_OPS</option>
          </select>
          <button onclick="reheatTea()">🍵 Reheat Tea (84°C)</button>
          <button onclick="ask('Is the tea hot?')">? Ask: Is the tea hot?</button>
        </div>
        <pre id="asciiBox" style="color:#34d399;margin-top:8px;"></pre>
      </div>
      <div class="card">
        <strong>Sentia Prompt Console (Pinned Context + Domain Filter)</strong>
        <div style="display:flex;gap:6px;margin-top:8px;">
          <input id="pIn" type="text" placeholder="Ask Sentia..." style="flex:1;"/>
          <button onclick="ask()">▶ Send</button>
        </div>
        <pre id="replyBox" style="margin-top:8px;">[READY *] Sentia Situational Mind initialized.</pre>
      </div>
    </div>
    <div class="card">
      <strong>Grove Artifact Directory (Pin Across Turns + Domain Filter)</strong>
      <div style="margin:8px 0;">
        Domain:
        <select id="domSel" onchange="refresh()">
          <option>ALL</option><option>MATH</option><option>ECOLOGY</option><option>PHYSICS</option><option>HARDWARE</option><option>SYSTEM</option><option>AUDIO</option><option>SECURITY</option>
        </select>
      </div>
      <div id="artList"></div>
    </div>
  </div>
<script>
async function refresh(){
  const dom = document.getElementById('domSel').value;
  const r = await fetch('/api/state?domain=' + encodeURIComponent(dom));
  const j = await r.json();
  document.getElementById('uState').value = j.user_state;
  document.getElementById('asciiBox').textContent = j.ascii_tag + '  |  Tea: ' + j.tea_temp_c + '°C\n' + j.ascii_art;
  const box = document.getElementById('artList');
  box.innerHTML = '';
  for(const a of j.artifacts){
    const d = document.createElement('div');
    d.className = 'pill' + (a.pinned ? ' pin' : '');
    d.textContent = (a.pinned ? '📌 ' : '○ ') + '[' + a.domain + '] ' + a.title + ' — ' + a.summary;
    d.onclick = async () => { await fetch('/api/pin', {method:'POST', body:JSON.stringify({id:a.id})}); refresh(); };
    box.appendChild(d);
  }
}
async function setState(){
  await fetch('/api/user_state', {method:'POST', body:JSON.stringify({user_state:document.getElementById('uState').value, domain:document.getElementById('domSel').value})});
  refresh();
}
async function reheatTea(){ await fetch('/api/reheat_tea', {method:'POST'}); refresh(); }
async function ask(preset){
  const q = preset || document.getElementById('pIn').value.trim();
  if(!q) return;
  const r = await fetch('/api/ask', {method:'POST', body:JSON.stringify({prompt:q})});
  const j = await r.json();
  document.getElementById('replyBox').textContent = j.tag + '\n' + j.reply;
  refresh();
}
refresh();
</script>
</body>
</html>
"""


class SentiaHandler(BaseHTTPRequestHandler):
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
        if self.path.startswith("/api/state"):
            dom = "ALL"
            if "domain=" in self.path:
                dom = self.path.split("domain=", 1)[1].split("&", 1)[0] or "ALL"
            MIND.active_domain = dom
            tag, art = ASCII_LEXICON.get(MIND.ascii_state, ASCII_LEXICON["READY"])
            self._json({
                "user_state": MIND.user_state,
                "domain": dom,
                "tea_temp_c": MIND.current_tea_temp_c(),
                "ascii_tag": tag,
                "ascii_art": art,
                "potos_provenance": MIND.potos_provenance,
                "potos_style": MIND.comm_style,
                "pinned_ids": MIND.pinned_ids,
                "artifacts": MIND.recall_artifacts("", dom),
            })
            return
        raw = HTML.encode("utf-8")
        self.send_response(200)
        self.send_header("Content-Type", "text/html; charset=utf-8")
        self.send_header("Content-Length", str(len(raw)))
        self.end_headers()
        self.wfile.write(raw)

    def do_POST(self) -> None:
        n = int(self.headers.get("Content-Length", "0") or "0")
        body = json.loads(self.rfile.read(n).decode("utf-8") or "{}") if n > 0 else {}
        if self.path.startswith("/api/user_state"):
            MIND.user_state = str(body.get("user_state", MIND.user_state))
            MIND.active_domain = str(body.get("domain", MIND.active_domain))
            glyphstream.emit_event("sentia_brain", "USER_STATE", f"User state -> {MIND.user_state}")
            self._json({"ok": True, "user_state": MIND.user_state})
        elif self.path.startswith("/api/pin"):
            pins = MIND.toggle_pin(str(body.get("id", "")))
            self._json({"ok": True, "pinned_ids": pins})
        elif self.path.startswith("/api/reheat_tea"):
            self._json({"ok": True, "tea_temp_c": MIND.reheat_tea()})
        elif self.path.startswith("/api/ask"):
            self._json(MIND.answer_prompt(str(body.get("prompt", ""))))
        else:
            self._json({"error": "unknown"}, code=404)


def main() -> None:
    ap = argparse.ArgumentParser(description="SenviaOS Sentia Situational Mind & Brain Studio")
    ap.add_argument("--host", default="0.0.0.0")
    ap.add_argument("--port", type=int, default=8099)
    ap.add_argument("--self-test", action="store_true")
    args = ap.parse_args()

    if args.self_test:
        m = SentiaMindState()
        m.reheat_tea()
        ans = m.answer_prompt("Is the tea hot?")
        assert "84.0°C" in ans["reply"] or "hot" in ans["reply"]
        pins = m.toggle_pin("quadrivium:shunya-eka-phi-pi")
        assert "quadrivium:shunya-eka-phi-pi" in pins
        math_arts = m.recall_artifacts("", "MATH")
        assert any(a["id"] == "euclid:I.Post.1" for a in math_arts)
        assert "BASELINE_ABSTAIN" in potos_hub.build_sentia_directive(m.comm_style, m.potos_provenance, None)
        print("SENVIA_SENTIA_BRAIN_SELF_TEST_OK", json.dumps({"tea_c": m.current_tea_temp_c(), "pinned": len(pins), "potos": m.potos_provenance}))
        return

    srv = ThreadingHTTPServer((args.host, args.port), SentiaHandler)
    print(f"SenviaOS Sentia Situational Mind listening on http://{args.host}:{args.port}")
    try:
        srv.serve_forever()
    except KeyboardInterrupt:
        pass


if __name__ == "__main__":
    main()
