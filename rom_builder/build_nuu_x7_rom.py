#!/usr/bin/env python3
"""
SenviaOS v1.8.5 Nuu X7 (S6601L / S6601LA / mt6765 / Android 14) Custom ROM Builder.

Produces a complete device-specific flashable & systemless ROM bundle in
`prebuilt/rom_staging/nuu_x7_s6601la/` (gitignored):
  - partitions/: stock boot_a, init_boot_a_magisk, vendor_boot_a, dtbo_a, lk_a,
                 logo, vbmeta_*_stock.img, and AVB-patched vbmeta*_verity_disabled.img
  - SenviaOS-v1.8.5-NuuX7-S6601LA-system.img (baked Android 14 ext4 rootfs via on-device dm-5 clone)
  - SenviaOS-v1.8.5-NuuX7-S6601LA-Magisk-ROM.zip (preserves senvia_bootanimation!)
  - SenviaOS-v1.8.5-NuuX7-S6601LA-Recovery-OTA.zip (includes real 720x1612 bootanimation.zip)
  - flash_nuu_x7_fastbootd.sh (safe Fastbootd flasher: --dry-run, --slot a|b)
  - rom_manifest_nuu_x7_sha256.json (SHA-256 & byte counts for every artifact)
"""

from __future__ import annotations

import argparse
import hashlib
import json
import os
import shutil
import struct
import subprocess
import sys
import tarfile
import tempfile
import time
import zipfile
from pathlib import Path

SCRIPT_DIR = Path(__file__).resolve().parent
sys.path.insert(0, str(SCRIPT_DIR))
import build_senvia_rom as base_rom  # noqa: E402

REPO_ROOT = base_rom.REPO_ROOT
SENVIA_VERSION = base_rom.SENVIA_VERSION
SENVIA_VERSION_CODE = base_rom.SENVIA_VERSION_CODE
TARGET_ID = "nuu_x7_s6601la"
SOC_ID = "mt6765_powervr_ge8320"
DEFAULT_OUT_DIR = REPO_ROOT / "prebuilt" / "rom_staging" / TARGET_ID
DEFAULT_APK = base_rom.DEFAULT_APK

AVB_MAGIC = b"AVB0"
AVB_FLAGS_OFFSET = 120
AVB_FLAGS_DISABLE_VERITY_AND_VERIFICATION = 3  # HASHTREE_DISABLED (1) | VERIFICATION_DISABLED (2)
EXTRA_EXT4_BLOCKS_4K = 53248  # +208 MiB temp workspace (trimmed with resize2fs -M + 32 MiB cushion)
TRIM_PAD_BLOCKS_4K = 8192     # +32 MiB cushion after resize2fs -M
MIN_DATA_FREE_BYTES = int(2.5 * 1024 * 1024 * 1024)
SPARSE_MAGIC = 0xED26FF3A
SPARSE_CHUNK_RAW = 0xCAC1
SPARSE_CHUNK_FILL = 0xCAC2
SPARSE_CHUNK_DONT_CARE = 0xCAC3
SPARSE_BLK_SZ = 4096
SPARSE_MAX_RAW_BLKS = 4096  # 16 MiB per RAW chunk

PULL_PARTITIONS: list[tuple[str, str]] = [
    ("boot_a", "boot_a.img"),
    ("init_boot_a", "init_boot_a_magisk.img"),
    ("vendor_boot_a", "vendor_boot_a.img"),
    ("dtbo_a", "dtbo_a.img"),
    ("lk_a", "lk_a.img"),
    ("logo", "logo.img"),
    ("vbmeta_a", "vbmeta_a_stock.img"),
    ("vbmeta_system_a", "vbmeta_system_a_stock.img"),
    ("vbmeta_vendor_a", "vbmeta_vendor_a_stock.img"),
]


def adb_base(serial: str | None) -> list[str]:
    return ["adb"] + (["-s", serial] if serial else [])


def run_cmd(cmd: list[str], check: bool = True, timeout: int = 600) -> subprocess.CompletedProcess[str]:
    res = subprocess.run(cmd, capture_output=True, text=True, timeout=timeout)
    if check and res.returncode != 0:
        raise RuntimeError(f"Command failed ({res.returncode}): {' '.join(cmd)}\nSTDOUT: {res.stdout}\nSTDERR: {res.stderr}")
    return res


def adb_shell(serial: str | None, shell_cmd: str, check: bool = True, timeout: int = 600) -> str:
    res = run_cmd(adb_base(serial) + ["shell", shell_cmd], check=check, timeout=timeout)
    return res.stdout


def patch_vbmeta_disable_verity(src_img: Path, dst_img: Path) -> dict:
    data = bytearray(src_img.read_bytes())
    if len(data) < AVB_FLAGS_OFFSET + 4 or bytes(data[0:4]) != AVB_MAGIC:
        raise ValueError(f"Invalid AVB vbmeta image (missing AVB0 magic): {src_img}")
    old_flags = struct.unpack_from(">I", data, AVB_FLAGS_OFFSET)[0]
    new_flags = old_flags | AVB_FLAGS_DISABLE_VERITY_AND_VERIFICATION
    struct.pack_into(">I", data, AVB_FLAGS_OFFSET, new_flags)
    dst_img.write_bytes(bytes(data))
    return {
        "source": src_img.name,
        "output": dst_img.name,
        "oldFlagsHex": f"0x{old_flags:08x}",
        "newFlagsHex": f"0x{new_flags:08x}",
        "bytes": dst_img.stat().st_size,
        "sha256": base_rom.sha256_file(dst_img),
    }


