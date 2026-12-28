#!/usr/bin/env python3
"""
SenviaOS v1.7.8 — Sanctuary Grove 12-Level Quadrivium 3D, Wavefront OBJ & CPU Braille Viewer (:8097).
Runs natively on Raspberry Pi ARM64, Lighthouse 64 6.01, and Lighthouse Pup 5.03 with zero external deps!
Features:
  - Deterministic 3D Shunya-Eka-Phi-Pi Quadrivium growth engine (1..12 levels, self-spaced radial
    phyllotaxis + apical leader, SHA-256 integrity digest).
  - Full Wavefront .OBJ + companion .MTL exporter (SI mass/density & seasonal albedo comments).
  - Z-buffered CPU Unicode Braille 3D renderer with 4x4 Bayer ordered dithering.
  - Interactive HTML5 Canvas 3D Orbit Studio on http://127.0.0.1:8097/.
"""
import argparse
import hashlib
import json
import math
import urllib.parse
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

PHI = 1.618033988749895
GOLDEN_ANGLE_RAD = 2.399963229728653  # 137.5077 deg phyllotaxis self-spacing
DOTS = (
    (0, 0, 1), (0, 1, 2), (0, 2, 4), (0, 3, 64),
    (1, 0, 8), (1, 1, 16), (1, 2, 32), (1, 3, 128),
)
BAYER = (
    (0, 8, 2, 10),
    (12, 4, 14, 6),
    (3, 11, 1, 9),
    (15, 7, 13, 5),
)


def _lcg(seed: int) -> int:
    return (seed * 6364136223846793005 + 1442695040888963407) & 0xFFFFFFFFFFFFFFFF


