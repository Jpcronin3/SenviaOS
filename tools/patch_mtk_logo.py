#!/usr/bin/env python3
"""
MediaTek MT6765 `logo` Partition Patcher for SenviaOS (Nuu X7 S6601L / S6601LA)
================================================================================
Safely replaces ONLY the OEM initial boot splash slots (default: slot 0 = LK/uboot
and slot 38 = kernel second-stage splash) inside a MediaTek `mkimage` + `LOGO`
zlib-compressed resource table image (`BGRA8888` 720x1612), while keeping every
battery-charging / low-battery / fastboot / warning sub-image byte-for-byte intact.

Usage:
  python3 tools/patch_mtk_logo.py --in logo_stock.img --out logo_senvia.img [--preview-png preview.png]
  python3 tools/patch_mtk_logo.py --self-test --in logo_stock.img
"""

from __future__ import annotations

import argparse
import hashlib
import math
import site
import struct
import sys
import tempfile
import zlib
from pathlib import Path

_user_site = site.getusersitepackages()
if isinstance(_user_site, str) and _user_site not in sys.path:
    sys.path.append(_user_site)

import numpy as np
from PIL import Image, ImageDraw, ImageFont

MKIMAGE_MAGIC = 0x58881688
MKIMAGE_EXT_MAGIC = 0x58891689
MKIMAGE_HDR_SIZE = 512

# Canonical SenviaOS Palette (matches calm smooth bootanimation.zip frame 0)
BG_ABYSS = (3, 11, 14)          # #030B0E
PRIMARY_CYAN = (99, 213, 216)   # #63D5D8
BORDER_TEAL = (34, 92, 102)     # #225C66
ACCENT_GOLD = (217, 197, 152)   # #D9C598
SPARK_CREAM = (247, 235, 210)   # #F7EBD2
TEXT_ICE = (232, 248, 248)      # #E8F8F8
MUTED_SLATE = (108, 148, 154)   # #6C949A


def _load_font(candidates: list[str], size: int) -> ImageFont.ImageFont:
    for p in candidates:
        fp = Path(p)
        if fp.is_file():
            try:
                return ImageFont.truetype(str(fp), size=size)
            except Exception:
                pass
    return ImageFont.load_default()


def _clamp01(x: float) -> float:
    return 0.0 if x < 0.0 else (1.0 if x > 1.0 else x)


def _rgba(rgb: tuple[int, int, int], alpha: float) -> tuple[int, int, int, int]:
    return (rgb[0], rgb[1], rgb[2], int(round(_clamp01(alpha) * 255)))


