#!/usr/bin/env python3
"""
SenviaOS Living Canopy & Cognitive Core Multi-Resolution Boot Animation Generator
=================================================================================
Supports both:
  - 720 x 1612 @ 24 FPS (HD+ / NUU X7)
  - 1220 x 2712 @ 24 FPS (Super HD 1.5K pOLED / Motorola Moto G Stylus 2025)
  - Any custom portrait WxH resolution with proportional stroke & typography scaling!

Produces an AOSP-compliant, 4-byte zipaligned, uncompressed (`ZIP_STORED`) `bootanimation.zip`
with 24-bit RGB PNG frames across `part0` (Awakening), `part1` (Seamless 2*pi Loop), and `part2` (Ready Handoff).
"""

import argparse
import io
import math
import site
import struct
import sys
import time
import zlib
from pathlib import Path

_user_site = site.getusersitepackages()
if isinstance(_user_site, str) and _user_site not in sys.path:
    sys.path.append(_user_site)

import numpy as np
from PIL import Image, ImageDraw, ImageFilter, ImageFont


# Canonical SenviaOS Palette
BG_ABYSS = (3, 11, 14)          # #030B0E
PRIMARY_CYAN = (99, 213, 216)   # #63D5D8
BORDER_TEAL = (34, 92, 102)     # #225C66
ACCENT_GOLD = (217, 197, 152)   # #D9C598
SPARK_CREAM = (247, 235, 210)   # #F7EBD2
TEXT_ICE = (232, 248, 248)      # #E8F8F8
MUTED_SLATE = (108, 148, 154)   # #6C949A

VINE_BARK = (26, 78, 48)        # deep woodland stem
VINE_EMERALD = (94, 224, 142)   # #5EE08E Living Canopy emerald
LEAF_MID = (52, 154, 96)        # veined leaf fill
LEAF_DEEP = (34, 108, 66)       # lower fern/foliage shade
REED_STEM = (72, 118, 84)       # swaying reed stalk
REED_PLUME = (199, 166, 123)    # #C7A67B After Dusk golden seed plume
NORTH_CORAL = (239, 92, 96)     # compass North needle

FLOWER_COLORS = [
    ((244, 143, 177), (255, 224, 130)),  # Wildrose pink + pollen gold
    ((236, 250, 240), (227, 220, 140)),  # Forest jasmine white + sunlit center
    ((227, 220, 140), (245, 158, 11)),   # Sunlit nectar gold + amber core
    ((186, 158, 226), (247, 235, 210)),  # Twilight violet + cream core
]


FONT_TITLE = None
FONT_SUB = None
FONT_HUD = None
FONT_SMALL = None
SCALE_FACTOR = 1.0


def sw(base_px: float) -> int:
    """Resolution-proportional stroke width helper (1.0x at 720w, 1.694x at 1220w)."""
    return max(1, int(round(base_px * SCALE_FACTOR)))


def load_font(candidates, size: int):
    for p in candidates:
        fp = Path(p)
        if fp.is_file():
            try:
                return ImageFont.truetype(str(fp), size=size)
            except Exception:
                pass
    return ImageFont.load_default()


def init_fonts(scale: float = 1.0):
    global FONT_TITLE, FONT_SUB, FONT_HUD, FONT_SMALL, SCALE_FACTOR
    SCALE_FACTOR = scale
    sans_bold = [
        "/usr/share/fonts/truetype/noto/NotoSans-Bold.ttf",
        "/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf",
        "/System/Library/Fonts/Supplemental/Arial Bold.ttf",
        "/System/Library/Fonts/Helvetica.ttc",
    ]
    mono_bold = [
        "/usr/share/fonts/truetype/dejavu/DejaVuSansMono-Bold.ttf",
        "/usr/share/fonts/truetype/noto/NotoSans-Bold.ttf",
        "/System/Library/Fonts/Menlo.ttc",
        "/System/Library/Fonts/Supplemental/Courier New Bold.ttf",
    ]
    mono_reg = [
        "/usr/share/fonts/truetype/dejavu/DejaVuSansMono.ttf",
        "/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf",
        "/System/Library/Fonts/Menlo.ttc",
    ]
    FONT_TITLE = load_font(sans_bold, max(16, round(46 * scale)))
    FONT_SUB = load_font(mono_bold, max(10, round(15 * scale)))
    FONT_HUD = load_font(mono_bold, max(9, round(13 * scale)))
    FONT_SMALL = load_font(mono_reg, max(8, round(11 * scale)))


def lerp(a: float, b: float, t: float) -> float:
    return a + (b - a) * t


def clamp01(x: float) -> float:
    return 0.0 if x < 0.0 else (1.0 if x > 1.0 else x)


def smoothstep(edge0: float, edge1: float, x: float) -> float:
    if edge1 <= edge0:
        return 1.0 if x >= edge0 else 0.0
    t = clamp01((x - edge0) / (edge1 - edge0))
    return t * t * (3.0 - 2.0 * t)


def mix_rgb(c1, c2, t: float):
    t = clamp01(t)
    return (
        int(round(c1[0] + (c2[0] - c1[0]) * t)),
        int(round(c1[1] + (c2[1] - c1[1]) * t)),
        int(round(c1[2] + (c2[2] - c1[2]) * t)),
    )


def rgba(rgb, alpha: float):
    return (rgb[0], rgb[1], rgb[2], int(round(clamp01(alpha) * 255)))


def catmull_rom_chain(pts, samples_per_seg: int = 16):
    if len(pts) < 2:
        return list(pts)
    ext = [pts[0]] + list(pts) + [pts[-1]]
    out = []
    for i in range(1, len(ext) - 2):
        p0, p1, p2, p3 = ext[i - 1], ext[i], ext[i + 1], ext[i + 2]
        for s in range(samples_per_seg):
            t = s / float(samples_per_seg)
            t2 = t * t
            t3 = t2 * t
            x = 0.5 * (
                (2.0 * p1[0])
                + (-p0[0] + p2[0]) * t
                + (2.0 * p0[0] - 5.0 * p1[0] + 4.0 * p2[0] - p3[0]) * t2
                + (-p0[0] + 3.0 * p1[0] - 3.0 * p2[0] + p3[0]) * t3
            )
            y = 0.5 * (
                (2.0 * p1[1])
                + (-p0[1] + p2[1]) * t
                + (2.0 * p0[1] - 5.0 * p1[1] + 4.0 * p2[1] - p3[1]) * t2
                + (-p0[1] + 3.0 * p1[1] - 3.0 * p2[1] + p3[1]) * t3
            )
            out.append((x, y))
    out.append(pts[-1])
    return out


def build_static_backdrop(w: int, h: int) -> Image.Image:
    """Vectorized NumPy deep abyssal gradient & subtle tactical scan-grid backdrop (<0.1s at 1.5K!)."""
    yy, xx = np.mgrid[0:h, 0:w].astype(np.float32)
    yn = yy / max(1.0, float(h - 1))
    floor_glow = np.maximum(0.0, (yn - 0.74) / 0.26) ** 1.6

    cx, cy = w * 0.5, h * 0.305
    max_r = math.hypot(w * 0.60, h * 0.46)
    dist = np.hypot(xx - cx, (yy - cy) * 0.82) / max_r
    core_v = np.maximum(0.0, 1.0 - dist) ** 2.2

    edge_x = np.abs(xx - w * 0.5) / (w * 0.5)
    canopy_edge = np.maximum(0.0, (edge_x - 0.64) / 0.36) ** 1.5

    r = np.clip(np.round(BG_ABYSS[0] + core_v * 7.0 + canopy_edge * 3.0 + floor_glow * 3.0), 0, 255).astype(np.uint8)
    g = np.clip(np.round(BG_ABYSS[1] + core_v * 23.0 + canopy_edge * 14.0 + floor_glow * 15.0), 0, 255).astype(np.uint8)
    b = np.clip(np.round(BG_ABYSS[2] + core_v * 28.0 + canopy_edge * 8.0 + floor_glow * 10.0), 0, 255).astype(np.uint8)
    img = Image.fromarray(np.dstack([r, g, b]), mode="RGB")

    ov = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    d = ImageDraw.Draw(ov)
    step = max(28, int(round(w / 18.0)))
    lw = sw(1.0)
    for gx in range(step, w, step):
        d.line([(gx, 0), (gx, h)], fill=(22, 64, 72, 12), width=lw)
    for gy in range(step, h, step):
        d.line([(0, gy), (w, gy)], fill=(22, 64, 72, 12), width=lw)
    return Image.alpha_composite(img.convert("RGBA"), ov).convert("RGB")