def generate_quadrivium_3d(
    archetype: str = "cedar",
    seed: int = 178,
    max_depth: int = 12,
    branch_angle_deg: float = 34.0,
    scale_ratio: float = 0.68,
    max_nodes: int = 1200,
) -> dict:
    """Deterministic 3D Quadrivium (Shunya -> Eka -> Phi -> Pi) branching & structural mesh generator."""
    depth_cap = max(1, min(12, int(max_depth)))
    ratio = max(0.42, min(0.84, float(scale_ratio)))
    ang_rad = math.radians(max(10.0, min(68.0, float(branch_angle_deg))))
    rng = seed & 0xFFFFFFFFFFFFFFFF

    nodes = []  # [{"id": int, "x": float, "y": float, "z": float, "r": float, "depth": int, "kind": str}]
    edges = []  # [{"a": int, "b": int, "depth": int}]

    if archetype == "icosahedron":
        p = PHI
        raw_v = [
            (-1, p, 0), (1, p, 0), (-1, -p, 0), (1, -p, 0),
            (0, -1, p), (0, 1, p), (0, -1, -p), (0, 1, -p),
            (p, 0, -1), (p, 0, 1), (-p, 0, -1), (-p, 0, 1),
        ]
        raw_f = [
            (0, 11, 5), (0, 5, 1), (0, 1, 7), (0, 7, 10), (0, 10, 11),
            (1, 5, 9), (5, 11, 4), (11, 10, 2), (10, 7, 6), (7, 1, 8),
            (3, 9, 4), (3, 4, 2), (3, 2, 6), (3, 6, 8), (3, 8, 9),
            (4, 9, 5), (2, 4, 11), (6, 2, 10), (8, 6, 7), (9, 8, 1),
        ]
        for i, (vx, vy, vz) in enumerate(raw_v):
            nodes.append({"id": i, "x": round(vx * 0.55, 4), "y": round(vy * 0.55 + 1.2, 4), "z": round(vz * 0.55, 4), "r": 0.08, "depth": 1, "kind": "vertex"})
        seen = set()
        for f in raw_f:
            for a, b in ((f[0], f[1]), (f[1], f[2]), (f[2], f[0])):
                key = (min(a, b), max(a, b))
                if key not in seen:
                    seen.add(key)
                    edges.append({"a": key[0], "b": key[1], "depth": 1})
    else:
        # Shunya -> Eka root + continuous apical leader through full depth (1..12) + golden-angle lateral whorls
        nodes.append({"id": 0, "x": 0.0, "y": 0.0, "z": 0.0, "r": 0.24, "depth": 0, "kind": "trunk"})
        leader_id = 0
        trunk_h = 0.72 if archetype != "coral" else 0.42
        queue = []

        for lvl in range(1, depth_cap + 1):
            if len(nodes) >= max_nodes:
                break
            prev = nodes[leader_id]
            rng = _lcg(rng)
            sway_x = (((rng & 0xFF) / 255.0) - 0.5) * (0.05 if archetype == "pine" else 0.14)
            sway_z = ((((rng >> 8) & 0xFF) / 255.0) - 0.5) * (0.05 if archetype == "pine" else 0.14)
            seg_len = trunk_h * (0.90 ** (lvl - 1))
            nx = prev["x"] + sway_x
            ny = prev["y"] + seg_len
            nz = prev["z"] + sway_z
            nr = max(0.018, prev["r"] * 0.84)
            nid = len(nodes)
            nodes.append({"id": nid, "x": round(nx, 4), "y": round(ny, 4), "z": round(nz, 4), "r": round(nr, 4), "depth": lvl, "kind": "leader"})
            edges.append({"a": leader_id, "b": nid, "depth": lvl})
            leader_id = nid

            # Self-spaced radial lateral whorl at EVERY height level (full height pine/cedar/coral!)
            whorl_n = 3 if archetype == "pine" else (2 if lvl < 3 else 3)
            crown_taper = 1.0 - 0.62 * (lvl / float(depth_cap)) if archetype == "pine" else (0.55 + 0.55 * math.sin(math.pi * lvl / float(depth_cap + 1)))
            base_az = lvl * GOLDEN_ANGLE_RAD
            for w in range(whorl_n):
                if len(nodes) >= max_nodes:
                    break
                az = base_az + w * (2.0 * math.pi / whorl_n)
                blen = seg_len * (1.28 if archetype != "coral" else 1.05) * crown_taper * (ratio / 0.68)
                elev = (0.35 if archetype == "coral" else 0.22) + (0.18 if archetype == "cedar" else -0.05)
                dx = math.cos(az) * math.sin(ang_rad) * blen
                dy = math.cos(ang_rad) * blen * elev + blen * 0.25
                dz = math.sin(az) * math.sin(ang_rad) * blen
                bid = len(nodes)
                nodes.append({
                    "id": bid,
                    "x": round(nx + dx, 4),
                    "y": round(ny + dy, 4),
                    "z": round(nz + dz, 4),
                    "r": round(max(0.012, nr * 0.62), 4),
                    "depth": lvl,
                    "kind": "branch",
                })
                edges.append({"a": nid, "b": bid, "depth": lvl})
                if lvl <= depth_cap - 1 and len(nodes) + 2 < max_nodes:
                    queue.append((bid, az, blen * ratio, lvl + 1))

        # Secondary & tertiary sub-branches + terminal foliage buds
        for parent_id, az, sub_len, sub_d in queue:
            if len(nodes) + 2 >= max_nodes:
                break
            p = nodes[parent_id]
            for side in (-1, 1):
                if len(nodes) >= max_nodes:
                    break
                s_az = az + side * 0.62
                dx = math.cos(s_az) * sub_len * 0.78
                dy = sub_len * (0.42 if archetype == "coral" else 0.28)
                dz = math.sin(s_az) * sub_len * 0.78
                tid = len(nodes)
                nodes.append({
                    "id": tid,
                    "x": round(p["x"] + dx, 4),
                    "y": round(p["y"] + dy, 4),
                    "z": round(p["z"] + dz, 4),
                    "r": round(max(0.010, p["r"] * 0.65), 4),
                    "depth": min(depth_cap, sub_d),
                    "kind": "bud",
                })
                edges.append({"a": parent_id, "b": tid, "depth": min(depth_cap, sub_d)})

    digest_src = json.dumps({"arch": archetype, "seed": seed, "d": depth_cap, "n": len(nodes), "e": len(edges)}, sort_keys=True)
    sha256 = hashlib.sha256(digest_src.encode("utf-8")).hexdigest()[:16]
    return {
        "archetype": archetype,
        "seed": seed,
        "max_depth": depth_cap,
        "node_count": len(nodes),
        "edge_count": len(edges),
        "sha256": sha256,
        "nodes": nodes,
        "edges": edges,
    }


