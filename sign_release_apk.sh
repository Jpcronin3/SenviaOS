#!/usr/bin/env bash
# Standalone release APK verifier & signer for SenviaOS v1.7.8 (`prebuilt/SenviaShell-v1.7.8-signed.apk`)
# Requires explicit release keystore credentials (never falls back to default/debug passwords and never logs secrets).
set -eo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd -P)"
IN_APK="${1:-$SCRIPT_DIR/prebuilt/SenviaShell-v1.7.8-universal.apk}"
OUT_APK="${2:-$SCRIPT_DIR/prebuilt/SenviaShell-v1.7.8-signed.apk}"

KEYSTORE="${SENVIA_RELEASE_STORE_FILE:-${SENVIA_KEYSTORE:-}}"
STORE_PASS="${SENVIA_RELEASE_STORE_PASSWORD:-${SENVIA_STORE_PASS:-}}"
KEY_ALIAS="${SENVIA_RELEASE_KEY_ALIAS:-${SENVIA_KEY_ALIAS:-}}"
KEY_PASS="${SENVIA_RELEASE_KEY_PASSWORD:-${SENVIA_KEY_PASS:-}}"

for props_cand in "$SCRIPT_DIR/SenviaShellApp/keystore.properties" "$SCRIPT_DIR/keystore.properties"; do
    if [[ -f "$props_cand" ]]; then
        [[ -n "$KEYSTORE" ]] || KEYSTORE="$(awk -F= '/^storeFile=/{sub(/^[^=]*=/,""); print}' "$props_cand" | tr -d '\r')"
        [[ -n "$STORE_PASS" ]] || STORE_PASS="$(awk -F= '/^storePassword=/{sub(/^[^=]*=/,""); print}' "$props_cand" | tr -d '\r')"
        [[ -n "$KEY_ALIAS" ]] || KEY_ALIAS="$(awk -F= '/^keyAlias=/{sub(/^[^=]*=/,""); print}' "$props_cand" | tr -d '\r')"
        [[ -n "$KEY_PASS" ]] || KEY_PASS="$(awk -F= '/^keyPassword=/{sub(/^[^=]*=/,""); print}' "$props_cand" | tr -d '\r')"
        if [[ -n "$KEYSTORE" && "$KEYSTORE" != /* ]]; then
            KEYSTORE="$(cd "$(dirname "$props_cand")" && pwd -P)/$KEYSTORE"
        fi
        break
    fi
done

[[ -f "$IN_APK" ]] || { printf 'ERROR: Input APK not found (%s).\n' "$IN_APK" >&2; exit 1; }
[[ -n "$KEYSTORE" && -f "$KEYSTORE" ]] || { printf 'ERROR: Missing valid release storeFile. Configure SenviaShellApp/keystore.properties or SENVIA_RELEASE_STORE_FILE.\n' >&2; exit 1; }
[[ -n "$STORE_PASS" ]] || { printf 'ERROR: Missing nonblank storePassword for release signing.\n' >&2; exit 1; }
[[ -n "$KEY_ALIAS" ]] || { printf 'ERROR: Missing nonblank keyAlias for release signing.\n' >&2; exit 1; }
[[ -n "$KEY_PASS" ]] || { printf 'ERROR: Missing nonblank keyPassword for release signing.\n' >&2; exit 1; }

SDK_ROOT="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
[[ -d "$SDK_ROOT" ]] || SDK_ROOT="$HOME/.senvia-android-sdk"
APKSIGNER="$(find "$SDK_ROOT/build-tools" -name "apksigner" 2>/dev/null | sort -V | tail -n 1)"
ZIPALIGN="$(find "$SDK_ROOT/build-tools" -name "zipalign" 2>/dev/null | sort -V | tail -n 1)"

[[ -x "$APKSIGNER" ]] || { printf 'ERROR: apksigner not found in %s/build-tools\n' "$SDK_ROOT" >&2; exit 1; }

ALIGNED_TMP="$(mktemp /tmp/senvia_aligned.XXXXXX.apk)"
KS_PASS_FILE="$(mktemp /tmp/senvia_ks.XXXXXX)"
KEY_PASS_FILE="$(mktemp /tmp/senvia_kp.XXXXXX)"
chmod 600 "$KS_PASS_FILE" "$KEY_PASS_FILE"
trap 'rm -f "$ALIGNED_TMP" "$KS_PASS_FILE" "$KEY_PASS_FILE"' EXIT

printf '%s\n' "$STORE_PASS" > "$KS_PASS_FILE"
printf '%s\n' "$KEY_PASS" > "$KEY_PASS_FILE"

if [[ -x "$ZIPALIGN" ]]; then
    "$ZIPALIGN" -f -p 4 "$IN_APK" "$ALIGNED_TMP"
else
    cp -f "$IN_APK" "$ALIGNED_TMP"
fi

"$APKSIGNER" sign --ks "$KEYSTORE" --ks-key-alias "$KEY_ALIAS"     --ks-pass "file:$KS_PASS_FILE" --key-pass "file:$KEY_PASS_FILE"     --out "$OUT_APK" "$ALIGNED_TMP"

"$APKSIGNER" verify --verbose --print-certs "$OUT_APK"
SIGNED_SHA256="$(shasum -a 256 "$OUT_APK" 2>/dev/null | awk '{print $1}' || sha256sum "$OUT_APK" 2>/dev/null | awk '{print $1}' || echo "unavailable")"
printf '%s  %s\n' "$SIGNED_SHA256" "$(basename "$OUT_APK")" > "${OUT_APK}.sha256"
printf '\nSigned release APK verified: %s (sha256=%s)\n' "$OUT_APK" "$SIGNED_SHA256"
