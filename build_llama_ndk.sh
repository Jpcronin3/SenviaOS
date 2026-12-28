#!/usr/bin/env bash
# build_llama_ndk.sh — Compiles 100% static, baseline ARMv8.0-A (`-march=armv8-a`)
# `llama-cli` and `llama-server` using Android NDK 27 + CMake 3.22.1, AND stages them into:
#   1) `$HOME/.senvia-android-sdk/llama-armv80-cache/` (persistent host cache across builds)
#   2) `SenviaShellApp/app/src/main/jniLibs/arm64-v8a/{libllama_server.so,libllama_cli.so}`
#      (`useLegacyPackaging = true` -> Android extracts directly to `applicationInfo.nativeLibraryDir`
#       with SELinux `apk_data_file` execute permissions on both rooted and unrooted Android 9..16!)
#   3) `prebuilt/llama-android-arm64/bin/{llama-server.bin,llama-cli.bin}` (for Magisk `/data/local/senvia/bin/`)
set -eo pipefail

WITH_WHISPER=0
FORCE_REBUILD=0
for arg in "$@"; do
    case "$arg" in
        --with-whisper) WITH_WHISPER=1 ;;
        --rebuild|--force) FORCE_REBUILD=1 ;;
    esac
done

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd -P)"
DEST_DIR="$SCRIPT_DIR/prebuilt/llama-android-arm64"
JNILIBS_ARM64="$SCRIPT_DIR/SenviaShellApp/app/src/main/jniLibs/arm64-v8a"
OSS_BIN="$SCRIPT_DIR/prebuilt/oss-android-arm64/bin"
HOST_CACHE="$HOME/.senvia-android-sdk/llama-armv80-cache"
mkdir -p "$DEST_DIR/bin" "$DEST_DIR/lib" "$JNILIBS_ARM64" "$OSS_BIN" "$HOST_CACHE"

stage_into_kit() {
    local cli_src="$1"
    local srv_src="$2"
    cp -f "$cli_src" "$DEST_DIR/bin/llama-cli.bin"
    cp -f "$srv_src" "$DEST_DIR/bin/llama-server.bin"
    cp -f "$cli_src" "$JNILIBS_ARM64/libllama_cli.so"
    cp -f "$srv_src" "$JNILIBS_ARM64/libllama_server.so"
    chmod 0755 "$DEST_DIR/bin/llama-cli.bin" "$DEST_DIR/bin/llama-server.bin" \
               "$JNILIBS_ARM64/libllama_cli.so" "$JNILIBS_ARM64/libllama_server.so"
    printf 'armv8-a-static-16k-v147\n' > "$DEST_DIR/ARCH_STAMP"
}

if [[ "$FORCE_REBUILD" -eq 0 && -s "$HOST_CACHE/llama-cli.bin" && -s "$HOST_CACHE/llama-server.bin" ]]; then
    stage_into_kit "$HOST_CACHE/llama-cli.bin" "$HOST_CACHE/llama-server.bin"
    printf '[NDK armv8-a] Reused cached static ARMv8.0 llama-server & llama-cli -> staged into jniLibs/arm64-v8a/\n'
    exit 0
fi

UA="curl/8.11.0"

SDK_ROOT="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Library/Android/sdk}}"
[[ -d "$SDK_ROOT" ]] || SDK_ROOT="$HOME/.senvia-android-sdk"
[[ -d "$SDK_ROOT" ]] || { printf 'ERROR: Android SDK not found at %s (run ./build_apk_cli.sh first).\n' "$SDK_ROOT" >&2; exit 1; }

NDK_DIR="$(find "$SDK_ROOT/ndk" -maxdepth 1 -mindepth 1 -type d 2>/dev/null | sort -V | tail -n 1)"
CMAKE_BIN="$(find "$SDK_ROOT/cmake" -type f -name cmake 2>/dev/null | sort -V | tail -n 1)"
NINJA_BIN="$(find "$SDK_ROOT/cmake" -type f -name ninja 2>/dev/null | sort -V | tail -n 1)"
STRIP_BIN="$(find "$NDK_DIR/toolchains/llvm/prebuilt" -type f -name llvm-strip 2>/dev/null | head -n 1)"

