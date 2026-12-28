# SenviaOS v1.8.2 (`linux/`) — Multi-Distribution Mariner & LTS OS Suite

Complete modular SquashFS (`.sfs`) OS builder, hardware PID daemon, ISO-9660 release generator, and Sovereign Desktop shell spanning **four distinct Linux distributions** (formerly `rpi_edition/`, reorganized under `linux/`):

| Target ID | Hardware / Arch | Base / Blueprint | SquashFS Codec | ISO Release Image |
| :--- | :--- | :--- | :--- | :--- |
| `rpi-arm64` | Raspberry Pi 3/4/5/Zero2W (`aarch64`) | Lighthouse 64 Mariner 6.01 layered-SFS + RAM-boot architecture ported natively to ARM64 (+ optional `box64` hook) | `xz` | `dist/releases/SenviaOS-v1.8.2-RPi-ARM64.iso` |
| `macmini-lts-x64` | **Mac mini Late 2014 i5/i7 (`Macmini7,1`) & Intel UEFI Macs/PCs (`x86_64`)** | **Linux 6.6 LTS** (`vmlinuz-lts` + `intel-ucode` + `i915`/`brcm` firmware + Apple EFI GPT GRUB2 `BOOTX64.EFI` + Mariner Layered-SFS) | `xz` | `dist/releases/SenviaOS-v1.8.2-MacMini-LTS-x86_64.iso` |
| `x86_64-l64-601` | 64-bit PC / Intel Mac (`x86_64`) | Official **Lighthouse 64 Mariner 6.01** ISO | `xz` | `dist/releases/SenviaOS-v1.8.2-Lighthouse64-Mariner-x86_64.iso` |
| `x86-lhpup-503` | 32-bit Legacy x86 (`i686`) | Official **Lighthouse Pup 5.03 Mariner** ISO (Linux kernel `2.6.33.2`) | `gzip` (`-no-xattrs`) | `dist/releases/SenviaOS-v1.8.2-LighthousePup503-x86.iso` |

> **Why Raspberry Pi uses a Native ARM64 Port of the Mariner 6.01 Architecture:**  
> Official Lighthouse 64 Mariner 6.01 is built for `x86_64` CPUs, while Raspberry Pi 3/4/5 hardware is `ARM64` (`aarch64`). The `rpi-arm64` target preserves Lighthouse 64 Mariner 6.01's exact RAM-loaded layered SquashFS + `pupsave` + SysV `/etc/init.d` + `/root/Startup` architecture natively on Raspberry Pi firmware (`config.txt`, `cmdline.txt`, OverlayFS `init`), with an optional `box64` user-space helper for x86_64 Mariner tools.

## Included Components
- **SenviaOS-Canopy XFCE4 Desktop Overlay (`os_builder/xfce_overlay/`, `bin/senvia-xfce-ctl`)**:
  - Boots directly into `startxfce4` (`/etc/windowmanager`) with custom **`SenviaOS-Canopy`** GTK2 (`gtkrc` for 5.03/6.01), GTK3 (`gtk.css` for RPi ARM64 XFCE 4.18+), and **XFWM4** window theme.
  - Pre-configured 2-bar Sovereign layout: **30px Top Bar** (`✦ SenviaOS` Applications Menu, Tasklist, 4 named Workspaces: *Canopy / Sentia AI / VDJ Audio / Hardware PID*, Systray, Clock, Actions) + **44px Auto-Hide Bottom Dock** launching Sovereign Hub, Sentia Brain, RPi PID Studio, Sanctuary Grove Console, VDJ/Audio Mixer, Mariner SFS Manager, and dark-cyan `xfce4-terminal`.
  - Procedural 1280×720 SenviaOS Canopy wallpaper (`/usr/share/backgrounds/senvia/senvia_desktop_wallpaper.png`) and 64×64 Sovereign emblem (`/usr/share/pixmaps/senvia-os.png`) staged into all three `.sfs` targets.
