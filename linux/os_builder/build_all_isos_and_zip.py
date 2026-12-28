#!/usr/bin/env python3
"""
SenviaOS v1.8.1 — Unified Multi-Distribution ISO & Downloadable Release ZIP Builder.

Builds valid ISO-9660 + Joliet images for all 4 SenviaOS Linux distributions from `linux/`:
  1. rpi-arm64       -> SenviaOS-v1.8.1-RPi-ARM64.iso
  2. macmini-lts-x64 -> SenviaOS-v1.8.1-MacMini-LTS-x86_64.iso
  3. x86_64-l64-601  -> SenviaOS-v1.8.1-Lighthouse64-Mariner-x86_64.iso
  4. x86-lhpup-503   -> SenviaOS-v1.8.1-LighthousePup503-x86.iso

Then writes SHA256SUMS.txt, DISTRO_RELEASE_MANIFEST.json, and QUICKSTART_FLASHING.md,
and bundles everything into a single downloadable archive:
  linux/dist/releases/SenviaOS-v1.8.1-Linux-Distros.zip

Cross-platform ISO mastering order:
  xorriso -as mkisofs (El Torito BIOS/EFI when present) -> genisoimage/mkisofs -> macOS hdiutil makehybrid

Zero third-party Python dependencies (pure stdlib).
"""
from __future__ import annotations

import argparse
import hashlib
import json
import os
import shutil
import subprocess
import sys
import tempfile
import zipfile
from datetime import datetime, timezone
from pathlib import Path

for _extra_bin in ("/opt/local/bin", "/opt/homebrew/bin", "/usr/local/bin"):
    if os.path.isdir(_extra_bin) and _extra_bin not in os.environ.get("PATH", "").split(os.pathsep):
        os.environ["PATH"] = _extra_bin + os.pathsep + os.environ.get("PATH", "")

BUILDER_DIR = Path(__file__).resolve().parent
LINUX_DIR = BUILDER_DIR.parent
DIST_DIR = LINUX_DIR / "dist"
CACHE_DIR = DIST_DIR / "cache"
RELEASES_DIR = DIST_DIR / "releases"
SENVIA_VER = "1.8.1"

sys.path.insert(0, str(BUILDER_DIR))
import build_sd_card_os as sd_builder  # noqa: E402

DISTRO_SPECS: dict[str, dict[str, str]] = {
    "rpi-arm64": {
        "iso_name": f"SenviaOS-v{SENVIA_VER}-RPi-ARM64.iso",
        "vol_id": "SENVIA_RPI64",
        "arch": "aarch64",
        "title": "SenviaOS Raspberry Pi 3/4/5/Zero 2 W (ARM64 Mariner 6.01 Layered-SFS)",
        "sfs_file": f"SenviaOS-v{SENVIA_VER}-RPi-Mariner-601-arm64.sfs",
    },
    "macmini-lts-x64": {
        "iso_name": f"SenviaOS-v{SENVIA_VER}-MacMini-LTS-x86_64.iso",
        "vol_id": "SENVIA_MAC64",
        "arch": "x86_64",
        "title": "SenviaOS Intel Mac mini Late 2014 & UEFI x86_64 (Linux 6.6 LTS + Apple EFI GPT)",
        "sfs_file": f"SenviaOS-v{SENVIA_VER}-MacMini-LTS-x86_64.sfs",
    },
    "x86_64-l64-601": {
        "iso_name": f"SenviaOS-v{SENVIA_VER}-Lighthouse64-Mariner-x86_64.iso",
        "vol_id": "SENVIA_L64",
        "arch": "x86_64",
        "title": "SenviaOS Lighthouse 64 Mariner 6.01 (x86_64 Layered-SFS + Frugal/ISO)",
        "sfs_file": f"SenviaOS-v{SENVIA_VER}-L64-601-x86_64.sfs",
    },
    "x86-lhpup-503": {
        "iso_name": f"SenviaOS-v{SENVIA_VER}-LighthousePup503-x86.iso",
        "vol_id": "SENVIA_LHP32",
        "arch": "i686",
        "title": "SenviaOS Lighthouse Pup 5.03 Mariner (32-bit x86 / Kernel 2.6.33 GZIP SFS)",
        "sfs_file": "SenviaOS_503_x86.sfs",
    },
}


def sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(1024 * 1024), b""):
            h.update(chunk)
    return h.hexdigest()


def verify_iso9660(iso_path: Path) -> None:
    if not iso_path.is_file():
        raise RuntimeError(f"ISO missing: {iso_path}")
    size = iso_path.stat().st_size
    if size <= 65536:
        raise RuntimeError(f"ISO too small ({size} bytes): {iso_path}")
    with iso_path.open("rb") as f:
        f.seek(0x8001)
        magic = f.read(5)
    if magic != b"CD001":
        raise RuntimeError(f"Invalid ISO-9660 PVD magic {magic!r} at 0x8001 in {iso_path}")


def copy_tree_deref(src: Path, dst: Path) -> None:
    """Copy a staging tree into iso_root dereferencing symlinks so ISO-9660 stays portable."""
    if not src.exists():
        return
    if src.is_file():
        dst.parent.mkdir(parents=True, exist_ok=True)
        shutil.copy2(src, dst)
        return
    dst.mkdir(parents=True, exist_ok=True)
    for item in src.iterdir():
        target = dst / item.name
        if item.is_symlink():
            if item.exists() and item.is_file():
                shutil.copy2(item.resolve(), target)
        elif item.is_dir():
            copy_tree_deref(item, target)
        elif item.is_file():
            shutil.copy2(item, target)


def run_cmd(cmd: list[str], cwd: Path = LINUX_DIR) -> None:
    print(f"[RUN]  {' '.join(cmd)}")
    res = subprocess.run(cmd, cwd=str(cwd))
    if res.returncode != 0:
        raise RuntimeError(f"Command failed ({res.returncode}): {' '.join(cmd)}")


def master_iso(iso_root: Path, out_iso: Path, vol_id: str) -> str:
    out_iso.parent.mkdir(parents=True, exist_ok=True)
    if out_iso.exists():
        out_iso.unlink()

    xorriso = shutil.which("xorriso")
    geniso = shutil.which("genisoimage") or shutil.which("mkisofs")
    hdiutil = Path("/usr/bin/hdiutil")

    if xorriso:
        cmd = [xorriso, "-as", "mkisofs", "-R", "-J", "-joliet-long", "-V", vol_id]
        if (iso_root / "isolinux.bin").is_file():
            cmd += [
                "-b", "isolinux.bin",
                "-c", "boot.cat",
                "-no-emul-boot",
                "-boot-load-size", "4",
                "-boot-info-table",
            ]
        elif (iso_root / "boot/isolinux/isolinux.bin").is_file():
            cmd += [
                "-b", "boot/isolinux/isolinux.bin",
                "-c", "boot/isolinux/boot.cat",
                "-no-emul-boot",
                "-boot-load-size", "4",
                "-boot-info-table",
            ]
        cmd += ["-o", str(out_iso), str(iso_root)]
        run_cmd(cmd)
        tool_used = "xorriso"
    elif geniso:
        cmd = [geniso, "-R", "-J", "-V", vol_id]
        if (iso_root / "isolinux.bin").is_file():
            cmd += ["-b", "isolinux.bin", "-c", "boot.cat", "-no-emul-boot", "-boot-load-size", "4", "-boot-info-table"]
        cmd += ["-o", str(out_iso), str(iso_root)]
        run_cmd(cmd)
        tool_used = Path(geniso).name
    elif hdiutil.is_file():
        cmd = [
            str(hdiutil),
            "makehybrid",
            "-iso",
            "-joliet",
            "-default-volume-name", vol_id,
            "-o", str(out_iso),
            str(iso_root),
        ]
        run_cmd(cmd)
        tool_used = "hdiutil-makehybrid"
    else:
        raise RuntimeError("No ISO mastering tool found (install xorriso, genisoimage, mkisofs, or run on macOS).")

    verify_iso9660(out_iso)
    return tool_used


