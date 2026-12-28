#!/bin/sh
# ==============================================================================
# SenviaOS v1.7.8 — Raspberry Pi ARM64 Mariner 6.01 Layered-SFS Early-Boot /init
#
# Brings Tazoc's Lighthouse 64 Mariner 6.01 boot model natively to Raspberry Pi:
#   1. Probes SD/NVMe/USB boot partition containing `.sfs` OS layers.
#   2. Optionally copies `.sfs` layers into tmpfs RAM (`senvia.ramcopy=1`) for
#      zero-SD-wear Puppy-speed execution.
#   3. Auto-discovers base + Mariner + SenviaOS + user drop-in `.sfs` modules.
#   4. Mounts persistent `senviasave.4fs` savefile (or tmpfs when `pfix=ram`).
#   5. Stacks all read-only SFS layers under OverlayFS and switch_root()s cleanly.
# ==============================================================================
export PATH="/bin:/sbin:/usr/bin:/usr/sbin"

mount -t proc proc /proc
mount -t sysfs sysfs /sys
mount -t devtmpfs devtmpfs /dev 2>/dev/null || mount -t tmpfs tmpfs /dev

echo "================================================================"
echo "  ✦ SenviaOS v1.7.8 // Raspberry Pi ARM64 Mariner 6.01 Boot"
echo "================================================================"

RAMCOPY=1
PFIX_RAM=0
SAVEFILE_NAME="senviasave.4fs"
BOOT_DEV=""

for param in $(cat /proc/cmdline); do
    case "$param" in
        senvia.ramcopy=0) RAMCOPY=0 ;;
        senvia.ramcopy=1) RAMCOPY=1 ;;
        pfix=ram)         PFIX_RAM=1 ;;
        senvia.pupsave=*) SAVEFILE_NAME="${param#senvia.pupsave=}" ;;
        senvia.bootdev=*) BOOT_DEV="${param#senvia.bootdev=}" ;;
    esac
done

mkdir -p /mnt/boot /mnt/ram_sfs /mnt/rw /mnt/sfs_layers /newroot

# Load early-boot storage, USB 3.0 xHCI, Apple HID, SquashFS & OverlayFS kernel modules when present
for mod in \
    usb-common usbcore xhci-hcd xhci-pci ehci-hcd ehci-pci \
    scsi_mod sd_mod usb-storage uas ahci libahci libata nvme-core nvme \
    hid hid-generic usbhid hid-apple \
    nls_cp437 nls_iso8859-1 fat vfat crc16 crc32c_generic mbcache jbd2 ext4 ext2 loop squashfs overlay
do
    modprobe "$mod" 2>/dev/null || true
done

