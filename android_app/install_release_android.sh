#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "${SCRIPT_DIR}/.." && pwd)"
APK_PATH="${REPO_ROOT}/XIcolab-Android.apk"

bash "${SCRIPT_DIR}/build_android_apk.sh"

ADB_BIN=""
if command -v adb >/dev/null 2>&1; then
    ADB_BIN="$(command -v adb)"
elif [[ -x "$HOME/Library/Android/sdk/platform-tools/adb" ]]; then
    ADB_BIN="$HOME/Library/Android/sdk/platform-tools/adb"
elif [[ -x "$HOME/Android/Sdk/platform-tools/adb" ]]; then
    ADB_BIN="$HOME/Android/Sdk/platform-tools/adb"
fi

if [[ -z "${ADB_BIN}" ]]; then
    echo "ERROR: 'adb' not found. Install Android Platform-Tools or transfer ${APK_PATH} directly to your phone." >&2
    exit 1
fi

DEVICE_SERIAL="${1:-}"
if [[ -z "${DEVICE_SERIAL}" ]]; then
    DEVICE_SERIAL="$("${ADB_BIN}" devices | awk 'NR>1 && $2=="device" {print $1; exit}')"
fi

if [[ -z "${DEVICE_SERIAL}" ]]; then
    echo ""
    echo "No Android device with USB/Wireless debugging detected."
    echo "Transfer and install the signed APK manually:"
    echo "  -> ${APK_PATH}"
    exit 1
fi

echo "Installing XIcolab Release APK onto device [${DEVICE_SERIAL}]..."
"${ADB_BIN}" -s "${DEVICE_SERIAL}" install -r "${APK_PATH}"

echo "Launching XIcolab..."
"${ADB_BIN}" -s "${DEVICE_SERIAL}" shell am start -n "app.xicolab.studio/.MainActivity"

echo "Done! XIcolab Android is now running on [${DEVICE_SERIAL}]."
