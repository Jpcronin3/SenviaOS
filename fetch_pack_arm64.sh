#!/usr/bin/env bash
set -eo pipefail
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd -P)"
DEST="$SCRIPT_DIR/prebuilt/pack-arm64"
mkdir -p "$DEST/bin" "$DEST/config"

CURL_PINNED_URL="${CURL_URL:-https://github.com/moparisthebest/static-curl/releases/download/v8.11.0/curl-aarch64}"
CURL_STUNNEL_URL="${CURL_STUNNEL_URL:-https://github.com/stunnel/static-curl/releases/download/8.23.0-1/curl-linux-aarch64-musl-8.23.0-1.tar.xz}"
CACERT_URL="${CACERT_URL:-https://curl.se/ca/cacert-2026-07-16.pem}"
OLLAMA_VER="${OLLAMA_VER:-v0.5.13}"
OLLAMA_URL="${OLLAMA_URL:-https://github.com/ollama/ollama/releases/download/${OLLAMA_VER}/ollama-linux-arm64.tgz}"

if [[ "${1:-}" == "--verify-only" ]]; then
    for f in "$DEST/bin/curl.bin" "$DEST/bin/wget.bin" "$DEST/bin/ollama.bin" "$DEST/config/cacert.pem"; do
        [[ -s "$f" ]] && printf '  [CACHED] %s\n' "$f" || printf '  [ON-DEVICE/APK] %s\n' "$f"
    done
    exit 0
fi

command -v curl >/dev/null 2>&1 || { printf 'ERROR: host curl is required\n' >&2; exit 1; }

if [[ ! -s "$DEST/config/cacert.pem" ]]; then
    curl -fL --retry 3 "$CACERT_URL" -o "$DEST/config/cacert.pem.part" || curl -fL --retry 3 "https://curl.se/ca/cacert.pem" -o "$DEST/config/cacert.pem.part"
    mv "$DEST/config/cacert.pem.part" "$DEST/config/cacert.pem"
fi

if [[ ! -s "$DEST/bin/curl.bin" ]]; then
    if curl -fL --retry 3 "$CURL_PINNED_URL" -o "$DEST/bin/curl.bin.part"; then
        chmod 0755 "$DEST/bin/curl.bin.part"
        mv "$DEST/bin/curl.bin.part" "$DEST/bin/curl.bin"
    else
        TMP_XZ="$(mktemp /tmp/curl_stunnel.XXXXXX.tar.xz)"
        TMP_D="$(mktemp -d /tmp/curl_ext.XXXXXX)"
        if curl -fL --retry 3 "$CURL_STUNNEL_URL" -o "$TMP_XZ" && tar -xJf "$TMP_XZ" -C "$TMP_D"; then
            FC="$(find "$TMP_D" -type f -name "curl" | head -n 1)"
            [[ -n "$FC" ]] && cp -f "$FC" "$DEST/bin/curl.bin" && chmod 0755 "$DEST/bin/curl.bin"
        fi
        rm -rf "$TMP_XZ" "$TMP_D"
    fi
fi

if [[ ! -s "$DEST/bin/ollama.bin" ]]; then
    TMP_TGZ="$(mktemp /tmp/ollama_arm64.XXXXXX.tgz)"
    TMP_DIR="$(mktemp -d /tmp/ollama_ext.XXXXXX)"
    trap 'rm -rf "$TMP_TGZ" "$TMP_DIR"' EXIT
    curl -fL --retry 3 "$OLLAMA_URL" -o "$TMP_TGZ"
    tar -xzf "$TMP_TGZ" -C "$TMP_DIR"
    OL_BIN="$(find "$TMP_DIR" -type f -name "ollama" | head -n 1)"
    [[ -n "$OL_BIN" ]] && cp -f "$OL_BIN" "$DEST/bin/ollama.bin" && chmod 0755 "$DEST/bin/ollama.bin"
fi
printf 'Staged ARM64 pack in %s\n' "$DEST"
