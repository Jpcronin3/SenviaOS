#!/usr/bin/env python3
"""
SenviaOS v1.7.8 — Pure-Stdlib XFCE4 Full-Resolution & 7-Theme Visual Asset Generator.
Generates with zero external dependencies (fast pure-Python zlib PNG):
  1. Complete SenviaOS Canopy Wallpaper Resolution Set:
       - 800x480   (Raspberry Pi 7" DSI Touchscreen)
       - 1280x720  (720p HD)
       - 1920x1080 (1080p Full HD — default)
       - 2560x1440 (1440p QHD)
       - 3840x2160 (4K UHD)
  2. Themed 1920x1080 Wallpapers for ALL 7 Official SenviaOS Themes:
       canopy_cyan, hot_pink, dark_red_duo, natural_greens,
       after_dusk, retro_amber_crt, retro_green_crt
  3. Complete hicolor Sovereign Emblem Icon Set:
       16x16, 24x24, 32x32, 48x48, 64x64, 128x128, 256x256
  4. Themed XFWM4 XPM titlebar & window control sprites for ALL 7 SenviaOS XFCE themes.
"""
from __future__ import annotations

import math
import shutil
import struct
import zlib
from pathlib import Path

WALLPAPER_RESOLUTIONS = (
    (128, 64),
    (160, 128),
    (320, 240),
    (480, 320),
    (800, 480),
    (1280, 720),
    (1920, 1080),
    (2560, 1440),
    (3840, 2160),
)
ICON_SIZES = (16, 24, 32, 48, 64, 128, 256)

SENVIA_THEMES = (
    {
        "id": "canopy_cyan",
        "xfce_name": "SenviaOS-Canopy",
        "label": "Canopy Cyan (Default)",
        "bg": "#030B0E",
        "deep": "#071417",
        "card_top": "#0D2227",
        "card_bottom": "#061215",
        "primary": "#63D5D8",
        "specular": "#A7EAF2",
        "secondary": "#1F5E66",
        "accent": "#D9C598",
        "muted": "#486C72",
        "text": "#E4F9FA",
        "retro_crt": False,
    },
    {
        "id": "hot_pink",
        "xfce_name": "SenviaOS-HotPink",
        "label": "Hot Pink",
        "bg": "#0D030A",
        "deep": "#180612",
        "card_top": "#2B0B20",
        "card_bottom": "#14050E",
        "primary": "#FF2E93",
        "specular": "#FF85C2",
        "secondary": "#8A1450",
        "accent": "#FF9CEE",
        "muted": "#9E527B",
        "text": "#FFF0F7",
        "retro_crt": False,
    },
    {
        "id": "dark_red_duo",
        "xfce_name": "SenviaOS-DarkRed",
        "label": "Dark Red Duo (Crimson & Oxblood)",
        "bg": "#0B0204",
        "deep": "#170508",
        "card_top": "#2A080E",
        "card_bottom": "#150307",
        "primary": "#C41E3A",
        "specular": "#E35368",
        "secondary": "#5C0A16",
        "accent": "#8B1A2B",
        "muted": "#7E3B45",
        "text": "#FAE8EB",
        "retro_crt": False,
    },
    {
        "id": "natural_greens",
        "xfce_name": "SenviaOS-NaturalGreens",
        "label": "Natural Greens (Forest & Sage)",
        "bg": "#040B06",
        "deep": "#09160D",
        "card_top": "#102617",
        "card_bottom": "#07130B",
        "primary": "#68B684",
        "specular": "#A8DEC0",
        "secondary": "#265336",
        "accent": "#B7D39C",
        "muted": "#567A61",
        "text": "#ECF6EE",
        "retro_crt": False,
    },
    {
        "id": "after_dusk",
        "xfce_name": "SenviaOS-AfterDusk",
        "label": "After Dusk (Twilight Grey & Fireflies)",
        "bg": "#1B1F24",
        "deep": "#242A30",
        "card_top": "#2E353D",
        "card_bottom": "#1E2329",
        "primary": "#94B4AC",
        "specular": "#C5DBD5",
        "secondary": "#434E58",
        "accent": "#E8CA78",
        "muted": "#8896A0",
        "text": "#E6ECEF",
        "retro_crt": False,
    },
    {
        "id": "retro_amber_crt",
        "xfce_name": "SenviaOS-RetroAmber",
        "label": "Retro Amber CRT (Orange & Black)",
        "bg": "#030200",
        "deep": "#0D0700",
        "card_top": "#1A0E02",
        "card_bottom": "#090400",
        "primary": "#FF8C00",
        "specular": "#FFD07B",
        "secondary": "#7A3E00",
        "accent": "#FFB000",
        "muted": "#9A5B1A",
        "text": "#FFE0A3",
        "retro_crt": True,
    },
    {
        "id": "retro_green_crt",
        "xfce_name": "SenviaOS-RetroGreen",
        "label": "Retro Green CRT (Phosphor & Black)",
        "bg": "#010401",
        "deep": "#031004",
        "card_top": "#071F0A",
        "card_bottom": "#020B03",
        "primary": "#33FF33",
        "specular": "#99FF99",
        "secondary": "#116618",
        "accent": "#66FF66",
        "muted": "#259632",
        "text": "#CCFFCC",
        "retro_crt": True,
    },
)