[[ -d "$NDK_DIR" && -f "$NDK_DIR/build/cmake/android.toolchain.cmake" ]] || {
    printf 'ERROR: Android NDK toolchain not found under %s/ndk\n' "$SDK_ROOT" >&2
    exit 1
}
[[ -x "$CMAKE_BIN" ]] || CMAKE_BIN="$(command -v cmake || true)"
[[ -x "$CMAKE_BIN" ]] || { printf 'ERROR: cmake not found in SDK or PATH\n' >&2; exit 1; }

GEN_ARGS=()
if [[ -x "$NINJA_BIN" ]]; then
    GEN_ARGS=(-G Ninja "-DCMAKE_MAKE_PROGRAM=$NINJA_BIN")
fi
JOBS="$(sysctl -n hw.ncpu 2>/dev/null || nproc 2>/dev/null || echo 4)"

fetch_repo_source() {
    local org_repo="$1"
    local ref="$2"
    local target_dir="$3"
    if [[ -f "$target_dir/CMakeLists.txt" ]]; then
        return 0
    fi
    rm -rf "$target_dir"
    mkdir -p "$target_dir"
    local tarball="${target_dir}.tar.gz"
    for u in \
        "https://codeload.github.com/${org_repo}/tar.gz/refs/tags/${ref}" \
        "https://codeload.github.com/${org_repo}/tar.gz/refs/heads/master" \
        "https://github.com/${org_repo}/archive/refs/heads/master.tar.gz"; do
        printf '[NDK armv8-a] Fetching llama.cpp source (%s)...\n' "$u"
        if curl -fL --retry 2 --connect-timeout 15 -A "$UA" "$u" -o "$tarball" 2>/dev/null && [[ -s "$tarball" ]]; then
            if tar -xzf "$tarball" --strip-components=1 -C "$target_dir" 2>/dev/null && [[ -f "$target_dir/CMakeLists.txt" ]]; then
                rm -f "$tarball"
                return 0
            fi
        fi
    done
    rm -f "$tarball"
    if command -v git >/dev/null 2>&1; then
        rm -rf "$target_dir"
        git clone --depth 1 "https://github.com/${org_repo}.git" "$target_dir"
        [[ -f "$target_dir/CMakeLists.txt" ]] && return 0
    fi
    return 1
}

BUILD_WORK="${TMPDIR:-/tmp}/senvia_llama_armv80_v114"
mkdir -p "$BUILD_WORK"
fetch_repo_source "ggml-org/llama.cpp" "b12844" "$BUILD_WORK/src" || {
    printf 'ERROR: Could not fetch ggml-org/llama.cpp source.\n' >&2
    exit 1
}

printf '[NDK armv8-a] Configuring baseline ARMv8.0-A static llama.cpp (Cortex-A53 safe, OpenSSL-free)...\n'
rm -rf "$BUILD_WORK/build"
"$CMAKE_BIN" -S "$BUILD_WORK/src" -B "$BUILD_WORK/build" \
    "${GEN_ARGS[@]}" \
    -DCMAKE_BUILD_TYPE=Release \
    -DCMAKE_TOOLCHAIN_FILE="$NDK_DIR/build/cmake/android.toolchain.cmake" \
    -DANDROID_ABI=arm64-v8a \
    -DANDROID_PLATFORM=android-28 \
    -DBUILD_SHARED_LIBS=OFF \
    -DGGML_NATIVE=OFF \
    -DGGML_OPENMP=OFF \
    -DGGML_LLAMAFILE=OFF \
    -DGGML_CPU_KLEIDIAI=OFF \
    -DLLAMA_OPENSSL=OFF \
    -DLLAMA_CURL=OFF \
    -DLLAMA_BUILD_TESTS=OFF \
    -DLLAMA_BUILD_TOOLS=ON \
    -DLLAMA_BUILD_EXAMPLES=ON \
    -DLLAMA_BUILD_SERVER=ON \
        -DCMAKE_EXE_LINKER_FLAGS="-Wl,-z,max-page-size=16384" \
        -DCMAKE_SHARED_LINKER_FLAGS="-Wl,-z,max-page-size=16384" \
    -DCMAKE_C_FLAGS="-march=armv8-a -O3 -DNDEBUG" \
    -DCMAKE_CXX_FLAGS="-march=armv8-a -O3 -DNDEBUG"