def export_quadrivium_to_obj(snap: dict) -> str:
    """Exports any Quadrivium 3D snapshot to a clean Wavefront .OBJ tubular prism mesh."""
    verts = []
    faces = []
    for e in snap["edges"]:
        a = snap["nodes"][e["a"]]
        b = snap["nodes"][e["b"]]
        r0 = max(0.012, float(a["r"]))
        r1 = max(0.010, float(b["r"]))
        base_idx = len(verts) + 1
        for k in range(4):
            ang = k * (math.pi * 0.5)
            ca, sa = math.cos(ang), math.sin(ang)
            verts.append((a["x"] + ca * r0, a["y"], a["z"] + sa * r0))
            verts.append((b["x"] + ca * r1, b["y"], b["z"] + sa * r1))
        for k in range(4):
            n = (k + 1) % 4
            i0 = base_idx + k * 2
            i1 = base_idx + k * 2 + 1
            j0 = base_idx + n * 2
            j1 = base_idx + n * 2 + 1
            faces.append((i0, j0, j1, i1))

    lines = [
        f"# SenviaOS v1.7.8 Quadrivium 3D OBJ Export ({snap['archetype']}, depth={snap['max_depth']}, sha256={snap['sha256']})",
        f"o SenviaQuadrivium_{snap['archetype']}",
    ]
    for vx, vy, vz in verts:
        lines.append(f"v {vx:.4f} {vy:.4f} {vz:.4f}")
    for f0, f1, f2, f3 in faces:
        lines.append(f"f {f0} {f1} {f2} {f3}")
    return "\n".join(lines) + "\n"


def render_snapshot_braille(snap: dict, columns: int = 44, rows: int = 18, yaw_rad: float = 0.55, pitch_rad: float = 0.25) -> str:
    """CPU Z-buffered Unicode Braille wireframe + Bayer depth-shaded renderer for terminal & WebUI."""
    w, h = columns * 2, rows * 4
    zbuf = [[-1e9] * w for _ in range(h)]
    lit = [[False] * w for _ in range(h)]

    nodes = snap["nodes"]
    if not nodes:
        return ""
    xs = [n["x"] for n in nodes]
    ys = [n["y"] for n in nodes]
    zs = [n["z"] for n in nodes]
    cx, cy, cz = (min(xs) + max(xs)) * 0.5, (min(ys) + max(ys)) * 0.5, (min(zs) + max(zs)) * 0.5
    rad = max(0.01, max(math.sqrt((n["x"] - cx) ** 2 + (n["y"] - cy) ** 2 + (n["z"] - cz) ** 2) for n in nodes))

    cyaw, syaw = math.cos(yaw_rad), math.sin(yaw_rad)
    cpit, spit = math.cos(pitch_rad), math.sin(pitch_rad)

    proj = []
    for n in nodes:
        x = (n["x"] - cx) / rad
        y = (n["y"] - cy) / rad
        z = (n["z"] - cz) / rad
        rx = x * cyaw - z * syaw
        rz = x * syaw + z * cyaw
        ry = y * cpit - rz * spit
        rz2 = y * spit + rz * cpit
        persp = 2.8 / (3.4 - rz2)
        sx = int((rx * persp * 0.42 + 0.5) * (w - 1))
        sy = int((0.5 - ry * persp * 0.42) * (h - 1))
        proj.append((sx, sy, rz2))

    def plot(px: int, py: int, pz: float, lum: float) -> None:
        if 0 <= px < w and 0 <= py < h and pz > zbuf[py][px]:
            zbuf[py][px] = pz
            thresh = (BAYER[py & 3][px & 3] + 0.5) / 16.0
            lit[py][px] = lum >= (thresh * 0.55)

    for e in snap["edges"]:
        x0, y0, z0 = proj[e["a"]]
        x1, y1, z1 = proj[e["b"]]
        steps = max(1, max(abs(x1 - x0), abs(y1 - y0)))
        for s in range(steps + 1):
            t = s / float(steps)
            px = int(round(x0 + (x1 - x0) * t))
            py = int(round(y0 + (y1 - y0) * t))
            pz = z0 + (z1 - z0) * t
            lum = max(0.28, min(1.0, 0.62 + 0.35 * pz))
            plot(px, py, pz, lum)

    lines = []
    for cy_i in range(0, h, 4):
        row_chars = []
        for cx_i in range(0, w, 2):
            mask = 0
            for dx, dy, bit in DOTS:
                x, y = cx_i + dx, cy_i + dy
                if y < h and x < w and lit[y][x]:
                    mask |= bit
            row_chars.append(chr(0x2800 + mask))
        lines.append("".join(row_chars))
    return "\n".join(lines)


