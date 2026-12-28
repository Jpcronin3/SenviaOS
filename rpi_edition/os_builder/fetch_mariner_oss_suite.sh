#!/bin/sh
# ==============================================================================
# SenviaOS v1.7.8 — Multi-Arch Open-Source Suite, llama.cpp, Ollama & GGUF Builder
#
# Fetches pinned static OSS tools (GNU Bash 5.2, jq 1.7.1, ripgrep 14.1.1, fd 10.2.0),
# llama.cpp (llama-server + llama-cli), Ollama, and optional starter GGUF models, then
# packs them into a standalone Mariner SquashFS layer:
#   rpi_edition/dist/modular_<target>/05_senvia_oss_ai_<target>.sfs
#
# Usage:
#   ./fetch_mariner_oss_suite.sh --poll-check --target all
#   ./fetch_mariner_oss_suite.sh --target rpi-arm64 [--with-gguf | --coder]
#   ./fetch_mariner_oss_suite.sh --target x86_64-l64-601 [--with-gguf | --coder]
#   ./fetch_mariner_oss_suite.sh --target x86-lhpup-503
# ==============================================================================
set -eu
export PATH="/opt/local/bin:/opt/homebrew/bin:/usr/local/bin:$PATH"

SCRIPT_DIR="$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)"
RPI_DIR="$(CDPATH= cd -- "$SCRIPT_DIR/.." && pwd)"
DIST_DIR="$RPI_DIR/dist"
CACHE_ROOT="$DIST_DIR/cache/oss"
UA="curl/8.11.0"

POLL_ONLY=0
WITH_GGUF=""
TARGET="rpi-arm64"

while [ $# -gt 0 ]; do
    case "$1" in
        --poll-check) POLL_ONLY=1 ;;
        --with-gguf)  WITH_GGUF="compact" ;;
        --coder)      WITH_GGUF="coder" ;;
        --target)     TARGET="${2:-rpi-arm64}"; shift ;;
        rpi-arm64|x86_64-l64-601|x86-lhpup-503|all) TARGET="$1" ;;
    esac
    shift
done

probe_url() {
    label="$1"; url="$2"
    code="$(curl -sIL --max-time 10 -A "$UA" -o /dev/null -w "%{http_code}" "$url" || echo "000")"
    if [ "$code" -ge 200 ] 2>/dev/null && [ "$code" -lt 400 ] 2>/dev/null; then
        printf "  OK   HTTP %3s  %-22s %s\n" "$code" "$label" "$url"
    else
        printf "  MISS HTTP %3s  %-22s %s\n" "$code" "$label" "$url"
    fi
}

dl_file() {
    out="$1"; url="$2"
    mkdir -p "$(dirname "$out")"
    if [ -s "$out" ]; then
        echo "  [CACHE] $(basename "$out")"
        return 0
    fi
    echo "  [FETCH] $(basename "$out") <- $url"
    curl -fL -C - --retry 3 -A "$UA" "$url" -o "$out.part" && mv -f "$out.part" "$out"
}

resolve_llama_tag() {
    tag="$(curl -fsSL --max-time 10 -A "$UA" "https://api.github.com/repos/ggml-org/llama.cpp/releases?per_page=10" 2>/dev/null \
        | grep -oE '"tag_name"[[:space:]]*:[[:space:]]*"b[0-9]+"' | head -n 1 | sed -E 's/.*"([^"]+)".*/\1/' || true)"
    [ -n "$tag" ] && echo "$tag" || echo "b13726"
}