- **9 Native Strict C11 Core Engines (`src/*.c`, `-std=c11 -O2 -Wall -Wextra -Werror -lm`)** — direct zero-dependency C11 ports of SenviaOS Kotlin core modules (cross-compiled during `.sfs` staging or auto-compiled on first boot by `/etc/init.d/senvia-os`):
  - `src/senvia_rpi_motor_pid.c` — 100 Hz closed-loop PID controller (4 axes, 8 RC servos, 4 H-bridge/ESC motors, limit stops, E-STOP latch).
  - `src/senvia_quadrivium_grove.c` — 12-level 3D Shunya-Eka-Phi-Pi Quadrivium growth engine, calendar seasonal phenology, `.OBJ` exporter, CPU Z-buffered Braille renderer.
  - `src/senvia_rigid_body_physics.c` — SI solid-body statics/dynamics, freshwater buoyancy, 1D collision, ISS 408km orbital gravity, Newton cooling tea schema, MechWarrior Salvaged Tonnage vs Credits.
  - `src/senvia_vdj_audio_dsp.c` — Split L/R 16-bar sample loop & 1-bar beat-chop quantizer, `Q-Snap`, unified crossfader/CUT mixer, independent-rate synth + kick Stereo `.WAV` renderer.
  - `src/senvia_sentia_mind_guard.c` — Sentia Situational Mind, Healthy Braille Heart, Grove Artifact pinning + domain filter, SenviaGuard fail-closed containment, OBD-II PID decoder.
  - `src/senvia_photo_obj_braille.c` — Photo/heightfield to Wavefront `.OBJ` + `.MTL` exporter with SI physical metadata.
  - `src/senvia_glyphstream_ledger.c` — Zero-dependency FIPS 180-4 / RFC-6234 SHA-256 ledger + online CPU core probe.
  - `src/senvia_theme_engine.c` — All 7 Official SenviaOS Theme Presets (`Canopy Cyan`, `Hot Pink`, `Dark Red Duo`, `Natural Greens`, `After Dusk`, `Retro Amber CRT`, `Retro Green CRT`) with JSON/CSS/`terminalrc` output.
  - `src/senvia_media_player_dsp.c` — Recursive-descent `y(x,t)` DSP Equation engine (all 5 presets), 16-band Goertzel spectrum analyzer, and playlist/speed/video state machine.
- **11 Modular Python Desktop Services (`:8095..:8104` including Standalone Audio/Video Media Player + Live DSP Visualizer + 7-Theme Studio on `:8104`)** + **All 7 Full XFCE4 GTK2/GTK3/XFWM4 Themes + Themed Wallpapers + 480p–4K Canopy Wallpapers + 16..256px Hicolor Icons** + `bin/senvia-rpi-ctl`, `bin/senvia-sfs-ctl`, `bin/senvia-xfce-ctl`, `bin/senvia-display-ctl`, `bin/senvia-theme-ctl`, and `bin/senvia-ai-ctl`.
- **Multi-Arch OSS Suite + `llama.cpp` + `Ollama` + GGUF Layer (`os_builder/fetch_mariner_oss_suite.sh`)**:
  - Packs GNU Bash 5.2 static, `jq` 1.7.1 static, `ripgrep` 14.1.1, `fd` 10.2.0, `llama.cpp` (`llama-server` / `llama-cli`), `Ollama`, and optional `Qwen2.5` GGUF into `dist/modular_<target>/05_senvia_oss_ai_<target>.sfs`.

## Build All 4 Distribution ISOs & Downloadable Release `.zip`
```sh
./linux/build_linux_distros.sh                  # Portable ISOs + linux/dist/releases/SenviaOS-v1.8.2-Linux-Distros.zip
./linux/build_linux_distros.sh --with-base-iso  # Remaster full cached 636 MB Lighthouse64 base ISO into x86_64-l64-601
./linux/build_linux_distros.sh --target rpi-arm64
```

## Build & Verify Everything
```sh
cd linux
make os-verify
make release-zip
```

## Poll & Build `llama.cpp` + `Ollama` + OSS Suite Mariner SFS (`05_senvia_oss_ai_<target>.sfs`)
```sh
cd linux
make oss-poll         # Live HTTP 200 verification for Bash, jq, rg, fd, Ollama, llama.cpp, Qwen2.5 GGUF
make oss-fetch-rpi    # Build 05_senvia_oss_ai_rpi-arm64.sfs (XZ)
make oss-fetch-601    # Build 05_senvia_oss_ai_x86_64-l64-601.sfs (XZ)
make oss-fetch-503    # Build 05_senvia_oss_ai_x86-lhpup-503.sfs (GZIP)
# Add --with-gguf or --coder to fetch_mariner_oss_suite.sh to embed Qwen2.5-0.5B or Qwen2.5-Coder-1.5B GGUF
```

## Direct SD Card / USB System Build (Auto-Polls Upstream Firmware, Rootfs & Mariner ISOs)
```sh
cd linux

# 1. Check live upstream availability (RPi firmware, Alpine ARM64 rootfs, Mariner 6.01 & 5.03)
make sd-poll

# 2. List ONLY safe external removable SD / USB drives
make sd-list

# 3. Poll & stage a complete Raspberry Pi ARM64 Mariner 6.01 + XFCE4 SD tree (with 512MB savefile)
sh os_builder/build_sd_card_os.sh --target rpi-arm64 --fetch --savefile-mb 512

# 4. Write directly to an external SD card (verified by SHA256SUMS.txt & safely ejected!)
sh os_builder/build_sd_card_os.sh --target rpi-arm64 --fetch --savefile-mb 512 --device /dev/disk4 --yes-erase-device

# 5. Direct Frugal SD/USB builds for Lighthouse 64 Mariner 6.01 (x86_64) & 5.03 (32-bit x86)
sh os_builder/build_sd_card_os.sh --target x86_64-l64-601 --fetch --device /dev/disk4 --yes-erase-device
sh os_builder/build_sd_card_os.sh --target x86-lhpup-503  --fetch --device /dev/disk4 --yes-erase-device
```
