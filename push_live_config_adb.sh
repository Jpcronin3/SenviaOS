#!/usr/bin/env bash
# Live-updates `/storage/emulated/0/Senvia/Config/senvia_root.json` on ANY Android device (Rooted or Stock Unrooted!)
set -eo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd -P)"
SRC_JSON="${1:-$SCRIPT_DIR/config/senvia_root.json}"

[[ -f "$SRC_JSON" ]] || { printf 'ERROR: Config file not found: %s\n' "$SRC_JSON" >&2; exit 1; }

if command -v python3 >/dev/null 2>&1; then
    python3 - "$SRC_JSON" <<'PY'
import json, re, sys
from pathlib import Path

root = json.loads(Path(sys.argv[1]).read_text(encoding="utf-8"))
surf = root.get("surface", {})
fps = surf.get("fps", 24)
idle = surf.get("idleFps", 0)
cr = surf.get("cornerRadius", 18)
assert isinstance(fps, int) and 1 <= fps <= 120, f"Invalid fps: {fps}"
assert isinstance(idle, int) and 0 <= idle <= fps, f"Invalid idleFps: {idle}"
assert isinstance(cr, (int, float)) and 0 <= cr <= 64, f"Invalid cornerRadius: {cr}"

hex_re = re.compile(r"^#(?:[0-9a-fA-F]{6}|[0-9a-fA-F]{8})$")
for k, v in root.get("theme", {}).items():
    assert isinstance(v, str) and hex_re.match(v.strip()), f"Invalid theme.{k}: {v}"

allowed_types = {"hex-core", "meter", "waveform", "matrix", "triadic-matrix", "net-interfaces", "integrity", "launcher"}
allowed_sources = {"ai.state", "llm.state", "firewall.state", "grove.state", "triadic.state", "net.bandwidth", "compass.pose", "cpu.load", "cpu.samples", "memory.used", "disk.used", "thermal.level", "audio.level"}
allowed_actions = {"none", "toggle_ai", "open_apps", "open_audio", "open_media_player", "open_config", "open_keypad", "open_workspace", "open_grove", "open_terminal", "open_webui", "open_firewall", "toggle_ollama", "reload_config", "sync_wallpaper", "open_senvia_settings", "show_telemetry"}
seen = set()
for n in root.get("nodes", []):
    nid = n.get("id", "").strip()
    assert 1 <= len(nid) <= 48 and nid not in seen, f"Invalid/duplicate node id: {nid}"
    seen.add(nid)
    if not n.get("enabled", True):
        continue
    assert n.get("type") in allowed_types, f"Unknown type: {n.get('type')}"
    assert n.get("source") in allowed_sources, f"Unknown source: {n.get('source')}"
    assert n.get("action", "none") in allowed_actions, f"Disallowed action: {n.get('action')}"
PY
fi

adb get-state >/dev/null
adb push "$SRC_JSON" /data/local/tmp/senvia_root.json.tmp >/dev/null
if adb shell "su -c 'id'" >/dev/null 2>&1; then
    adb shell "su -c 'mkdir -p /storage/emulated/0/Senvia/Config && cp -f /data/local/tmp/senvia_root.json.tmp /storage/emulated/0/Senvia/Config/senvia_root.json.stage && chmod 0666 /storage/emulated/0/Senvia/Config/senvia_root.json.stage && mv -f /storage/emulated/0/Senvia/Config/senvia_root.json.stage /storage/emulated/0/Senvia/Config/senvia_root.json && chmod -R 0777 /storage/emulated/0/Senvia && if [ -d /data/data/com.senvia.workspace/files ]; then APP_UID=\$(stat -c %u /data/data/com.senvia.workspace); cp -f /data/local/tmp/senvia_root.json.tmp /data/data/com.senvia.workspace/files/senvia_root.json.stage && chown \$APP_UID:\$APP_UID /data/data/com.senvia.workspace/files/senvia_root.json.stage && chmod 0600 /data/data/com.senvia.workspace/files/senvia_root.json.stage && mv -f /data/data/com.senvia.workspace/files/senvia_root.json.stage /data/data/com.senvia.workspace/files/senvia_root.json; fi && rm -f /data/local/tmp/senvia_root.json.tmp'"
else
    adb shell "mkdir -p /storage/emulated/0/Senvia/Config && cp -f /data/local/tmp/senvia_root.json.tmp /storage/emulated/0/Senvia/Config/senvia_root.json.stage && mv -f /storage/emulated/0/Senvia/Config/senvia_root.json.stage /storage/emulated/0/Senvia/Config/senvia_root.json && (run-as com.senvia.workspace sh -c 'cp -f /data/local/tmp/senvia_root.json.tmp files/senvia_root.json.stage && mv -f files/senvia_root.json.stage files/senvia_root.json' >/dev/null 2>&1 || true) && rm -f /data/local/tmp/senvia_root.json.tmp"
fi
printf 'Live-updated /storage/emulated/0/Senvia/Config/senvia_root.json (FileObserver triggered).\n'
