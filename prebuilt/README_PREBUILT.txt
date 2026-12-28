SenviaOS v1.7.8 Prebuilt Drop-In Discovery Directory
====================================================
Drop optional prebuilt artifacts here (or in subdirectories below) before running
`./install_magisk_and_ui_adb.sh`, `./install_any_android_adb.sh`, or `./install_bootanimation_adb.sh`:

1. Root Manager APKs (`prebuilt/`, `prebuilt/apks/`, or `prebuilt/root/`):
   - Magisk Manager: `Magisk-v28.1.apk`, `com.topjohnwu.magisk*.apk`, `io.github.vvb2060.magisk*.apk`
   - KernelSU / KernelSU-Next / APatch: `KernelSU*.apk`, `*kernelsu*.apk`, `ksun*.apk`, `APatch*.apk`
   -> Automatically discovered and installed via `adb install -r`!

2. Prebuilt Boot Animations (`prebuilt/` or `prebuilt/bootanimation/`):
   - Motorola Moto G Stylus 2025 (1220x2712 1.5K): `bootanimation-moto-g-stylus-2025-1220x2712.zip`
   - Universal HD+ (720x1612): `bootanimation.zip` or `bootanimation_720x1612.zip`
   - Companion Magisk/KernelSU Module: `SenviaOS-BootAnimation-*Magisk*.zip`
   -> Automatically matched to device `wm size` and installed with Motorola `/oem/media` &
      `bootanimation-dark.zip` systemless overlays (or pass `--generate` to build on the fly)!

3. Local GGUF Language Models (`prebuilt/models/`):
   - Any `*.gguf` model -> pushed to `/storage/emulated/0/Senvia/Models/Language/`.