def render_senvia_splash_rgb(width: int = 720, height: int = 1612) -> Image.Image:
    """Render clean, calm SenviaOS initial boot splash matching Frame 0 of calm bootanimation."""
    scale = width / 720.0
    cx, cy = width * 0.5, height * 0.40

    # Pure solid #030B0E canvas with smooth discrete vector halo rings (matches calm bootanimation, ultra-compact zlib)
    base = Image.new("RGBA", (width, height), (BG_ABYSS[0], BG_ABYSS[1], BG_ABYSS[2], 255))

    # Supersample 2x for razor-sharp anti-aliased hex/rings
    ss = 2
    ov = Image.new("RGBA", (width * ss, height * ss), (0, 0, 0, 0))
    d = ImageDraw.Draw(ov)
    scx, scy = cx * ss, cy * ss
    r_outer = width * 0.215 * ss
    r_inner = r_outer * 0.72
    r_core = r_outer * 0.16

    # Soft layered teal halo behind emblem (compresses tightly in zlib)
    for k in range(4, 0, -1):
        hr = r_outer * (0.72 + 0.18 * k)
        d.ellipse(
            [scx - hr, scy - hr, scx + hr, scy + hr],
            fill=_rgba((10, 34, 42), 0.14 if k == 1 else (0.10 if k == 2 else (0.06 if k == 3 else 0.03))),
        )

    def sw(px: float) -> int:
        return max(1, int(round(px * scale * ss)))

    # Soft outer halo circle
    r_halo = r_outer * 1.18
    d.ellipse(
        [scx - r_halo, scy - r_halo, scx + r_halo, scy + r_halo],
        outline=_rgba(BORDER_TEAL, 0.34),
        width=sw(1.2),
    )

    # Outer Hexagon (#63D5D8)
    hex_pts = []
    for i in range(6):
        ang = math.radians(60.0 * i - 90.0)
        hex_pts.append((scx + math.cos(ang) * r_outer, scy + math.sin(ang) * r_outer))
    d.polygon(hex_pts, outline=_rgba(PRIMARY_CYAN, 0.86), width=sw(2.4))

    # Inner Precision Ring (#D9C598)
    d.ellipse(
        [scx - r_inner, scy - r_inner, scx + r_inner, scy + r_inner],
        outline=_rgba(ACCENT_GOLD, 0.62),
        width=sw(1.8),
    )

    # Subtle cardinal ticks on precision ring
    for i in range(6):
        ang = math.radians(60.0 * i - 90.0)
        p0 = (scx + math.cos(ang) * (r_inner * 1.06), scy + math.sin(ang) * (r_inner * 1.06))
        p1 = (scx + math.cos(ang) * (r_outer * 0.94), scy + math.sin(ang) * (r_outer * 0.94))
        d.line([p0, p1], fill=_rgba(BORDER_TEAL, 0.55), width=sw(1.2))

    # Luminous calm core node
    d.ellipse(
        [scx - r_core * 1.65, scy - r_core * 1.65, scx + r_core * 1.65, scy + r_core * 1.65],
        fill=_rgba(PRIMARY_CYAN, 0.16),
    )
    d.ellipse(
        [scx - r_core, scy - r_core, scx + r_core, scy + r_core],
        fill=_rgba(PRIMARY_CYAN, 0.82),
        outline=_rgba(SPARK_CREAM, 0.92),
        width=sw(1.6),
    )
    d.ellipse(
        [scx - r_core * 0.42, scy - r_core * 0.42, scx + r_core * 0.42, scy + r_core * 0.42],
        fill=_rgba(SPARK_CREAM, 0.96),
    )

    # Outer hex vertex dots
    for i, (vx, vy) in enumerate(hex_pts):
        col = PRIMARY_CYAN if (i % 2 == 0) else ACCENT_GOLD
        vr = (6.2 if i % 2 == 0 else 4.6) * scale * ss
        d.ellipse([vx - vr, vy - vr, vx + vr, vy + vr], fill=_rgba(col, 0.95))

    ov_down = ov.resize((width, height), Image.Resampling.LANCZOS)
    composed = Image.alpha_composite(base, ov_down)

    txt_ov = Image.new("RGBA", (width, height), (0, 0, 0, 0))
    td = ImageDraw.Draw(txt_ov)
    sans_bold = [
        "/usr/share/fonts/truetype/noto/NotoSans-Bold.ttf",
        "/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf",
        "/System/Library/Fonts/Supplemental/Arial Bold.ttf",
        "/System/Library/Fonts/Helvetica.ttc",
    ]
    mono_bold = [
        "/usr/share/fonts/truetype/dejavu/DejaVuSansMono-Bold.ttf",
        "/System/Library/Fonts/Menlo.ttc",
        "/System/Library/Fonts/Supplemental/Courier New Bold.ttf",
    ]
    font_title = _load_font(sans_bold, max(16, round(46 * scale)))
    font_sub = _load_font(mono_bold, max(10, round(15 * scale)))
    font_foot = _load_font(mono_bold, max(9, round(12 * scale)))

    title_y = cy + (r_outer / ss) + height * 0.056
    td.text((cx, title_y), "Senvia OS", font=font_title, fill=_rgba(TEXT_ICE, 0.98), anchor="mm")
    td.text(
        (cx, title_y + height * 0.030),
        "LIVING CANOPY • SOVEREIGN WORKSPACE",
        font=font_sub,
        fill=_rgba(PRIMARY_CYAN, 0.88),
        anchor="mm",
    )
    td.text(
        (cx, height * 0.90),
        "SENVIA KERNEL • ARM64",
        font=font_foot,
        fill=_rgba(MUTED_SLATE, 0.78),
        anchor="mm",
    )
    return Image.alpha_composite(composed, txt_ov).convert("RGB")


def rgb_to_bgra8888_bytes(img: Image.Image) -> bytes:
    arr = np.asarray(img.convert("RGB"), dtype=np.uint8)
    h, w, _ = arr.shape
    bgra = np.empty((h, w, 4), dtype=np.uint8)
    bgra[:, :, 0] = arr[:, :, 2]  # B
    bgra[:, :, 1] = arr[:, :, 1]  # G
    bgra[:, :, 2] = arr[:, :, 0]  # R
    bgra[:, :, 3] = 255           # A
    return bgra.tobytes()


