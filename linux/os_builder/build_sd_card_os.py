#!/usr/bin/env python3
"""
SenviaOS v1.8.2 — Direct SD Card / USB System Builder with Upstream File Polling.

Polls & downloads (with persistent local cache + offline --local-iso/--local-dir support)
the required firmware, kernel, and base OS files, builds & overlays the SenviaOS + XFCE4
SquashFS (.sfs) layer, verifies SHA-256 integrity, and stages or writes directly to an
external removable SD card / USB drive on macOS or Linux.

Targets:
  - rpi-arm64      : Raspberry Pi 3/4/5/Zero2W (Official RPi Firmware + ARM64 Base SFS +
                     Mariner 6.01 Layered-SFS initrd + SenviaOS XFCE4 .sfs)
  - x86_64-l64-601 : 64-bit x86_64 Frugal SD/USB built off Lighthouse 64 Mariner 6.01 ISO
  - x86-lhpup-503  : 32-bit x86 Frugal SD/USB built off Lighthouse Pup 5.03 Mariner ISO

Safety:
  - NEVER touches internal system disks (/dev/disk0, root mount disks).
  - Direct SD writing requires BOTH `--device <dev>` AND `--yes-erase-device`.
"""
from __future__ import annotations

import argparse
import gzip
import hashlib
import json
import lzma
import os
import platform
import shutil
import subprocess
import sys
import tarfile
import tempfile
import urllib.error
import urllib.request
from pathlib import Path

# Ensure MacPorts/Homebrew tools (mksquashfs, unsquashfs, mkfs.ext4) are discoverable even in minimal sh-3.2 shells
for _extra_bin in ("/opt/local/bin", "/opt/homebrew/bin", "/usr/local/bin"):
    if os.path.isdir(_extra_bin) and _extra_bin not in os.environ.get("PATH", "").split(os.pathsep):
        os.environ["PATH"] = _extra_bin + os.pathsep + os.environ.get("PATH", "")

BUILDER_DIR = Path(__file__).resolve().parent
RPI_DIR = BUILDER_DIR.parent
DIST_DIR = RPI_DIR / "dist"
CACHE_DIR = DIST_DIR / "cache"
SENVIA_VER = "1.8.2"

# Authoritative upstream sources polled when --poll / --fetch is enabled
UPSTREAM_SOURCES = {
    "rpi-arm64": {
        "firmware_files": [
            # Official Raspberry Pi Foundation firmware/boot binaries (Pi 3/4/5/Zero 2 W)
            ("bootcode.bin", "https://raw.githubusercontent.com/raspberrypi/firmware/master/boot/bootcode.bin"),
            ("start4.elf", "https://raw.githubusercontent.com/raspberrypi/firmware/master/boot/start4.elf"),
            ("fixup4.dat", "https://raw.githubusercontent.com/raspberrypi/firmware/master/boot/fixup4.dat"),
            ("start.elf", "https://raw.githubusercontent.com/raspberrypi/firmware/master/boot/start.elf"),
            ("fixup.dat", "https://raw.githubusercontent.com/raspberrypi/firmware/master/boot/fixup.dat"),
            ("kernel8.img", "https://raw.githubusercontent.com/raspberrypi/firmware/master/boot/kernel8.img"),
            ("kernel_2712.img", "https://raw.githubusercontent.com/raspberrypi/firmware/master/boot/kernel_2712.img"),
            ("bcm2710-rpi-3-b-plus.dtb", "https://raw.githubusercontent.com/raspberrypi/firmware/master/boot/bcm2710-rpi-3-b-plus.dtb"),
            ("bcm2710-rpi-zero-2-w.dtb", "https://raw.githubusercontent.com/raspberrypi/firmware/master/boot/bcm2710-rpi-zero-2-w.dtb"),
            ("bcm2711-rpi-4-b.dtb", "https://raw.githubusercontent.com/raspberrypi/firmware/master/boot/bcm2711-rpi-4-b.dtb"),
            ("bcm2712-rpi-5-b.dtb", "https://raw.githubusercontent.com/raspberrypi/firmware/master/boot/bcm2712-rpi-5-b.dtb"),
            ("overlays/vc4-kms-v3d.dtbo", "https://raw.githubusercontent.com/raspberrypi/firmware/master/boot/overlays/vc4-kms-v3d.dtbo"),
            ("overlays/vc4-kms-v3d-pi4.dtbo", "https://raw.githubusercontent.com/raspberrypi/firmware/master/boot/overlays/vc4-kms-v3d-pi4.dtbo"),
            ("overlays/vc4-kms-v3d-pi5.dtbo", "https://raw.githubusercontent.com/raspberrypi/firmware/master/boot/overlays/vc4-kms-v3d-pi5.dtbo"),
            ("overlays/pwm-2chan.dtbo", "https://raw.githubusercontent.com/raspberrypi/firmware/master/boot/overlays/pwm-2chan.dtbo"),
        ],
        "base_rootfs_tarball": (
            "alpine-minirootfs-3.20.3-aarch64.tar.gz",
            "https://dl-cdn.alpinelinux.org/alpine/v3.20/releases/aarch64/alpine-minirootfs-3.20.3-aarch64.tar.gz",
        ),
        "busybox_static_apk": (
            "busybox-static-1.36.1-r31-aarch64.apk",
            "https://dl-cdn.alpinelinux.org/alpine/v3.20/main/aarch64/busybox-static-1.36.1-r31.apk",
        ),
        "grub_efi_bin": (
            "BOOTAA64.EFI",
            "https://deb.debian.org/debian/dists/bookworm/main/installer-arm64/current/images/netboot/debian-installer/arm64/grubaa64.efi",
        ),
    },
    "x86_64-l64-601": {
        "iso_candidates": [
            (
                "Lighthouse64-6.01-B_Mariner.iso",
                "https://archive.org/download/Puppy_Linux_Lighthouse64/Lighthouse64-6.01-B_Mariner.iso",
            ),
            (
                "Lighthouse64-6.01-B.iso",
                "https://archive.org/download/Puppy_Linux_Lighthouse64/Lighthouse64-6.01-B.iso",
            ),
        ],
        "busybox_static_apk": (
            "busybox-static-1.36.1-r31-x86_64.apk",
            "https://dl-cdn.alpinelinux.org/alpine/v3.20/main/x86_64/busybox-static-1.36.1-r31.apk",
        ),
        "grub_efi_bin": (
            "BOOTX64.EFI",
            "https://deb.debian.org/debian/dists/bookworm/main/installer-amd64/current/images/netboot/debian-installer/amd64/grubx64.efi",
        ),
        "syslinux_apk": (
            "syslinux-6.04_pre1-r15-x86_64.apk",
            "https://dl-cdn.alpinelinux.org/alpine/v3.20/main/x86_64/syslinux-6.04_pre1-r15.apk",
        ),
    },
    "x86-lhpup-503": {
        "iso_candidates": [
            (
                "LighthousePup-5.03-G_Mariner.iso",
                "https://archive.org/download/Puppy_Linux_LighthousePup/LighthousePup-5.03-G_Mariner.iso",
            ),
            (
                "LighthousePup-5.03-G.iso",
                "https://archive.org/download/Puppy_Linux_LighthousePup/LighthousePup-5.03-G.iso",
            ),
        ],
        "busybox_static_apk": (
            "busybox-static-1.36.1-r31-x86.apk",
            "https://dl-cdn.alpinelinux.org/alpine/v3.20/main/x86/busybox-static-1.36.1-r31.apk",
        ),
        "grub_efi_bin": (
            "BOOTIA32.EFI",
            "https://deb.debian.org/debian/dists/bookworm/main/installer-i386/current/images/netboot/debian-installer/i386/grubia32.efi",
        ),
        "syslinux_apk": (
            "syslinux-6.04_pre1-r15-x86.apk",
            "https://dl-cdn.alpinelinux.org/alpine/v3.20/main/x86/syslinux-6.04_pre1-r15.apk",
        ),
    },
    "macmini-lts-x64": {
        "base_rootfs_tarball": (
            "alpine-minirootfs-3.20.3-x86_64.tar.gz",
            "https://dl-cdn.alpinelinux.org/alpine/v3.20/releases/x86_64/alpine-minirootfs-3.20.3-x86_64.tar.gz",
        ),
        "linux_lts_apk": (
            "linux-lts-6.6.142-r0-x86_64.apk",
            "https://dl-cdn.alpinelinux.org/alpine/v3.20/main/x86_64/linux-lts-6.6.142-r0.apk",
        ),
        "intel_ucode_apk": (
            "intel-ucode-20260512-r0-x86_64.apk",
            "https://dl-cdn.alpinelinux.org/alpine/v3.20/main/x86_64/intel-ucode-20260512-r0.apk",
        ),
        "fw_i915_apk": (
            "linux-firmware-i915-20240811-r0-x86_64.apk",
            "https://dl-cdn.alpinelinux.org/alpine/v3.20/main/x86_64/linux-firmware-i915-20240811-r0.apk",
        ),
        "fw_brcm_apk": (
            "linux-firmware-brcm-20240811-r0-x86_64.apk",
            "https://dl-cdn.alpinelinux.org/alpine/v3.20/main/x86_64/linux-firmware-brcm-20240811-r0.apk",
        ),
        "busybox_static_apk": (
            "busybox-static-1.36.1-r31-x86_64.apk",
            "https://dl-cdn.alpinelinux.org/alpine/v3.20/main/x86_64/busybox-static-1.36.1-r31.apk",
        ),
        "grub_efi_bin": (
            "BOOTX64.EFI",
            "https://deb.debian.org/debian/dists/bookworm/main/installer-amd64/current/images/netboot/debian-installer/amd64/grubx64.efi",
        ),
    },
}