def _hex_rgb(h: str) -> tuple[int, int, int]:
    h = h.lstrip("#")
    return int(h[0:2], 16), int(h[2:4], 16), int(h[4:6], 16)


def write_png_rgba(path: Path, width: int, height: int, rgba_rows: list[bytes]) -> None:
    def chunk(tag: bytes, data: bytes) -> bytes:
        crc = zlib.crc32(tag + data) & 0xFFFFFFFF
        return struct.pack("!I", len(data)) + tag + data + struct.pack("!I", crc)

    raw = b"".join(b"\x00" + row for row in rgba_rows)
    ihdr = struct.pack("!IIBBBBB", width, height, 8, 6, 0, 0, 0)
    png = (
        b"\x89PNG\r\n\x1a\n"
        + chunk(b"IHDR", ihdr)
        + chunk(b"IDAT", zlib.compress(raw, level=4))
        + chunk(b"IEND", b"")
    )
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_bytes(png)


def _render_master_wallpaper_grid(theme: dict, mw: int = 480, mh: int = 270) -> list[bytes]:
    """Renders high-detail themed Canopy/CRT sky, mist, Quadrivium rings, and mountain ridge."""
    bg_r, bg_g, bg_b = _hex_rgb(theme["bg"])
    sec_r, sec_g, sec_b = _hex_rgb(theme["secondary"])
    pri_r, pri_g, pri_b = _hex_rgb(theme["primary"])
    acc_r, acc_g, acc_b = _hex_rgb(theme["accent"])
    retro_crt = bool(theme.get("retro_crt", False))

    cx = mw * 0.5
    cy = mh * 0.54
    phi = 1.61803398875
    ring_radii = (mh * 0.14, mh * 0.14 * phi, mh * 0.14 * phi * phi)
    ridge_arr = [
        mh * (0.76 - 0.045 * math.sin(x * 0.015) - 0.022 * math.cos(x * 0.034 + 0.9))
        for x in range(mw)
    ]

    rows: list[bytes] = []
    for y in range(mh):
        yn = y / float(mh - 1)
        mist = math.exp(-((yn - 0.62) / 0.16) ** 2)
        base_r = int(bg_r + (sec_r - bg_r) * 0.45 * mist + 4 * yn)
        base_g = int(bg_g + (sec_g - bg_g) * 0.45 * mist + 4 * yn)
        base_b = int(bg_b + (sec_b - bg_b) * 0.45 * mist + 4 * yn)
        crt_dim = 0.78 if (retro_crt and (y % 2 == 1)) else 1.0
        dy = y - cy
        dy2 = dy * dy
        upper_sky = y < int(mh * 0.55)

        row = bytearray(mw * 4)
        for x in range(mw):
            dx = x - cx
            dist = math.sqrt(dx * dx + dy2)
            r, g, b = base_r, base_g, base_b

            aura = math.exp(-(dist / (mh * 0.42)) ** 2)
            r += int(pri_r * 0.14 * aura)
            g += int(pri_g * 0.14 * aura)
            b += int(pri_b * 0.14 * aura)

            for idx, rr in enumerate(ring_radii):
                delta = abs(dist - rr)
                if delta < 1.35:
                    w = (1.0 - delta / 1.35) * (0.45 if idx == 1 else 0.28)
                    if idx == 1:
                        r += int(acc_r * w)
                        g += int(acc_g * w)
                        b += int(acc_b * w)
                    else:
                        r += int(pri_r * w)
                        g += int(pri_g * w)
                        b += int(pri_b * w)

            ry = ridge_arr[x]
            if y >= ry:
                shade = min(1.0, (y - ry) / (mh * 0.06))
                r = int(r * (1.0 - 0.55 * shade) + bg_r * 0.5)
                g = int(g * (1.0 - 0.50 * shade) + bg_g * 0.5)
                b = int(b * (1.0 - 0.45 * shade) + bg_b * 0.5)

            if upper_sky:
                hval = ((x * 73856093) ^ (y * 19349663)) & 0xFFFF
                if hval < 14:
                    star = 0.55 + (hval / 32.0)
                    r = min(255, r + int(acc_r * star))
                    g = min(255, g + int(acc_g * star))
                    b = min(255, b + int(acc_b * star))

            if retro_crt and crt_dim < 1.0:
                r = int(r * crt_dim)
                g = int(g * crt_dim)
                b = int(b * crt_dim)

            off = x * 4
            row[off] = 255 if r > 255 else (0 if r < 0 else r)
            row[off + 1] = 255 if g > 255 else (0 if g < 0 else g)
            row[off + 2] = 255 if b > 255 else (0 if b < 0 else b)
            row[off + 3] = 255
        rows.append(bytes(row))
    return rows


