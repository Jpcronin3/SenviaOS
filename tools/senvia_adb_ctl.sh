#!/usr/bin/env bash
set -euo pipefail

# SenviaOS v1.8.4 Zero-Screenshot ADB QuickNav & Live Telemetry Stream Controller
# Usage:
#   ./tools/senvia_adb_ctl.sh nav <route> [cmd]
#   ./tools/senvia_adb_ctl.sh cmd <cmd>
#   ./tools/senvia_adb_ctl.sh stream [seconds]
#   ./tools/senvia_adb_ctl.sh dump | all | routes
#   ./tools/senvia_adb_ctl.sh mind {status|scenario <id>}
#   ./tools/senvia_adb_ctl.sh atlas {status|lineage [MACHINES|ATLAS_NAV|ONE_WORLD]}
#   ./tools/senvia_adb_ctl.sh guard {status|posture <id>|diagnose <ep>|eval <pkg:proto:port:ep>|rule <allow|deny:pkg:proto:port>|connections|integrity}
#   ./tools/senvia_adb_ctl.sh obd {status|sim_start|sim_cel|sim_stop|faults_on|faults_off|dtc_scan|dtc_clear|lookup <code>|elm <cmd>|log_start|log_stop}
#   ./tools/senvia_adb_ctl.sh abstain {status|propose <boardId>|attest <boardId>}
#   ./tools/senvia_adb_ctl.sh cab {status|design <archetype[:explode]>|refine <mode>}
#   ./tools/senvia_adb_ctl.sh circuit {status|load <templateId>|solve|export}
#   ./tools/senvia_adb_ctl.sh masters {status|pillar <1..7>}
#   ./tools/senvia_adb_ctl.sh core {verify|keep_scan}
#   ./tools/senvia_adb_ctl.sh sfs {status|bench|trim}
#   ./tools/senvia_adb_ctl.sh traverse <BIOME_ID_or_sx:sz>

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

run_json_cmd() {
  local c="$1"
  local wait_s="${2:-0.9}"
  adb_cmd logcat -c
  adb_cmd shell am start -n "$ACT" --activity-clear-top --activity-single-top --es senvia_cmd "$c" >/dev/null
  sleep "$wait_s"
  adb_cmd logcat -d -s SENVIA_STREAM:I
}