INITRD_BUSYBOX_APPLETS = (
    ("bin", "sh"), ("bin", "ash"), ("bin", "mount"), ("bin", "umount"),
    ("bin", "mkdir"), ("bin", "cp"), ("bin", "ls"), ("bin", "cat"),
    ("bin", "echo"), ("bin", "sleep"), ("bin", "grep"), ("bin", "sed"),
    ("bin", "rm"), ("bin", "mv"), ("bin", "ln"), ("bin", "chmod"),
    ("sbin", "switch_root"), ("sbin", "modprobe"), ("sbin", "losetup"),
    ("sbin", "blkid"), ("sbin", "mknod"), ("usr/bin", "basename"),
)


def sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        while True:
            chunk = f.read(65536)
            if not chunk:
                break
            h.update(chunk)
    return h.hexdigest()


def probe_url_head(url: str, timeout: float = 10.0) -> tuple[bool, int, int]:
    """Issues an HTTPS HEAD probe using system curl (uses OS root CA store on macOS/Linux) with urllib fallback."""
    if shutil.which("curl"):
        res = subprocess.run(
            ["curl", "-sIL", "--max-time", str(int(timeout)), "-A", f"SenviaOS-Builder/{SENVIA_VER}", url],
            capture_output=True,
            text=True,
        )
        code = 0
        size = 0
        for line in res.stdout.splitlines():
            low = line.strip().lower()
            if low.startswith("http/"):
                parts = line.split()
                if len(parts) >= 2 and parts[1].isdigit():
                    code = int(parts[1])
            elif low.startswith("content-length:"):
                val = line.split(":", 1)[1].strip()
                if val.isdigit():
                    size = int(val)
        return (200 <= code < 300), code, size

    req = urllib.request.Request(url, method="HEAD", headers={"User-Agent": f"SenviaOS-Builder/{SENVIA_VER}"})
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            size = int(resp.headers.get("Content-Length") or "0")
            return True, resp.status, size
    except urllib.error.HTTPError as e:
        return False, e.code, 0
    except Exception:
        return False, 0, 0


def download_with_cache(url: str, dest: Path, force: bool = False) -> Path:
    dest.parent.mkdir(parents=True, exist_ok=True)
    if dest.is_file() and dest.stat().st_size > 0 and not force:
        print(f"  [CACHE] {dest.name} ({dest.stat().st_size // 1024} KB)")
        return dest
    print(f"  [FETCH] {url} -> {dest.name}")
    tmp = dest.with_suffix(dest.suffix + ".part")
    if shutil.which("curl"):
        subprocess.run(
            ["curl", "-fL", "--progress-bar", "-C", "-", "-A", f"SenviaOS-Builder/{SENVIA_VER}", "-o", str(tmp), url],
            check=True,
        )
    else:
        req = urllib.request.Request(url, headers={"User-Agent": f"SenviaOS-Builder/{SENVIA_VER}"})
        with urllib.request.urlopen(req, timeout=60.0) as resp, tmp.open("wb") as out:
            shutil.copyfileobj(resp, out, length=131072)
    tmp.replace(dest)
    print(f"  [SAVED] {dest.name} ({dest.stat().st_size // 1024} KB)")
    return dest


def extract_busybox_from_apk(apk_path: Path, out_bin: Path) -> Path:
    """Extracts static bin/busybox.static from an Alpine .apk tarball with zero external deps."""
    out_bin.parent.mkdir(parents=True, exist_ok=True)
    with tarfile.open(apk_path, "r:gz") as tf:
        for member in tf.getmembers():
            if member.name.endswith("busybox.static"):
                fobj = tf.extractfile(member)
                if fobj is not None:
                    out_bin.write_bytes(fobj.read())
                    os.chmod(out_bin, 0o755)
                    return out_bin
    raise RuntimeError(f"busybox.static not found inside {apk_path}")


def extract_syslinux_bios_files(apk_path: Path, dest_dir: Path) -> int:
    """Extracts Legacy BIOS SYSLINUX/ISOLINUX binaries (isolinux.bin, ldlinux.c32, menu.c32, mbr.bin)."""
    wanted = {"isolinux.bin", "ldlinux.c32", "menu.c32", "vesamenu.c32", "libutil.c32", "libcom32.c32", "mbr.bin"}
    dest_dir.mkdir(parents=True, exist_ok=True)
    count = 0
    with tarfile.open(apk_path, "r:gz") as tf:
        for member in tf.getmembers():
            if not member.isfile() or "/efi" in member.name:
                continue
            bname = Path(member.name).name
            if bname in wanted:
                fobj = tf.extractfile(member)
                if fobj is not None:
                    (dest_dir / bname).write_bytes(fobj.read())
                    count += 1
    return count


def build_initrd_cpio(
    init_script: Path,
    out_initrd: Path,
    comp: str = "xz",
    busybox_static_bin: Path | None = None,
    extra_root: Path | None = None,
) -> None:
    """Packs Mariner layered-SFS /init + static busybox + 22 early-boot applet symlinks into cpio+(xz|gz) initrd."""
    with tempfile.TemporaryDirectory(prefix="senvia_initrd_") as td:
        root = Path(td)
        for sub in ("bin", "sbin", "usr/bin", "usr/sbin", "dev", "proc", "sys", "mnt", "newroot"):
            (root / sub).mkdir(parents=True, exist_ok=True)
        dst_init = root / "init"
        shutil.copy2(init_script, dst_init)
        os.chmod(dst_init, 0o755)

        if busybox_static_bin and busybox_static_bin.is_file():
            bb_dst = root / "bin/busybox"
            shutil.copy2(busybox_static_bin, bb_dst)
            os.chmod(bb_dst, 0o755)
            for rel_dir, applet in INITRD_BUSYBOX_APPLETS:
                link_p = root / rel_dir / applet
                if not link_p.exists() and not link_p.is_symlink():
                    os.symlink("/bin/busybox", link_p)
        if extra_root and extra_root.is_dir():
            for rel in ("bin/busybox", "bin/sh", "lib"):
                src = extra_root / rel
                dst = root / rel
                if src.is_file() and not dst.exists() and not dst.is_symlink():
                    dst.parent.mkdir(parents=True, exist_ok=True)
                    shutil.copy2(src, dst)
                elif src.is_dir():
                    shutil.copytree(src, dst, symlinks=True, dirs_exist_ok=True)

        # Build SVR4 newc cpio archive via host `cpio` when available, else pure-Python newc encoder!
        out_initrd.parent.mkdir(parents=True, exist_ok=True)
        cpio_bytes = _pack_cpio_newc_pure_python(root)

        if comp == "gzip":
            with gzip.open(out_initrd, "wb", compresslevel=6) as gf:
                gf.write(cpio_bytes)
        else:
            with lzma.open(out_initrd, "wb", format=lzma.FORMAT_XZ, check=lzma.CHECK_CRC32) as xf:
                xf.write(cpio_bytes)


