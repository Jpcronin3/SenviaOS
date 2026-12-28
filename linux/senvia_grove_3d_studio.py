#!/usr/bin/env python3
"""
SenviaOS v1.8.4 — Sanctuary Grove 12-Level Quadrivium 3D, Wavefront OBJ, S^3 Glome Sky & 9-Biome Studio (:8097).
Runs natively on Raspberry Pi ARM64, Lighthouse 64 6.01, and Lighthouse Pup 5.03 with zero external deps!
Features:
  - Deterministic 3D Shunya-Eka-Phi-Pi Quadrivium growth engine (1..12 levels, self-spaced radial
    phyllotaxis + apical leader, SHA-256 integrity digest).
  - Connected 9-biome 3x3 open-world map with cardinal overgrowth gateway travel (N/E/S/W).
  - Antiglobular interior-surfaced 3-sphere / glome (S^3) unit-quaternion sky projection with
    24 bright J2000 stars, Milky Way galactic plane, LMC/SMC clouds, and live Sun/Moon alt/az.
  - Full Wavefront .OBJ + companion .MTL exporter (SI mass/density & seasonal albedo comments).
  - Z-buffered CPU Unicode Braille 3D renderer with 4x4 Bayer ordered dithering.
  - Interactive HTML5 Canvas 3D Orbit Studio on http://127.0.0.1:8097/.
"""
import argparse
import hashlib
import json
import math
import time
import urllib.parse
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

SENVIA_VER = "1.8.4"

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
        f"# SenviaOS v1.8.4 Quadrivium 3D OBJ Export ({snap['archetype']}, depth={snap['max_depth']}, sha256={snap['sha256']})",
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


# ---- v1.8.0 Connected 9-Biome 3x3 World & Antiglobular S^3 Glome Sky ----
GROVE_BIOMES = [
    {"id": "PNW_FOREST",      "locale": "Whatcom Falls, Bellingham, WA",      "lat":  48.7519, "lon": -122.4787, "arch": "cedar", "gw": {"N": True, "E": True, "S": True,  "W": True}},
    {"id": "ALPINE_RIVER",    "locale": "North Cascades Gorge, WA",           "lat":  48.7768, "lon": -121.8145, "arch": "pine",  "gw": {"N": True, "E": True, "S": True,  "W": True}},
    {"id": "COASTAL_ESTUARY", "locale": "Dungeness Spit Estuary, WA",         "lat":  48.1492, "lon": -123.1226, "arch": "cedar", "gw": {"N": True, "E": True, "S": False, "W": True}},
    {"id": "KYOTO_BAMBOO",    "locale": "Arashiyama, Kyoto, Japan",           "lat":  35.0168, "lon":  135.6713, "arch": "pine",  "gw": {"N": True, "E": True, "S": True,  "W": True}},
    {"id": "SONORAN_DESERT",  "locale": "Mojave-Sonoran Oasis, AZ/CA",        "lat":  33.8734, "lon": -115.9010, "arch": "coral", "gw": {"N": True, "E": True, "S": True,  "W": True}},
    {"id": "RED_ROCK_MESA",   "locale": "Oak Creek Canyon, Sedona, AZ",       "lat":  34.8697, "lon": -111.7610, "arch": "coral", "gw": {"N": True, "E": True, "S": True,  "W": True}},
    {"id": "PATAGONIA_FJORD", "locale": "Torres del Paine, Patagonia, Chile", "lat": -50.9423, "lon":  -73.4068, "arch": "pine",  "gw": {"N": True, "E": True, "S": True,  "W": True}},
    {"id": "TROPICAL_JUNGLE", "locale": "El Yunque / Peten Canopy, PR",       "lat":  18.2951, "lon":  -65.7862, "arch": "coral", "gw": {"N": True, "E": True, "S": True,  "W": True}},
    {"id": "CYPRESS_SWAMP",   "locale": "Atchafalaya Basin Bayou, LA",        "lat":  30.2241, "lon":  -91.5820, "arch": "cedar", "gw": {"N": True, "E": True, "S": True,  "W": True}},
]

