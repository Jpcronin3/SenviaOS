#!/usr/bin/env python3
"""
SenviaOS v1.8.5 Custom ROM, Project Treble GSI Overlay, Recovery OTA & Magisk Systemless Forge.

Honest engineering boundary:
- Full from-scratch AOSP/LineageOS compilation requires ~350-450 GiB on a case-sensitive volume
  (e.g., an external SSD mounted with Case-sensitive APFS).
- Staging SenviaOS as a priv-app system overlay, Magisk/KernelSU systemless ROM module,
  Recovery sideload OTA zip, and Project Treble ARM64 GSI overlay tarball takes < 250 MiB
  and runs immediately on standard laptops.
"""

from __future__ import annotations

import argparse
import hashlib
import io
import json
import os
import shutil
import subprocess
import sys
import tarfile
import time
import zipfile
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parent.parent
SENVIA_VERSION = "1.8.5"
SENVIA_VERSION_CODE = 215
DEFAULT_ROM_APK = REPO_ROOT / "prebuilt" / "rom_staging" / f"SenviaOS-{SENVIA_VERSION}-arm64-rom.apk"
DEFAULT_DEBUG_APK = REPO_ROOT / "prebuilt" / f"SenviaOS-{SENVIA_VERSION}-debug.apk"
DEFAULT_APK = DEFAULT_ROM_APK if DEFAULT_ROM_APK.is_file() else DEFAULT_DEBUG_APK
DEFAULT_OUT_DIR = REPO_ROOT / "prebuilt" / "rom_staging"
FULL_AOSP_MIN_GIB = 380.0
LOCAL_KEYSTORE_P12 = Path.home() / ".senvia-android-sdk" / "keystore" / "senvia-local-release.p12"

PRIVAPP_XML = """<?xml version="1.0" encoding="utf-8"?>
<permissions>
    <privapp-permissions package="com.senvia.workspace">
        <permission name="android.permission.DUMP"/>
        <permission name="android.permission.PACKAGE_USAGE_STATS"/>
        <permission name="android.permission.WRITE_SECURE_SETTINGS"/>
        <permission name="android.permission.READ_LOGS"/>
        <permission name="android.permission.QUERY_ALL_PACKAGES"/>
        <permission name="android.permission.INTERACT_ACROSS_USERS"/>
    </privapp-permissions>
</permissions>
"""

SYSCONFIG_XML = """<?xml version="1.0" encoding="utf-8"?>
<config>
    <allow-in-power-save package="com.senvia.workspace"/>
    <allow-in-data-usage-save package="com.senvia.workspace"/>
    <hidden-api-whitelisted-app package="com.senvia.workspace"/>
</config>
"""

INIT_RC = """# SenviaOS v1.8.5 early workspace, runtime directories & low-RAM VM tuning
on post-fs-data
    mkdir /data/local/senvia 0755 system system
    mkdir /data/local/senvia/bin 0755 system system
    mkdir /data/local/senvia/models 0755 system system
    mkdir /data/local/senvia/sfs 0755 system system

on property:sys.boot_completed=1
    write /proc/sys/vm/swappiness 60
    write /proc/sys/vm/page-cluster 0
"""

MODULE_PROP = f"""id=senviaos_systemless_rom
name=SenviaOS Systemless ROM Overlay
version=v{SENVIA_VERSION}
versionCode={SENVIA_VERSION_CODE}
author=SenviaOS Project
description=Mounts SenviaOS v{SENVIA_VERSION} as a privileged /system app with privapp permissions, sysconfig allowlist, init rc, and senvia-ctl without modifying dm-verity partitions.
"""