def draw_leaf(draw: ImageDraw.ImageDraw, x: float, y: float, angle_rad: float, length: float, alpha: float, shade=LEAF_MID):
    if length < 2.0 or alpha <= 0.02:
        return
    ca, sa = math.cos(angle_rad), math.sin(angle_rad)
    pa, psa = -sa, ca
    w_leaf = length * 0.38
    tip = (x + ca * length, y + sa * length)
    mid1 = (x + ca * (length * 0.38) + pa * w_leaf, y + sa * (length * 0.38) + psa * w_leaf)
    mid2 = (x + ca * (length * 0.72) + pa * (w_leaf * 0.62), y + sa * (length * 0.72) + psa * (w_leaf * 0.62))
    mid3 = (x + ca * (length * 0.72) - pa * (w_leaf * 0.62), y + sa * (length * 0.72) - psa * (w_leaf * 0.62))
    mid4 = (x + ca * (length * 0.38) - pa * w_leaf, y + sa * (length * 0.38) - psa * w_leaf)
    poly = [(x, y), mid1, mid2, tip, mid3, mid4]
    draw.polygon(poly, fill=rgba(shade, alpha * 0.80), outline=rgba(VINE_EMERALD, alpha * 0.92))
    vein_end = (x + ca * (length * 0.84), y + sa * (length * 0.84))
    draw.line([(x, y), vein_end], fill=rgba(VINE_EMERALD, alpha * 0.85), width=sw(1.0))


def draw_trifoliate_spray(draw: ImageDraw.ImageDraw, x: float, y: float, base_ang: float, size: float, alpha: float):
    if size < 2.5 or alpha <= 0.02:
        return
    draw_leaf(draw, x, y, base_ang, size, alpha, LEAF_MID)
    draw_leaf(draw, x, y, base_ang + 0.56, size * 0.74, alpha * 0.90, LEAF_DEEP)
    draw_leaf(draw, x, y, base_ang - 0.56, size * 0.74, alpha * 0.90, LEAF_DEEP)


def draw_spiral_tendril(draw: ImageDraw.ImageDraw, x: float, y: float, start_ang: float, scale: float, spin_sign: int, alpha: float):
    if scale < 2.0 or alpha <= 0.03:
        return
    pts = []
    cx, cy = x, y
    ang = start_ang
    step = scale * 0.22
    for i in range(14):
        pts.append((cx, cy))
        ang += spin_sign * (0.22 + i * 0.045)
        r_step = step * (1.0 - i / 16.5)
        cx += math.cos(ang) * r_step
        cy += math.sin(ang) * r_step
    if len(pts) >= 2:
        draw.line(pts, fill=rgba(VINE_EMERALD, alpha * 0.76), width=sw(1.1))


def draw_fern_frond(draw: ImageDraw.ImageDraw, x: float, y: float, base_ang: float, length: float, sway: float, alpha: float):
    if length < 6.0 or alpha <= 0.02:
        return
    spine = []
    for i in range(9):
        f = i / 8.0
        ang = base_ang + sway * f * 0.45
        sx = x + math.cos(ang) * (length * f)
        sy = y + math.sin(ang) * (length * f)
        spine.append((sx, sy, ang, f))
    draw.line([(p[0], p[1]) for p in spine], fill=rgba(VINE_BARK, alpha * 0.85), width=sw(2.0))
    for sx, sy, ang, f in spine[1:-1]:
        pinna_len = length * 0.26 * (1.0 - 0.65 * f)
        draw_leaf(draw, sx, sy, ang + 1.05, pinna_len, alpha * 0.82, LEAF_DEEP)
        draw_leaf(draw, sx, sy, ang - 1.05, pinna_len, alpha * 0.82, LEAF_DEEP)


def draw_wildflower_cluster(draw: ImageDraw.ImageDraw, x: float, y: float, radius: float, seed_idx: int, sway: float, alpha: float):
    if radius < 1.2 or alpha <= 0.02:
        return

    def single_bloom(bx: float, by: float, br: float, p_idx: int, rot: float):
        petal_rgb, core_rgb = FLOWER_COLORS[p_idx % len(FLOWER_COLORS)]
        petals = 5 if (p_idx % 2 == 0) else 6
        for p in range(petals):
            ang = rot + (2.0 * math.pi * p) / petals
            px = bx + math.cos(ang) * (br * 0.84)
            py = by + math.sin(ang) * (br * 0.84)
            pr = br * 0.56
            draw.ellipse([px - pr, py - pr, px + pr, py + pr], fill=rgba(petal_rgb, alpha * 0.94))
        cr = br * 0.42
        draw.ellipse([bx - cr, by - cr, bx + cr, by + cr], fill=rgba(core_rgb, alpha))

    single_bloom(x, y, radius, seed_idx, seed_idx * 0.7 + sway)
    if seed_idx % 2 == 0:
        off_a = seed_idx * 1.9 + 0.6
        single_bloom(
            x + math.cos(off_a) * (radius * 2.1),
            y + math.sin(off_a) * (radius * 2.1),
            radius * 0.68,
            seed_idx + 1,
            seed_idx * 1.3 - sway,
        )
    bud_a = seed_idx * 2.4 - 0.8
    bx = x + math.cos(bud_a) * (radius * 2.3)
    by = y + math.sin(bud_a) * (radius * 2.3)
    br = radius * 0.38
    petal_rgb, _ = FLOWER_COLORS[(seed_idx + 2) % len(FLOWER_COLORS)]
    draw.ellipse([bx - br, by - br, bx + br, by + br], fill=rgba(petal_rgb, alpha * 0.85))


def draw_vine_system(draw: ImageDraw.ImageDraw, w: int, h: int, growth: float, loop_phase: float):
    if growth <= 0.01:
        return

    breeze2 = math.cos(loop_phase)
    s_w = w / 720.0

    left_pts = [
        (w * 0.032, h * 0.965),
        (w * 0.058, h * 0.81),
        (w * 0.025, h * 0.64),
        (w * 0.060, h * 0.47),
        (w * 0.027, h * 0.30),
        (w * 0.064, h * 0.13),
        (w * 0.180, h * 0.048),
        (w * 0.515, h * 0.038),
    ]
    right_pts = [
        (w * 0.968, h * 0.965),
        (w * 0.942, h * 0.81),
        (w * 0.975, h * 0.64),
        (w * 0.940, h * 0.47),
        (w * 0.973, h * 0.30),
        (w * 0.936, h * 0.13),
        (w * 0.820, h * 0.048),
        (w * 0.485, h * 0.038),
    ]
    upper_arch = [
        (w * 0.052, h * 0.542),
        (w * 0.25, h * 0.528),
        (w * 0.50, h * 0.538),
        (w * 0.75, h * 0.528),
        (w * 0.948, h * 0.542),
    ]
    lower_arch = [
        (w * 0.044, h * 0.688),
        (w * 0.28, h * 0.698),
        (w * 0.50, h * 0.686),
        (w * 0.72, h * 0.698),
        (w * 0.956, h * 0.688),
    ]

    chains = [
        (left_pts, 4.4 * s_w, 1),
        (right_pts, 4.4 * s_w, -1),
        (upper_arch, 2.6 * s_w, 1),
        (lower_arch, 2.6 * s_w, -1),
    ]

    for c_i, (pts, base_thick, side_sign) in enumerate(chains):
        curve = catmull_rom_chain(pts, samples_per_seg=15)
        vis_n = max(2, int(round(len(curve) * clamp01(growth))))
        sub = curve[:vis_n]
        for i in range(len(sub) - 1):
            frac = i / float(max(1, len(curve) - 1))
            thick = max(1, int(round(base_thick * (1.0 - 0.38 * frac))))
            col = mix_rgb(VINE_BARK, VINE_EMERALD, 0.26 + 0.50 * frac)
            draw.line([sub[i], sub[i + 1]], fill=rgba(col, 0.90), width=thick)

        for idx in range(3, vis_n - 2, 5):
            px, py = sub[idx]
            nx, ny = sub[min(vis_n - 1, idx + 1)]
            tang = math.atan2(ny - py, nx - px)
            sway = 0.11 * math.sin(loop_phase + idx * 0.45 + c_i)
            leaf_ang = tang + side_sign * (0.82 + sway)
            leaf_scale = smoothstep(0.0, 0.22, growth - (idx / float(len(curve))) * 0.72)
            if idx % 10 == 3:
                draw_trifoliate_spray(draw, px, py, leaf_ang, w * 0.031 * leaf_scale, 0.88 * leaf_scale)
            else:
                draw_leaf(draw, px, py, leaf_ang, w * 0.028 * leaf_scale, 0.84 * leaf_scale)
            if idx % 15 == 8:
                draw_leaf(draw, px, py, tang - side_sign * (0.76 - sway), w * 0.023 * leaf_scale, 0.76 * leaf_scale)
                draw_spiral_tendril(draw, px, py, tang + side_sign * 0.55, w * 0.026 * leaf_scale, side_sign, leaf_scale)
            if idx in (13, 28, 43, 58, 73, 88) and leaf_scale > 0.35:
                fx = px + math.cos(leaf_ang) * (w * 0.015)
                fy = py + math.sin(leaf_ang) * (w * 0.015)
                draw_wildflower_cluster(draw, fx, fy, w * 0.0096 * leaf_scale, idx + c_i * 3, sway, leaf_scale)

    reed_growth = smoothstep(0.16, 0.85, growth)
    if reed_growth > 0.02:
        fern_sway = 0.10 * math.sin(loop_phase)
        draw_fern_frond(draw, w * 0.036, h * 0.965, math.radians(-64), w * 0.13 * reed_growth, fern_sway, reed_growth)
        draw_fern_frond(draw, w * 0.048, h * 0.972, math.radians(-46), w * 0.10 * reed_growth, fern_sway, reed_growth * 0.85)
        draw_fern_frond(draw, w * 0.964, h * 0.965, math.radians(-116), w * 0.13 * reed_growth, -fern_sway, reed_growth)
        draw_fern_frond(draw, w * 0.952, h * 0.972, math.radians(-134), w * 0.10 * reed_growth, -fern_sway, reed_growth * 0.85)

        reed_anchors = [
            (w * 0.082, h * 0.968, 96, 0.12),
            (w * 0.112, h * 0.970, 118, 0.07),
            (w * 0.142, h * 0.972, 86, 0.15),
            (w * 0.168, h * 0.974, 72, 0.18),
            (w * 0.832, h * 0.974, 74, -0.18),
            (w * 0.858, h * 0.972, 88, -0.14),
            (w * 0.888, h * 0.970, 120, -0.08),
            (w * 0.918, h * 0.968, 96, -0.12),
        ]
        for r_idx, (rx, ry, rh_px, lean) in enumerate(reed_anchors):
            rh = rh_px * (h / 1612.0) * reed_growth
            sway_px = (5.5 * math.sin(loop_phase + r_idx * 0.8) + 2.0 * breeze2) * s_w
            tip_x = rx + lean * rh + sway_px
            tip_y = ry - rh
            mid_x = rx + (lean * rh + sway_px) * 0.42
            mid_y = ry - rh * 0.52
            stalk = catmull_rom_chain([(rx, ry), (mid_x, mid_y), (tip_x, tip_y)], samples_per_seg=8)
            draw.line(stalk, fill=rgba(REED_STEM, 0.84 * reed_growth), width=sw(2.0))
            plume_ang = math.atan2(tip_y - mid_y, tip_x - mid_x)
            for s_i in range(5):
                frac = s_i / 4.0
                px = tip_x - math.cos(plume_ang) * (17.0 * frac * (h / 1612.0))
                py = tip_y - math.sin(plume_ang) * (17.0 * frac * (h / 1612.0))
                pr = (3.5 - 1.6 * abs(frac - 0.4)) * s_w * reed_growth
                draw.ellipse([px - pr, py - pr, px + pr, py + pr], fill=rgba(REED_PLUME, 0.90 * reed_growth))