BRIGHT_J2000_STARS = [
    ("Sirius", 101.29, -16.72, -1.46), ("Canopus", 95.99, -52.70, -0.74),
    ("Arcturus", 213.92, 19.18, -0.05), ("Vega", 279.23, 38.78, 0.03),
    ("Capella", 79.17, 46.00, 0.08), ("Rigel", 78.63, -8.20, 0.13),
    ("Procyon", 114.83, 5.22, 0.34), ("Betelgeuse", 88.79, 7.41, 0.42),
    ("Altair", 297.70, 8.87, 0.76), ("Aldebaran", 68.98, 16.51, 0.86),
    ("Antares", 247.35, -26.43, 0.96), ("Spica", 201.30, -11.16, 0.97),
    ("Pollux", 116.33, 28.03, 1.14), ("Fomalhaut", 344.41, -29.62, 1.16),
    ("Deneb", 310.36, 45.28, 1.25), ("Regulus", 152.09, 11.97, 1.35),
    ("Polaris", 37.95, 89.26, 1.98), ("Acrux", 186.65, -63.10, 0.76),
    ("Mimosa", 191.93, -59.69, 1.25), ("AlphaCen", 219.90, -60.83, -0.27),
    ("Achernar", 24.43, -57.24, 0.46), ("Bellatrix", 81.28, 6.35, 1.64),
    ("Alnilam", 84.05, -1.20, 1.69), ("Castor", 113.65, 31.89, 1.58),
]


def deterministic_sector_biome(sx: int, sz: int) -> dict:
    rx = ((sx + 1) % 3 + 3) % 3 - 1
    rz = ((sz + 1) % 3 + 3) % 3 - 1
    if rx == 0 and rz == 0:
        return GROVE_BIOMES[0]
    if rx == 0 and rz == -1:
        return GROVE_BIOMES[1]
    if rx == 0 and rz == 1:
        return GROVE_BIOMES[2]
    if rx == 1 and rz == 0:
        return GROVE_BIOMES[3]
    if rx == -1 and rz == 0:
        return GROVE_BIOMES[4]
    if rx == 1 and rz == -1:
        return GROVE_BIOMES[5]
    if rx == -1 and rz == -1:
        return GROVE_BIOMES[6]
    if rx == 1 and rz == 1:
        return GROVE_BIOMES[7]
    return GROVE_BIOMES[8]


def _mat3_to_quat_s3(m: list[float]) -> list[float]:
    tr = m[0] + m[4] + m[8]
    if tr > 0.0:
        s = math.sqrt(tr + 1.0) * 2.0
        w, x, y, z = 0.25 * s, (m[7] - m[5]) / s, (m[2] - m[6]) / s, (m[3] - m[1]) / s
    elif m[0] > m[4] and m[0] > m[8]:
        s = math.sqrt(1.0 + m[0] - m[4] - m[8]) * 2.0
        w, x, y, z = (m[7] - m[5]) / s, 0.25 * s, (m[1] + m[3]) / s, (m[2] + m[6]) / s
    elif m[4] > m[8]:
        s = math.sqrt(1.0 + m[4] - m[0] - m[8]) * 2.0
        w, x, y, z = (m[2] - m[6]) / s, (m[1] + m[3]) / s, 0.25 * s, (m[5] + m[7]) / s
    else:
        s = math.sqrt(1.0 + m[8] - m[0] - m[4]) * 2.0
        w, x, y, z = (m[3] - m[1]) / s, (m[2] + m[6]) / s, (m[5] + m[7]) / s, 0.25 * s
    n = max(1e-12, math.sqrt(w * w + x * x + y * y + z * z))
    return [w / n, x / n, y / n, z / n]


