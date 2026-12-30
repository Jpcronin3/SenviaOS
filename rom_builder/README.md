# SenviaOS Custom ROM, Treble GSI & OTA Forge (`v1.8.5`)

This directory packages SenviaOS (`versionCode = 215`, codename `LivingCanopy`) as real system-level Android distribution artifacts while staying honest about host disk limits and bootloader security.

## What Fits Where

| Path | Staging Size | Target Device State | Output |
|---|---|---|---|
| **Nuu X7 (`S6601LA` / `mt6765`) Baked `ext4` + Fastbootd ROM** | `~1.5 GiB` | Unlocked + rooted Nuu X7 (Android 14) | `SenviaOS-v1.8.5-NuuX7-S6601LA-system.img` + `flash_nuu_x7_fastbootd.sh` + `partitions/` |
| **Magisk / KernelSU Systemless ROM** | `< 80 MiB` | Rooted Android (e.g. Nuu X7) | `SenviaOS-v1.8.5-Magisk-Systemless-ROM.zip` |
| **Recovery Sideload OTA** | `< 80 MiB` | Unlocked bootloader + custom recovery | `SenviaOS-v1.8.5-Recovery-OTA-arm64.zip` |
| **Project Treble GSI Overlay** | `< 80 MiB` | `arm64_ab` GSI `system.img` grafting | `SenviaOS-v1.8.5-Treble-GSI-Overlay.tar.gz` |
| **Full AOSP / LineageOS Source Build** | `~380–450 GiB` | Unlocked device + vendor/kernel trees | Case-sensitive APFS sparse bundle (`bootstrap_aosp_apfs.sh`) |

A full from-scratch AOSP compile exceeds a laptop with ~129 GiB free disk, so `build_senvia_rom.py` and `build_nuu_x7_rom.py` keep all staging under `prebuilt/rom_staging/` (gitignored, keeping git well below GitHub's 100 MB limit).

## Nuu X7 (`S6601L` / `S6601LA`) Details

- **SoC / Display:** MediaTek `mt6765` + PowerVR GE8320, `arm64-v8a`, `720×1612` (`Override density: 180`).
- **Dynamic Partitions:** Active slot `_a`, `super` (`5,869,256,704` bytes total, `~779 MiB` free headroom). `dm-5` (`system_a`) is standard `4096`-byte block `ext4` (no `erofs`, no `shared_blocks`).
- **ARM64 `-O3` & Slim Re-Signed Priv-App:** `./build_senviaos_debug.sh --rom` emits a non-debuggable `arm64-v8a` `-O3` APK (`prebuilt/rom_staging/SenviaOS-1.8.5-arm64-rom.apk`). `build_senvia_rom.py` extracts `lib/arm64-v8a/{libllama_cli.so,libllama_server.so,libsenviapty.so}` to `/system/priv-app/SenviaOS/lib/arm64/` (`0755`, `u:object_r:system_file:s0`) and strips/re-aligns/re-signs the priv-app APK (`~48 MB` → `~30 MB`) with the Canopy local key.
- **ART AOT `speed` Pre-Compilation:** `build_nuu_x7_rom.py` runs on-device `dex2oat64 --compiler-filter=speed --instruction-set-variant=cortex-a53` to bake `/system/priv-app/SenviaOS/oat/arm64/SenviaOS.{odex,vdex}` into both `system.img` and the Magisk/OTA zips.
- **Sovereign-Lean Profile & Kernel Tuning:** `--profile sovereign-lean` (default, toggleable via `senvia-ctl lean-profile toggle` or Custom ROM Forge) disables non-essential consumer bloat (keeping `com.google.android.webview`, telephony, Wi-Fi, Bluetooth, and TTS intact), symlinks `/data/local/senvia/bin/llama-{cli,server}.bin` into `/system/priv-app`, configures `zstd` ZRAM + `vm.swappiness=60`, and pins background cpusets to the little `cpu4-7` cluster.
- **Trimmed `ext4` + Android Sparse `.simg`:** `build_nuu_x7_rom.py` runs `resize2fs -M` (+32 MiB cushion) and encodes an AOSP `libsparse` v1.0 `SenviaOS-v1.8.5-NuuX7-S6601LA-system.simg` for faster `fastbootd` flashing.
- **Boot Animation Safety:** Magisk zips omit placeholder `bootanimation.zip` by default so an existing `senvia_bootanimation` module (`11.3 MB` 720×1612) is never shadowed.
- **AVB `vbmeta` Patching:** `build_nuu_x7_rom.py` writes `vbmeta_a_verity_disabled.img` and `vbmeta_system_a_verity_disabled.img` (`AVB0` offset `120` = `0x00000003`: `HASHTREE_DISABLED | VERIFICATION_DISABLED`).
- **Safe Fastbootd Flasher:** `flash_nuu_x7_fastbootd.sh` supports `--dry-run` and `--slot a|b`, resizes `system_<slot>` to the trimmed raw extent size, flashes `vbmeta*`, `system_<slot>` (`.simg`), and `init_boot_<slot>`, and never touches `userdata` or MTK NVRAM/IMEI partitions.

## Commands

```bash
# Build non-debuggable ARM64 -O3 ROM APK (into gitignored prebuilt/rom_staging/)
./build_senviaos_debug.sh --rom

# Audit host disk free space and connected ADB device partition topology
python3 rom_builder/build_senvia_rom.py --audit-host-and-device

# Build all 3 SHA-256 verified universal ROM overlay artifacts into prebuilt/rom_staging/
python3 rom_builder/build_senvia_rom.py --stage-all

# Build complete Nuu X7 (S6601LA) baked ext4 + sparse .simg, AOT .odex/.vdex, patched vbmeta & zips
python3 rom_builder/build_nuu_x7_rom.py --build-all --profile sovereign-lean --serial MBX7P252501954

# Dry-run the generated Fastbootd flasher
bash prebuilt/rom_staging/nuu_x7_s6601la/flash_nuu_x7_fastbootd.sh --dry-run

# Offline self-tests (temp dir, zero disk litter)
python3 rom_builder/build_senvia_rom.py --self-test
python3 rom_builder/build_nuu_x7_rom.py --self-test

# External SSD bootstrap for full AOSP/Treble source checkout (~420 GiB)
bash rom_builder/bootstrap_aosp_apfs.sh --create-sparse /Volumes/ExternalSSD/SenviaAOSP.sparsebundle 420g
```

## Notes on Locked Bootloaders

When `ro.boot.flash.locked=1` (typical retail carrier/stock phones such as a locked Moto G Stylus 2025), verified boot refuses unsigned `system.img` or recovery flashes. Keep using the signed debug APK (`prebuilt/SenviaOS-1.8.5-debug.apk`) until/unless you intentionally unlock the bootloader and back up user data.