def draw_ai_bird(draw: ImageDraw.ImageDraw, x: float, y: float, heading_rad: float, wing_flap: float, scale: float, alpha: float):
    if alpha <= 0.02 or scale <= 0.05:
        return
    ca, sa = math.cos(heading_rad), math.sin(heading_rad)
    pa, psa = -sa, ca

    def pt(fwd: float, lat: float):
        return (x + (ca * fwd + pa * lat) * scale, y + (sa * fwd + psa * lat) * scale)

    body = [pt(13, 0), pt(3, 3.6), pt(-10, 1.8), pt(-16, 4.2), pt(-13, 0), pt(-16, -4.2), pt(-10, -1.8), pt(3, -3.6)]
    wing_span = 15.5
    wing_sweep = -4.5 + 5.5 * wing_flap
    wing_lift = wing_span * (0.42 + 0.58 * abs(wing_flap))
    left_wing = [pt(4, -2.2), pt(wing_sweep, -wing_lift), pt(-5, -wing_lift * 0.52), pt(-3, -2.0)]
    right_wing = [pt(4, 2.2), pt(wing_sweep, wing_lift), pt(-5, wing_lift * 0.52), pt(-3, 2.0)]

    draw.polygon(left_wing, fill=rgba(PRIMARY_CYAN, alpha * 0.70), outline=rgba(VINE_EMERALD, alpha * 0.92))
    draw.polygon(right_wing, fill=rgba(PRIMARY_CYAN, alpha * 0.70), outline=rgba(VINE_EMERALD, alpha * 0.92))
    draw.polygon(body, fill=rgba(TEXT_ICE, alpha * 0.94), outline=rgba(PRIMARY_CYAN, alpha))
    beak = [pt(13, 0), pt(17.5, 0), pt(12.5, 1.6)]
    draw.polygon(beak, fill=rgba(ACCENT_GOLD, alpha))


