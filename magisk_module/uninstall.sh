#!/system/bin/sh
SENVIA_DATA="/data/adb/senvia"
GROVE_USER="/sdcard/Senvia/Grove"
RUN_DIR="${SENVIA_DATA}/run"
for pf in "$RUN_DIR/supervisor.pid" "$RUN_DIR/agent_daemon.pid"; do
    [ -f "$pf" ] && kill -TERM "$(cat "$pf" 2>/dev/null)" 2>/dev/null || true
    rm -f "$pf"
done
rm -rf "$RUN_DIR" "$SENVIA_DATA/logs"
if [ -f "$SENVIA_DATA/.PURGE_GROVE" ]; then
    rm -rf "$SENVIA_DATA" "$GROVE_USER"
fi
