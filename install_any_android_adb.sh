#!/usr/bin/env bash
# Universal ADB Installer for SenviaOS v1.8.5
# Auto-discovers optional Magisk / KernelSU / APatch APKs and bootanimation*.zip in `prebuilt/`,
# installs SenviaShell APK, grants WRITE_SECURE_SETTINGS, and suppresses pickup lock-screen popups.
set -eo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd -P)"
SKIP_LLAMA=0
KEEP_PICKUP_WAKE=0
INSTALL_BOOTANIM="auto"
APK_PATH=""
if [[ -f "$SCRIPT_DIR/prebuilt/SenviaOS-1.8.5-debug.apk" ]]; then
    APK_PATH="$SCRIPT_DIR/prebuilt/SenviaOS-1.8.5-debug.apk"
elif [[ -f "$SCRIPT_DIR/prebuilt/SenviaOS-1.8.4-debug.apk" ]]; then
    APK_PATH="$SCRIPT_DIR/prebuilt/SenviaOS-1.8.4-debug.apk"
elif [[ -f "$SCRIPT_DIR/prebuilt/SenviaOS-1.8.3-debug.apk" ]]; then
    APK_PATH="$SCRIPT_DIR/prebuilt/SenviaOS-1.8.3-debug.apk"
elif [[ -f "$SCRIPT_DIR/prebuilt/SenviaOS-1.8.2-debug.apk" ]]; then
    APK_PATH="$SCRIPT_DIR/prebuilt/SenviaOS-1.8.2-debug.apk"
elif [[ -f "$SCRIPT_DIR/prebuilt/SenviaOS-1.8.0-debug.apk" ]]; then
    APK_PATH="$SCRIPT_DIR/prebuilt/SenviaOS-1.8.0-debug.apk"
else
    APK_PATH="$(ls -t "$SCRIPT_DIR"/prebuilt/SenviaOS-*.apk 2>/dev/null | grep -v -- '-dev-' | head -n 1 || true)"
fi
if [[ -z "$APK_PATH" || ! -f "$APK_PATH" ]]; then
    APK_PATH="$SCRIPT_DIR/prebuilt/SenviaShell-v1.7.8-universal.apk"
fi

for arg in "$@"; do
    case "$arg" in
        --offline|--skip-llama) SKIP_LLAMA=1 ;;
        --keep-pickup-wake) KEEP_PICKUP_WAKE=1 ;;
        --skip-bootanimation|--no-bootanim) INSTALL_BOOTANIM="skip" ;;
        --with-bootanimation|--bootanim) INSTALL_BOOTANIM="force" ;;
        *.apk)
            low_arg="$(basename "$arg" | tr '[:upper:]' '[:lower:]')"
            if [[ "$low_arg" != *"magisk"* && "$low_arg" != *"kernelsu"* && "$low_arg" != *"ksun"* && "$low_arg" != *"apatch"* ]]; then
                APK_PATH="$arg"
            fi
            ;;
    esac
done

CFG_JSON="$SCRIPT_DIR/config/senvia_root.json"
command -v adb >/dev/null 2>&1 || { printf 'ERROR: adb not found in PATH\n' >&2; exit 1; }
adb get-state >/dev/null