def stage_distro_iso_root(target: str, work_iso_root: Path, with_base_iso: bool, fetch_upstream: bool) -> dict:
    spec = DISTRO_SPECS[target]
    if work_iso_root.exists():
        shutil.rmtree(work_iso_root)
    work_iso_root.mkdir(parents=True, exist_ok=True)

    # 1) Build target SquashFS layer + modular split .sfs packs
    if target == "rpi-arm64":
        run_cmd(["sh", str(BUILDER_DIR / "build_rpi_mariner601_img.sh")])
    elif target == "x86_64-l64-601":
        cached_iso = CACHE_DIR / "Lighthouse64-6.01-B_Mariner.iso"
        if with_base_iso and cached_iso.is_file():
            run_cmd(["sh", str(BUILDER_DIR / "remaster_lighthouse64_601.sh"), str(cached_iso)])
        else:
            run_cmd(["sh", str(BUILDER_DIR / "remaster_lighthouse64_601.sh")])
    elif target == "x86-lhpup-503":
        cached_503 = CACHE_DIR / "LighthousePup-5.03-G_Mariner.iso"
        if with_base_iso and cached_503.is_file():
            run_cmd(["sh", str(BUILDER_DIR / "remaster_lighthouse_503_x86.sh"), str(cached_503)])
        else:
            run_cmd(["sh", str(BUILDER_DIR / "remaster_lighthouse_503_x86.sh")])
    elif target == "macmini-lts-x64":
        run_cmd(["sh", str(BUILDER_DIR / "build_senvia_sfs.sh"), "macmini-lts-x64"])

    # 2) Stage SD/USB bootable tree when cached upstream artifacts exist (or --fetch was requested)
    staged_sd: Path | None = None
    has_rpi_cache = (CACHE_DIR / "rpi_firmware").is_dir() and (CACHE_DIR / "alpine-minirootfs-3.20.3-aarch64.tar.gz").is_file()
    has_mac_cache = (CACHE_DIR / "macmini").is_dir() and (CACHE_DIR / "alpine-minirootfs-3.20.3-x86_64.tar.gz").is_file()
    can_use_sd_stage = (
        fetch_upstream
        or (target == "rpi-arm64" and has_rpi_cache)
        or (target == "macmini-lts-x64" and has_mac_cache)
        or (target in ("x86_64-l64-601", "x86-lhpup-503"))
    )
    if can_use_sd_stage:
        try:
            local_base_iso = None
            if target == "x86_64-l64-601" and with_base_iso and (CACHE_DIR / "Lighthouse64-6.01-B_Mariner.iso").is_file():
                local_base_iso = CACHE_DIR / "Lighthouse64-6.01-B_Mariner.iso"
            staged_sd = sd_builder.stage_sd_card_tree(
                target=target,
                fetch_upstream=fetch_upstream,
                local_iso=local_base_iso,
            )
        except Exception as exc:
            print(f"[WARN] SD tree enrichment skipped for {target}: {exc}")

    # 3) Assemble ISO root from target kit + SD boot tree + modular .sfs layers
    if target == "rpi-arm64":
        copy_tree_deref(DIST_DIR / "rpi_mariner601_boot", work_iso_root)
    elif target == "x86_64-l64-601":
        copy_tree_deref(DIST_DIR / "x86_64_lighthouse64_601" / "iso_root", work_iso_root)
    elif target == "x86-lhpup-503":
        copy_tree_deref(DIST_DIR / "x86_lighthouse_503" / "iso_root", work_iso_root)

    if staged_sd is not None and staged_sd.is_dir():
        copy_tree_deref(staged_sd, work_iso_root)

    # Ensure primary .sfs is always present
    primary_sfs = DIST_DIR / spec["sfs_file"]
    if primary_sfs.is_file():
        sfs_dest = work_iso_root / "senvia" / spec["sfs_file"] if target in ("rpi-arm64", "macmini-lts-x64") else work_iso_root / spec["sfs_file"]
        sfs_dest.parent.mkdir(parents=True, exist_ok=True)
        if not sfs_dest.exists():
            shutil.copy2(primary_sfs, sfs_dest)

    # Include modular split .sfs packs under modular/
    mod_src = DIST_DIR / f"modular_{target}"
    if mod_src.is_dir():
        copy_tree_deref(mod_src, work_iso_root / "modular")

    # Include release readme & manifest inside every ISO
    manifest_src = BUILDER_DIR / "senvia_os_manifest.json"
    if manifest_src.is_file():
        shutil.copy2(manifest_src, work_iso_root / "senvia_os_manifest.json")
    (work_iso_root / "README_SENVIAOS.txt").write_text(
        f"SenviaOS v{SENVIA_VER} — {spec['title']}\n"
        f"Architecture : {spec['arch']}\n"
        f"Volume ID    : {spec['vol_id']}\n"
        f"Primary SFS  : {spec['sfs_file']}\n"
        f"Source Root  : linux/os_builder/build_all_isos_and_zip.py\n"
        "\n"
        "Boot/Deploy Notes:\n"
        "  - rpi-arm64      : Copy ISO contents onto a FAT32 SD partition (label SENVIA_BOOT) for Pi 3/4/5/Zero2W.\n"
        "  - macmini-lts-x64: Copy ISO contents onto a GPT FAT32 USB drive and hold Option (Alt) at Mac mini chime.\n"
        "  - x86_64-l64-601 : Frugal boot with Lighthouse 64 Mariner 6.01 (or run with --with-base-iso to bundle full 636 MB base ISO).\n"
        "  - x86-lhpup-503  : Legacy 32-bit x86 / kernel 2.6.33 GZIP SquashFS companion ISO (no XZ).\n",
        encoding="utf-8",
    )

    return {
        "target": target,
        "arch": spec["arch"],
        "title": spec["title"],
        "vol_id": spec["vol_id"],
        "primary_sfs": spec["sfs_file"],
        "with_base_iso": bool(with_base_iso),
        "enriched_with_sd_tree": bool(staged_sd is not None),
    }


