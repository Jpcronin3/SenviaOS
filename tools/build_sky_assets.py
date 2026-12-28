#!/usr/bin/env python3
"""
Bake the open sky datasets used by SenviaOS' real-time sky renderer into compact binary Android assets.

Inputs (downloaded once from d3-celestial, BSD-3-Clause, (c) 2015 Olaf Frohn; star data derived from the
Hipparcos catalogue (ESA), Milky Way outlines and constellation lines by the d3-celestial project):
    stars.6.json              5,044 stars to magnitude 6.0   (RA/Dec J2000 in degrees, mag, B-V)
    starnames.json            designations / proper names (for the brightest stars)
    constellations.lines.json constellation stick figures (RA/Dec J2000 polylines)
    starmap_2020_4k.exr       NASA SVS Deep Star Maps 2020 (Gaia DR2 + Hipparcos + Tycho-2), public domain,
                              https://svs.gsfc.nasa.gov/4851/  (needs: pip install OpenEXR numpy pillow)

Outputs (written to app/src/main/assets/sky/):
    stars.bin          "SKYS" | u32 count | count x { f32 raDeg, f32 decDeg, f32 mag, f32 bv }   (little-endian)
    names.tsv          raDeg<TAB>decDeg<TAB>mag<TAB>name   (stars brighter than magnitude 2.6 with a proper name)
    lines.bin          "SKYL" | u32 segmentCount | segmentCount x { f32 ra0, f32 dec0, f32 ra1, f32 dec1 }
    milkyway.jpg       RGB equirectangular diffuse Milky Way, u = 0.5 - RA/360 (wrapped), v = (90 - Dec) / 180
    ATTRIBUTION        short note appended to ASSETS_ATTRIBUTION.md by the caller

Usage:  python3 tools/build_sky_assets.py <input_dir> <output_dir> [--mw-width 4096]
"""
import json
import math
import struct
import sys
from pathlib import Path

import numpy as np
from PIL import Image, ImageDraw, ImageFilter


def load(path):
    with open(path, "r", encoding="utf-8") as f:
        return json.load(f)


def ra360(lon):
    return lon % 360.0


def write_stars(stars_json, names_json, out_dir):
    feats = stars_json["features"]
    recs = []
    for f in feats:
        lon, lat = f["geometry"]["coordinates"]
        mag = float(f["properties"]["mag"])
        bv_raw = f["properties"].get("bv", "")
        try:
            bv = float(bv_raw)
        except (TypeError, ValueError):
            bv = 0.6
        recs.append((ra360(lon), lat, mag, bv, f["id"]))
    recs.sort(key=lambda r: r[2])  # brightest first
    with open(out_dir / "stars.bin", "wb") as fh:
        fh.write(b"SKYS")
        fh.write(struct.pack("<I", len(recs)))
        for ra, dec, mag, bv, _ in recs:
            fh.write(struct.pack("<ffff", ra, dec, mag, bv))
    named = []
    for ra, dec, mag, bv, sid in recs:
        if mag > 2.6:
            continue
        info = names_json.get(str(sid)) or {}
        nm = (info.get("name") or "").strip()
        if not nm:
            continue
        named.append((ra, dec, mag, nm))
    with open(out_dir / "names.tsv", "w", encoding="utf-8") as fh:
        for ra, dec, mag, nm in named:
            fh.write(f"{ra:.4f}\t{dec:.4f}\t{mag:.2f}\t{nm}\n")
    return len(recs), len(named)


def write_lines(lines_json, out_dir):
    segs = []
    for f in lines_json["features"]:
        geom = f["geometry"]
        parts = geom["coordinates"] if geom["type"] == "MultiLineString" else [geom["coordinates"]]
        for pl in parts:
            for a, b in zip(pl[:-1], pl[1:]):
                segs.append((ra360(a[0]), a[1], ra360(b[0]), b[1]))
    with open(out_dir / "lines.bin", "wb") as fh:
        fh.write(b"SKYL")
        fh.write(struct.pack("<I", len(segs)))
        for s in segs:
            fh.write(struct.pack("<ffff", *s))
    return len(segs)


def bake_milky_way(exr_path, out_dir, width):
    """Diffuse Milky Way from NASA SVS "Deep Star Maps 2020" (4096x2048 EXR, celestial coordinates).

    Point sources are suppressed (the catalogue stars are drawn separately at runtime) so only the diffuse
    glow and dust lanes remain. Output is an RGB JPEG, equirectangular: u = 0.5 - RA/360 (wrapped), v = (90 - Dec)/180.
    """
    import OpenEXR  # pip install OpenEXR
    f = OpenEXR.File(str(exr_path))
    a = np.nan_to_num(np.asarray(f.channels()["RGB"].pixels, dtype=np.float32), nan=0.0, posinf=0.0, neginf=0.0)
    h, w = a.shape[:2]
    f2 = max(1, w // width)
    d = a.reshape(h // f2, f2, w // f2, f2, 3).mean(axis=(1, 3))
    m = d.copy()
    for ax in (0, 1):  # 5x5 separable minimum filter removes stars (sub-5px sources)
        k = 5
        pad = k // 2
        mp = np.pad(m, [(pad, pad) if i == ax else (0, 0) for i in range(3)], mode="edge")
        n = m.shape[ax]
        take = lambda s0: np.take(mp, range(s0, s0 + n), axis=ax)
        mm = take(0)
        for s0 in range(1, k):
            mm = np.minimum(mm, take(s0))
        m = mm
    lum = 0.2126 * m[..., 0] + 0.7152 * m[..., 1] + 0.0722 * m[..., 2]
    peak = np.percentile(lum, 99.95) + 1e-6
    x = m / peak
    x = x / (1.0 + 0.8 * x)           # soft shoulder so the bulge does not clip
    x = x / (1.0 / 1.8)               # re-normalise: shoulder maps 1.0 -> 0.5556
    gray = (0.2126 * x[..., 0] + 0.7152 * x[..., 1] + 0.0722 * x[..., 2])[..., None]
    x = gray + (x - gray) * 0.60       # natural-looking, slightly desaturated colour
    x = np.power(np.clip(x, 0.0, 1.0), 0.90)
    img = Image.fromarray((x * 255.0 + 0.5).astype(np.uint8), "RGB").filter(ImageFilter.GaussianBlur(1.2))
    img.save(out_dir / "milkyway.jpg", quality=90, optimize=True)
    return img.size


def main():
    if len(sys.argv) < 3:
        print(__doc__)
        return 1
    in_dir = Path(sys.argv[1])
    out_dir = Path(sys.argv[2])
    width = 2048
    if "--mw-width" in sys.argv:
        width = int(sys.argv[sys.argv.index("--mw-width") + 1])
    out_dir.mkdir(parents=True, exist_ok=True)
    n, nn = write_stars(load(in_dir / "stars.6.json"), load(in_dir / "starnames.json"), out_dir)
    ns = write_lines(load(in_dir / "constellations.lines.json"), out_dir)
    w, h = bake_milky_way(in_dir / "starmap_2020_4k.exr", out_dir, width)
    print(f"stars={n} named={nn} line_segments={ns} milkyway={w}x{h}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