def draw_hex_cognitive_core(
    base_rgba: Image.Image,
    w: int,
    h: int,
    core_ignite: float,
    loop_phase: float,
    lock_flash: float,
):
    cx, cy = w * 0.5, h * 0.300
    r_outer = w * 0.192 * (0.72 + 0.28 * smoothstep(0.0, 0.65, core_ignite))
    r_inner = r_outer * 0.66

    glow_layer = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    gd = ImageDraw.Draw(glow_layer)
    breath = 0.5 + 0.5 * math.sin(loop_phase)
    gr = r_outer * (1.26 + 0.08 * breath + 0.14 * lock_flash)
    gd.ellipse(
        [cx - gr, cy - gr, cx + gr, cy + gr],
        fill=rgba(PRIMARY_CYAN, (0.19 + 0.08 * breath + 0.18 * lock_flash) * core_ignite),
    )
    gr2 = r_inner * (0.95 + 0.10 * breath)
    gd.ellipse(
        [cx - gr2, cy - gr2, cx + gr2, cy + gr2],
        fill=rgba(ACCENT_GOLD, (0.25 + 0.10 * breath + 0.20 * lock_flash) * core_ignite),
    )
    glow_layer = glow_layer.filter(ImageFilter.GaussianBlur(radius=max(8, int(w * 0.044))))
    composed = Image.alpha_composite(base_rgba, glow_layer)

    ov = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    d = ImageDraw.Draw(ov)

    if core_ignite <= 0.02:
        return composed

    arc_alpha = smoothstep(0.25, 0.90, core_ignite)
    if arc_alpha > 0.02:
        arc_r = r_outer * 1.24
        bbox = [cx - arc_r, cy - arc_r, cx + arc_r, cy + arc_r]
        d.arc(bbox, start=140, end=220, fill=rgba(BORDER_TEAL, 0.55 * arc_alpha), width=sw(4.0))
        d.arc(bbox, start=-40, end=40, fill=rgba(BORDER_TEAL, 0.55 * arc_alpha), width=sw(4.0))

        rpm_sweep = 56.0 + 18.0 * math.sin(loop_phase) + 6.0 * lock_flash
        d.arc(bbox, start=140, end=140 + rpm_sweep * arc_alpha, fill=rgba(PRIMARY_CYAN, 0.92 * arc_alpha), width=sw(5.0))
        spd_sweep = 54.0 + 16.0 * math.sin(loop_phase - 0.7) + 8.0 * lock_flash
        d.arc(bbox, start=40 - spd_sweep * arc_alpha, end=40, fill=rgba(ACCENT_GOLD, 0.92 * arc_alpha), width=sw(5.0))

        for b_idx in range(16):
            deg = -148.0 + (b_idx / 15.0) * 116.0
            rad = math.radians(deg)
            wave = 0.45 + 0.55 * abs(math.sin(loop_phase * 2.0 + b_idx * 0.48))
            r0 = r_outer * 1.12
            r1 = r0 + (w * 0.018) * wave * arc_alpha
            col = ACCENT_GOLD if b_idx in (6, 7, 8, 9) else PRIMARY_CYAN
            d.line(
                [(cx + math.cos(rad) * r0, cy + math.sin(rad) * r0),
                 (cx + math.cos(rad) * r1, cy + math.sin(rad) * r1)],
                fill=rgba(col, 0.74 * arc_alpha),
                width=sw(2.0),
            )

    rot_offset = -90.0
    outer_hex = []
    inner_hex = []
    for i in range(6):
        rad = math.radians(60.0 * i + rot_offset)
        ox, oy = cx + math.cos(rad) * r_outer, cy + math.sin(rad) * r_outer
        ix, iy = cx + math.cos(rad) * r_inner, cy + math.sin(rad) * r_inner
        outer_hex.append((ox, oy))
        inner_hex.append((ix, iy))
        d.line([(ix, iy), (ox, oy)], fill=rgba(BORDER_TEAL, 0.75 * core_ignite), width=sw(2.0))

    d.polygon(outer_hex, outline=rgba(PRIMARY_CYAN, 0.28 * core_ignite), width=sw(8.0))
    d.polygon(outer_hex, outline=rgba(PRIMARY_CYAN, 0.96 * core_ignite), width=sw(3.2))
    d.polygon(inner_hex, outline=rgba(ACCENT_GOLD, 0.94 * core_ignite), width=sw(2.8))

    # POTOS Heartbeat-Synchronized Algebraic Heart & Dual Kuramoto Phase-Entrainment Rings
    s1 = max(0.0, math.sin(loop_phase)) ** 6
    s2 = 0.28 * (max(0.0, math.sin(loop_phase - 0.85)) ** 8)
    cardiac_pulse = min(1.15, s1 + s2)
    phase_lag = (1.0 - smoothstep(0.0, 1.0, core_ignite)) * 1.45
    user_ring_r = r_outer * (0.50 + 0.055 * (max(0.0, math.sin(loop_phase + phase_lag)) ** 4))
    sys_ring_r = r_outer * (0.40 + 0.075 * cardiac_pulse)
    d.ellipse([cx - user_ring_r, cy - user_ring_r, cx + user_ring_r, cy + user_ring_r], outline=rgba(VINE_EMERALD, 0.72 * core_ignite), width=sw(2.0))
    d.ellipse([cx - sys_ring_r, cy - sys_ring_r, cx + sys_ring_r, cy + sys_ring_r], outline=rgba((255, 107, 138), (0.68 + 0.30 * cardiac_pulse) * core_ignite), width=sw(2.4))

    heart_r = r_outer * (0.20 + 0.048 * cardiac_pulse)
    heart_pts = []
    for k in range(32):
        t_h = (2.0 * math.pi * k) / 32.0
        hx = 16.0 * (math.sin(t_h) ** 3)
        hy = -(13.0 * math.cos(t_h) - 5.0 * math.cos(2.0 * t_h) - 2.0 * math.cos(3.0 * t_h) - math.cos(4.0 * t_h))
        heart_pts.append((cx + (hx / 17.0) * heart_r, cy + (hy / 17.0) * heart_r))
    heart_col = (255, 179, 193) if (lock_flash > 0.25 or cardiac_pulse > 0.65) else (255, 77, 109)
    d.polygon(heart_pts, fill=rgba(heart_col, (0.84 + 0.16 * cardiac_pulse) * core_ignite), outline=rgba(SPARK_CREAM, 0.90 * core_ignite))

    pulse_r = r_outer * (0.28 + 0.045 * cardiac_pulse)
    d.ellipse([cx - pulse_r, cy - pulse_r, cx + pulse_r, cy + pulse_r], outline=rgba(ACCENT_GOLD, 0.68 * core_ignite), width=sw(1.6))

    active_vertex = int(((loop_phase / (2.0 * math.pi)) * 6.0) % 6)
    for i, (vx, vy) in enumerate(outer_hex):
        is_even = (i % 2 == 0)
        v_col = PRIMARY_CYAN if is_even else ACCENT_GOLD
        vr = (7.5 if is_even else 5.5) * (w / 720.0)
        if i == active_vertex:
            hr = vr * 1.85
            d.ellipse([vx - hr, vy - hr, vx + hr, vy + hr], fill=rgba(SPARK_CREAM, 0.36 * core_ignite))
        d.ellipse([vx - vr, vy - vr, vx + vr, vy + vr], fill=rgba(v_col, core_ignite))

    txt_alpha = smoothstep(0.20, 0.80, core_ignite)
    if txt_alpha > 0.02:
        title_y = cy + r_outer + h * 0.042
        d.text((cx, title_y), "Senvia OS", font=FONT_TITLE, fill=rgba(TEXT_ICE, txt_alpha), anchor="mm")
        sub_text = "COGNITIVE CORE • READY" if lock_flash > 0.25 else "LIVING CANOPY • GROVE • SENTIA"
        sub_col = VINE_EMERALD if lock_flash > 0.25 else PRIMARY_CYAN
        d.text((cx, title_y + h * 0.028), sub_text, font=FONT_SUB, fill=rgba(sub_col, txt_alpha), anchor="mm")

    return Image.alpha_composite(composed, ov)


def draw_so3_horizon_cube_and_subsystems(
    draw: ImageDraw.ImageDraw,
    w: int,
    h: int,
    appear: float,
    yaw_rad: float,
    pitch_rad: float,
    roll_rad: float,
    boot_progress: float,
    lock_flash: float,
    loop_phase: float = 0.0,
):
    if appear <= 0.02:
        return

    pills = ["CORE", "SENTIA", "EAR", "GROVE", "GUARD", "VISOR"]
    pill_y = h * 0.614
    gap = w * 0.016
    total_w = w * 0.88
    pw = (total_w - gap * (len(pills) - 1)) / len(pills)
    ph = h * 0.028
    start_x = (w - total_w) * 0.5
    rad_pill = max(6, int(round(8 * (w / 720.0))))

    for idx, lbl in enumerate(pills):
        threshold = idx / float(len(pills))
        lit = boot_progress >= threshold
        shimmer = 0.5 + 0.5 * math.sin(loop_phase * 3.0 - idx * (math.pi / 3.0))
        px0 = start_x + idx * (pw + gap)
        py0 = pill_y - ph * 0.5
        base_stroke = VINE_EMERALD if (lit and lock_flash > 0.2) else (PRIMARY_CYAN if lit else BORDER_TEAL)
        stroke_c = mix_rgb(base_stroke, SPARK_CREAM, 0.45 * shimmer) if lit else BORDER_TEAL
        fill_c = mix_rgb((10, 34, 42), (24, 68, 76), 0.65 * shimmer) if lit else (7, 20, 24)
        draw.rounded_rectangle(
            [px0, py0, px0 + pw, py0 + ph],
            radius=rad_pill,
            fill=rgba(fill_c, (0.82 + 0.16 * shimmer) * appear),
            outline=rgba(stroke_c, (0.70 + 0.30 * shimmer if lit else 0.45) * appear),
            width=sw(2.2 if (lit and shimmer > 0.55) else 1.2),
        )
        draw.text(
            (px0 + pw * 0.5, pill_y),
            lbl,
            font=FONT_SMALL,
            fill=rgba(ACCENT_GOLD if (lit and idx == 5) else (TEXT_ICE if lit else MUTED_SLATE), appear),
            anchor="mm",
        )

    cx, cy = w * 0.5, h * 0.832
    comp_r = w * 0.160

    hex_pts = []
    for i in range(6):
        a = math.radians(60.0 * i - 90.0)
        hex_pts.append((cx + math.cos(a) * (comp_r * 1.18), cy + math.sin(a) * (comp_r * 1.18)))
    draw.polygon(hex_pts, outline=rgba(BORDER_TEAL, 0.38 * appear), width=sw(1.2))

    draw.ellipse(
        [cx - comp_r, cy - comp_r, cx + comp_r, cy + comp_r],
        outline=rgba(PRIMARY_CYAN, 0.72 * appear),
        width=sw(2.0),
    )
    hz_off = math.sin(pitch_rad) * (comp_r * 0.25)
    hz_tilt = math.sin(roll_rad) * (comp_r * 0.22)
    draw.line(
        [(cx - comp_r * 0.84, cy + hz_off - hz_tilt), (cx + comp_r * 0.84, cy + hz_off + hz_tilt)],
        fill=rgba(VINE_EMERALD, 0.82 * appear),
        width=sw(2.0),
    )

    for c_lbl, base_deg in [("N", -90.0), ("E", 0.0), ("S", 90.0), ("W", 180.0)]:
        ang = math.radians(base_deg) + yaw_rad * 0.35
        lx = cx + math.cos(ang) * (comp_r * 1.13)
        ly = cy + math.sin(ang) * (comp_r * 1.13)
        col = NORTH_CORAL if c_lbl == "N" else PRIMARY_CYAN
        draw.text((lx, ly), c_lbl, font=FONT_HUD, fill=rgba(col, 0.92 * appear), anchor="mm")
        if c_lbl == "N":
            nx = cx + math.cos(ang) * (comp_r * 0.76)
            ny = cy + math.sin(ang) * (comp_r * 0.76)
            draw.line([(cx, cy), (nx, ny)], fill=rgba(NORTH_CORAL, 0.92 * appear), width=sw(3.0))
            nr = 4.5 * (w / 720.0)
            draw.ellipse([nx - nr, ny - nr, nx + nr, ny + nr], fill=rgba(NORTH_CORAL, appear))

    cyw, syw = math.cos(yaw_rad), math.sin(yaw_rad)
    cp, sp = math.cos(pitch_rad), math.sin(pitch_rad)
    cr, sr = math.cos(roll_rad), math.sin(roll_rad)

    cube_size = comp_r * 0.44
    verts_3d = [
        (-1, -1, -1), (1, -1, -1), (1, 1, -1), (-1, 1, -1),
        (-1, -1,  1), (1, -1,  1), (1, 1,  1), (-1, 1,  1),
    ]
    proj = []
    for vx, vy, vz in verts_3d:
        x1 = vx * cyw + vz * syw
        z1 = -vx * syw + vz * cyw
        y1 = vy
        y2 = y1 * cp - z1 * sp
        z2 = y1 * sp + z1 * cp
        x2 = x1
        x3 = x2 * cr - y2 * sr
        y3 = x2 * sr + y2 * cr
        persp = 3.4 / (3.4 + z2 * 0.55)
        px = cx + x3 * cube_size * persp
        py = cy + y3 * cube_size * persp
        proj.append((px, py, z2))

    edges = [
        (0, 1), (1, 2), (2, 3), (3, 0),
        (4, 5), (5, 6), (6, 7), (7, 4),
        (0, 4), (1, 5), (2, 6), (3, 7),
    ]
    for a_i, b_i in edges:
        p_a, p_b = proj[a_i], proj[b_i]
        front = (p_a[2] + p_b[2]) * 0.5 < 0.0
        e_col = TEXT_ICE if front else PRIMARY_CYAN
        e_alpha = (0.94 if front else 0.68) * appear
        draw.line([(p_a[0], p_a[1]), (p_b[0], p_b[1])], fill=rgba(e_col, e_alpha), width=sw(3.0 if front else 2.0))

    cap = "SENVIA OS • SYSTEM READY" if lock_flash > 0.25 else "3D HORIZON & COGNITIVE ARCHITECTURE"
    draw.text(
        (cx, cy + comp_r + h * 0.038),
        cap,
        font=FONT_HUD,
        fill=rgba(ACCENT_GOLD if lock_flash > 0.25 else TEXT_ICE, 0.88 * appear),
        anchor="mm",
    )