def write_quickstart(out_dir: Path, entries: list[dict]) -> Path:
    lines = [
        f"# SenviaOS v{SENVIA_VER} — Linux Multi-Distribution Release Bundle",
        "",
        "Each `.iso` image below was mastered from `linux/` and verified for ISO-9660 `CD001` integrity.",
        "Check `SHA256SUMS.txt` before flashing.",
        "",
        "| Distribution | Arch | ISO Image | Size (MB) | SHA-256 (prefix) |",
        "| :--- | :--- | :--- | ---: | :--- |",
    ]
    for e in entries:
        mb = e["size_bytes"] / (1024 * 1024)
        lines.append(f"| `{e['target']}` | `{e['arch']}` | `{e['iso_name']}` | {mb:.1f} | `{e['sha256'][:16]}…` |")
    lines += [
        "",
        "## Quick Start",
        "- **Verify checksums:** `shasum -a 256 -c SHA256SUMS.txt` (macOS) or `sha256sum -c SHA256SUMS.txt` (Linux).",
        "- **Raspberry Pi (`rpi-arm64`):** Copy contents of `SenviaOS-v1.8.1-RPi-ARM64.iso` onto a FAT32 SD card labeled `SENVIA_BOOT` (or use `python3 linux/os_builder/build_sd_card_os.py --target rpi-arm64 --device /dev/diskX --yes-erase-device`).",
        "- **Intel Mac mini Late 2014 (`macmini-lts-x64`):** Copy contents onto a GPT FAT32 USB drive (`EFI/BOOT/BOOTX64.EFI` + `vmlinuz-lts` + `intel-ucode.img`), reboot holding **Option (Alt)**, select EFI Boot.",
        "- **Lighthouse 64 Mariner 6.01 (`x86_64-l64-601`):** Boot directly when built with `--with-base-iso`, or drop `SenviaOS-v1.8.1-L64-601-x86_64.sfs` onto your existing L64-601 USB/ISO root.",
        "- **Lighthouse Pup 5.03 Mariner (`x86-lhpup-503`):** Legacy 32-bit `i686` GZIP SquashFS companion ISO for Linux `2.6.33.2`.",
        "",
    ]
    qs = out_dir / "QUICKSTART_FLASHING.md"
    qs.write_text("\n".join(lines), encoding="utf-8")
    return qs


def run_self_test() -> None:
    with tempfile.TemporaryDirectory(prefix="senvia_iso_selftest_") as td:
        root = Path(td) / "iso_root"
        root.mkdir()
        (root / "README.txt").write_text("SenviaOS ISO self-test payload\n", encoding="utf-8")
        out_iso = Path(td) / "test.iso"
        tool = master_iso(root, out_iso, "SENVIA_TEST")
        verify_iso9660(out_iso)
        print("SENVIA_ISO_BUILDER_SELF_TEST_OK", json.dumps({
            "version": SENVIA_VER,
            "tool": tool,
            "iso_bytes": out_iso.stat().st_size,
            "targets": list(DISTRO_SPECS.keys()),
        }))