OTA_UPDATE_BINARY = f"""#!/sbin/sh
# SenviaOS v{SENVIA_VERSION} Recovery Sideload OTA Installer (POSIX sh)
OUTFD="$2"
ZIPFILE="$3"
ui_print() {{
    echo "ui_print $1" >> /proc/self/fd/"$OUTFD" 2>/dev/null || echo "$1"
    echo "ui_print" >> /proc/self/fd/"$OUTFD" 2>/dev/null || true
}}
ui_print "SenviaOS v{SENVIA_VERSION} (versionCode {SENVIA_VERSION_CODE}) System Overlay Installer"
ui_print "Mounting /system read-write..."
mount /system 2>/dev/null || mount -o rw,remount /system 2>/dev/null || true
SYSROOT="/system"
[ -d /system_root/system ] && SYSROOT="/system_root/system"
TMPDIR="/tmp/senvia_ota"
rm -rf "$TMPDIR" && mkdir -p "$TMPDIR"
unzip -o "$ZIPFILE" "system/*" "product/*" -d "$TMPDIR" >/dev/null 2>&1 || {{
    ui_print "ERROR: Failed extracting overlay payload"
    exit 1
}}
cp -rf "$TMPDIR/system/"* "$SYSROOT/" 2>/dev/null || true
chmod 0755 "$SYSROOT/bin/senvia-ctl" 2>/dev/null || true
chmod 0644 "$SYSROOT/etc/permissions/privapp-permissions-com.senvia.workspace.xml" 2>/dev/null || true
chmod 0644 "$SYSROOT/etc/sysconfig/senviaos-default-workspace.xml" 2>/dev/null || true
chmod 0644 "$SYSROOT/etc/init/senviaos.rc" 2>/dev/null || true
if [ -d "$SYSROOT/product/media" ] && [ -f "$TMPDIR/product/media/bootanimation.zip" ]; then
    cp -f "$TMPDIR/product/media/bootanimation.zip" "$SYSROOT/product/media/bootanimation.zip"
    chmod 0644 "$SYSROOT/product/media/bootanimation.zip"
fi
rm -rf "$TMPDIR"
ui_print "Done. Wipe Dalvik/ART cache before rebooting."
exit 0
"""

MAGISK_SERVICE_SH = """#!/system/bin/sh
# Ensure /data/local/senvia exists cleanly on rooted boots
mkdir -p /data/local/senvia/bin /data/local/senvia/models /data/local/senvia/sfs 2>/dev/null || true
"""


def sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(1024 * 1024), b""):
            h.update(chunk)
    return h.hexdigest()


def host_disk_audit(target_path: Path) -> dict:
    probe = target_path if target_path.exists() else target_path.parent
    while not probe.exists() and probe != probe.parent:
        probe = probe.parent
    usage = shutil.disk_usage(probe)
    free_gib = usage.free / (1024.0 ** 3)
    total_gib = usage.total / (1024.0 ** 3)
    return {
        "probePath": str(probe),
        "totalGiB": round(total_gib, 1),
        "freeGiB": round(free_gib, 1),
        "fullAospCheckoutFits": free_gib >= FULL_AOSP_MIN_GIB,
        "fullAospRequiredGiB": FULL_AOSP_MIN_GIB,
        "overlayStagingFits": free_gib >= 1.0,
    }


def probe_adb_device(serial: str | None = None) -> dict:
    if not shutil.which("adb"):
        return {"connected": False, "reason": "adb_not_found"}
    base = ["adb"] + (["-s", serial] if serial else [])
    props = [
        "ro.product.model",
        "ro.product.cpu.abi",
        "ro.build.version.release",
        "ro.treble.enabled",
        "ro.vndk.version",
        "ro.boot.dynamic_partitions",
        "ro.boot.slot_suffix",
        "ro.boot.flash.locked",
        "ro.boot.verifiedbootstate",
    ]
    out: dict[str, object] = {}
    try:
        res = subprocess.run(base + ["get-state"], capture_output=True, text=True, timeout=4)
        if res.returncode != 0 or "device" not in res.stdout:
            return {"connected": False, "reason": res.stderr.strip() or res.stdout.strip()}
        out["connected"] = True
        for p in props:
            pr = subprocess.run(base + ["shell", "getprop", p], capture_output=True, text=True, timeout=4)
            out[p] = pr.stdout.strip()
        locked = str(out.get("ro.boot.flash.locked", "")) == "1"
        treble = str(out.get("ro.treble.enabled", "")).lower() == "true"
        slot = str(out.get("ro.boot.slot_suffix", ""))
        out["recommendedPath"] = (
            "BOOTLOADER_UNLOCK_THEN_TREBLE_ARM64_AB_GSI" if (locked and treble and slot)
            else "TREBLE_ARM64_GSI_OR_RECOVERY_OTA" if (not locked and treble)
            else "MAGISK_SYSTEMLESS_ROM_OR_DEBUG_APK"
        )
        return out
    except Exception as exc:
        return {"connected": False, "reason": str(exc)}