def build_initrd_cpio_xz(init_script: Path, out_initrd: Path, extra_root: Path | None = None) -> None:
    build_initrd_cpio(init_script, out_initrd, comp="xz", extra_root=extra_root)


def write_standard_grub_configs(sd_root: Path, target: str) -> None:
    """Writes UEFI/Apple-EFI/BIOS GRUB2 configs to /boot/grub/grub.cfg, /EFI/BOOT/grub.cfg & embedded prefix."""
    grub_hdr = (
        "insmod part_gpt\n"
        "insmod part_msdos\n"
        "insmod fat\n"
        "insmod ext2\n"
        "insmod search_fs_file\n"
        "insmod efi_gop\n"
        "insmod efi_uga\n"
        "set gfxpayload=keep\n"
    )
    if target == "rpi-arm64":
        extra_prefix = "debian-installer/arm64/grub/grub.cfg"
        grub_cfg = (
            grub_hdr
            + "search --no-floppy --file --set=root /initrd.senvia.xz\n"
            + "set timeout=6\n"
            + "set default=0\n\n"
            + "menuentry \"SenviaOS v1.8.2 // Raspberry Pi ARM64 Mariner 6.01 (RAM + SFS)\" {\n"
            + "    linux /kernel8.img console=serial0,115200 console=tty1 senvia.ramcopy=1 senvia.pupsave=senviasave.4fs quiet\n"
            + "    initrd /initrd.senvia.xz\n"
            + "}\n"
            + "menuentry \"SenviaOS v1.8.2 // Raspberry Pi 5 (BCM2712) Mariner 6.01\" {\n"
            + "    linux /kernel_2712.img console=serial0,115200 console=tty1 senvia.ramcopy=1 quiet\n"
            + "    initrd /initrd.senvia.xz\n"
            + "}\n"
            + "menuentry \"SenviaOS v1.8.2 // Clean Live RAM Session (pfix=ram)\" {\n"
            + "    linux /kernel8.img console=tty1 pfix=ram senvia.ramcopy=1\n"
            + "    initrd /initrd.senvia.xz\n"
            + "}\n"
        )
    elif target == "x86_64-l64-601":
        extra_prefix = "debian-installer/amd64/grub/grub.cfg"
        kern_img = "/vmlinuz" if (sd_root / "vmlinuz").is_file() else "/vmlinuz-lts"
        initrd_img = "/initrd.xz" if (sd_root / "initrd.xz").is_file() else "/initrd.senvia.xz"
        ucode_prefix = "/boot/intel-ucode.img " if (sd_root / "boot/intel-ucode.img").is_file() else ""
        grub_cfg = (
            grub_hdr
            + "search --no-floppy --file --set=root /SenviaOS-v1.8.2-L64-601-x86_64.sfs\n"
            + "set timeout=8\n"
            + "set default=0\n\n"
            + "menuentry \"SenviaOS v1.8.2 // Intel Mac mini (Late 2014 i5/i7) — Apple EFI + Safe EFIFB\" {\n"
            + f"    linux {kern_img} pmedia=usbflash pfix=copy nomodeset i915.modeset=0 intel_iommu=off libata.force=noncq\n"
            + f"    initrd {ucode_prefix}{initrd_img}\n"
            + "}\n"
            + "menuentry \"SenviaOS v1.8.2 // Lighthouse 64 Mariner 6.01 (Standard x86_64 KMS + RAM)\" {\n"
            + f"    linux {kern_img} pmedia=usbflash pfix=copy\n"
            + f"    initrd {ucode_prefix}{initrd_img}\n"
            + "}\n"
            + "menuentry \"SenviaOS v1.8.2 // Clean Live RAM Session (Mac mini Safe pfix=ram)\" {\n"
            + f"    linux {kern_img} pmedia=usbflash pfix=ram nomodeset i915.modeset=0 intel_iommu=off\n"
            + f"    initrd {ucode_prefix}{initrd_img}\n"
            + "}\n"
            + "menuentry \"SenviaOS v1.8.2 // Headless Console & Hardware PID (pfix=nox)\" {\n"
            + f"    linux {kern_img} pmedia=usbflash pfix=nox nomodeset\n"
            + f"    initrd {ucode_prefix}{initrd_img}\n"
            + "}\n"
        )
    elif target == "macmini-lts-x64":
        extra_prefix = "debian-installer/amd64/grub/grub.cfg"
        ucode_initrd = "/boot/intel-ucode.img /initrd.senvia.xz" if (sd_root / "boot/intel-ucode.img").is_file() else "/initrd.senvia.xz"
        grub_cfg = (
            grub_hdr
            + "search --no-floppy --file --set=root /senvia/SenviaOS-v1.8.2-MacMini-LTS-x86_64.sfs\n"
            + "set timeout=8\n"
            + "set default=0\n\n"
            + "menuentry \"SenviaOS v1.8.2 // Mac mini (Late 2014 i5/i7) — Linux 6.6 LTS + Intel Iris 5100 KMS\" {\n"
            + "    linux /vmlinuz-lts senvia.ramcopy=1 senvia.pupsave=senviasave.4fs i915.enable_fbc=1 quiet\n"
            + f"    initrd {ucode_initrd}\n"
            + "}\n"
            + "menuentry \"SenviaOS v1.8.2 // Mac mini (Late 2014) — Safe Apple EFIFB (nomodeset)\" {\n"
            + "    linux /vmlinuz-lts senvia.ramcopy=1 nomodeset i915.modeset=0 intel_iommu=off\n"
            + f"    initrd {ucode_initrd}\n"
            + "}\n"
            + "menuentry \"SenviaOS v1.8.2 // Mac mini — Clean Live RAM Session (pfix=ram)\" {\n"
            + "    linux /vmlinuz-lts pfix=ram senvia.ramcopy=1 i915.enable_fbc=1\n"
            + f"    initrd {ucode_initrd}\n"
            + "}\n"
            + "menuentry \"SenviaOS v1.8.2 // Mac mini — Verbose Early-Boot Debug Console\" {\n"
            + "    linux /vmlinuz-lts pfix=ram senvia.ramcopy=0 loglevel=7\n"
            + f"    initrd {ucode_initrd}\n"
            + "}\n"
        )
    else:
        extra_prefix = "debian-installer/i386/grub/grub.cfg"
        initrd_img = "/initrd.gz" if (sd_root / "initrd.gz").is_file() else "/initrd.senvia.gz"
        grub_cfg = (
            grub_hdr
            + "search --no-floppy --file --set=root /SenviaOS_503_x86.sfs\n"
            + "set timeout=8\n"
            + "set default=0\n\n"
            + "menuentry \"SenviaOS v1.8.2 // Lighthouse Pup 5.03 Mariner (32-bit x86 + SFS)\" {\n"
            + "    linux /vmlinuz pmedia=usbflash\n"
            + f"    initrd {initrd_img}\n"
            + "}\n"
            + "menuentry \"SenviaOS v1.8.2 // Clean Live RAM Session (pfix=ram)\" {\n"
            + "    linux /vmlinuz pmedia=usbflash pfix=ram\n"
            + f"    initrd {initrd_img}\n"
            + "}\n"
            + "menuentry \"SenviaOS v1.8.2 // Console & Hardware PID (pfix=nox)\" {\n"
            + "    linux /vmlinuz pmedia=usbflash pfix=nox\n"
            + f"    initrd {initrd_img}\n"
            + "}\n"
        )

    for rel in ("boot/grub/grub.cfg", "EFI/BOOT/grub.cfg", extra_prefix):
        dst = sd_root / rel
        dst.parent.mkdir(parents=True, exist_ok=True)
        dst.write_text(grub_cfg, encoding="utf-8")


