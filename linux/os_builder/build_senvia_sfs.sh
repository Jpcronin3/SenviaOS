#!/bin/sh
# ==============================================================================
# SenviaOS v1.8.5 — Universal Multi-Arch Mariner SquashFS (.sfs) OS Layer Builder
#
# Targets:
#   rpi-arm64       -> SenviaOS-v1.8.5-RPi-Mariner-601-arm64.sfs (XZ SquashFS)
#   macmini-lts-x64 -> SenviaOS-v1.8.5-MacMini-LTS-x86_64.sfs    (XZ SquashFS)
#   x86_64-l64-601  -> SenviaOS-v1.8.5-L64-601-x86_64.sfs        (XZ SquashFS)
#   x86-lhpup-503   -> SenviaOS_503_x86.sfs                      (GZIP SquashFS, kernel 2.6.33 safe!)
#   all             -> Builds all four targets into linux/dist/
# ==============================================================================
set -eu
export PATH="/opt/local/bin:/opt/homebrew/bin:/usr/local/bin:$PATH"

SCRIPT_DIR="$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)"
RPI_DIR="$(CDPATH= cd -- "$SCRIPT_DIR/.." && pwd)"
DIST_DIR="$RPI_DIR/dist"
SENVIA_VER="1.8.5"

TARGET="${1:-all}"
if [ "$TARGET" = "--target" ]; then
    TARGET="${2:-all}"
fi

