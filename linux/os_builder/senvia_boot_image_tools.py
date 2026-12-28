#!/usr/bin/env python3
"""
SenviaOS v1.8.2 — Pure-Python Boot Image Builder & Independent Structural Boot-Chain Verifier.

Provides zero-dependency stdlib builders & verifiers so SenviaOS Linux distributions produce
genuine BIOS + UEFI + MBR bootable images on macOS/Linux even when `xorriso`/`mtools` are absent:
  1. build_fat_image()                  — FAT16 (ESP `efiboot.img`) & FAT32 (RPi SD) with VFAT LFN
  2. verify_fat_image()                 — Independent BPB + FAT chain + LFN reader/extractor
  3. build_mbr_sd_image()               — MBR (0x55AA, type 0x0C LBA @ 2048) + FAT32 RPi SD `.img`
  4. build_bootable_iso9660_eltorito()  — ECMA-119 ISO-9660 + Joliet UCS-2 + El Torito Dual BIOS/UEFI + Hybrid MBR
  5. verify_distro_boot_chain()         — Independent binary verifier checking headers INSIDE final ISO / SD `.img`
"""
from __future__ import annotations

import gzip
import hashlib
import io
import json
import lzma
import math
import os
import re
import shutil
import struct
import tempfile
import zlib
from pathlib import Path

SECTOR_ISO = 2048
SECTOR_FAT = 512

SQFS_COMP_NAMES = {1: "gzip", 2: "lzo", 3: "lzma", 4: "xz", 5: "lz4", 6: "zstd"}
ELF_MACHINES = {3: "i386", 62: "x86_64", 183: "aarch64"}


def _lfn_checksum(short11: bytes) -> int:
    s = 0
    for b in short11:
        s = (((s & 1) << 7) | (s >> 1)) + b
        s &= 0xFF
    return s


def _sanitize_83_token(raw: str, max_len: int) -> str:
    cleaned = re.sub(r"[^A-Z0-9_]", "_", raw.upper())
    cleaned = cleaned.strip("_") or "SENVIA"
    return cleaned[:max_len]


def _make_unique_short_name(name: str, used: set[bytes]) -> bytes:
    if "." in name and not name.startswith("."):
        base_raw, ext_raw = name.rsplit(".", 1)
    else:
        base_raw, ext_raw = name, ""
    base = _sanitize_83_token(base_raw, 8)
    ext = _sanitize_83_token(ext_raw, 3) if ext_raw else ""
    cand = f"{base:<8}{ext:<3}".encode("ascii")
    if cand not in used and name.upper() == (f"{base}.{ext}" if ext else base) and len(base_raw) <= 8 and len(ext_raw) <= 3:
        used.add(cand)
        return cand
    for idx in range(1, 9999):
        suffix = f"~{idx}"
        prefix = base[: max(1, 8 - len(suffix))]
        cand = f"{prefix + suffix:<8}{ext:<3}".encode("ascii")
        if cand not in used:
            used.add(cand)
            return cand
    raise RuntimeError(f"Unable to allocate unique 8.3 name for {name}")


def _make_lfn_entries(name: str, short11: bytes) -> list[bytes]:
    cksum = _lfn_checksum(short11)
    enc = name.encode("utf-16-le") + b"\x00\x00"
    rem = len(enc) % 26
    if rem:
        enc += b"\xFF" * (26 - rem)
    chunks = [enc[i : i + 26] for i in range(0, len(enc), 26)]
    out: list[bytes] = []
    total = len(chunks)
    for idx in range(total, 0, -1):
        seq = idx | (0x40 if idx == total else 0)
        ch = chunks[idx - 1]
        entry = struct.pack("<B10sBBB12sH4s", seq, ch[0:10], 0x0F, 0, cksum, ch[10:22], 0, ch[22:26])
        out.append(entry)
    return out


def _make_sfn_entry(short11: bytes, attr: int, first_cluster: int, file_size: int) -> bytes:
    hi = (first_cluster >> 16) & 0xFFFF
    lo = first_cluster & 0xFFFF
    # Fixed deterministic timestamp (2026-01-01 00:00:00)
    dos_time = 0
    dos_date = ((2026 - 1980) << 9) | (1 << 5) | 1
    return struct.pack(
        "<11sBBBHHHHHHHI",
        short11,
        attr,
        0,
        0,
        dos_time,
        dos_date,
        dos_date,
        hi,
        dos_time,
        dos_date,
        lo,
        file_size,
    )


def _walk_tree_entries(src_dir: Path) -> tuple[list[Path], list[Path]]:
    dirs: list[Path] = []
    files: list[Path] = []
    for p in sorted(src_dir.rglob("*")):
        if p.is_symlink():
            if p.is_file():
                files.append(p)
        elif p.is_dir():
            dirs.append(p)
        elif p.is_file():
            files.append(p)
    return dirs, files