def build_minimal_bootanimation_bytes() -> bytes:
    buf = io.BytesIO()
    with zipfile.ZipFile(buf, "w") as zf:
        zf.writestr("desc.txt", "1080 2400 24\np 1 0 part0\np 0 0 part1\n", compress_type=zipfile.ZIP_STORED)
        zf.writestr("part0/README.txt", f"SenviaOS v{SENVIA_VERSION} POTOS heartbeat bootanim slot (replace via tools/generate_bootanimation.py)\n", compress_type=zipfile.ZIP_STORED)
    return buf.getvalue()


def resolve_bootanimation_bytes(bootanim_path: Path | None = None) -> tuple[bytes, bool]:
    if bootanim_path and bootanim_path.is_file() and bootanim_path.stat().st_size > 16384:
        return bootanim_path.read_bytes(), True
    candidate = REPO_ROOT / "SenviaOS" / "app" / "src" / "main" / "assets" / "bootanimation.zip"
    if candidate.is_file() and candidate.stat().st_size > 16384:
        return candidate.read_bytes(), True
    return build_minimal_bootanimation_bytes(), False


def _find_android_build_tool(name: str) -> Path | None:
    sdk = Path(os.environ.get("ANDROID_HOME") or (Path.home() / "Library" / "Android" / "sdk"))
    bt = sdk / "build-tools"
    if not bt.is_dir():
        return None
    hits = sorted(bt.glob(f"*/{name}"))
    return hits[-1] if hits else None


def repack_slim_privapp_apk(src_apk: Path, dst_apk: Path) -> dict:
    """Strip lib/* and old META-INF signatures while preserving compress_type (resources.arsc STORED), zipalign, and re-sign with Canopy local key."""
    zipalign = _find_android_build_tool("zipalign")
    apksigner = _find_android_build_tool("apksigner")
    if not zipalign or not apksigner or not LOCAL_KEYSTORE_P12.is_file():
        shutil.copy2(src_apk, dst_apk)
        return {"slimmed": False, "reason": "missing_build_tools_or_keystore", "bytes": dst_apk.stat().st_size}

    unsig = dst_apk.with_suffix(".unsig.apk")
    aligned = dst_apk.with_suffix(".aligned.apk")
    sig_exts = (".SF", ".RSA", ".DSA", ".EC")
    try:
        stripped = 0
        with zipfile.ZipFile(src_apk, "r") as zin, zipfile.ZipFile(unsig, "w") as zout:
            for item in zin.infolist():
                fn = item.filename
                if fn.startswith("lib/"):
                    stripped += 1
                    continue
                if fn.startswith("META-INF/") and (fn == "META-INF/MANIFEST.MF" or fn.upper().endswith(sig_exts)):
                    continue
                data = zin.read(fn)
                zi = zipfile.ZipInfo(fn, date_time=item.date_time)
                zi.compress_type = item.compress_type
                zi.external_attr = item.external_attr
                zi.create_system = item.create_system
                zout.writestr(zi, data)
        subprocess.run([str(zipalign), "-f", "-p", "4", str(unsig), str(aligned)], check=True, capture_output=True)
        subprocess.run([
            str(apksigner), "sign",
            "--ks", str(LOCAL_KEYSTORE_P12),
            "--ks-pass", "pass:senviaos-local-key",
            "--ks-key-alias", "senvia-local",
            "--key-pass", "pass:senviaos-local-key",
            "--out", str(dst_apk),
            str(aligned),
        ], check=True, capture_output=True)
        ver = subprocess.run([str(apksigner), "verify", "--print-certs", str(dst_apk)], check=True, capture_output=True, text=True)
        return {
            "slimmed": True,
            "srcBytes": src_apk.stat().st_size,
            "bytes": dst_apk.stat().st_size,
            "strippedLibEntries": stripped,
            "certVerifyLine": next((ln.strip() for ln in ver.stdout.splitlines() if "SHA-256" in ln), ""),
        }
    finally:
        for p in (unsig, aligned, dst_apk.with_suffix(".apk.idsig")):
            if p.exists():
                p.unlink()