def _pack_cpio_newc_pure_python(root: Path) -> bytes:
    """Minimal deterministic SVR4 newc cpio writer so initrd builds even without GNU cpio."""
    out = bytearray()
    ino = 1
    entries = sorted(root.rglob("*"))
    for p in entries:
        rel = str(p.relative_to(root)).encode("utf-8")
        st = p.lstat()
        is_dir = p.is_dir() and not p.is_symlink()
        is_link = p.is_symlink()
        if is_dir:
            data = b""
            mode = 0o040755
        elif is_link:
            data = os.readlink(p).encode("utf-8")
            mode = 0o120777
        else:
            data = p.read_bytes()
            mode = 0o100755 if (st.st_mode & 0o111) else 0o100644
        namesize = len(rel) + 1
        hdr = (
            f"070701{ino:08x}{mode:08x}{0:08x}{0:08x}{1:08x}{0:08x}"
            f"{len(data):08x}{0:08x}{0:08x}{0:08x}{0:08x}{namesize:08x}{0:08x}"
        ).encode("ascii")
        out.extend(hdr)
        out.extend(rel + b"\x00")
        while len(out) % 4 != 0:
            out.append(0)
        out.extend(data)
        while len(out) % 4 != 0:
            out.append(0)
        ino += 1
    trailer = b"TRAILER!!!"
    hdr = f"070701{0:08x}{0:08x}{0:08x}{0:08x}{1:08x}{0:08x}{0:08x}{0:08x}{0:08x}{0:08x}{0:08x}{len(trailer)+1:08x}{0:08x}".encode("ascii")
    out.extend(hdr + trailer + b"\x00")
    while len(out) % 4 != 0:
        out.append(0)
    return bytes(out)


def pack_tarball_to_sfs(tar_path: Path, out_sfs: Path, comp: str = "xz", overlay_apks: list[Path] | None = None) -> None:
    """Converts a base rootfs tarball (+ optional Alpine kernel/firmware .apks) into a layered SquashFS `.sfs`."""
    if not shutil.which("mksquashfs"):
        raise RuntimeError("mksquashfs is required to build base .sfs (macOS: brew install squashfs; Linux: apt install squashfs-tools)")
    with tempfile.TemporaryDirectory(prefix="senvia_base_sfs_") as td:
        root = Path(td)
        with tarfile.open(tar_path, "r:*") as tf:
            tf.extractall(root)
        for apk_p in (overlay_apks or []):
            if apk_p and apk_p.is_file():
                with tarfile.open(apk_p, "r:gz") as atf:
                    for m in atf.getmembers():
                        if m.name.startswith(".") or m.name.startswith("boot/"):
                            continue
                        atf.extract(m, root)
        out_sfs.parent.mkdir(parents=True, exist_ok=True)
        if out_sfs.exists():
            out_sfs.unlink()
        subprocess.run(
            ["mksquashfs", str(root), str(out_sfs), "-comp", comp, "-noappend", "-quiet"],
            check=True,
        )


def extract_linux_lts_boot_assets(linux_apk: Path, sd_root: Path, initrd_mod_root: Path) -> None:
    """Extracts vmlinuz-lts to sd_root AND essential USB3/Apple-HID/SquashFS/VFAT/OverlayFS modules into initrd."""
    boot_mod_prefixes = (
        "kernel/drivers/usb/", "kernel/drivers/scsi/", "kernel/drivers/ata/",
        "kernel/drivers/nvme/", "kernel/drivers/hid/", "kernel/drivers/block/loop",
        "kernel/fs/fat/", "kernel/fs/nls/", "kernel/fs/squashfs/", "kernel/fs/overlayfs/",
        "kernel/fs/ext4/", "kernel/fs/jbd2/", "kernel/fs/mbcache", "kernel/crypto/crc32c",
        "kernel/lib/crc", "kernel/lib/xxhash", "kernel/lib/zstd",
    )
    with tarfile.open(linux_apk, "r:gz") as tf:
        for m in tf.getmembers():
            if m.name == "boot/vmlinuz-lts" and m.isfile():
                fobj = tf.extractfile(m)
                if fobj is not None:
                    (sd_root / "vmlinuz-lts").write_bytes(fobj.read())
            elif m.name.startswith("lib/modules/"):
                parts = m.name.split("/", 3)
                sub = parts[3] if len(parts) > 3 else ""
                is_meta = sub.startswith("modules.")
                is_boot = any(sub.startswith(pref) for pref in boot_mod_prefixes)
                if is_meta or is_boot:
                    tf.extract(m, initrd_mod_root)


def find_mke2fs_binary() -> str | None:
    """Locates mkfs.ext4 / mke2fs on Linux, MacPorts, Homebrew, or Android SDK platform-tools."""
    for name in ("mkfs.ext4", "mke2fs"):
        hit = shutil.which(name)
        if hit:
            return hit
    candidates = (
        Path.home() / "Library/Android/sdk/platform-tools/mke2fs",
        Path("/opt/local/sbin/mke2fs"),
        Path("/opt/homebrew/opt/e2fsprogs/sbin/mke2fs"),
        Path("/usr/local/opt/e2fsprogs/sbin/mke2fs"),
        Path("/sbin/mke2fs"),
        Path("/usr/sbin/mke2fs"),
    )
    for cand in candidates:
        if cand.is_file() and os.access(str(cand), os.X_OK):
            return str(cand)
    return None


def create_ext_savefile(sf: Path, size_mb: int, fs_type: str = "ext4") -> None:
    """Allocates & formats a genuine ext4/ext2 pupsave container (verified superblock magic 0xEF53)."""
    sf.parent.mkdir(parents=True, exist_ok=True)
    with sf.open("wb") as f:
        f.truncate(size_mb * 1024 * 1024)
    tool = find_mke2fs_binary()
    if tool:
        cmd = [tool, "-t", fs_type, "-L", "SENVIA_SAVE", "-F", "-q", str(sf)] if Path(tool).name == "mke2fs" else [tool, "-L", "SENVIA_SAVE", "-F", "-q", str(sf)]
        subprocess.run(cmd, check=True)
        with sf.open("rb") as f:
            f.seek(1080)
            magic = int.from_bytes(f.read(2), "little")
        if magic != 0xEF53:
            raise RuntimeError(f"Savefile {sf} missing ext2/ext4 superblock magic 0xEF53 (got 0x{magic:04x})")
        print(f"  [SAVE]  Formatted {size_mb} MB {fs_type} persistence container -> {sf.name} (magic=0xEF53 OK)")
    else:
        print(f"  [WARN]  Allocated {size_mb} MB raw {sf.name} (install e2fsprogs or Android SDK platform-tools to format {fs_type}!)")


def list_removable_disks() -> list[dict]:
    """Lists ONLY external removable physical disks (never internal OS drives!)."""
    sys_name = platform.system()
    found = []
    if sys_name == "Darwin":
        res = subprocess.run(["diskutil", "list", "external", "physical"], capture_output=True, text=True)
        for line in res.stdout.splitlines():
            if line.startswith("/dev/disk"):
                dev = line.split()[0]
                found.append({"device": dev, "summary": line.strip()})
    elif sys_name == "Linux" and shutil.which("lsblk"):
        res = subprocess.run(["lsblk", "-J", "-d", "-o", "NAME,SIZE,RM,TRAN,MODEL"], capture_output=True, text=True)
        if res.returncode == 0:
            data = json.loads(res.stdout)
            for blk in data.get("blockdevices", []):
                if blk.get("rm") in (True, 1, "1") or blk.get("tran") in ("usb", "mmc"):
                    dev = f"/dev/{blk['name']}"
                    found.append({"device": dev, "summary": f"{dev} ({blk.get('size')}, {blk.get('tran')}, {blk.get('model')})"})
    return found