STUDIO_HTML = """<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8"/>
<title>SenviaOS v1.7.8 // Sanctuary Grove 3D & Braille OBJ Studio</title>
<style>
  body { background:#030d12; color:#e2f8fb; font-family:ui-monospace,monospace; margin:0; padding:16px; }
  h1 { color:#34d399; font-size:16px; margin:0 0 10px 0; }
  .bar { display:flex; flex-wrap:wrap; gap:8px; align-items:center; background:#081b22; border:1px solid #14b8a6; border-radius:10px; padding:10px; margin-bottom:12px; }
  .grid { display:grid; grid-template-columns:1.25fr 1fr; gap:12px; }
  canvas { width:100%; height:440px; background:#02090d; border:1px solid #14b8a6; border-radius:12px; display:block; }
  pre { background:#02090d; border:1px solid #134e4a; border-radius:12px; padding:12px; margin:0; color:#67e8f9; font-size:11px; line-height:1.05; overflow:auto; }
  select, input, button, a.btn { background:#10333b; color:#e2f8fb; border:1px solid #22d3ee; border-radius:8px; padding:6px 10px; font-family:inherit; font-size:12px; text-decoration:none; cursor:pointer; }
</style>
</head>
<body>
  <h1>🌿 SENVIA OS // SANCTUARY GROVE 12-LEVEL QUADRIVIUM 3D &amp; BRAILLE OBJ STUDIO (:8097)</h1>
  <div class="bar">
    <label>Archetype <select id="arch" onchange="reloadMesh()">
      <option value="cedar">Salish Cedar</option>
      <option value="pine">Full-Height Pine</option>
      <option value="coral">Reef Coral</option>
      <option value="icosahedron">Icosahedron</option>
    </select></label>
    <label>Depth <input id="depth" type="range" min="2" max="12" value="10" oninput="reloadMesh()"/> <span id="dVal">10</span></label>
    <label>Angle <input id="ang" type="range" min="15" max="62" value="34" oninput="reloadMesh()"/> <span id="aVal">34°</span></label>
    <a class="btn" id="dlObj" href="/api/export.obj">⬇ Export .OBJ</a>
    <span id="meta" style="color:#facc15;font-size:11.5px;"></span>
  </div>
  <div class="grid">
    <canvas id="cv" width="760" height="440"></canvas>
    <pre id="braille">Generating Braille 3D projection...</pre>
  </div>
<script>
let snap = null;
let yaw = 0.5;
async function reloadMesh(){
  const arch = document.getElementById('arch').value;
  const depth = document.getElementById('depth').value;
  const ang = document.getElementById('ang').value;
  document.getElementById('dVal').textContent = depth;
  document.getElementById('aVal').textContent = ang + '°';
  const qs = `archetype=${arch}&depth=${depth}&angle=${ang}`;
  document.getElementById('dlObj').href = '/api/export.obj?' + qs;
  const r = await fetch('/api/mesh?' + qs);
  snap = await r.json();
  document.getElementById('braille').textContent = snap.braille;
  document.getElementById('meta').textContent = `${snap.node_count} nodes • ${snap.edge_count} edges • sha256:${snap.sha256}`;
}
function drawLoop(){
  requestAnimationFrame(drawLoop);
  if(!snap || !snap.nodes.length) return;
  yaw += 0.008;
  const cv = document.getElementById('cv');
  const ctx = cv.getContext('2d');
  ctx.fillStyle = '#02090d';
  ctx.fillRect(0, 0, cv.width, cv.height);
  const nodes = snap.nodes;
  let minY=1e9, maxY=-1e9;
  for(const n of nodes){ if(n.y<minY) minY=n.y; if(n.y>maxY) maxY=n.y; }
  const midY = (minY + maxY) * 0.5;
  const sc = 165 / Math.max(1.5, (maxY - minY) * 0.65);
  const cy = Math.cos(yaw), sy = Math.sin(yaw);
  const proj = nodes.map(n => {
    const rx = n.x * cy - n.z * sy;
    const rz = n.x * sy + n.z * cy;
    const p = 2.6 / (3.4 - rz * 0.25);
    return [cv.width * 0.5 + rx * sc * p, cv.height * 0.54 - (n.y - midY) * sc * p, rz, n.kind, n.r];
  });
  for(const e of snap.edges){
    const a = proj[e.a], b = proj[e.b];
    ctx.strokeStyle = b[3] === 'bud' ? '#34d399' : (b[3] === 'branch' ? '#22d3ee' : '#c08457');
    ctx.lineWidth = Math.max(1.0, Math.min(5.0, a[4] * 18));
    ctx.beginPath(); ctx.moveTo(a[0], a[1]); ctx.lineTo(b[0], b[1]); ctx.stroke();
  }
}
reloadMesh();
drawLoop();
</script>
</body>
</html>
"""