def encode_android_sparse_image(raw_img: Path, out_simg: Path, blk_sz: int = SPARSE_BLK_SZ) -> dict:
    """Pure-Python AOSP libsparse v1.0 encoder (FILL 0x00000000 for runs >= 2 zero blocks, RAW otherwise)."""
    raw_size = raw_img.stat().st_size
    if raw_size % blk_sz != 0:
        raise ValueError(f"Raw image size {raw_size} is not a multiple of block size {blk_sz}")
    total_blks = raw_size // blk_sz
    zero_blk = b"\x00" * blk_sz
    total_chunks = 0
    zero_run = 0
    raw_buf = bytearray()

    def flush_raw(fh) -> None:
        nonlocal total_chunks
        if not raw_buf:
            return
        n_blks = len(raw_buf) // blk_sz
        fh.write(struct.pack("<HHII", SPARSE_CHUNK_RAW, 0, n_blks, 12 + len(raw_buf)))
        fh.write(raw_buf)
        raw_buf.clear()
        total_chunks += 1

    def flush_zero(fh) -> None:
        nonlocal total_chunks, zero_run
        if zero_run == 0:
            return
        if zero_run >= 2:
            flush_raw(fh)
            fh.write(struct.pack("<HHII", SPARSE_CHUNK_FILL, 0, zero_run, 16))
            fh.write(b"\x00\x00\x00\x00")
            total_chunks += 1
        else:
            raw_buf.extend(zero_blk)
            if len(raw_buf) // blk_sz >= SPARSE_MAX_RAW_BLKS:
                flush_raw(fh)
        zero_run = 0

    with raw_img.open("rb") as fin, out_simg.open("wb") as fout:
        fout.write(struct.pack("<IHHHHIIII", SPARSE_MAGIC, 1, 0, 28, 12, blk_sz, total_blks, 0, 0))
        while True:
            blk = fin.read(blk_sz)
            if not blk:
                break
            if blk == zero_blk:
                zero_run += 1
            else:
                if zero_run > 0:
                    flush_zero(fout)
                raw_buf.extend(blk)
                if len(raw_buf) // blk_sz >= SPARSE_MAX_RAW_BLKS:
                    flush_raw(fout)
        if zero_run > 0:
            flush_zero(fout)
        flush_raw(fout)
        fout.seek(0)
        fout.write(struct.pack("<IHHHHIIII", SPARSE_MAGIC, 1, 0, 28, 12, blk_sz, total_blks, total_chunks, 0))
    simg_size = out_simg.stat().st_size
    return {
        "rawBytes": raw_size,
        "sparseBytes": simg_size,
        "ratio": round(simg_size / raw_size, 4) if raw_size else 1.0,
        "totalBlocks": total_blks,
        "totalChunks": total_chunks,
    }


