#!/bin/sh
# ==============================================================================
# SenviaOS v1.7.8 — Raspberry Pi 3/4/5/Zero2W Mariner 6.01 Boot & SD/USB Builder
#
# Creates a complete Raspberry Pi ARM64 FAT32 boot staging directory in:
#   rpi_edition/dist/rpi_mariner601_boot/
# containing:
#   - config.txt (arm_64bit=1, KMS, I2C, SPI, 2-ch hardware PWM, UART, Audio)
#   - cmdline.txt (Mariner 6.01 RAM-boot + layered .sfs + senviasave.4fs)
#   - initrd_senvia_mariner_init.sh (layered SquashFS + OverlayFS /init)
#   - SenviaOS-v1.7.8-RPi-Mariner-601-arm64.sfs (built via build_senvia_sfs.sh)
#   - install_box64_mariner_compat.sh (optional x86_64 Mariner user-space layer)
#   - DEPLOY_TO_SD.txt (exact flashing / kernel drop-in guide)
# ==============================================================================
set -eu

SCRIPT_DIR="$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)"
RPI_DIR="$(CDPATH= cd -- "$SCRIPT_DIR/.." && pwd)"
BOOT_STAGE="$RPI_DIR/dist/rpi_mariner601_boot"

"$SCRIPT_DIR/build_senvia_sfs.sh" rpi-arm64

rm -rf "$BOOT_STAGE"
mkdir -p "$BOOT_STAGE/senvia"

# 1) Raspberry Pi Firmware config.txt tuned for Pi 3/4/5/Zero 2 W + SenviaOS Hardware PID
cat > "$BOOT_STAGE/config.txt" <<'EOF'
# ==============================================================================
# SenviaOS v1.7.8 // Raspberry Pi ARM64 Mariner 6.01 Firmware Configuration
# Supports Raspberry Pi 5, Pi 4B/400, Pi 3B+, and Pi Zero 2 W
# ==============================================================================
arm_64bit=1
enable_gic=1

# Graphics & Full Resolution KMS (480p DSI Touch, 720p, 1080p, 1440p, 4K60 UHD via EDID)
dtoverlay=vc4-kms-v3d
max_framebuffers=2
disable_overscan=1
hdmi_enable_4kp60=1

# SenviaOS Hardware PID, PCA9685 Servo (0x40), SPI, 2-Channel Hardware PWM & UART
dtparam=i2c_arm=on
dtparam=i2c_arm_baudrate=400000
dtparam=spi=on
dtoverlay=pwm-2chan,pin=18,func=2,pin2=19,func2=2
dtparam=audio=on
enable_uart=1

# Mariner 6.01 Layered-SFS Initial RAM Disk (place kernel8.img + initrd.senvia.xz alongside)
initramfs initrd.senvia.xz followkernel

[pi5]
kernel=kernel_2712.img
dtoverlay=vc4-kms-v3d-pi5

[pi4]
kernel=kernel8.img
dtoverlay=vc4-kms-v3d-pi4
arm_boost=1

[pi3]
kernel=kernel8.img
EOF

# 2) Kernel Command Line (Puppy/Mariner RAM-first layered boot + persistent pupsave)
cat > "$BOOT_STAGE/cmdline.txt" <<'EOF'
console=serial0,115200 console=tty1 root=/dev/ram0 rw senvia.arch=arm64 senvia.mariner=6.01 senvia.ramcopy=1 senvia.pupsave=senviasave.4fs quiet splash
EOF

# 3) Copy early-boot init script + compiled ARM64 SenviaOS Mariner SquashFS module
cp "$SCRIPT_DIR/initrd_senvia_mariner_init.sh" "$BOOT_STAGE/senvia/init"
chmod 755 "$BOOT_STAGE/senvia/init"
if [ -f "$RPI_DIR/dist/SenviaOS-v1.7.8-RPi-Mariner-601-arm64.sfs" ]; then
    cp "$RPI_DIR/dist/SenviaOS-v1.7.8-RPi-Mariner-601-arm64.sfs" "$BOOT_STAGE/senvia/"
fi

# 4) Optional Box64 Compatibility Installer (for running x86_64 Lighthouse64 Mariner tools on Pi 4/5)
cat > "$BOOT_STAGE/senvia/install_box64_mariner_compat.sh" <<'EOF'
#!/bin/sh
# Optional: Enables Box64 user-space x86_64 execution on Raspberry Pi 4/5 ARM64
# so legacy x86_64 utilities from Lighthouse 64 Mariner 6.01 SFS modules can run on Pi!
set -eu
echo "Checking ARM64 host for Box64 installation..."
if [ "$(uname -m)" != "aarch64" ]; then
    echo "Run this script directly on a 64-bit Raspberry Pi (aarch64)." >&2
    exit 1
fi
if command -v apt-get >/dev/null 2>&1; then
    apt-get update && apt-get install -y box64 squashfs-tools python3 gcc
    echo "Box64 installed. Mount any x86_64 Mariner .sfs with: senvia-sfs-ctl load /path/to/Mariner-601.sfs"
else
    echo "Install box64 from https://github.com/ptitSeb/box64 for your ARM64 base SFS."
fi
EOF
chmod 755 "$BOOT_STAGE/senvia/install_box64_mariner_compat.sh"

# 5) Deployment guide right inside the boot bundle
cat > "$BOOT_STAGE/DEPLOY_TO_SD.txt" <<'EOF'
SenviaOS v1.7.8 — Raspberry Pi ARM64 (Lighthouse 64 Mariner 6.01 Architecture)
==============================================================================
Why ARM64 Native + Mariner 6.01 Architecture?
  Official Lighthouse 64 Mariner 6.01 is compiled for x86_64 CPUs, while
  Raspberry Pi 3/4/5 uses ARM64 (aarch64). This bundle brings Lighthouse 64
  Mariner 6.01's exact modular layered-SFS + RAM-copy + pupsave architecture
  natively to Raspberry Pi hardware!

Option A — Drop-In Overlay on Raspberry Pi OS 64-bit / Puppy ARM64 (Fastest):
  1. Copy `senvia/SenviaOS-v1.7.8-RPi-Mariner-601-arm64.sfs` to your Pi.
  2. Mount or extract into `/` via `senvia-sfs-ctl load` (or `unsquashfs -f -d /`).
  3. Enable I2C/SPI/PWM in `/boot/firmware/config.txt` using the lines in `config.txt`.
  4. Run `/etc/init.d/senvia-os start` -> Browse http://<pi-ip>:8096 (Desktop) & :8095 (PID).

Option B — Full Layered-SFS Mariner RAM-Boot SD Card:
  1. Format SD partition 1 as FAT32 (label: SENVIA_BOOT).
  2. Copy official Raspberry Pi ARM64 firmware (`bootcode.bin`, `start4.elf`, `fixup4.dat`,
     `kernel8.img` / `kernel_2712.img`, `*.dtb`, `overlays/`) + this entire folder onto partition 1.
  3. Place your ARM64 base rootfs SquashFS as `senvia/senvia_base_arm64.sfs` and optional
     Mariner desktop pack as `senvia/senvia_mariner_601_arm64.sfs`.
  4. Pack `senvia/init` + busybox-aarch64 into `initrd.senvia.xz` and boot!
  5. Optional persistence: create a 2GB savefile on partition 1:
       dd if=/dev/zero of=senvia/senviasave.4fs bs=1M count=2048 && mkfs.ext4 senvia/senviasave.4fs
EOF

echo "[OK]   Staged Raspberry Pi ARM64 Mariner 6.01 boot bundle -> $BOOT_STAGE"