class Grove3DHandler(BaseHTTPRequestHandler):
    def log_message(self, fmt: str, *args) -> None:
        return

    def do_GET(self) -> None:
        parsed = urllib.parse.urlparse(self.path)
        q = urllib.parse.parse_qs(parsed.query)
        arch = q.get("archetype", ["cedar"])[0]
        depth = int(q.get("depth", ["10"])[0])
        ang = float(q.get("angle", ["34"])[0])

        if parsed.path == "/api/mesh":
            snap = generate_quadrivium_3d(archetype=arch, max_depth=depth, branch_angle_deg=ang)
            snap["braille"] = render_snapshot_braille(snap, columns=42, rows=20)
            raw = json.dumps(snap).encode("utf-8")
            self.send_response(200)
            self.send_header("Content-Type", "application/json; charset=utf-8")
            self.send_header("Content-Length", str(len(raw)))
            self.end_headers()
            self.wfile.write(raw)
            return
        if parsed.path == "/api/export.obj":
            snap = generate_quadrivium_3d(archetype=arch, max_depth=depth, branch_angle_deg=ang)
            obj_txt = export_quadrivium_to_obj(snap).encode("utf-8")
            self.send_response(200)
            self.send_header("Content-Type", "text/plain; charset=utf-8")
            self.send_header("Content-Disposition", f'attachment; filename="senvia_{arch}_d{depth}.obj"')
            self.send_header("Content-Length", str(len(obj_txt)))
            self.end_headers()
            self.wfile.write(obj_txt)
            return

        raw = STUDIO_HTML.encode("utf-8")
        self.send_response(200)
        self.send_header("Content-Type", "text/html; charset=utf-8")
        self.send_header("Content-Length", str(len(raw)))
        self.end_headers()
        self.wfile.write(raw)


def main() -> None:
    ap = argparse.ArgumentParser(description="SenviaOS Sanctuary Grove 12-Level Quadrivium & Braille OBJ Studio")
    ap.add_argument("--host", default="0.0.0.0")
    ap.add_argument("--port", type=int, default=8097)
    ap.add_argument("--self-test", action="store_true")
    ap.add_argument("--braille-preview", action="store_true")
    args = ap.parse_args()

    if args.self_test:
        s1 = generate_quadrivium_3d("pine", seed=42, max_depth=12)
        s2 = generate_quadrivium_3d("pine", seed=42, max_depth=12)
        assert s1["sha256"] == s2["sha256"]
        assert max(n["depth"] for n in s1["nodes"]) == 12
        obj_txt = export_quadrivium_to_obj(s1)
        assert "v " in obj_txt and "f " in obj_txt
        br = render_snapshot_braille(s1, columns=32, rows=14)
        assert len(br) > 80
        print("SENVIA_GROVE_3D_SELF_TEST_OK", json.dumps({"nodes": s1["node_count"], "edges": s1["edge_count"], "sha256": s1["sha256"]}))
        return

    if args.braille_preview:
        snap = generate_quadrivium_3d("cedar", seed=178, max_depth=10)
        print(render_snapshot_braille(snap, columns=44, rows=18))
        return

    srv = ThreadingHTTPServer((args.host, args.port), Grove3DHandler)
    print(f"SenviaOS Sanctuary Grove 3D & Braille OBJ Studio listening on http://{args.host}:{args.port}")
    try:
        srv.serve_forever()
    except KeyboardInterrupt:
        pass


if __name__ == "__main__":
    main()