def render_frame(backdrop_rgb: Image.Image, part_idx: int, frame_idx: int, total_frames: int) -> Image.Image:
    w, h = backdrop_rgb.size
    t_norm = frame_idx / float(max(1, total_frames))

    if part_idx == 0:
        core_ignite = smoothstep(0.02, 0.58, (frame_idx + 1) / float(total_frames))
        vine_growth = smoothstep(0.06, 0.96, (frame_idx + 1) / float(total_frames))
        cube_appear = smoothstep(0.24, 0.92, (frame_idx + 1) / float(total_frames))
        boot_prog = smoothstep(0.14, 0.95, (frame_idx + 1) / float(total_frames))
        loop_phase = 2.0 * math.pi * t_norm
        lock_flash = 0.0
    elif part_idx == 1:
        core_ignite = 1.0
        vine_growth = 1.0
        cube_appear = 1.0
        boot_prog = 1.0
        loop_phase = 2.0 * math.pi * (frame_idx / float(total_frames))
        lock_flash = 0.0
    else:
        core_ignite = 1.0
        vine_growth = 1.0
        cube_appear = 1.0
        boot_prog = 1.0
        loop_phase = 2.0 * math.pi * 0.15 * t_norm
        lock_flash = math.sin(math.pi * clamp01((frame_idx + 1) / float(total_frames)))

    rgba_canvas = draw_hex_cognitive_core(
        backdrop_rgb.convert("RGBA"),
        w=w,
        h=h,
        core_ignite=core_ignite,
        loop_phase=loop_phase,
        lock_flash=lock_flash,
    )

    ov = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    d = ImageDraw.Draw(ov)

    draw_vine_system(d, w, h, growth=vine_growth, loop_phase=loop_phase)

    mote_alpha_base = smoothstep(0.3, 1.0, vine_growth)
    if mote_alpha_base > 0.02:
        mote_seeds = [
            (0.16, 0.22, 1.0), (0.84, 0.20, 2.1), (0.19, 0.46, 3.4),
            (0.82, 0.48, 4.2), (0.15, 0.76, 5.1), (0.86, 0.75, 0.6),
            (0.30, 0.10, 2.7), (0.70, 0.11, 4.9),
        ]
        for mx_f, my_f, m_off in mote_seeds:
            mx = w * mx_f + math.cos(loop_phase + m_off) * (w * 0.018)
            my = h * my_f + math.sin(loop_phase + m_off * 1.3) * (h * 0.012)
            twinkle = (0.35 + 0.65 * (0.5 + 0.5 * math.sin(loop_phase * 2.0 + m_off))) * mote_alpha_base
            mr = 2.6 * (w / 720.0)
            d.ellipse([mx - mr * 2, my - mr * 2, mx + mr * 2, my + mr * 2], fill=rgba(REED_PLUME, twinkle * 0.30))
            d.ellipse([mx - mr, my - mr, mx + mr, my + mr], fill=rgba(SPARK_CREAM, twinkle * 0.90))

    bird_scale = (w / 720.0) * 1.04
    if part_idx == 0:
        b_prog = smoothstep(0.26, 0.98, (frame_idx + 1) / float(total_frames))
        if b_prog > 0.02:
            bx = lerp(w * 0.10, w * 0.78, b_prog)
            by = lerp(h * 0.18, h * 0.125, b_prog) - math.sin(b_prog * math.pi) * (h * 0.032)
            b_hdg = math.atan2(-h * 0.055 - math.cos(b_prog * math.pi) * (h * 0.08), w * 0.68)
            flap = math.sin(frame_idx * 0.95)
            draw_ai_bird(d, bx, by, b_hdg, flap, bird_scale, b_prog)
    else:
        ang1 = loop_phase
        b1x = w * 0.50 + math.cos(ang1) * (w * 0.32)
        b1y = h * 0.122 + math.sin(ang1 * 2.0) * (h * 0.024)
        dx1 = -math.sin(ang1) * (w * 0.32)
        dy1 = 2.0 * math.cos(ang1 * 2.0) * (h * 0.024)
        flap1 = math.sin(loop_phase * 6.0)
        draw_ai_bird(d, b1x, b1y, math.atan2(dy1, dx1), flap1, bird_scale, 0.94)

        b2x = w * 0.855 + math.cos(loop_phase + 1.2) * (w * 0.022)
        b2y = h * 0.495 + math.sin(loop_phase * 2.0 + 0.6) * (h * 0.009)
        flap2 = math.sin(loop_phase * 8.0 + 1.1) * 0.88
        draw_ai_bird(d, b2x, b2y, math.radians(-155.0 + 12.0 * math.sin(loop_phase)), flap2, bird_scale * 0.88, 0.88)

        b3x = w * 0.155 + math.sin(loop_phase) * (w * 0.012)
        b3y = h * 0.892 + math.cos(loop_phase * 2.0) * (h * 0.006)
        peck_ang = math.radians(-18.0 + 16.0 * math.sin(loop_phase * 3.0))
        flap3 = 0.25 * math.sin(loop_phase * 4.0)
        draw_ai_bird(d, b3x, b3y, peck_ang, flap3, bird_scale * 0.84, 0.86)

    yaw = loop_phase if part_idx == 1 else (lerp(-0.9, 0.0, cube_appear) if part_idx == 0 else 0.12 * t_norm)
    pitch = 0.24 + 0.10 * math.sin(loop_phase)
    roll = 0.11 * math.cos(loop_phase)
    draw_so3_horizon_cube_and_subsystems(
        d,
        w=w,
        h=h,
        appear=cube_appear,
        yaw_rad=yaw,
        pitch_rad=pitch,
        roll_rad=roll,
        boot_progress=boot_prog,
        lock_flash=lock_flash,
        loop_phase=loop_phase,
    )

    raw_rgb = Image.alpha_composite(rgba_canvas, ov).convert("RGB")
    return raw_rgb.quantize(colors=256, method=Image.Quantize.MEDIANCUT, dither=Image.Dither.FLOYDSTEINBERG).convert("RGB")