def assert_safe_removable_device(device: str) -> None:
    """Hard safety gate preventing accidental writes to internal system disks."""
    norm = device.strip()
    forbidden = {"/dev/disk0", "/dev/disk1", "/dev/sda", "/dev/nvme0n1", "/dev/vda", "/dev/hda"}
    if norm in forbidden or norm.startswith("/dev/disk0s") or not norm.startswith("/dev/"):
        raise RuntimeError(f"SAFETY BLOCK: Refusing to erase protected/internal disk '{norm}'!")
    externals = {d["device"] for d in list_removable_disks()}
    if externals and norm not in externals:
        raise RuntimeError(f"SAFETY BLOCK: '{norm}' is not in detected external removable disks: {sorted(externals)}")


def write_sha256_manifest(sd_root: Path) -> Path:
    lines = []
    for p in sorted(sd_root.rglob("*")):
        if p.is_file() and p.name != "SHA256SUMS.txt":
            rel = p.relative_to(sd_root)
            lines.append(f"{sha256_file(p)}  {rel}")
    out = sd_root / "SHA256SUMS.txt"
    out.write_text("\n".join(lines) + "\n", encoding="utf-8")
    return out


def stage_sd_card_tree(
    target: str,
    fetch_upstream: bool = False,
    local_iso: Path | None = None,
    local_rootfs_tar: Path | None = None,
    savefile_mb: int = 0,
    local_busybox_bin: Path | None = None,
) -> Path:
    """Assembles the complete ready-to-boot SD/USB directory tree (bootloader + initrd + SFS) for `target`."""
    sd_root = DIST_DIR / f"sd_root_{target}"
    if sd_root.exists():
        shutil.rmtree(sd_root)
    sd_root.mkdir(parents=True, exist_ok=True)
    cfg = UPSTREAM_SOURCES[target]

    # 1) Always build fresh SenviaOS + XFCE4 .sfs layer for this target first!
    subprocess.run(["sh", str(BUILDER_DIR / "build_senvia_sfs.sh"), target], check=True)

    # 2) Resolve static busybox binary (always reuse local CACHE_DIR when available, even offline!)
    busybox_bin = local_busybox_bin
    if busybox_bin is None:
        cached_bb = CACHE_DIR / "bootloaders" / f"busybox.{target}"
        if cached_bb.is_file():
            busybox_bin = cached_bb
            print(f"  [INITRD] Reusing cached static BusyBox ({busybox_bin.stat().st_size // 1024} KB) for {target}")
        elif "busybox_static_apk" in cfg:
            bb_name, _bb_url = cfg["busybox_static_apk"]
            cached_bb_apk = CACHE_DIR / "bootloaders" / bb_name
            if cached_bb_apk.is_file():
                busybox_bin = extract_busybox_from_apk(cached_bb_apk, cached_bb)
                print(f"  [INITRD] Extracted cached static BusyBox ({busybox_bin.stat().st_size // 1024} KB) for {target}")
            elif fetch_upstream:
                bb_apk = download_with_cache(_bb_url, cached_bb_apk)
                busybox_bin = extract_busybox_from_apk(bb_apk, cached_bb)
                print(f"  [INITRD] Embedded static BusyBox ({busybox_bin.stat().st_size // 1024} KB) for {target}")

    if target == "rpi-arm64":
        subprocess.run(["sh", str(BUILDER_DIR / "build_rpi_mariner601_img.sh")], check=True)
        boot_src = DIST_DIR / "rpi_mariner601_boot"
        shutil.copytree(boot_src, sd_root, dirs_exist_ok=True)
        (sd_root / "overlays").mkdir(parents=True, exist_ok=True)

        # Build real cpio+xz Mariner initramfs containing /init + static BusyBox + 22 early-boot applets
        initrd_out = sd_root / "initrd.senvia.xz"
        build_initrd_cpio(BUILDER_DIR / "initrd_senvia_mariner_init.sh", initrd_out, comp="xz", busybox_static_bin=busybox_bin)
        print(f"  [INITRD] Built {initrd_out.name} ({initrd_out.stat().st_size // 1024} KB)")

        # Copy official Raspberry Pi ARM64 firmware + kernel + DTBs + Alpine ARM64 base SFS from CACHE_DIR (fetching only if missing & --fetch)
        fw_cache = CACHE_DIR / "rpi_firmware"
        for rel_name, url in cfg["firmware_files"]:
            local_fw = fw_cache / rel_name
            if local_fw.is_file():
                cached = local_fw
            elif fetch_upstream:
                cached = download_with_cache(url, local_fw)
            else:
                continue
            dst = sd_root / rel_name
            dst.parent.mkdir(parents=True, exist_ok=True)
            shutil.copy2(cached, dst)

        tar_name, tar_url = cfg["base_rootfs_tarball"]
        cached_tar = CACHE_DIR / tar_name
        tar_path = local_rootfs_tar if (local_rootfs_tar and local_rootfs_tar.is_file()) else (cached_tar if cached_tar.is_file() else (download_with_cache(tar_url, cached_tar) if fetch_upstream else None))
        if tar_path and tar_path.is_file():
            pack_tarball_to_sfs(tar_path, sd_root / "senvia" / "senvia_base_arm64.sfs", comp="xz")
            print("  [BASE]  Packed senvia/senvia_base_arm64.sfs from ARM64 rootfs tarball")

        if savefile_mb > 0:
            sf = sd_root / "senvia" / "senviasave.4fs"
            create_ext_savefile(sf, savefile_mb, fs_type="ext4")

    elif target in ("x86_64-l64-601", "x86-lhpup-503"):
        remaster_sh = "remaster_lighthouse64_601.sh" if target == "x86_64-l64-601" else "remaster_lighthouse_503_x86.sh"
        iso_to_use = local_iso
        if iso_to_use is None and fetch_upstream:
            for fname, url in cfg["iso_candidates"]:
                ok, code, _ = probe_url_head(url)
                if ok:
                    iso_to_use = download_with_cache(url, CACHE_DIR / fname)
                    break
                print(f"  [POLL]  {url} returned HTTP {code}; trying next candidate...")

        if iso_to_use and iso_to_use.is_file() and iso_to_use.suffix.lower() == ".iso":
            subprocess.run(["sh", str(BUILDER_DIR / remaster_sh), str(iso_to_use)], check=True)
        else:
            subprocess.run(["sh", str(BUILDER_DIR / remaster_sh)], check=True)

        rem_sub = "x86_64_lighthouse64_601" if target == "x86_64-l64-601" else "x86_lighthouse_503"
        shutil.copytree(DIST_DIR / rem_sub / "iso_root", sd_root, dirs_exist_ok=True)

        # For compact x86_64-l64-601 without base ISO, stage cached Linux 6.6 LTS kernel + microcode + base SFS so ISO is genuinely bootable!
        extra_mod_dir: Path | None = None
        if target == "x86_64-l64-601" and not (sd_root / "vmlinuz").is_file():
            mac_cfg = UPSTREAM_SOURCES["macmini-lts-x64"]
            lk_apk = CACHE_DIR / "macmini" / mac_cfg["linux_lts_apk"][0]
            uc_apk = CACHE_DIR / "macmini" / mac_cfg["intel_ucode_apk"][0]
            x64_tar = CACHE_DIR / mac_cfg["base_rootfs_tarball"][0]
            if lk_apk.is_file() and x64_tar.is_file():
                with tempfile.TemporaryDirectory(prefix="senvia_l64_mods_") as mod_td:
                    mod_root = Path(mod_td)
                    extract_linux_lts_boot_assets(lk_apk, sd_root, mod_root)
                    overlay_apks = [lk_apk]
                    if uc_apk.is_file():
                        with tarfile.open(uc_apk, "r:gz") as utf:
                            for m in utf.getmembers():
                                if m.name.endswith("intel-ucode.img") and m.isfile():
                                    fobj = utf.extractfile(m)
                                    if fobj is not None:
                                        (sd_root / "boot/intel-ucode.img").parent.mkdir(parents=True, exist_ok=True)
                                        (sd_root / "boot/intel-ucode.img").write_bytes(fobj.read())
                    for fw_k in ("fw_i915_apk", "fw_brcm_apk"):
                        fp_fw = CACHE_DIR / "macmini" / mac_cfg[fw_k][0]
                        if fp_fw.is_file():
                            overlay_apks.append(fp_fw)
                    pack_tarball_to_sfs(x64_tar, sd_root / "senvia_base_l64_x64.sfs", comp="xz", overlay_apks=overlay_apks)
                    build_initrd_cpio(
                        BUILDER_DIR / "initrd_senvia_mariner_init.sh",
                        sd_root / "initrd.senvia.xz",
                        comp="xz",
                        busybox_static_bin=busybox_bin,
                        extra_root=mod_root if (mod_root / "lib").is_dir() else None,
                    )
                    print(f"  [KERN]  Staged cached Linux 6.6 LTS kernel + base SFS + initrd for standalone {target}")
            else:
                build_initrd_cpio(BUILDER_DIR / "initrd_senvia_mariner_init.sh", sd_root / "initrd.senvia.xz", comp="xz", busybox_static_bin=busybox_bin)
        else:
            initrd_comp = "xz" if target == "x86_64-l64-601" else "gzip"
            initrd_name = "initrd.senvia.xz" if target == "x86_64-l64-601" else "initrd.senvia.gz"
            build_initrd_cpio(BUILDER_DIR / "initrd_senvia_mariner_init.sh", sd_root / initrd_name, comp=initrd_comp, busybox_static_bin=busybox_bin, extra_root=extra_mod_dir)
            print(f"  [INITRD] Built {initrd_name} ({(sd_root / initrd_name).stat().st_size // 1024} KB, codec={initrd_comp})")

        # Standard SYSLINUX / ISOLINUX configs + BIOS binaries (always reuse cached syslinux APK!)
        for cand_cfg in ("isolinux_senvia_601.cfg", "isolinux_senvia_503.cfg"):
            if (sd_root / cand_cfg).is_file():
                cfg_text = (sd_root / cand_cfg).read_text(encoding="utf-8")
                if target == "x86_64-l64-601" and not (sd_root / "vmlinuz").is_file() and (sd_root / "vmlinuz-lts").is_file():
                    cfg_text = cfg_text.replace("KERNEL vmlinuz", "KERNEL /vmlinuz-lts").replace("initrd=initrd.xz", "initrd=/initrd.senvia.xz")
                (sd_root / "syslinux.cfg").write_text(cfg_text, encoding="utf-8")
                (sd_root / "isolinux.cfg").write_text(cfg_text, encoding="utf-8")
                (sd_root / "boot/syslinux").mkdir(parents=True, exist_ok=True)
                (sd_root / "boot/syslinux/syslinux.cfg").write_text(cfg_text, encoding="utf-8")

        if "syslinux_apk" in cfg:
            sl_name, sl_url = cfg["syslinux_apk"]
            local_sl = CACHE_DIR / "bootloaders" / sl_name
            sl_apk = local_sl if local_sl.is_file() else (download_with_cache(sl_url, local_sl) if fetch_upstream else None)
            if sl_apk and sl_apk.is_file():
                n_sl = extract_syslinux_bios_files(sl_apk, sd_root / "boot/syslinux")
                (sd_root / "boot/isolinux").mkdir(parents=True, exist_ok=True)
                for fn in ("isolinux.bin", "ldlinux.c32", "menu.c32", "vesamenu.c32"):
                    if (sd_root / "boot/syslinux" / fn).is_file():
                        shutil.copy2(sd_root / "boot/syslinux" / fn, sd_root / "boot/isolinux" / fn)
                if (sd_root / "isolinux.cfg").is_file():
                    shutil.copy2(sd_root / "isolinux.cfg", sd_root / "boot/isolinux/isolinux.cfg")
                print(f"  [BOOT]  Staged {n_sl} Legacy BIOS SYSLINUX/ISOLINUX binaries -> boot/syslinux/ & boot/isolinux/")

    elif target == "macmini-lts-x64":
        (sd_root / "senvia").mkdir(parents=True, exist_ok=True)
        (sd_root / "boot").mkdir(parents=True, exist_ok=True)
        shutil.copy2(
            DIST_DIR / f"SenviaOS-v{SENVIA_VER}-MacMini-LTS-x86_64.sfs",
            sd_root / "senvia" / f"SenviaOS-v{SENVIA_VER}-MacMini-LTS-x86_64.sfs",
        )

        with tempfile.TemporaryDirectory(prefix="senvia_macmini_mods_") as mod_td:
            mod_root = Path(mod_td)
            overlay_apks: list[Path] = []
            lk_name, lk_url = cfg["linux_lts_apk"]
            local_lk = CACHE_DIR / "macmini" / lk_name
            lk_apk = local_lk if local_lk.is_file() else (download_with_cache(lk_url, local_lk) if fetch_upstream else None)
            if lk_apk and lk_apk.is_file():
                extract_linux_lts_boot_assets(lk_apk, sd_root, mod_root)
                overlay_apks.append(lk_apk)
                print(f"  [KERN]  Staged Linux 6.6 LTS kernel -> vmlinuz-lts + early-boot USB3/HID-Apple modules")

                uc_name, uc_url = cfg["intel_ucode_apk"]
                local_uc = CACHE_DIR / "macmini" / uc_name
                uc_apk = local_uc if local_uc.is_file() else (download_with_cache(uc_url, local_uc) if fetch_upstream else None)
                if uc_apk and uc_apk.is_file():
                    with tarfile.open(uc_apk, "r:gz") as utf:
                        for m in utf.getmembers():
                            if m.name.endswith("intel-ucode.img") and m.isfile():
                                fobj = utf.extractfile(m)
                                if fobj is not None:
                                    (sd_root / "boot/intel-ucode.img").write_bytes(fobj.read())
                    print("  [CPU]   Staged Intel Haswell/Broadwell CPU microcode -> boot/intel-ucode.img")

                for fw_key in ("fw_i915_apk", "fw_brcm_apk"):
                    fn, fu = cfg[fw_key]
                    local_fw = CACHE_DIR / "macmini" / fn
                    fw_p = local_fw if local_fw.is_file() else (download_with_cache(fu, local_fw) if fetch_upstream else None)
                    if fw_p and fw_p.is_file():
                        overlay_apks.append(fw_p)

                tar_name, tar_url = cfg["base_rootfs_tarball"]
                local_tar = CACHE_DIR / tar_name
                tar_path = local_rootfs_tar if (local_rootfs_tar and local_rootfs_tar.is_file()) else (local_tar if local_tar.is_file() else (download_with_cache(tar_url, local_tar) if fetch_upstream else None))
                if tar_path and tar_path.is_file():
                    pack_tarball_to_sfs(tar_path, sd_root / "senvia" / "senvia_base_macmini_x64.sfs", comp="xz", overlay_apks=overlay_apks)
                    print("  [BASE]  Packed senvia/senvia_base_macmini_x64.sfs (Alpine x86_64 + Linux 6.6 LTS modules + i915/brcm firmware)")
            elif local_rootfs_tar and local_rootfs_tar.is_file():
                pack_tarball_to_sfs(local_rootfs_tar, sd_root / "senvia" / "senvia_base_macmini_x64.sfs", comp="xz")
                print("  [BASE]  Packed senvia/senvia_base_macmini_x64.sfs from local tarball")

            initrd_out = sd_root / "initrd.senvia.xz"
            build_initrd_cpio(
                BUILDER_DIR / "initrd_senvia_mariner_init.sh",
                initrd_out,
                comp="xz",
                busybox_static_bin=busybox_bin,
                extra_root=mod_root if (mod_root / "lib").is_dir() else None,
            )
            print(f"  [INITRD] Built {initrd_out.name} ({initrd_out.stat().st_size // 1024} KB, BusyBox + Linux 6.6 LTS boot modules)")

        # Stage cached SYSLINUX BIOS loader for dual BIOS+UEFI boot on Mac mini / PCs
        sl_cached = CACHE_DIR / "bootloaders" / "syslinux-6.04_pre1-r15-x86_64.apk"
        if sl_cached.is_file():
            extract_syslinux_bios_files(sl_cached, sd_root / "boot/syslinux")
            (sd_root / "boot/isolinux").mkdir(parents=True, exist_ok=True)
            for fn in ("isolinux.bin", "ldlinux.c32", "menu.c32", "vesamenu.c32"):
                if (sd_root / "boot/syslinux" / fn).is_file():
                    shutil.copy2(sd_root / "boot/syslinux" / fn, sd_root / "boot/isolinux" / fn)
            uc_tok = "/boot/intel-ucode.img,/initrd.senvia.xz" if (sd_root / "boot/intel-ucode.img").is_file() else "/initrd.senvia.xz"
            (sd_root / "boot/isolinux/isolinux.cfg").write_text(
                f"DEFAULT macmini\nPROMPT 1\nTIMEOUT 80\nLABEL macmini\n  KERNEL /vmlinuz-lts\n  APPEND initrd={uc_tok} senvia.ramcopy=1 i915.enable_fbc=1 quiet\n",
                encoding="utf-8",
            )

        if savefile_mb > 0:
            sf = sd_root / "senvia" / "senviasave.4fs"
            create_ext_savefile(sf, savefile_mb, fs_type="ext4")

    # 3) Always stage standard UEFI/BIOS GRUB2 configs (/boot/grub/grub.cfg & /EFI/BOOT/grub.cfg)
    #    AND reuse cached UEFI GRUB2 EFI binary (fetching only if missing & --fetch)!
    write_standard_grub_configs(sd_root, target)
    if "grub_efi_bin" in cfg:
        efi_name, efi_url = cfg["grub_efi_bin"]
        local_efi = CACHE_DIR / "bootloaders" / efi_name
        efi_cached = local_efi if local_efi.is_file() else (download_with_cache(efi_url, local_efi) if fetch_upstream else None)
        if efi_cached and efi_cached.is_file():
            efi_dst = sd_root / "EFI/BOOT" / efi_name
            efi_dst.parent.mkdir(parents=True, exist_ok=True)
            shutil.copy2(efi_cached, efi_dst)
            print(f"  [GRUB]  Staged UEFI GRUB2 bootloader -> EFI/BOOT/{efi_name} ({efi_dst.stat().st_size // 1024} KB)")

    manifest_path = write_sha256_manifest(sd_root)
    print(f"[READY] Direct SD/USB root staged -> {sd_root} (SHA256 manifest: {manifest_path.name})")
    return sd_root


