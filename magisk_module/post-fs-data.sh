#!/system/bin/sh
SENVIA_DATA="/data/adb/senvia"
mkdir -p "$SENVIA_DATA/run" "$SENVIA_DATA/guard" "$SENVIA_DATA/logs" \
         "$SENVIA_DATA/grove/backups" "$SENVIA_DATA/grove/quarantine"
chmod 0700 "$SENVIA_DATA" "$SENVIA_DATA/run" "$SENVIA_DATA/guard" "$SENVIA_DATA/logs" "$SENVIA_DATA/grove"
chown -R 0:0 "$SENVIA_DATA" 2>/dev/null || true
rm -f "$SENVIA_DATA/run/supervisor.pid" "$SENVIA_DATA/run/agent_daemon.pid"