build_one_target() {
    t="$1"
    case "$t" in
        rpi-arm64)
            ARCH="aarch64"
            MARINER_BASE="Lighthouse 64 Mariner 6.01 Architecture (ARM64 Native Port)"
            SFS_NAME="SenviaOS-v${SENVIA_VER}-RPi-Mariner-601-arm64.sfs"
            COMP_FLAGS="-comp xz"
            CROSS_CC="aarch64-linux-gnu-gcc"
            ;;
        x86_64-l64-601)
            ARCH="x86_64"
            MARINER_BASE="Lighthouse 64 Puppy Linux Mariner 6.01 (x86_64)"
            SFS_NAME="SenviaOS-v${SENVIA_VER}-L64-601-x86_64.sfs"
            COMP_FLAGS="-comp xz"
            CROSS_CC="x86_64-linux-gnu-gcc"
            ;;
        x86-lhpup-503)
            ARCH="i686"
            MARINER_BASE="Lighthouse Pup Mariner 5.03 (32-bit x86 / i686)"
            SFS_NAME="SenviaOS_503_x86.sfs"
            # CRITICAL: Linux 2.6.33.2 in Lighthouse Pup 5.03 supports gzip SquashFS 4.0 (NOT XZ)
            COMP_FLAGS="-comp gzip -no-xattrs"
            CROSS_CC="i686-linux-gnu-gcc"
            ;;
        macmini-lts-x64)
            ARCH="x86_64"
            MARINER_BASE="Mac mini Late 2014 i5/i7 (Linux 6.6 LTS + Apple EFI GPT Mariner Layered-SFS)"
            SFS_NAME="SenviaOS-v${SENVIA_VER}-MacMini-LTS-x86_64.sfs"
            COMP_FLAGS="-comp xz"
            CROSS_CC="x86_64-linux-gnu-gcc"
            ;;
        *)
            echo "Unknown target: $t (use: rpi-arm64 | x86_64-l64-601 | x86-lhpup-503 | macmini-lts-x64 | all)" >&2
            exit 1
            ;;
    esac

    STAGE="$DIST_DIR/stage_${t}"
    rm -rf "$STAGE"
    mkdir -p \
        "$STAGE/usr/local/senvia-os/src" \
        "$STAGE/usr/local/senvia-os/bin" \
        "$STAGE/usr/local/senvia-os/build" \
        "$STAGE/usr/local/bin" \
        "$STAGE/etc/init.d" \
        "$STAGE/etc/senvia" \
        "$STAGE/etc/profile.d" \
        "$STAGE/root/Startup" \
        "$STAGE/usr/share/applications" \
        "$STAGE/usr/share/senvia-os"

    # 1) Copy ALL 9 strict C11 core engines + 11 Python desktop studios + CLI controllers
    for cf in \
        senvia_rpi_motor_pid.c \
        senvia_quadrivium_grove.c \
        senvia_rigid_body_physics.c \
        senvia_vdj_audio_dsp.c \
        senvia_sentia_mind_guard.c \
        senvia_photo_obj_braille.c \
        senvia_glyphstream_ledger.c \
        senvia_theme_engine.c \
        senvia_media_player_dsp.c \
        senvia_cluster_scheduler.c \
        senvia_tvm_shinbashira.c
    do
        cp "$RPI_DIR/src/$cf" "$STAGE/usr/local/senvia-os/src/"
    done
    cp "$RPI_DIR/Makefile" "$STAGE/usr/local/senvia-os/"
    for pyf in \
        senvia_rpi_server.py \
        senvia_os_shell.py \
        senvia_xfce_hud.py \
        senvia_grove_3d_studio.py \
        senvia_vdj_midi_studio.py \
        senvia_sentia_brain_studio.py \
        senvia_simulators_suite.py \
        senvia_obd_can_studio.py \
        senvia_guard_console.py \
        senvia_files_cad_studio.py \
        senvia_glyphstream_bus.py \
        senvia_media_player.py \
        senvia_cluster_mesh.py \
        potos_biometric_hub.py \
        senvia_stylus_studio.py \
        senvia_braille_hid_pipeline.py
    do
        cp "$RPI_DIR/$pyf" "$STAGE/usr/local/senvia-os/"
        chmod 755 "$STAGE/usr/local/senvia-os/$pyf"
    done
    for ctl in senvia-rpi-ctl senvia-sfs-ctl senvia-display-ctl senvia-ai-ctl senvia-theme-ctl senvia-cluster-ctl; do
        cp "$RPI_DIR/bin/$ctl" "$STAGE/usr/local/senvia-os/bin/"
        chmod 755 "$STAGE/usr/local/senvia-os/bin/$ctl"
        ln -sf "/usr/local/senvia-os/bin/$ctl" "$STAGE/usr/local/bin/$ctl"
    done
    cp "$SCRIPT_DIR/senvia_os_manifest.json" "$STAGE/usr/share/senvia-os/"

    # Cross-compile ALL 7 C11 core engines if matching Linux cross-toolchain is installed;
    # otherwise /etc/init.d/senvia-os compiles all 7 natively on first boot via DevX/gcc!
    HOST_OS="$(uname -s)"
    HOST_ARCH="$(uname -m)"
    CC_USE=""
    if command -v "$CROSS_CC" >/dev/null 2>&1; then
        CC_USE="$CROSS_CC"
    elif [ "$HOST_OS" = "Linux" ] && [ "$HOST_ARCH" = "$ARCH" ] && command -v gcc >/dev/null 2>&1; then
        CC_USE="gcc"
    fi
    if [ -n "$CC_USE" ]; then
        echo "[CC]   Compiling all 9 C11 core engines with $CC_USE for $t..."
        for csrc in "$STAGE/usr/local/senvia-os/src"/*.c; do
            cname="$(basename "$csrc" .c)"
            "$CC_USE" -std=c11 -O2 -Wall -Wextra -Werror "$csrc" -lm \
                -o "$STAGE/usr/local/senvia-os/build/$cname"
            ln -sf "/usr/local/senvia-os/build/$cname" "$STAGE/usr/local/bin/$cname"
        done
    else
        echo "[INFO] No $ARCH Linux cross-compiler on $HOST_OS/$HOST_ARCH; bundling all 9 C11 sources for automatic first-boot native compile."
    fi

    # 2) Global CLI wrapper in /usr/local/bin
    cat > "$STAGE/usr/local/bin/senvia-os" <<'EOF'
#!/bin/sh
exec python3 /usr/local/senvia-os/senvia_os_shell.py "$@"
EOF
    chmod 755 "$STAGE/usr/local/bin/senvia-os"

    # 3) Target OS release metadata (/etc/senvia/os-release.json)
    cat > "$STAGE/etc/senvia/os-release.json" <<EOF
{
  "os_name": "SenviaOS",
  "version": "${SENVIA_VER}",
  "target_id": "${t}",
  "arch": "${ARCH}",
  "mariner_base": "${MARINER_BASE}",
  "sfs_module": "${SFS_NAME}",
  "init_style": "puppy-sysv",
  "pid_port": 8095,
  "shell_port": 8096
}
EOF

    # 4) Profile environment hook
    cat > "$STAGE/etc/profile.d/senvia_os.sh" <<EOF
export SENVIA_OS_VERSION="${SENVIA_VER}"
export SENVIA_OS_TARGET="${t}"
export PATH="/usr/local/senvia-os/bin:/usr/local/bin:\$PATH"
EOF
    chmod 644 "$STAGE/etc/profile.d/senvia_os.sh"

    # 5) Classic Puppy / Mariner SysV Init Daemon (/etc/init.d/senvia-os)
    cat > "$STAGE/etc/init.d/senvia-os" <<'EOF'
#!/bin/sh
### BEGIN INIT INFO
# Provides:          senvia-os
# Required-Start:    $local_fs $network
# Required-Stop:     $local_fs
# Default-Start:     2 3 4 5
# Default-Stop:      0 1 6
# Short-Description: SenviaOS Mariner Hardware PID (:8095) & Desktop Shell (:8096)
### END INIT INFO

SENVIA_ROOT="/usr/local/senvia-os"
LOG_DIR="/var/log/senvia"
PID_DIR="/var/run/senvia"

ensure_native_bin() {
    if command -v gcc >/dev/null 2>&1; then
        mkdir -p "$SENVIA_ROOT/build"
        for csrc in "$SENVIA_ROOT/src"/*.c; do
            [ -f "$csrc" ] || continue
            cname="$(basename "$csrc" .c)"
            if [ ! -x "$SENVIA_ROOT/build/$cname" ]; then
                gcc -std=c11 -O2 -Wall -Wextra -Werror "$csrc" -lm \
                    -o "$SENVIA_ROOT/build/$cname" 2>/dev/null || true
                [ -x "$SENVIA_ROOT/build/$cname" ] && ln -sf "$SENVIA_ROOT/build/$cname" "/usr/local/bin/$cname"
            fi
        done
    fi
}

start_svc() {
    name="$1"; script="$2"; port="$3"
    if [ -f "$SENVIA_ROOT/$script" ]; then
        nohup python3 "$SENVIA_ROOT/$script" --host 0.0.0.0 --port "$port" >"$LOG_DIR/${name}.log" 2>&1 &
        echo $! > "$PID_DIR/${name}.pid"
    fi
}

case "${1:-start}" in
    start)
        mkdir -p "$LOG_DIR" "$PID_DIR"
        ensure_native_bin
        if command -v python3 >/dev/null 2>&1; then
            start_svc "rpi_pid"     "senvia_rpi_server.py"          8095
            start_svc "os_hub"      "senvia_os_shell.py"            8096
            start_svc "grove_3d"    "senvia_grove_3d_studio.py"     8097
            start_svc "vdj_midi"    "senvia_vdj_midi_studio.py"     8098
            start_svc "sentia_mind" "senvia_sentia_brain_studio.py" 8099
            start_svc "simulators"  "senvia_simulators_suite.py"    8100
            start_svc "obd_can"     "senvia_obd_can_studio.py"      8101
            start_svc "guard"       "senvia_guard_console.py"       8102
            start_svc "files_cad"    "senvia_files_cad_studio.py"    8103
            start_svc "media_player" "senvia_media_player.py"        8104
            start_svc "cluster_mesh" "senvia_cluster_mesh.py"        8105
            echo "SenviaOS v1.8.2 Mariner full 12-module suite started (:8095..:8105)."
        else
            echo "SenviaOS: python3 not found in PATH; mount Python 3 SFS or DevX." >&2
        fi
        ;;
    stop)
        for pf in "$PID_DIR"/*.pid; do
            [ -f "$pf" ] || continue
            kill "$(cat "$pf")" 2>/dev/null || true
            rm -f "$pf"
        done
        echo "SenviaOS Mariner services stopped."
        ;;
    status)
        for pf in "$PID_DIR"/*.pid; do
            [ -f "$pf" ] || continue
            if kill -0 "$(cat "$pf")" 2>/dev/null; then
                echo "RUNNING: $(basename "$pf" .pid) (pid $(cat "$pf"))"
            else
                echo "STOPPED: $(basename "$pf" .pid)"
            fi
        done
        ;;
    *)
        echo "Usage: /etc/init.d/senvia-os {start|stop|status}" >&2
        exit 1
        ;;
esac
EOF
    chmod 755 "$STAGE/etc/init.d/senvia-os"

    # 6) Puppy / Lighthouse Desktop Autostart Hook (/root/Startup/01_senvia_os.sh)
    cat > "$STAGE/root/Startup/01_senvia_os.sh" <<'EOF'
#!/bin/sh
# SenviaOS Mariner XFCE4 X11 Session Autostart
/usr/local/bin/senvia-xfce-ctl boot-autostart >/dev/null 2>&1 || /etc/init.d/senvia-os start >/dev/null 2>&1 || true
EOF
    chmod 755 "$STAGE/root/Startup/01_senvia_os.sh"

    # 7) Stage Full SenviaOS-Canopy XFCE4 Desktop Overlay (Full 480p-4K Wallpapers + Hicolor Icons + 10-Module Suite)
    python3 "$SCRIPT_DIR/xfce_overlay/stage_xfce_overlay.py" "$STAGE"

    # 8) Pack All-In-One SquashFS (.sfs) module + 4 Modular Mariner Split .sfs Packs!
    mkdir -p "$DIST_DIR"
    OUT_SFS="$DIST_DIR/$SFS_NAME"
    rm -f "$OUT_SFS"
    if command -v mksquashfs >/dev/null 2>&1; then
        # shellcheck disable=SC2086
        mksquashfs "$STAGE" "$OUT_SFS" $COMP_FLAGS -noappend -quiet
        echo "[OK]   Built All-In-One SquashFS module: $OUT_SFS ($(du -h "$OUT_SFS" | awk '{print $1}'))"

        # Also emit the 4 modular Mariner .sfs add-on layers for selective loading via sfs_load / BootManager!
        MOD_OUT="$DIST_DIR/modular_${t}"
        rm -rf "$MOD_OUT"
        mkdir -p "$MOD_OUT"

        pack_mod() {
            m_name="$1"; shift
            m_stage="$MOD_OUT/_tmp_${m_name}"
            rm -rf "$m_stage"
            mkdir -p "$m_stage/usr/local/senvia-os"
            for rel in "$@"; do
                if [ -e "$STAGE/$rel" ]; then
                    mkdir -p "$m_stage/$(dirname "$rel")"
                    cp -R "$STAGE/$rel" "$m_stage/$rel"
                fi
            done
            # shellcheck disable=SC2086
            mksquashfs "$m_stage" "$MOD_OUT/${m_name}_${t}.sfs" $COMP_FLAGS -noappend -quiet
            rm -rf "$m_stage"
        }

        pack_mod "01_senvia_core_xfce" \
            "etc" "root" "usr/share" "usr/local/bin" \
            "usr/local/senvia-os/senvia_os_shell.py" \
            "usr/local/senvia-os/senvia_xfce_hud.py" \
            "usr/local/senvia-os/senvia_glyphstream_bus.py" \
            "usr/local/senvia-os/potos_biometric_hub.py" \
            "usr/local/senvia-os/senvia_braille_hid_pipeline.py" \
            "usr/local/senvia-os/bin"
        pack_mod "02_senvia_hw_guard_obd" \
            "usr/local/senvia-os/src" "usr/local/senvia-os/Makefile" \
            "usr/local/senvia-os/senvia_rpi_server.py" \
            "usr/local/senvia-os/senvia_obd_can_studio.py" \
            "usr/local/senvia-os/senvia_guard_console.py" \
            "usr/local/senvia-os/senvia_cluster_mesh.py" \
            "usr/local/senvia-os/senvia_braille_hid_pipeline.py"
        pack_mod "03_senvia_sentia_grove_cad" \
            "usr/local/senvia-os/senvia_sentia_brain_studio.py" \
            "usr/local/senvia-os/senvia_grove_3d_studio.py" \
            "usr/local/senvia-os/senvia_files_cad_studio.py" \
            "usr/local/senvia-os/potos_biometric_hub.py" \
            "usr/local/senvia-os/senvia_stylus_studio.py"
        pack_mod "04_senvia_vdj_sims" \
            "usr/local/senvia-os/senvia_vdj_midi_studio.py" \
            "usr/local/senvia-os/senvia_media_player.py" \
            "usr/local/senvia-os/senvia_simulators_suite.py"
        echo "[OK]   Built 4 Modular Mariner .sfs layers -> $MOD_OUT/"
    else
        OUT_TGZ="$DIST_DIR/${SFS_NAME}.tar.gz"
        tar -czf "$OUT_TGZ" -C "$STAGE" .
        echo "[WARN] mksquashfs not found; wrote staging tarball: $OUT_TGZ"
    fi
}

if [ "$TARGET" = "all" ]; then
    build_one_target "rpi-arm64"
    build_one_target "x86_64-l64-601"
    build_one_target "x86-lhpup-503"
    build_one_target "macmini-lts-x64"
else
    build_one_target "$TARGET"
fi