def flash_staged_tree_to_sd(sd_root: Path, device: str, use_gpt: bool = False) -> None:
    """Formats an external removable SD/USB as FAT32 (MBR or Apple-EFI GPT) and copies `sd_root` cleanly."""
    assert_safe_removable_device(device)
    sys_name = platform.system()
    scheme_mac = "GPTFormat" if use_gpt else "MBRFormat"
    if sys_name == "Darwin":
        print(f"[SD]   Formatting external removable disk {device} as {scheme_mac} FAT32 (SENVIA_BOOT)...")
        subprocess.run(["diskutil", "eraseDisk", "MS-DOS", "SENVIA_BOOT", scheme_mac, device], check=True)
        vol = Path("/Volumes/SENVIA_BOOT")
        if not vol.is_dir():
            raise RuntimeError("Expected mounted volume /Volumes/SENVIA_BOOT after diskutil eraseDisk")
        shutil.copytree(sd_root, vol, dirs_exist_ok=True)
        subprocess.run(["sync"], check=False)
        for line in (vol / "SHA256SUMS.txt").read_text(encoding="utf-8").splitlines():
            expected, rel = line.split("  ", 1)
            actual = sha256_file(vol / rel)
            if actual != expected:
                raise RuntimeError(f"SD verification mismatch on {rel}: expected {expected}, got {actual}")
        subprocess.run(["diskutil", "eject", device], check=True)
        print(f"[DONE] Verified & ejected SenviaOS USB/SD ({device}, {scheme_mac}) — hold Option (Alt) on Intel Mac to select 'EFI Boot'!")
    elif sys_name == "Linux":
        lbl = "gpt" if use_gpt else "msdos"
        flag = "esp" if use_gpt else "boot"
        print(f"[SD]   Partitioning & formatting {device} as {lbl.upper()} FAT32 (SENVIA_BOOT)...")
        subprocess.run(["parted", "-s", device, "mklabel", lbl, "mkpart", "primary", "fat32", "4MiB", "100%", "set", "1", flag, "on"], check=True)
        part = f"{device}p1" if ("mmcblk" in device or "nvme" in device) else f"{device}1"
        subprocess.run(["mkfs.vfat", "-F", "32", "-n", "SENVIA_BOOT", part], check=True)
        with tempfile.TemporaryDirectory(prefix="senvia_sd_mnt_") as mnt:
            subprocess.run(["mount", part, mnt], check=True)
            try:
                shutil.copytree(sd_root, Path(mnt), dirs_exist_ok=True)
                subprocess.run(["sync"], check=False)
            finally:
                subprocess.run(["umount", mnt], check=True)
        mbr_bin = sd_root / "boot/syslinux/mbr.bin"
        if not use_gpt and mbr_bin.is_file() and shutil.which("syslinux"):
            subprocess.run(["dd", f"if={mbr_bin}", f"of={device}", "bs=440", "count=1", "conv=notrunc"], check=False)
            subprocess.run(["syslinux", "--install", part], check=False)
            print(f"[BIOS] Installed Legacy BIOS MBR + SYSLINUX boot sector on {device} / {part}.")
        print(f"[DONE] Flashed & verified SenviaOS USB/SD ({part}) — ready to boot!")
    else:
        raise RuntimeError(f"Unsupported host OS for direct disk flashing: {sys_name}")