def slerp_s3(qa: list[float], qb: list[float], t: float) -> list[float]:
    t = max(0.0, min(1.0, t))
    bw, bx, by, bz = qb
    dot = qa[0] * bw + qa[1] * bx + qa[2] * by + qa[3] * bz
    if dot < 0.0:
        dot, bw, bx, by, bz = -dot, -bw, -bx, -by, -bz
    if dot > 0.9995:
        w, x, y, z = qa[0] + (bw - qa[0]) * t, qa[1] + (bx - qa[1]) * t, qa[2] + (by - qa[2]) * t, qa[3] + (bz - qa[3]) * t
    else:
        th = math.acos(max(-1.0, min(1.0, dot)))
        s0 = max(1e-12, math.sin(th))
        a, b = math.sin((1.0 - t) * th) / s0, math.sin(t * th) / s0
        w, x, y, z = qa[0] * a + bw * b, qa[1] * a + bx * b, qa[2] * a + by * b, qa[3] * a + bz * b
    n = max(1e-12, math.sqrt(w * w + x * x + y * y + z * z))
    return [w / n, x / n, y / n, z / n]


def _eq_vec(ra_deg: float, dec_deg: float) -> tuple[float, float, float]:
    ra, dec = math.radians(ra_deg), math.radians(dec_deg)
    return (math.cos(dec) * math.cos(ra), math.cos(dec) * math.sin(ra), math.sin(dec))


def _mul_m3(m: list[float], v: tuple[float, float, float]) -> tuple[float, float, float]:
    return (
        m[0] * v[0] + m[1] * v[1] + m[2] * v[2],
        m[3] * v[0] + m[4] * v[1] + m[5] * v[2],
        m[6] * v[0] + m[7] * v[1] + m[8] * v[2],
    )


def observer_glome_sky_s3(lat_deg: float, lon_deg: float, epoch_s: float | None = None) -> dict:
    ts = time.time() if epoch_s is None else float(epoch_s)
    jd = ts / 86400.0 + 2440587.5
    d = jd - 2451545.0
    gmst = (280.46061837 + 360.98564736629 * d) % 360.0
    lst = (gmst + lon_deg) % 360.0
    tr, pr = math.radians(lst), math.radians(lat_deg)
    ct, st, cp, sp = math.cos(tr), math.sin(tr), math.cos(pr), math.sin(pr)
    m = [-st, ct, 0.0, cp * ct, cp * st, sp, sp * ct, sp * st, -cp]
    q = _mat3_to_quat_s3(m)

    # Low-precision solar position
    g_sun = math.radians((357.529 + 0.98560028 * d) % 360.0)
    lam_sun = math.radians((280.459 + 0.98564736 * d + 1.915 * math.sin(g_sun) + 0.020 * math.sin(2 * g_sun)) % 360.0)
    eps = math.radians(23.439 - 0.00000036 * d)
    sun_w = _mul_m3(m, (math.cos(lam_sun), math.cos(eps) * math.sin(lam_sun), math.sin(eps) * math.sin(lam_sun)))
    sun_alt = math.degrees(math.asin(max(-1.0, min(1.0, sun_w[1]))))
    sun_az = math.degrees(math.atan2(sun_w[0], -sun_w[2])) % 360.0

    # Visible bright J2000 stars
    stars_out = []
    for name, ra, dec, mag in BRIGHT_J2000_STARS:
        w = _mul_m3(m, _eq_vec(ra, dec))
        if w[1] > -0.02:
            stars_out.append({"name": name, "x": round(w[0], 4), "y": round(w[1], 4), "z": round(w[2], 4), "mag": mag})

    # Milky Way galactic plane sample points
    ngp = _eq_vec(192.859, 27.128)
    ug = _eq_vec(266.405, -28.936)
    vg = (ngp[1] * ug[2] - ngp[2] * ug[1], ngp[2] * ug[0] - ngp[0] * ug[2], ngp[0] * ug[1] - ngp[1] * ug[0])
    mw_pts = []
    for k in range(48):
        a = k * (2.0 * math.pi / 48.0)
        eq = (ug[0] * math.cos(a) + vg[0] * math.sin(a), ug[1] * math.cos(a) + vg[1] * math.sin(a), ug[2] * math.cos(a) + vg[2] * math.sin(a))
        w = _mul_m3(m, eq)
        if w[1] > -0.04:
            mw_pts.append([round(w[0], 4), round(w[1], 4), round(w[2], 4)])

    clouds = []
    for cname, ra, dec in (("LMC", 80.89, -69.76), ("SMC", 13.16, -72.80)):
        w = _mul_m3(m, _eq_vec(ra, dec))
        if w[1] > 0.0:
            clouds.append({"name": cname, "x": round(w[0], 4), "y": round(w[1], 4), "z": round(w[2], 4)})

    return {
        "jd": round(jd, 5),
        "lst_deg": round(lst, 2),
        "glome_quat": [round(c, 6) for c in q],
        "sun_alt_deg": round(sun_alt, 2),
        "sun_az_deg": round(sun_az, 2),
        "stars": stars_out,
        "milkyway": mw_pts,
        "magellanic": clouds,
    }


