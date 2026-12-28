#!/system/bin/sh
MODDIR="${0%/*}"
SENVIA_DATA="/data/adb/senvia"
GROVE_PRIVATE="${SENVIA_DATA}/grove"
GROVE_USER="/sdcard/Senvia/Grove"
RUN_DIR="${SENVIA_DATA}/run"
LOG_FILE="${SENVIA_DATA}/logs/service.log"
while [ "$(getprop sys.boot_completed)" != "1" ]; do
    sleep 2
done
mkdir -p "$RUN_DIR" "$SENVIA_DATA/logs" "$GROVE_PRIVATE/backups" "$GROVE_USER/Scrolls"
settings put global settings_enable_monitor_phantom_procs false 2>/dev/null || true
device_config set_sync_disabled_for_tests persistent 2>/dev/null || true
device_config put activity_manager max_phantom_processes 2147483647 2>/dev/null || true
/system/bin/sh /system_ext/bin/senvia-ctl init-workspace >/dev/null 2>&1 || true
if [ -d /data/local/senvia ]; then
    chmod 0755 /data/local /data/local/senvia 2>/dev/null || true
    chcon u:object_r:system_file:s0 /data/local/senvia 2>/dev/null || true
    chcon -R u:object_r:system_file:s0 /data/local/senvia/bin /data/local/senvia/lib /data/local/senvia/config /data/local/senvia/grove /data/local/senvia/models /data/local/senvia/webui 2>/dev/null || true
fi
if pm list packages | grep -q "com.senvia.workspace"; then
    pm grant com.senvia.workspace android.permission.READ_EXTERNAL_STORAGE 2>/dev/null || true
    pm grant com.senvia.workspace android.permission.WRITE_EXTERNAL_STORAGE 2>/dev/null || true
    pm grant com.senvia.workspace android.permission.RECORD_AUDIO 2>/dev/null || true
    pm grant com.senvia.workspace android.permission.POST_NOTIFICATIONS 2>/dev/null || true
    pm grant com.senvia.workspace android.permission.READ_MEDIA_AUDIO 2>/dev/null || true
    pm grant com.senvia.workspace android.permission.READ_MEDIA_IMAGES 2>/dev/null || true
    pm grant com.senvia.workspace android.permission.READ_MEDIA_VIDEO 2>/dev/null || true
    pm grant com.senvia.workspace android.permission.BLUETOOTH_CONNECT 2>/dev/null || true
    pm grant com.senvia.workspace android.permission.BLUETOOTH_SCAN 2>/dev/null || true
    pm grant com.senvia.workspace android.permission.WRITE_SECURE_SETTINGS 2>/dev/null || true
    appops set com.senvia.workspace MANAGE_EXTERNAL_STORAGE allow 2>/dev/null || true
    appops set com.senvia.workspace LEGACY_STORAGE allow 2>/dev/null || true
fi
if command -v python3 >/dev/null 2>&1; then
    python3 - "$GROVE_PRIVATE" >> "$LOG_FILE" 2>&1 <<'PY'
import os, sqlite3, sys, time
grove_priv = sys.argv[1]
cortex_db = os.path.join(grove_priv, 'cortex.db')
proposals_db = os.path.join(grove_priv, 'proposals.db')
seed_sql = os.path.join(grove_priv, 'cortex_seed_v116.sql')
mig_sql = os.path.join(grove_priv, 'migrations_v116.sql')
if os.path.exists(cortex_db):
    bak = os.path.join(grove_priv, 'backups', f"cortex_{time.strftime('%Y%m%d_%H%M%S')}.db")
    s, d = sqlite3.connect(cortex_db), sqlite3.connect(bak)
    with d: s.backup(d)
    d.close(); s.close()
c = sqlite3.connect(cortex_db)
c.execute('PRAGMA journal_mode=WAL;')
if os.path.exists(seed_sql):
    c.executescript(open(seed_sql, encoding='utf-8').read())
    os.remove(seed_sql)
c.commit(); c.close()
p = sqlite3.connect(proposals_db)
p.execute('PRAGMA journal_mode=WAL;')
if os.path.exists(mig_sql):
    p.executescript(open(mig_sql, encoding='utf-8').read())
p.commit(); p.close()
PY
fi
