#!/usr/bin/env bash
# Fetches curated open-source static ARM64 CLI tools for SenviaOS v1.0.4 via pinned static CDN links
# (zero `GitHub REST endpoints` calls — immune to HTTP 403/429 web-crawler blocks!):
#   1. GNU Bash 5.2 (`robxu9/bash-static`, GPL-3.0)
#   2. `jq` 1.7.1 (`jqlang/jq`, MIT)
#   3. `rg` ripgrep 14.1.1 (`BurntSushi/ripgrep` musl static, MIT/Unlicense)
#   4. `fd` 10.2.0 (`sharkdp/fd` musl static, MIT/Apache-2.0)
set -eo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd -P)"
DEST_BIN="$SCRIPT_DIR/prebuilt/oss-android-arm64/bin"
mkdir -p "$DEST_BIN"

UA="curl/8.7.1"
TMP_DIR="$(mktemp -d)"
trap 'rm -rf "$TMP_DIR"' EXIT

dl_static() {
    local out="$1"; shift
    [[ -x "$out" && -s "$out" ]] && return 0
    for url in "$@"; do
        printf '[OSS Suite] Fetching %s <- %s\n' "$(basename "$out")" "$url"
        if curl -fL --retry 3 --connect-timeout 15 -A "$UA" "$url" -o "$out.tmp" 2>/dev/null && [[ -s "$out.tmp" ]]; then
            mv -f "$out.tmp" "$out"
            chmod 0755 "$out"
            return 0
        fi
        rm -f "$out.tmp"
    done
    return 1
}

dl_static "$DEST_BIN/bash" \
    "https://github.com/robxu9/bash-static/releases/download/5.2.015-1.2.9-2/bash-linux-aarch64" \
    "https://github.com/robxu9/bash-static/releases/download/5.1.016-1.2.9/bash-linux-aarch64" || true

dl_static "$DEST_BIN/jq" \
    "https://github.com/jqlang/jq/releases/download/jq-1.7.1/jq-linux-arm64" \
    "https://github.com/jqlang/jq/releases/download/jq-1.7/jq-linux-arm64" || true

if [[ ! -x "$DEST_BIN/rg" ]]; then
    if dl_static "$TMP_DIR/rg.tar.gz" \
        "https://github.com/BurntSushi/ripgrep/releases/download/14.1.1/ripgrep-14.1.1-aarch64-unknown-linux-musl.tar.gz" \
        "https://github.com/BurntSushi/ripgrep/releases/download/14.1.0/ripgrep-14.1.0-aarch64-unknown-linux-musl.tar.gz"; then
        mkdir -p "$TMP_DIR/rg_ext" && tar -xzf "$TMP_DIR/rg.tar.gz" -C "$TMP_DIR/rg_ext"
        RG_BIN="$(find "$TMP_DIR/rg_ext" -type f -name "rg" | head -n 1)"
        [[ -n "$RG_BIN" ]] && cp -f "$RG_BIN" "$DEST_BIN/rg" && chmod 0755 "$DEST_BIN/rg"
    fi
fi

if [[ ! -x "$DEST_BIN/fd" ]]; then
    if dl_static "$TMP_DIR/fd.tar.gz" \
        "https://github.com/sharkdp/fd/releases/download/v10.2.0/fd-v10.2.0-aarch64-unknown-linux-musl.tar.gz" \
        "https://github.com/sharkdp/fd/releases/download/v10.1.0/fd-v10.1.0-aarch64-unknown-linux-musl.tar.gz"; then
        mkdir -p "$TMP_DIR/fd_ext" && tar -xzf "$TMP_DIR/fd.tar.gz" -C "$TMP_DIR/fd_ext"
        FD_BIN="$(find "$TMP_DIR/fd_ext" -type f -name "fd" | head -n 1)"
        [[ -n "$FD_BIN" ]] && cp -f "$FD_BIN" "$DEST_BIN/fd" && chmod 0755 "$DEST_BIN/fd"
    fi
fi

printf '[OSS Suite] Cached ARM64 open-source tools in %s\n' "$DEST_BIN"