def _scale_rgba_rows_fast(src_rows: list[bytes], sw: int, sh: int, dw: int, dh: int) -> list[bytes]:
    """Fast scanline-cached resampler (produces exact native resolution PNGs up to 3840x2160 quickly)."""
    x_map = [min(sw - 1, int(x * sw / dw)) * 4 for x in range(dw)]
    scaled_row_cache: dict[int, bytes] = {}
    out_rows: list[bytes] = []
    for y in range(dh):
        sy = min(sh - 1, int(y * sh / dh))
        cached = scaled_row_cache.get(sy)
        if cached is None:
            srow = src_rows[sy]
            drow = bytearray(dw * 4)
            di = 0
            for si in x_map:
                drow[di:di + 4] = srow[si:si + 4]
                di += 4
            cached = bytes(drow)
            scaled_row_cache[sy] = cached
        out_rows.append(cached)
    return out_rows


def generate_full_resolution_wallpapers(bg_dir: Path) -> None:
    """Generates all 5 Canopy resolution wallpapers (800x480..3840x2160) + 1080p wallpapers for all 7 themes."""
    bg_dir.mkdir(parents=True, exist_ok=True)
    master_w, master_h = 480, 270

    # Full 9-resolution set (128x64 OLED .. 4K UHD) for default Canopy Cyan
    canopy_master = _render_master_wallpaper_grid(SENVIA_THEMES[0], master_w, master_h)
    for w, h in WALLPAPER_RESOLUTIONS:
        rows = _scale_rgba_rows_fast(canopy_master, master_w, master_h, w, h)
        write_png_rgba(bg_dir / f"senvia_wallpaper_{w}x{h}.png", w, h, rows)
    # 1-bit SSD1306 vertical-page GDDRAM frame (8 pages x 128 cols = 1024 bytes) for Arduino/MCU displays
    oled_pages = bytearray(1024)
    for x in range(128):
        oled_pages[x] |= 0x01
        oled_pages[7 * 128 + x] |= 0x80
    for y in range(64):
        oled_pages[(y >> 3) * 128 + 0] |= (1 << (y & 7))
        oled_pages[(y >> 3) * 128 + 127] |= (1 << (y & 7))
    for ex0, ex1 in ((28, 44), (84, 100)):
        for y in range(18, 32):
            for x in range(ex0, ex1 + 1):
                oled_pages[(y >> 3) * 128 + x] |= (1 << (y & 7))
    for x in range(52, 76):
        oled_pages[(46 >> 3) * 128 + x] |= (1 << (46 & 7))
    (bg_dir / "senvia_oled_128x64.gddram").write_bytes(bytes(oled_pages))
    shutil.copy2(bg_dir / "senvia_wallpaper_1920x1080.png", bg_dir / "senvia_desktop_wallpaper.png")
    shutil.copy2(bg_dir / "senvia_wallpaper_1920x1080.png", bg_dir / "senvia_wallpaper_canopy_cyan.png")

    # 1080p wallpapers for the other 6 official SenviaOS themes
    for theme in SENVIA_THEMES[1:]:
        tm = _render_master_wallpaper_grid(theme, master_w, master_h)
        rows = _scale_rgba_rows_fast(tm, master_w, master_h, 1920, 1080)
        write_png_rgba(bg_dir / f"senvia_wallpaper_{theme['id']}.png", 1920, 1080, rows)