# Auto-discover and install any Magisk / KernelSU / KernelSU-Next / APatch manager APKs in prebuilt/
for dir in "$SCRIPT_DIR/prebuilt" "$SCRIPT_DIR/prebuilt/apks" "$SCRIPT_DIR/prebuilt/root"; do
    [[ -d "$dir" ]] || continue
    for cand in "$dir"/*.apk; do
        [[ -f "$cand" ]] || continue
        base="$(basename "$cand")"
        low="$(printf '%s' "$base" | tr '[:upper:]' '[:lower:]')"
        [[ "$low" == senviashell* || "$low" == senviaos* ]] && continue
        if [[ "$low" == *magisk* || "$low" == *kernelsu* || "$low" == *ksun* || "$low" == *apatch* ]]; then
            printf '[Prebuilt] Installing discovered root manager APK: %s...\n' "$base"
            adb install -r --bypass-low-target-sdk-block "$cand" >/dev/null 2>&1 || adb install -r "$cand"
        fi
    done
done

printf '[1/4] Preparing /storage/emulated/0/Senvia/... folders...\n'
adb shell "mkdir -p /storage/emulated/0/Senvia/Config /storage/emulated/0/Senvia/Models/Language /storage/emulated/0/Senvia/Media/Audio/Recordings /storage/emulated/0/Senvia/Logs/OBD /storage/emulated/0/Senvia/Grove/Axioms" >/dev/null 2>&1 || true

printf '[2/4] Pushing live Canopy layout (/sdcard/Senvia/Config/senvia_root.json)...\n'
"$SCRIPT_DIR/push_live_config_adb.sh" "$CFG_JSON"

printf '[3/4] Installing %s & granting permissions (including WRITE_SECURE_SETTINGS)...\n' "$(basename "$APK_PATH")"
if [[ -f "$APK_PATH" ]]; then
    adb install -r -g --bypass-low-target-sdk-block "$APK_PATH" 2>/dev/null || adb install -r -g "$APK_PATH"
    for perm in \
        android.permission.READ_MEDIA_AUDIO \
        android.permission.READ_MEDIA_IMAGES \
        android.permission.READ_MEDIA_VIDEO \
        android.permission.READ_MEDIA_VISUAL_USER_SELECTED \
        android.permission.READ_EXTERNAL_STORAGE \
        android.permission.WRITE_EXTERNAL_STORAGE \
        android.permission.BLUETOOTH_CONNECT \
        android.permission.BLUETOOTH_SCAN \
        android.permission.RECORD_AUDIO \
        android.permission.CALL_PHONE \
        android.permission.READ_CONTACTS \
        android.permission.READ_CALL_LOG \
        android.permission.SEND_SMS \
        android.permission.POST_NOTIFICATIONS \
        android.permission.WRITE_SECURE_SETTINGS; do
        adb shell "pm grant com.senvia.workspace $perm" >/dev/null 2>&1 || true
    done
    adb shell "appops set com.senvia.workspace MANAGE_EXTERNAL_STORAGE allow" >/dev/null 2>&1 || true
    adb shell "appops set com.senvia.workspace LEGACY_STORAGE allow" >/dev/null 2>&1 || true
else
    printf '  APK not built yet (%s). Run ./build_apk_cli.sh first.\n' "$APK_PATH"
fi

if [[ "$KEEP_PICKUP_WAKE" -eq 0 ]]; then
    printf '[4/4] Suppressing pickup / lift-to-wake lock-screen popup (configurable in Cfg -> Section 2)...\n'
    for k in doze_pulse_on_pick_up wake_gesture_enabled ambient_tilt_to_wake lift_to_wake moto_display_pick_up peek_display_enabled; do
        adb shell "settings put secure $k 0" >/dev/null 2>&1 || true
    done
    adb shell "settings put secure lock_screen_lock_after_timeout 60000" >/dev/null 2>&1 || true
    adb shell "settings put system peak_display_pickup 0" >/dev/null 2>&1 || true
    adb shell "settings put global lid_controls_sleep 0" >/dev/null 2>&1 || true
else
    printf '[4/4] Keeping stock pickup / lift-to-wake behavior (--keep-pickup-wake)...\n'
fi

if [[ "$INSTALL_BOOTANIM" == "force" ]]; then
    "$SCRIPT_DIR/install_bootanimation_adb.sh" --install --generate
elif [[ "$INSTALL_BOOTANIM" == "auto" ]]; then
    "$SCRIPT_DIR/install_bootanimation_adb.sh" --if-present
fi

printf '\nSenviaOS v1.8.5 Universal Install Complete!\n'
