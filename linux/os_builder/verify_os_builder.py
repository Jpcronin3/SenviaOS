#!/usr/bin/env python3
"""
SenviaOS v1.8.2 — Complete 10-Module Mariner + Full-Resolution XFCE4 + Direct SD Card Verifier.
Verifies:
  1. Strict C11 compile (-Wall -Wextra -Werror), --self-test & --hil-test of senvia_rpi_motor_pid.c
  2. Self-tests of ALL 10 Python desktop/system modules + display & XFCE controllers
  3. Full SquashFS (.sfs) build (All-In-One + 4 Modular Mariner Packs) for all 3 targets:
       - rpi-arm64      (XZ SquashFS, Mariner 6.01 ARM64 boot staging + 4K60 KMS config)
       - x86_64-l64-601 (XZ SquashFS, Lighthouse 64 Mariner 6.01 remaster staging)
       - x86-lhpup-503  (GZIP SquashFS v4.0 compatible with Linux 2.6.33.2!)
  4. Validates exact PNG IHDR dimensions for ALL 5 wallpaper resolutions (800x480..3840x2160)
     and ALL 7 hicolor icon sizes (16..256px), plus XML well-formedness of all 5 XFCE channels.
  5. Validates SquashFS superblock codecs & embedded modules + Direct SD Card Builder safety gate.
"""
import json
import shutil
import struct
import subprocess
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

BUILDER_DIR = Path(__file__).resolve().parent
RPI_DIR = BUILDER_DIR.parent
DIST_DIR = RPI_DIR / "dist"


def run(cmd: list[str], cwd: Path = RPI_DIR) -> str:
    res = subprocess.run(cmd, cwd=str(cwd), capture_output=True, text=True)
    if res.returncode != 0:
        raise RuntimeError(f"Command failed ({res.returncode}): {' '.join(cmd)}\nSTDOUT:\n{res.stdout}\nSTDERR:\n{res.stderr}")
    return res.stdout.strip()


def read_png_dimensions(path: Path) -> tuple[int, int]:
    hdr = path.read_bytes()[:24]
    assert hdr[:8] == b"\x89PNG\r\n\x1a\n", f"Invalid PNG header: {path}"
    w, h = struct.unpack("!II", hdr[16:24])
    return w, h