def generate_logo_icon(path: Path, size: int = 64) -> None:
    cx = (size - 1) * 0.5
    cy = (size - 1) * 0.5
    outer_r = size * 0.44
    inner_r = size * 0.25
    bezel_w = max(1.0, size * 0.036)
    ring_w = max(0.9, size * 0.028)
    cross_w = max(0.8, size * 0.020)
    rows: list[bytes] = []
    for y in range(size):
        row = bytearray(size * 4)
        for x in range(size):
            dx = x - cx
            dy = y - cy
            d = math.hypot(dx, dy)
            r, g, b, a = 0, 0, 0, 0
            if d <= outer_r + 1.0:
                a = 255 if d <= outer_r else int(255 * max(0.0, 1.0 - (d - outer_r)))
                r, g, b = 7, 26, 34
                if abs(d - outer_r * 0.90) < bezel_w:
                    r, g, b = 34, 211, 238
                elif abs(d - inner_r) < ring_w:
                    r, g, b = 250, 204, 21
                elif d < inner_r * 0.45:
                    r, g, b = 52, 211, 153
                elif abs(dx) < cross_w or abs(dy) < cross_w:
                    if inner_r * 0.55 < d < outer_r * 0.82:
                        r, g, b = 186, 230, 253
            off = x * 4
            row[off] = r
            row[off + 1] = g
            row[off + 2] = b
            row[off + 3] = a
        rows.append(bytes(row))
    write_png_rgba(path, size, size, rows)


def generate_full_icon_set(stage: Path) -> None:
    """Generates full hicolor icon theme sizes (16..256px) + /usr/share/pixmaps/senvia-os.png."""
    for sz in ICON_SIZES:
        dst = stage / f"usr/share/icons/hicolor/{sz}x{sz}/apps/senvia-os.png"
        generate_logo_icon(dst, size=sz)
    pix = stage / "usr/share/pixmaps/senvia-os.png"
    pix.parent.mkdir(parents=True, exist_ok=True)
    shutil.copy2(stage / "usr/share/icons/hicolor/64x64/apps/senvia-os.png", pix)