def main() -> None:
    ap = argparse.ArgumentParser(description=f"SenviaOS v{SENVIA_VER} Unified Multi-Distro ISO & ZIP Builder")
    ap.add_argument("--target", default="all", choices=["all", *DISTRO_SPECS.keys()])
    ap.add_argument("--with-base-iso", action="store_true", help="Bundle cached 636 MB Lighthouse 64 Mariner base ISO into x86_64-l64-601")
    ap.add_argument("--fetch", action="store_true", help="Fetch missing upstream firmware/rootfs artifacts before mastering ISOs")
    ap.add_argument("--zip-out", type=Path, default=None, help="Output path for downloadable release .zip")
    ap.add_argument("--no-zip", action="store_true", help="Build .iso images without packaging the release .zip")
    ap.add_argument("--self-test", action="store_true", help="Master & verify a tiny temporary ISO-9660 image")
    args = ap.parse_args()

    if args.self_test:
        run_self_test()
        return

    targets = list(DISTRO_SPECS.keys()) if args.target == "all" else [args.target]
    RELEASES_DIR.mkdir(parents=True, exist_ok=True)
    iso_work_base = DIST_DIR / "iso_staging"
    entries: list[dict] = []

    for t in targets:
        spec = DISTRO_SPECS[t]
        print(f"\n=== Mastering SenviaOS v{SENVIA_VER} ISO for '{t}' ({spec['iso_name']}) ===")
        work_root = iso_work_base / t
        meta = stage_distro_iso_root(t, work_root, with_base_iso=args.with_base_iso, fetch_upstream=args.fetch)
        out_iso = RELEASES_DIR / spec["iso_name"]
        tool_used = master_iso(work_root, out_iso, spec["vol_id"])
        sz = out_iso.stat().st_size
        digest = sha256_file(out_iso)
        entry = {
            **meta,
            "iso_name": spec["iso_name"],
            "iso_path": str(out_iso),
            "size_bytes": sz,
            "sha256": digest,
            "master_tool": tool_used,
        }
        entries.append(entry)
        print(f"[OK]   {spec['iso_name']} ({sz / (1024 * 1024):.1f} MB, tool={tool_used}, sha256={digest[:16]}...)")

    # Write SHA256SUMS.txt, manifest JSON & quickstart guide
    sha_lines = [f"{e['sha256']}  {e['iso_name']}" for e in entries]
    sha_path = RELEASES_DIR / "SHA256SUMS.txt"
    sha_path.write_text("\n".join(sha_lines) + "\n", encoding="utf-8")

    manifest_out = {
        "os_name": "SenviaOS",
        "version": SENVIA_VER,
        "built_at_utc": datetime.now(timezone.utc).isoformat(),
        "distributions": entries,
    }
    manifest_path = RELEASES_DIR / "DISTRO_RELEASE_MANIFEST.json"
    manifest_path.write_text(json.dumps(manifest_out, indent=2) + "\n", encoding="utf-8")

    qs_path = write_quickstart(RELEASES_DIR, entries)

    if not args.no_zip:
        zip_path = args.zip_out or (RELEASES_DIR / f"SenviaOS-v{SENVIA_VER}-Linux-Distros.zip")
        zip_path.parent.mkdir(parents=True, exist_ok=True)
        if zip_path.exists():
            zip_path.unlink()
        print(f"\n=== Packaging downloadable ZIP: {zip_path} ===")
        with zipfile.ZipFile(zip_path, "w", compression=zipfile.ZIP_DEFLATED, compresslevel=6, allowZip64=True) as zf:
            for e in entries:
                zf.write(e["iso_path"], arcname=f"SenviaOS-v{SENVIA_VER}-Linux/{e['iso_name']}")
            for extra in (sha_path, manifest_path, qs_path):
                zf.write(extra, arcname=f"SenviaOS-v{SENVIA_VER}-Linux/{extra.name}")
        zsz = zip_path.stat().st_size
        zsha = sha256_file(zip_path)
        (zip_path.parent / f"{zip_path.name}.sha256").write_text(f"{zsha}  {zip_path.name}\n", encoding="utf-8")
        print(f"[OK]   {zip_path} ({zsz / (1024 * 1024):.1f} MB, sha256={zsha[:16]}...)")


if __name__ == "__main__":
    main()
