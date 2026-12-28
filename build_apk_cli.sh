#!/usr/bin/env bash
# Zero-Android-Studio CLI APK builder for macOS or Ubuntu/WSL2 (v1.7.4)
# Automatically handles:
#   - JDK 17..21 selection (bypasses incompatible Java 22+/25+ or <17; auto-fetches portable Temurin 17 if needed)
#   - Existing macOS `$HOME/Library/Android/sdk` reuse + `SenviaShellApp/local.properties` generation
#   - APFS / UTC ZIP extraction timestamp clamping (`touch -c -m -a`) so Ninja never loops on `build.ninja`
#   - Automatic NDK ARMv8.0 `llama-server` + `llama-cli` compilation & APK `jniLibs/arm64-v8a/` embedding
#     (pass `--skip-llama-ndk` only if you want a lightweight UI-only build without bundled LLM engine)
set -eo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd -P)"
GRADLE_VER="8.9"
SKIP_LLAMA_NDK=0
BUILD_VARIANT="release"

REQUIRE_EXPLICIT_KEYSTORE=0
RUN_CI_GATE=0
RUN_HIL_VALIDATE=0
for arg in "$@"; do
    case "$arg" in
        --skip-llama-ndk|--fast) SKIP_LLAMA_NDK=1 ;;
        --debug) BUILD_VARIANT="debug" ;;
        --release) BUILD_VARIANT="release" ;;
        --require-keystore) REQUIRE_EXPLICIT_KEYSTORE=1 ;;
        --ci-gate) RUN_CI_GATE=1; REQUIRE_EXPLICIT_KEYSTORE=1 ;;
        --hil-validate) RUN_HIL_VALIDATE=1 ;;
    esac
done

run_phase5_ci_and_hil_gate() {
    printf '[CI-Gate 1/3] Running Kotlin 10-pass compiler audit...\n'
    python3 -I "$SCRIPT_DIR/tools/kotlin_compiler_audit.py"
    printf '[CI-Gate 2/3] Compiling & executing Raspberry Pi C11 Hardware-in-the-Loop (HIL) PID telemetry test...\n'
    local hil_bin
    hil_bin="$(mktemp /tmp/senvia_rpi_hil.XXXXXX)"
    trap 'rm -f "$hil_bin"' RETURN
    cc -std=c11 -O2 -Wall -Wextra -Werror "$SCRIPT_DIR/rpi_edition/src/senvia_rpi_motor_pid.c" -lm -o "$hil_bin"
    "$hil_bin" --self-test
    "$hil_bin" --hil-test
    if [[ "$RUN_CI_GATE" -eq 1 ]]; then
        printf '[CI-Gate 3/3] Running full verify_local.sh suite...\n'
        (cd "$SCRIPT_DIR" && bash ./verify_local.sh)
    fi
}

if [[ "$RUN_CI_GATE" -eq 1 || "$RUN_HIL_VALIDATE" -eq 1 ]]; then
    run_phase5_ci_and_hil_gate
fi

OS_UNAME="$(uname -s)"
case "$OS_UNAME" in
    Darwin)
        CMDLINE_OS="mac"
        if [[ -z "${ANDROID_HOME:-}" && -d "$HOME/Library/Android/sdk" ]]; then
            SDK_ROOT="$HOME/Library/Android/sdk"
        else
            SDK_ROOT="${ANDROID_HOME:-$HOME/.senvia-android-sdk}"
        fi
        ;;
    Linux)
        CMDLINE_OS="linux"
        SDK_ROOT="${ANDROID_HOME:-$HOME/.senvia-android-sdk}"
        ;;
    *)
        printf 'ERROR: Unsupported host OS %s\n' "$OS_UNAME" >&2
        exit 1
        ;;
esac

TOOLCHAIN_CACHE="$HOME/.senvia-android-sdk"
mkdir -p "$SDK_ROOT" "$TOOLCHAIN_CACHE"