def build_fat_image(
    src_dir: Path,
    out_img: Path,
    fat_type: int = 16,
    volume_label: str = "SENVIA_BOOT",
    size_mb: int | None = None,
) -> dict:
    """Builds a deterministic FAT16 (ESP) or FAT32 (RPi SD) image with full VFAT LFN support."""
    if fat_type not in (16, 32):
        raise ValueError(f"Unsupported fat_type={fat_type} (expected 16 or 32)")

    dirs, files = _walk_tree_entries(src_dir)
    total_file_bytes = sum(f.stat().st_size for f in files)

    if fat_type == 16:
        spc = 4  # 2 KB clusters
        reserved = 1
        root_entries = 512
        root_dir_sectors = (root_entries * 32) // SECTOR_FAT
        min_mb = max(8, math.ceil((total_file_bytes + 4 * 1024 * 1024) / (1024 * 1024)))
        chosen_mb = max(size_mb or min_mb, min_mb)
        total_sectors = (chosen_mb * 1024 * 1024) // SECTOR_FAT
        # Compute fat_size iteratively
        fat_sectors = 1
        for _ in range(8):
            data_sectors = total_sectors - reserved - 2 * fat_sectors - root_dir_sectors
            clusters = data_sectors // spc
            fat_sectors = math.ceil(((clusters + 2) * 2) / SECTOR_FAT)
        data_sectors = total_sectors - reserved - 2 * fat_sectors - root_dir_sectors
        clusters = data_sectors // spc
        if not (4085 <= clusters <= 65524):
            spc = 2 if clusters < 4085 else 8
            fat_sectors = math.ceil((((total_sectors - reserved - root_dir_sectors) // spc + 2) * 2) / SECTOR_FAT)
            data_sectors = total_sectors - reserved - 2 * fat_sectors - root_dir_sectors
            clusters = data_sectors // spc
            if not (4085 <= clusters <= 65524):
                raise RuntimeError(f"FAT16 cluster count out of bounds: {clusters}")
    else:
        # FAT32 needs >= 65525 clusters. With 1 sector/cluster (512B), 64 MB gives ~129k clusters.
        spc = 1
        reserved = 32
        root_entries = 0
        root_dir_sectors = 0
        min_mb = max(64, math.ceil((total_file_bytes + 24 * 1024 * 1024) / (1024 * 1024)))
        chosen_mb = max(size_mb or min_mb, min_mb)
        if chosen_mb > 256:
            spc = 2
        if chosen_mb > 512:
            spc = 4
        total_sectors = (chosen_mb * 1024 * 1024) // SECTOR_FAT
        fat_sectors = 1
        for _ in range(8):
            data_sectors = total_sectors - reserved - 2 * fat_sectors
            clusters = data_sectors // spc
            fat_sectors = math.ceil(((clusters + 2) * 4) / SECTOR_FAT)
        data_sectors = total_sectors - reserved - 2 * fat_sectors
        clusters = data_sectors // spc
        # Clamp strictly to the number of 4-byte FAT entries that fit inside fat_sectors
        max_fat_entries = (fat_sectors * SECTOR_FAT) // 4
        if clusters + 2 > max_fat_entries:
            clusters = max_fat_entries - 2
        if clusters < 65525:
            raise RuntimeError(f"FAT32 cluster count too low: {clusters} (< 65525)")

    cluster_bytes = spc * SECTOR_FAT
    data_start_lba = reserved + 2 * fat_sectors + root_dir_sectors

    # Allocate clusters starting at 2
    next_cluster = 2
    fat_table = [0] * (clusters + 2)
    eoc = 0xFFFF if fat_type == 16 else 0x0FFFFFFF
    fat_table[0] = 0xFFF8 if fat_type == 16 else 0x0FFFFFF8
    fat_table[1] = eoc

    def alloc_chain(byte_len: int) -> list[int]:
        nonlocal next_cluster
        need = max(1, math.ceil(byte_len / cluster_bytes)) if byte_len > 0 else 0
        if need == 0:
            return []
        if next_cluster + need > clusters + 2:
            raise RuntimeError(f"FAT{fat_type} image out of space (need {need} clusters, have {clusters + 2 - next_cluster})")
        chain = list(range(next_cluster, next_cluster + need))
        next_cluster += need
        for i in range(len(chain) - 1):
            fat_table[chain[i]] = chain[i + 1]
        fat_table[chain[-1]] = eoc
        return chain

    root_cluster = 2 if fat_type == 32 else 0
    if fat_type == 32:
        # Reserve cluster 2 for root directory initially (may grow below)
        fat_table[2] = eoc
        next_cluster = 3

    # Map every directory to its children list
    children_map: dict[Path, list[Path]] = {src_dir: []}
    for d in dirs:
        children_map[d] = []
    for p in sorted(src_dir.rglob("*")):
        if not p.is_dir() and not p.is_file() and not p.is_symlink():
            continue
        par = p.parent
        if par in children_map:
            children_map[par].append(p)

    # First pass: estimate directory byte sizes and assign clusters
    dir_entries_raw: dict[Path, bytearray] = {}
    dir_clusters: dict[Path, list[int]] = {}
    file_clusters: dict[Path, list[int]] = {}
    dir_short_names: dict[Path, bytes] = {}
    file_short_names: dict[Path, bytes] = {}

    for d in [src_dir, *dirs]:
        used: set[bytes] = set()
        for child in children_map[d]:
            sn = _make_unique_short_name(child.name, used)
            if child.is_dir():
                dir_short_names[child] = sn
            else:
                file_short_names[child] = sn

    # Pre-allocate file data clusters
    for f in files:
        sz = f.stat().st_size
        file_clusters[f] = alloc_chain(sz)

    # Pre-allocate directory clusters (1 pass size estimation)
    for d in [src_dir, *dirs]:
        est_bytes = 64  # . and .. (or volume label)
        for child in children_map[d]:
            sn = dir_short_names[child] if child.is_dir() else file_short_names[child]
            est_bytes += (len(_make_lfn_entries(child.name, sn)) + 1) * 32
        if d == src_dir and fat_type == 16:
            dir_clusters[d] = []
            if est_bytes > root_dir_sectors * SECTOR_FAT:
                raise RuntimeError("FAT16 root directory overflow")
        elif d == src_dir and fat_type == 32:
            need = max(1, math.ceil(est_bytes / cluster_bytes))
            if need == 1:
                dir_clusters[d] = [2]
            else:
                extra = alloc_chain((need - 1) * cluster_bytes)
                fat_table[2] = extra[0]
                dir_clusters[d] = [2, *extra]
        else:
            dir_clusters[d] = alloc_chain(est_bytes)

    # Build directory table bytes now that all child start clusters are known
    vol11 = f"{volume_label[:11].upper():<11}".encode("ascii", errors="replace")
    for d in [src_dir, *dirs]:
        buf = bytearray()
        if d == src_dir:
            buf.extend(_make_sfn_entry(vol11, 0x08, 0, 0))
        else:
            my_clu = dir_clusters[d][0]
            par_clu = 0 if (d.parent == src_dir and fat_type == 16) else dir_clusters[d.parent][0]
            buf.extend(_make_sfn_entry(b".          ", 0x10, my_clu, 0))
            buf.extend(_make_sfn_entry(b"..         ", 0x10, par_clu, 0))
        for child in children_map[d]:
            if child.is_dir():
                sn = dir_short_names[child]
                for lfn in _make_lfn_entries(child.name, sn):
                    buf.extend(lfn)
                buf.extend(_make_sfn_entry(sn, 0x10, dir_clusters[child][0], 0))
            else:
                sn = file_short_names[child]
                sz = child.stat().st_size
                fc = file_clusters[child][0] if file_clusters[child] else 0
                for lfn in _make_lfn_entries(child.name, sn):
                    buf.extend(lfn)
                buf.extend(_make_sfn_entry(sn, 0x20, fc, sz))
        dir_entries_raw[d] = buf

    # Write final image sequentially/seek cleanly on disk
    out_img.parent.mkdir(parents=True, exist_ok=True)
    with out_img.open("wb+") as fp:
        fp.truncate(total_sectors * SECTOR_FAT)

        # 1) Boot sector (BPB)
        bpb = bytearray(SECTOR_FAT)
        bpb[0:3] = b"\xEB\x58\x90" if fat_type == 32 else b"\xEB\x3C\x90"
        bpb[3:11] = b"MSDOS5.0"
        struct.pack_into("<HBHBHHBHHHII", bpb, 11,
            SECTOR_FAT, spc, reserved, 2, root_entries,
            total_sectors if (fat_type == 16 and total_sectors < 65536) else 0,
            0xF8,
            fat_sectors if fat_type == 16 else 0,
            63, 255, 0,
            0 if (fat_type == 16 and total_sectors < 65536) else total_sectors,
        )
        if fat_type == 16:
            struct.pack_into("<BBBI11s8s", bpb, 36, 0x80, 0, 0x29, 0x53454E56, vol11, b"FAT16   ")
        else:
            struct.pack_into("<IHHIHH12sBBBI11s8s", bpb, 36,
                fat_sectors, 0, 0, root_cluster, 1, 6, b"\x00" * 12,
                0x80, 0, 0x29, 0x53454E56, vol11, b"FAT32   ",
            )
        bpb[510:512] = b"\x55\xAA"
        fp.seek(0)
        fp.write(bpb)

        if fat_type == 32:
            fsinfo = bytearray(SECTOR_FAT)
            struct.pack_into("<I", fsinfo, 0, 0x41615252)
            struct.pack_into("<I", fsinfo, 484, 0x61417272)
            struct.pack_into("<II", fsinfo, 488, clusters + 2 - next_cluster, next_cluster)
            fsinfo[510:512] = b"\x55\xAA"
            fp.seek(SECTOR_FAT)
            fp.write(fsinfo)
            # Backup boot sector & fsinfo at sectors 6 & 7
            fp.seek(6 * SECTOR_FAT)
            fp.write(bpb)
            fp.seek(7 * SECTOR_FAT)
            fp.write(fsinfo)

        # 2) Write FAT1 & FAT2
        fmt = "<H" if fat_type == 16 else "<I"
        fat_bytes = bytearray(fat_sectors * SECTOR_FAT)
        for idx, val in enumerate(fat_table):
            struct.pack_into(fmt, fat_bytes, idx * (2 if fat_type == 16 else 4), val)
        fp.seek(reserved * SECTOR_FAT)
        fp.write(fat_bytes)
        fp.seek((reserved + fat_sectors) * SECTOR_FAT)
        fp.write(fat_bytes)

        # 3) Write directories
        def cluster_offset(clu: int) -> int:
            return (data_start_lba + (clu - 2) * spc) * SECTOR_FAT

        for d in [src_dir, *dirs]:
            raw = bytes(dir_entries_raw[d])
            if d == src_dir and fat_type == 16:
                fp.seek((reserved + 2 * fat_sectors) * SECTOR_FAT)
                fp.write(raw)
            else:
                chain = dir_clusters[d]
                for ci, clu in enumerate(chain):
                    chunk = raw[ci * cluster_bytes : (ci + 1) * cluster_bytes]
                    if chunk:
                        fp.seek(cluster_offset(clu))
                        fp.write(chunk)

        # 4) Write file payloads
        for f in files:
            chain = file_clusters[f]
            if not chain:
                continue
            with f.open("rb") as src_fp:
                for clu in chain:
                    chunk = src_fp.read(cluster_bytes)
                    if not chunk:
                        break
                    fp.seek(cluster_offset(clu))
                    fp.write(chunk)

    return {
        "fat_type": fat_type,
        "size_bytes": out_img.stat().st_size,
        "clusters": clusters,
        "files_written": len(files),
        "volume_label": volume_label[:11].upper(),
    }


def _decode_sfn(raw11: bytes) -> str:
    b = raw11[:8].rstrip(b" ").decode("ascii", errors="replace")
    e = raw11[8:11].rstrip(b" ").decode("ascii", errors="replace")
    return f"{b}.{e}" if e else b


def _decode_lfn_chunk(entry: bytes) -> str:
    raw = entry[1:11] + entry[14:26] + entry[28:32]
    out = []
    for i in range(0, 26, 2):
        code = raw[i] | (raw[i + 1] << 8)
        if code in (0x0000, 0xFFFF):
            break
        out.append(chr(code))
    return "".join(out)


def verify_fat_image(img_path: Path, base_offset: int = 0) -> dict:
    """Independently parses a FAT16/FAT32 image (with optional MBR partition offset) and returns file map."""
    with img_path.open("rb") as fp:
        fp.seek(base_offset)
        bpb = fp.read(512)
        if bpb[510:512] != b"\x55\xAA":
            raise RuntimeError(f"Invalid FAT boot signature in {img_path} @ {base_offset}")
        bps, spc, reserved, nfats, root_entries, tot16, _, fsz16, _, _, _, tot32 = struct.unpack_from("<HBHBHHBHHHII", bpb, 11)
        tot_sec = tot16 if tot16 != 0 else tot32
        if fsz16 != 0:
            fat_type = 16
            fsz = fsz16
            root_sec = (root_entries * 32 + bps - 1) // bps
            root_clu = 0
        else:
            fat_type = 32
            fsz, _, _, root_clu = struct.unpack_from("<IHHI", bpb, 36)
            root_sec = 0
        data_lba = reserved + nfats * fsz + root_sec
        cb = bps * spc
        fp.seek(base_offset + reserved * bps)
        fat_raw = fp.read(fsz * bps)

        def next_clu(c: int) -> int:
            if fat_type == 16:
                v = struct.unpack_from("<H", fat_raw, c * 2)[0]
                return 0 if v >= 0xFFF8 else v
            v = struct.unpack_from("<I", fat_raw, c * 4)[0] & 0x0FFFFFFF
            return 0 if v >= 0x0FFFFFF8 else v

        def read_chain(start_clu: int, limit_bytes: int | None = None) -> bytes:
            if start_clu < 2:
                return b""
            out = bytearray()
            c = start_clu
            guard = 0
            while c >= 2 and guard < 200000:
                guard += 1
                fp.seek(base_offset + (data_lba + (c - 2) * spc) * bps)
                chunk = fp.read(cb)
                out.extend(chunk)
                if limit_bytes is not None and len(out) >= limit_bytes:
                    return bytes(out[:limit_bytes])
                c = next_clu(c)
            return bytes(out[:limit_bytes] if limit_bytes is not None else out)

        files_meta: dict[str, tuple[int, int]] = {}

        def walk_dir(raw_bytes: bytes, prefix: str) -> None:
            lfn_parts: list[str] = []
            for off in range(0, len(raw_bytes), 32):
                ent = raw_bytes[off : off + 32]
                if len(ent) < 32 or ent[0] == 0x00:
                    break
                if ent[0] == 0xE5:
                    lfn_parts.clear()
                    continue
                attr = ent[11]
                if attr == 0x0F:
                    lfn_parts.insert(0, _decode_lfn_chunk(ent))
                    continue
                if attr & 0x08:
                    lfn_parts.clear()
                    continue
                name = "".join(lfn_parts) if lfn_parts else _decode_sfn(ent[0:11])
                lfn_parts.clear()
                if name in (".", ".."):
                    continue
                hi = struct.unpack_from("<H", ent, 20)[0]
                lo = struct.unpack_from("<H", ent, 26)[0]
                clu = (hi << 16) | lo
                sz = struct.unpack_from("<I", ent, 28)[0]
                rel = f"{prefix}/{name}".lstrip("/")
                if attr & 0x10:
                    walk_dir(read_chain(clu), rel)
                else:
                    files_meta[rel] = (clu, sz)

        if fat_type == 16:
            fp.seek(base_offset + (reserved + nfats * fsz) * bps)
            root_raw = fp.read(root_sec * bps)
        else:
            root_raw = read_chain(root_clu)
        walk_dir(root_raw, "")

        def read_file(rel_path: str, max_bytes: int | None = None) -> bytes:
            clu, sz = files_meta[rel_path]
            want = sz if max_bytes is None else min(sz, max_bytes)
            with img_path.open("rb") as rfp:
                out = bytearray()
                c = clu
                guard = 0
                while c >= 2 and guard < 200000 and len(out) < want:
                    guard += 1
                    rfp.seek(base_offset + (data_lba + (c - 2) * spc) * bps)
                    out.extend(rfp.read(cb))
                    c = next_clu(c)
                return bytes(out[:want])

        return {
            "fat_type": fat_type,
            "total_sectors": tot_sec,
            "files": {k: v[1] for k, v in files_meta.items()},
            "reader": read_file,
        }


def build_mbr_sd_image(fat32_img: Path, out_img: Path, start_lba: int = 2048) -> dict:
    """Wraps a FAT32 volume inside a standard MBR-partitioned disk image (type 0x0C, bootable 0x80)."""
    fat_size = fat32_img.stat().st_size
    part_sectors = fat_size // SECTOR_FAT
    mbr = bytearray(SECTOR_FAT)
    # Partition 1 entry @ offset 446: status=0x80, CHS start/end dummy LBA, type=0x0C, start_lba, sector_count
    struct.pack_into("<BBBBBBBBII", mbr, 446, 0x80, 0x20, 0x21, 0x00, 0x0C, 0xFE, 0xFF, 0xFF, start_lba, part_sectors)
    mbr[510:512] = b"\x55\xAA"
    out_img.parent.mkdir(parents=True, exist_ok=True)
    with out_img.open("wb") as out_fp:
        out_fp.write(mbr)
        gap = start_lba * SECTOR_FAT - SECTOR_FAT
        out_fp.write(b"\x00" * gap)
        with fat32_img.open("rb") as in_fp:
            shutil.copyfileobj(in_fp, out_fp, length=1024 * 1024)
    return {"sd_img": str(out_img), "start_lba": start_lba, "part_sectors": part_sectors, "size_bytes": out_img.stat().st_size}


def _iso_both16(v: int) -> bytes:
    return struct.pack("<H", v) + struct.pack(">H", v)


def _iso_both32(v: int) -> bytes:
    return struct.pack("<I", v) + struct.pack(">I", v)


def _iso_date7() -> bytes:
    # 2026-01-01 00:00:00 UTC
    return bytes([126, 1, 1, 0, 0, 0, 0])


def _iso_dir_record(ident: bytes, lba: int, length: int, is_dir: bool) -> bytes:
    flags = 0x02 if is_dir else 0x00
    rec_len = 33 + len(ident)
    if rec_len % 2 == 1:
        rec_len += 1
    out = bytearray(rec_len)
    out[0] = rec_len
    out[1] = 0
    out[2:10] = _iso_both32(lba)
    out[10:18] = _iso_both32(length)
    out[18:25] = _iso_date7()
    out[25] = flags
    out[26] = 0
    out[27] = 0
    out[28:32] = _iso_both16(1)
    out[32] = len(ident)
    out[33 : 33 + len(ident)] = ident
    return bytes(out)


def _pack_dir_sectors(records: list[bytes]) -> bytes:
    out = bytearray()
    cur_sec = bytearray()
    for r in records:
        if len(cur_sec) + len(r) > SECTOR_ISO:
            cur_sec.extend(b"\x00" * (SECTOR_ISO - len(cur_sec)))
            out.extend(cur_sec)
            cur_sec = bytearray()
        cur_sec.extend(r)
    if cur_sec or not out:
        cur_sec.extend(b"\x00" * (SECTOR_ISO - len(cur_sec)))
        out.extend(cur_sec)
    return bytes(out)


def _iso_name_level3(name: str, is_dir: bool, used: set[str]) -> str:
    clean = re.sub(r"[^A-Z0-9_.]", "_", name.upper())
    if is_dir:
        cand = clean.replace(".", "_")[:31] or "DIR"
    else:
        if "." in clean:
            b, e = clean.rsplit(".", 1)
            cand = f"{b[:24]}.{e[:5]}"
        else:
            cand = clean[:30] or "FILE"
    base = cand
    n = 1
    while cand in used:
        if "." in base and not is_dir:
            b, e = base.rsplit(".", 1)
            cand = f"{b[:20]}_{n}.{e}"
        else:
            cand = f"{base[:26]}_{n}"
        n += 1
    used.add(cand)
    return cand


def _build_eltorito_catalog(
    iso_pvd_lba: int,
    bios_lba: int | None,
    bios_bytes: int | None,
    efi_lba: int | None,
    efi_bytes: int | None,
) -> bytes:
    cat = bytearray(SECTOR_ISO)
    # 1) Validation Entry (32 bytes)
    struct.pack_into("<BBH24sHBB", cat, 0, 0x01, 0x00, 0, b"SenviaOS v1.8.2\x00".ljust(24, b"\x00"), 0, 0x55, 0xAA)
    words = struct.unpack_from("<16H", cat, 0)
    ck = (-sum(words)) & 0xFFFF
    struct.pack_into("<H", cat, 28, ck)

    off = 32
    # 2) Initial/Default Entry (BIOS isolinux.bin if present, otherwise EFI)
    if bios_lba is not None and bios_bytes is not None:
        struct.pack_into("<BBHBBHI", cat, off, 0x88, 0x00, 0x0000, 0x00, 0, 4, bios_lba)
        off += 32
    elif efi_lba is not None and efi_bytes is not None:
        efi_512_sec = math.ceil(efi_bytes / 512)
        struct.pack_into("<BBHBBHI", cat, off, 0x88, 0x00, 0x0000, 0x00, 0, efi_512_sec, efi_lba)
        off += 32

    # 3) Section Header + UEFI Entry (Platform ID 0xEF) whenever efiboot.img is present
    if efi_lba is not None and efi_bytes is not None:
        struct.pack_into("<BBH28s", cat, off, 0x91, 0xEF, 1, b"SenviaOS UEFI x86_64".ljust(28, b"\x00"))
        off += 32
        efi_512_sec = min(0xFFFF, math.ceil(efi_bytes / 512))
        struct.pack_into("<BBHBBHI", cat, off, 0x88, 0x00, 0x0000, 0x00, 0, efi_512_sec, efi_lba)
    return bytes(cat)


def build_bootable_iso9660_eltorito(
    src_dir: Path,
    out_iso: Path,
    vol_id: str,
    isolinux_bin_rel: str | None = None,
    efiboot_img_rel: str | None = None,
    boot_cat_rel: str = "boot/boot.cat",
    isohdpfx_bytes: bytes | None = None,
) -> dict:
    """
    Deterministic pure-Python ECMA-119 ISO-9660 + Joliet UCS-2BE + El Torito Dual BIOS/UEFI + Hybrid MBR writer.
    Guarantees Sector 16 = PVD, Sector 17 = El Torito Boot Record (when bootable), Sector 18 = Joliet SVD,
    Sector 19 = Terminator, full boot-info-table patching on `isolinux.bin`, and valid 16-bit catalog checksum!
    """
    bootable = bool(isolinux_bin_rel or efiboot_img_rel)
    if bootable:
        bc_path = src_dir / boot_cat_rel
        bc_path.parent.mkdir(parents=True, exist_ok=True)
        bc_path.write_bytes(b"\x00" * SECTOR_ISO)

    # Collect directory tree ordered breadth-first
    dir_list: list[Path] = [src_dir]
    dir_children: dict[Path, list[Path]] = {}
    q_idx = 0
    while q_idx < len(dir_list):
        cur = dir_list[q_idx]
        q_idx += 1
        kids = []
        for item in sorted(cur.iterdir(), key=lambda p: p.name.lower()):
            if item.is_symlink() and not item.is_file():
                continue
            kids.append(item)
            if item.is_dir() and not item.is_symlink():
                dir_list.append(item)
        dir_children[cur] = kids

    dir_idx_map = {d: i + 1 for i, d in enumerate(dir_list)}
    iso_names: dict[Path, str] = {src_dir: ""}
    joliet_names: dict[Path, str] = {src_dir: ""}
    for d in dir_list:
        used_iso: set[str] = set()
        for kid in dir_children[d]:
            is_d = kid.is_dir() and not kid.is_symlink()
            iso_names[kid] = _iso_name_level3(kid.name, is_d, used_iso)
            joliet_names[kid] = kid.name[:64]

    # Reserve Volume Descriptor sectors: 16 PVD, [17 El Torito BRVD], SVD, Terminator
    vd_count = 4 if bootable else 3
    pvd_lba = 16
    pt_start_lba = pvd_lba + vd_count

    # Build ISO & Joliet path tables (first pass with placeholder LBAs to measure size)
    def build_path_table(is_joliet: bool, is_be: bool, lbas: dict[Path, int]) -> bytes:
        buf = bytearray()
        endian = ">" if is_be else "<"
        for d in dir_list:
            if d == src_dir:
                ident = b"\x00"
                parent_no = 1
            else:
                ident = joliet_names[d].encode("utf-16-be") if is_joliet else iso_names[d].encode("ascii")
                parent_no = dir_idx_map[d.parent]
            buf.extend(struct.pack(f"{endian}BBIH", len(ident), 0, lbas[d], parent_no))
            buf.extend(ident)
            if len(ident) % 2 == 1:
                buf.append(0)
        return bytes(buf)

    dummy_lbas = {d: 0 for d in dir_list}
    pt_iso_size = len(build_path_table(False, False, dummy_lbas))
    pt_iso_secs = math.ceil(pt_iso_size / SECTOR_ISO)
    pt_jol_size = len(build_path_table(True, False, dummy_lbas))
    pt_jol_secs = math.ceil(pt_jol_size / SECTOR_ISO)

    pt_iso_le_lba = pt_start_lba
    pt_iso_be_lba = pt_iso_le_lba + pt_iso_secs
    pt_jol_le_lba = pt_iso_be_lba + pt_iso_secs
    pt_jol_be_lba = pt_jol_le_lba + pt_jol_secs
    dir_cursor = pt_jol_be_lba + pt_jol_secs

    # Measure directory record sector counts (independent of LBAs)
    iso_dir_lba: dict[Path, int] = {}
    iso_dir_len: dict[Path, int] = {}
    for d in dir_list:
        recs = [_iso_dir_record(b"\x00", 0, 0, True), _iso_dir_record(b"\x01", 0, 0, True)]
        for kid in dir_children[d]:
            is_d = kid.is_dir() and not kid.is_symlink()
            ident = iso_names[kid].encode("ascii") + (b"" if is_d else b";1")
            recs.append(_iso_dir_record(ident, 0, 0, is_d))
        blob = _pack_dir_sectors(recs)
        iso_dir_lba[d] = dir_cursor
        iso_dir_len[d] = len(blob)
        dir_cursor += len(blob) // SECTOR_ISO

    jol_dir_lba: dict[Path, int] = {}
    jol_dir_len: dict[Path, int] = {}
    for d in dir_list:
        recs = [_iso_dir_record(b"\x00", 0, 0, True), _iso_dir_record(b"\x01", 0, 0, True)]
        for kid in dir_children[d]:
            is_d = kid.is_dir() and not kid.is_symlink()
            ident = joliet_names[kid].encode("utf-16-be")
            recs.append(_iso_dir_record(ident, 0, 0, is_d))
        blob = _pack_dir_sectors(recs)
        jol_dir_lba[d] = dir_cursor
        jol_dir_len[d] = len(blob)
        dir_cursor += len(blob) // SECTOR_ISO

    # Assign file LBAs
    file_lba: dict[Path, int] = {}
    file_size: dict[Path, int] = {}
    file_order: list[Path] = []
    for d in dir_list:
        for kid in dir_children[d]:
            if kid.is_dir() and not kid.is_symlink():
                continue
            sz = kid.stat().st_size
            file_lba[kid] = dir_cursor
            file_size[kid] = sz
            file_order.append(kid)
            dir_cursor += max(1, math.ceil(sz / SECTOR_ISO)) if sz > 0 else 1

    total_iso_sectors = dir_cursor

    def lookup_rel(rel: str | None) -> Path | None:
        if not rel:
            return None
        p = src_dir / rel
        return p if p in file_lba else None

    bc_p = lookup_rel(boot_cat_rel) if bootable else None
    bios_p = lookup_rel(isolinux_bin_rel)
    efi_p = lookup_rel(efiboot_img_rel)

    # Now build real path tables & directory blobs
    pt_iso_le = build_path_table(False, False, iso_dir_lba)
    pt_iso_be = build_path_table(False, True, iso_dir_lba)
    pt_jol_le = build_path_table(True, False, jol_dir_lba)
    pt_jol_be = build_path_table(True, True, jol_dir_lba)

    out_iso.parent.mkdir(parents=True, exist_ok=True)
    with out_iso.open("wb") as fp:
        # System area (sectors 0..15)
        sys_area = bytearray(16 * SECTOR_ISO)
        if isohdpfx_bytes:
            sys_area[: min(432, len(isohdpfx_bytes))] = isohdpfx_bytes[:432]
        if efi_p is not None:
            # Hybrid MBR Partition 1 (ISO, type 0x17) + Partition 2 (EFI System Partition, type 0xEF)
            efi_lba_512 = file_lba[efi_p] * 4
            efi_sec_512 = math.ceil(file_size[efi_p] / 512)
            total_512 = total_iso_sectors * 4
            struct.pack_into("<BBBBBBBBII", sys_area, 446, 0x80, 0x00, 0x01, 0x00, 0x17, 0xFE, 0xFF, 0xFF, 0, total_512)
            struct.pack_into("<BBBBBBBBII", sys_area, 462, 0x00, 0xFE, 0xFF, 0xFF, 0xEF, 0xFE, 0xFF, 0xFF, efi_lba_512, efi_sec_512)
            sys_area[510:512] = b"\x55\xAA"
        fp.write(sys_area)

        def write_vd(desc: bytes) -> None:
            assert len(desc) == SECTOR_ISO
            fp.write(desc)

        # PVD (Sector 16)
        pvd = bytearray(SECTOR_ISO)
        pvd[0] = 1
        pvd[1:6] = b"CD001"
        pvd[6] = 1
        pvd[8:40] = b"SENVIAOS LINUX".ljust(32, b" ")
        pvd[40:72] = vol_id[:32].upper().encode("ascii", errors="replace").ljust(32, b" ")
        pvd[80:88] = _iso_both32(total_iso_sectors)
        pvd[120:124] = _iso_both16(1)
        pvd[124:128] = _iso_both16(1)
        pvd[128:132] = _iso_both16(SECTOR_ISO)
        pvd[132:140] = _iso_both32(pt_iso_size)
        struct.pack_into("<I", pvd, 140, pt_iso_le_lba)
        struct.pack_into(">I", pvd, 148, pt_iso_be_lba)
        root_rec_iso = _iso_dir_record(b"\x00", iso_dir_lba[src_dir], iso_dir_len[src_dir], True)
        pvd[156 : 156 + len(root_rec_iso)] = root_rec_iso
        pvd[190:318] = b" " * 128
        pvd[318:446] = b"SENVIAOS".ljust(128, b" ")
        pvd[446:574] = b"SENVIAOS_BOOT_TOOLS_V181".ljust(128, b" ")
        pvd[574:702] = b"SENVIAOS".ljust(128, b" ")
        pvd[813:830] = b"2026010100000000\x00"
        pvd[830:847] = b"2026010100000000\x00"
        pvd[881] = 1
        write_vd(bytes(pvd))

        # El Torito Boot Record (Sector 17)
        if bootable and bc_p is not None:
            brvd = bytearray(SECTOR_ISO)
            brvd[0] = 0
            brvd[1:6] = b"CD001"
            brvd[6] = 1
            brvd[7:39] = b"EL TORITO SPECIFICATION".ljust(32, b"\x00")
            struct.pack_into("<I", brvd, 71, file_lba[bc_p])
            write_vd(bytes(brvd))

        # Joliet SVD (UCS-2BE Level 3)
        svd = bytearray(SECTOR_ISO)
        svd[0] = 2
        svd[1:6] = b"CD001"
        svd[6] = 1
        svd[8:40] = "SENVIAOS".encode("utf-16-be").ljust(32, b"\x00")
        svd[40:72] = vol_id[:16].upper().encode("utf-16-be").ljust(32, b"\x00")
        svd[80:88] = _iso_both32(total_iso_sectors)
        svd[88:91] = b"\x25\x2F\x45"  # UCS-2 Level 3 escape sequence
        svd[120:124] = _iso_both16(1)
        svd[124:128] = _iso_both16(1)
        svd[128:132] = _iso_both16(SECTOR_ISO)
        svd[132:140] = _iso_both32(pt_jol_size)
        struct.pack_into("<I", svd, 140, pt_jol_le_lba)
        struct.pack_into(">I", svd, 148, pt_jol_be_lba)
        root_rec_jol = _iso_dir_record(b"\x00", jol_dir_lba[src_dir], jol_dir_len[src_dir], True)
        svd[156 : 156 + len(root_rec_jol)] = root_rec_jol
        svd[881] = 1
        write_vd(bytes(svd))

        # Volume Descriptor Set Terminator
        term = bytearray(SECTOR_ISO)
        term[0] = 255
        term[1:6] = b"CD001"
        term[6] = 1
        write_vd(bytes(term))

        # Path Tables
        for blob in (pt_iso_le, pt_iso_be, pt_jol_le, pt_jol_be):
            fp.write(blob)
            rem = len(blob) % SECTOR_ISO
            if rem:
                fp.write(b"\x00" * (SECTOR_ISO - rem))

        # ISO Directory Records
        for d in dir_list:
            par = d.parent if d != src_dir else src_dir
            recs = [
                _iso_dir_record(b"\x00", iso_dir_lba[d], iso_dir_len[d], True),
                _iso_dir_record(b"\x01", iso_dir_lba[par], iso_dir_len[par], True),
            ]
            for kid in dir_children[d]:
                is_d = kid.is_dir() and not kid.is_symlink()
                ident = iso_names[kid].encode("ascii") + (b"" if is_d else b";1")
                lba_k = iso_dir_lba[kid] if is_d else file_lba[kid]
                len_k = iso_dir_len[kid] if is_d else file_size[kid]
                recs.append(_iso_dir_record(ident, lba_k, len_k, is_d))
            fp.write(_pack_dir_sectors(recs))

        # Joliet Directory Records
        for d in dir_list:
            par = d.parent if d != src_dir else src_dir
            recs = [
                _iso_dir_record(b"\x00", jol_dir_lba[d], jol_dir_len[d], True),
                _iso_dir_record(b"\x01", jol_dir_lba[par], jol_dir_len[par], True),
            ]
            for kid in dir_children[d]:
                is_d = kid.is_dir() and not kid.is_symlink()
                ident = joliet_names[kid].encode("utf-16-be")
                lba_k = jol_dir_lba[kid] if is_d else file_lba[kid]
                len_k = jol_dir_len[kid] if is_d else file_size[kid]
                recs.append(_iso_dir_record(ident, lba_k, len_k, is_d))
            fp.write(_pack_dir_sectors(recs))

        # File Extents (patching El Torito boot catalog & ISOLINUX boot-info-table on the fly!)
        for f in file_order:
            if bc_p is not None and f == bc_p:
                data = _build_eltorito_catalog(
                    pvd_lba,
                    file_lba[bios_p] if bios_p is not None else None,
                    file_size[bios_p] if bios_p is not None else None,
                    file_lba[efi_p] if efi_p is not None else None,
                    file_size[efi_p] if efi_p is not None else None,
                )
                fp.write(data)
            elif bios_p is not None and f == bios_p:
                raw_bin = bytearray(f.read_bytes())
                # Patch ISOLINUX 56-byte boot-info-table at offset 8 (bi_pvd, bi_file, bi_length, bi_csum)
                csum = 0
                for off in range(64, len(raw_bin), 4):
                    if off + 4 <= len(raw_bin):
                        csum = (csum + struct.unpack_from("<I", raw_bin, off)[0]) & 0xFFFFFFFF
                    else:
                        tail = raw_bin[off:].ljust(4, b"\x00")
                        csum = (csum + struct.unpack("<I", tail)[0]) & 0xFFFFFFFF
                struct.pack_into("<IIII", raw_bin, 8, pvd_lba, file_lba[f], len(raw_bin), csum)
                fp.write(raw_bin)
                rem = len(raw_bin) % SECTOR_ISO
                if rem:
                    fp.write(b"\x00" * (SECTOR_ISO - rem))
            else:
                written = 0
                with f.open("rb") as in_fp:
                    for chunk in iter(lambda: in_fp.read(1024 * 1024), b""):
                        fp.write(chunk)
                        written += len(chunk)
                if written == 0:
                    fp.write(b"\x00" * SECTOR_ISO)
                elif written % SECTOR_ISO:
                    fp.write(b"\x00" * (SECTOR_ISO - (written % SECTOR_ISO)))

    return {
        "iso_path": str(out_iso),
        "sectors": total_iso_sectors,
        "bootable_eltorito": bootable,
        "has_bios_isolinux": bios_p is not None,
        "has_uefi_esp": efi_p is not None,
        "has_hybrid_mbr": efi_p is not None,
    }


def _read_iso_joliet_map(iso_path: Path) -> dict:
    """Independently parses ISO-9660 PVD, El Torito BRVD + Catalog, and Joliet directory tree."""
    with iso_path.open("rb") as fp:
        fp.seek(16 * SECTOR_ISO)
        pvd = fp.read(SECTOR_ISO)
        if pvd[0] != 1 or pvd[1:6] != b"CD001":
            raise RuntimeError(f"Invalid ISO-9660 PVD in {iso_path}")

        eltorito_info: dict = {"present": False}
        svd_rec = None
        for sec in range(17, 24):
            fp.seek(sec * SECTOR_ISO)
            vd = fp.read(SECTOR_ISO)
            if vd[1:6] != b"CD001":
                break
            if vd[0] == 0 and b"EL TORITO SPECIFICATION" in vd[7:39]:
                cat_lba = struct.unpack_from("<I", vd, 71)[0]
                fp.seek(cat_lba * SECTOR_ISO)
                cat = fp.read(SECTOR_ISO)
                val_words = struct.unpack_from("<16H", cat, 0)
                val_ok = (cat[0] == 0x01 and cat[30:32] == b"\x55\xAA" and (sum(val_words) & 0xFFFF) == 0)
                bios_entry = False
                efi_entry = False
                efi_lba_iso = None
                efi_sec_512 = 0
                if cat[32] == 0x88:
                    bios_entry = True
                for off in range(64, 256, 32):
                    if cat[off] == 0x91 and cat[off + 1] == 0xEF and cat[off + 32] == 0x88:
                        efi_entry = True
                        efi_sec_512 = struct.unpack_from("<H", cat, off + 32 + 6)[0]
                        efi_lba_iso = struct.unpack_from("<I", cat, off + 32 + 8)[0]
                eltorito_info = {
                    "present": True,
                    "catalog_lba": cat_lba,
                    "validation_checksum_ok": val_ok,
                    "bios_boot_entry": bios_entry,
                    "uefi_0xef_entry": efi_entry,
                    "efi_img_lba": efi_lba_iso,
                    "efi_img_sectors_512": efi_sec_512,
                }
            elif vd[0] == 2:
                svd_rec = vd[156 : 156 + vd[156]]
            elif vd[0] == 255:
                break

        use_joliet = svd_rec is not None
        root_rec = svd_rec if use_joliet else pvd[156 : 156 + pvd[156]]
        root_lba = struct.unpack_from("<I", root_rec, 2)[0]
        root_len = struct.unpack_from("<I", root_rec, 10)[0]

        files_map: dict[str, tuple[int, int]] = {}

        def walk(lba: int, length: int, prefix: str) -> None:
            fp.seek(lba * SECTOR_ISO)
            data = fp.read(length)
            pos = 0
            while pos < len(data):
                rlen = data[pos]
                if rlen == 0:
                    pos = ((pos // SECTOR_ISO) + 1) * SECTOR_ISO
                    continue
                rec = data[pos : pos + rlen]
                pos += rlen
                ilen = rec[32]
                ident = rec[33 : 33 + ilen]
                if ident in (b"\x00", b"\x01"):
                    continue
                name = ident.decode("utf-16-be", errors="replace") if use_joliet else ident.decode("ascii", errors="replace").split(";")[0]
                c_lba = struct.unpack_from("<I", rec, 2)[0]
                c_len = struct.unpack_from("<I", rec, 10)[0]
                is_dir = bool(rec[25] & 0x02)
                rel = f"{prefix}/{name}".lstrip("/")
                if is_dir:
                    walk(c_lba, c_len, rel)
                else:
                    files_map[rel] = (c_lba, c_len)

        walk(root_lba, root_len, "")

        # Hybrid MBR check
        fp.seek(0)
        mbr = fp.read(512)
        hybrid_mbr_ef = (mbr[510:512] == b"\x55\xAA") and any(mbr[446 + i * 16 + 4] == 0xEF for i in range(4))

        return {
            "eltorito": eltorito_info,
            "hybrid_mbr_has_0xef": hybrid_mbr_ef,
            "files": files_map,
        }


def _check_pe32plus_efi(data: bytes) -> dict:
    if len(data) < 0x100 or data[:2] != b"MZ":
        return {"ok": False, "reason": "missing_MZ"}
    pe_off = struct.unpack_from("<I", data, 0x3C)[0]
    if pe_off + 96 > len(data) or data[pe_off : pe_off + 4] != b"PE\x00\x00":
        return {"ok": False, "reason": "missing_PE"}
    machine = struct.unpack_from("<H", data, pe_off + 4)[0]
    subsys = struct.unpack_from("<H", data, pe_off + 24 + 68)[0]
    return {"ok": (machine == 0x8664 and subsys == 10), "machine": hex(machine), "subsystem": subsys}


def _check_kernel_magic(data: bytes, arch: str) -> dict:
    if arch == "aarch64":
        raw = gzip.decompress(data) if data[:2] == b"\x1f\x8b" else data
        mag = raw[0x38:0x3C] if len(raw) >= 0x40 else b""
        return {"ok": mag == b"ARMd", "magic": mag.decode("ascii", errors="replace"), "uncompressed_bytes": len(raw)}
    mag = data[0x202:0x206] if len(data) >= 0x208 else b""
    return {"ok": mag == b"HdrS", "magic": mag.decode("ascii", errors="replace"), "mz_stub": data[:2] == b"MZ"}


def _inspect_initrd_cpio(data: bytes, expected_arch: str) -> dict:
    if data[:6] == b"\xfd7zXZ\x00":
        codec = "xz"
        cpio = lzma.decompress(data)
    elif data[:2] == b"\x1f\x8b":
        codec = "gzip"
        cpio = gzip.decompress(data)
    else:
        return {"ok": False, "reason": "unknown_initrd_codec"}
    pos = 0
    found_init = False
    init_has_switch_root = False
    busybox_elf: dict | None = None
    entries = 0
    while pos + 110 <= len(cpio):
        hdr = cpio[pos : pos + 110]
        if hdr[:6] not in (b"070701", b"070702"):
            break
        filesize = int(hdr[54:62], 16)
        namesize = int(hdr[94:102], 16)
        pos += 110
        name = cpio[pos : pos + namesize].rstrip(b"\x00").decode("utf-8", errors="replace")
        pos += namesize
        if pos % 4:
            pos += 4 - (pos % 4)
        payload = cpio[pos : pos + filesize]
        pos += filesize
        if pos % 4:
            pos += 4 - (pos % 4)
        if name == "TRAILER!!!":
            break
        entries += 1
        if name == "init":
            found_init = True
            init_has_switch_root = b"switch_root" in payload
        elif name == "bin/busybox":
            if payload[:4] == b"\x7fELF" and len(payload) >= 20:
                mach = struct.unpack_from("<H", payload, 18)[0]
                busybox_elf = {"elf": True, "arch": ELF_MACHINES.get(mach, hex(mach)), "bytes": len(payload)}
            else:
                busybox_elf = {"elf": False, "bytes": len(payload)}
    arch_ok = (busybox_elf is not None and busybox_elf.get("elf") and busybox_elf.get("arch") == expected_arch)
    return {
        "ok": found_init and init_has_switch_root and arch_ok,
        "codec": codec,
        "entries": entries,
        "has_init": found_init,
        "has_switch_root": init_has_switch_root,
        "busybox": busybox_elf,
    }


def _check_squashfs(data: bytes) -> dict:
    if len(data) < 96 or data[:4] != b"hsqs":
        return {"ok": False, "reason": "missing_hsqs"}
    comp_id = struct.unpack_from("<H", data, 20)[0]
    return {"ok": True, "magic": "hsqs", "codec": SQFS_COMP_NAMES.get(comp_id, str(comp_id)), "bytes_header_ok": True}


def _extract_grub_referenced_paths(grub_txt: str) -> list[str]:
    refs: list[str] = []
    for line in grub_txt.splitlines():
        s = line.strip()
        if s.startswith("linux ") or s.startswith("initrd "):
            parts = s.split()
            for tok in parts[1:]:
                if tok.startswith("/") and "=" not in tok:
                    refs.append(tok.lstrip("/"))
                elif s.startswith("linux "):
                    break
    return sorted(set(refs))


def verify_distro_boot_chain(
    target: str,
    arch: str,
    iso_path: Path,
    sfs_rel_hint: str,
    expected_sfs_codec: str,
    sd_img_path: Path | None = None,
) -> dict:
    """Independently inspects the ACTUAL produced `.iso` (and RPi `-SD.img`) binary structures."""
    iso_info = _read_iso_joliet_map(iso_path)
    fmap = iso_info["files"]

    def read_iso_file(rel: str, max_bytes: int | None = None) -> bytes:
        lba, sz = fmap[rel]
        want = sz if max_bytes is None else min(sz, max_bytes)
        with iso_path.open("rb") as fp:
            fp.seek(lba * SECTOR_ISO)
            return fp.read(want)

    checks: dict = {
        "iso_cd001_ok": True,
        "eltorito": iso_info["eltorito"],
        "hybrid_mbr_has_0xef": iso_info["hybrid_mbr_has_0xef"],
        "file_count": len(fmap),
    }

    # SquashFS check inside ISO
    if sfs_rel_hint in fmap:
        sq = _check_squashfs(read_iso_file(sfs_rel_hint, 128))
        sq["codec_matches_expected"] = (sq.get("codec") == expected_sfs_codec)
        checks["primary_sfs"] = sq
    else:
        checks["primary_sfs"] = {"ok": False, "reason": f"missing_{sfs_rel_hint}"}

    # Initrd check inside ISO
    initrd_rel = "initrd.senvia.xz" if "initrd.senvia.xz" in fmap else ("initrd.senvia.gz" if "initrd.senvia.gz" in fmap else None)
    if initrd_rel:
        checks["initrd"] = _inspect_initrd_cpio(read_iso_file(initrd_rel), arch if arch != "i686" else "i386")
    else:
        checks["initrd"] = {"ok": False, "reason": "missing_initrd"}

    # Kernel & bootloader checks per target family
    if target == "rpi-arm64":
        k8 = _check_kernel_magic(read_iso_file("kernel8.img"), "aarch64") if "kernel8.img" in fmap else {"ok": False}
        k5 = _check_kernel_magic(read_iso_file("kernel_2712.img"), "aarch64") if "kernel_2712.img" in fmap else {"ok": False}
        fw_needed = ("bootcode.bin", "start.elf", "start4.elf", "fixup.dat", "fixup4.dat", "config.txt", "cmdline.txt", "bcm2711-rpi-4-b.dtb", "bcm2712-rpi-5-b.dtb")
        missing_fw = [n for n in fw_needed if n not in fmap]
        checks["kernels"] = {"kernel8.img": k8, "kernel_2712.img": k5}
        checks["rpi_firmware_missing"] = missing_fw
        checks["base_sfs_present"] = "senvia/senvia_base_arm64.sfs" in fmap
        if sd_img_path and sd_img_path.is_file():
            with sd_img_path.open("rb") as sf:
                mbr = sf.read(512)
            p_status, p_type, p_lba, p_sec = struct.unpack_from("<B3xB3xII", mbr, 446)
            sd_fat = verify_fat_image(sd_img_path, base_offset=p_lba * 512)
            sd_files = sd_fat["files"]
            sd_missing = [n for n in (*fw_needed, "kernel8.img", "initrd.senvia.xz", "senvia/senvia_base_arm64.sfs") if n not in sd_files]
            checks["sd_card_img"] = {
                "ok": (mbr[510:512] == b"\x55\xAA" and p_status == 0x80 and p_type == 0x0C and sd_fat["fat_type"] == 32 and not sd_missing),
                "mbr_boot_status": hex(p_status),
                "mbr_part_type": hex(p_type),
                "fat_type": sd_fat["fat_type"],
                "file_count": len(sd_files),
                "missing_files": sd_missing,
                "size_bytes": sd_img_path.stat().st_size,
            }
        standalone_ok = (
            checks["primary_sfs"]["ok"]
            and checks["primary_sfs"]["codec_matches_expected"]
            and checks["initrd"]["ok"]
            and k8["ok"] and k5["ok"]
            and not missing_fw
            and checks["base_sfs_present"]
            and checks.get("sd_card_img", {}).get("ok", False)
        )
        tier = "STANDALONE_BOOT_CHAIN_VERIFIED" if standalone_ok else "PARTIAL_FAILED"

    elif target in ("macmini-lts-x64", "x86_64-l64-601"):
        kern_rel = "vmlinuz" if "vmlinuz" in fmap else ("vmlinuz-lts" if "vmlinuz-lts" in fmap else None)
        k_chk = _check_kernel_magic(read_iso_file(kern_rel), "x86_64") if kern_rel else {"ok": False}
        checks["kernel"] = {"path": kern_rel, **k_chk}
        efi_ok = False
        if "boot/efiboot.img" in fmap:
            with tempfile.NamedTemporaryFile(suffix=".img") as tf:
                tf.write(read_iso_file("boot/efiboot.img"))
                tf.flush()
                efat = verify_fat_image(Path(tf.name))
                if "EFI/BOOT/BOOTX64.EFI" in efat["files"]:
                    efi_hdr = _check_pe32plus_efi(efat["reader"]("EFI/BOOT/BOOTX64.EFI", 4096))
                    efi_ok = efi_hdr["ok"] and "EFI/BOOT/grub.cfg" in efat["files"]
                    checks["efiboot_img"] = {"fat_type": efat["fat_type"], "bootx64_pe32plus": efi_hdr, "has_grub_cfg": "EFI/BOOT/grub.cfg" in efat["files"]}
                else:
                    checks["efiboot_img"] = {"ok": False, "reason": "missing_BOOTX64.EFI"}
        else:
            checks["efiboot_img"] = {"ok": False, "reason": "missing_boot_efiboot_img"}

        # Verify grub.cfg referenced kernels & initrds ACTUALLY exist inside ISO
        missing_refs: list[str] = []
        if "boot/grub/grub.cfg" in fmap:
            gtxt = read_iso_file("boot/grub/grub.cfg").decode("utf-8", errors="replace")
            for ref in _extract_grub_referenced_paths(gtxt):
                if ref not in fmap:
                    missing_refs.append(ref)
        else:
            missing_refs.append("boot/grub/grub.cfg")
        checks["grub_cfg_missing_refs"] = missing_refs
        checks["base_sfs_present"] = any("senvia_base_" in k for k in fmap) or ("vmlinuz" in fmap and "initrd.xz" in fmap)

        et = iso_info["eltorito"]
        standalone_ok = (
            checks["primary_sfs"]["ok"]
            and checks["primary_sfs"]["codec_matches_expected"]
            and checks["initrd"]["ok"]
            and k_chk["ok"]
            and efi_ok
            and et.get("present")
            and et.get("validation_checksum_ok")
            and et.get("uefi_0xef_entry")
            and not missing_refs
            and checks["base_sfs_present"]
        )
        tier = "STANDALONE_BOOT_CHAIN_VERIFIED" if standalone_ok else "PARTIAL_FAILED"

    else:
        # x86-lhpup-503: only claim standalone if real 32-bit vmlinuz + initrd.gz exist
        has_kern = "vmlinuz" in fmap and _check_kernel_magic(read_iso_file("vmlinuz"), "i386")["ok"]
        checks["kernel_present"] = has_kern
        companion_ok = checks["primary_sfs"]["ok"] and checks["primary_sfs"]["codec_matches_expected"] and checks["initrd"]["codec"] == "gzip"
        tier = "STANDALONE_BOOT_CHAIN_VERIFIED" if (has_kern and companion_ok) else ("FRUGAL_COMPANION_SFS_VERIFIED" if companion_ok else "PARTIAL_FAILED")

    qemu_bin = "qemu-system-aarch64" if arch == "aarch64" else ("qemu-system-x86_64" if arch == "x86_64" else "qemu-system-i386")
    checks["qemu_runtime_test"] = {
        "binary": qemu_bin,
        "status": "SKIPPED_QEMU_NOT_INSTALLED_ON_HOST" if not shutil.which(qemu_bin) else "QEMU_AVAILABLE_MANUAL_RUN",
    }

    return {
        "target": target,
        "arch": arch,
        "iso_name": iso_path.name,
        "boot_verification_tier": tier,
        "checks": checks,
    }


def run_self_test() -> None:
    with tempfile.TemporaryDirectory(prefix="senvia_boot_tools_") as td:
        tdir = Path(td)
        src = tdir / "src"
        (src / "EFI/BOOT").mkdir(parents=True)
        (src / "EFI/BOOT/BOOTX64.EFI").write_bytes(b"MZ" + b"\x00" * 58 + struct.pack("<I", 0x40) + b"PE\x00\x00" + struct.pack("<H", 0x8664) + b"\x00" * 18 + b"\x00" * 68 + struct.pack("<H", 10) + b"\x00" * 128)
        (src / "EFI/BOOT/grub.cfg").write_text("linux /vmlinuz-lts\ninitrd /initrd.senvia.xz\n", encoding="utf-8")
        esp = tdir / "efiboot.img"
        f16 = build_fat_image(src, esp, fat_type=16, volume_label="EFI_BOOT", size_mb=8)
        v16 = verify_fat_image(esp)
        assert v16["fat_type"] == 16 and "EFI/BOOT/BOOTX64.EFI" in v16["files"]
        assert _check_pe32plus_efi(v16["reader"]("EFI/BOOT/BOOTX64.EFI"))["ok"]

        iso_root = tdir / "iso_root"
        (iso_root / "boot").mkdir(parents=True)
        shutil.copy2(esp, iso_root / "boot/efiboot.img")
        (iso_root / "README_LONG_FILENAME_CHECK.txt").write_text("ok\n", encoding="utf-8")
        iso_out = tdir / "test.iso"
        iso_meta = build_bootable_iso9660_eltorito(iso_root, iso_out, "SENVIA_TEST", efiboot_img_rel="boot/efiboot.img")
        parsed = _read_iso_joliet_map(iso_out)
        assert parsed["eltorito"]["present"] and parsed["eltorito"]["validation_checksum_ok"] and parsed["eltorito"]["uefi_0xef_entry"]
        assert parsed["hybrid_mbr_has_0xef"] and "README_LONG_FILENAME_CHECK.txt" in parsed["files"]
        print("SENVIA_BOOT_IMAGE_TOOLS_SELF_TEST_OK", json.dumps({"fat16": f16, "iso": iso_meta}))


if __name__ == "__main__":
    import sys
    if "--self-test" in sys.argv:
        run_self_test()
    else:
        print("Use --self-test or import from build_all_isos_and_zip.py")
