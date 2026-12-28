#!/usr/bin/env bash
# SenviaOS v1.7.4 Lean Prebuilt-Discovery & On-Demand Boot Animation ADB Installer
# Searches `prebuilt/` (and `prebuilt/bootanimation/`) for pre-rendered bootanimation*.zip
# or SenviaOS-BootAnimation-*Magisk*.zip archives so the main UI kit stays ~8 MB instead of 68 MB!
#
# Usage:
#   ./install_bootanimation_adb.sh                     # Auto-discovers matching zip in prebuilt/ & installs
#   ./install_bootanimation_adb.sh --generate          # Renders native bootanimation.zip into prebuilt/ first
#   ./install_bootanimation_adb.sh --moto-stylus-2025  # Force 1220x2712 Super HD 1.5K profile + /oem/media hooks
#   ./install_bootanimation_adb.sh --720               # Force 720x1612 HD+ profile
#   ./install_bootanimation_adb.sh --preview           # Play 6-second live bootanim preview on screen (no reboot!)
#   ./install_bootanimation_adb.sh --restore           # Remove SenviaOS bootanimation overlay & restore stock
set -eo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd -P)"
PREBUILT_DIR="$SCRIPT_DIR/prebuilt"
MODE="install"
RES_PREF="auto"
GENERATE_IF_MISSING=0
IF_PRESENT_ONLY=0
EXPLICIT_ZIP=""

for arg in "$@"; do
    case "$arg" in
        --preview|--test) MODE="preview" ;;
        --restore|--uninstall|--remove) MODE="restore" ;;
        --moto-stylus-2025|--moto|--1220|--1.5k) RES_PREF="1220" ;;
        --720|--nuu) RES_PREF="720" ;;
        --generate|--build) GENERATE_IF_MISSING=1 ;;
        --if-present) IF_PRESENT_ONLY=1 ;;
        --install) MODE="install" ;;
        *.zip) EXPLICIT_ZIP="$arg" ;;
    esac
done

command -v adb >/dev/null 2>&1 || { printf 'ERROR: adb not found in PATH\n' >&2; exit 1; }
adb get-state >/dev/null

if [[ "$MODE" == "restore" ]]; then
    printf '[BootAnim] Unmounting & removing SenviaOS bootanimation overlay (restoring stock)...\n'
    adb shell "su -c '
        for t in /oem/media/bootanimation.zip /oem/media/bootanimation-dark.zip /mnt/vendor/oem/media/bootanimation.zip /mnt/vendor/oem/media/bootanimation-dark.zip /product/media/bootanimation.zip /product/media/bootanimation-dark.zip /data/local/moodle/bootanimation.zip; do
            umount \"\$t\" 2>/dev/null || true
        done
        rm -rf /data/adb/modules/senvia_bootanimation /data/adb/modules_update/senvia_bootanimation /data/local/bootanimation.zip
    '" >/dev/null 2>&1 || adb shell "rm -f /data/local/bootanimation.zip" >/dev/null 2>&1 || true
    printf 'Restored stock boot animation (effective on next reboot).\n'
    exit 0
fi

if [[ "$MODE" == "preview" ]]; then
    printf '[BootAnim] Playing live 6-second SenviaOS bootanimation preview on device screen...\n'
    adb shell "su -c 'setprop service.bootanim.exit 0; setprop ctl.start bootanim; sleep 6; setprop service.bootanim.exit 1; setprop ctl.stop bootanim'"
    exit 0
fi

# Detect target resolution (1220x2712 Moto G Stylus 2025 1.5K vs 720x1612 HD+)
TARGET_W=720
TARGET_H=1612
PROFILE_TAG="720x1612 (HD+)"
if [[ "$RES_PREF" == "1220" ]]; then
    TARGET_W=1220
    TARGET_H=2712
    PROFILE_TAG="1220x2712 (Moto G Stylus 2025 1.5K pOLED)"
elif [[ "$RES_PREF" == "auto" ]]; then
    WM_OUT="$(adb shell wm size 2>/dev/null | tr -d '\r' | tail -n 1 || true)"
    MODEL_OUT="$(adb shell getprop ro.product.model 2>/dev/null | tr -d '\r' || true) $(adb shell getprop ro.product.device 2>/dev/null | tr -d '\r' || true)"
    W_PX="$(printf '%s' "$WM_OUT" | sed -E 's/.* ([0-9]+)x([0-9]+).*/\1/' 2>/dev/null || true)"
    if [[ "$MODEL_OUT" == *"Stylus"* || "$MODEL_OUT" == *"stylus"* || "$MODEL_OUT" == *"gibraltar"* || "$MODEL_OUT" == *"XT2517"* ]] || [[ "$W_PX" =~ ^[0-9]+$ && "$W_PX" -ge 1000 ]]; then
        TARGET_W=1220
        TARGET_H=2712
        PROFILE_TAG="1220x2712 (Auto-detected High-DPI / Moto G Stylus 2025)"
    fi