def parse_mtk_logo(data: bytes) -> tuple[bytearray, list[bytes], int]:
    if len(data) < MKIMAGE_HDR_SIZE + 8:
        raise ValueError("logo.img too short for MediaTek mkimage header")
    magic, payload_size = struct.unpack_from("<II", data, 0)
    magic2 = struct.unpack_from("<I", data, 48)[0]
    name = data[8:40].split(b"\x00", 1)[0].decode("ascii", "replace")
    if magic != MKIMAGE_MAGIC or magic2 != MKIMAGE_EXT_MAGIC or name != "logo":
        raise ValueError(
            f"Unexpected MediaTek logo header: magic=0x{magic:08x} magic2=0x{magic2:08x} name={name!r}"
        )
    block = data[MKIMAGE_HDR_SIZE : MKIMAGE_HDR_SIZE + payload_size]
    num_imgs, total_len = struct.unpack_from("<II", block, 0)
    if num_imgs <= 0 or total_len != payload_size:
        raise ValueError(f"Invalid LOGO resource table: num_imgs={num_imgs}, total_len={total_len}, payload_size={payload_size}")
    offsets = [struct.unpack_from("<I", block, 8 + 4 * i)[0] for i in range(num_imgs)]
    if offsets[0] != 8 + 4 * num_imgs:
        raise ValueError(f"Unexpected first offset 0x{offsets[0]:x} (expected 0x{8 + 4 * num_imgs:x})")
    entries: list[bytes] = []
    for i in range(num_imgs):
        s = offsets[i]
        e = offsets[i + 1] if i + 1 < num_imgs else total_len
        entries.append(bytes(block[s:e]))
    hdr = bytearray(data[:MKIMAGE_HDR_SIZE])
    return hdr, entries, payload_size


def rebuild_mtk_logo(
    stock_data: bytes,
    splash_rgb: Image.Image,
    replace_slots: tuple[int, ...] = (0, 38),
    require_same_as_slot0: bool = True,
) -> tuple[bytes, dict]:
    hdr, entries, stock_payload_size = parse_mtk_logo(stock_data)
    num_imgs = len(entries)
    w, h = splash_rgb.size
    expected_raw_len = w * h * 4

    for slot in replace_slots:
        if not (0 <= slot < num_imgs):
            raise IndexError(f"Splash slot {slot} out of range [0, {num_imgs - 1}]")
        orig_raw = zlib.decompress(entries[slot])
        if len(orig_raw) != expected_raw_len:
            raise ValueError(f"Slot {slot} uncompressed size {len(orig_raw)} != expected {expected_raw_len} ({w}x{h}x4)")
        if require_same_as_slot0 and slot != replace_slots[0]:
            if entries[slot] != entries[replace_slots[0]]:
                raise ValueError(f"Slot {slot} does not match slot {replace_slots[0]} in stock logo.img")

    # Locate first byte after header+payload (cert1/cert2 chain or partition padding)
    stock_payload_end = MKIMAGE_HDR_SIZE + stock_payload_size
    new_comp = zlib.compress(rgb_to_bgra8888_bytes(splash_rgb), level=9)
    new_entries = list(entries)
    for slot in replace_slots:
        new_entries[slot] = new_comp

    # Rebuild LOGO resource table
    header_table_len = 8 + 4 * num_imgs
    offsets: list[int] = []
    cur = header_table_len
    for blob in new_entries:
        offsets.append(cur)
        cur += len(blob)
    new_payload_size = cur
    new_payload_end = MKIMAGE_HDR_SIZE + new_payload_size

    # Ensure we never overwrite trailing cert1/cert2 structures if present
    tail_aligned_start = (stock_payload_end + 15) & ~15
    if new_payload_end > tail_aligned_start:
        # Check if anything exists after stock_payload_end
        tail_nonzero = any(b not in (0, 0xFF) for b in stock_data[stock_payload_end:])
        if tail_nonzero:
            raise RuntimeError(
                f"Patched logo payload ({new_payload_end} B) exceeds stock slot boundary ({tail_aligned_start} B) "
                "before trailing metadata/cert bytes!"
            )
    if new_payload_end > len(stock_data):
        raise RuntimeError(f"Patched logo payload ({new_payload_end} B) exceeds partition size ({len(stock_data)} B)")

    out = bytearray(stock_data)
    # Zero old payload region up to stock_payload_end so no stale compressed residue remains
    for i in range(MKIMAGE_HDR_SIZE, stock_payload_end):
        out[i] = 0xFF

    # Update mkimage header dsize (offset 4)
    struct.pack_into("<I", hdr, 4, new_payload_size)
    out[:MKIMAGE_HDR_SIZE] = hdr

    # Write LOGO resource table + compressed entries
    struct.pack_into("<II", out, MKIMAGE_HDR_SIZE, num_imgs, new_payload_size)
    for i, off in enumerate(offsets):
        struct.pack_into("<I", out, MKIMAGE_HDR_SIZE + 8 + 4 * i, off)
    pos = MKIMAGE_HDR_SIZE + header_table_len
    for blob in new_entries:
        out[pos : pos + len(blob)] = blob
        pos += len(blob)

    assert pos == new_payload_end
    assert len(out) == len(stock_data)

    return bytes(out), {
        "numEntries": num_imgs,
        "replacedSlots": list(replace_slots),
        "stockPayloadBytes": stock_payload_size,
        "newPayloadBytes": new_payload_size,
        "newCompressedSlotBytes": len(new_comp),
        "stockSlot0Bytes": len(entries[replace_slots[0]]),
        "partitionBytes": len(out),
        "width": w,
        "height": h,
        "sha256": hashlib.sha256(out).hexdigest(),
    }


