#!/usr/bin/env python3
"""
SenviaOS v1.8.3 — Multi-Simulator Suite (Track Car + MechWarrior + Flight/Orbital + Salish Reef) (:8100).
Runs natively inside XFCE on Raspberry Pi ARM64, Lighthouse 64 6.01, and Lighthouse Pup 5.03!
"""
import argparse
import json
import math
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer


def earth_orbital_gravity_mps2(alt_m: float) -> float:
    mu = 3.986004418e14
    r_earth = 6_371_000.0
    r = r_earth + max(0.0, float(alt_m))
    return mu / (r * r)


def mech_economy_check(salvage_tons: int, credits: int, chassis_tons: int) -> dict:
    """Enforces SenviaOS MechWarrior Salvage Tonnage (Chassis/Core) vs Credits (Weapons) split."""
    req_map = {35: 0, 55: 20, 75: 45, 100: 80}
    req_t = req_map.get(chassis_tons, 20)
    return {
        "chassis_tons": chassis_tons,
        "required_salvage_tons": req_t,
        "can_unlock_chassis": salvage_tons >= req_t,
        "can_upgrade_armor_salvage": salvage_tons >= 10,
        "can_upgrade_weapon_credits": credits >= 350,
    }


SIMS_HTML = """<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8"/>
<title>SenviaOS v1.8.3 // Multi-Simulator Suite</title>
<style>
  body { background:#030c10; color:#e2f8fb; font-family:ui-monospace,monospace; margin:0; padding:14px; }
  h1 { color:#facc15; font-size:16px; margin:0 0 10px 0; }
  .tabs { display:flex; flex-wrap:wrap; gap:6px; margin-bottom:10px; }
  button { background:#10333b; color:#e2f8fb; border:1px solid #22d3ee; border-radius:8px; padding:7px 12px; font-family:inherit; cursor:pointer; }
  button.active { background:#0e4f5c; border-color:#facc15; color:#fef08a; }
  canvas { width:100%; height:420px; background:#02090d; border:1px solid #14b8a6; border-radius:12px; display:block; }
  .hud { margin-top:8px; background:#081a22; border:1px solid #134e4a; border-radius:10px; padding:10px; font-size:12px; }
</style>
</head>
<body>
  <h1>🎮 SENVIA OS // MULTI-SIMULATOR SUITE (DRIVING • MECHWARRIOR • FLIGHT/ORBITAL • SALISH REEF) (:8100)</h1>
  <div class="tabs">
    <button id="tCar" class="active" onclick="setSim('car')">🏎 Track Car (Brake LEDs)</button>
    <button id="tMech" onclick="setSim('mech')">🤖 MechWarrior (Salvage T / Credits)</button>
    <button id="tFlight" onclick="setSim('flight')">✈ Flight &amp; Orbital 408km</button>
    <button id="tReef" onclick="setSim('reef')">🌊 Salish Reef Boating</button>
    <button onclick="brakeOn=!brakeOn">🛑 Toggle Brake / Salvage Pod</button>
  </div>
  <canvas id="cv" width="900" height="420"></canvas>
  <div class="hud" id="hud">Use Arrow Keys / WASD or Spacebar (Brake / Fire / Boost)</div>
<script>
let mode = 'car', t = 0, brakeOn = false, speed = 42, salvageTons = 24, credits = 1250;
function setSim(m){
  mode = m;
  for(const k of ['Car','Mech','Flight','Reef']) document.getElementById('t'+k).classList.remove('active');
  document.getElementById('t' + m[0].toUpperCase() + m.slice(1)).classList.add('active');
}
window.addEventListener('keydown', e => {
  if(e.code === 'Space'){ brakeOn = true; if(mode==='mech') salvageTons += 7; }
  if(e.key === 'ArrowUp' || e.key === 'w') speed = Math.min(260, speed + 8);
  if(e.key === 'ArrowDown' || e.key === 's'){ speed = Math.max(0, speed - 12); brakeOn = true; }
});
window.addEventListener('keyup', e => { if(e.code === 'Space' || e.key === 'ArrowDown' || e.key === 's') brakeOn = false; });

function draw(){
  requestAnimationFrame(draw);
  t += 0.025;
  const cv = document.getElementById('cv'), ctx = cv.getContext('2d');
  const w = cv.width, h = cv.height;
  // Shared volumetric fog-based cloud sky gradient
  const grad = ctx.createLinearGradient(0, 0, 0, h);
  grad.addColorStop(0, mode==='flight' ? '#04091a' : '#0b2a3d');
  grad.addColorStop(0.55, mode==='reef' ? '#1e5c78' : '#2a586b');
  grad.addColorStop(1, '#091820');
  ctx.fillStyle = grad; ctx.fillRect(0, 0, w, h);

  // Soft Gaussian-style fog clouds consistent across outdoor sims
  ctx.fillStyle = 'rgba(220,242,250,0.16)';
  for(let i=0;i<7;i++){
    const cx = ((i * 175 + t * 14) % (w + 220)) - 110;
    const cy = 62 + (i % 3) * 26;
    ctx.beginPath(); ctx.ellipse(cx, cy, 88, 22, 0, 0, Math.PI*2); ctx.fill();
  }

  if(mode === 'car'){
    ctx.fillStyle = '#1e293b'; ctx.beginPath();
    ctx.moveTo(w*0.36, h*0.56); ctx.lineTo(w*0.64, h*0.56); ctx.lineTo(w*0.92, h); ctx.lineTo(w*0.08, h); ctx.fill();
    // GT Car Rear + Unmistakable Bright LED Brake Lights + CHMSL!
    ctx.fillStyle = '#0f172a'; ctx.fillRect(w*0.38, h*0.68, w*0.24, 58);
    ctx.fillStyle = '#38bdf8'; ctx.fillRect(w*0.40, h*0.60, w*0.20, 26);
    if(brakeOn){
      ctx.fillStyle = 'rgba(255,30,30,0.42)';
      ctx.beginPath(); ctx.arc(w*0.42, h*0.74, 30, 0, Math.PI*2); ctx.arc(w*0.58, h*0.74, 30, 0, Math.PI*2); ctx.fill();
    }
    ctx.fillStyle = brakeOn ? '#ff1e1e' : '#5c0f14';
    ctx.fillRect(w*0.39, h*0.72, 46, 14); ctx.fillRect(w*0.56, h*0.72, 46, 14);
    ctx.fillRect(w*0.46, h*0.66, 72, 6); // CHMSL 3rd brake strip
    document.getElementById('hud').textContent = `🏎 TRACK CAR SIM • Speed: ${speed} km/h • Brake LEDs: ${brakeOn ? 'ON (GLOWING RED + CHMSL)' : 'Standby (Hold Space/Down)'}`;
  } else if(mode === 'mech'){
    ctx.fillStyle = '#334155'; ctx.fillRect(0, h*0.58, w, h*0.42);
    // Glowing Battlefield Salvage Pod beacon
    const pulse = 0.7 + 0.3 * Math.sin(t * 4);
    ctx.fillStyle = `rgba(250,204,21,${0.32*pulse})`; ctx.fillRect(w*0.68 - 6, h*0.22, 12, h*0.48);
    ctx.fillStyle = '#facc15'; ctx.beginPath(); ctx.arc(w*0.68, h*0.70, 14*pulse, 0, Math.PI*2); ctx.fill();
    // Cockpit reticle
    ctx.strokeStyle = '#22d3ee'; ctx.lineWidth = 2; ctx.strokeRect(w*0.5-45, h*0.48-30, 90, 60);
    document.getElementById('hud').textContent = `🤖 MECHWARRIOR • Salvage: ${salvageTons}T (Chassis 55T=20T / 75T=45T / 100T=80T & Armor/Heat/Jump) • Credits: ${credits} CR (Weapons) • Press Space to collect +7T Salvage Pod!`;
  } else if(mode === 'flight'){
    ctx.strokeStyle = '#34d399'; ctx.lineWidth = 2;
    const roll = Math.sin(t) * 0.18;
    ctx.save(); ctx.translate(w*0.5, h*0.5); ctx.rotate(roll);
    ctx.beginPath(); ctx.moveTo(-160, 0); ctx.lineTo(160, 0); ctx.stroke();
    ctx.restore();
    document.getElementById('hud').textContent = `✈ FLIGHT & ORBITAL SIM • Airspeed: ${180 + speed} kt • ISS 408km Orbital g = 8.66 m/s² • Shared Volumetric Cloud Dome Active`;
  } else {
    ctx.fillStyle = '#075985'; ctx.fillRect(0, h*0.54, w, h*0.46);
    ctx.strokeStyle = '#e0f2fe'; ctx.lineWidth = 2.5; ctx.beginPath();
    for(let x=0;x<=w;x+=12){
      const wy = h*0.58 + Math.sin(x*0.025 + t*2.4) * 10 + Math.cos(x*0.015 - t*1.6) * 6;
      if(x===0) ctx.moveTo(x, wy); else ctx.lineTo(x, wy);
    }
    ctx.stroke();
    document.getElementById('hud').textContent = `🌊 SALISH REEF BOATING • Gerstner Swell Active • RV Salish Skipper Heading 042° • Dive Buoy Ahead`;
  }
}
draw();
</script>
</body>
</html>
"""


