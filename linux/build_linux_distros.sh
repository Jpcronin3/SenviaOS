#!/usr/bin/env bash
# SenviaOS v1.8.1 — Unified Linux Multi-Distribution ISO & Downloadable ZIP Builder
#
# Builds all 4 distinct SenviaOS Linux distributions from linux/:
#   - rpi-arm64       -> linux/dist/releases/SenviaOS-v1.8.1-RPi-ARM64.iso
#   - macmini-lts-x64 -> linux/dist/releases/SenviaOS-v1.8.1-MacMini-LTS-x86_64.iso
#   - x86_64-l64-601  -> linux/dist/releases/SenviaOS-v1.8.1-Lighthouse64-Mariner-x86_64.iso
#   - x86-lhpup-503   -> linux/dist/releases/SenviaOS-v1.8.1-LighthousePup503-x86.iso
# and packages them into:
#   - linux/dist/releases/SenviaOS-v1.8.1-Linux-Distros.zip
#
# Usage:
#   ./linux/build_linux_distros.sh [--target all|rpi-arm64|macmini-lts-x64|x86_64-l64-601|x86-lhpup-503]
#                                  [--with-base-iso] [--fetch] [--zip-out <path>] [--no-zip]
set -euo pipefail
export PATH="/opt/local/bin:/opt/homebrew/bin:/usr/local/bin:$PATH"

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd -P)"
exec python3 "$SCRIPT_DIR/os_builder/build_all_isos_and_zip.py" "$@"