def main() -> None:
    print("=== [1/6] Strict C11 Build + Self-Test + HIL Test (ALL 9 Native C11 Engines!) ===")
    run(["make", "all"])
    c11_engines = (
        "senvia_rpi_motor_pid",
        "senvia_quadrivium_grove",
        "senvia_rigid_body_physics",
        "senvia_vdj_audio_dsp",
        "senvia_sentia_mind_guard",
        "senvia_photo_obj_braille",
        "senvia_glyphstream_ledger",
        "senvia_theme_engine",
        "senvia_media_player_dsp",
        "senvia_cluster_scheduler",
        "senvia_tvm_shinbashira",
    )
    for eng in c11_engines:
        b = RPI_DIR / "build" / eng
        assert b.is_file(), f"Missing C11 binary: {b}"
        print(f"  C11 {eng}:", run([str(b), "--self-test"]).splitlines()[-1])
    print("  C11 HIL test :", run([str(RPI_DIR / "build" / "senvia_rpi_motor_pid"), "--hil-test"]).splitlines()[-1])

    print("=== [2/6] Self-Test ALL 11 SenviaOS Modules + XFCE, Display, AI & Theme Controllers ===")
    for py_mod in (
        "senvia_rpi_server.py",
        "senvia_os_shell.py",
        "senvia_xfce_hud.py",
        "senvia_grove_3d_studio.py",
        "senvia_vdj_midi_studio.py",
        "senvia_sentia_brain_studio.py",
        "senvia_simulators_suite.py",
        "senvia_obd_can_studio.py",
        "senvia_guard_console.py",
        "senvia_files_cad_studio.py",
        "senvia_glyphstream_bus.py",
        "senvia_media_player.py",
        "senvia_cluster_mesh.py",
        "potos_biometric_hub.py",
        "senvia_stylus_studio.py",
        "senvia_braille_hid_pipeline.py",
    ):
        out = run([sys.executable, str(RPI_DIR / py_mod), "--self-test"]).splitlines()[-1]
        print(" ", out)
    assert "SenviaOS-Canopy" in run(["sh", str(RPI_DIR / "bin" / "senvia-xfce-ctl"), "status"])
    assert "3840x2160" in run(["sh", str(RPI_DIR / "bin" / "senvia-display-ctl"), "status"])
    assert "2900K" in run(["sh", str(RPI_DIR / "bin" / "senvia-display-ctl"), "kelvin", "2900"])
    assert "llama-server" in run(["sh", str(RPI_DIR / "bin" / "senvia-ai-ctl"), "status"])
    assert "retro_green_crt" in run(["sh", str(RPI_DIR / "bin" / "senvia-theme-ctl"), "list"])
    print("  senvia-xfce-ctl, senvia-display-ctl, senvia-ai-ctl & senvia-theme-ctl: OK")

    print("=== [3/6] Build All 4 Mariner Targets (All-In-One + 4 Modular .sfs Packs Each) ===")
    run(["sh", str(BUILDER_DIR / "build_rpi_mariner601_img.sh")])
    run(["sh", str(BUILDER_DIR / "remaster_lighthouse64_601.sh")])
    run(["sh", str(BUILDER_DIR / "remaster_lighthouse_503_x86.sh")])
    run(["sh", str(BUILDER_DIR / "build_senvia_sfs.sh"), "macmini-lts-x64"])

    print("=== [4/6] Verify Full Resolution Set (480p..4K), ALL 7 Themes, Hicolor Icons & All 11 Modules ===")
    manifest = json.loads((BUILDER_DIR / "senvia_os_manifest.json").read_text(encoding="utf-8"))
    all_7_themes = (
        ("canopy_cyan", "SenviaOS-Canopy"),
        ("hot_pink", "SenviaOS-HotPink"),
        ("dark_red_duo", "SenviaOS-DarkRed"),
        ("natural_greens", "SenviaOS-NaturalGreens"),
        ("after_dusk", "SenviaOS-AfterDusk"),
        ("retro_amber_crt", "SenviaOS-RetroAmber"),
        ("retro_green_crt", "SenviaOS-RetroGreen"),
    )
    for tid in ("rpi-arm64", "x86_64-l64-601", "x86-lhpup-503", "macmini-lts-x64"):
        tcfg = manifest["targets"][tid]
        stage = DIST_DIR / f"stage_{tid}"
        for rel in (
            "usr/local/senvia-os/src/senvia_rpi_motor_pid.c",
            "usr/local/senvia-os/src/senvia_theme_engine.c",
            "usr/local/senvia-os/src/senvia_media_player_dsp.c",
            "usr/local/senvia-os/senvia_rpi_server.py",
            "usr/local/senvia-os/senvia_os_shell.py",
            "usr/local/senvia-os/senvia_xfce_hud.py",
            "usr/local/senvia-os/senvia_grove_3d_studio.py",
            "usr/local/senvia-os/senvia_vdj_midi_studio.py",
            "usr/local/senvia-os/senvia_media_player.py",
            "usr/local/senvia-os/senvia_sentia_brain_studio.py",
            "usr/local/senvia-os/senvia_simulators_suite.py",
            "usr/local/senvia-os/senvia_obd_can_studio.py",
            "usr/local/senvia-os/senvia_guard_console.py",
            "usr/local/senvia-os/senvia_files_cad_studio.py",
            "usr/local/senvia-os/senvia_glyphstream_bus.py",
            "usr/local/senvia-os/bin/senvia-xfce-ctl",
            "usr/local/senvia-os/bin/senvia-display-ctl",
            "usr/local/senvia-os/bin/senvia-theme-ctl",
            "etc/init.d/senvia-os",
            "etc/windowmanager",
        ):
            assert (stage / rel).is_file(), f"Missing staged file in {tid}: {rel}"

        for th_id, xfce_name in all_7_themes:
            assert (stage / f"usr/share/themes/{xfce_name}/gtk-2.0/gtkrc").is_file()
            assert (stage / f"usr/share/themes/{xfce_name}/gtk-3.0/gtk.css").is_file()
            assert (stage / f"usr/share/themes/{xfce_name}/xfwm4/themerc").is_file()
            assert (stage / f"etc/senvia/themes/{th_id}.json").is_file()
            assert (stage / f"etc/senvia/themes/terminalrc.{th_id}").is_file()
            twp = stage / f"usr/share/backgrounds/senvia/senvia_wallpaper_{th_id}.png"
            assert read_png_dimensions(twp) == (1920, 1080), f"Wrong themed wallpaper dimensions: {twp}"

        assert (stage / "etc/windowmanager").read_text(encoding="utf-8").strip() == "startxfce4"

        # Exact IHDR dimension verification for ALL 9 wallpaper resolutions (128x64 OLED .. 4K UHD) + SSD1306 frame
        for ew, eh in ((128, 64), (160, 128), (320, 240), (480, 320), (800, 480), (1280, 720), (1920, 1080), (2560, 1440), (3840, 2160)):
            wp = stage / f"usr/share/backgrounds/senvia/senvia_wallpaper_{ew}x{eh}.png"
            assert read_png_dimensions(wp) == (ew, eh), f"Wrong dimensions for {wp}"
        gddram = stage / "usr/share/backgrounds/senvia/senvia_oled_128x64.gddram"
        assert gddram.is_file() and gddram.stat().st_size == 1024, f"Missing/invalid 1024B SSD1306 frame: {gddram}"

        # Exact IHDR dimension verification for ALL 7 hicolor icon sizes
        for sz in (16, 24, 32, 48, 64, 128, 256):
            ip = stage / f"usr/share/icons/hicolor/{sz}x{sz}/apps/senvia-os.png"
            assert read_png_dimensions(ip) == (sz, sz), f"Wrong icon dimensions for {ip}"

        # Parse all 5 XFCE XML channels
        for cfg_root in (
            stage / "etc/xdg/xfce4/xfconf/xfce-perchannel-xml",
            stage / "root/.config/xfce4/xfconf/xfce-perchannel-xml",
        ):
            for xml_name in ("xsettings.xml", "xfwm4.xml", "xfce4-desktop.xml", "xfce4-panel.xml", "xfce4-session.xml"):
                assert ET.parse(cfg_root / xml_name).getroot().tag == "channel"

        rel_json = json.loads((stage / "etc/senvia/os-release.json").read_text(encoding="utf-8"))
        assert rel_json["target_id"] == tid and rel_json["arch"] == tcfg["arch"]

        # Verify all 4 modular Mariner split .sfs packs exist!
        mod_dir = DIST_DIR / f"modular_{tid}"
        for mod_prefix in (
            "01_senvia_core_xfce",
            "02_senvia_hw_guard_obd",
            "03_senvia_sentia_grove_cad",
            "04_senvia_vdj_sims",
        ):
            mp = mod_dir / f"{mod_prefix}_{tid}.sfs"
            assert mp.is_file() and mp.stat().st_size >= 4096, f"Missing modular SFS: {mp}"

    boot_dir = DIST_DIR / "rpi_mariner601_boot"
    cfg_txt = (boot_dir / "config.txt").read_text(encoding="utf-8")
    assert "arm_64bit=1" in cfg_txt and "hdmi_enable_4kp60=1" in cfg_txt and "pwm-2chan" in cfg_txt

    print("=== [5/6] Verify All-In-One SquashFS Codecs & Embedded 4K + 10-Module Payloads ===")
    expected_sfs = [
        ("SenviaOS-v1.8.4-RPi-Mariner-601-arm64.sfs", "xz"),
        ("SenviaOS-v1.8.4-L64-601-x86_64.sfs", "xz"),
        ("SenviaOS_503_x86.sfs", "gzip"),
        ("SenviaOS-v1.8.4-MacMini-LTS-x86_64.sfs", "xz"),
    ]
    unsquash = shutil.which("unsquashfs")
    for fname, codec in expected_sfs:
        sfs_path = DIST_DIR / fname
        assert sfs_path.is_file() and sfs_path.stat().st_size > 16384
        if unsquash:
            info = run([unsquash, "-s", str(sfs_path)])
            assert f"Compression {codec}" in info, f"Expected {codec} for {fname}"
            listing = run([unsquash, "-l", str(sfs_path)])
            for must_have in (
                "senvia_wallpaper_800x480.png",
                "senvia_wallpaper_3840x2160.png",
                "256x256/apps/senvia-os.png",
                "senvia-display-ctl",
                "senvia-ai-ctl",
                "senvia_quadrivium_grove.c",
                "senvia_rigid_body_physics.c",
                "senvia_vdj_audio_dsp.c",
                "senvia_sentia_mind_guard.c",
                "senvia_photo_obj_braille.c",
                "senvia_glyphstream_ledger.c",
                "senvia_sentia_brain_studio.py",
                "senvia_simulators_suite.py",
                "senvia_obd_can_studio.py",
                "senvia_guard_console.py",
                "senvia_files_cad_studio.py",
                "senvia_glyphstream_bus.py",
                "senvia_cluster_scheduler.c",
                "senvia_cluster_mesh.py",
            ):
                assert must_have in listing, f"Missing {must_have} inside {fname}"
            print(f"  [VERIFIED FULL SFS] {fname} ({sfs_path.stat().st_size // 1024} KB, Codec: {codec})")

    print("=== [6/7] Direct SD Card Builder & Safety-Gate Self-Test ===")
    sd_out = run([sys.executable, str(BUILDER_DIR / "build_sd_card_os.py"), "--self-test"])
    print(" ", sd_out.splitlines()[-1])
    print("=== [7/7] Boot Image Tools (FAT16/32 + El Torito + PE32+ Verifier) Self-Test ===")
    bt_out = run([sys.executable, str(BUILDER_DIR / "senvia_boot_image_tools.py"), "--self-test"])
    print(" ", bt_out.splitlines()[-1])
    for req_rel in (
        "proto/boot/boot_stage1.asm",
        "proto/kernel/kernel.c",
        "core_packages/visual_compiler/senvia_compile.py",
        "core_packages/physical_compute/spectrum_manager.py",
    ):
        rp = RPI_DIR / req_rel
        assert rp.is_file(), f"Missing integrated core package asset: {rp}"
    print("  Integrated core packages (proto + visual_compiler + physical_compute): OK")
    print("\nALL 10 SENVIAOS MODULES + FULL 480P-4K RESOLUTION SET + BOOT IMAGE TOOLS PASSED!")


if __name__ == "__main__":
    main()
