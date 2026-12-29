#!/usr/bin/env bash
# SenviaOS v1.8.5 Magisk / KernelSU + UI Installer
# Auto-discovers prebuilt Magisk / KernelSU / APatch APKs & bootanimation*.zip in `prebuilt/`,
# stages llama.cpp + GNU Bash 5.2 + OSS Suite + Grove, grants WRITE_SECURE_SETTINGS, and suppresses
# pickup / lift-to-wake lock-screen popups unless `--keep-pickup-wake` is passed.
set -eo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd -P)"
SKIP_LLAMA=0
INSTALL_BOOTANIM="auto"
KEEP_PICKUP_WAKE=0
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
        --with-bootanimation|--bootanim) INSTALL_BOOTANIM="force" ;;
        --skip-bootanimation|--no-bootanim) INSTALL_BOOTANIM="skip" ;;
        --keep-pickup-wake) KEEP_PICKUP_WAKE=1 ;;
        *.apk)
            low_arg="$(basename "$arg" | tr '[:upper:]' '[:lower:]')"
            if [[ "$low_arg" != *"magisk"* && "$low_arg" != *"kernelsu"* && "$low_arg" != *"ksun"* && "$low_arg" != *"apatch"* ]]; then
                APK_PATH="$arg"
            fi
            ;;
    esac
done

MAGISK_ZIP="$SCRIPT_DIR/magisk/SenviaOS-Magisk-Module-v1.7.8.zip"
CFG_JSON="$SCRIPT_DIR/config/senvia_root.json"
LLAMA_BUNDLE="$SCRIPT_DIR/prebuilt/llama-android-arm64"
OSS_BUNDLE="$SCRIPT_DIR/prebuilt/oss-android-arm64"

command -v adb >/dev/null 2>&1 || { printf 'ERROR: adb not found in PATH\n' >&2; exit 1; }
adb get-state >/dev/null

# Auto-discover and install any Magisk / KernelSU / KernelSU-Next / APatch manager APKs in prebuilt/
install_prebuilt_root_managers() {
    local dir cand base low found=0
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
                found=1
            fi
        done
    done
    return 0
}

install_prebuilt_root_managers

if [[ "$SKIP_LLAMA" -eq 0 ]]; then
    "$SCRIPT_DIR/fetch_llama_android.sh" || true
    "$SCRIPT_DIR/fetch_oss_suite_android.sh" || true
fi

printf '[1/6] Pushing & installing Magisk / KernelSU module (%s)...\n' "$(basename "$MAGISK_ZIP")"
adb push "$MAGISK_ZIP" /data/local/tmp/SenviaOS-Magisk-Module.zip >/dev/null
adb shell "su -c 'magisk --install-module /data/local/tmp/SenviaOS-Magisk-Module.zip || ksud module install /data/local/tmp/SenviaOS-Magisk-Module.zip'" >/dev/null 2>&1 || true
adb shell "rm -f /data/local/tmp/SenviaOS-Magisk-Module.zip" >/dev/null 2>&1 || true

printf '[2/6] Staging llama.cpp, GNU Bash 5.2 + OSS Suite & Grove seed in /data/local/senvia...\n'
adb shell "settings put global settings_enable_monitor_phantom_procs false" >/dev/null 2>&1 || true
adb shell "device_config set_sync_disabled_for_tests persistent" >/dev/null 2>&1 || true
adb shell "device_config put activity_manager max_phantom_processes 2147483647" >/dev/null 2>&1 || true

adb shell "rm -rf /data/local/tmp/senvia_stage && mkdir -p /data/local/tmp/senvia_stage/bin /data/local/tmp/senvia_stage/lib /data/local/tmp/senvia_stage/grove"
adb push "$SCRIPT_DIR/magisk_module/system/system_ext/bin/." /data/local/tmp/senvia_stage/bin/ >/dev/null
adb push "$SCRIPT_DIR/magisk_module/system/product/etc/senvia/grove/." /data/local/tmp/senvia_stage/grove/ >/dev/null

if [[ -d "$LLAMA_BUNDLE/bin" && -f "$LLAMA_BUNDLE/bin/llama-cli.bin" ]]; then
    adb push "$LLAMA_BUNDLE/bin/." /data/local/tmp/senvia_stage/bin/ >/dev/null
    [[ -d "$LLAMA_BUNDLE/lib" ]] && adb push "$LLAMA_BUNDLE/lib/." /data/local/tmp/senvia_stage/lib/ >/dev/null || true
fi
if [[ -d "$OSS_BUNDLE/bin" ]]; then
    adb push "$OSS_BUNDLE/bin/." /data/local/tmp/senvia_stage/bin/ >/dev/null 2>&1 || true
fi