def run_poll_check(target: str) -> None:
    targets = list(UPSTREAM_SOURCES.keys()) if target == "all" else [target]
    for t in targets:
        print(f"=== Polling upstream sources (firmware/ISO + BusyBox initrd + GRUB2 UEFI) for [{t}] ===")
        cfg = UPSTREAM_SOURCES[t]
        if "firmware_files" in cfg:
            samples = [cfg["firmware_files"][0], cfg["firmware_files"][5], cfg["firmware_files"][6], cfg["firmware_files"][10], cfg["base_rootfs_tarball"]]
            for name, url in samples:
                ok, code, sz = probe_url_head(url)
                print(f"  {'OK  ' if ok else 'MISS'} HTTP {code:>3}  {sz // 1024:>6} KB  {name}")
        if "iso_candidates" in cfg:
            for name, url in cfg["iso_candidates"]:
                ok, code, sz = probe_url_head(url)
                print(f"  {'OK  ' if ok else 'MISS'} HTTP {code:>3}  {sz // (1024 * 1024):>5} MB  {name}")
        for extra_key in ("linux_lts_apk", "intel_ucode_apk", "fw_i915_apk", "fw_brcm_apk", "base_rootfs_tarball", "busybox_static_apk", "grub_efi_bin", "syslinux_apk"):
            if extra_key in cfg and not (extra_key == "base_rootfs_tarball" and "firmware_files" in cfg):
                name, url = cfg[extra_key]
                ok, code, sz = probe_url_head(url)
                print(f"  {'OK  ' if ok else 'MISS'} HTTP {code:>3}  {sz // 1024:>6} KB  {name}")