def verify_round_trip(stock_data: bytes, patched_data: bytes, replace_slots: tuple[int, ...] = (0, 38), w: int = 720, h: int = 1612) -> None:
    assert len(stock_data) == len(patched_data), "Partition byte size changed!"
    _, stock_entries, stock_psize = parse_mtk_logo(stock_data)
    _, patched_entries, patched_psize = parse_mtk_logo(patched_data)
    assert len(stock_entries) == len(patched_entries), "Entry count changed!"
    for i in range(len(stock_entries)):
        raw = zlib.decompress(patched_entries[i])
        if i in replace_slots:
            assert len(raw) == w * h * 4, f"Replaced slot {i} size mismatch: {len(raw)}"
            # Check corner pixel is pure #030B0E in BGRA (14, 11, 3, 255)
            assert raw[:4] == bytes((14, 11, 3, 255)), f"Slot {i} corner BGRA mismatch: {raw[:4]!r}"
        else:
            assert hashlib.sha256(patched_entries[i]).digest() == hashlib.sha256(stock_entries[i]).digest(), (
                f"Non-splash slot {i} was modified!"
            )
    # Trailing cert/padding bytes after stock payload end must be identical byte-for-byte
    tail_start = (MKIMAGE_HDR_SIZE + stock_psize + 15) & ~15
    assert patched_data[tail_start:] == stock_data[tail_start:], "Trailing bytes after logo payload changed!"
    assert MKIMAGE_HDR_SIZE + patched_psize <= tail_start or not any(b not in (0, 0xFF) for b in stock_data[MKIMAGE_HDR_SIZE + stock_psize:]), (
        "Patched payload overflowed into tail!"
    )


def main() -> int:
    ap = argparse.ArgumentParser(description="Patch MediaTek logo.img with calm SenviaOS splash")
    ap.add_argument("--in", dest="in_path", required=True, help="Stock MediaTek logo.img input")
    ap.add_argument("--out", dest="out_path", default="", help="Patched logo_senvia.img output")
    ap.add_argument("--width", type=int, default=720)
    ap.add_argument("--height", type=int, default=1612)
    ap.add_argument("--slots", default="0,38", help="Comma-separated slot indices to replace")
    ap.add_argument("--preview-png", default="", help="Optional PNG preview path of rendered splash")
    ap.add_argument("--self-test", action="store_true", help="Run round-trip integrity verification")
    args = ap.parse_args()

    in_path = Path(args.in_path)
    stock_data = in_path.read_bytes()
    slots = tuple(int(s.strip()) for s in args.slots.split(",") if s.strip())
    splash = render_senvia_splash_rgb(args.width, args.height)

    if args.preview_png:
        pp = Path(args.preview_png)
        pp.parent.mkdir(parents=True, exist_ok=True)
        splash.save(pp, format="PNG")

    patched_data, info = rebuild_mtk_logo(stock_data, splash, replace_slots=slots)
    verify_round_trip(stock_data, patched_data, replace_slots=slots, w=args.width, h=args.height)

    if args.self_test:
        with tempfile.TemporaryDirectory(prefix="mtk_logo_test_") as td:
            p = Path(td) / "logo_test.img"
            p.write_bytes(patched_data)
            verify_round_trip(stock_data, p.read_bytes(), replace_slots=slots, w=args.width, h=args.height)
        print(
            f"[patch_mtk_logo] SELF-TEST PASS: {info['numEntries']} slots verified, "
            f"replaced={info['replacedSlots']}, slot0 {info['stockSlot0Bytes']}B -> {info['newCompressedSlotBytes']}B, "
            f"payload {info['stockPayloadBytes']}B -> {info['newPayloadBytes']}B, total={info['partitionBytes']}B"
        )
        if not args.out_path:
            return 0

    if not args.out_path:
        ap.error("--out is required unless --self-test is used")

    out_path = Path(args.out_path)
    out_path.parent.mkdir(parents=True, exist_ok=True)
    out_path.write_bytes(patched_data)
    print(
        f"[patch_mtk_logo] Wrote {out_path} ({info['partitionBytes']} B, "
        f"slots={info['replacedSlots']}, slot_comp={info['newCompressedSlotBytes']} B, "
        f"payload={info['newPayloadBytes']} B vs stock {info['stockPayloadBytes']} B, "
        f"sha256={info['sha256'][:16]}...)"
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
