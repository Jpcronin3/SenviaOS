#!/usr/bin/env bash
# Builds the SenviaOS (v1.8.x dev) debug APK from ./SenviaOS and writes it to prebuilt/SenviaOS-<ver>-dev-debug.apk.
# NEVER touches prebuilt/SenviaShell-v1.7.8-universal.apk or ./SenviaShellApp (the fallback).
# Signing: the persistent local key created by build_apk_cli.sh (~/.senvia-android-sdk/keystore/senvia-local-release.p12),
# configured as the debug signingConfig in SenviaOS/app/build.gradle.kts, so the build updates the installed app in place.
#
# Usage: ./build_senviaos_debug.sh [--install] [gradle args...]
set -eo pipefail
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd -P)"
PROJECT_DIR="$SCRIPT_DIR/SenviaOS"
DEST_DIR="$SCRIPT_DIR/prebuilt"
INSTALL=0
ROM_BUILD=0
GRADLE_EXTRA=()
for a in "$@"; do
    case "$a" in
        --install) INSTALL=1 ;;
        --rom) ROM_BUILD=1 ;;
        *) GRADLE_EXTRA+=("$a") ;;
    esac
done

# JDK 17..21 only (AGP 8.7 / Kotlin 1.9)
pick_jdk() {
    local cand
    for cand in "${JAVA_HOME:-}" \
                "/Applications/Android Studio.app/Contents/jbr/Contents/Home" \
                "/opt/local/Library/Java/JavaVirtualMachines/openjdk17/Contents/Home"; do
        [[ -n "$cand" && -x "$cand/bin/java" ]] || continue
        local ver
        ver="$("$cand/bin/java" -version 2>&1 | awk -F '"' '/version/ {print $2}' | cut -d. -f1)"
        if [[ "$ver" =~ ^[0-9]+$ ]] && (( ver >= 17 && ver <= 21 )); then
            export JAVA_HOME="$cand"
            return 0
        fi
    done
    printf 'ERROR: no JDK 17..21 found (set JAVA_HOME)\n' >&2
    exit 1
}
pick_jdk

GRADLE_BIN="$(command -v gradle || true)"
[[ -x "$HOME/.senvia-android-sdk/gradle-8.9/bin/gradle" ]] && GRADLE_BIN="$HOME/.senvia-android-sdk/gradle-8.9/bin/gradle"
[[ -x "$PROJECT_DIR/gradlew" ]] && GRADLE_BIN="$PROJECT_DIR/gradlew"
[[ -n "$GRADLE_BIN" ]] || { printf 'ERROR: gradle not found\n' >&2; exit 1; }

VERSION_NAME="$(sed -n 's/.*versionName = "\(.*\)".*/\1/p' "$PROJECT_DIR/app/build.gradle.kts" | head -n1)"
if [[ "$ROM_BUILD" -eq 1 ]]; then
    printf '[SenviaOS] Building non-debuggable ARM64 -O3 ROM APK %s with JAVA_HOME=%s\n' "$VERSION_NAME" "$JAVA_HOME"
    (cd "$PROJECT_DIR" && "$GRADLE_BIN" assembleRom -x lintVitalRom -x lintVitalAnalyzeRom --console=plain "-Dorg.gradle.java.home=$JAVA_HOME" "${GRADLE_EXTRA[@]}")
    OUT_APK="$PROJECT_DIR/app/build/outputs/apk/rom/app-rom.apk"
    DEST_APK="$DEST_DIR/rom_staging/SenviaOS-${VERSION_NAME}-arm64-rom.apk"
    mkdir -p "$DEST_DIR/rom_staging"
else
    printf '[SenviaOS] Building debug APK %s with JAVA_HOME=%s\n' "$VERSION_NAME" "$JAVA_HOME"
    (cd "$PROJECT_DIR" && "$GRADLE_BIN" assembleDebug --console=plain "-Dorg.gradle.java.home=$JAVA_HOME" "${GRADLE_EXTRA[@]}")
    OUT_APK="$PROJECT_DIR/app/build/outputs/apk/debug/app-debug.apk"
    DEST_APK="$DEST_DIR/SenviaOS-${VERSION_NAME}-debug.apk"
    mkdir -p "$DEST_DIR"
fi
cp -f "$OUT_APK" "$DEST_APK"

SDK_ROOT="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
APKSIGNER="$(find "$SDK_ROOT/build-tools" -name apksigner 2>/dev/null | sort -V | tail -n 1 || true)"
if [[ -x "$APKSIGNER" ]]; then
    "$APKSIGNER" verify --print-certs "$DEST_APK" | grep -E "certificate DN|SHA-256" | head -2 || true
fi
printf '[SenviaOS] APK ready: %s\n' "$DEST_APK"

if [[ "$INSTALL" -eq 1 ]]; then
    adb install -r -d "$DEST_APK"
fi