fi

mkdir -p "$PREBUILT_DIR"
CHOSEN_ZIP=""
IS_MAGISK_MODULE_ZIP=0

find_prebuilt_bootanim() {
    local d cand low
    for d in "$PREBUILT_DIR" "$PREBUILT_DIR/bootanimation"; do
        [[ -d "$d" ]] || continue
        # 1. Check for resolution-matched raw bootanimation*.zip first
        for cand in "$d"/*.zip; do
            [[ -f "$cand" ]] || continue
            low="$(basename "$cand" | tr '[:upper:]' '[:lower:]')"
            [[ "$low" == *"senviaos-magisk-module"* || "$low" == *"ui-kit"* ]] && continue
            if [[ "$low" == *"magisk"* && "$low" == *"bootanim"* ]]; then
                continue
            fi
            if [[ "$TARGET_W" -eq 1220 ]] && [[ "$low" == *"1220"* || "$low" == *"moto"* || "$low" == *"stylus"* ]]; then
                CHOSEN_ZIP="$cand"
                IS_MAGISK_MODULE_ZIP=0
                return 0
            elif [[ "$TARGET_W" -eq 720 ]] && [[ "$low" == *"720"* || "$low" == "bootanimation.zip" ]]; then
                CHOSEN_ZIP="$cand"
                IS_MAGISK_MODULE_ZIP=0
                return 0
            fi
        done
        # 2. Check for prebuilt flashable SenviaOS-BootAnimation-*Magisk*.zip
        for cand in "$d"/*.zip; do
            [[ -f "$cand" ]] || continue
            low="$(basename "$cand" | tr '[:upper:]' '[:lower:]')"
            if [[ "$low" == *"bootanim"* && "$low" == *"magisk"* ]]; then
                CHOSEN_ZIP="$cand"
                IS_MAGISK_MODULE_ZIP=1
                return 0
            fi
        done
        # 3. Fallback to any bootanimation*.zip placed in prebuilt/
        for cand in "$d"/*bootanimation*.zip "$d"/*BootAnimation*.zip; do
            [[ -f "$cand" ]] || continue
            CHOSEN_ZIP="$cand"
            IS_MAGISK_MODULE_ZIP=0
            return 0
        done
    done
    return 1
}

if [[ -n "$EXPLICIT_ZIP" && -f "$EXPLICIT_ZIP" ]]; then
    CHOSEN_ZIP="$EXPLICIT_ZIP"
    low_exp="$(basename "$EXPLICIT_ZIP" | tr '[:upper:]' '[:lower:]')"
    [[ "$low_exp" == *"magisk"* ]] && IS_MAGISK_MODULE_ZIP=1
else
    find_prebuilt_bootanim || true
fi

if [[ -z "$CHOSEN_ZIP" && "$GENERATE_IF_MISSING" -eq 1 ]]; then
    GEN_OUT="$PREBUILT_DIR/bootanimation_${TARGET_W}x${TARGET_H}.zip"
    printf '[BootAnim] Generating %s via tools/generate_bootanimation.py -> %s...\n' "$PROFILE_TAG" "$GEN_OUT"
    python3 "$SCRIPT_DIR/tools/generate_bootanimation.py" --width "$TARGET_W" --height "$TARGET_H" --out "$GEN_OUT"
    CHOSEN_ZIP="$GEN_OUT"
    IS_MAGISK_MODULE_ZIP=0
fi

if [[ -z "$CHOSEN_ZIP" ]]; then
    if [[ "$IF_PRESENT_ONLY" -eq 1 ]]; then
        exit 0
    fi
    printf 'No prebuilt bootanimation*.zip found in %s/\n' "$PREBUILT_DIR" >&2
    printf '  -> Copy bootanimation.zip or bootanimation-moto-g-stylus-2025-1220x2712.zip into prebuilt/, OR\n' >&2
    printf '  -> Run ./install_bootanimation_adb.sh --generate to render it into prebuilt/ automatically.\n' >&2
    exit 1
fi

printf '[1/2] Selected boot animation from prebuilt: %s (%s)\n' "$(basename "$CHOSEN_ZIP")" "$PROFILE_TAG"

if adb shell "su -c 'id'" 2>/dev/null | grep -q "uid=0"; then
    if [[ "$IS_MAGISK_MODULE_ZIP" -eq 1 ]]; then
        adb push "$CHOSEN_ZIP" /data/local/tmp/SenviaOS-BootAnimation-Magisk.zip >/dev/null
        adb shell "su -c 'magisk --install-module /data/local/tmp/SenviaOS-BootAnimation-Magisk.zip || ksud module install /data/local/tmp/SenviaOS-BootAnimation-Magisk.zip'" >/dev/null 2>&1 || true
        adb shell "su -c 'rm -f /data/local/tmp/SenviaOS-BootAnimation-Magisk.zip'" >/dev/null 2>&1 || true
    else
        adb push "$CHOSEN_ZIP" /data/local/tmp/senvia_bootanimation.zip >/dev/null
        adb shell "su -c '
            MOD=/data/adb/modules/senvia_bootanimation
            mkdir -p \$MOD/system/product/media \$MOD/system/media
            for dst in \$MOD/system/product/media/bootanimation.zip \$MOD/system/product/media/bootanimation-dark.zip \$MOD/system/media/bootanimation.zip \$MOD/system/media/bootanimation-dark.zip; do
                cp -f /data/local/tmp/senvia_bootanimation.zip \"\$dst\"
                chmod 0644 \"\$dst\"
            done
            cat > \$MOD/module.prop <<EOF_PROP
id=senvia_bootanimation
name=SenviaOS Living Canopy Boot Animation ($PROFILE_TAG)
version=v1.7.8
versionCode=208
author=John Patrick Cronin III / SenviaOS
description=Systemless SenviaOS Living Canopy bootanimation overlay (/product/media, /oem/media & bootanimation-dark.zip).
EOF_PROP
            cat > \$MOD/post-fs-data.sh <<\"EOF_PFSD\"
#!/system/bin/sh
MODDIR=\"\${0%/*}\"
ACTIVE_ZIP=\"\$MODDIR/system/product/media/bootanimation.zip\"
[ -f \"\$ACTIVE_ZIP\" ] || exit 0
chcon u:object_r:system_file:s0 \"\$ACTIVE_ZIP\" 2>/dev/null || true
chcon -R u:object_r:system_file:s0 \"\$MODDIR/system\" 2>/dev/null || true
for target in /oem/media/bootanimation.zip /oem/media/bootanimation-dark.zip /mnt/vendor/oem/media/bootanimation.zip /mnt/vendor/oem/media/bootanimation-dark.zip /product/media/bootanimation.zip /product/media/bootanimation-dark.zip /system/product/media/bootanimation.zip /system/product/media/bootanimation-dark.zip /system/media/bootanimation.zip /system/media/bootanimation-dark.zip /data/local/moodle/bootanimation.zip; do
    if [ -e \"\$target\" ] || [ -L \"\$target\" ]; then
        mount -o bind \"\$ACTIVE_ZIP\" \"\$target\" 2>/dev/null || true
    fi
done
EOF_PFSD
            cat > \$MOD/service.sh <<\"EOF_SVC\"
#!/system/bin/sh
MODDIR=\"\${0%/*}\"
ACTIVE_ZIP=\"\$MODDIR/system/product/media/bootanimation.zip\"
[ -f \"\$ACTIVE_ZIP\" ] || exit 0
chcon u:object_r:system_file:s0 \"\$ACTIVE_ZIP\" 2>/dev/null || true
for target in /oem/media/bootanimation.zip /oem/media/bootanimation-dark.zip /product/media/bootanimation.zip /product/media/bootanimation-dark.zip; do
    if [ -e \"\$target\" ]; then
        mount -o bind \"\$ACTIVE_ZIP\" \"\$target\" 2>/dev/null || true
    fi
done
EOF_SVC
            chmod 0755 \$MOD/post-fs-data.sh \$MOD/service.sh
            chcon -R u:object_r:system_file:s0 \$MOD/system 2>/dev/null || true
            rm -f \$MOD/remove \$MOD/disable /data/local/tmp/senvia_bootanimation.zip
        '"
    fi
    printf '[2/2] Installed systemlessly for Magisk/KernelSU (with Motorola /oem/media & bootanimation-dark.zip hooks)!\n'
else
    printf '[2/2] Root not detected — staging %s to /sdcard/Senvia/Media/bootanimation.zip.\n' "$(basename "$CHOSEN_ZIP")"
    adb shell "mkdir -p /sdcard/Senvia/Media" >/dev/null 2>&1 || true
    adb push "$CHOSEN_ZIP" /sdcard/Senvia/Media/bootanimation.zip >/dev/null
fi