def write_zipaligned_stored_zip(out_zip_path: Path, entries: list[tuple[str, bytes]]) -> None:
    out_zip_path.parent.mkdir(parents=True, exist_ok=True)
    dos_time = (21 << 11) | (58 << 5) | 0
    dos_date = ((2026 - 1980) << 9) | (12 << 5) | 7

    buf = bytearray()
    central_dir = bytearray()

    for arcname, raw_data in entries:
        name_bytes = arcname.encode("utf-8")
        crc = zlib.crc32(raw_data) & 0xFFFFFFFF
        size = len(raw_data)
        local_hdr_offset = len(buf)

        unaligned_data_start = local_hdr_offset + 30 + len(name_bytes)
        pad_len = (4 - (unaligned_data_start % 4)) % 4
        extra = b"\x00" * pad_len

        local_hdr = struct.pack(
            "<IHHHHHIIIHH",
            0x04034B50,
            20,
            0,
            0,  # STORED (0)
            dos_time,
            dos_date,
            crc,
            size,
            size,
            len(name_bytes),
            len(extra),
        )
        buf.extend(local_hdr)
        buf.extend(name_bytes)
        buf.extend(extra)
        assert len(buf) % 4 == 0, f"Alignment bug on {arcname}: offset={len(buf)}"
        buf.extend(raw_data)

        central_hdr = struct.pack(
            "<IHHHHHHIIIHHHHHII",
            0x02014B50,
            20,
            20,
            0,
            0,
            dos_time,
            dos_date,
            crc,
            size,
            size,
            len(name_bytes),
            0,
            0,
            0,
            0,
            0x81A40000,
            local_hdr_offset,
        )
        central_dir.extend(central_hdr)
        central_dir.extend(name_bytes)

    cd_offset = len(buf)
    cd_size = len(central_dir)
    buf.extend(central_dir)

    eocd = struct.pack(
        "<IHHHHIIH",
        0x06054B50,
        0,
        0,
        len(entries),
        len(entries),
        cd_size,
        cd_offset,
        0,
    )
    buf.extend(eocd)
    out_zip_path.write_bytes(bytes(buf))


GOLD_CIRCUIT = (224, 190, 120) # #E0BE78 Warm gold hex (Cognitive Architecture)
ICE_CYAN_WORD = (124, 232, 248) # #7CE8F8 "Senvia" dual-tone wordmark
PURE_ICE_WHITE = (240, 250, 252)# #F0FAFC "OS" dual-tone wordmark


def _draw_corner_reticles(draw: ImageDraw.ImageDraw, w: int, h: int, alpha: float = 0.72) -> None:
    """Crisp architectural `[ ]` viewport corner brackets on pure #030B0E."""
    mx = w * 0.055
    my = h * 0.032
    arm = w * 0.058
    lw = sw(2.0)
    col_outer = rgba(BORDER_TEAL, alpha)
    col_tip = rgba(PRIMARY_CYAN, alpha * 0.96)
    corners = [
        ((mx, my), (1, 0), (0, 1)),
        ((w - mx, my), (-1, 0), (0, 1)),
        ((mx, h - my), (1, 0), (0, -1)),
        ((w - mx, h - my), (-1, 0), (0, -1)),
    ]
    for (x0, y0), (dx1, dy1), (dx2, dy2) in corners:
        draw.line([(x0, y0), (x0 + dx1 * arm, y0 + dy1 * arm)], fill=col_outer, width=lw)
        draw.line([(x0, y0), (x0 + dx2 * arm, y0 + dy2 * arm)], fill=col_outer, width=lw)
        stub = arm * 0.28
        draw.line([(x0, y0), (x0 + dx1 * stub, y0 + dy1 * stub)], fill=col_tip, width=sw(2.6))
        draw.line([(x0, y0), (x0 + dx2 * stub, y0 + dy2 * stub)], fill=col_tip, width=sw(2.6))
    # Subtle side mid-horizon tick marks mirroring Cognitive Architecture poster
    mid_y = h * 0.50
    draw.line([(mx * 0.55, mid_y), (mx * 0.98, mid_y)], fill=rgba(PRIMARY_CYAN, alpha * 0.55), width=sw(1.4))
    draw.line([(w - mx * 0.98, mid_y), (w - mx * 0.55, mid_y)], fill=rgba(PRIMARY_CYAN, alpha * 0.55), width=sw(1.4))


def _hex_points(cx: float, cy: float, radius: float, rot_deg: float = -90.0) -> list[tuple[float, float]]:
    pts = []
    for i in range(6):
        ang = math.radians(60.0 * i + rot_deg)
        pts.append((cx + math.cos(ang) * radius, cy + math.sin(ang) * radius))
    return pts


def build_calm_backdrop(w: int, h: int) -> Image.Image:
    """Pure solid #030B0E backdrop with subtle concentric vector halo & corner reticles matching logo_senvia.img."""
    cx, cy = w * 0.5, h * 0.39
    r_outer = w * 0.225
    base = Image.new("RGBA", (w, h), (BG_ABYSS[0], BG_ABYSS[1], BG_ABYSS[2], 255))
    ov = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    d = ImageDraw.Draw(ov)
    for k in range(4, 0, -1):
        hr = r_outer * (0.72 + 0.20 * k)
        d.ellipse(
            [cx - hr, cy - hr, cx + hr, cy + hr],
            fill=rgba((9, 32, 40), 0.16 if k == 1 else (0.11 if k == 2 else (0.06 if k == 3 else 0.03))),
        )
    _draw_corner_reticles(d, w, h, alpha=0.68)
    return Image.alpha_composite(base, ov).convert("RGB")


def _draw_calm_cube(
    draw: ImageDraw.ImageDraw,
    cx: float,
    cy: float,
    comp_r: float,
    yaw_rad: float,
    pitch_rad: float,
    roll_rad: float,
    appear: float,
    lock_flash: float,
) -> None:
    if appear <= 0.01:
        return
    # Subtle diminishing horizontal dotted signal wings (Cognitive Architecture poster motif)
    wing_span = comp_r * 1.92
    for side in (-1, 1):
        for k in range(7):
            frac = (k + 1) / 7.0
            wx = cx + side * (comp_r * 1.12 + wing_span * frac * 0.52)
            dot_r = max(1.0, (2.6 - 1.4 * frac) * SCALE_FACTOR)
            dot_a = (0.58 * (1.0 - 0.72 * frac)) * appear
            draw.ellipse([wx - dot_r, cy - dot_r, wx + dot_r, cy + dot_r], fill=rgba(PRIMARY_CYAN, dot_a))

    # Outer compass circle & subtle axis crosshair
    draw.ellipse(
        [cx - comp_r, cy - comp_r, cx + comp_r, cy + comp_r],
        outline=rgba(BORDER_TEAL, 0.42 * appear),
        width=sw(1.3),
    )

    cyw, syw = math.cos(yaw_rad), math.sin(yaw_rad)
    cp, sp = math.cos(pitch_rad), math.sin(pitch_rad)
    cr, sr = math.cos(roll_rad), math.sin(roll_rad)
    verts_3d = [
        (-1, -1, -1), (1, -1, -1), (1, 1, -1), (-1, 1, -1),
        (-1, -1,  1), (1, -1,  1), (1, 1,  1), (-1, 1,  1),
    ]
    edges = [
        (0, 1), (1, 2), (2, 3), (3, 0),
        (4, 5), (5, 6), (6, 7), (7, 4),
        (0, 4), (1, 5), (2, 6), (3, 7),
    ]
    ground_set = {(2, 3), (6, 7), (2, 6), (3, 7)}

    def project_cube(cube_size: float):
        proj = []
        for vx, vy, vz in verts_3d:
            x1 = vx * cyw + vz * syw
            z1 = -vx * syw + vz * cyw
            y2 = vy * cp - z1 * sp
            z2 = vy * sp + z1 * cp
            x3 = x1 * cr - y2 * sr
            y3 = x1 * sr + y2 * cr
            persp = 3.8 / (3.8 + z2 * 0.50)
            proj.append((cx + x3 * cube_size * persp, cy + y3 * cube_size * persp, z2))
        return proj

    # Outer cyan wireframe envelope cube
    outer_proj = project_cube(comp_r * 0.50)
    for a_i, b_i in edges:
        p_a, p_b = outer_proj[a_i], outer_proj[b_i]
        is_ground = (a_i, b_i) in ground_set
        front = (p_a[2] + p_b[2]) * 0.5 < 0.0
        col = GOLD_CIRCUIT if is_ground else (SPARK_CREAM if (lock_flash > 0.25 and front) else PRIMARY_CYAN)
        alpha = (0.88 if front else 0.44) * appear
        draw.line([(p_a[0], p_a[1]), (p_b[0], p_b[1])], fill=rgba(col, alpha), width=sw(2.0 if front else 1.3))

    # Nested inner warm-gold core envelope cube (0.54x scale)
    inner_proj = project_cube(comp_r * 0.27)
    for a_i, b_i in edges:
        p_a, p_b = inner_proj[a_i], inner_proj[b_i]
        front = (p_a[2] + p_b[2]) * 0.5 < 0.0
        col = VINE_EMERALD if lock_flash > 0.35 else GOLD_CIRCUIT
        draw.line([(p_a[0], p_a[1]), (p_b[0], p_b[1])], fill=rgba(col, (0.76 if front else 0.34) * appear), width=sw(1.3))


