#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "${SCRIPT_DIR}/.." && pwd)"
ANDROID_DIR="${REPO_ROOT}/clients/android"
OUTPUT_APK="${REPO_ROOT}/XIcolab-Android.apk"

echo "============================================================"
echo "  XIcolab Android — Release APK Builder"
echo "============================================================"

is_supported_jdk() {
    local java_bin="$1"
    [[ -x "${java_bin}" ]] || return 1
    local ver
    ver="$("${java_bin}" -version 2>&1 | head -n 1 || true)"
    if [[ "${ver}" =~ \"([0-9]+)([^0-9]|$) ]]; then
        local major="${BASH_REMATCH[1]}"
        (( 10#${major} >= 17 )) && return 0
    fi
    return 1
}

detect_java_home() {
    if [[ -n "${JAVA_HOME:-}" && -x "${JAVA_HOME}/bin/javac" ]] && is_supported_jdk "${JAVA_HOME}/bin/java"; then
        echo "${JAVA_HOME}"
        return 0
    fi

    if command -v /usr/libexec/java_home >/dev/null 2>&1; then
        local mac_jdk v
        for v in 21 17 "17+"; do
            mac_jdk="$(/usr/libexec/java_home -v "${v}" 2>/dev/null || true)"
            if [[ -n "${mac_jdk}" && -x "${mac_jdk}/bin/javac" ]] && is_supported_jdk "${mac_jdk}/bin/java"; then
                echo "${mac_jdk}"
                return 0
            fi
        done
    fi

    local candidates=(
        "/usr/lib/jvm/java-21-openjdk-amd64"
        "/usr/lib/jvm/java-21-openjdk-arm64"
        "/usr/lib/jvm/java-17-openjdk-amd64"
        "/usr/lib/jvm/java-17-openjdk-arm64"
        "/usr/lib/jvm/java-21-openjdk"
        "/usr/lib/jvm/java-17-openjdk"
        "/usr/lib/jvm/java-21-temurin"
        "/usr/lib/jvm/java-17-temurin"
        "/usr/lib/jvm/default"
        "/Applications/Android Studio.app/Contents/jbr/Contents/Home"
        "$HOME/Applications/Android Studio.app/Contents/jbr/Contents/Home"
        "/opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home"
        "/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home"
        "/usr/local/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home"
        "/usr/local/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home"
    )
    local c
    for c in "${candidates[@]}"; do
        if [[ -x "${c}/bin/javac" ]] && is_supported_jdk "${c}/bin/java"; then
            echo "${c}"
            return 0
        fi
    done
    return 1
}

if DETECTED_JAVA="$(detect_java_home)"; then
    export JAVA_HOME="${DETECTED_JAVA}"
    export PATH="${JAVA_HOME}/bin:${PATH}"
elif command -v java >/dev/null 2>&1 && command -v javac >/dev/null 2>&1 && is_supported_jdk "$(command -v java)"; then
    unset JAVA_HOME
else
    echo "ERROR: JDK 17+ not found. Install OpenJDK 17/21 (or Android Studio) and set JAVA_HOME." >&2
    exit 1
fi

echo "[1/4] Java Toolchain: $(java -version 2>&1 | head -n 1 || true)"

detect_android_sdk() {
    local candidates=(
        "${ANDROID_HOME:-}"
        "${ANDROID_SDK_ROOT:-}"
        "$HOME/Android/Sdk"
        "$HOME/Library/Android/sdk"
        "/usr/local/lib/android/sdk"
        "/opt/homebrew/share/android-commandlinetools"
    )
    local c
    for c in "${candidates[@]}"; do
        if [[ -n "${c}" && -d "${c}" ]]; then
            echo "${c}"
            return 0
        fi
    done
    return 1
}

if ! SDK_DIR="$(detect_android_sdk)"; then
    echo "ERROR: Android SDK not found. Install Android Studio or set ANDROID_HOME." >&2
    exit 1
fi

export ANDROID_HOME="${SDK_DIR}"
export ANDROID_SDK_ROOT="${SDK_DIR}"

TMP_PROPS=""
trap 'rm -f "${TMP_PROPS}"' EXIT
LOCAL_PROPS="${ANDROID_DIR}/local.properties"
if [[ -f "${LOCAL_PROPS}" ]]; then
    TMP_PROPS="$(mktemp "${ANDROID_DIR}/.local.properties.XXXXXX")"
    if SDK_DIR_VAL="${SDK_DIR}" awk '
        BEGIN { updated = 0; sdk = ENVIRON["SDK_DIR_VAL"] }
        /^[[:space:]]*sdk\.dir[[:space:]]*=/ {
            if (!updated) {
                print "sdk.dir=" sdk
                updated = 1
            }
            next
        }
        { print }
        END {
            if (!updated) {
                print "sdk.dir=" sdk
            }
        }
    ' "${LOCAL_PROPS}" > "${TMP_PROPS}"; then
        mv -f "${TMP_PROPS}" "${LOCAL_PROPS}"
    else
        rm -f "${TMP_PROPS}"
        echo "ERROR: Failed to update ${LOCAL_PROPS}" >&2
        exit 1
    fi
else
    printf "sdk.dir=%s\n" "${SDK_DIR}" > "${LOCAL_PROPS}"
fi
echo "[2/4] Android SDK:    ${SDK_DIR}"

cd "${ANDROID_DIR}"
chmod +x ./gradlew
GRADLE_ARGS=("assembleRelease")
if [[ "${XICOLAB_GRADLE_OFFLINE:-0}" == "1" ]]; then
    GRADLE_ARGS+=("--offline")
fi
echo "[3/4] Compiling & signing Release APK..."
./gradlew "${GRADLE_ARGS[@]}"

BUILT_APK="${ANDROID_DIR}/app/build/outputs/apk/release/app-release.apk"
if [[ ! -f "${BUILT_APK}" ]]; then
    echo "ERROR: Expected APK not found at ${BUILT_APK}" >&2
    exit 1
fi

cp -f "${BUILT_APK}" "${OUTPUT_APK}"

APK_ENTRIES="$(unzip -Z1 "${OUTPUT_APK}")"
if ! grep -Fxq "classes.dex" <<< "${APK_ENTRIES}"; then
    echo "ERROR: classes.dex missing from ${OUTPUT_APK}!" >&2
    exit 1
fi

APKSIGNER_BIN=""
if [[ -d "${SDK_DIR}/build-tools" ]]; then
    APKSIGNER_BIN="$(
        find "${SDK_DIR}/build-tools" -mindepth 1 -maxdepth 1 -type d 2>/dev/null \
            | while IFS= read -r dir; do
                if [[ -x "${dir}/apksigner" ]]; then
                    printf '%s\t%s\n' "$(basename "${dir}")" "${dir}/apksigner"
                elif [[ -f "${dir}/apksigner.bat" ]]; then
                    printf '%s\t%s\n' "$(basename "${dir}")" "${dir}/apksigner.bat"
                fi
            done \
            | sort -t. -k1,1n -k2,2n -k3,3n \
            | tail -n 1 \
            | cut -f2- || true
    )"
fi
if [[ -z "${APKSIGNER_BIN}" ]] && command -v apksigner >/dev/null 2>&1; then
    APKSIGNER_BIN="$(command -v apksigner)"
fi
if [[ -z "${APKSIGNER_BIN}" ]] || { [[ ! -x "${APKSIGNER_BIN}" ]] && ! [[ "${APKSIGNER_BIN}" == *.bat && -f "${APKSIGNER_BIN}" ]]; }; then
    echo "ERROR: apksigner not found under ${SDK_DIR}/build-tools (or on PATH); cannot verify APK signature." >&2
    exit 1
fi

VERIFY_OUT="$("${APKSIGNER_BIN}" verify --verbose "${OUTPUT_APK}")"
printf "%s\n" "${VERIFY_OUT}" | sed -n '1,4p'

APK_SIZE="$(du -h "${OUTPUT_APK}" | awk '{print $1}')"
echo "============================================================"
echo "[4/4] SUCCESS! Standalone Android Release APK ready:"
echo "      ${OUTPUT_APK} (${APK_SIZE})"
echo "      Install to device: bash scripts/install-android-apk.sh"
echo "============================================================"
