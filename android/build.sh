#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
: "${BUILD_TOOLS:?SDK build-tools directory}" "${ANDROID_JAR:?SDK platform android.jar}"
if [[ "${UNSIGNED:-0}" != 1 ]]; then
  : "${KEYSTORE:?Signing keystore}" "${KS_PASS:?Keystore password}"
  export KS_PASS
fi
build=$(mktemp -d)
trap 'rm -rf "$build"' EXIT
mkdir -p "$build/assets" "$build/classes" downloads
cp -r vendor "$build/assets/"
cp index.html "$build/assets/"
"$BUILD_TOOLS/aapt" package -f -M android/AndroidManifest.xml -S android/res -A "$build/assets" -I "$ANDROID_JAR" -F "$build/app.apk"
if [[ -n "${ECJ_JAR:-}" ]]; then
  java -jar "$ECJ_JAR" -source 1.8 -target 1.8 -proc:none -classpath "$ANDROID_JAR" -d "$build/classes" android/src/*.java
else
  javac -source 8 -target 8 -classpath "$ANDROID_JAR" -d "$build/classes" android/src/*.java
fi
find "$build/classes" -name '*.class' -print0 | xargs -0 "$BUILD_TOOLS/d8" --min-api 24 --lib "$ANDROID_JAR" --output "$build"
(cd "$build" && zip -q app.apk classes.dex)
"$BUILD_TOOLS/zipalign" -f 4 "$build/app.apk" "$build/aligned.apk"
version=$(sed -n 's/.*android:versionName="\([^"]*\)".*/\1/p' android/AndroidManifest.xml)
if [[ "${UNSIGNED:-0}" == 1 ]]; then
  apk="downloads/Zoning-$version-unsigned.apk"
  cp "$build/aligned.apk" "$apk"
  "$BUILD_TOOLS/zipalign" -c 4 "$apk"
  echo "Unsigned package: $apk"
  exit 0
fi
apk="downloads/Zoning-$version.apk"
"$BUILD_TOOLS/apksigner" sign --v4-signing-enabled false --ks "$KEYSTORE" --ks-pass env:KS_PASS --out "$apk" "$build/aligned.apk"
"$BUILD_TOOLS/apksigner" verify --verbose "$apk"