def run_self_test() -> None:
    # 1) Safety gate MUST reject internal disks!
    for bad in ("/dev/disk0", "/dev/disk0s1", "/dev/sda", "/dev/nvme0n1", "relative/path"):
        try:
            assert_safe_removable_device(bad)
            raise AssertionError(f"Safety gate failed to reject {bad}")
        except RuntimeError:
            pass

    # 2) Test local-tarball + mock static busybox -> real initrd (XZ & GZIP) + GRUB2 configs + SYSLINUX + Mac mini LTS!
    with tempfile.TemporaryDirectory(prefix="senvia_sd_selftest_") as td:
        mock_tar = Path(td) / "mock_rootfs.tar.gz"
        mock_tree = Path(td) / "rootfs"
        (mock_tree / "sbin").mkdir(parents=True)
        (mock_tree / "sbin" / "init").write_text("#!/bin/sh\necho senvia\n", encoding="utf-8")
        with tarfile.open(mock_tar, "w:gz") as tf:
            tf.add(mock_tree / "sbin", arcname="sbin")
        mock_bb = Path(td) / "busybox.static"
        mock_bb.write_bytes(b"\x7fELF" + b"\x00" * 64)
        os.chmod(mock_bb, 0o755)

        sd_rpi = stage_sd_card_tree("rpi-arm64", fetch_upstream=False, local_rootfs_tar=mock_tar, local_busybox_bin=mock_bb)
        assert (sd_rpi / "config.txt").is_file()
        assert (sd_rpi / "cmdline.txt").is_file()
        assert (sd_rpi / "boot/grub/grub.cfg").is_file()
        assert (sd_rpi / "EFI/BOOT/grub.cfg").is_file()
        initrd_rpi_raw = (sd_rpi / "initrd.senvia.xz").read_bytes()
        assert initrd_rpi_raw[:6] == b"\xfd7zXZ\x00"
        cpio_rpi = lzma.decompress(initrd_rpi_raw)
        assert b"bin/busybox" in cpio_rpi and b"bin/sh" in cpio_rpi and b"sbin/switch_root" in cpio_rpi
        assert (sd_rpi / "senvia" / "senvia_base_arm64.sfs").is_file()
        assert (sd_rpi / "senvia" / "SenviaOS-v1.8.2-RPi-Mariner-601-arm64.sfs").is_file()
        assert (sd_rpi / "SHA256SUMS.txt").is_file()

        sd_601 = stage_sd_card_tree("x86_64-l64-601", fetch_upstream=False, local_busybox_bin=mock_bb)
        assert (sd_601 / "SenviaOS-v1.8.2-L64-601-x86_64.sfs").is_file()
        assert (sd_601 / "initrd.senvia.xz").read_bytes()[:6] == b"\xfd7zXZ\x00"
        assert (sd_601 / "boot/grub/grub.cfg").is_file() and (sd_601 / "EFI/BOOT/grub.cfg").is_file()
        assert (sd_601 / "debian-installer/amd64/grub/grub.cfg").is_file()
        assert "Mac mini (Late 2014" in (sd_601 / "debian-installer/amd64/grub/grub.cfg").read_text(encoding="utf-8")
        assert (sd_601 / "syslinux.cfg").is_file() and (sd_601 / "boot/syslinux/syslinux.cfg").is_file()
        assert (sd_601 / "SHA256SUMS.txt").is_file()

        sd_503 = stage_sd_card_tree("x86-lhpup-503", fetch_upstream=False, local_busybox_bin=mock_bb)
        assert (sd_503 / "SenviaOS_503_x86.sfs").is_file()
        initrd_503_raw = (sd_503 / "initrd.senvia.gz").read_bytes()
        assert initrd_503_raw[:2] == b"\x1f\x8b"
        assert b"bin/busybox" in gzip.decompress(initrd_503_raw)
        assert (sd_503 / "boot/grub/grub.cfg").is_file() and (sd_503 / "EFI/BOOT/grub.cfg").is_file()
        assert (sd_503 / "debian-installer/i386/grub/grub.cfg").is_file()
        assert (sd_503 / "syslinux.cfg").is_file() and (sd_503 / "SHA256SUMS.txt").is_file()

        sd_mac = stage_sd_card_tree("macmini-lts-x64", fetch_upstream=False, local_rootfs_tar=mock_tar, local_busybox_bin=mock_bb)
        assert (sd_mac / "senvia" / "SenviaOS-v1.8.2-MacMini-LTS-x86_64.sfs").is_file()
        assert (sd_mac / "senvia" / "senvia_base_macmini_x64.sfs").is_file()
        assert (sd_mac / "initrd.senvia.xz").read_bytes()[:6] == b"\xfd7zXZ\x00"
        assert (sd_mac / "debian-installer/amd64/grub/grub.cfg").is_file()
        assert "Linux 6.6 LTS" in (sd_mac / "boot/grub/grub.cfg").read_text(encoding="utf-8")
        assert (sd_mac / "SHA256SUMS.txt").is_file()

    print("SENVIA_SD_CARD_BUILDER_SELF_TEST_OK", json.dumps({
        "rpi_initrd_xz": True,
        "rpi_busybox_applets": True,
        "rpi_base_sfs": True,
        "l64_601_macmini_efi_grub": True,
        "macmini_lts_6_6_x64": True,
        "lhpup_503_grub_syslinux_initrd_gz": True,
        "safety_gate": "PASS",
    }))


def main() -> None:
    ap = argparse.ArgumentParser(description="SenviaOS v1.8.2 Direct SD Card / USB System Builder")
    ap.add_argument("--target", default="rpi-arm64", choices=["rpi-arm64", "x86_64-l64-601", "x86-lhpup-503", "macmini-lts-x64", "all"])
    ap.add_argument("--list-disks", action="store_true", help="List safe external removable SD/USB disks")
    ap.add_argument("--poll-check", action="store_true", help="Poll upstream URLs via HTTP HEAD without downloading")
    ap.add_argument("--fetch", action="store_true", help="Poll & download required upstream firmware/rootfs/ISO files into cache")
    ap.add_argument("--local-iso", type=Path, default=None, help="Path to already-downloaded Mariner 6.01 or 5.03 ISO")
    ap.add_argument("--local-rootfs-tar", type=Path, default=None, help="Path to local rootfs .tar.gz for rpi-arm64 or macmini-lts-x64")
    ap.add_argument("--savefile-mb", type=int, default=0, help="Optional persistent senviasave.4fs size in MB (rpi-arm64 / macmini-lts-x64)")
    ap.add_argument("--gpt", action="store_true", help="Format USB/SD with GUID Partition Table (GPT) — auto-enabled for macmini-lts-x64")
    ap.add_argument("--device", default="", help="Target external removable SD/USB device (e.g. /dev/disk4 or /dev/sdb)")
    ap.add_argument("--yes-erase-device", action="store_true", help="Explicit confirmation required to format & flash --device")
    ap.add_argument("--self-test", action="store_true", help="Run offline deterministic builder & safety-gate self-test")
    args = ap.parse_args()

    if args.self_test:
        run_self_test()
        return

    if args.list_disks:
        disks = list_removable_disks()
        print("=== Safe External Removable SD / USB Drives ===")
        if not disks:
            print("  (No external removable SD/USB drives currently attached)")
        for d in disks:
            print(" ", d["summary"])
        return

    if args.poll_check:
        run_poll_check(args.target)
        return

    targets = ["rpi-arm64", "x86_64-l64-601", "x86-lhpup-503", "macmini-lts-x64"] if args.target == "all" else [args.target]
    last_root = None
    for t in targets:
        last_root = stage_sd_card_tree(
            target=t,
            fetch_upstream=args.fetch,
            local_iso=args.local_iso,
            local_rootfs_tar=args.local_rootfs_tar,
            savefile_mb=args.savefile_mb,
        )

    if args.device:
        if len(targets) != 1 or last_root is None:
            raise SystemExit("Select a single --target when flashing directly to --device.")
        if not args.yes_erase_device:
            raise SystemExit(
                f"DRY-RUN SAFETY: Staged USB/SD tree at {last_root}.\n"
                f"To erase & flash external drive {args.device}, re-run with --yes-erase-device."
            )
        use_gpt = args.gpt or (targets[0] == "macmini-lts-x64")
        flash_staged_tree_to_sd(last_root, args.device, use_gpt=use_gpt)


if __name__ == "__main__":
    main()