process_target() {
    t="$1"
    LLAMA_TAG="$(resolve_llama_tag)"
    [ -n "$LLAMA_TAG" ] || LLAMA_TAG="b13726"

    case "$t" in
        rpi-arm64)
            COMP_FLAGS="-comp xz"
            BASH_URL="https://github.com/robxu9/bash-static/releases/download/5.2.015-1.2.3-2/bash-linux-aarch64"
            JQ_URL="https://github.com/jqlang/jq/releases/download/jq-1.7.1/jq-linux-arm64"
            RG_URL="https://github.com/BurntSushi/ripgrep/releases/download/14.1.1/ripgrep-14.1.1-aarch64-unknown-linux-gnu.tar.gz"
            FD_URL="https://github.com/sharkdp/fd/releases/download/v10.2.0/fd-v10.2.0-aarch64-unknown-linux-musl.tar.gz"
            OLLAMA_URL="https://github.com/ollama/ollama/releases/latest/download/ollama-linux-arm64.tar.zst"
            LLAMA_URL="https://github.com/ggml-org/llama.cpp/releases/download/${LLAMA_TAG}/llama-${LLAMA_TAG}-bin-ubuntu-arm64.tar.gz"
            ;;
        x86_64-l64-601)
            COMP_FLAGS="-comp xz"
            BASH_URL="https://github.com/robxu9/bash-static/releases/download/5.2.015-1.2.3-2/bash-linux-x86_64"
            JQ_URL="https://github.com/jqlang/jq/releases/download/jq-1.7.1/jq-linux-amd64"
            RG_URL="https://github.com/BurntSushi/ripgrep/releases/download/14.1.1/ripgrep-14.1.1-x86_64-unknown-linux-musl.tar.gz"
            FD_URL="https://github.com/sharkdp/fd/releases/download/v10.2.0/fd-v10.2.0-x86_64-unknown-linux-musl.tar.gz"
            OLLAMA_URL="https://github.com/ollama/ollama/releases/latest/download/ollama-linux-amd64.tar.zst"
            LLAMA_URL="https://github.com/ggml-org/llama.cpp/releases/download/${LLAMA_TAG}/llama-${LLAMA_TAG}-bin-ubuntu-x64.tar.gz"
            ;;
        x86-lhpup-503)
            COMP_FLAGS="-comp gzip -no-xattrs"
            BASH_URL=""
            JQ_URL="https://github.com/jqlang/jq/releases/download/jq-1.7.1/jq-linux-i386"
            RG_URL="https://github.com/BurntSushi/ripgrep/releases/download/14.1.1/ripgrep-14.1.1-i686-unknown-linux-gnu.tar.gz"
            FD_URL="https://github.com/sharkdp/fd/releases/download/v10.2.0/fd-v10.2.0-i686-unknown-linux-musl.tar.gz"
            OLLAMA_URL=""
            LLAMA_URL=""
            ;;
        *)
            echo "Unknown target: $t" >&2; exit 1 ;;
    esac

    if [ "$POLL_ONLY" = "1" ]; then
        echo "=== Polling OSS Suite + Llama.cpp ($LLAMA_TAG) + Ollama for [$t] ==="
        [ -n "$BASH_URL" ]   && probe_url "GNU Bash 5.2 static" "$BASH_URL" || echo "  INFO           GNU Bash (provided natively by LighthousePup 5.03 base SFS)"
        probe_url "jq 1.7.1 static"     "$JQ_URL"
        probe_url "ripgrep 14.1.1"      "$RG_URL"
        probe_url "fd 10.2.0"           "$FD_URL"
        [ -n "$OLLAMA_URL" ] && probe_url "Ollama (latest zst)" "$OLLAMA_URL" || echo "  INFO           Ollama (32-bit x86 unsupported; use llama.cpp C++ source build)"
        [ -n "$LLAMA_URL" ]  && probe_url "llama.cpp ($LLAMA_TAG)" "$LLAMA_URL" || echo "  INFO           llama.cpp (32-bit x86: use senvia-ai-ctl build-llama-from-source)"
        probe_url "Qwen2.5-0.5B GGUF"   "https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF/resolve/main/qwen2.5-0.5b-instruct-q4_k_m.gguf?download=true"
        return 0
    fi

    TCACHE="$CACHE_ROOT/$t"
    STAGE="$DIST_DIR/stage_oss_${t}"
    rm -rf "$STAGE"
    mkdir -p "$STAGE/usr/local/senvia-os/oss/bin" "$STAGE/usr/local/senvia-os/oss/lib" "$STAGE/usr/local/senvia-os/models" "$STAGE/usr/local/bin"

    if [ -n "$BASH_URL" ]; then
        dl_file "$TCACHE/bash" "$BASH_URL" && cp "$TCACHE/bash" "$STAGE/usr/local/senvia-os/oss/bin/bash" && chmod 755 "$STAGE/usr/local/senvia-os/oss/bin/bash" || true
    fi
    dl_file "$TCACHE/jq" "$JQ_URL" && cp "$TCACHE/jq" "$STAGE/usr/local/senvia-os/oss/bin/jq" && chmod 755 "$STAGE/usr/local/senvia-os/oss/bin/jq" || true

    if dl_file "$TCACHE/rg.tar.gz" "$RG_URL"; then
        mkdir -p "$TCACHE/rg_ext" && tar -xzf "$TCACHE/rg.tar.gz" -C "$TCACHE/rg_ext"
        RG_B="$(find "$TCACHE/rg_ext" -type f -name rg | head -n 1)"
        [ -n "$RG_B" ] && cp "$RG_B" "$STAGE/usr/local/senvia-os/oss/bin/rg" && chmod 755 "$STAGE/usr/local/senvia-os/oss/bin/rg"
    fi
    if dl_file "$TCACHE/fd.tar.gz" "$FD_URL"; then
        mkdir -p "$TCACHE/fd_ext" && tar -xzf "$TCACHE/fd.tar.gz" -C "$TCACHE/fd_ext"
        FD_B="$(find "$TCACHE/fd_ext" -type f -name fd | head -n 1)"
        [ -n "$FD_B" ] && cp "$FD_B" "$STAGE/usr/local/senvia-os/oss/bin/fd" && chmod 755 "$STAGE/usr/local/senvia-os/oss/bin/fd"
    fi

    if [ -n "$OLLAMA_URL" ] && dl_file "$TCACHE/ollama.tar.zst" "$OLLAMA_URL"; then
        mkdir -p "$TCACHE/ollama_ext"
        if command -v zstd >/dev/null 2>&1; then
            zstd -dc "$TCACHE/ollama.tar.zst" | tar -xf - -C "$TCACHE/ollama_ext"
        elif command -v bsdtar >/dev/null 2>&1; then
            bsdtar -xf "$TCACHE/ollama.tar.zst" -C "$TCACHE/ollama_ext"
        else
            tar --zstd -xf "$TCACHE/ollama.tar.zst" -C "$TCACHE/ollama_ext"
        fi
        OL_B="$(find "$TCACHE/ollama_ext" -type f -name ollama | head -n 1)"
        [ -n "$OL_B" ] && cp "$OL_B" "$STAGE/usr/local/senvia-os/oss/bin/ollama" && chmod 755 "$STAGE/usr/local/senvia-os/oss/bin/ollama"
    fi
    if [ -n "$LLAMA_URL" ] && dl_file "$TCACHE/llama.tar.gz" "$LLAMA_URL"; then
        mkdir -p "$TCACHE/llama_ext" && tar -xzf "$TCACHE/llama.tar.gz" -C "$TCACHE/llama_ext"
        for lb in llama-server llama-cli llama-bench; do
            LB_P="$(find "$TCACHE/llama_ext" -type f -name "$lb" | head -n 1)"
            [ -n "$LB_P" ] && cp "$LB_P" "$STAGE/usr/local/senvia-os/oss/bin/$lb" && chmod 755 "$STAGE/usr/local/senvia-os/oss/bin/$lb"
        done
        find "$TCACHE/llama_ext" -type f -name "*.so*" -exec cp {} "$STAGE/usr/local/senvia-os/oss/lib/" \; 2>/dev/null || true
    fi

    if [ "$WITH_GGUF" = "compact" ]; then
        dl_file "$CACHE_ROOT/qwen2.5-0.5b-instruct-q4_k_m.gguf" "https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF/resolve/main/qwen2.5-0.5b-instruct-q4_k_m.gguf?download=true"
        cp "$CACHE_ROOT/qwen2.5-0.5b-instruct-q4_k_m.gguf" "$STAGE/usr/local/senvia-os/models/"
    elif [ "$WITH_GGUF" = "coder" ]; then
        dl_file "$CACHE_ROOT/qwen2.5-coder-1.5b-instruct-q4_k_m.gguf" "https://huggingface.co/Qwen/Qwen2.5-Coder-1.5B-Instruct-GGUF/resolve/main/qwen2.5-coder-1.5b-instruct-q4_k_m.gguf?download=true"
        cp "$CACHE_ROOT/qwen2.5-coder-1.5b-instruct-q4_k_m.gguf" "$STAGE/usr/local/senvia-os/models/"
    fi

    for tool in bash jq rg fd ollama llama-server llama-cli; do
        if [ -x "$STAGE/usr/local/senvia-os/oss/bin/$tool" ]; then
            ln -sf "/usr/local/senvia-os/oss/bin/$tool" "$STAGE/usr/local/bin/$tool"
        fi
    done

    MOD_DIR="$DIST_DIR/modular_${t}"
    mkdir -p "$MOD_DIR"
    OUT_SFS="$MOD_DIR/05_senvia_oss_ai_${t}.sfs"
    if command -v mksquashfs >/dev/null 2>&1; then
        # shellcheck disable=SC2086
        mksquashfs "$STAGE" "$OUT_SFS" $COMP_FLAGS -noappend -quiet
        echo "[OK]   Built OSS + Llama + Ollama Mariner layer -> $OUT_SFS ($(du -h "$OUT_SFS" | awk '{print $1}'))"
    fi
}

if [ "$TARGET" = "all" ]; then
    process_target "rpi-arm64"
    process_target "x86_64-l64-601"
    process_target "x86-lhpup-503"
else
    process_target "$TARGET"
fi