select_compatible_jdk() {
    if [[ -n "${JAVA_HOME:-}" && -x "$JAVA_HOME/bin/java" ]]; then
        local ver
        ver="$("$JAVA_HOME/bin/java" -version 2>&1 | awk -F '"' '/version/ {print $2}' | cut -d. -f1)"
        if [[ "$ver" =~ ^[0-9]+$ ]] && (( ver >= 17 && ver <= 21 )); then
            return 0
        fi
    fi

    if [[ "$OS_UNAME" == "Darwin" && -x /usr/libexec/java_home ]]; then
        local mac_jdk=""
        mac_jdk="$(/usr/libexec/java_home -v 17 2>/dev/null || /usr/libexec/java_home -v 21 2>/dev/null || true)"
        if [[ -n "$mac_jdk" && -x "$mac_jdk/bin/java" ]]; then
            export JAVA_HOME="$mac_jdk"
            return 0
        fi
    fi

    if command -v java >/dev/null 2>&1; then
        local sys_ver
        sys_ver="$(java -version 2>&1 | awk -F '"' '/version/ {print $2}' | cut -d. -f1)"
        if [[ "$sys_ver" =~ ^[0-9]+$ ]] && (( sys_ver >= 17 && sys_ver <= 21 )); then
            return 0
        fi
    fi

    local jdk_dir="$TOOLCHAIN_CACHE/jdk17"
    local mac_home="$jdk_dir/Contents/Home"
    if [[ "$OS_UNAME" == "Darwin" && -x "$mac_home/bin/java" ]]; then
        export JAVA_HOME="$mac_home"
        return 0
    elif [[ "$OS_UNAME" == "Linux" && -x "$jdk_dir/bin/java" ]]; then
        export JAVA_HOME="$jdk_dir"
        return 0
    fi

    printf '[JDK] Active Java is incompatible with Gradle 8.9; fetching portable Temurin 17...\n'
    mkdir -p "$jdk_dir"
    local arch_tag="x64"
    [[ "$(uname -m)" == "arm64" || "$(uname -m)" == "aarch64" ]] && arch_tag="aarch64"
    local os_tag="linux"
    [[ "$OS_UNAME" == "Darwin" ]] && os_tag="mac"
    local tarball="$TOOLCHAIN_CACHE/temurin17.tar.gz"
    curl -fL "https://api.adoptium.net/v3/binary/latest/17/ga/${os_tag}/${arch_tag}/jdk/hotspot/normal/eclipse" -o "$tarball"
    rm -rf "${jdk_dir:?}"/*
    tar -xzf "$tarball" -C "$jdk_dir" --strip-components=1
    rm -f "$tarball"
    if [[ "$OS_UNAME" == "Darwin" ]]; then
        xattr -dr com.apple.quarantine "$jdk_dir" 2>/dev/null || true
        export JAVA_HOME="$mac_home"
    else
        export JAVA_HOME="$jdk_dir"
    fi
}

select_compatible_jdk
if [[ -n "${JAVA_HOME:-}" ]]; then
    export PATH="$JAVA_HOME/bin:$PATH"
fi

printf '[1/6] Normalizing source file timestamps for CMake/Ninja...\n'
find "$SCRIPT_DIR" -exec touch -c -m -a {} + 2>/dev/null || true

TOOLS_BIN=""
for cand in \
    "$SDK_ROOT/cmdline-tools/latest/bin/sdkmanager" \
    "$SDK_ROOT/cmdline-tools/bin/sdkmanager" \
    "$TOOLCHAIN_CACHE/cmdline-tools/latest/bin/sdkmanager"; do
    if [[ -x "$cand" ]]; then
        TOOLS_BIN="$cand"
        break
    fi
done

if [[ -z "$TOOLS_BIN" ]]; then
    printf '[2/6] Downloading Google Android commandlinetools (%s)...\n' "$CMDLINE_OS"
    TMP_ZIP="$TOOLCHAIN_CACHE/cmdtools.zip"
    DEST_TOOLS="$SDK_ROOT/cmdline-tools/latest"
    curl -fL "https://dl.google.com/android/repository/commandlinetools-${CMDLINE_OS}-11076708_latest.zip" -o "$TMP_ZIP"
    mkdir -p "$SDK_ROOT/cmdline-tools"
    unzip -q -o "$TMP_ZIP" -d "$SDK_ROOT/cmdline-tools"
    rm -rf "$DEST_TOOLS" "$TMP_ZIP"
    mv "$SDK_ROOT/cmdline-tools/cmdline-tools" "$DEST_TOOLS"
    if [[ "$OS_UNAME" == "Darwin" ]]; then
        xattr -dr com.apple.quarantine "$DEST_TOOLS" 2>/dev/null || true
    fi
    TOOLS_BIN="$DEST_TOOLS/bin/sdkmanager"
fi

printf '[3/6] Verifying Android 15/16 Platforms (API 35/36) + NDK 27 (16KB page-ready) + CMake 3.22.1 in %s...\n' "$SDK_ROOT"
yes | "$TOOLS_BIN" --sdk_root="$SDK_ROOT" --licenses >/dev/null 2>&1 || true
"$TOOLS_BIN" --sdk_root="$SDK_ROOT" \
    "platform-tools" \
    "platforms;android-35" \
    "build-tools;35.0.0" \
    "ndk;27.0.12077973" \
    "cmake;3.22.1" || "$TOOLS_BIN" --sdk_root="$SDK_ROOT" \
    "platform-tools" \
    "platforms;android-34" \
    "build-tools;34.0.0" \
    "ndk;27.0.12077973" \
    "cmake;3.22.1"
# Opportunistically install Android 16 (API 36) SDK platform when available on Google's repository
"$TOOLS_BIN" --sdk_root="$SDK_ROOT" "platforms;android-36" "build-tools;36.0.0" >/dev/null 2>&1 || true

export ANDROID_HOME="$SDK_ROOT"
export ANDROID_SDK_ROOT="$SDK_ROOT"
ESCAPED_SDK="${SDK_ROOT//\\/\\\\}"
printf 'sdk.dir=%s\n' "$ESCAPED_SDK" > "$SCRIPT_DIR/SenviaShellApp/local.properties"

if [[ "$SKIP_LLAMA_NDK" -eq 0 ]]; then
    printf '[4/6] Provisioning NDK ARMv8.0 static llama-server & llama-cli into APK jniLibs...\n'
    if ! "$SCRIPT_DIR/build_llama_ndk.sh"; then
        printf 'WARN: NDK llama.cpp compile skipped (network/source unavailable); APK will use on-device provisioner.\n' >&2
    fi
else
    printf '[4/6] Skipping NDK llama.cpp build (--skip-llama-ndk).\n'
fi

GRADLE_BIN="$TOOLCHAIN_CACHE/gradle-${GRADLE_VER}/bin/gradle"
if [[ ! -x "$GRADLE_BIN" ]]; then
    printf '[5/6] Downloading standalone Gradle %s...\n' "$GRADLE_VER"
    G_ZIP="$TOOLCHAIN_CACHE/gradle.zip"
    curl -fL "https://services.gradle.org/distributions/gradle-${GRADLE_VER}-bin.zip" -o "$G_ZIP"
    unzip -q -o "$G_ZIP" -d "$TOOLCHAIN_CACHE"
    rm -f "$G_ZIP"
fi

ensure_auto_local_keystore_if_missing() {
    local has_props=0
    for kp in \
        "$SCRIPT_DIR/SenviaShellApp/keystore.properties" \
        "$SCRIPT_DIR/keystore.properties" \
        "$SCRIPT_DIR/SenviaShellApp/keystone.properties" \
        "$SCRIPT_DIR/keystone.properties"; do
        if [[ -f "$kp" ]]; then
            has_props=1
            break
        fi
    done
    if [[ "$has_props" -eq 1 || -n "${SENVIA_RELEASE_STORE_FILE:-}" ]]; then
        return 0
    fi
    if [[ "$REQUIRE_EXPLICIT_KEYSTORE" -eq 1 ]]; then
        printf 'ERROR: --require-keystore set and no keystore.properties / SENVIA_RELEASE_STORE_FILE found.\n' >&2
        exit 1
    fi

    local ks_dir="$TOOLCHAIN_CACHE/keystore"
    local ks_file="$ks_dir/senvia-local-release.p12"
    local ks_pass="senviaos-local-key"
    local ks_alias="senvia-local"
    mkdir -p "$ks_dir"

    local keytool_bin="keytool"
    if [[ -n "${JAVA_HOME:-}" && -x "$JAVA_HOME/bin/keytool" ]]; then
        keytool_bin="$JAVA_HOME/bin/keytool"
    fi

    if [[ ! -f "$ks_file" ]]; then
        printf '[Signing] No keystore.properties found — generating persistent local signing key at %s...\n' "$ks_file"
        if ! "$keytool_bin" -genkeypair \
            -keystore "$ks_file" \
            -storetype PKCS12 \
            -storepass "$ks_pass" \
            -keypass "$ks_pass" \
            -alias "$ks_alias" \
            -keyalg RSA \
            -keysize 2048 \
            -validity 10000 \
            -dname "CN=SenviaOS Local Build, OU=Canopy, O=Senvia, L=Local, ST=WA, C=US" >/dev/null 2>&1; then
            printf 'WARN: keytool unavailable for auto-keystore generation; falling back to assembleDebug...\n' >&2
            BUILD_VARIANT="debug"
            return 0
        fi
    else
        printf '[Signing] No keystore.properties found — reusing persistent local signing key (%s)...\n' "$ks_file"
    fi

    export SENVIA_RELEASE_STORE_FILE="$ks_file"
    export SENVIA_RELEASE_STORE_PASSWORD="$ks_pass"
    export SENVIA_RELEASE_KEY_ALIAS="$ks_alias"
    export SENVIA_RELEASE_KEY_PASSWORD="$ks_pass"
}

ALSO_COPY_UNIVERSAL=0
if [[ "$BUILD_VARIANT" == "release" ]]; then
    ensure_auto_local_keystore_if_missing
fi

if [[ "$BUILD_VARIANT" == "release" ]]; then
    printf '[6/6] Building signed SenviaShellApp v1.7.8 release APK...\n'
    GRADLE_TASK="assembleRelease"
    OUT_APK="$SCRIPT_DIR/SenviaShellApp/app/build/outputs/apk/release/app-release.apk"
    DEST_APK="$SCRIPT_DIR/prebuilt/SenviaShell-v1.7.8-universal.apk"
else
    printf '[6/6] Building SenviaShellApp v1.7.8 debug APK...\n'
    GRADLE_TASK="assembleDebug"
    OUT_APK="$SCRIPT_DIR/SenviaShellApp/app/build/outputs/apk/debug/app-debug.apk"
    DEST_APK="$SCRIPT_DIR/prebuilt/SenviaShell-v1.7.8-debug.apk"
    ALSO_COPY_UNIVERSAL=1
fi

GRADLE_ARGS=("$GRADLE_TASK" --no-daemon --console=plain)
if [[ -n "${JAVA_HOME:-}" ]]; then
    GRADLE_ARGS+=("-Dorg.gradle.java.home=$JAVA_HOME")
fi

(cd "$SCRIPT_DIR/SenviaShellApp" && "$GRADLE_BIN" "${GRADLE_ARGS[@]}")
mkdir -p "$SCRIPT_DIR/prebuilt"
cp -f "$OUT_APK" "$DEST_APK"
if [[ "$ALSO_COPY_UNIVERSAL" -eq 1 ]]; then
    cp -f "$OUT_APK" "$SCRIPT_DIR/prebuilt/SenviaShell-v1.7.8-universal.apk"
fi
APK_SHA256="$(shasum -a 256 "$DEST_APK" 2>/dev/null | awk '{print $1}' || sha256sum "$DEST_APK" 2>/dev/null | awk '{print $1}' || echo "unavailable")"
APKSIGNER_BIN="$(find "$SDK_ROOT/build-tools" -name "apksigner" 2>/dev/null | sort -V | tail -n 1 || true)"
SIG_STATUS="unsigned"
if [[ -x "$APKSIGNER_BIN" ]] && "$APKSIGNER_BIN" verify --print-certs "$DEST_APK" >/dev/null 2>&1; then
    SIG_STATUS="verified"
fi
printf '{"apk":"%s","variant":"%s","sha256":"%s","signature":"%s","ciGate":%s}\n' \
    "$(basename "$DEST_APK")" "$BUILD_VARIANT" "$APK_SHA256" "$SIG_STATUS" \
    "$([[ "$RUN_CI_GATE" -eq 1 ]] && echo true || echo false)" \
    > "$SCRIPT_DIR/prebuilt/SenviaShell-v1.7.8-release.sha256.json"
printf '\nBuilt APK ready: %s (sha256=%s, sig=%s)\n' "$DEST_APK" "$APK_SHA256" "$SIG_STATUS"
printf 'Deploy to NUU X7: ./install_magisk_and_ui_adb.sh "%s"\n' "$DEST_APK"
