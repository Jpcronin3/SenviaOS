#!/usr/bin/env bash
# Downloads a starter `.gguf` model into `prebuilt/models/` via static Hugging Face CDN links:
#   ./fetch_starter_gguf.sh          -> Qwen2.5-0.5B-Instruct Q4_K_M (~398 MB, ultra-fast ambient daemon)
#   ./fetch_starter_gguf.sh --coder  -> Qwen2.5-Coder-1.5B-Instruct Q4_K_M (~986 MB, best set-theoretic Sound-to-Prompt reasoner)
set -eo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd -P)"
DEST_DIR="$SCRIPT_DIR/prebuilt/models"
mkdir -p "$DEST_DIR"

MODE="compact"
for arg in "$@"; do
    case "$arg" in
        --coder|--1.5b) MODE="coder" ;;
    esac
done

if [[ "$MODE" == "coder" ]]; then
    OUT="$DEST_DIR/qwen2.5-coder-1.5b-instruct-q4_k_m.gguf"
    URLS=(
        "https://huggingface.co/Qwen/Qwen2.5-Coder-1.5B-Instruct-GGUF/resolve/main/qwen2.5-coder-1.5b-instruct-q4_k_m.gguf?download=true"
    )
else
    OUT="$DEST_DIR/qwen2.5-0.5b-instruct-q4_k_m.gguf"
    URLS=(
        "https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF/resolve/main/qwen2.5-0.5b-instruct-q4_k_m.gguf?download=true"
        "https://huggingface.co/TheBloke/TinyLlama-1.1B-Chat-v1.0-GGUF/resolve/main/tinyllama-1.1b-chat-v1.0.Q4_K_M.gguf?download=true"
    )
fi

if [[ -f "$OUT" && -s "$OUT" ]]; then
    printf '  GGUF already cached: %s\n' "$OUT"
    exit 0
fi

for u in "${URLS[@]}"; do
    printf '[GGUF] Downloading %s (%s)...\n' "$(basename "$OUT")" "$u"
    if curl -fL --retry 3 -A "curl/8.7.1" "$u" -o "$OUT.part"; then
        mv -f "$OUT.part" "$OUT"
        printf '[GGUF] Saved %s\n' "$OUT"
        exit 0
    fi
    rm -f "$OUT.part"
done

printf 'ERROR: Could not download GGUF model.\n' >&2
exit 1
