#!/bin/sh
# SenviaOS v1.7.8 — Direct SD Card / USB System Builder Wrapper
# Examples:
#   ./build_sd_card_os.sh --list-disks
#   ./build_sd_card_os.sh --poll-check --target all
#   ./build_sd_card_os.sh --target rpi-arm64 --fetch --savefile-mb 512
#   ./build_sd_card_os.sh --target rpi-arm64 --fetch --device /dev/disk4 --yes-erase-device
#   ./build_sd_card_os.sh --target x86_64-l64-601 --fetch --device /dev/disk4 --yes-erase-device
#   ./build_sd_card_os.sh --target x86-lhpup-503  --fetch --device /dev/disk4 --yes-erase-device
set -eu
SCRIPT_DIR="$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)"
exec python3 "$SCRIPT_DIR/build_sd_card_os.py" "$@"