class SimsHandler(BaseHTTPRequestHandler):
    def log_message(self, fmt: str, *args) -> None:
        return

    def do_GET(self) -> None:
        if self.path.startswith("/api/physics"):
            raw = json.dumps({
                "iss_408km_g_mps2": round(earth_orbital_gravity_mps2(408_000.0), 3),
                "mech_55t_check": mech_economy_check(25, 1000, 55),
            }).encode("utf-8")
            self.send_response(200)
            self.send_header("Content-Type", "application/json; charset=utf-8")
            self.send_header("Content-Length", str(len(raw)))
            self.end_headers()
            self.wfile.write(raw)
            return
        raw = SIMS_HTML.encode("utf-8")
        self.send_response(200)
        self.send_header("Content-Type", "text/html; charset=utf-8")
        self.send_header("Content-Length", str(len(raw)))
        self.end_headers()
        self.wfile.write(raw)


def main() -> None:
    ap = argparse.ArgumentParser(description="SenviaOS Multi-Simulator Suite")
    ap.add_argument("--host", default="0.0.0.0")
    ap.add_argument("--port", type=int, default=8100)
    ap.add_argument("--self-test", action="store_true")
    args = ap.parse_args()

    if args.self_test:
        g_iss = earth_orbital_gravity_mps2(408_000.0)
        assert 8.5 < g_iss < 8.8
        chk = mech_economy_check(salvage_tons=20, credits=400, chassis_tons=55)
        assert chk["can_unlock_chassis"] and chk["can_upgrade_armor_salvage"] and chk["can_upgrade_weapon_credits"]
        assert not mech_economy_check(salvage_tons=15, credits=9000, chassis_tons=55)["can_unlock_chassis"]
        print("SENVIA_SIMULATORS_SUITE_SELF_TEST_OK", json.dumps({"iss_g": round(g_iss, 3), "mech_split": "PASS"}))
        return

    srv = ThreadingHTTPServer((args.host, args.port), SimsHandler)
    print(f"SenviaOS Multi-Simulator Suite listening on http://{args.host}:{args.port}")
    try:
        srv.serve_forever()
    except KeyboardInterrupt:
        pass


if __name__ == "__main__":
    main()