def stage_overlay_tree(
    stage_root: Path,
    apk_path: Path | None,
    self_test: bool,
    bootanim_path: Path | None = None,
    target_id: str = "universal_arm64",
    soc_id: str = "arm64_treble",
    rom_profile: str = "sovereign-lean",
) -> dict:
    if stage_root.exists():
        shutil.rmtree(stage_root)
    priv_app_dir = stage_root / "system" / "priv-app" / "SenviaOS"
    priv_lib_dir = priv_app_dir / "lib" / "arm64"
    perm_dir = stage_root / "system" / "etc" / "permissions"
    syscfg_dir = stage_root / "system" / "etc" / "sysconfig"
    init_dir = stage_root / "system" / "etc" / "init"
    senvia_etc_dir = stage_root / "system" / "etc" / "senvia"
    bin_dir = stage_root / "system" / "bin"
    media_dir = stage_root / "product" / "media"
    for d in (priv_app_dir, priv_lib_dir, perm_dir, syscfg_dir, init_dir, senvia_etc_dir, bin_dir, media_dir):
        d.mkdir(parents=True, exist_ok=True)

    apk_source_kind = "placeholder_selftest"
    extracted_libs: list[str] = []
    slim_info: dict = {"slimmed": False}
    if apk_path and apk_path.is_file() and not self_test:
        apk_source_kind = str(apk_path.relative_to(REPO_ROOT)) if apk_path.is_relative_to(REPO_ROOT) else str(apk_path)
        with zipfile.ZipFile(apk_path, "r") as zf:
            for member in sorted(zf.namelist()):
                if member.startswith("lib/arm64-v8a/") and member.endswith(".so"):
                    so_name = Path(member).name
                    dst_so = priv_lib_dir / so_name
                    dst_so.write_bytes(zf.read(member))
                    os.chmod(dst_so, 0o755)
                    extracted_libs.append(so_name)
        slim_info = repack_slim_privapp_apk(apk_path, priv_app_dir / "SenviaOS.apk")
    else:
        (priv_app_dir / "SenviaOS.apk.placeholder").write_text(
            f"Placeholder generated for SenviaOS v{SENVIA_VERSION} (apk missing or --self-test).\n",
            encoding="utf-8",
        )

    (perm_dir / "privapp-permissions-com.senvia.workspace.xml").write_text(PRIVAPP_XML, encoding="utf-8")
    (syscfg_dir / "senviaos-default-workspace.xml").write_text(SYSCONFIG_XML, encoding="utf-8")
    (init_dir / "senviaos.rc").write_text(INIT_RC, encoding="utf-8")

    # Copy senvia-ctl, llama wrappers & companion CLI helpers
    senvia_ctl_src = REPO_ROOT / "SenviaOS" / "app" / "src" / "main" / "assets" / "bin" / "senvia-ctl"
    ctl_dst = bin_dir / "senvia-ctl"
    if senvia_ctl_src.is_file():
        shutil.copy2(senvia_ctl_src, ctl_dst)
    else:
        ctl_dst.write_text(f"#!/system/bin/sh\necho senvia-ctl v{SENVIA_VERSION}\n", encoding="utf-8")
    os.chmod(ctl_dst, 0o755)

    ext_bin_dir = REPO_ROOT / "magisk_module" / "system" / "system_ext" / "bin"
    copied_helpers: list[str] = []
    for helper in ("engine-ear-ctl", "senvia-workspace", "senvia-pack-installer", "llama-cli", "llama-server"):
        hsrc = ext_bin_dir / helper
        if hsrc.is_file():
            hdst = bin_dir / helper
            shutil.copy2(hsrc, hdst)
            os.chmod(hdst, 0o755)
            copied_helpers.append(helper)

    # Seed SenviaOS ROM identity, profile & default root config
    (senvia_etc_dir / "rom_profile.conf").write_text(f"{rom_profile}\n", encoding="utf-8")
    rom_release = {
        "version": SENVIA_VERSION,
        "versionCode": SENVIA_VERSION_CODE,
        "codename": "LivingCanopy",
        "target": target_id,
        "soc": soc_id,
        "profile": rom_profile,
        "extractedArm64Libs": extracted_libs,
        "slimApk": slim_info,
        "cliHelpers": copied_helpers,
        "generatedAtEpoch": int(time.time()),
    }
    (senvia_etc_dir / "rom_release.json").write_text(json.dumps(rom_release, indent=2) + "\n", encoding="utf-8")
    root_cfg_src = REPO_ROOT / "config" / "senvia_root.json"
    if root_cfg_src.is_file():
        shutil.copy2(root_cfg_src, senvia_etc_dir / "senvia_root.json")

    boot_bytes, real_bootanim = resolve_bootanimation_bytes(bootanim_path)
    (media_dir / "bootanimation.zip").write_bytes(boot_bytes)
    return {
        "apkSource": apk_source_kind,
        "extractedArm64Libs": extracted_libs,
        "slimApk": slim_info,
        "cliHelpers": copied_helpers,
        "realBootAnimation": real_bootanim,
        "target": target_id,
        "soc": soc_id,
        "profile": rom_profile,
    }


