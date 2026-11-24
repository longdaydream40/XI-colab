#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")"
: "${ANDROID_SDK_ROOT:=${ANDROID_HOME:-$HOME/Android/Sdk}}"
platform="${ANDROID_PLATFORM:-android-37.2}"
tools="${ANDROID_BUILD_TOOLS:-37.0.0}"
jarfile="$ANDROID_SDK_ROOT/platforms/$platform/android.jar"
output="${1:-$(mktemp -d)}"
mkdir -p "$output/classes" "$output/dex"
javac --release 8 -Xlint:all,-options -Werror -cp "$jarfile" -d "$output/classes" \
  src/main/java/xi/easycolab/EasyColabClient.java
jar --create --file "$output/easycolab-android.jar" -C "$output/classes" .
"$ANDROID_SDK_ROOT/build-tools/$tools/d8" --min-api 26 --lib "$jarfile" --output "$output/dex" "$output/easycolab-android.jar"
printf 'Android JAR and DEX: %s\n' "$output"