adb shell "su -c '
    rm -rf /data/local/senvia/grove
    mkdir -p /data/local/senvia/bin /data/local/senvia/lib /data/local/senvia/config /data/local/senvia/grove /data/local/senvia/models /data/local/senvia/home /data/local/senvia/log /data/local/senvia/webui
    cp -Rf /data/local/tmp/senvia_stage/. /data/local/senvia/
    rm -rf /data/local/tmp/senvia_stage
    for f in /data/local/senvia/lib/*.so; do
        [ -f \"\$f\" ] && ln -sf \"\$(basename \"\$f\")\" \"\${f}.0\" 2>/dev/null || true
    done
    chown -R 2000:2000 /data/local/senvia
    chmod -R 0755 /data/local/senvia
    chmod 0755 /data/local /data/local/senvia 2>/dev/null || true
    chcon u:object_r:system_file:s0 /data/local/senvia 2>/dev/null || true
    chcon -R u:object_r:system_file:s0 /data/local/senvia/bin /data/local/senvia/lib /data/local/senvia/config /data/local/senvia/grove /data/local/senvia/models /data/local/senvia/webui 2>/dev/null || true
    mkdir -p /data/media/0/Senvia/Models/Language /data/media/0/Senvia/Media/Audio/Recordings /data/media/0/Senvia/Media/Audio/Playlists
    chmod -R 0777 /data/media/0/Senvia/Models /data/media/0/Senvia/Media 2>/dev/null || true
    /data/local/senvia/bin/senvia-ctl init-workspace
'"

printf '[3/6] Pushing live Canopy layout (/sdcard/Senvia/Config/senvia_root.json)...\n'
"$SCRIPT_DIR/push_live_config_adb.sh" "$CFG_JSON"

printf '[4/6] Installing %s & granting permissions (including WRITE_SECURE_SETTINGS)...\n' "$(basename "$APK_PATH")"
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
    adb shell "am startservice -a com.senvia.workspace.firewall.STOP com.senvia.workspace/.firewall.SenviaFirewallService" >/dev/null 2>&1 || true
    adb shell "cmd statusbar add-tile com.senvia.workspace/.shell.SenviaAiTileService" >/dev/null 2>&1 || true
    adb shell "su -c 'rm -f /data/data/com.senvia.workspace/files/grove/cortex.db*'" >/dev/null 2>&1 || true
else
    printf '  APK not built yet (%s). Run ./build_apk_cli.sh first.\n' "$APK_PATH"
fi

if [[ "$KEEP_PICKUP_WAKE" -eq 0 ]]; then
    printf '[5/6] Suppressing pickup / lift-to-wake lock-screen popup (re-enable anytime in Cfg -> Section 2)...\n'
    for k in doze_pulse_on_pick_up wake_gesture_enabled ambient_tilt_to_wake lift_to_wake moto_display_pick_up peek_display_enabled; do
        adb shell "settings put secure $k 0" >/dev/null 2>&1 || true
    done
    adb shell "settings put secure lock_screen_lock_after_timeout 60000" >/dev/null 2>&1 || true
    adb shell "settings put system peak_display_pickup 0" >/dev/null 2>&1 || true
    adb shell "settings put global lid_controls_sleep 0" >/dev/null 2>&1 || true
else
    printf '[5/6] Keeping stock pickup / lift-to-wake lock-screen behavior (--keep-pickup-wake)...\n'
fi

printf '[6/6] Staging any queued .gguf models & prebuilt boot animations from prebuilt/...\n'
mkdir -p "$SCRIPT_DIR/prebuilt/models"
for gguf in "$SCRIPT_DIR/prebuilt/models"/*.gguf; do
    [[ -f "$gguf" ]] || continue
    base="$(basename "$gguf")"
    adb push "$gguf" "/data/local/tmp/$base" >/dev/null
    adb shell "su -c 'mkdir -p /data/media/0/Senvia/Models/Language && mv -f /data/local/tmp/$base /data/media/0/Senvia/Models/Language/$base && chmod 0666 /data/media/0/Senvia/Models/Language/$base && /data/local/senvia/bin/senvia-ctl init-workspace'"
    printf '  Configured model: /storage/emulated/0/Senvia/Models/Language/%s\n' "$base"
done

if [[ "$INSTALL_BOOTANIM" == "force" ]]; then
    "$SCRIPT_DIR/install_bootanimation_adb.sh" --install --generate
elif [[ "$INSTALL_BOOTANIM" == "auto" ]]; then
    "$SCRIPT_DIR/install_bootanimation_adb.sh" --if-present
fi

printf '\nSenviaOS v1.8.2 Upgrade Complete! Press Home -> select "Senvia OS Shell".\n'