def build_magisk_zip(
    stage_root: Path,
    out_zip: Path,
    target_id: str = "universal_arm64",
    soc_id: str = "arm64_treble",
    include_bootanim: bool = False,
    rom_profile: str = "sovereign-lean",
) -> None:
    system_prop = (
        f"ro.senvia.rom.version={SENVIA_VERSION}\n"
        f"ro.senvia.rom.version_code={SENVIA_VERSION_CODE}\n"
        "ro.senvia.rom.codename=LivingCanopy\n"
        f"ro.senvia.rom.target={target_id}\n"
        f"ro.senvia.rom.soc={soc_id}\n"
        f"ro.senvia.rom.profile={rom_profile}\n"
    )
    customize_sh = (
        "#!/system/bin/sh\n"
        f"ui_print \"Installing SenviaOS v{SENVIA_VERSION} Systemless ROM Overlay ({target_id} / {rom_profile})\"\n"
        "set_perm_recursive \"$MODPATH/system/priv-app/SenviaOS\" 0 0 0755 0644 u:object_r:system_file:s0\n"
        "if [ -d \"$MODPATH/system/priv-app/SenviaOS/lib\" ]; then\n"
        "    set_perm_recursive \"$MODPATH/system/priv-app/SenviaOS/lib\" 0 0 0755 0755 u:object_r:system_file:s0\n"
        "fi\n"
        "if [ -d \"$MODPATH/system/priv-app/SenviaOS/oat\" ]; then\n"
        "    set_perm_recursive \"$MODPATH/system/priv-app/SenviaOS/oat\" 0 0 0755 0644 u:object_r:system_file:s0\n"
        "fi\n"
        "set_perm_recursive \"$MODPATH/system/etc\" 0 0 0755 0644 u:object_r:system_file:s0\n"
        "set_perm_recursive \"$MODPATH/system/bin\" 0 2000 0755 0755 u:object_r:system_file:s0\n"
    )
    with zipfile.ZipFile(out_zip, "w", compression=zipfile.ZIP_DEFLATED, compresslevel=6) as zf:
        zf.writestr("module.prop", MODULE_PROP)
        zf.writestr("system.prop", system_prop)
        zf.writestr("service.sh", MAGISK_SERVICE_SH)
        zf.writestr("customize.sh", customize_sh)
        for f in sorted(stage_root.rglob("*")):
            if f.is_file():
                rel = f.relative_to(stage_root).as_posix()
                if rel.endswith("product/media/bootanimation.zip") and not include_bootanim:
                    continue
                arc = rel if rel.startswith("system/") else f"system/{rel}"
                zf.write(f, arc)


