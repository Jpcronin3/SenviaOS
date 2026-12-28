#!/usr/bin/env python3
"""
SenviaOS ARK-64 Reversible Color-Based Optical Data Transport CLI Codec ("ARKH").

Formal Definition:
  ARK64 is a reversible color-based data encoding in which binary information is transformed
  into a defined set of color states (`binary data -> bit grouping -> color values -> color sequence -> decoding -> original binary data`).
  Canonical ARK64 defines `64 = 2^6 = 4x4x4` distinct triadic RGB color states (`6 bits` per color state),
  scaling across the Triadic RGB Radix Ladder from Base-2 (`2^3 = 8` color states, `3 bits/color`) to the
  Full 24-Bit Color Spectrum (`256^3 = 16,777,216` color states, `24 bits/color`).

Bit-for-bit compatible with Android `SenviaArk64HighResOpticalEngine.kt`:
- Selectable resolution tiers:
    * 256  (STICKER_256) : 256x256   (~188 - 251 KiB/frame)
    * 512  (HD_512)      : 512x512   (~771 KiB - 1.00 MiB/frame)
    * 1024 (FHD_1024)    : 1024x1024 (~2.99 - 3.98 MiB/frame)
    * 2048 (UHD_2048)    : 2048x2048 (~11.98 - 15.97 MiB/frame)
- Channel modes:
    * rgba (32-bit RGBA, 4 B/cell)
    * rgb  (24-bit RGB, 3 B/cell, opaque alpha=255)
- 4-corner asymmetric orientation fiducials (TL=Cyan, TR=Gold, BL=Emerald, BR=Magenta)
- 64-byte self-describing header ("ARKH" + tier + cellPx + bpc + CRC32 + 4-byte XOR parity)
- Deterministic xorshift32 spectral whitening
- Automatic tier, channel-mode, and 0°/90°/180°/270° rotation detection on decode

Zero external dependencies beyond Python stdlib (uses pure-stdlib PNG encoder/decoder via `zlib` + `struct`).
"""
import argparse
import gzip
import json
import math
import os
import shutil
import struct
import subprocess
import sys
import time
import zlib
from dataclasses import dataclass
from pathlib import Path
from typing import List, Optional, Tuple

MAGIC = b"ARKH"
FORMAT_VERSION = 1
HEADER_BYTES = 64
FLAG_WHITENED = 0x0001
FLAG_SPATIAL_REDUNDANCY = 0x0002
WHITEN_SALT = 0xA641D101

CORE_TL = (0, 240, 255)     # Cyan
CORE_TR = (255, 208, 0)     # Gold
CORE_BL = (34, 255, 136)    # Emerald
CORE_BR = (255, 51, 204)    # Magenta

# Triadic RGB Color-State Radix Ladder (bit-for-bit identical to Kotlin `Ark64TriadicColorSpectrum`)
ARK64_COLOR_RADIX_BITS = {
    2: 1,    # Base-2  -> 2^3   = 8 color states (3 bits/color)
    4: 2,    # Base-4  -> 4^3   = 64 canonical ARK64 color states (6 bits/color, 64 = 2^6)
    8: 3,    # Base-8  -> 8^3   = 512 color states (9 bits/color)
    16: 4,   # Base-16 -> 16^3  = 4,096 color states (12 bits/color)
    64: 6,   # Base-64 -> 64^3  = 262,144 color states (18 bits/color)
    256: 8,  # Base-256 -> 256^3 = 16,777,216 full-spectrum color states (24 bits/color)
}


def coprime_golden_stride(total_cells: int) -> int:
    if total_cells <= 2:
        return 1
    cand = int(total_cells * 0.61803398875) | 1
    if cand < 1:
        cand = 1
    while math.gcd(cand, total_cells) != 1:
        cand += 2
        if cand >= total_cells:
            cand = 1
            break
    return cand


def chromatic_phase_mask(seq_idx: int, copy_idx: int, channel_id: int, bits_per_ch: int) -> int:
    mask = (1 << bits_per_ch) - 1
    h = ((seq_idx * 0x9E3779B9) ^ (copy_idx * 0x85EBCA6B) ^ ((channel_id + 1) * 0xC2B2AE35)) & 0xFFFFFFFF
    h ^= (h >> 16)
    h = (h * 0x7FEB352D) & 0xFFFFFFFF
    h ^= (h >> 15)
    return h & mask