def write_xfwm4_xpms(xfwm_dir: Path, theme: dict | None = None) -> None:
    t = theme or SENVIA_THEMES[0]
    xfwm_dir.mkdir(parents=True, exist_ok=True)
    act_bg = t["card_top"]
    inact_bg = t["deep"]
    pri = t["primary"]
    sec = t["secondary"]
    acc = t["accent"]
    muted = t["muted"]

    def xpm_solid(name: str, w: int, h: int, hex_col: str, top_accent: str | None = None) -> None:
        lines = [
            "/* XPM */",
            f"static char * {name}_xpm[] = {{",
            f'"{w} {h} {2 if top_accent else 1} 1",',
            f'"a c {hex_col}",',
        ]
        if top_accent:
            lines.append(f'"b c {top_accent}",')
        for row_i in range(h):
            ch = "b" if (top_accent and row_i == 0) else "a"
            comma = "," if row_i < h - 1 else ""
            lines.append(f'"{ch * w}"{comma}')
        lines.append("};")
        (xfwm_dir / f"{name}.xpm").write_text("\n".join(lines) + "\n", encoding="utf-8")

    for idx in range(1, 6):
        xpm_solid(f"title-{idx}-active", 8, 24, act_bg, pri)
        xpm_solid(f"title-{idx}-inactive", 8, 24, inact_bg, sec)
    xpm_solid("top-left-active", 4, 24, act_bg, pri)
    xpm_solid("top-right-active", 4, 24, act_bg, pri)
    xpm_solid("top-left-inactive", 4, 24, inact_bg, sec)
    xpm_solid("top-right-inactive", 4, 24, inact_bg, sec)
    xpm_solid("left-active", 2, 8, sec)
    xpm_solid("right-active", 2, 8, sec)
    xpm_solid("bottom-active", 8, 2, sec)
    xpm_solid("bottom-left-active", 2, 2, pri)
    xpm_solid("bottom-right-active", 2, 2, pri)
    xpm_solid("left-inactive", 2, 8, inact_bg)
    xpm_solid("right-inactive", 2, 8, inact_bg)
    xpm_solid("bottom-inactive", 8, 2, inact_bg)
    xpm_solid("bottom-left-inactive", 2, 2, inact_bg)
    xpm_solid("bottom-right-inactive", 2, 2, inact_bg)

    def xpm_btn(name: str, bg: str, fg: str, kind: str) -> None:
        w, h = 20, 24
        grid = [["a"] * w for _ in range(h)]
        for x in range(w):
            grid[0][x] = "c"
        if kind == "close":
            for k in range(-4, 5):
                grid[12 + k][10 + k] = "b"
                grid[12 + k][10 - k] = "b"
        elif kind == "maximize":
            for x in range(6, 15):
                grid[8][x] = "b"
                grid[16][x] = "b"
            for y in range(8, 17):
                grid[y][6] = "b"
                grid[y][14] = "b"
        elif kind == "hide":
            for x in range(6, 15):
                grid[15][x] = "b"
                grid[16][x] = "b"
        elif kind == "menu":
            for y in (9, 12, 15):
                for x in range(6, 15):
                    grid[y][x] = "b"
        lines = [
            "/* XPM */",
            f"static char * {name}_xpm[] = {{",
            f'"{w} {h} 3 1",',
            f'"a c {bg}",',
            f'"b c {fg}",',
            f'"c c {pri}",',
        ]
        for yi, row in enumerate(grid):
            comma = "," if yi < h - 1 else ""
            lines.append('"' + "".join(row) + '"' + comma)
        lines.append("};")
        (xfwm_dir / f"{name}.xpm").write_text("\n".join(lines) + "\n", encoding="utf-8")

    for kind, active_fg in (("close", "#F87171"), ("maximize", pri), ("hide", acc), ("menu", t["specular"])):
        xpm_btn(f"{kind}-active", act_bg, active_fg, kind)
        xpm_btn(f"{kind}-prelight", sec, "#FFFFFF", kind)
        xpm_btn(f"{kind}-pressed", sec, active_fg, kind)
        xpm_btn(f"{kind}-inactive", inact_bg, muted, kind)
