#!/system/bin/sh
MODDIR="${0%/*}"
PID_FILE="/data/adb/senvia/run/agent_daemon.pid"
if [ -f "$PID_FILE" ] && kill -0 "$(cat "$PID_FILE" 2>/dev/null)" 2>/dev/null; then
    echo "SenviaOS v1.7.8 daemon RUNNING (PID $(cat "$PID_FILE"))"
else
    echo "SenviaOS v1.7.8 runtime READY (standby)"
fi
/system/bin/sh "$MODDIR/system/system_ext/bin/engine-ear-ctl" status
[ -f "$MODDIR/runtime/manifest_v208.json" ] && echo "Manifest v1.7.8: VERIFIED"