def decode_android_sparse_image(simg: Path, out_raw: Path) -> int:
    """Pure-Python AOSP libsparse v1.0 decoder used by --self-test for exact round-trip verification."""
    with simg.open("rb") as fin, out_raw.open("wb") as fout:
        hdr = fin.read(28)
        magic, maj, minr, fh_sz, ch_sz, blk_sz, total_blks, total_chunks, _ = struct.unpack("<IHHHHIIII", hdr)
        if magic != SPARSE_MAGIC or maj != 1 or fh_sz != 28 or ch_sz != 12:
            raise ValueError(f"Invalid sparse header: magic=0x{magic:08x} v{maj}.{minr}")
        for _ in range(total_chunks):
            ctype, _, cblks, tot_sz = struct.unpack("<HHII", fin.read(12))
            if ctype == SPARSE_CHUNK_RAW:
                fout.write(fin.read(cblks * blk_sz))
            elif ctype == SPARSE_CHUNK_FILL:
                pat = fin.read(4)
                unit = pat * (blk_sz // 4)
                for _b in range(cblks):
                    fout.write(unit)
            elif ctype == SPARSE_CHUNK_DONT_CARE:
                fout.write(b"\x00" * (cblks * blk_sz))
            else:
                raise ValueError(f"Unknown sparse chunk type: 0x{ctype:04x} total_sz={tot_sz}")
    return out_raw.stat().st_size


def write_fastbootd_flasher(
    out_dir: Path,
    system_img_name: str,
    system_raw_size: int,
    flash_img_name: str | None = None,
) -> Path:
    flash_name = flash_img_name or system_img_name
    script = out_dir / "flash_nuu_x7_fastbootd.sh"
    content = f"""#!/usr/bin/env bash
# SenviaOS v{SENVIA_VERSION} (LivingCanopy) Nuu X7 (S6601L / S6601LA) Fastbootd Flasher
# SAFETY: Never touches userdata or MediaTek NVRAM/IMEI partitions
#         (nvram, nvdata, nvcfg, protect1, protect2, persist, proinfo, otp, seccfg).
set -euo pipefail

DIR="$(cd "$(dirname "${{BASH_SOURCE[0]}}")" && pwd -P)"
DRY_RUN=0
SLOT="a"
SKIP_LOGO=0
RESTORE_STOCK_LOGO=0

while [[ $# -gt 0 ]]; do
    case "$1" in
        --dry-run) DRY_RUN=1; shift ;;
        --skip-logo) SKIP_LOGO=1; shift ;;
        --restore-stock-logo) RESTORE_STOCK_LOGO=1; shift ;;
        --slot)
            SLOT="${{2:-a}}"
            if [[ "$SLOT" != "a" && "$SLOT" != "b" ]]; then
                echo "ERROR: --slot must be 'a' or 'b'" >&2
                exit 2
            fi
            shift 2
            ;;
        -h|--help)
            echo "Usage: $0 [--dry-run] [--slot a|b] [--skip-logo | --restore-stock-logo]"
            exit 0
            ;;
        *)
            echo "ERROR: Unknown argument: $1" >&2
            exit 2
            ;;
    esac
done

SYS_FLASH_IMG="$DIR/{flash_name}"
SYS_RAW_SIZE={system_raw_size}
VBMETA_IMG="$DIR/partitions/vbmeta_a_verity_disabled.img"
VBMETA_SYS_IMG="$DIR/partitions/vbmeta_system_a_verity_disabled.img"
INIT_BOOT_IMG="$DIR/partitions/init_boot_a_magisk.img"
LOGO_SENVIA_IMG="$DIR/partitions/logo_senvia.img"
LOGO_STOCK_IMG="$DIR/partitions/logo_stock.img"

for f in "$SYS_FLASH_IMG" "$VBMETA_IMG" "$VBMETA_SYS_IMG" "$INIT_BOOT_IMG"; do
    if [[ ! -f "$f" ]]; then
        echo "WARNING: Missing artifact: $f" >&2
        [[ "$DRY_RUN" -eq 0 ]] && exit 1
    fi
done

run_fb() {{
    if [[ "$DRY_RUN" -eq 1 ]]; then
        printf '[DRY-RUN] %s\\n' "$*"
    else
        printf '[RUN] %s\\n' "$*"
        "$@"
    fi
}}

echo "=== SenviaOS v{SENVIA_VERSION} Nuu X7 (S6601LA) Fastbootd Flasher (slot=_${{SLOT}}) ==="
echo "Flash image  : $SYS_FLASH_IMG (logical extent raw size: $SYS_RAW_SIZE bytes)"
if [[ "$RESTORE_STOCK_LOGO" -eq 1 && -f "$LOGO_STOCK_IMG" ]]; then
    run_fb fastboot flash logo "$LOGO_STOCK_IMG"
elif [[ "$SKIP_LOGO" -eq 0 && -f "$LOGO_SENVIA_IMG" ]]; then
    run_fb fastboot flash logo "$LOGO_SENVIA_IMG"
fi
run_fb fastboot --disable-verity --disable-verification flash "vbmeta_${{SLOT}}" "$VBMETA_IMG"
run_fb fastboot --disable-verity --disable-verification flash "vbmeta_system_${{SLOT}}" "$VBMETA_SYS_IMG"
run_fb fastboot reboot fastboot
run_fb fastboot resize-logical-partition "system_${{SLOT}}" "$SYS_RAW_SIZE"
run_fb fastboot flash "system_${{SLOT}}" "$SYS_FLASH_IMG"
run_fb fastboot flash "init_boot_${{SLOT}}" "$INIT_BOOT_IMG"
echo "Done. Review output above, then run: fastboot reboot"
"""
    script.write_text(content, encoding="utf-8")
    os.chmod(script, 0o755)
    return script


def build_posix_system_overlay_tar(overlay_root: Path, out_tar: Path) -> int:
    """Create a pure POSIX USTAR tar of `overlay_root/system` with zero macOS `._*` AppleDouble entries."""
    sys_dir = overlay_root / "system"
    if not sys_dir.is_dir():
        raise FileNotFoundError(f"Missing overlay system/ directory: {sys_dir}")
    file_count = 0
    with tarfile.open(out_tar, "w", format=tarfile.USTAR_FORMAT) as tf:
        for item in sorted(sys_dir.rglob("*")):
            if item.name.startswith("._") or item.name == ".DS_Store":
                continue
            rel = item.relative_to(overlay_root).as_posix()
            ti = tf.gettarinfo(str(item), arcname=rel)
            ti.pax_headers = {}
            is_bin = rel.startswith("system/bin/") and item.is_file()
            ti.uid = 0
            ti.gid = 2000 if is_bin else 0
            ti.uname = "root"
            ti.gname = "shell" if is_bin else "root"
            if item.is_dir():
                ti.mode = 0o755
                tf.addfile(ti)
            elif item.is_file():
                ti.mode = 0o755 if is_bin else 0o644
                with item.open("rb") as fh:
                    tf.addfile(ti, fh)
                file_count += 1
    return file_count


def audit_nuu_x7(serial: str | None) -> dict:
    props_list = [
        "ro.product.manufacturer",
        "ro.product.model",
        "ro.product.device",
        "ro.product.name",
        "ro.board.platform",
        "ro.hardware",
        "ro.product.cpu.abi",
        "ro.build.version.release",
        "ro.build.version.sdk",
        "ro.build.fingerprint",
        "ro.treble.enabled",
        "ro.vndk.version",
        "ro.boot.dynamic_partitions",
        "ro.boot.slot_suffix",
        "ro.boot.flash.locked",
        "ro.boot.vbmeta.device_state",
        "ro.boot.verifiedbootstate",
        "ro.control_privapp_permissions",
        "ro.senvia.rom.version",
        "ro.senvia.rom.target",
        "ro.senvia.rom.codename",
    ]
    shell_lines = [f'echo "{p}=$(getprop {p})"' for p in props_list]
    shell_lines.append('echo "SU_ID=$(su -c id 2>&1)"')
    shell_lines.append('echo "DATA_FREE_BYTES=$(df -k /data | tail -n 1 | awk \'{print $4 * 1024}\')"')
    shell_lines.append('echo "DM5_BYTES=$(su -c \'blockdev --getsize64 /dev/block/dm-5\' 2>/dev/null || echo 0)"')
    raw = adb_shell(serial, "\n".join(shell_lines))
    info: dict[str, str] = {}
    for line in raw.splitlines():
        if "=" in line:
            k, v = line.split("=", 1)
            info[k.strip()] = v.strip()

    model = info.get("ro.product.model", "")
    device = info.get("ro.product.device", "")
    platform = info.get("ro.board.platform", "")
    if "S6601L" not in model and "S6601LA" not in device:
        raise RuntimeError(f"Connected device is not Nuu X7 (model={model!r}, device={device!r})")
    if "mt6765" not in platform:
        raise RuntimeError(f"Unexpected SoC platform for Nuu X7: {platform!r}")
    if info.get("ro.boot.flash.locked") != "0":
        raise RuntimeError(f"Bootloader must be unlocked (ro.boot.flash.locked={info.get('ro.boot.flash.locked')!r})")
    if "uid=0" not in info.get("SU_ID", ""):
        raise RuntimeError(f"Magisk root su check failed: {info.get('SU_ID')!r}")
    data_free = int(info.get("DATA_FREE_BYTES", "0") or "0")
    if data_free < MIN_DATA_FREE_BYTES:
        raise RuntimeError(f"Insufficient free space on /data: {data_free} bytes (need >= {MIN_DATA_FREE_BYTES})")
    return info


def build_all(out_dir: Path, apk_path: Path, serial: str | None, rom_profile: str = "sovereign-lean") -> dict:
    if not apk_path.is_file():
        raise FileNotFoundError(f"APK not found: {apk_path}")
    out_dir.mkdir(parents=True, exist_ok=True)
    parts_dir = out_dir / "partitions"
    parts_dir.mkdir(parents=True, exist_ok=True)

    print("[1/6] Auditing connected Nuu X7 (S6601L/S6601LA) & saving lpdump layout...")
    profile = audit_nuu_x7(serial)
    (out_dir / "device_rom_profile_nuu_x7.json").write_text(json.dumps(profile, indent=2) + "\n", encoding="utf-8")
    lpdump_txt = adb_shell(serial, "su -c 'lpdump'")
    (out_dir / "lpdump_super_layout.txt").write_text(lpdump_txt, encoding="utf-8")

    print("[2/6] Dumping stock/Magisk partitions & 720x1612 Living Canopy bootanimation...")
    pull_commands = [
        "set -e",
        "rm -rf /data/local/tmp/senvia_nuu_pull",
        "mkdir -p /data/local/tmp/senvia_nuu_pull",
    ]
    for pname, fname in PULL_PARTITIONS:
        pull_commands.append(f'dd if="/dev/block/by-name/{pname}" of="/data/local/tmp/senvia_nuu_pull/{fname}" bs=4096 2>/dev/null')
    pull_commands.append(
        'if [ -f /data/adb/modules/senvia_bootanimation/system/product/media/bootanimation.zip ]; then '
        'cp -f /data/adb/modules/senvia_bootanimation/system/product/media/bootanimation.zip /data/local/tmp/senvia_nuu_pull/bootanimation_720x1612_nuu_x7.zip; '
        'elif [ -f /product/media/bootanimation.zip ]; then '
        'cp -f /product/media/bootanimation.zip /data/local/tmp/senvia_nuu_pull/bootanimation_720x1612_nuu_x7.zip; '
        'fi'
    )
    pull_commands.append("chmod -R a+rX /data/local/tmp/senvia_nuu_pull")
    adb_shell(serial, f"su -c '{'; '.join(pull_commands)}'", timeout=300)
    bootanim_dst: Path | None = None
    try:
        for _, fname in PULL_PARTITIONS:
            run_cmd(adb_base(serial) + ["pull", f"/data/local/tmp/senvia_nuu_pull/{fname}", str(parts_dir / fname)], timeout=180)
        ba_candidate = out_dir / "bootanimation_720x1612_nuu_x7.zip"
        if ba_candidate.is_file():
            bootanim_dst = ba_candidate
            print(f"    Using staged calm bootanimation: {ba_candidate.name} ({ba_candidate.stat().st_size} bytes)")
        else:
            res_ba = run_cmd(adb_base(serial) + ["pull", "/data/local/tmp/senvia_nuu_pull/bootanimation_720x1612_nuu_x7.zip", str(ba_candidate)], check=False, timeout=180)
            if res_ba.returncode == 0 and ba_candidate.is_file():
                bootanim_dst = ba_candidate
    finally:
        adb_shell(serial, "su -c 'rm -rf /data/local/tmp/senvia_nuu_pull'", check=False)

    # Preserve stock OEM logo backup once; never overwrite logo_stock.img with a patched logo.img!
    logo_stock = parts_dir / "logo_stock.img"
    logo_cur = parts_dir / "logo.img"
    logo_senvia = parts_dir / "logo_senvia.img"
    if not logo_stock.is_file() and logo_cur.is_file():
        shutil.copy2(logo_cur, logo_stock)
    if logo_stock.is_file():
        print("    Patching MediaTek logo_stock.img -> logo_senvia.img (SenviaOS calm splash)...")
        run_cmd([sys.executable, str(REPO_ROOT / "tools" / "patch_mtk_logo.py"), "--in", str(logo_stock), "--out", str(logo_senvia), "--self-test"], timeout=120)

    print("[3/6] Patching AVB vbmeta_a & vbmeta_system_a (HASHTREE_DISABLED | VERIFICATION_DISABLED)...")
    vbmeta_patches = [
        patch_vbmeta_disable_verity(parts_dir / "vbmeta_a_stock.img", parts_dir / "vbmeta_a_verity_disabled.img"),
        patch_vbmeta_disable_verity(parts_dir / "vbmeta_system_a_stock.img", parts_dir / "vbmeta_system_a_verity_disabled.img"),
    ]

    print(f"[4/6] Staging SenviaOS overlay (slim re-signed APK + arm64 JNI .so + CLI + profile={rom_profile})...")
    overlay_dir = out_dir / "overlay_nuu_x7"
    overlay_info = base_rom.stage_overlay_tree(
        overlay_dir,
        apk_path,
        self_test=False,
        bootanim_path=bootanim_dst,
        target_id=TARGET_ID,
        soc_id=SOC_ID,
        rom_profile=rom_profile,
    )
    overlay_tar = out_dir / "nuu_system_overlay.tar"
    tar_files = build_posix_system_overlay_tar(overlay_dir, overlay_tar)
    print(f"    Packed {tar_files} overlay files into {overlay_tar.name} ({overlay_tar.stat().st_size} bytes)")

    print("[5/6] Cloning dm-5, pre-baking dex2oat64 speed AOT, trimming ext4 (resize2fs -M + 32 MiB) & encoding .simg...")
    sys_img_name = f"SenviaOS-v{SENVIA_VERSION}-NuuX7-S6601LA-system.img"
    sys_simg_name = f"SenviaOS-v{SENVIA_VERSION}-NuuX7-S6601LA-system.simg"
    sys_img_local = out_dir / sys_img_name
    sys_simg_local = out_dir / sys_simg_name
    adb_shell(serial, "su -c 'rm -rf /data/local/tmp/senvia_img_build && mkdir -p /data/local/tmp/senvia_img_build && chown 2000:2000 /data/local/tmp/senvia_img_build && chmod 0777 /data/local/tmp/senvia_img_build'")
    run_cmd(adb_base(serial) + ["push", str(overlay_tar), "/data/local/tmp/senvia_img_build/nuu_system_overlay.tar"], timeout=180)

    bake_script = f"""set -eu
WORKDIR="/data/local/tmp/senvia_img_build"
IMG="$WORKDIR/system_senvia.img"
MNT="$WORKDIR/mnt"
OAT_OUT="$WORKDIR/oat_arm64"
BB="/data/adb/magisk/busybox"
LOOPDEV=""
MOUNTED=0
cleanup() {{
    if [ "$MOUNTED" -eq 1 ]; then
        sync || true
        /system/bin/umount "$MNT" 2>/dev/null || umount "$MNT" 2>/dev/null || true
    fi
    if [ -n "$LOOPDEV" ]; then
        /system/bin/losetup -d "$LOOPDEV" 2>/dev/null || true
    fi
}}
trap cleanup EXIT

mkdir -p "$MNT" "$OAT_OUT"
dd if=/dev/block/dm-5 of="$IMG" bs=4096 status=none
dd if=/dev/zero bs=4096 count={EXTRA_EXT4_BLOCKS_4K} >> "$IMG"
set +e
/system/bin/e2fsck -fy "$IMG" >/data/local/tmp/senvia_img_build/e2fsck_pre.log 2>&1
RC=$?
set -e
echo "E2FSCK_PRE_RC=$RC"
if [ "$RC" -ne 0 ] && [ "$RC" -ne 1 ]; then
    cat "$WORKDIR/e2fsck_pre.log"
    exit "$RC"
fi
/system/bin/resize2fs "$IMG" >/data/local/tmp/senvia_img_build/resize2fs.log 2>&1

chcon u:object_r:vold_data_file:s0 "$IMG"
LOOPDEV="$(/system/bin/losetup -f -s "$IMG")"
/system/bin/mount -t ext4 -o rw "$LOOPDEV" "$MNT"
MOUNTED=1

test -d "$MNT/system/priv-app" && test -f "$MNT/system/build.prop"
"$BB" tar -xf "$WORKDIR/nuu_system_overlay.tar" -C "$MNT"

if ! grep -q "^ro.senvia.rom.version=" "$MNT/system/build.prop"; then
    cat >> "$MNT/system/build.prop" <<'PROP'

# SenviaOS Custom ROM (Nuu X7 S6601LA)
ro.senvia.rom.version={SENVIA_VERSION}
ro.senvia.rom.version_code={SENVIA_VERSION_CODE}
ro.senvia.rom.codename=LivingCanopy
ro.senvia.rom.target={TARGET_ID}
ro.senvia.rom.soc={SOC_ID}
ro.senvia.rom.profile={rom_profile}
PROP
fi
chmod 0644 "$MNT/system/build.prop"
chcon u:object_r:system_file:s0 "$MNT/system/build.prop"

chown -R 0:0 "$MNT/system/priv-app/SenviaOS" "$MNT/system/etc/senvia"
chmod 0755 "$MNT/system/priv-app/SenviaOS" "$MNT/system/priv-app/SenviaOS/lib" "$MNT/system/priv-app/SenviaOS/lib/arm64" "$MNT/system/etc/senvia"
chmod 0644 "$MNT/system/priv-app/SenviaOS/SenviaOS.apk" "$MNT/system/etc/senvia/"*
chmod 0755 "$MNT/system/priv-app/SenviaOS/lib/arm64/"*.so
chown 0:0 "$MNT/system/etc/permissions/privapp-permissions-com.senvia.workspace.xml" "$MNT/system/etc/sysconfig/senviaos-default-workspace.xml" "$MNT/system/etc/init/senviaos.rc"
chmod 0644 "$MNT/system/etc/permissions/privapp-permissions-com.senvia.workspace.xml" "$MNT/system/etc/sysconfig/senviaos-default-workspace.xml" "$MNT/system/etc/init/senviaos.rc"
for b in senvia-ctl engine-ear-ctl senvia-workspace senvia-pack-installer llama-cli llama-server; do
    if [ -f "$MNT/system/bin/$b" ]; then
        chown 0:2000 "$MNT/system/bin/$b"
        chmod 0755 "$MNT/system/bin/$b"
        chcon u:object_r:system_file:s0 "$MNT/system/bin/$b"
    fi
done

# Pre-bake ART AOT speed native ARMv8 cortex-a53 machine code (.odex + .vdex)
BCP="$(tr '\\0' '\\n' < /proc/$(pidof zygote64)/environ | grep '^DEX2OATBOOTCLASSPATH=' | cut -d= -f2-)"
[ -z "$BCP" ] && BCP="$(tr '\\0' '\\n' < /proc/$(pidof zygote64)/environ | grep '^BOOTCLASSPATH=' | cut -d= -f2-)"
mkdir -p "$MNT/system/priv-app/SenviaOS/oat/arm64"
/apex/com.android.art/bin/dex2oat64 \
    --dex-file="$MNT/system/priv-app/SenviaOS/SenviaOS.apk" \
    --dex-location=/system/priv-app/SenviaOS/SenviaOS.apk \
    --oat-file="$MNT/system/priv-app/SenviaOS/oat/arm64/SenviaOS.odex" \
    --output-vdex="$MNT/system/priv-app/SenviaOS/oat/arm64/SenviaOS.vdex" \
    --instruction-set=arm64 \
    --instruction-set-variant=cortex-a53 \
    --instruction-set-features=default \
    --class-loader-context='PCL[]' \
    --runtime-arg -Xbootclasspath:"$BCP" \
    --boot-image=/data/misc/apexdata/com.android.art/dalvik-cache/arm64/boot.art \
    --compiler-filter=speed
chown -R 0:0 "$MNT/system/priv-app/SenviaOS/oat"
chmod 0755 "$MNT/system/priv-app/SenviaOS/oat" "$MNT/system/priv-app/SenviaOS/oat/arm64"
chmod 0644 "$MNT/system/priv-app/SenviaOS/oat/arm64/SenviaOS.odex" "$MNT/system/priv-app/SenviaOS/oat/arm64/SenviaOS.vdex"
cp -f "$MNT/system/priv-app/SenviaOS/oat/arm64/SenviaOS.odex" "$MNT/system/priv-app/SenviaOS/oat/arm64/SenviaOS.vdex" "$OAT_OUT/"
chown -R 2000:2000 "$OAT_OUT"
chmod -R a+rX "$OAT_OUT"

chcon -R u:object_r:system_file:s0 "$MNT/system/priv-app/SenviaOS" "$MNT/system/etc/senvia"
chcon u:object_r:system_file:s0 "$MNT/system/etc/permissions/privapp-permissions-com.senvia.workspace.xml" "$MNT/system/etc/sysconfig/senviaos-default-workspace.xml" "$MNT/system/etc/init/senviaos.rc"

ls -laZ "$MNT/system/priv-app/SenviaOS" "$MNT/system/priv-app/SenviaOS/lib/arm64" "$MNT/system/priv-app/SenviaOS/oat/arm64"
df -h "$MNT"

sync
/system/bin/umount "$MNT" 2>/dev/null || umount "$MNT" 2>/dev/null || true
MOUNTED=0
if [ -n "$LOOPDEV" ]; then
    /system/bin/losetup -d "$LOOPDEV" 2>/dev/null || true
    LOOPDEV=""
fi

set +e
/system/bin/e2fsck -fy "$IMG" >/data/local/tmp/senvia_img_build/e2fsck_mid.log 2>&1
MRC=$?
set -e
echo "E2FSCK_MID_RC=$MRC"
if [ "$MRC" -ne 0 ] && [ "$MRC" -ne 1 ]; then
    cat "$WORKDIR/e2fsck_mid.log"
    exit "$MRC"
fi
/system/bin/resize2fs -M "$IMG" >/data/local/tmp/senvia_img_build/resize_min.log 2>&1
MIN_BLKS="$(/system/bin/tune2fs -l "$IMG" | awk '/^Block count:/ {{print $3}}')"
FINAL_BLKS=$(( MIN_BLKS + {TRIM_PAD_BLOCKS_4K} ))
FINAL_BYTES=$(( FINAL_BLKS * 4096 ))
echo "TRIM_BLOCKS min=$MIN_BLKS final=$FINAL_BLKS bytes=$FINAL_BYTES"
/system/bin/truncate -s "$FINAL_BYTES" "$IMG"
/system/bin/resize2fs "$IMG" "$FINAL_BLKS" >/data/local/tmp/senvia_img_build/resize_final.log 2>&1
/system/bin/e2fsck -fn "$IMG"
chcon u:object_r:shell_data_file:s0 "$IMG"
chown 2000:2000 "$IMG"
chmod 0644 "$IMG"
ls -laZ "$IMG"
"""
    bake_local = out_dir / "_bake_nuu_x7.sh"
    bake_local.write_text(bake_script, encoding="utf-8")
    try:
        run_cmd(adb_base(serial) + ["push", str(bake_local), "/data/local/tmp/senvia_img_build/bake.sh"], timeout=30)
        bake_out = adb_shell(serial, "su -c 'sh /data/local/tmp/senvia_img_build/bake.sh'", timeout=600)
        print("    On-device bake output:\n" + "\n".join("      " + ln for ln in bake_out.strip().splitlines()[-18:]))
        oat_local_dir = overlay_dir / "system" / "priv-app" / "SenviaOS" / "oat" / "arm64"
        oat_local_dir.mkdir(parents=True, exist_ok=True)
        run_cmd(adb_base(serial) + ["pull", "/data/local/tmp/senvia_img_build/oat_arm64/SenviaOS.odex", str(oat_local_dir / "SenviaOS.odex")], timeout=120)
        run_cmd(adb_base(serial) + ["pull", "/data/local/tmp/senvia_img_build/oat_arm64/SenviaOS.vdex", str(oat_local_dir / "SenviaOS.vdex")], timeout=120)
        run_cmd(adb_base(serial) + ["pull", "/data/local/tmp/senvia_img_build/system_senvia.img", str(sys_img_local)], timeout=600)
    finally:
        if bake_local.exists():
            bake_local.unlink()
        adb_shell(serial, "su -c 'rm -rf /data/local/tmp/senvia_img_build'", check=False)

    sparse_info = encode_android_sparse_image(sys_img_local, sys_simg_local)
    print(f"    Sparse image: {sys_simg_name} ({sparse_info['sparseBytes']} B, ratio={sparse_info['ratio']}, chunks={sparse_info['totalChunks']})")

    print("[6/6] Packaging Nuu X7 Magisk ROM zip (with AOT .odex/.vdex), Recovery OTA zip, Fastbootd flasher & manifest...")
    magisk_zip = out_dir / f"SenviaOS-v{SENVIA_VERSION}-NuuX7-S6601LA-Magisk-ROM.zip"
    ota_zip = out_dir / f"SenviaOS-v{SENVIA_VERSION}-NuuX7-S6601LA-Recovery-OTA.zip"
    base_rom.build_magisk_zip(overlay_dir, magisk_zip, target_id=TARGET_ID, soc_id=SOC_ID, include_bootanim=False, rom_profile=rom_profile)
    base_rom.build_recovery_ota_zip(overlay_dir, ota_zip)
    flasher = write_fastbootd_flasher(out_dir, sys_img_name, sys_img_local.stat().st_size, flash_img_name=sys_simg_name)

    artifacts = []
    for p in (sys_img_local, sys_simg_local, magisk_zip, ota_zip, flasher):
        artifacts.append({
            "file": p.name,
            "bytes": p.stat().st_size,
            "sha256": base_rom.sha256_file(p),
        })
    if bootanim_dst and bootanim_dst.is_file():
        artifacts.append({
            "file": bootanim_dst.name,
            "bytes": bootanim_dst.stat().st_size,
            "sha256": base_rom.sha256_file(bootanim_dst),
        })

    partition_manifest = []
    for p in sorted(parts_dir.glob("*.img")):
        partition_manifest.append({
            "file": f"partitions/{p.name}",
            "bytes": p.stat().st_size,
            "sha256": base_rom.sha256_file(p),
        })

    manifest = {
        "schema": "senviaos.nuu_x7_rom.v2",
        "version": SENVIA_VERSION,
        "versionCode": SENVIA_VERSION_CODE,
        "codename": "LivingCanopy",
        "target": TARGET_ID,
        "soc": SOC_ID,
        "profile": rom_profile,
        "generatedAtEpoch": int(time.time()),
        "deviceProfile": profile,
        "overlay": overlay_info,
        "sparseImage": sparse_info,
        "vbmetaPatches": vbmeta_patches,
        "artifacts": artifacts,
        "partitions": partition_manifest,
    }
    manifest_path = out_dir / "rom_manifest_nuu_x7_sha256.json"
    manifest_path.write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8")
    return manifest


def run_self_test() -> int:
    with tempfile.TemporaryDirectory(prefix="senvia_nuu_x7_test_") as td:
        tmp = Path(td)
        # 1. AVB vbmeta patching test
        fake_vb = tmp / "vbmeta_a_stock.img"
        buf = bytearray(4096)
        buf[0:4] = AVB_MAGIC
        struct.pack_into(">I", buf, AVB_FLAGS_OFFSET, 0)
        fake_vb.write_bytes(bytes(buf))
        patched_vb = tmp / "vbmeta_a_verity_disabled.img"
        patch_info = patch_vbmeta_disable_verity(fake_vb, patched_vb)
        assert patch_info["oldFlagsHex"] == "0x00000000"
        assert patch_info["newFlagsHex"] == "0x00000003"
        out_bytes = patched_vb.read_bytes()
        assert out_bytes[0:4] == AVB_MAGIC
        assert struct.unpack_from(">I", out_bytes, AVB_FLAGS_OFFSET)[0] == 3

        # 2. Android Sparse v1.0 exact byte-for-byte round-trip test
        raw_test = tmp / "raw_test.img"
        simg_test = tmp / "sparse_test.simg"
        dec_test = tmp / "decoded_test.img"
        payload = (b"\xA5" * 4096) + (b"\x00" * (4096 * 6)) + (b"\x5A" * 4096) + (b"\x00" * 4096) + (b"\x11" * 4096)
        raw_test.write_bytes(payload)
        sinfo = encode_android_sparse_image(raw_test, simg_test)
        assert sinfo["totalBlocks"] == 10 and sinfo["sparseBytes"] < len(payload)
        decode_android_sparse_image(simg_test, dec_test)
        assert dec_test.read_bytes() == payload, "Sparse encode/decode round-trip mismatch!"

        # 3. Overlay + POSIX tar + Magisk zip + Recovery OTA zip test
        overlay_dir = tmp / "overlay_nuu_x7"
        base_rom.stage_overlay_tree(overlay_dir, None, self_test=True, target_id=TARGET_ID, soc_id=SOC_ID, rom_profile="sovereign-lean")
        tar_path = tmp / "nuu_system_overlay.tar"
        count = build_posix_system_overlay_tar(overlay_dir, tar_path)
        assert count >= 6
        with tarfile.open(tar_path, "r") as tf:
            names = tf.getnames()
            assert not any("._" in n for n in names), "No macOS AppleDouble entries allowed"
            assert "system/etc/senvia/rom_release.json" in names
            assert "system/etc/senvia/rom_profile.conf" in names

        magisk_zip = tmp / f"SenviaOS-v{SENVIA_VERSION}-NuuX7-S6601LA-Magisk-ROM.zip"
        ota_zip = tmp / f"SenviaOS-v{SENVIA_VERSION}-NuuX7-S6601LA-Recovery-OTA.zip"
        base_rom.build_magisk_zip(overlay_dir, magisk_zip, target_id=TARGET_ID, soc_id=SOC_ID, include_bootanim=False, rom_profile="sovereign-lean")
        base_rom.build_recovery_ota_zip(overlay_dir, ota_zip)
        with zipfile.ZipFile(magisk_zip, "r") as zf:
            zn = set(zf.namelist())
            assert "system.prop" in zn
            assert not any(n.endswith("bootanimation.zip") for n in zn)
            sp = zf.read("system.prop").decode("utf-8")
            assert f"ro.senvia.rom.target={TARGET_ID}" in sp
            assert "ro.senvia.rom.profile=sovereign-lean" in sp

        # 4. Fastbootd flasher generation & dry-run (sparse flash + raw extent resize)
        flasher = write_fastbootd_flasher(
            tmp,
            f"SenviaOS-v{SENVIA_VERSION}-NuuX7-S6601LA-system.img",
            1245184000,
            flash_img_name=f"SenviaOS-v{SENVIA_VERSION}-NuuX7-S6601LA-system.simg",
        )
        res = run_cmd(["bash", str(flasher), "--dry-run", "--slot", "a"])
        assert "resize-logical-partition system_a 1245184000" in res.stdout
        assert "flash system_a" in res.stdout and "system.simg" in res.stdout
        assert "flash init_boot_a" in res.stdout
    print("OK: build_nuu_x7_rom self-test passed (AVB=0x03, libsparse round-trip, POSIX tar, Magisk/OTA zips, fastbootd dry-run).")
    return 0


def main() -> int:
    ap = argparse.ArgumentParser(description="SenviaOS v1.8.5 Nuu X7 (S6601LA / mt6765) Custom ROM Builder")
    ap.add_argument("--self-test", action="store_true", help="Run offline AVB/sparse/tar/zip/fastbootd self-test")
    ap.add_argument("--build-all", action="store_true", help="Pull Nuu X7 partitions, bake optimized ext4 + sparse .simg, and emit ROM bundle")
    ap.add_argument("--serial", type=str, default=None)
    ap.add_argument("--out-dir", type=Path, default=DEFAULT_OUT_DIR)
    ap.add_argument("--apk", type=Path, default=base_rom.DEFAULT_ROM_APK if base_rom.DEFAULT_ROM_APK.is_file() else DEFAULT_APK)
    ap.add_argument("--profile", choices=("sovereign-lean", "stock"), default="sovereign-lean")
    args = ap.parse_args()

    if args.self_test:
        return run_self_test()
    if args.build_all:
        m = build_all(args.out_dir, args.apk, args.serial, rom_profile=args.profile)
        print(json.dumps({
            "ok": True,
            "version": m["version"],
            "target": m["target"],
            "profile": m["profile"],
            "sparseImage": m["sparseImage"],
            "artifacts": m["artifacts"],
            "vbmetaPatches": m["vbmetaPatches"],
        }, indent=2))
        return 0
    ap.print_help()
    return 0


if __name__ == "__main__":
    sys.exit(main())
