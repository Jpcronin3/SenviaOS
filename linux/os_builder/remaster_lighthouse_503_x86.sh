#!/bin/sh
# ==============================================================================
# SenviaOS v1.8.2 — Lighthouse Pup 5.03 Mariner (32-bit x86 / i686) ISO Remasterer
#
# Usage:
#   ./remaster_lighthouse_503_x86.sh                            (builds gzip SFS + Frugal USB kit)
#   ./remaster_lighthouse_503_x86.sh /path/to/lhpup-5.03-G.iso  (remasters official 5.03 Mariner ISO!)
#
# Note: Uses GZIP SquashFS 4.0 (-comp gzip -no-xattrs) so Linux kernel 2.6.33.2
#       inside Lighthouse Pup 5.03 Mariner mounts SenviaOS_503_x86.sfs cleanly!
# ==============================================================================
set -eu

SCRIPT_DIR="$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)"
RPI_DIR="$(CDPATH= cd -- "$SCRIPT_DIR/.." && pwd)"
OUT_DIR="$RPI_DIR/dist/x86_lighthouse_503"
SRC_ISO="${1:-}"
SENVIA_VER="1.8.2"

"$SCRIPT_DIR/build_senvia_sfs.sh" x86-lhpup-503

rm -rf "$OUT_DIR"
mkdir -p "$OUT_DIR/iso_root"

if [ -f "$RPI_DIR/dist/SenviaOS_503_x86.sfs" ]; then
    cp "$RPI_DIR/dist/SenviaOS_503_x86.sfs" "$OUT_DIR/iso_root/"
fi

if [ -n "$SRC_ISO" ]; then
    if [ ! -f "$SRC_ISO" ]; then
        echo "Source ISO not found: $SRC_ISO" >&2
        exit 1
    fi
    echo "[ISO]  Extracting Lighthouse Pup 5.03 Mariner (32-bit x86) ISO: $SRC_ISO"
    if command -v bsdtar >/dev/null 2>&1; then
        bsdtar -C "$OUT_DIR/iso_root" -xf "$SRC_ISO"
    elif command -v 7z >/dev/null 2>&1; then
        7z x -y "-o$OUT_DIR/iso_root" "$SRC_ISO" >/dev/null
    else
        echo "Install bsdtar or p7zip to extract ISO contents." >&2
        exit 1
    fi
fi

# Classic ISOLINUX / SYSLINUX + 32-bit GRUB2 Boot Menu for Lighthouse Pup 5.03 Mariner
mkdir -p "$OUT_DIR/iso_root/boot/grub" "$OUT_DIR/iso_root/EFI/BOOT" "$OUT_DIR/iso_root/boot/syslinux"
cat > "$OUT_DIR/iso_root/isolinux_senvia_503.cfg" <<EOF
DEFAULT senvia503
PROMPT 1
TIMEOUT 80

LABEL senvia503
  MENU LABEL SenviaOS v${SENVIA_VER} // Lighthouse Pup 5.03 Mariner (32-bit x86 + SFS)
  KERNEL vmlinuz
  APPEND initrd=initrd.gz pmedia=cd

LABEL senvia503_ram
  MENU LABEL SenviaOS v${SENVIA_VER} // Clean Live RAM Session (pfix=ram)
  KERNEL vmlinuz
  APPEND initrd=initrd.gz pmedia=cd pfix=ram

LABEL senvia503_nox
  MENU LABEL SenviaOS v${SENVIA_VER} // Console & Hardware PID (:8095 / :8096)
  KERNEL vmlinuz
  APPEND initrd=initrd.gz pmedia=cd pfix=nox
EOF
cp "$OUT_DIR/iso_root/isolinux_senvia_503.cfg" "$OUT_DIR/iso_root/isolinux.cfg"
cp "$OUT_DIR/iso_root/isolinux_senvia_503.cfg" "$OUT_DIR/iso_root/boot/syslinux/syslinux.cfg"

cat > "$OUT_DIR/iso_root/boot/grub/grub.cfg" <<EOF
set timeout=8
set default=0

menuentry "SenviaOS v${SENVIA_VER} // Lighthouse Pup 5.03 Mariner (32-bit x86 + SFS)" {
    linux /vmlinuz pmedia=usbflash
    initrd /initrd.gz
}
menuentry "SenviaOS v${SENVIA_VER} // Clean Live RAM Session (pfix=ram)" {
    linux /vmlinuz pmedia=usbflash pfix=ram
    initrd /initrd.gz
}
menuentry "SenviaOS v${SENVIA_VER} // Console & Hardware PID (pfix=nox)" {
    linux /vmlinuz pmedia=usbflash pfix=nox
    initrd /initrd.gz
}
EOF
cp "$OUT_DIR/iso_root/boot/grub/grub.cfg" "$OUT_DIR/iso_root/EFI/BOOT/grub.cfg"

if [ -n "$SRC_ISO" ]; then
    OUT_ISO="$RPI_DIR/dist/SenviaOS-v${SENVIA_VER}-LighthousePup-5.03-Mariner-x86.iso"
    if command -v xorriso >/dev/null 2>&1; then
        xorriso -as mkisofs \
            -R -J -joliet-long \
            -V "SENVIA_LHP_503" \
            -b isolinux.bin -c boot.cat -no-emul-boot -boot-load-size 4 -boot-info-table \
            -o "$OUT_ISO" "$OUT_DIR/iso_root"
        echo "[OK]   Built remastered 32-bit x86 bootable ISO: $OUT_ISO"
    elif [ -x /usr/bin/hdiutil ]; then
        rm -f "$OUT_ISO"
        /usr/bin/hdiutil makehybrid -iso -joliet -default-volume-name "SENVIA_LHP_503" -o "$OUT_ISO" "$OUT_DIR/iso_root" >/dev/null
        echo "[OK]   Built hybrid ISO (hdiutil fallback): $OUT_ISO"
    else
        echo "[INFO] Extracted & injected SenviaOS_503_x86.sfs into $OUT_DIR/iso_root."
        echo "       Copy iso_root/* to a FAT32 USB stick (Frugal Boot) or install xorriso to emit .iso!"
    fi
else
    echo "[OK]   Built standalone Lighthouse Pup 5.03 Mariner (32-bit x86) GZIP SFS & Frugal USB kit -> $OUT_DIR/iso_root"
    echo "       Drop SenviaOS_503_x86.sfs beside pup_503.sfs & Mariner-5.sfs (or re-run with /path/to/LighthousePup-5.03-G-Mariner.iso)."
fi