def level_to_channel_byte(q: int, bits_per_ch: int, optical_guard_margin: bool = False) -> int:
    max_q = (1 << bits_per_ch) - 1
    if max_q <= 0:
        return 0
    if not optical_guard_margin and bits_per_ch == 8:
        return q & 0xFF
    lo, span = (24, 220) if optical_guard_margin else (0, 255)
    return max(0, min(255, lo + (q * span + (max_q >> 1)) // max_q))


def channel_byte_to_level(byte_val: int, bits_per_ch: int, optical_guard_margin: bool = False) -> int:
    max_q = (1 << bits_per_ch) - 1
    if max_q <= 0:
        return 0
    if not optical_guard_margin and bits_per_ch == 8:
        return max(0, min(255, byte_val))
    lo, span = (24, 220) if optical_guard_margin else (0, 255)
    clamped = max(lo, min(lo + span, byte_val))
    return max(0, min(max_q, ((clamped - lo) * max_q + (span >> 1)) // span))


CANONICAL_ARK64_PALETTE = [
    (
        level_to_channel_byte((v >> 4) & 3, 2, False),
        level_to_channel_byte((v >> 2) & 3, 2, False),
        level_to_channel_byte(v & 3, 2, False),
    )
    for v in range(64)
]


def encode_triadic_color_stream(
    binary_data: bytes,
    total_cells: int,
    bits_per_ch: int = 2,
    optical_guard_margin: bool = False,
) -> List[Tuple[int, int, int]]:
    total_bits = len(binary_data) * 8
    bits_per_color = 3 * bits_per_ch
    c_seq = max(1, (total_bits + bits_per_color - 1) // bits_per_color)
    if c_seq > total_cells:
        raise ValueError(f"Binary payload ({len(binary_data)} B = {c_seq} color states) exceeds {total_cells} color cells")
    band_bits = bits_per_ch * c_seq

    def src_bit(bit_idx: int) -> int:
        if bit_idx >= total_bits:
            return 0
        return (binary_data[bit_idx >> 3] >> (7 - (bit_idx & 7))) & 1

    def extract_band(band_id: int, s_idx: int) -> int:
        base = band_id * band_bits + s_idx * bits_per_ch
        v = 0
        for b in range(bits_per_ch):
            v = (v << 1) | src_bit(base + b)
        return v

    q_r = [extract_band(0, s) for s in range(c_seq)]
    q_g = [extract_band(1, s) for s in range(c_seq)]
    q_b = [extract_band(2, s) for s in range(c_seq)]

    stride = coprime_golden_stride(total_cells)
    out = [(0, 0, 0)] * total_cells
    slot = 0
    for k in range(total_cells):
        s = k % c_seq
        m = k // c_seq
        rq = q_r[s] ^ chromatic_phase_mask(s, m, 0, bits_per_ch)
        gq = q_g[s] ^ chromatic_phase_mask(s, m, 1, bits_per_ch)
        bq = q_b[s] ^ chromatic_phase_mask(s, m, 2, bits_per_ch)
        out[slot] = (
            level_to_channel_byte(rq, bits_per_ch, optical_guard_margin),
            level_to_channel_byte(gq, bits_per_ch, optical_guard_margin),
            level_to_channel_byte(bq, bits_per_ch, optical_guard_margin),
        )
        slot += stride
        if slot >= total_cells:
            slot -= total_cells
    return out


def decode_triadic_color_stream(
    cells_rgb: List[Tuple[int, int, int]],
    expected_bytes: int,
    bits_per_ch: int = 2,
    optical_guard_margin: bool = False,
) -> bytes:
    if expected_bytes <= 0:
        return b""
    total_cells = len(cells_rgb)
    total_bits = expected_bytes * 8
    bits_per_color = 3 * bits_per_ch
    c_seq = max(1, (total_bits + bits_per_color - 1) // bits_per_color)
    band_bits = bits_per_ch * c_seq

    ones_r = [0] * (c_seq * bits_per_ch)
    ones_g = [0] * (c_seq * bits_per_ch)
    ones_b = [0] * (c_seq * bits_per_ch)
    copies = [0] * c_seq

    stride = coprime_golden_stride(total_cells)
    slot = 0
    for k in range(total_cells):
        s = k % c_seq
        m = k // c_seq
        rb, gb, bb = cells_rgb[slot]
        rq = channel_byte_to_level(rb, bits_per_ch, optical_guard_margin) ^ chromatic_phase_mask(s, m, 0, bits_per_ch)
        gq = channel_byte_to_level(gb, bits_per_ch, optical_guard_margin) ^ chromatic_phase_mask(s, m, 1, bits_per_ch)
        bq = channel_byte_to_level(bb, bits_per_ch, optical_guard_margin) ^ chromatic_phase_mask(s, m, 2, bits_per_ch)
        copies[s] += 1
        base = s * bits_per_ch
        for bit in range(bits_per_ch):
            sh = (bits_per_ch - 1) - bit
            if (rq >> sh) & 1:
                ones_r[base + bit] += 1
            if (gq >> sh) & 1:
                ones_g[base + bit] += 1
            if (bq >> sh) & 1:
                ones_b[base + bit] += 1
        slot += stride
        if slot >= total_cells:
            slot -= total_cells

    out = bytearray(expected_bytes)

    def put_bit(bit_idx: int, is_one: bool) -> None:
        if is_one and bit_idx < total_bits:
            out[bit_idx >> 3] |= (1 << (7 - (bit_idx & 7)))

    for s in range(c_seq):
        half = copies[s] >> 1
        base = s * bits_per_ch
        for bit in range(bits_per_ch):
            put_bit(0 * band_bits + base + bit, ones_r[base + bit] > half)
            put_bit(1 * band_bits + base + bit, ones_g[base + bit] > half)
            put_bit(2 * band_bits + base + bit, ones_b[base + bit] > half)
    return bytes(out)


@dataclass(frozen=True)
class ResolutionTier:
    code: int
    dim_px: int
    fiducial_px: int
    margin_px: int
    name: str


TIERS = {
    256: ResolutionTier(0, 256, 18, 2, "STICKER_256"),
    512: ResolutionTier(1, 512, 24, 2, "HD_512"),
    1024: ResolutionTier(2, 1024, 32, 2, "FHD_1024"),
    2048: ResolutionTier(3, 2048, 40, 2, "UHD_2048"),
}
TIER_BY_CODE = {t.code: t for t in TIERS.values()}


def _png_chunk(chunk_type: bytes, data: bytes) -> bytes:
    crc = zlib.crc32(chunk_type + data) & 0xFFFFFFFF
    return struct.pack(">I", len(data)) + chunk_type + data + struct.pack(">I", crc)


def encode_raw_rgba_png(width: int, height: int, rgba: bytes) -> bytes:
    """Fast stdlib RGBA PNG encoder (filter 0 per scanline, zlib level 3 for speed)."""
    stride = width * 4
    # Prefix each scanline with filter byte 0x00
    raw = bytearray(height * (stride + 1))
    mv_src = memoryview(rgba)
    mv_dst = memoryview(raw)
    for y in range(height):
        dst_off = y * (stride + 1)
        raw[dst_off] = 0
        mv_dst[dst_off + 1 : dst_off + 1 + stride] = mv_src[y * stride : (y + 1) * stride]
    ihdr = struct.pack(">IIBBBBB", width, height, 8, 6, 0, 0, 0)
    idat = zlib.compress(bytes(raw), level=3)
    return b"\x89PNG\r\n\x1a\n" + _png_chunk(b"IHDR", ihdr) + _png_chunk(b"IDAT", idat) + _png_chunk(b"IEND", b"")


def _paeth(a: int, b: int, c: int) -> int:
    p = a + b - c
    pa = abs(p - a)
    pb = abs(p - b)
    pc = abs(p - c)
    if pa <= pb and pa <= pc:
        return a
    if pb <= pc:
        return b
    return c


def decode_raw_rgba_png(png_bytes: bytes) -> Tuple[int, int, bytearray]:
    """Stdlib PNG decoder supporting 8-bit RGB (color_type=2) and RGBA (color_type=6)."""
    if len(png_bytes) < 33 or png_bytes[:8] != b"\x89PNG\r\n\x1a\n":
        raise ValueError("Not a valid PNG file")
    pos = 8
    width = height = bit_depth = color_type = 0
    idat_parts: List[bytes] = []
    while pos + 8 <= len(png_bytes):
        length = struct.unpack(">I", png_bytes[pos : pos + 4])[0]
        ctype = png_bytes[pos + 4 : pos + 8]
        cdata = png_bytes[pos + 8 : pos + 8 + length]
        pos += 12 + length
        if ctype == b"IHDR":
            width, height, bit_depth, color_type, _, _, _ = struct.unpack(">IIBBBBB", cdata)
        elif ctype == b"IDAT":
            idat_parts.append(cdata)
        elif ctype == b"IEND":
            break
    if bit_depth != 8 or color_type not in (2, 6):
        raise ValueError(f"Unsupported PNG format (bit_depth={bit_depth}, color_type={color_type})")
    bpp = 4 if color_type == 6 else 3
    stride = width * bpp
    raw = zlib.decompress(b"".join(idat_parts))
    out = bytearray(width * height * 4)
    prev = bytearray(stride)
    cur = bytearray(stride)
    rpos = 0
    for y in range(height):
        flt = raw[rpos]
        rpos += 1
        row = raw[rpos : rpos + stride]
        rpos += stride
        if flt == 0:
            cur[:] = row
        elif flt == 1:
            for i in range(stride):
                left = cur[i - bpp] if i >= bpp else 0
                cur[i] = (row[i] + left) & 0xFF
        elif flt == 2:
            for i in range(stride):
                cur[i] = (row[i] + prev[i]) & 0xFF
        elif flt == 3:
            for i in range(stride):
                left = cur[i - bpp] if i >= bpp else 0
                cur[i] = (row[i] + ((left + prev[i]) >> 1)) & 0xFF
        elif flt == 4:
            for i in range(stride):
                left = cur[i - bpp] if i >= bpp else 0
                up = prev[i]
                ul = prev[i - bpp] if i >= bpp else 0
                cur[i] = (row[i] + _paeth(left, up, ul)) & 0xFF
        else:
            raise ValueError(f"Unsupported PNG scanline filter {flt}")
        prev[:] = cur
        d_off = y * width * 4
        if bpp == 4:
            out[d_off : d_off + width * 4] = cur
        else:
            for x in range(width):
                so = x * 3
                do = d_off + x * 4
                out[do] = cur[so]
                out[do + 1] = cur[so + 1]
                out[do + 2] = cur[so + 2]
                out[do + 3] = 255
    return width, height, out


def is_cell_in_corner_exclusion(cx: int, cy: int, cell_px: int, dim_px: int, guard_px: int) -> bool:
    x0 = cx * cell_px
    y0 = cy * cell_px
    x1 = x0 + cell_px - 1
    y1 = y0 + cell_px - 1
    in_left = x0 < guard_px
    in_right = x1 >= (dim_px - guard_px)
    in_top = y0 < guard_px
    in_bottom = y1 >= (dim_px - guard_px)
    return (in_left and in_top) or (in_right and in_top) or (in_left and in_bottom) or (in_right and in_bottom)


def count_active_cells(tier: ResolutionTier, cell_px: int = 1) -> int:
    grid = tier.dim_px // cell_px
    guard = tier.fiducial_px + tier.margin_px
    excluded_per_corner = (guard + cell_px - 1) // cell_px
    return grid * grid - 4 * excluded_per_corner * excluded_per_corner


def max_payload_bytes(tier: ResolutionTier, bpc: int = 4, cell_px: int = 1) -> int:
    return count_active_cells(tier, cell_px) * bpc - HEADER_BYTES


def _build_header(
    tier: ResolutionTier,
    cell_px: int,
    bpc: int,
    payload_len: int,
    total_file_bytes: int,
    frame_idx: int,
    total_frames: int,
    payload_crc32: int,
    file_name: str,
    flags: int = FLAG_WHITENED,
) -> bytes:
    name_bytes = file_name.encode("utf-8")[:28]
    name_padded = name_bytes.ljust(28, b"\x00")
    body = struct.pack(
        ">4sBBBBIIHHIHH28s",
        MAGIC,
        FORMAT_VERSION,
        tier.code,
        cell_px,
        bpc,
        payload_len,
        total_file_bytes,
        frame_idx,
        total_frames,
        payload_crc32 & 0xFFFFFFFF,
        len(name_bytes),
        flags,
        name_padded,
    )
    assert len(body) == 56
    hdr_crc = zlib.crc32(body) & 0xFFFFFFFF
    with_crc = body + struct.pack(">I", hdr_crc)
    parity = bytearray(4)
    for lane in range(4):
        acc = 0
        for idx in range(lane, 60, 4):
            acc ^= with_crc[idx]
        parity[lane] = acc
    return with_crc + bytes(parity)


def _verify_header_parity(h: bytes) -> bool:
    for lane in range(4):
        acc = 0
        for idx in range(lane, 60, 4):
            acc ^= h[idx]
        if h[60 + lane] != acc:
            return False
    return True


def _xorshift32_stream(seed_crc: int, length: int) -> bytearray:
    state = (seed_crc ^ WHITEN_SALT) & 0xFFFFFFFF
    if state == 0:
        state = 0x5E471A64
    out = bytearray(length)
    for i in range(length):
        state ^= (state << 13) & 0xFFFFFFFF
        state ^= (state >> 17) & 0xFFFFFFFF
        state ^= (state << 5) & 0xFFFFFFFF
        out[i] = (state >> 16) & 0xFF
    return out


def _draw_corner_fiducial(rgba: bytearray, dim: int, ox: int, oy: int, size: int, core_rgb: Tuple[int, int, int]) -> None:
    ring1 = max(2, size // 6)
    ring2 = max(4, size // 3)
    cr, cg, cb = core_rgb
    for dy in range(size):
        row_base = (oy + dy) * dim * 4
        for dx in range(size):
            border = min(dx, size - 1 - dx, dy, size - 1 - dy)
            if border < ring1:
                r, g, b = 248, 250, 255
            elif border < ring2:
                r, g, b = 12, 18, 28
            else:
                r, g, b = cr, cg, cb
            o = row_base + (ox + dx) * 4
            rgba[o] = r
            rgba[o + 1] = g
            rgba[o + 2] = b
            rgba[o + 3] = 255


def rgb332_to_rgb(sym: int) -> Tuple[int, int, int]:
    return (((sym >> 5) & 0x07) * 36, ((sym >> 2) & 0x07) * 36, (sym & 0x03) * 85)


def rgb_to_rgb332(r: int, g: int, b: int) -> int:
    r3 = max(0, min(7, (r + 18) // 36))
    g3 = max(0, min(7, (g + 18) // 36))
    b2 = max(0, min(3, (b + 42) // 85))
    return (r3 << 5) | (g3 << 2) | b2


def _mode_to_bpc(mode: str) -> int:
    if mode == "rgba":
        return 4
    if mode == "rgb":
        return 3
    if mode == "palette8":
        return 1
    raise ValueError(f"Unsupported mode: {mode}")


def encode_frame(
    payload: bytes,
    file_name: str,
    tier_dim: int = 1024,
    mode: str = "rgba",
    cell_px: int = 1,
    frame_idx: int = 0,
    total_frames: int = 1,
    total_file_bytes: Optional[int] = None,
) -> Tuple[bytes, dict]:
    t0 = time.perf_counter()
    tier = TIERS[tier_dim]
    bpc = _mode_to_bpc(mode)
    active = count_active_cells(tier, cell_px)
    max_cap = active * bpc - HEADER_BYTES
    if len(payload) > max_cap:
        raise ValueError(f"Payload ({len(payload)} B) exceeds single-frame capacity ({max_cap} B) for {tier.name}/{mode}")
    if total_file_bytes is None:
        total_file_bytes = len(payload)

    crc = zlib.crc32(payload) & 0xFFFFFFFF
    stream_len = active * bpc
    avail_body = stream_len - HEADER_BYTES
    redundancy_copies = min(255, avail_body // len(payload)) if (len(payload) > 0 and avail_body >= len(payload) * 2) else 1
    flags_val = FLAG_WHITENED | (FLAG_SPATIAL_REDUNDANCY | ((redundancy_copies & 0xFF) << 8) if redundancy_copies > 1 else 0)
    header = _build_header(tier, cell_px, bpc, len(payload), total_file_bytes, frame_idx, total_frames, crc, file_name, flags=flags_val)

    body = bytearray(avail_body)
    replicated_len = len(payload) * redundancy_copies
    for c_idx in range(redundancy_copies):
        off = c_idx * len(payload)
        body[off : off + len(payload)] = payload
    if replicated_len < avail_body:
        for k in range(replicated_len, avail_body):
            body[k] = (k * 73 + 19) & 0xFF
    mask = _xorshift32_stream(crc, len(body))
    for i in range(len(body)):
        body[i] ^= mask[i]
    stream = header + bytes(body)

    dim = tier.dim_px
    rgba = bytearray(b"\x08\x0c\x12\xff" * (dim * dim))
    guard = tier.fiducial_px + tier.margin_px
    grid = dim // cell_px
    excl = (guard + cell_px - 1) // cell_px

    spos = 0
    if cell_px == 1 and bpc == 4:
        # Fast row-slice path for 1px RGBA
        mv_s = memoryview(stream)
        mv_r = memoryview(rgba)
        for y in range(dim):
            if y < excl or y >= dim - excl:
                x_start, x_end = excl, dim - excl
            else:
                x_start, x_end = 0, dim
            span = (x_end - x_start) * 4
            r_off = (y * dim + x_start) * 4
            mv_r[r_off : r_off + span] = mv_s[spos : spos + span]
            spos += span
    else:
        for cy in range(grid):
            in_tb = (cy < excl) or (cy >= grid - excl)
            x_start = excl if in_tb else 0
            x_end = (grid - excl) if in_tb else grid
            for cx in range(x_start, x_end):
                if bpc == 1:
                    r, g, b = rgb332_to_rgb(stream[spos])
                    a = 255
                    spos += 1
                else:
                    r = stream[spos]
                    g = stream[spos + 1]
                    b = stream[spos + 2]
                    a = stream[spos + 3] if bpc == 4 else 255
                    spos += bpc
                py0 = cy * cell_px
                px0 = cx * cell_px
                for dy in range(cell_px):
                    ro = ((py0 + dy) * dim + px0) * 4
                    for dx in range(cell_px):
                        o = ro + dx * 4
                        rgba[o] = r
                        rgba[o + 1] = g
                        rgba[o + 2] = b
                        rgba[o + 3] = a

    f = tier.fiducial_px
    _draw_corner_fiducial(rgba, dim, 0, 0, f, CORE_TL)
    _draw_corner_fiducial(rgba, dim, dim - f, 0, f, CORE_TR)
    _draw_corner_fiducial(rgba, dim, 0, dim - f, f, CORE_BL)
    _draw_corner_fiducial(rgba, dim, dim - f, dim - f, f, CORE_BR)

    png_bytes = encode_raw_rgba_png(dim, dim, bytes(rgba))
    elapsed_ms = (time.perf_counter() - t0) * 1000.0
    meta = {
        "tier": tier.name,
        "dim_px": dim,
        "mode": mode,
        "cell_px": cell_px,
        "payload_bytes": len(payload),
        "max_capacity_bytes": max_cap,
        "png_bytes": len(png_bytes),
        "payload_crc32": f"0x{crc:08X}",
        "redundancy_copies": redundancy_copies,
        "encode_ms": round(elapsed_ms, 2),
    }
    return png_bytes, meta


def rotate_rgba_cw(rgba: bytearray, dim: int, deg_cw: int) -> bytearray:
    """Rotate square RGBA buffer clockwise by 0/90/180/270 degrees (for testing)."""
    if deg_cw % 360 == 0:
        return bytearray(rgba)
    dst = bytearray(len(rgba))
    for y in range(dim):
        for x in range(dim):
            if deg_cw == 90:
                dx, dy = dim - 1 - y, x
            elif deg_cw == 180:
                dx, dy = dim - 1 - x, dim - 1 - y
            elif deg_cw == 270:
                dx, dy = y, dim - 1 - x
            else:
                raise ValueError(f"Unsupported rotation {deg_cw}")
            so = (y * dim + x) * 4
            do = (dy * dim + dx) * 4
            dst[do : do + 4] = rgba[so : so + 4]
    return dst


def _rotate_rgba_ccw(rgba: bytearray, dim: int, deg_cw_of_input: int) -> bytearray:
    if deg_cw_of_input == 0:
        return rgba
    return rotate_rgba_cw(rgba, dim, (360 - deg_cw_of_input) % 360)


def _detect_rotation(rgba: bytearray, tier: ResolutionTier) -> int:
    dim = tier.dim_px
    half = tier.fiducial_px // 2

    def sample(x: int, y: int) -> Tuple[int, int, int]:
        o = (y * dim + x) * 4
        return rgba[o], rgba[o + 1], rgba[o + 2]

    def dist2(a: Tuple[int, int, int], b: Tuple[int, int, int]) -> int:
        return (a[0] - b[0]) ** 2 + (a[1] - b[1]) ** 2 + (a[2] - b[2]) ** 2

    tl = sample(half, half)
    tr = sample(dim - 1 - half, half)
    br = sample(dim - 1 - half, dim - 1 - half)
    bl = sample(half, dim - 1 - half)
    scores = [
        (dist2(tl, CORE_TL) + dist2(tr, CORE_TR), 0),
        (dist2(tr, CORE_TL) + dist2(br, CORE_TR), 90),
        (dist2(br, CORE_TL) + dist2(bl, CORE_TR), 180),
        (dist2(bl, CORE_TL) + dist2(tl, CORE_TR), 270),
    ]
    scores.sort(key=lambda pair: pair[0])
    return scores[0][1]


def decode_rgba_buffer(w: int, h: int, rgba: bytearray, t0: Optional[float] = None) -> Tuple[bytes, dict]:
    if t0 is None:
        t0 = time.perf_counter()
    if w != h or w not in TIERS:
        raise ValueError(f"Unsupported ARK-64 HD frame dimensions {w}x{h}")
    tier = TIERS[w]
    pref_rot = _detect_rotation(rgba, tier)
    rot_order = [pref_rot] + [r for r in (0, 90, 180, 270) if r != pref_rot]

    for rot in rot_order:
        oriented = _rotate_rgba_ccw(rgba, w, rot)
        for cell_px in (1, 2, 4):
            if w % cell_px != 0:
                continue
            guard = tier.fiducial_px + tier.margin_px
            grid = w // cell_px
            excl = (guard + cell_px - 1) // cell_px
            center = cell_px // 2
            for bpc in (4, 3, 1):
                hdr = bytearray()
                for cy in range(grid):
                    in_tb = (cy < excl) or (cy >= grid - excl)
                    x_start = excl if in_tb else 0
                    x_end = (grid - excl) if in_tb else grid
                    for cx in range(x_start, x_end):
                        o = ((cy * cell_px + center) * w + (cx * cell_px + center)) * 4
                        if bpc == 1:
                            hdr.append(rgb_to_rgb332(oriented[o], oriented[o + 1], oriented[o + 2]))
                        else:
                            hdr.extend(oriented[o : o + bpc])
                        if len(hdr) >= HEADER_BYTES:
                            break
                    if len(hdr) >= HEADER_BYTES:
                        break
                hdr_bytes = bytes(hdr[:HEADER_BYTES])
                if hdr_bytes[:4] != MAGIC:
                    continue
                if hdr_bytes[4] != FORMAT_VERSION or hdr_bytes[5] != tier.code:
                    continue
                if hdr_bytes[6] != cell_px or hdr_bytes[7] != bpc:
                    continue
                if not _verify_header_parity(hdr_bytes):
                    continue
                stored_hdr_crc = struct.unpack(">I", hdr_bytes[56:60])[0]
                if (zlib.crc32(hdr_bytes[:56]) & 0xFFFFFFFF) != stored_hdr_crc:
                    continue

                payload_len, total_file_bytes, frame_idx, total_frames, stored_crc, name_len, flags = struct.unpack(
                    ">IIHHIHH", hdr_bytes[8:28]
                )
                file_name = hdr_bytes[28 : 28 + min(28, name_len)].decode("utf-8", errors="replace")

                # Extract payload + any spatial redundant replicas
                has_red = bool(flags & FLAG_SPATIAL_REDUNDANCY)
                raw_copies = max(1, (flags >> 8) & 0xFF) if has_red else 1
                max_fit = max(1, max_payload_bytes(tier, bpc, cell_px) // payload_len) if payload_len > 0 else 1
                copies = min(raw_copies, max_fit)
                need_stream = HEADER_BYTES + payload_len * copies
                if cell_px == 1 and bpc == 4:
                    chunks = []
                    collected = 0
                    mv = memoryview(oriented)
                    for y in range(w):
                        if y < excl or y >= w - excl:
                            xs, xe = excl, w - excl
                        else:
                            xs, xe = 0, w
                        span = (xe - xs) * 4
                        off = (y * w + xs) * 4
                        take = min(span, need_stream - collected)
                        chunks.append(bytes(mv[off : off + take]))
                        collected += take
                        if collected >= need_stream:
                            break
                    raw_stream = b"".join(chunks)
                else:
                    buf = bytearray()
                    for cy in range(grid):
                        in_tb = (cy < excl) or (cy >= grid - excl)
                        xs = excl if in_tb else 0
                        xe = (grid - excl) if in_tb else grid
                        for cx in range(xs, xe):
                            o = ((cy * cell_px + center) * w + (cx * cell_px + center)) * 4
                            if bpc == 1:
                                buf.append(rgb_to_rgb332(oriented[o], oriented[o + 1], oriented[o + 2]))
                            else:
                                buf.extend(oriented[o : o + bpc])
                            if len(buf) >= need_stream:
                                break
                        if len(buf) >= need_stream:
                            break
                    raw_stream = bytes(buf[:need_stream])

                total_ex = payload_len * copies
                all_rep = bytearray(raw_stream[HEADER_BYTES : HEADER_BYTES + total_ex])
                if flags & FLAG_WHITENED:
                    mask = _xorshift32_stream(stored_crc, total_ex)
                    for i in range(total_ex):
                        all_rep[i] ^= mask[i]

                recovered = None
                recovery_mode = "direct"
                for c_idx in range(copies):
                    cand = bytes(all_rep[c_idx * payload_len : (c_idx + 1) * payload_len])
                    if (zlib.crc32(cand) & 0xFFFFFFFF) == stored_crc:
                        recovered = cand
                        recovery_mode = "direct" if c_idx == 0 else f"replica #{c_idx + 1}/{copies}"
                        break

                if recovered is None and copies >= 3 and payload_len > 0:
                    from collections import Counter
                    voted = bytearray(payload_len)
                    for b_idx in range(payload_len):
                        col = [all_rep[c_idx * payload_len + b_idx] for c_idx in range(copies)]
                        voted[b_idx] = Counter(col).most_common(1)[0][0]
                    cand_v = bytes(voted)
                    if (zlib.crc32(cand_v) & 0xFFFFFFFF) == stored_crc:
                        recovered = cand_v
                        recovery_mode = f"majority-vote ({copies}x)"

                if recovered is None:
                    calc_crc = zlib.crc32(all_rep[:payload_len]) & 0xFFFFFFFF
                    raise ValueError(f"Payload CRC32 mismatch across {copies} replica(s) (expected 0x{stored_crc:08X}, got 0x{calc_crc:08X})")
                elapsed_ms = (time.perf_counter() - t0) * 1000.0
                return recovered, {
                    "tier": tier.name,
                    "dim_px": w,
                    "mode": "rgba" if bpc == 4 else ("rgb" if bpc == 3 else "palette8"),
                    "cell_px": cell_px,
                    "rotation_deg": rot,
                    "file_name": file_name,
                    "frame_index": frame_idx,
                    "total_frames": total_frames,
                    "payload_bytes": payload_len,
                    "total_file_bytes": total_file_bytes,
                    "payload_crc32": f"0x{stored_crc:08X}",
                    "redundancy_copies": copies,
                    "recovery_mode": recovery_mode,
                    "decode_ms": round(elapsed_ms, 2),
                }
    raise ValueError("No valid ARK-64 HD ('ARKH') frame found in buffer")


def decode_frame(png_bytes: bytes) -> Tuple[bytes, dict]:
    t0 = time.perf_counter()
    w, h, rgba = decode_raw_rgba_png(png_bytes)
    return decode_rgba_buffer(w, h, rgba, t0)


def _gif_lzw_encode(indices: bytes) -> bytes:
    clear_code, eoi_code = 256, 257
    code_size, next_code = 9, 258
    table = {}
    bit_buf = bit_cnt = 0
    raw_out = bytearray()

    def emit(code: int, width: int) -> None:
        nonlocal bit_buf, bit_cnt
        bit_buf |= code << bit_cnt
        bit_cnt += width
        while bit_cnt >= 8:
            raw_out.append(bit_buf & 0xFF)
            bit_buf >>= 8
            bit_cnt -= 8

    emit(clear_code, code_size)
    if indices:
        prefix = indices[0]
        for b in indices[1:]:
            key = (prefix << 8) | b
            hit = table.get(key)
            if hit is not None:
                prefix = hit
            else:
                emit(prefix, code_size)
                if next_code < 4096:
                    table[key] = next_code
                    next_code += 1
                    if next_code > (1 << code_size) and code_size < 12:
                        code_size += 1
                else:
                    emit(clear_code, code_size)
                    table.clear()
                    code_size, next_code = 9, 258
                prefix = b
        emit(prefix, code_size)
    emit(eoi_code, code_size)
    if bit_cnt > 0:
        raw_out.append(bit_buf & 0xFF)
    blocks = bytearray([8])
    for pos in range(0, len(raw_out), 255):
        chunk = raw_out[pos : pos + 255]
        blocks.append(len(chunk))
        blocks.extend(chunk)
    blocks.append(0)
    return bytes(blocks)


def encode_animated_gif(
    raw_bytes: bytes,
    file_name: str,
    tier_dim: int = 512,
    cell_px: int = 1,
    delay_cs: int = 12,
) -> Tuple[bytes, dict]:
    t0 = time.perf_counter()
    tier = TIERS[tier_dim]
    cap = max_payload_bytes(tier, 1, cell_px)
    total_frames = max(1, math.ceil(len(raw_bytes) / cap)) if len(raw_bytes) > 0 else 1
    gct = bytearray()
    for k in range(256):
        gct.extend(rgb332_to_rgb(k))
    gif = bytearray(b"GIF89a")
    gif.extend(struct.pack("<HHBBB", tier_dim, tier_dim, 0xF7, 0, 0))
    gif.extend(gct)
    gif.extend(b"\x21\xFF\x0BNETSCAPE2.0\x03\x01\x00\x00\x00")

    for f_idx in range(total_frames):
        chunk = raw_bytes[f_idx * cap : (f_idx + 1) * cap]
        png_b, _ = encode_frame(
            chunk,
            file_name=file_name,
            tier_dim=tier_dim,
            mode="palette8",
            cell_px=cell_px,
            frame_idx=f_idx,
            total_frames=total_frames,
            total_file_bytes=len(raw_bytes),
        )
        _, _, rgba = decode_raw_rgba_png(png_b)
        idx_buf = bytearray(tier_dim * tier_dim)
        for p_i in range(tier_dim * tier_dim):
            o = p_i * 4
            idx_buf[p_i] = rgb_to_rgb332(rgba[o], rgba[o + 1], rgba[o + 2])
        gif.extend(struct.pack("<BBBBHBB", 0x21, 0xF9, 0x04, 0x04, max(2, delay_cs), 0, 0))
        gif.extend(struct.pack("<BHHHHB", 0x2C, 0, 0, tier_dim, tier_dim, 0))
        gif.extend(_gif_lzw_encode(bytes(idx_buf)))
    gif.append(0x3B)
    return bytes(gif), {
        "container": "GIF89a",
        "tier": tier.name,
        "dim_px": tier_dim,
        "frames": total_frames,
        "total_file_bytes": len(raw_bytes),
        "gif_bytes": len(gif),
        "encode_ms": round((time.perf_counter() - t0) * 1000.0, 2),
    }


def decode_animated_gif(gif_bytes: bytes) -> Tuple[bytes, dict]:
    t0 = time.perf_counter()
    if len(gif_bytes) < 14 or gif_bytes[:6] not in (b"GIF87a", b"GIF89a"):
        raise ValueError("Not a valid GIF87a/GIF89a file")
    sw, sh, packed, _, _ = struct.unpack("<HHBBB", gif_bytes[6:13])
    pos = 13
    gct = None
    if packed & 0x80:
        gct_n = 1 << ((packed & 0x07) + 1)
        gct = gif_bytes[pos : pos + gct_n * 3]
        pos += gct_n * 3
    canvas = bytearray(sw * sh * 4)
    has_trans = False
    trans_idx = -1
    by_idx = {}
    first_meta = None
    while pos < len(gif_bytes):
        sep = gif_bytes[pos]
        pos += 1
        if sep == 0x3B:
            break
        elif sep == 0x21:
            label = gif_bytes[pos]
            pos += 1
            if label == 0xF9 and pos < len(gif_bytes) and gif_bytes[pos] == 4:
                has_trans = bool(gif_bytes[pos + 1] & 0x01)
                trans_idx = gif_bytes[pos + 4]
            while pos < len(gif_bytes):
                blen = gif_bytes[pos]
                pos += 1
                if blen == 0:
                    break
                pos += blen
        elif sep == 0x2C:
            left, top, fw, fh, ipacked = struct.unpack("<HHHHB", gif_bytes[pos : pos + 9])
            pos += 9
            pal = gct
            if ipacked & 0x80:
                lct_n = 1 << ((ipacked & 0x07) + 1)
                pal = gif_bytes[pos : pos + lct_n * 3]
                pos += lct_n * 3
            min_cs = gif_bytes[pos]
            pos += 1
            cat = bytearray()
            while pos < len(gif_bytes):
                blen = gif_bytes[pos]
                pos += 1
                if blen == 0:
                    break
                cat.extend(gif_bytes[pos : pos + blen])
                pos += blen
            clear_c = 1 << min_cs
            eoi_c = clear_c + 1
            cs = min_cs + 1
            nc = eoi_c + 1
            pref = [-1] * 4096
            suff = [0] * 4096
            for i in range(clear_c):
                suff[i] = i
            bb = bc = bp = 0
            nb = len(cat)
            out_idx = bytearray()
            prev_c = -1
            first_ch = 0
            stk = bytearray(4096)
            need = fw * fh
            while len(out_idx) < need:
                while bc < cs and bp < nb:
                    bb |= cat[bp] << bc
                    bc += 8
                    bp += 1
                if bc < cs:
                    break
                code = bb & ((1 << cs) - 1)
                bb >>= cs
                bc -= cs
                if code == clear_c:
                    cs = min_cs + 1
                    nc = eoi_c + 1
                    prev_c = -1
                    continue
                if code == eoi_c:
                    break
                if code < nc:
                    cur, top_s = code, 0
                elif code == nc and prev_c != -1:
                    stk[0] = first_ch
                    cur, top_s = prev_c, 1
                else:
                    break
                while cur >= clear_c:
                    stk[top_s] = suff[cur]
                    top_s += 1
                    cur = pref[cur]
                first_ch = suff[cur]
                stk[top_s] = first_ch
                top_s += 1
                for k in range(top_s - 1, -1, -1):
                    out_idx.append(stk[k])
                if prev_c != -1 and nc < 4096:
                    pref[nc] = prev_c
                    suff[nc] = first_ch
                    nc += 1
                    if nc == (1 << cs) and cs < 12:
                        cs += 1
                prev_c = code
            for p_i in range(min(len(out_idx), fw * fh)):
                idx_val = out_idx[p_i]
                if has_trans and idx_val == trans_idx:
                    continue
                c_idx = idx_val * 3
                px = left + (p_i % fw)
                py = top + (p_i // fw)
                o = (py * sw + px) * 4
                canvas[o] = pal[c_idx]
                canvas[o + 1] = pal[c_idx + 1]
                canvas[o + 2] = pal[c_idx + 2]
                canvas[o + 3] = 255
            payload, meta = decode_rgba_buffer(sw, sh, bytearray(canvas))
            by_idx[meta["frame_index"]] = payload
            if first_meta is None:
                first_meta = meta
            has_trans = False
            trans_idx = -1
    if not by_idx or first_meta is None:
        raise ValueError("No valid ARK-64 frames decoded from GIF")
    total_f = first_meta["total_frames"]
    missing = [i + 1 for i in range(total_f) if i not in by_idx]
    if missing:
        raise ValueError(f"Incomplete GIF stream: missing frames {missing}")
    combined = b"".join(by_idx[i] for i in range(total_f))
    return combined, {
        "container": "GIF89a",
        "file_name": first_meta["file_name"],
        "frames": total_f,
        "total_bytes": len(combined),
        "decode_ms": round((time.perf_counter() - t0) * 1000.0, 2),
    }


def encode_ffmpeg_video(
    raw_bytes: bytes,
    file_name: str,
    out_path: Path,
    tier_dim: int = 512,
    cell_px: int = 1,
    fps: int = 10,
) -> dict:
    t0 = time.perf_counter()
    ff = shutil.which("ffmpeg")
    ext = out_path.suffix.lower()
    if ext == ".gif" and not ff:
        gif_b, meta = encode_animated_gif(raw_bytes, file_name, tier_dim=tier_dim, cell_px=cell_px)
        out_path.write_bytes(gif_b)
        return meta
    if not ff:
        raise RuntimeError("ffmpeg binary not found on PATH")
    mode = "rgb" if ext == ".mkv" else "palette8"
    bpc = _mode_to_bpc(mode)
    cap = max_payload_bytes(TIERS[tier_dim], bpc, cell_px)
    total_frames = max(1, math.ceil(len(raw_bytes) / cap)) if len(raw_bytes) > 0 else 1
    raw_rgba_stream = bytearray()
    for f_idx in range(total_frames):
        chunk = raw_bytes[f_idx * cap : (f_idx + 1) * cap]
        png_b, _ = encode_frame(
            chunk,
            file_name=file_name,
            tier_dim=tier_dim,
            mode=mode,
            cell_px=cell_px,
            frame_idx=f_idx,
            total_frames=total_frames,
            total_file_bytes=len(raw_bytes),
        )
        _, _, rgba = decode_raw_rgba_png(png_b)
        raw_rgba_stream.extend(rgba)
    if ext == ".gif":
        cmd = [
            ff, "-y", "-v", "error",
            "-f", "rawvideo", "-pix_fmt", "rgba", "-s", f"{tier_dim}x{tier_dim}", "-r", str(fps), "-i", "-",
            "-vf", "split[s0][s1];[s0]palettegen=max_colors=256:reserve_transparent=0:stats_mode=single[p];[s1][p]paletteuse=dither=none:diff_mode=none",
            "-gifflags", "-transdiff-offsetting",
            str(out_path),
        ]
    elif ext == ".mkv":
        cmd = [
            ff, "-y", "-v", "error",
            "-f", "rawvideo", "-pix_fmt", "rgba", "-s", f"{tier_dim}x{tier_dim}", "-r", str(fps), "-i", "-",
            "-c:v", "png", str(out_path),
        ]
    else:
        cmd = [
            ff, "-y", "-v", "error",
            "-f", "rawvideo", "-pix_fmt", "rgba", "-s", f"{tier_dim}x{tier_dim}", "-r", str(fps), "-i", "-",
            "-c:v", "libx264", "-crf", "0", "-pix_fmt", "yuv444p", str(out_path),
        ]
    subprocess.run(cmd, input=bytes(raw_rgba_stream), check=True)
    return {
        "container": f"FFmpeg({ext})",
        "frames": total_frames,
        "dim_px": tier_dim,
        "total_file_bytes": len(raw_bytes),
        "stream_bytes": out_path.stat().st_size,
        "encode_ms": round((time.perf_counter() - t0) * 1000.0, 2),
    }


def decode_media_container(media_path: Path) -> Tuple[bytes, dict]:
    t0 = time.perf_counter()
    ext = media_path.suffix.lower()
    if ext == ".png":
        return decode_frame(media_path.read_bytes())
    if ext == ".gif":
        return decode_animated_gif(media_path.read_bytes())
    ff = shutil.which("ffmpeg")
    if not ff:
        raise RuntimeError("ffmpeg required to decode video stream container")
    for dim in (256, 512, 1024, 2048):
        frame_sz = dim * dim * 4
        proc = subprocess.run(
            [ff, "-v", "error", "-i", str(media_path), "-f", "rawvideo", "-pix_fmt", "rgba", "-"],
            capture_output=True,
        )
        raw = proc.stdout
        if proc.returncode != 0 or len(raw) < frame_sz or (len(raw) % frame_sz) != 0:
            continue
        n_frames = len(raw) // frame_sz
        by_idx = {}
        first_meta = None
        for i in range(n_frames):
            try:
                chunk, meta = decode_rgba_buffer(dim, dim, bytearray(raw[i * frame_sz : (i + 1) * frame_sz]))
                by_idx[meta["frame_index"]] = chunk
                if first_meta is None:
                    first_meta = meta
            except Exception:
                continue
        if first_meta is not None:
            tot = first_meta["total_frames"]
            if all(k in by_idx for k in range(tot)):
                combined = b"".join(by_idx[k] for k in range(tot))
                return combined, {
                    "container": f"FFmpeg({ext})",
                    "file_name": first_meta["file_name"],
                    "frames": tot,
                    "total_bytes": len(combined),
                    "decode_ms": round((time.perf_counter() - t0) * 1000.0, 2),
                }
    raise ValueError(f"Could not decode ARK-64 video stream from {media_path}")


def collect_plaque_into_vault(png_path: Path, vault_root: Path) -> dict:
    payload, meta = decode_frame(png_path.read_bytes())
    fname = meta["file_name"] or "upgrade_package.bin"
    total = max(1, int(meta["total_frames"]))
    idx = int(meta["frame_index"])
    tot_bytes = int(meta["total_file_bytes"])
    safe_slug = "".join(c if (c.isalnum() or c in "._-") else "_" for c in fname) + f"_{total}f_{tot_bytes}b"
    cdir = vault_root / safe_slug
    cdir.mkdir(parents=True, exist_ok=True)
    (cdir / f"frame_{idx:04d}.part").write_bytes(payload)
    missing = [i + 1 for i in range(total) if not (cdir / f"frame_{i:04d}.part").is_file()]
    complete = len(missing) == 0
    extracted_path = ""
    if complete:
        combined = b"".join((cdir / f"frame_{i:04d}.part").read_bytes() for i in range(total))
        upg_dir = vault_root / "extracted_upgrades"
        upg_dir.mkdir(parents=True, exist_ok=True)
        dst = upg_dir / fname
        dst.write_bytes(combined)
        extracted_path = str(dst)
    report = {
        "collection_slug": safe_slug,
        "package_file_name": fname,
        "added_plaque": idx + 1,
        "collected_count": total - len(missing),
        "total_frames": total,
        "missing_plaques": missing,
        "complete": complete,
        "extracted_upgrade_path": extracted_path,
    }
    (cdir / "collection_manifest.json").write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")
    return report


def compile_18000_axiom_package_gz() -> bytes:
    tiers = [
        ("foundation.logic", "LOG", "Syllogistic & Predicate Proof Invariant", "(P_k => Q_k) && (Q_k => R_k) => (P_k => R_k)"),
        ("foundation.algebra", "ALG", "Spectral Trace-Determinant & Inner Bound", "tr(A_k) = sum lambda_i ; |<u,v>|^2 <= <u,u><v,v>"),
        ("foundation.geometry", "GEO", "Euclidean Metric & Archimedean Pi Harmonic", "n*sin(pi/n) < pi < n*tan(pi/n)"),
        ("foundation.calculus", "CALC", "Fundamental Integral & Divergence Balance", "int_V div(F_k) dV = oint_dV (F_k . n) dS"),
        ("foundation.si_units", "SI7", "7-D SI Base Dimensional & Buckingham-Pi Gate", "dim(LHS_k) == dim(RHS_k) in [M,L,T,I,Theta,N,J]"),
        ("physics.classical", "MECH", "Euler-Lagrange & Orbital Conservation", "d/dt(dL_k/dq_dot) - dL_k/dq = Q_k"),
        ("physics.waves_optics", "WAVE", "Helmholtz Dispersion & Snell Refraction", "n_1*sin(theta_1) = n_2*sin(theta_2) ; w = c*k"),
        ("physics.fluids", "FLUID", "Navier-Stokes & Kutta-Joukowski Circulation", "L'_k = rho * V_inf * Gamma_k"),
        ("physics.thermodynamics", "THERM", "Gibbs Free Energy & Radiative Exchange", "dG_k = dH_k - T*dS_k <= 0"),
        ("physics.electromagnetics", "EMAG", "Maxwell Curl & Complex RLC Resonance", "curl(B_k) = mu_0*J_k + mu_0*eps_0*dE_k/dt"),
        ("physics.modern", "QREL", "Minkowski 4-Momentum & Schrodinger Evolution", "E_k^2 - (p_k*c)^2 = (m_0*c^2)^2"),
        ("science.chem_bio_eng", "CBIO", "Arrhenius Kinetics & Closed-Loop PID Margin", "k(T) = A_k * exp(-E_a / (R*T))"),
    ]
    lines = ["#SENVIA_AXIOM_18K_V1\tcount=18000"]
    for seq in range(1, 18001):
        dom, pref, fam, eq = tiers[(seq - 1) % len(tiers)]
        order = ((seq - 1) // len(tiers)) + 1
        sym = eq.replace("_k", f"_{order}")
        lines.append(
            f"axiom:s18k-{seq:05d}\t{pref}_{seq:05d} — {fam} (Order #{order})\t{dom}\t{sym}\t"
            f"Sovereign 18k First-Principles Corpus [{pref}_{seq:05d}, tier={dom}]: enforces `{sym}`."
        )
    return gzip.compress(("\n".join(lines) + "\n").encode("utf-8"), compresslevel=9)


def run_benchmark() -> int:
    print("=== SenviaOS ARK-64 High-Resolution Optical Codec Benchmark ===")
    print(f"{'Tier':<12} {'Dim':<10} {'Mode':<6} {'Max Cap':>11} {'Test B':>10} {'Enc ms':>8} {'Dec ms':>8} {'Rot Test':<10} {'Status'}")
    for dim in (256, 512, 1024, 2048):
        tier = TIERS[dim]
        for mode in ("rgba", "rgb"):
            bpc = 4 if mode == "rgba" else 3
            cap = max_payload_bytes(tier, bpc, 1)
            # Use representative payload sizes up to 512 KiB for fast, exact verification
            test_size = min(cap, 65536 if dim <= 512 else 262144)
            sample = os.urandom(test_size)
            png, emeta = encode_frame(sample, f"bench_{dim}_{mode}.bin", tier_dim=dim, mode=mode)
            dec_bytes, dmeta = decode_frame(png)
            assert dec_bytes == sample, f"Round-trip mismatch at {dim}/{mode}"
            rot_status = "0° OK"
            if dim <= 512 and mode == "rgba":
                # Also verify 90°, 180°, 270° rotated PNG auto-detection
                w, _, rgba = decode_raw_rgba_png(png)
                for deg in (90, 180, 270):
                    rot_png = encode_raw_rgba_png(w, w, bytes(rotate_rgba_cw(rgba, w, deg)))
                    r_bytes, r_meta = decode_frame(rot_png)
                    assert r_bytes == sample and r_meta["rotation_deg"] == deg, f"Rotation {deg}° failed"
                rot_status = "0/90/180/270"
            cap_str = f"{cap / 1_048_576:.2f} MiB" if cap >= 1_048_576 else f"{cap / 1024:.1f} KiB"
            print(
                f"{tier.name:<12} {f'{dim}x{dim}':<10} {mode.upper():<6} {cap_str:>11} {test_size:>10} "
                f"{emeta['encode_ms']:>8.1f} {dmeta['decode_ms']:>8.1f} {rot_status:<10} PASS"
            )
    print("ALL 8 TIER/MODE ROUND-TRIPS + 4-ORIENTATION ROTATIONS PASSED (BYTE-EXACT).")
    return 0


def main() -> int:
    ap = argparse.ArgumentParser(description="SenviaOS ARK-64 High-Resolution Optical PNG Codec")
    ap.add_argument("--encode", metavar="INPUT_FILE", help="Encode input file into ARK-64 HD PNG")
    ap.add_argument("--decode", metavar="INPUT_PNG", help="Decode ARK-64 HD PNG back to file")
    ap.add_argument("-o", "--output", metavar="OUTPUT_PATH", help="Output PNG (for --encode) or decoded file (for --decode)")
    ap.add_argument("--tier", type=int, choices=[256, 512, 1024, 2048], default=1024, help="Image resolution tier (default: 1024)")
    ap.add_argument("--mode", choices=["rgba", "rgb", "palette8"], default="rgba", help="Channel packing mode (default: rgba)")
    ap.add_argument("--cell-px", type=int, choices=[1, 2, 4], default=1, help="Cell size in pixels (default: 1)")
    ap.add_argument("--encode-gif", metavar="INPUT_FILE", help="Encode large file into single multi-frame Animated .ark64.gif")
    ap.add_argument("--encode-video", metavar="INPUT_FILE", help="Encode large file via FFmpeg into .ark64.mp4 / .ark64.mkv / .ark64.gif")
    ap.add_argument("--decode-media", metavar="MEDIA_FILE", help="Decode multi-frame .ark64.gif / .ark64.mp4 / .ark64.mkv stream")
    ap.add_argument("--collect", metavar="PLAQUE_PNG", help="Collect an individual ARK-64 PNG plaque into cumulative Steward vault")
    ap.add_argument("--vault", metavar="VAULT_DIR", default="/tmp/senvia_steward_vault", help="Cumulative Steward vault directory")
    ap.add_argument("--compile-18k-axioms", metavar="OUT_GZ", help="Compile the 18,000-Axiom Sovereign Knowledge Package (.ark18k.gz)")
    ap.add_argument("--decode-dir", metavar="DIR", help="Auto-scan directory for grouped ARK-64 HD multi-frame PNGs and reassemble them")
    ap.add_argument("--benchmark", action="store_true", help="Run full 256/512/1024/2048 + rotation verification benchmark")
    args = ap.parse_args()

    if args.compile_18k_axioms:
        gz = compile_18000_axiom_package_gz()
        out_p = Path(args.compile_18k_axioms)
        out_p.write_bytes(gz)
        print(f"COMPILED 18,000 AXIOMS -> {out_p} ({len(gz)} bytes)")
        return 0

    if args.encode_gif:
        inp = Path(args.encode_gif)
        gif_b, meta = encode_animated_gif(inp.read_bytes(), inp.name, tier_dim=args.tier, cell_px=args.cell_px)
        out_p = Path(args.output) if args.output else inp.with_suffix(inp.suffix + ".ark64.gif")
        out_p.write_bytes(gif_b)
        print(f"ENCODED GIF -> {out_p} ({meta})")
        return 0

    if args.encode_video:
        inp = Path(args.encode_video)
        out_p = Path(args.output) if args.output else inp.with_suffix(inp.suffix + ".ark64.mp4")
        meta = encode_ffmpeg_video(inp.read_bytes(), inp.name, out_p, tier_dim=args.tier, cell_px=args.cell_px)
        print(f"ENCODED VIDEO -> {out_p} ({meta})")
        return 0

    if args.decode_media:
        inp = Path(args.decode_media)
        payload, meta = decode_media_container(inp)
        out_p = Path(args.output) if args.output else Path(meta["file_name"] or "decoded_stream.bin")
        out_p.write_bytes(payload)
        print(f"DECODED STREAM -> {out_p} ({meta})")
        return 0

    if args.collect:
        rep = collect_plaque_into_vault(Path(args.collect), Path(args.vault))
        print(f"STEWARD SATCHEL -> {json.dumps(rep)}")
        return 0

    if args.benchmark:
        return run_benchmark()

    if args.encode:
        inp = Path(args.encode)
        raw = inp.read_bytes()
        png_bytes, meta = encode_frame(raw, inp.name, tier_dim=args.tier, mode=args.mode, cell_px=args.cell_px)
        out_path = Path(args.output) if args.output else inp.with_suffix(inp.suffix + f".ark64_{args.tier}.png")
        out_path.write_bytes(png_bytes)
        print(f"ENCODED -> {out_path} ({meta})")
        return 0

    if args.decode_dir:
        dpath = Path(args.decode_dir)
        groups = {}
        for png_file in sorted(dpath.glob("*.png")):
            try:
                payload, meta = decode_frame(png_file.read_bytes())
                key = (meta["file_name"], meta["total_frames"])
                groups.setdefault(key, {})[meta["frame_index"]] = payload
            except Exception:
                continue
        if not groups:
            print(f"No valid ARK-64 HD frames found in {dpath}")
            return 1
        out_root = Path(args.output) if args.output else dpath / "decoded"
        out_root.mkdir(parents=True, exist_ok=True)
        for (fname, total), parts in groups.items():
            if len(parts) < total:
                print(f"INCOMPLETE GROUP {fname}: {len(parts)}/{total} frames")
                continue
            combined = b"".join(parts[i] for i in range(total))
            dst = out_root / (fname or "reassembled.bin")
            dst.write_bytes(combined)
            print(f"REASSEMBLED GROUP ({total}/{total} frames, {len(combined)} B) -> {dst}")
        return 0

    if args.decode:
        inp = Path(args.decode)
        payload, meta = decode_frame(inp.read_bytes())
        out_path = Path(args.output) if args.output else Path(meta["file_name"] or "decoded.bin")
        out_path.write_bytes(payload)
        print(f"DECODED -> {out_path} ({meta})")
        return 0

    ap.print_help()
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