def render_calm_frame(
    backdrop_rgb: Image.Image,
    part_idx: int,
    frame_idx: int,
    total_frames: int,
) -> Image.Image:
    """Cognitive Architecture 30 FPS Sovereign Emblem frame matching logo_senvia.img Frame 0."""
    w, h = backdrop_rgb.size
    scale = w / 720.0
    t_norm = frame_idx / float(max(1, total_frames))

    if part_idx == 0:
        breath = 0.0
        orbit_deg = t_norm * 360.0
        cube_appear = smoothstep(0.16, 0.90, t_norm)
        bar_prog = smoothstep(0.0, 0.96, t_norm)
        lock_flash = 0.0
        yaw_rad = lerp(-0.62, 0.0, smoothstep(0.15, 1.0, t_norm))
        pitch_rad = 0.38
        roll_rad = 0.06 * (1.0 - smoothstep(0.0, 1.0, t_norm))
    elif part_idx == 1:
        loop_phase = 2.0 * math.pi * t_norm
        breath = 0.5 - 0.5 * math.cos(loop_phase)
        orbit_deg = t_norm * 360.0
        cube_appear = 1.0
        bar_prog = 1.0
        lock_flash = 0.0
        yaw_rad = loop_phase
        pitch_rad = 0.38 + 0.06 * math.sin(loop_phase)
        roll_rad = 0.06 * math.cos(loop_phase)
    else:
        breath = 0.5 * (1.0 - t_norm)
        orbit_deg = t_norm * 90.0
        cube_appear = 1.0
        bar_prog = 1.0
        lock_flash = math.sin(math.pi * clamp01((frame_idx + 1) / float(total_frames)))
        yaw_rad = 0.25 * t_norm
        pitch_rad = 0.38
        roll_rad = 0.0

    cx, cy = w * 0.5, h * 0.39
    r_outer = w * 0.225
    r_outer_in = r_outer * 0.935
    r_gold_hex = r_outer * 0.80
    r_vernier = r_outer * (0.64 + 0.015 * breath)
    r_core = r_outer * (0.165 + 0.018 * breath)
    r_halo = r_outer * 1.24

    ov = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    d = ImageDraw.Draw(ov)

    # Outer calm guide circle
    halo_col = VINE_EMERALD if lock_flash > 0.3 else BORDER_TEAL
    d.ellipse(
        [cx - r_halo, cy - r_halo, cx + r_halo, cy + r_halo],
        outline=rgba(halo_col, 0.30 + 0.14 * breath + 0.22 * lock_flash),
        width=sw(1.1),
    )

    # Outer Cyan Double-Circuit Hexagon + PCB radial trace spurs
    hex_out = _hex_points(cx, cy, r_outer, -90.0)
    hex_in = _hex_points(cx, cy, r_outer_in, -90.0)
    hex_col = mix_rgb(PRIMARY_CYAN, SPARK_CREAM, 0.32 * lock_flash)
    d.polygon(hex_out, outline=rgba(hex_col, 0.90 + 0.08 * breath), width=sw(2.5))
    d.polygon(hex_in, outline=rgba(BORDER_TEAL, 0.72), width=sw(1.2))
    for i in range(6):
        ang = math.radians(60.0 * i - 90.0)
        ca, sa = math.cos(ang), math.sin(ang)
        p0 = (cx + ca * r_outer, cy + sa * r_outer)
        p1 = (cx + ca * (r_outer * 1.18), cy + sa * (r_outer * 1.18))
        d.line([p0, p1], fill=rgba(PRIMARY_CYAN, 0.42 + 0.22 * breath), width=sw(1.2))
        vr = 3.2 * scale
        d.ellipse([p1[0] - vr, p1[1] - vr, p1[0] + vr, p1[1] + vr], fill=rgba(PRIMARY_CYAN, 0.85))
        # Subtle flanking PCB dog-leg traces
        for sgn in (-1, 1):
            ang_s = ang + sgn * 0.22
            q0 = (cx + math.cos(ang_s) * r_outer_in, cy + math.sin(ang_s) * r_outer_in)
            q1 = (cx + math.cos(ang_s) * (r_outer * 1.07), cy + math.sin(ang_s) * (r_outer * 1.07))
            d.line([q0, q1], fill=rgba(BORDER_TEAL, 0.62), width=sw(1.0))

    # Inner Warm-Gold Hexagon (#E0BE78)
    hex_gold = _hex_points(cx, cy, r_gold_hex, -90.0)
    gold_col = mix_rgb(GOLD_CIRCUIT, VINE_EMERALD, lock_flash * 0.42)
    d.polygon(hex_gold, outline=rgba(gold_col, 0.82 + 0.14 * breath), width=sw(2.0))
    for i, (vx, vy) in enumerate(hex_gold):
        p_in = (cx + (vx - cx) * 0.82, cy + (vy - cy) * 0.82)
        d.line([(vx, vy), p_in], fill=rgba(gold_col, 0.50), width=sw(1.1))
        vr = 4.0 * scale
        d.ellipse([vx - vr, vy - vr, vx + vr, vy + vr], fill=rgba(SPARK_CREAM if i % 2 == 0 else gold_col, 0.92))

    # 60-Tick Precision Vernier Dial Ring
    d.ellipse(
        [cx - r_vernier, cy - r_vernier, cx + r_vernier, cy + r_vernier],
        outline=rgba(BORDER_TEAL, 0.62),
        width=sw(1.3),
    )
    for t_i in range(60):
        ang = math.radians(t_i * 6.0 - 90.0)
        is_major = (t_i % 5 == 0)
        r0 = r_vernier * (0.91 if is_major else 0.945)
        r1 = r_vernier * (1.03 if is_major else 1.01)
        ca, sa = math.cos(ang), math.sin(ang)
        d.line(
            [(cx + ca * r0, cy + sa * r0), (cx + ca * r1, cy + sa * r1)],
            fill=rgba(gold_col if is_major else PRIMARY_CYAN, 0.78 if is_major else 0.36),
            width=sw(1.6 if is_major else 0.9),
        )

    # Dual counter-rotating segmented telemetry arcs gliding smoothly at 30 FPS
    arc_alpha = 0.88 if part_idx == 1 else (smoothstep(0.04, 0.45, t_norm) * 0.88 if part_idx == 0 else (1.0 - t_norm) * 0.88)
    if arc_alpha > 0.02:
        r_arc_c = r_vernier * 1.08
        start_a = -90.0 + orbit_deg
        d.arc([cx - r_arc_c, cy - r_arc_c, cx + r_arc_c, cy + r_arc_c], start=start_a, end=start_a + 64.0, fill=rgba(PRIMARY_CYAN, arc_alpha), width=sw(2.8))
        d.arc([cx - r_arc_c, cy - r_arc_c, cx + r_arc_c, cy + r_arc_c], start=start_a + 180.0, end=start_a + 244.0, fill=rgba(PRIMARY_CYAN, arc_alpha * 0.82), width=sw(2.8))
        r_arc_g = r_vernier * 0.84
        start_g = 40.0 - orbit_deg
        d.arc([cx - r_arc_g, cy - r_arc_g, cx + r_arc_g, cy + r_arc_g], start=start_g, end=start_g + 56.0, fill=rgba(gold_col, arc_alpha * 0.85), width=sw(2.2))

    # 6 delicate radial synaptic filaments connecting core to vernier ring
    for i in range(6):
        ang = math.radians(60.0 * i - 90.0)
        ca, sa = math.cos(ang), math.sin(ang)
        d.line(
            [(cx + ca * r_core * 1.38, cy + sa * r_core * 1.38), (cx + ca * r_vernier * 0.78, cy + sa * r_vernier * 0.78)],
            fill=rgba(gold_col if i % 2 == 0 else PRIMARY_CYAN, 0.36 + 0.16 * breath),
            width=sw(1.1),
        )

    # Luminous Golden-Cyan Synaptic Core
    d.ellipse(
        [cx - r_core * 1.80, cy - r_core * 1.80, cx + r_core * 1.80, cy + r_core * 1.80],
        fill=rgba(GOLD_CIRCUIT, 0.12 + 0.08 * breath),
    )
    d.ellipse(
        [cx - r_core * 1.25, cy - r_core * 1.25, cx + r_core * 1.25, cy + r_core * 1.25],
        outline=rgba(PRIMARY_CYAN, 0.56 + 0.24 * breath),
        width=sw(1.4),
    )
    d.ellipse(
        [cx - r_core, cy - r_core, cx + r_core, cy + r_core],
        fill=rgba(mix_rgb(GOLD_CIRCUIT, VINE_EMERALD, lock_flash * 0.5), 0.84 + 0.10 * breath),
        outline=rgba(SPARK_CREAM, 0.94),
        width=sw(1.6),
    )
    d.ellipse(
        [cx - r_core * 0.44, cy - r_core * 0.44, cx + r_core * 0.44, cy + r_core * 0.44],
        fill=rgba(SPARK_CREAM, 0.98),
    )

    # Outer cyan hex vertex pin nodes
    for i, (vx, vy) in enumerate(hex_out):
        col = PRIMARY_CYAN if (i % 2 == 0) else GOLD_CIRCUIT
        vr = (6.2 if i % 2 == 0 else 4.8) * scale
        d.ellipse([vx - vr, vy - vr, vx + vr, vy + vr], fill=rgba(col, 0.96))

    # Dual-Tone Typography: "Senvia" (ice-cyan) + " OS" (ice-white) & wide-tracked gold subtitle
    title_y = cy + r_outer + h * 0.062
    w_senvia = d.textlength("Senvia", font=FONT_TITLE)
    w_os = d.textlength(" OS", font=FONT_TITLE)
    tx0 = cx - (w_senvia + w_os) * 0.5
    d.text((tx0, title_y), "Senvia", font=FONT_TITLE, fill=rgba(ICE_CYAN_WORD, 0.98), anchor="lm")
    d.text((tx0 + w_senvia, title_y), " OS", font=FONT_TITLE, fill=rgba(PURE_ICE_WHITE, 0.98), anchor="lm")

    sub_text = "COGNITIVE ARCHITECTURE • READY" if lock_flash > 0.25 else "C O G N I T I V E   A R C H I T E C T U R E"
    sub_col = VINE_EMERALD if lock_flash > 0.25 else GOLD_CIRCUIT
    d.text((cx, title_y + h * 0.032), sub_text, font=FONT_SUB, fill=rgba(sub_col, 0.92), anchor="mm")

    # Nested 3D Isometric Envelope Cube with dotted horizon signal wings
    _draw_calm_cube(
        d,
        cx=cx,
        cy=h * 0.775,
        comp_r=w * 0.132,
        yaw_rad=yaw_rad,
        pitch_rad=pitch_rad,
        roll_rad=roll_rad,
        appear=cube_appear,
        lock_flash=lock_flash,
    )

    # Razor-thin 2px calm progress hairline
    bar_w = w * 0.36
    bar_h = max(2, sw(2.0))
    bx0 = cx - bar_w * 0.5
    by0 = h * 0.905
    d.line([(bx0, by0), (bx0 + bar_w, by0)], fill=rgba(BORDER_TEAL, 0.48), width=bar_h)
    fill_w = bar_w * clamp01(bar_prog)
    if fill_w > 1.0:
        b_col = VINE_EMERALD if lock_flash > 0.25 else PRIMARY_CYAN
        d.line([(bx0, by0), (bx0 + fill_w, by0)], fill=rgba(b_col, 0.92), width=bar_h)

    return Image.alpha_composite(backdrop_rgb.convert("RGBA"), ov).convert("RGB")


