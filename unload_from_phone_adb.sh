#!/usr/bin/env bash
# unload_from_phone_adb.sh — Cleanly unloads SenviaOS from a connected Android phone
# before installing a lower version number (prevents INSTALL_FAILED_VERSION_DOWNGRADE
# and SQLite / JSON schema mismatches while preserving /storage/emulated/0/Senvia/...).
set -eo pipefail

PURGE_LLAMA=0
AUTO_REBOOT=0

for arg in "$@"; do
    case "$arg" in
        --purge-llama) PURGE_LLAMA=1 ;;
        --reboot)      AUTO_REBOOT=1 ;;
        -h|--help)
            printf 'Usage: %s [--purge-llama] [--reboot]\n' "$0"
            exit 0
            ;;
    esac
done

fail() { printf 'ERROR: %s\n' "$*" >&2; exit 1; }

command -v adb >/dev/null 2>&1 || fail "adb not found in PATH"
adb get-state >/dev/null 2>&1 || fail "No authorized Android device detected over ADB"

HAS_ROOT=0
if adb shell "su -c 'id'" >/dev/null 2>&1; then
    HAS_ROOT=1
fi

printf '[1/6] Stopping active Senvia services, Guard VPN & local LLM daemons...\n'
adb shell "am stopservice com.senvia.workspace/.firewall.SenviaFirewallService" >/dev/null 2>&1 || true
adb shell "am force-stop com.senvia.workspace" >/dev/null 2>&1 || true
if [[ "$HAS_ROOT" -eq 1 ]]; then
    adb shell "su -c '/data/local/senvia/bin/senvia-ctl stop || true; killall -9 llama-server llama-cli ollama whisper-cli 2>/dev/null || true'" >/dev/null 2>&1 || true
else
    adb shell "pkill -f llama-server 2>/dev/null || true; pkill -f ollama 2>/dev/null || true" >/dev/null 2>&1 || true
fi

printf '[2/6] Restoring stock Android Home launcher & removing Quick Settings tile...\n'
adb shell "cmd statusbar remove-tile com.senvia.workspace/.shell.SenviaAiTileService" >/dev/null 2>&1 || true
STOCK_HOME="$(adb shell "pm query-activities --brief -a android.intent.action.MAIN -c android.intent.category.HOME" 2>/dev/null | tr -d '\r' | grep '/' | grep -v 'com.senvia.workspace' | head -n 1 | awk '{print $NF}' || true)"
if [[ -n "$STOCK_HOME" ]]; then
    adb shell "cmd package set-home-activity '$STOCK_HOME'" >/dev/null 2>&1 || true
    printf '  Restored default Home launcher: %s\n' "$STOCK_HOME"
fi

printf '[3/6] Archiving live senvia_root.json so older node schemas do not conflict...\n'
TS="$(date +%Y%m%d_%H%M%S)"
if [[ "$HAS_ROOT" -eq 1 ]]; then
    adb shell "su -c 'if [ -f /storage/emulated/0/Senvia/Config/senvia_root.json ]; then mv -f /storage/emulated/0/Senvia/Config/senvia_root.json /storage/emulated/0/Senvia/Config/senvia_root.json.bak.$TS; fi'" >/dev/null 2>&1 || true
else
    adb shell "if [ -f /storage/emulated/0/Senvia/Config/senvia_root.json ]; then mv -f /storage/emulated/0/Senvia/Config/senvia_root.json /storage/emulated/0/Senvia/Config/senvia_root.json.bak.$TS; fi" >/dev/null 2>&1 || true
fi
printf '  User workspace (/storage/emulated/0/Senvia/Models, Media, Home, Projects, Grove) preserved.\n'

printf '[4/6] Uninstalling com.senvia.workspace APK (clears higher versionCode lock)...\n'
if adb shell "pm list packages com.senvia.workspace" | grep -q "com.senvia.workspace"; then
    adb uninstall com.senvia.workspace >/dev/null
    printf '  Uninstalled com.senvia.workspace cleanly.\n'
else
    printf '  com.senvia.workspace was not installed.\n'
fi

printf '[5/6] Unloading /data/local/senvia staging & Magisk module (senvia_os_runtime)...\n'
if [[ "$HAS_ROOT" -eq 1 ]]; then
    adb shell "su -c '
        rm -rf /data/local/tmp/senvia_stage /data/local/senvia/grove /data/local/senvia/config/llama.conf
        rm -f /data/local/senvia/bin/senvia-ctl /data/local/senvia/bin/senvia-workspace /data/local/senvia/bin/senvia-uninstall /data/local/senvia/bin/llama-cli /data/local/senvia/bin/llama-server
        rm -rf /data/adb/modules_update/senvia_os_runtime
        if [ -d /data/adb/modules/senvia_os_runtime ]; then
            touch /data/adb/modules/senvia_os_runtime/remove
            touch /data/adb/modules/senvia_os_runtime/disable
        fi
    '"
    if [[ "$PURGE_LLAMA" -eq 1 ]]; then
        adb shell "su -c 'rm -rf /data/local/senvia'"
        printf '  Purged /data/local/senvia completely.\n'
    else
        printf '  Cleared versioned Grove seed & Magisk module (kept cached llama.cpp & OSS binaries).\n'
    fi
else
    adb shell "rm -rf /data/local/tmp/senvia_stage /data/local/tmp/senvia_root.json.tmp" >/dev/null 2>&1 || true
    printf '  Cleared non-root ADB staging files.\n'
fi

printf '[6/6] Returning display to Android Home screen...\n'
adb shell "input keyevent KEYCODE_HOME" >/dev/null 2>&1 || true

printf '\nUnload complete! Your phone is ready to install any lower SenviaOS version.\n'
if [[ "$AUTO_REBOOT" -eq 1 ]]; then
    adb reboot
fi