action="${1:-dump}"
case "$action" in
  nav)
    route="${2:-home}"
    cmd="${3:-}"
    if [[ -n "$cmd" ]]; then
      adb_cmd shell am start -n "$ACT" --activity-clear-top --activity-single-top --es senvia_nav "$route" --es senvia_cmd "$cmd" >/dev/null
    else
      adb_cmd shell am start -n "$ACT" --activity-clear-top --activity-single-top --es senvia_nav "$route" >/dev/null
    fi
    ;;
  cmd)
    cmd="${2:-dump_state}"
    adb_cmd shell am start -n "$ACT" --activity-clear-top --activity-single-top --es senvia_cmd "$cmd" >/dev/null
    ;;
  stream)
    secs="${2:-5}"
    adb_cmd logcat -c
    adb_cmd shell am start -n "$ACT" --activity-clear-top --activity-single-top --es senvia_cmd stream_on >/dev/null
    sleep "$secs"
    adb_cmd logcat -d -s SENVIA_STREAM:I
    adb_cmd shell am start -n "$ACT" --activity-clear-top --activity-single-top --es senvia_cmd stream_off >/dev/null
    ;;
  dump|state)
    run_json_cmd "dump_state" 0.9 | tail -n 10
    ;;
  all)
    adb_cmd shell am start -n "$ACT" --activity-clear-top --activity-single-top --es senvia_cmd "all_modules_status" >/dev/null
    sleep 1.4
    adb_cmd shell run-as "$PKG" cat files/senvia_all_modules_report.json 2>/dev/null || adb_cmd logcat -d -s SENVIA_STREAM:I | tail -n 5
    ;;
  routes)
    echo "home grove library timelines atlas sentia_mind cad cad_sketch cad_paint cad_masters cab_designer img_modeling stylus core_packages ram_sfs circuit_lab masters audio vdj midi_walkthrough flight drive space mech reef cluster nas robot abstain_walkthrough obd obd_dtc sentia files guard apps term phone potos_visor potos_boot braille config cfg"
    ;;
  braille)
    sub="${2:-status}"
    arg1="${3:-}"
    arg2="${4:-}"
    case "$sub" in
      status) run_json_cmd "braille_status" 1.0 ;;
      translate) run_json_cmd "braille_translate:${arg1:-grade2}:${arg2:-The Sanctuary Grove}" 1.0 ;;
      chord) run_json_cmd "braille_chord:${arg1:-0x13,0x0A,0x00}" 1.0 ;;
      posture) run_json_cmd "braille_posture:${arg1:-blind_nav}" 1.0 ;;
      eval) run_json_cmd "braille_eval:${arg1:-proactive_advice_offer:pinout_stall:0.88:Need_pinout_walkthrough}" 1.0 ;;
      *) echo "Usage: $0 braille {status|translate <mode> <text>|chord <maskCsv>|posture <id>|eval <tier:topic:conf:text>}" >&2; exit 1 ;;
    esac
    ;;
  potos)
    sub="${2:-status}"
    arg="${3:-}"
    case "$sub" in
      status|boot|visor|audit|zeroize|ppg_start|ppg_stop|memory_audit|memory_clear) run_json_cmd "potos_${sub}" 1.0 ;;
      memory_passive) run_json_cmd "potos_memory_passive:${arg:-off}" 1.0 ;;
      tap_bpm) run_json_cmd "potos_tap_bpm:${arg:-64}" 1.0 ;;
      consent) run_json_cmd "potos_consent:${arg:-tactile_cadence_only}" 1.0 ;;
      style) run_json_cmd "potos_style:${arg:-neutral_balanced}" 1.0 ;;
      audio_sync) run_json_cmd "potos_audio_sync:${arg:-off}" 1.0 ;;
      *) echo "Usage: $0 potos {status|boot|visor|audit|zeroize|ppg_start|ppg_stop|memory_audit|memory_clear|memory_passive <on|off>|tap_bpm <bpm>|consent <mode>|style <id>|audio_sync <on|off>}" >&2; exit 1 ;;
    esac
    ;;
  lang)
    sub="${2:-status}"
    case "$sub" in
      status) run_json_cmd "lang_status" 1.0 ;;
      phonemes) run_json_cmd "tts_brand_preview" 1.0 ;;
      *) run_json_cmd "set_lang:${sub}" 1.4 ;;
    esac
    ;;
  timelapse)
    frames="${2:-6}"
    interval_ms="${3:-220}"
    out_dir="${4:-/tmp/senvia_timelapse}"
    trigger_cmd="${5:-}"
    args=(--frames "$frames" --interval-ms "$interval_ms" --out-dir "$out_dir")
    if [[ -n "$trigger_cmd" ]]; then
      args+=(--trigger-cmd "$trigger_cmd")
    fi
    python3 "$(dirname "$0")/senvia_adb_timelapse.py" "${args[@]}"
    ;;
  mind)
    sub="${2:-status}"
    arg="${3:-live_auto}"
    case "$sub" in
      status) run_json_cmd "mind_status" 1.0 ;;
      scenario) run_json_cmd "mind_scenario:${arg}" 1.1 ;;
      *) echo "Usage: $0 mind {status|scenario <id>}" >&2; exit 1 ;;
    esac
    ;;
  atlas)
    sub="${2:-status}"
    arg="${3:-}"
    case "$sub" in
      status) run_json_cmd "atlas_status" 1.0 ;;
      lineage)
        if [[ -n "$arg" ]]; then
          run_json_cmd "atlas_lineage:${arg}" 1.1
        else
          run_json_cmd "atlas_lineage" 1.1
        fi
        ;;
      *) echo "Usage: $0 atlas {status|lineage [track]}" >&2; exit 1 ;;
    esac
    ;;
  sfs)
    sub="${2:-status}"
    case "$sub" in
      status) run_json_cmd "ram_sfs_status" 1.2 ;;
      bench) run_json_cmd "ram_sfs_bench" 1.8 ;;
      trim) run_json_cmd "ram_sfs_trim" 1.2 ;;
      *) echo "Usage: $0 sfs {status|bench|trim}" >&2; exit 1 ;;
    esac
    ;;
  traverse)
    run_json_cmd "grove_traverse:${2:-0:0}" 1.8
    ;;
  img_model)
    run_json_cmd "img_model:${2:-indian_temple_lotus_frieze:planar_frieze}" 2.0
    ;;
  stylus_demo)
    run_json_cmd "stylus_demo:${2:-reed_qalam_flax_manuscript}" 1.5
    ;;
  core)
    sub="${2:-verify}"
    case "$sub" in
      verify) run_json_cmd "core_verify_all" 1.6 ;;
      keep_scan) run_json_cmd "keep_scan" 1.4 ;;
      *) echo "Usage: $0 core {verify|keep_scan}" >&2; exit 1 ;;
    esac
    ;;
  craft)
    sub="${2:-status}"
    case "$sub" in
      status) run_json_cmd "craft_status" 1.0 ;;
      demo_all) run_json_cmd "craft_demo_all" 1.5 ;;
      *) echo "Usage: $0 craft {status|demo_all}" >&2; exit 1 ;;
    esac
    ;;
  guard)
    sub="${2:-status}"
    arg="${3:-}"
    case "$sub" in
      status) run_json_cmd "guard_status" ;;
      posture) run_json_cmd "guard_posture:${arg:-balanced_shield}" ;;
      diagnose) run_json_cmd "guard_diagnose:${arg:-127.0.0.1:8080}" ;;
      eval) run_json_cmd "guard_eval:${arg:-com.senvia.workspace:TCP:443:1.1.1.1:443}" ;;
      rule) run_json_cmd "guard_rule:${arg}" ;;
      connections) run_json_cmd "guard_connections" ;;
      integrity) run_json_cmd "guard_integrity_scan" 2.5 ;;
      *) echo "Unknown guard subcommand: $sub" >&2; exit 1 ;;
    esac
    ;;
  obd)
    sub="${2:-status}"
    arg="${3:-}"
    case "$sub" in
      status|sim_start|sim_cel|sim_stop|disconnect|faults_on|faults_off|dtc_scan|dtc_clear|log_start|log_stop)
        run_json_cmd "obd_${sub}" 1.0 ;;
      lookup) run_json_cmd "obd_dtc_lookup:${arg:-P0171}" ;;
      elm) run_json_cmd "obd_elm:${arg:-ATZ}" 1.2 ;;
      *) echo "Unknown obd subcommand: $sub" >&2; exit 1 ;;
    esac
    ;;
  abstain)
    sub="${2:-status}"
    arg="${3:-esp32_devkitc_3v3}"
    case "$sub" in
      status) run_json_cmd "abstain_status" ;;
      propose) run_json_cmd "abstain_propose:${arg}" ;;
      attest) run_json_cmd "abstain_attest:${arg}" ;;
      *) echo "Unknown abstain subcommand: $sub" >&2; exit 1 ;;
    esac
    ;;
  cab)
    sub="${2:-status}"
    arg="${3:-}"
    case "$sub" in
      status) run_json_cmd "cab_status" ;;
      design) run_json_cmd "cab_design:${arg:-cell_phone_robot_rover}" 1.3 ;;
      refine) run_json_cmd "cab_refine:${arg:-lightweight}" 1.3 ;;
      *) echo "Unknown cab subcommand: $sub" >&2; exit 1 ;;
    esac
    ;;
  circuit)
    sub="${2:-status}"
    arg="${3:-}"
    case "$sub" in
      status|solve|export) run_json_cmd "circuit_${sub}" 1.1 ;;
      load) run_json_cmd "circuit_load:${arg:-cellbot_power_and_estop}" 1.1 ;;
      cad)
        if [[ -n "$arg" ]]; then
          run_json_cmd "circuit_to_cad:${arg}" 1.4
        else
          run_json_cmd "circuit_to_cad" 1.4
        fi
        ;;
      *) echo "Unknown circuit subcommand: $sub" >&2; exit 1 ;;
    esac
    ;;
  masters)
    sub="${2:-status}"
    arg="${3:-1}"
    case "$sub" in
      status) run_json_cmd "masters_status" ;;
      pillar) run_json_cmd "masters_pillar:${arg}" ;;
      *) echo "Unknown masters subcommand: $sub" >&2; exit 1 ;;
    esac
    ;;
  *)
    echo "Usage: $0 {nav|cmd|stream|dump|all|routes|potos|lang|timelapse|guard|obd|abstain|cab|circuit|masters} ..." >&2
    exit 1
    ;;
esac