# Wait & probe USB 3.0 / MMC / NVMe / SATA partitions (Mac mini Late 2014 & Raspberry Pi!)
find_boot_partition() {
    if [ -n "$BOOT_DEV" ] && [ -b "$BOOT_DEV" ]; then
        echo "$BOOT_DEV"
        return 0
    fi
    for attempt in 1 2 3 4 5; do
        for dev in \
            /dev/mmcblk0p1 /dev/mmcblk1p1 /dev/nvme0n1p1 /dev/nvme0n1p2 \
            /dev/sda1 /dev/sda2 /dev/sdb1 /dev/sdb2 /dev/sdc1 /dev/sdc2 /dev/sdd1 /dev/sdd2 \
            /dev/mmcblk0p2
        do
            [ -b "$dev" ] || continue
            if mount -o ro "$dev" /mnt/boot 2>/dev/null; then
                if ls /mnt/boot/*.sfs >/dev/null 2>&1 || ls /mnt/boot/senvia/*.sfs >/dev/null 2>&1; then
                    umount /mnt/boot
                    echo "$dev"
                    return 0
                fi
                umount /mnt/boot
            fi
        done
        sleep 1
    done
    return 1
}

BOOT_PART="$(find_boot_partition || true)"
if [ -z "$BOOT_PART" ]; then
    echo "[ERROR] No SenviaOS Mariner .sfs boot media found. Dropping to rescue shell."
    exec /bin/sh
fi

echo "[INIT] Mounting SenviaOS Mariner boot media: $BOOT_PART"
mount -o rw "$BOOT_PART" /mnt/boot 2>/dev/null || mount -o ro "$BOOT_PART" /mnt/boot

SFS_DIR="/mnt/boot"
[ -d /mnt/boot/senvia ] && ls /mnt/boot/senvia/*.sfs >/dev/null 2>&1 && SFS_DIR="/mnt/boot/senvia"

# Layer stacking priority (topmost first for Linux OverlayFS lowerdir=top:mid:base):
#   1. User drop-in .sfs add-ons
#   2. SenviaOS-v*.sfs (SenviaOS Core + Hardware PID + Sentia Desktop)
#   3. senvia_mariner_601_arm64.sfs (Mariner desktop apps & toolchains)
#   4. senvia_base_arm64.sfs (ARM64 Linux base userland)
LOWER_DIRS=""
LAYER_IDX=0

mount_sfs_layer() {
    src="$1"
    [ -f "$src" ] || return 0
    base="$(basename "$src")"
    use_path="$src"
    if [ "$RAMCOPY" = "1" ]; then
        echo "[RAM]  Copying $base to tmpfs..."
        cp "$src" "/mnt/ram_sfs/$base" && use_path="/mnt/ram_sfs/$base"
    fi
    LAYER_IDX=$((LAYER_IDX + 1))
    mp="/mnt/sfs_layers/ro_${LAYER_IDX}"
    mkdir -p "$mp"
    if mount -t squashfs -o loop,ro "$use_path" "$mp"; then
        echo "[SFS]  Stacked layer #$LAYER_IDX: $base -> $mp"
        if [ -z "$LOWER_DIRS" ]; then
            LOWER_DIRS="$mp"
        else
            LOWER_DIRS="${LOWER_DIRS}:${mp}"
        fi
    else
        echo "[WARN] Failed to mount SquashFS layer: $base"
    fi
}

if [ "$RAMCOPY" = "1" ]; then
    mount -t tmpfs -o size=65% tmpfs /mnt/ram_sfs
fi

# 1) Top overlays (SenviaOS module + user drop-ins)
for f in "$SFS_DIR"/SenviaOS*.sfs; do
    [ -f "$f" ] && mount_sfs_layer "$f"
done
for f in "$SFS_DIR"/*.sfs; do
    [ -f "$f" ] || continue
    case "$(basename "$f")" in
        SenviaOS*|senvia_mariner*|senvia_base*) continue ;;
        *) mount_sfs_layer "$f" ;;
    esac
done
# 2) Mariner 6.01 layer
for f in "$SFS_DIR"/senvia_mariner*.sfs; do
    [ -f "$f" ] && mount_sfs_layer "$f"
done
# 3) Base ARM64 rootfs layer
for f in "$SFS_DIR"/senvia_base*.sfs; do
    [ -f "$f" ] && mount_sfs_layer "$f"
done

if [ -z "$LOWER_DIRS" ]; then
    echo "[ERROR] Zero SquashFS layers mounted. Dropping to rescue shell."
    exec /bin/sh
fi

# Writable persistence layer (senviasave.4fs / .3fs / .2fs ext4/ext3/ext2 or clean RAM tmpfs)
if [ "$PFIX_RAM" = "0" ] && [ -f "$SFS_DIR/$SAVEFILE_NAME" ]; then
    echo "[SAVE] Mounting persistent pupsave (ext4/ext2): $SFS_DIR/$SAVEFILE_NAME"
    mount -t ext4 -o loop,rw "$SFS_DIR/$SAVEFILE_NAME" /mnt/rw 2>/dev/null \
        || mount -t ext2 -o loop,rw "$SFS_DIR/$SAVEFILE_NAME" /mnt/rw 2>/dev/null \
        || mount -t tmpfs tmpfs /mnt/rw
else
    echo "[LIVE] Running in clean RAM tmpfs session (pfix=ram or no savefile yet)"
    mount -t tmpfs -o size=35% tmpfs /mnt/rw
fi

mkdir -p /mnt/rw/upper /mnt/rw/work
modprobe overlay 2>/dev/null || true

if ! mount -t overlay overlay -o "lowerdir=${LOWER_DIRS},upperdir=/mnt/rw/upper,workdir=/mnt/rw/work" /newroot; then
    echo "[ERROR] OverlayFS mount failed. Dropping to rescue shell."
    exec /bin/sh
fi

mkdir -p /newroot/initrd /newroot/boot/firmware
mount --move /mnt/boot /newroot/boot/firmware 2>/dev/null || true
mount --move /dev /newroot/dev 2>/dev/null || true
mount --move /proc /newroot/proc 2>/dev/null || true
mount --move /sys /newroot/sys 2>/dev/null || true

INIT_BIN="/sbin/init"
[ -x /newroot/sbin/init ] || INIT_BIN="/bin/sh"
echo "[BOOT] Handing off to SenviaOS Mariner rootfs ($INIT_BIN)..."
exec switch_root /newroot "$INIT_BIN"
