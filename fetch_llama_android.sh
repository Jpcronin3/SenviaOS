#!/usr/bin/env bash
# Stages Android ARM64 `llama-cli.bin` and `llama-server.bin` (plus APK `jniLibs/arm64-v8a/`):
#   1. Reuses cached `armv8-a-static` binaries if already built.
#   2. Automatically invokes `./build_llama_ndk.sh` when local Android NDK is present (prevents Cortex-A53 SIGILL!).
#   3. Resolves latest `ggml-org/llama.cpp` release tag via standard HTTP 302 Location redirect (zero REST API blocks!).
set -eo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd -P)"
DEST_DIR="$SCRIPT_DIR/prebuilt/llama-android-arm64"
JNILIBS_ARM64="$SCRIPT_DIR/SenviaOS/app/src/main/jniLibs/arm64-v8a"
LEGACY_JNILIBS_ARM64="$SCRIPT_DIR/SenviaShellApp/app/src/main/jniLibs/arm64-v8a"
mkdir -p "$DEST_DIR/bin" "$DEST_DIR/lib" "$JNILIBS_ARM64"

UA="curl/8.11.0"

if [[ -x "$DEST_DIR/bin/llama-cli.bin" && -x "$DEST_DIR/bin/llama-server.bin" && -f "$DEST_DIR/ARCH_STAMP" ]]; then
    cp -f "$DEST_DIR/bin/llama-cli.bin" "$JNILIBS_ARM64/libllama_cli.so"
    cp -f "$DEST_DIR/bin/llama-server.bin" "$JNILIBS_ARM64/libllama_server.so"
    if [[ -d "$SCRIPT_DIR/SenviaShellApp" ]]; then
        mkdir -p "$LEGACY_JNILIBS_ARM64"
        cp -f "$DEST_DIR/bin/llama-cli.bin" "$LEGACY_JNILIBS_ARM64/libllama_cli.so"
        cp -f "$DEST_DIR/bin/llama-server.bin" "$LEGACY_JNILIBS_ARM64/libllama_server.so"
    fi
    printf '  Baseline ARMv8.0 static llama-cli & llama-server already cached in %s\n' "$DEST_DIR"
    exit 0
fi

SDK_ROOT="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Library/Android/sdk}}"
[[ -d "$SDK_ROOT" ]] || SDK_ROOT="$HOME/.senvia-android-sdk"
if [[ -d "$SDK_ROOT/ndk" ]] && find "$SDK_ROOT/ndk" -maxdepth 2 -name "android.toolchain.cmake" 2>/dev/null | grep -q "cmake"; then
    printf '[llama.cpp] Local Android NDK detected — compiling SIGILL-safe ARMv8.0 static binaries...\n'
    if "$SCRIPT_DIR/build_llama_ndk.sh"; then
        exit 0
    fi
fi

LATEST_TAG="$(curl -sI -A "$UA" "https://github.com/ggml-org/llama.cpp/releases/latest" | awk -F '/tag/' '/^[Ll]ocation:/ {print $2}' | tr -d '\r\n ')"
CANDIDATE_URLS=()
if [[ -n "$LATEST_TAG" ]]; then
    CANDIDATE_URLS+=("https://github.com/ggml-org/llama.cpp/releases/download/${LATEST_TAG}/llama-${LATEST_TAG}-bin-android-arm64.tar.gz")
    CANDIDATE_URLS+=("https://github.com/ggml-org/llama.cpp/releases/download/${LATEST_TAG}/llama-${LATEST_TAG}-bin-android-arm64.zip")
fi
for tag in b12844 b12811 b12750 b5092; do
    CANDIDATE_URLS+=("https://github.com/ggml-org/llama.cpp/releases/download/${tag}/llama-${tag}-bin-android-arm64.tar.gz")
    CANDIDATE_URLS+=("https://github.com/ggml-org/llama.cpp/releases/download/${tag}/llama-${tag}-bin-android-arm64.zip")
done

TMP_DIR="$(mktemp -d)"
trap 'rm -rf "$TMP_DIR"' EXIT

CHOSEN_URL=""
ARCHIVE_FILE="$TMP_DIR/llama-android.pkg"
for u in "${CANDIDATE_URLS[@]}"; do
    printf '[llama.cpp] Trying release CDN URL: %s ...\n' "$u"
    if curl -fL --retry 2 --connect-timeout 15 -A "$UA" "$u" -o "$ARCHIVE_FILE" 2>/dev/null && [[ -s "$ARCHIVE_FILE" ]]; then
        CHOSEN_URL="$u"
        break
    fi
done

[[ -n "$CHOSEN_URL" ]] || { printf 'WARN: Prebuilt URLs unreachable. Run ./build_llama_ndk.sh.\n' >&2; exit 1; }

mkdir -p "$TMP_DIR/extracted"
if [[ "$CHOSEN_URL" == *.zip ]]; then
    unzip -q -o "$ARCHIVE_FILE" -d "$TMP_DIR/extracted"
else
    tar -xzf "$ARCHIVE_FILE" -C "$TMP_DIR/extracted"
fi

find "$TMP_DIR/extracted" -type f -name "*.so*" | while IFS= read -r so_f; do
    base_so="$(basename "$so_f")"
    cp -f "$so_f" "$DEST_DIR/lib/$base_so"
    if [[ "$base_so" == *.so ]]; then
        cp -f "$so_f" "$DEST_DIR/lib/${base_so}.0"
    fi
done

for tool in llama-cli llama-server llama-bench; do
    found_bin="$(find "$TMP_DIR/extracted" -type f -name "$tool" | head -n 1)"
    if [[ -n "$found_bin" ]]; then
        cp -f "$found_bin" "$DEST_DIR/bin/${tool}.bin"
        chmod 0755 "$DEST_DIR/bin/${tool}.bin"
    fi
done

[[ -f "$DEST_DIR/bin/llama-cli.bin" ]] || { printf 'ERROR: llama-cli missing from archive\n' >&2; exit 1; }
printf '[llama.cpp] Staged Android ARM64 binaries in %s\n' "$DEST_DIR"
