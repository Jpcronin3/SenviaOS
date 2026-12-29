#!/usr/bin/env bash
set -euo pipefail

# SenviaOS v1.8.5 — External SSD Case-Sensitive APFS Bootstrapper for Full AOSP / LineageOS Builds
# Full AOSP checkouts require ~380-450 GiB on a case-sensitive filesystem.
# For everyday staging (< 250 MiB), run with --stage-local.

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
MODE="${1:---status}"

case "$MODE" in
  --stage-local)
    exec python3 "$SCRIPT_DIR/build_senvia_rom.py" --stage-all
    ;;
  --create-sparse)
    TARGET_PATH="${2:-/Volumes/ExternalSSD/SenviaAOSP.sparsebundle}"
    SIZE_GB="${3:-420g}"
    if [[ "$(uname -s)" != "Darwin" ]]; then
      echo "ERROR: --create-sparse is macOS-only (use an ext4 partition on Linux)." >&2
      exit 1
    fi
    echo "Creating ${SIZE_GB} Case-sensitive APFS sparse bundle at: ${TARGET_PATH}"
    hdiutil create -type SPARSEBUNDLE -fs "Case-sensitive APFS" -size "$SIZE_GB" -volname "SenviaAOSP" "$TARGET_PATH"
    echo "Mount with: hdiutil attach \"$TARGET_PATH\""
    ;;
  --gen-product-mk)
    OUT_MK="${2:-$SCRIPT_DIR/out/senvia_treble_arm64_ab.mk}"
    mkdir -p "$(dirname "$OUT_MK")"
    cat > "$OUT_MK" <<'EOF'
# SenviaOS v1.8.5 AOSP / Project Treble arm64_ab Overlay Product Makefile
PRODUCT_PACKAGES += \
    SenviaOS

PRODUCT_COPY_FILES += \
    vendor/senvia/system/etc/permissions/privapp-permissions-com.senvia.workspace.xml:$(TARGET_COPY_OUT_SYSTEM)/etc/permissions/privapp-permissions-com.senvia.workspace.xml \
    vendor/senvia/system/etc/sysconfig/senviaos-default-workspace.xml:$(TARGET_COPY_OUT_SYSTEM)/etc/sysconfig/senviaos-default-workspace.xml \
    vendor/senvia/system/etc/init/senviaos.rc:$(TARGET_COPY_OUT_SYSTEM)/etc/init/senviaos.rc \
    vendor/senvia/system/bin/senvia-ctl:$(TARGET_COPY_OUT_SYSTEM)/bin/senvia-ctl \
    vendor/senvia/product/media/bootanimation.zip:$(TARGET_COPY_OUT_PRODUCT)/media/bootanimation.zip
EOF
    echo "Wrote: $OUT_MK"
    ;;
  *)
    python3 "$SCRIPT_DIR/build_senvia_rom.py" --audit-host-and-device
    echo ""
    echo "Usage: $0 [--stage-local | --create-sparse <path> [420g] | --gen-product-mk [out.mk]]"
    ;;
esac
