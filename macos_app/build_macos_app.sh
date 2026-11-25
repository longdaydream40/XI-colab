#!/bin/bash
set -e

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_ROOT="$(cd "${SCRIPT_DIR}/.." && pwd)"

APP_NAME="EasyColab"
EXEC_NAME="EasyColab"
VERSION_FILE="${PROJECT_ROOT}/VERSION"
if [ -f "${VERSION_FILE}" ]; then
    APP_VERSION="$(tr -d '[:space:]' < "${VERSION_FILE}")"
fi
APP_VERSION="${APP_VERSION:-1.1.0}"
BUNDLE_DIR="${PROJECT_ROOT}/${APP_NAME}.app"
CONTENTS_DIR="${BUNDLE_DIR}/Contents"
MACOS_DIR="${CONTENTS_DIR}/MacOS"
RESOURCES_DIR="${CONTENTS_DIR}/Resources"

mkdir -p "${MACOS_DIR}" "${RESOURCES_DIR}"
cp "${PROJECT_ROOT}/assets/brand/xicolab.png" "${RESOURCES_DIR}/XIcolab.png"

# 内置服务端与桥接资源，支持将 EasyColab.app 独立拖入 /Applications 开箱即用
for res_file in "VERSION" "app.py" "runtime_auth.py" "colab_bridge.py" "EasyColab_Server.ipynb" "requirements.txt"; do
    if [ -f "${PROJECT_ROOT}/${res_file}" ]; then
        cp -f "${PROJECT_ROOT}/${res_file}" "${RESOURCES_DIR}/${res_file}"
    fi
done

# 1. 生成 Info.plist
cat > "${CONTENTS_DIR}/Info.plist" <<EOF
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
    <key>CFBundleExecutable</key>
    <string>${EXEC_NAME}</string>
    <key>CFBundleIconFile</key>
    <string>AppIcon</string>
    <key>CFBundleIdentifier</key>
    <string>app.easycolab.studio.macos</string>
    <key>CFBundleInfoDictionaryVersion</key>
    <string>6.0</string>
    <key>CFBundleName</key>
    <string>${APP_NAME}</string>
    <key>CFBundleDisplayName</key>
    <string>XIcolab</string>
    <key>CFBundlePackageType</key>
    <string>APPL</string>
    <key>CFBundleShortVersionString</key>
    <string>${APP_VERSION}</string>
    <key>CFBundleVersion</key>
    <string>${APP_VERSION}</string>
    <key>LSMinimumSystemVersion</key>
    <string>13.0</string>
    <key>NSHighResolutionCapable</key>
    <true/>
    <key>NSAppTransportSecurity</key>
    <dict>
        <key>NSAllowsArbitraryLoads</key>
        <true/>
    </dict>
</dict>
</plist>
EOF

# 2. 生成 EasyColab 应用图标 (AppIcon.icns)
ICON_WORK="$(mktemp -d)"
ICONSET_DIR="${ICON_WORK}/XIcolab.iconset"
mkdir -p "${ICONSET_DIR}"
for size in 16 32 128 256 512; do
    sips -z "$size" "$size" "${PROJECT_ROOT}/assets/brand/xicolab.png" --out "${ICONSET_DIR}/icon_${size}x${size}.png" >/dev/null
    hi=$((2 * size))
    sips -z "$hi" "$hi" "${PROJECT_ROOT}/assets/brand/xicolab.png" --out "${ICONSET_DIR}/icon_${size}x${size}@2x.png" >/dev/null
done

iconutil -c icns "${ICONSET_DIR}" -o "${RESOURCES_DIR}/AppIcon.icns"
rm -rf "${ICON_WORK}"

# 3. 编译原生 SwiftUI macOS 通用可执行程序 (兼容 macOS 13.0+ Ventura/Sonoma/Sequoia/Tahoe/27 及 Apple Silicon + Intel)
echo "Compiling SwiftUI native macOS Universal app (${APP_NAME} v${APP_VERSION}, target macOS 13.0+)..."
swiftc -O \
    -target arm64-apple-macos13.0 \
    -parse-as-library \
    -framework SwiftUI \
    -framework AppKit \
    -framework AVKit \
    -framework UniformTypeIdentifiers \
    "${SCRIPT_DIR}/EasyColabStudio.swift" \
    "${SCRIPT_DIR}"/Sources/*.swift \
    -o "${MACOS_DIR}/${EXEC_NAME}_arm64"

if swiftc -O \
    -target x86_64-apple-macos13.0 \
    -parse-as-library \
    -framework SwiftUI \
    -framework AppKit \
    -framework AVKit \
    -framework UniformTypeIdentifiers \
    "${SCRIPT_DIR}/EasyColabStudio.swift" \
    "${SCRIPT_DIR}"/Sources/*.swift \
    -o "${MACOS_DIR}/${EXEC_NAME}_x86_64" 2>/dev/null; then
    rm -f "${MACOS_DIR}/${EXEC_NAME}"
    lipo -create -output "${MACOS_DIR}/${EXEC_NAME}" \
        "${MACOS_DIR}/${EXEC_NAME}_arm64" \
        "${MACOS_DIR}/${EXEC_NAME}_x86_64"
    rm -f "${MACOS_DIR}/${EXEC_NAME}_arm64" "${MACOS_DIR}/${EXEC_NAME}_x86_64"
    echo "✅ Built Universal Binary (arm64 + x86_64, minos 13.0)"
else
    mv -f "${MACOS_DIR}/${EXEC_NAME}_arm64" "${MACOS_DIR}/${EXEC_NAME}"
    echo "✅ Built arm64 Binary (minos 13.0)"
fi

# 4. 本地签名并打包 EasyColab-macOS.zip 发行压缩包
xattr -cr "${BUNDLE_DIR}" 2>/dev/null || true
codesign --force --deep --sign - "${BUNDLE_DIR}"
touch "${BUNDLE_DIR}"

ZIP_PATH="${PROJECT_ROOT}/EasyColab-macOS.zip"
rm -f "${ZIP_PATH}"
ditto -c -k --sequesterRsrc --keepParent "${BUNDLE_DIR}" "${ZIP_PATH}"

echo "✅ Successfully built: ${BUNDLE_DIR}"
echo "✅ Successfully packaged: ${ZIP_PATH}"
