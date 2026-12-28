#!/usr/bin/env bash
set -euo pipefail

# SenviaOS v1.8.2 Zero-Screenshot ADB QuickNav & Live Telemetry Stream Controller
# Usage:
#   ./tools/senvia_adb_ctl.sh nav <route> [cmd]
#   ./tools/senvia_adb_ctl.sh cmd <cmd>
#   ./tools/senvia_adb_ctl.sh stream [seconds]
#   ./tools/senvia_adb_ctl.sh dump

PKG="com.senvia.workspace"
ACT="${PKG}/.shell.SenviaHomeActivity"
ADB_BIN="${ADB_BIN:-$(command -v adb || echo "$HOME/.senvia-android-sdk/platform-tools/adb")}"
adb_cmd() {
  if [[ -n "${ANDROID_SERIAL:-}" ]]; then
    "$ADB_BIN" -s "$ANDROID_SERIAL" "$@"
  else
    "$ADB_BIN" "$@"
  fi
}

action="${1:-dump}"
case "$action" in
  nav)
    route="${2:-home}"
    cmd="${3:-}"
    if [[ -n "$cmd" ]]; then
      adb_cmd shell am start -n "$ACT" --activity-clear-top --activity-single-top --es senvia_nav "$route" --es senvia_cmd "$cmd"
    else
      adb_cmd shell am start -n "$ACT" --activity-clear-top --activity-single-top --es senvia_nav "$route"
    fi
    ;;
  cmd)
    cmd="${2:-dump_state}"
    adb_cmd shell am start -n "$ACT" --activity-clear-top --activity-single-top --es senvia_cmd "$cmd"
    ;;
  stream)
    secs="${2:-5}"
    adb_cmd logcat -c
    adb_cmd shell am start -n "$ACT" --activity-clear-top --activity-single-top --es senvia_cmd stream_on >/dev/null
    sleep "$secs"
    adb_cmd logcat -d -s SENVIA_STREAM:I
    adb_cmd shell am start -n "$ACT" --activity-clear-top --activity-single-top --es senvia_cmd stream_off >/dev/null
    ;;
  dump)
    adb_cmd shell am start -n "$ACT" --activity-clear-top --activity-single-top --es senvia_cmd dump_state >/dev/null
    sleep 1
    adb_cmd logcat -d -s SENVIA_STREAM:I | tail -n 10
    ;;
  *)
    echo "Usage: $0 {nav <route> [cmd] | cmd <cmd> | stream [secs] | dump}" >&2
    exit 1
    ;;
esac