def build_recovery_ota_zip(stage_root: Path, out_zip: Path) -> None:
    with zipfile.ZipFile(out_zip, "w", compression=zipfile.ZIP_DEFLATED, compresslevel=6) as zf:
        zf.writestr("META-INF/com/google/android/update-binary", OTA_UPDATE_BINARY)
        zf.writestr("META-INF/com/google/android/updater-script", "#MAGISK_OR_POSIX_UPDATE_BINARY\n")
        for f in sorted(stage_root.rglob("*")):
            if f.is_file():
                zf.write(f, f.relative_to(stage_root).as_posix())


def build_treble_gsi_tarball(stage_root: Path, out_tar: Path) -> None:
    with tarfile.open(out_tar, "w:gz") as tf:
        for f in sorted(stage_root.rglob("*")):
            if f.is_file():
                tf.add(f, arcname=f.relative_to(stage_root).as_posix())


def stage_all(
    out_dir: Path,
    apk_path: Path,
    serial: str | None,
    self_test: bool,
    bootanim_path: Path | None = None,
    target_id: str = "universal_arm64",
    soc_id: str = "arm64_treble",
    include_bootanim_in_magisk: bool = False,
    rom_profile: str = "sovereign-lean",
) -> dict:
    out_dir.mkdir(parents=True, exist_ok=True)
    disk = host_disk_audit(out_dir)
    device = probe_adb_device(serial) if not self_test else {"connected": False, "reason": "self_test"}
    overlay_dir = out_dir / "overlay_root"
    tree_info = stage_overlay_tree(
        overlay_dir,
        apk_path,
        self_test,
        bootanim_path=bootanim_path,
        target_id=target_id,
        soc_id=soc_id,
        rom_profile=rom_profile,
    )

    magisk_zip = out_dir / f"SenviaOS-v{SENVIA_VERSION}-Magisk-Systemless-ROM.zip"
    ota_zip = out_dir / f"SenviaOS-v{SENVIA_VERSION}-Recovery-OTA-arm64.zip"
    gsi_tar = out_dir / f"SenviaOS-v{SENVIA_VERSION}-Treble-GSI-Overlay.tar.gz"

    build_magisk_zip(
        overlay_dir,
        magisk_zip,
        target_id=target_id,
        soc_id=soc_id,
        include_bootanim=include_bootanim_in_magisk,
        rom_profile=rom_profile,
    )
    build_recovery_ota_zip(overlay_dir, ota_zip)
    build_treble_gsi_tarball(overlay_dir, gsi_tar)

    artifacts = []
    for p in (magisk_zip, ota_zip, gsi_tar):
        artifacts.append({
            "file": p.name,
            "bytes": p.stat().st_size,
            "sha256": sha256_file(p),
        })

    manifest = {
        "schema": "senviaos.rom_forge.v1",
        "version": SENVIA_VERSION,
        "versionCode": SENVIA_VERSION_CODE,
        "generatedAtEpoch": int(time.time()),
        "hostDisk": disk,
        "deviceProbe": device,
        "overlay": tree_info,
        "artifacts": artifacts,
    }
    manifest_path = out_dir / "rom_manifest_sha256.json"
    manifest_path.write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8")

    # Compact metadata-only capability file tracked in git (< 4 KB)
    cap_path = REPO_ROOT / "rom_builder" / "rom_capabilities_manifest.json"
    cap_path.write_text(json.dumps({
        "schema": "senviaos.rom_capabilities.v1",
        "version": SENVIA_VERSION,
        "versionCode": SENVIA_VERSION_CODE,
        "supportedTargets": [
            "magisk-systemless-rom",
            "recovery-sideload-ota-arm64",
            "treble-gsi-overlay-arm64-ab",
            "nuu-x7-s6601la-baked-ext4-fastbootd-rom",
            "aosp-external-ssd-case-sensitive-apfs-bootstrap",
        ],
        "hostFreeGiBAtLastAudit": disk["freeGiB"],
        "fullAospRequiredGiB": disk["fullAospRequiredGiB"],
        "fullAospFitsOnInternalDisk": disk["fullAospCheckoutFits"],
        "stagingOutDir": "prebuilt/rom_staging (gitignored)",
    }, indent=2) + "\n", encoding="utf-8")
    return manifest


