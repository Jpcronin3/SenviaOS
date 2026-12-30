#!/system/bin/sh
SENVIA_DATA="/data/adb/senvia"
GROVE_PRIVATE="${SENVIA_DATA}/grove"
GROVE_USER="/sdcard/Senvia/Grove"
ui_print "================================================"
ui_print " SenviaOS v1.8.5 Systemless Runtime (NUU X7)    "
ui_print " - Preserves existing bootanimation & stock ROM "
ui_print " - Protects Grove cortex.db & Guard auto_rules  "
ui_print " - Engine Ear: Aural Primary + Q15.16 Optical   "
ui_print "================================================"
mkdir -p "$SENVIA_DATA/run" "$SENVIA_DATA/guard" "$SENVIA_DATA/logs" \
         "$GROVE_PRIVATE/backups" "$GROVE_PRIVATE/quarantine" \
         "$GROVE_USER/Scrolls" "$GROVE_USER/Exports"
cp -f "$MODPATH/grove/seed/axioms_default.json" "$GROVE_PRIVATE/axioms_vendor.json"
cp -f "$MODPATH/grove/schema/migrations_v116.sql" "$GROVE_PRIVATE/migrations_v116.sql"
cp -f "$MODPATH/grove/seed/cortex_seed.sql" "$GROVE_PRIVATE/cortex_seed_v116.sql"
[ -f "$GROVE_PRIVATE/axioms_user.json" ] || cp "$MODPATH/grove/seed/axioms_default.json" "$GROVE_PRIVATE/axioms_user.json"
[ -f "$SENVIA_DATA/guard/auto_rules.json" ] || printf '{"schemaVersion":2,"rules":{}}\n' > "$SENVIA_DATA/guard/auto_rules.json"
set_perm_recursive "$MODPATH" 0 0 0755 0644
set_perm_recursive "$MODPATH/system/system_ext/bin" 0 2000 0755 0755
set_perm "$MODPATH/service.sh" 0 0 0755
set_perm "$MODPATH/post-fs-data.sh" 0 0 0755
set_perm "$MODPATH/uninstall.sh" 0 0 0755
set_perm "$MODPATH/action.sh" 0 0 0755
set_perm_recursive "$SENVIA_DATA" 0 0 0700 0600

# v1.7.4 protected vault & network rule exports
mkdir -p /sdcard/Senvia/Config 2>/dev/null || true