def generate_bootanimation(
    out_zip: Path,
    width: int = 720,
    height: int = 1612,
    fps: int = 30,
    part0_frames: int = 42,
    part1_frames: int = 60,
    part2_frames: int = 18,
    style: str = "calm",
    contact_sheet_out: Path | None = None,
) -> dict:
    t0 = time.time()
    init_fonts(scale=width / 720.0)
    backdrop = build_calm_backdrop(width, height) if style == "calm" else build_static_backdrop(width, height)

    desc_txt = (
        f"{width} {height} {fps}\n"
        f"c 1 0 part0 #030B0E\n"
        f"p 0 0 part1 #030B0E\n"
        f"c 1 0 part2 #030B0E\n"
    ).encode("ascii")

    entries: list[tuple[str, bytes]] = [("desc.txt", desc_txt)]
    sample_frames: list[tuple[str, Image.Image]] = []

    part_specs = [
        (0, "part0", part0_frames),
        (1, "part1", part1_frames),
        (2, "part2", part2_frames),
    ]

    for p_idx, p_name, n_frames in part_specs:
        for f_i in range(n_frames):
            frame_img = (
                render_calm_frame(backdrop, p_idx, f_i, n_frames)
                if style == "calm"
                else render_frame(backdrop, p_idx, f_i, n_frames)
            )
            bio = io.BytesIO()
            if style == "calm":
                frame_img.save(bio, format="PNG", compress_level=6)
            else:
                frame_img.save(bio, format="PNG", optimize=True, compress_level=9)
            entries.append((f"{p_name}/{f_i:05d}.png", bio.getvalue()))

            if contact_sheet_out is not None:
                p0_picks = (0, n_frames // 2, n_frames - 1) if p_idx == 0 else ()
                p1_picks = (n_frames // 4, (3 * n_frames) // 4) if p_idx == 1 else ()
                p2_picks = (n_frames // 2,) if p_idx == 2 else ()
                if f_i in p0_picks or f_i in p1_picks or f_i in p2_picks:
                    sample_frames.append((f"{p_name}/{f_i:05d}.png", frame_img.copy()))

    write_zipaligned_stored_zip(out_zip, entries)

    if contact_sheet_out is not None and sample_frames:
        cols = 3
        rows = 2
        thumb_w = 340
        thumb_h = int(round(thumb_w * (height / float(width))))
        pad = 18
        hdr_h = 34
        sheet_w = pad + cols * (thumb_w + pad)
        sheet_h = pad + rows * (thumb_h + hdr_h + pad)
        sheet = Image.new("RGB", (sheet_w, sheet_h), (8, 18, 22))
        sd = ImageDraw.Draw(sheet)
        lbl_font = load_font([
            "/usr/share/fonts/truetype/dejavu/DejaVuSansMono-Bold.ttf",
            "/System/Library/Fonts/Menlo.ttc",
        ], 13)
        for idx, (tag, im) in enumerate(sample_frames[: cols * rows]):
            r = idx // cols
            c = idx % cols
            x0 = pad + c * (thumb_w + pad)
            y0 = pad + r * (thumb_h + hdr_h + pad)
            thumb = im.resize((thumb_w, thumb_h), Image.Resampling.LANCZOS)
            sheet.paste(thumb, (x0, y0 + hdr_h))
            sd.rectangle([x0 - 1, y0 + hdr_h - 1, x0 + thumb_w, y0 + hdr_h + thumb_h], outline=PRIMARY_CYAN, width=1)
            sd.text((x0 + 4, y0 + 8), f"{style} {width}x{height}@{fps} // {tag}", font=lbl_font, fill=ACCENT_GOLD)
        contact_sheet_out.parent.mkdir(parents=True, exist_ok=True)
        sheet.save(contact_sheet_out, format="PNG")

    elapsed = time.time() - t0
    return {
        "zip_path": str(out_zip.resolve()),
        "size_bytes": out_zip.stat().st_size,
        "total_frames": part0_frames + part1_frames + part2_frames,
        "elapsed_sec": round(elapsed, 2),
        "style": style,
    }


def main():
    ap = argparse.ArgumentParser(description="Generate AOSP 4-byte zipaligned SenviaOS bootanimation.zip")
    ap.add_argument("--out", required=True, help="Output bootanimation.zip path")
    ap.add_argument("--width", type=int, default=720)
    ap.add_argument("--height", type=int, default=1612)
    ap.add_argument("--style", choices=["calm", "classic"], default="calm")
    ap.add_argument("--fps", type=int, default=0, help="Frame rate (defaults to 30 for calm, 24 for classic)")
    ap.add_argument("--contact-sheet", default="", help="Optional contact sheet PNG path")
    args = ap.parse_args()

    fps = args.fps if args.fps > 0 else (30 if args.style == "calm" else 24)
    p0, p1, p2 = (42, 60, 18) if args.style == "calm" else (36, 36, 12)
    cs = Path(args.contact_sheet) if args.contact_sheet else None
    info = generate_bootanimation(
        out_zip=Path(args.out),
        width=args.width,
        height=args.height,
        fps=fps,
        part0_frames=p0,
        part1_frames=p1,
        part2_frames=p2,
        style=args.style,
        contact_sheet_out=cs,
    )
    print(
        f"[bootanimation] Built {info['zip_path']} [{args.style} {args.width}x{args.height} @ {fps}fps] "
        f"({info['size_bytes'] / (1024 * 1024):.2f} MB, {info['total_frames']} frames in {info['elapsed_sec']}s)"
    )


if __name__ == "__main__":
    main()