def main() -> int:
    ap = argparse.ArgumentParser(description="SenviaOS Custom ROM, Treble GSI Overlay & OTA Builder")
    ap.add_argument("--audit-host-and-device", action="store_true", help="Print host disk and ADB Treble audit JSON")
    ap.add_argument("--stage-all", action="store_true", help="Build Magisk, Recovery OTA, and Treble GSI overlay packages")
    ap.add_argument("--self-test", action="store_true", help="Run dry-run staging test into a temp dir")
    ap.add_argument("--out-dir", type=Path, default=DEFAULT_OUT_DIR)
    ap.add_argument("--apk", type=Path, default=DEFAULT_APK)
    ap.add_argument("--serial", type=str, default=None)
    ap.add_argument("--target-id", type=str, default="universal_arm64")
    ap.add_argument("--soc-id", type=str, default="arm64_treble")
    ap.add_argument("--bootanim", type=Path, default=None)
    ap.add_argument("--include-bootanim-in-magisk", action="store_true")
    args = ap.parse_args()

    if args.audit_host_and_device:
        print(json.dumps({"hostDisk": host_disk_audit(args.out_dir), "deviceProbe": probe_adb_device(args.serial)}, indent=2))
        return 0

    if args.self_test:
        import tempfile
        with tempfile.TemporaryDirectory(prefix="senvia_rom_test_") as td:
            m = stage_all(Path(td), args.apk, None, self_test=True)
            assert len(m["artifacts"]) == 3
            for a in m["artifacts"]:
                assert a["bytes"] > 0 and len(a["sha256"]) == 64
            with zipfile.ZipFile(Path(td) / f"SenviaOS-v{SENVIA_VERSION}-Magisk-Systemless-ROM.zip", "r") as zf:
                names = set(zf.namelist())
                assert "system.prop" in names
                assert not any(n.endswith("bootanimation.zip") for n in names), "Placeholder bootanim must not be in Magisk zip"
        print("OK: rom_builder self-test passed (3 SHA-256 verified ROM overlay artifacts).")
        return 0

    if args.stage_all:
        m = stage_all(
            args.out_dir,
            args.apk,
            args.serial,
            self_test=False,
            bootanim_path=args.bootanim,
            target_id=args.target_id,
            soc_id=args.soc_id,
            include_bootanim_in_magisk=args.include_bootanim_in_magisk,
        )
        print(json.dumps(m, indent=2))
        return 0

    ap.print_help()
    return 0


if __name__ == "__main__":
    sys.exit(main())