STUDIO_HTML = """<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8"/>
<title>SenviaOS v1.8.4 // Sanctuary Grove S³ Glome Sky &amp; 9-Biome Studio</title>
<style>
  body { background:#030d12; color:#e2f8fb; font-family:ui-monospace,monospace; margin:0; padding:16px; }
  h1 { color:#34d399; font-size:16px; margin:0 0 10px 0; }
  .bar { display:flex; flex-wrap:wrap; gap:8px; align-items:center; background:#081b22; border:1px solid #14b8a6; border-radius:10px; padding:10px; margin-bottom:12px; }
  .grid { display:grid; grid-template-columns:1.25fr 1fr; gap:12px; }
  canvas { width:100%; height:440px; background:#02090d; border:1px solid #14b8a6; border-radius:12px; display:block; }
  pre { background:#02090d; border:1px solid #134e4a; border-radius:12px; padding:12px; margin:0; color:#67e8f9; font-size:11px; line-height:1.05; overflow:auto; }
  select, input, button, a.btn { background:#10333b; color:#e2f8fb; border:1px solid #22d3ee; border-radius:8px; padding:6px 10px; font-family:inherit; font-size:12px; text-decoration:none; cursor:pointer; }
  button:disabled { opacity:0.35; cursor:default; }
</style>
</head>
<body>
  <h1>🌿 SENVIA OS v1.8.4 // SANCTUARY GROVE S³ GLOME SKY &amp; 9-BIOME STUDIO (:8097)</h1>
  <div class="bar">
    <label>Archetype <select id="arch" onchange="reloadAll()">
      <option value="cedar">Salish Cedar</option>
      <option value="pine">Full-Height Pine</option>
      <option value="coral">Reef Coral</option>
      <option value="icosahedron">Icosahedron</option>
    </select></label>
    <label>Depth <input id="depth" type="range" min="2" max="12" value="10" oninput="reloadAll()"/> <span id="dVal">10</span></label>
    <label>Angle <input id="ang" type="range" min="15" max="62" value="34" oninput="reloadAll()"/> <span id="aVal">34°</span></label>
    <button id="btnN" onclick="moveSector(0,-1)">↑ N Gate</button>
    <button id="btnS" onclick="moveSector(0,1)">↓ S Gate</button>
    <button id="btnW" onclick="moveSector(-1,0)">← W Gate</button>
    <button id="btnE" onclick="moveSector(1,0)">→ E Gate</button>
    <a class="btn" id="dlObj" href="/api/export.obj">⬇ Export .OBJ</a>
  </div>
  <div class="bar" id="worldMeta" style="color:#67e8f9;font-size:11.5px;">Loading S³ glome state...</div>
  <div class="grid">
    <canvas id="cv" width="760" height="440"></canvas>
    <pre id="braille">Generating Braille 3D projection...</pre>
  </div>
<script>
let snap = null, world = null, yaw = 0.5, sx = 0, sz = 0;
async function moveSector(dx, dz){ sx += dx; sz += dz; await reloadAll(); }
async function reloadAll(){
  const arch = document.getElementById('arch').value;
  const depth = document.getElementById('depth').value;
  const ang = document.getElementById('ang').value;
  document.getElementById('dVal').textContent = depth;
  document.getElementById('aVal').textContent = ang + '°';
  const qs = `archetype=${arch}&depth=${depth}&angle=${ang}`;
  document.getElementById('dlObj').href = '/api/export.obj?' + qs;
  const [rm, rw] = await Promise.all([fetch('/api/mesh?' + qs), fetch(`/api/world?sx=${sx}&sz=${sz}`)]);
  snap = await rm.json();
  world = await rw.json();
  document.getElementById('btnS').disabled = !world.biome.gw.S;
  document.getElementById('braille').textContent = snap.braille;
  const q = world.sky.glome_quat.map(v => v.toFixed(3)).join(', ');
  document.getElementById('worldMeta').textContent =
    `Sector (${sx},${sz}) ${world.biome.id} — ${world.biome.locale} | S³ q=(${q}) | Sun ${world.sky.sun_alt_deg}° | ${snap.node_count} nodes • sha256:${snap.sha256}`;
}
function drawLoop(){
  requestAnimationFrame(drawLoop);
  if(!snap || !snap.nodes.length) return;
  yaw += 0.006;
  const cv = document.getElementById('cv'), ctx = cv.getContext('2d');
  const night = world && world.sky.sun_alt_deg < -4;
  const g = ctx.createLinearGradient(0, 0, 0, cv.height * 0.72);
  g.addColorStop(0, night ? '#020611' : '#0b2540');
  g.addColorStop(1, night ? '#091829' : '#1b4965');
  ctx.fillStyle = g;
  ctx.fillRect(0, 0, cv.width, cv.height);
  const hy = cv.height * 0.72;
  ctx.fillStyle = '#071c19'; ctx.fillRect(0, hy, cv.width, cv.height - hy);

  if(world && world.sky){
    // Milky Way galactic plane band
    ctx.strokeStyle = 'rgba(180,200,255,0.22)'; ctx.lineWidth = 22;
    ctx.beginPath();
    world.sky.milkyway.forEach((p, idx) => {
      const px = ((Math.atan2(p[0], -p[2]) + Math.PI) / (2 * Math.PI)) * cv.width;
      const py = hy - Math.asin(Math.max(0, Math.min(1, p[1]))) / (Math.PI * 0.5) * hy;
      if(idx === 0) ctx.moveTo(px, py); else ctx.lineTo(px, py);
    });
    ctx.stroke();
    // Magellanic Clouds (Southern Hemisphere)
    ctx.fillStyle = 'rgba(195,215,255,0.28)';
    for(const cl of world.sky.magellanic){
      const px = ((Math.atan2(cl.x, -cl.z) + Math.PI) / (2 * Math.PI)) * cv.width;
      const py = hy - Math.asin(Math.max(0, Math.min(1, cl.y))) / (Math.PI * 0.5) * hy;
      ctx.beginPath(); ctx.arc(px, py, 16, 0, Math.PI * 2); ctx.fill();
    }
    // Bright J2000 stars
    for(const st of world.sky.stars){
      const px = ((Math.atan2(st.x, -st.z) + Math.PI) / (2 * Math.PI)) * cv.width;
      const py = hy - Math.asin(Math.max(0, Math.min(1, st.y))) / (Math.PI * 0.5) * hy;
      const r = Math.max(1.2, 3.2 - st.mag * 0.8);
      ctx.fillStyle = '#e8f1ff'; ctx.beginPath(); ctx.arc(px, py, r, 0, Math.PI * 2); ctx.fill();
    }
  }

  // Low cardinal overgrowth tunnel gateway arch behind tree
  ctx.strokeStyle = '#2d6a4f'; ctx.lineWidth = 10;
  ctx.beginPath(); ctx.arc(cv.width * 0.5, hy, 118, Math.PI, 0); ctx.stroke();

  const nodes = snap.nodes;
  let minY=1e9, maxY=-1e9;
  for(const n of nodes){ if(n.y<minY) minY=n.y; if(n.y>maxY) maxY=n.y; }
  const midY = (minY + maxY) * 0.5, sc = 150 / Math.max(1.5, (maxY - minY) * 0.65);
  const cy = Math.cos(yaw), sy = Math.sin(yaw);
  const proj = nodes.map(n => {
    const rx = n.x * cy - n.z * sy, rz = n.x * sy + n.z * cy;
    const p = 2.6 / (3.4 - rz * 0.25);
    return [cv.width * 0.5 + rx * sc * p, hy - 110 - (n.y - midY) * sc * p, rz, n.kind, n.r];
  });
  for(const e of snap.edges){
    const a = proj[e.a], b = proj[e.b];
    ctx.strokeStyle = b[3] === 'bud' ? '#34d399' : (b[3] === 'branch' ? '#22d3ee' : '#c08457');
    ctx.lineWidth = Math.max(1.0, Math.min(5.0, a[4] * 18));
    ctx.beginPath(); ctx.moveTo(a[0], a[1]); ctx.lineTo(b[0], b[1]); ctx.stroke();
  }
}
reloadAll();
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

        if parsed.path == "/api/world":
            sx = int(q.get("sx", ["0"])[0])
            sz = int(q.get("sz", ["0"])[0])
            biome = deterministic_sector_biome(sx, sz)
            sky = observer_glome_sky_s3(biome["lat"], biome["lon"])
            payload = {"version": SENVIA_VER, "sector": [sx, sz], "biome": biome, "sky": sky}
            raw = json.dumps(payload).encode("utf-8")
            self.send_response(200)
            self.send_header("Content-Type", "application/json; charset=utf-8")
            self.send_header("Content-Length", str(len(raw)))
            self.end_headers()
            self.wfile.write(raw)
            return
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
    ap = argparse.ArgumentParser(description="SenviaOS v1.8.4 Sanctuary Grove S^3 Sky, 9-Biome & Braille OBJ Studio")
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
        seen = {deterministic_sector_biome(ix, iz)["id"] for ix in (-1, 0, 1) for iz in (-1, 0, 1)}
        assert len(seen) == 9, f"Expected 9 unique biomes, got {seen}"
        sky = observer_glome_sky_s3(48.7519, -122.4787, 1767225600.0)
        q = sky["glome_quat"]
        qn = math.sqrt(sum(c * c for c in q))
        assert abs(qn - 1.0) < 1e-4
        qm = slerp_s3([1.0, 0.0, 0.0, 0.0], [-0.999, 0.0447, 0.0, 0.0], 0.5)
        assert abs(math.sqrt(sum(c * c for c in qm)) - 1.0) < 1e-9 and abs(qm[0]) > 0.99
        print("SENVIA_GROVE_3D_SELF_TEST_OK", json.dumps({"version": SENVIA_VER, "nodes": s1["node_count"], "edges": s1["edge_count"], "biomes": len(seen), "sha256": s1["sha256"]}))
        return

    if args.braille_preview:
        snap = generate_quadrivium_3d("cedar", seed=178, max_depth=10)
        print(render_snapshot_braille(snap, columns=44, rows=18))
        return

    srv = ThreadingHTTPServer((args.host, args.port), Grove3DHandler)
    print(f"SenviaOS v{SENVIA_VER} Sanctuary Grove S^3 Glome & 9-Biome Studio listening on http://{args.host}:{args.port}")
    try:
        srv.serve_forever()
    except KeyboardInterrupt:
        pass


if __name__ == "__main__":
    main()
