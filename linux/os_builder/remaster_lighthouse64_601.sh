#!/bin/sh
# ==============================================================================
# SenviaOS v1.8.2 — Lighthouse 64 Mariner 6.01 (x86_64) Direct ISO / USB Remasterer
#
# Usage:
#   ./remaster_lighthouse64_601.sh                         (builds standalone SFS + Frugal USB kit)
#   ./remaster_lighthouse64_601.sh /path/to/L64-601.iso    (remasters official Mariner 6.01 ISO!)
# ==============================================================================
set -eu

SCRIPT_DIR="$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)"
RPI_DIR="$(CDPATH= cd -- "$SCRIPT_DIR/.." && pwd)"
OUT_DIR="$RPI_DIR/dist/x86_64_lighthouse64_601"
SRC_ISO="${1:-}"
SENVIA_VER="1.8.2"

"$SCRIPT_DIR/build_senvia_sfs.sh" x86_64-l64-601

rm -rf "$OUT_DIR"
mkdir -p "$OUT_DIR/iso_root"

# Always place the SenviaOS x86_64 SFS module + custom boot menu into the output root
if [ -f "$RPI_DIR/dist/SenviaOS-v${SENVIA_VER}-L64-601-x86_64.sfs" ]; then
    cp "$RPI_DIR/dist/SenviaOS-v${SENVIA_VER}-L64-601-x86_64.sfs" "$OUT_DIR/iso_root/"
fi

# Extract official Lighthouse 64 Mariner 6.01 ISO when provided
if [ -n "$SRC_ISO" ]; then
    if [ ! -f "$SRC_ISO" ]; then
        echo "Source ISO not found: $SRC_ISO" >&2
        exit 1
    fi
    echo "[ISO]  Extracting Lighthouse 64 Mariner 6.01 base ISO: $SRC_ISO"
    if command -v bsdtar >/dev/null 2>&1; then
        bsdtar -C "$OUT_DIR/iso_root" -xf "$SRC_ISO"
    elif command -v 7z >/dev/null 2>&1; then
        7z x -y "-o$OUT_DIR/iso_root" "$SRC_ISO" >/dev/null
    else
        echo "Install bsdtar or p7zip to extract ISO contents." >&2
        exit 1
    fi
fi

# Generate SenviaOS Mariner 6.01 Boot Menu Overlay (ISOLINUX + SYSLINUX + GRUB2 UEFI)
mkdir -p "$OUT_DIR/iso_root/boot/grub" "$OUT_DIR/iso_root/EFI/BOOT" "$OUT_DIR/iso_root/boot/syslinux"
cat > "$OUT_DIR/iso_root/isolinux_senvia_601.cfg" <<EOF
DEFAULT senvia601
PROMPT 1
TIMEOUT 80

LABEL senvia601
  MENU LABEL SenviaOS v${SENVIA_VER} // Lighthouse 64 Mariner 6.01 (RAM + SFS Auto-Load)
  KERNEL vmlinuz
  APPEND initrd=initrd.xz pmedia=cd pfix=copy

LABEL senvia601_ram
  MENU LABEL SenviaOS v${SENVIA_VER} // Clean Live RAM Session (pfix=ram)
  KERNEL vmlinuz
  APPEND initrd=initrd.xz pmedia=cd pfix=ram

LABEL senvia601_nox
  MENU LABEL SenviaOS v${SENVIA_VER} // Headless Console & Hardware PID (:8095 / :8096)
  KERNEL vmlinuz
  APPEND initrd=initrd.xz pmedia=cd pfix=nox
EOF
cp "$OUT_DIR/iso_root/isolinux_senvia_601.cfg" "$OUT_DIR/iso_root/isolinux.cfg"
cp "$OUT_DIR/iso_root/isolinux_senvia_601.cfg" "$OUT_DIR/iso_root/boot/syslinux/syslinux.cfg"

cat > "$OUT_DIR/iso_root/grub_senvia_601.cfg" <<EOF
set timeout=8
set default=0

menuentry "SenviaOS v${SENVIA_VER} // Lighthouse 64 Mariner 6.01 (RAM + SFS Auto-Load)" {
    linux /vmlinuz pmedia=usbflash pfix=copy
    initrd /initrd.xz
}
menuentry "SenviaOS v${SENVIA_VER} // Clean Live RAM Session (pfix=ram)" {
    linux /vmlinuz pmedia=usbflash pfix=ram
    initrd /initrd.xz
}
menuentry "SenviaOS v${SENVIA_VER} // Headless Console & Hardware PID (pfix=nox)" {
    linux /vmlinuz pmedia=usbflash pfix=nox
    initrd /initrd.xz
}
EOF
cp "$OUT_DIR/iso_root/grub_senvia_601.cfg" "$OUT_DIR/iso_root/boot/grub/grub.cfg"
cp "$OUT_DIR/iso_root/grub_senvia_601.cfg" "$OUT_DIR/iso_root/EFI/BOOT/grub.cfg"

# Rebuild bootable ISO if source ISO was extracted AND xorriso/mkisofs/hdiutil is available
if [ -n "$SRC_ISO" ]; then
    OUT_ISO="$RPI_DIR/dist/SenviaOS-v${SENVIA_VER}-Lighthouse64-6.01-Mariner-x86_64.iso"
    if command -v xorriso >/dev/null 2>&1; then
        xorriso -as mkisofs \
            -R -J -joliet-long \
            -V "SENVIA_L64_601" \
            -b isolinux.bin -c boot.cat -no-emul-boot -boot-load-size 4 -boot-info-table \
            -o "$OUT_ISO" "$OUT_DIR/iso_root"
        echo "[OK]   Built remastered bootable ISO: $OUT_ISO"
    elif [ -x /usr/bin/hdiutil ]; then
        rm -f "$OUT_ISO"
        /usr/bin/hdiutil makehybrid -iso -joliet -default-volume-name "SENVIA_L64_601" -o "$OUT_ISO" "$OUT_DIR/iso_root" >/dev/null
        echo "[OK]   Built hybrid ISO (hdiutil fallback): $OUT_ISO"
    else
        echo "[INFO] Extracted & injected SenviaOS SFS into $OUT_DIR/iso_root."
        echo "       Copy iso_root/* to a FAT32 USB stick (Frugal Boot) or install xorriso to emit .iso!"
    fi
else
    echo "[OK]   Built standalone Lighthouse 64 Mariner 6.01 SFS & Frugal USB kit -> $OUT_DIR/iso_root"
    echo "       Drop SenviaOS-v${SENVIA_VER}-L64-601-x86_64.sfs onto your Lighthouse 64 6.01 USB/ISO root (or re-run with /path/to/Lighthouse64-6.01-Mariner.iso)."
fi
