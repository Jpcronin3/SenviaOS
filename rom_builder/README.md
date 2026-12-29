# SenviaOS Custom ROM, Treble GSI & OTA Forge (`v1.8.5`)

This directory packages SenviaOS (`versionCode = 215`) as real system-level Android distribution artifacts while staying honest about host disk limits and bootloader security.

## What Fits Where

| Path | Staging Size | Target Device State | Output |
|---|---|---|---|
| **Magisk / KernelSU Systemless ROM** | `< 80 MiB` | Rooted Android (e.g. Nuu X7) | `SenviaOS-v1.8.5-Magisk-Systemless-ROM.zip` |
| **Recovery Sideload OTA** | `< 80 MiB` | Unlocked bootloader + custom recovery | `SenviaOS-v1.8.5-Recovery-OTA-arm64.zip` |
| **Project Treble GSI Overlay** | `< 80 MiB` | `arm64_ab` GSI `system.img` grafting | `SenviaOS-v1.8.5-Treble-GSI-Overlay.tar.gz` |
| **Full AOSP / LineageOS Source Build** | `~380–450 GiB` | Unlocked device + vendor/kernel trees | Case-sensitive APFS sparse bundle (`bootstrap_aosp_apfs.sh`) |

A full from-scratch AOSP compile exceeds a laptop with ~131 GiB free disk, so `build_senvia_rom.py` keeps everyday staging under `prebuilt/rom_staging/` (gitignored, keeping git well below GitHub's 100 MB limit).

## Commands

```bash
# Audit host disk free space and connected ADB device partition topology
python3 rom_builder/build_senvia_rom.py --audit-host-and-device

# Build all 3 SHA-256 verified ROM overlay artifacts into prebuilt/rom_staging/
python3 rom_builder/build_senvia_rom.py --stage-all

# Quick dry-run self-test (temp dir, zero disk litter)
python3 rom_builder/build_senvia_rom.py --self-test

# External SSD bootstrap for full AOSP/Treble source checkout (~420 GiB)
bash rom_builder/bootstrap_aosp_apfs.sh --create-sparse /Volumes/ExternalSSD/SenviaAOSP.sparsebundle 420g
```

## Notes on Locked Bootloaders

When `ro.boot.flash.locked=1` (typical retail carrier/stock phones such as a locked Moto G Stylus 2025), verified boot refuses unsigned `system.img` or recovery flashes. Keep using the signed debug APK (`prebuilt/SenviaOS-1.8.5-debug.apk`) until/unless you intentionally unlock the bootloader and back up user data.