printf '[NDK armv8-a] Compiling static llama-cli & llama-server (%s parallel jobs)...\n' "$JOBS"
"$CMAKE_BIN" --build "$BUILD_WORK/build" --config Release -j "$JOBS" --target llama-cli llama-server

CLI_OUT="$(find "$BUILD_WORK/build" -type f -name "llama-cli" | head -n 1)"
SRV_OUT="$(find "$BUILD_WORK/build" -type f -name "llama-server" | head -n 1)"
[[ -f "$CLI_OUT" && -f "$SRV_OUT" ]] || { printf 'ERROR: Compiled llama binaries missing\n' >&2; exit 1; }

if [[ -x "$STRIP_BIN" ]]; then
    "$STRIP_BIN" "$CLI_OUT" "$SRV_OUT" 2>/dev/null || true
fi

cp -f "$CLI_OUT" "$HOST_CACHE/llama-cli.bin"
cp -f "$SRV_OUT" "$HOST_CACHE/llama-server.bin"
stage_into_kit "$CLI_OUT" "$SRV_OUT"

printf '[NDK armv8-a] Staged SIGILL-proof static engine into:\n'
printf '  • %s/libllama_server.so & libllama_cli.so (bundled inside APK!)\n' "$JNILIBS_ARM64"
printf '  • %s/bin/llama-server.bin & llama-cli.bin\n' "$DEST_DIR"

if [[ "$WITH_WHISPER" -eq 1 ]]; then
    W_WORK="${TMPDIR:-/tmp}/senvia_whisper_armv80"
    mkdir -p "$W_WORK"
    if fetch_repo_source "ggml-org/whisper.cpp" "v1.7.2" "$W_WORK/src"; then
        "$CMAKE_BIN" -S "$W_WORK/src" -B "$W_WORK/build" \
            "${GEN_ARGS[@]}" \
            -DCMAKE_BUILD_TYPE=Release \
            -DCMAKE_TOOLCHAIN_FILE="$NDK_DIR/build/cmake/android.toolchain.cmake" \
            -DANDROID_ABI=arm64-v8a \
            -DANDROID_PLATFORM=android-28 \
            -DBUILD_SHARED_LIBS=OFF \
            -DGGML_NATIVE=OFF \
            -DGGML_OPENMP=OFF \
            -DWHISPER_BUILD_TESTS=OFF \
            -DWHISPER_BUILD_EXAMPLES=ON \
            -DCMAKE_C_FLAGS="-march=armv8-a -O3 -DNDEBUG" \
            -DCMAKE_CXX_FLAGS="-march=armv8-a -O3 -DNDEBUG"
        "$CMAKE_BIN" --build "$W_WORK/build" --config Release -j "$JOBS" --target whisper-cli || true
        W_OUT="$(find "$W_WORK/build" -type f -name "whisper-cli" | head -n 1)"
        if [[ -f "$W_OUT" ]]; then
            [[ -x "$STRIP_BIN" ]] && "$STRIP_BIN" "$W_OUT" 2>/dev/null || true
            cp -f "$W_OUT" "$OSS_BIN/whisper-cli"
            chmod 0755 "$OSS_BIN/whisper-cli"
            printf '[NDK armv8-a] Staged static whisper-cli in %s/whisper-cli\n' "$OSS_BIN"
        fi
    fi
fi
