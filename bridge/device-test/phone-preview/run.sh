#!/usr/bin/env bash
# Only runs on the specified disposable emulator. Builds a temporary test-only Activity and removes it afterwards.
set -euo pipefail
serial=${1:?Usage: bash bridge/device-test/phone-preview/run.sh emulator-NUMBER}
[[ "$serial" =~ ^emulator-[0-9]+$ ]] || { echo "Refusing non-emulator target" >&2; exit 2; }
root=$(cd "$(dirname "$0")/../../.." && pwd)
cd "$root"
sdk=${ANDROID_HOME:?ANDROID_HOME is required}
tools="$sdk/build-tools/37.0.0"
platform="$sdk/platforms/android-37.0/android.jar"
[[ -r "$platform" ]] || platform="$sdk/platforms/android-37.2/android.jar"
adb=("$sdk/platform-tools/adb" -s "$serial")
[[ "$("${adb[@]}" shell getprop ro.kernel.qemu | tr -d '\r')" == 1 ]] || { echo "Disposable emulator required"; exit 2; }
pkg=io.github.lengsukq.opaldesk.qa.phonepreview
[[ -z "$("${adb[@]}" shell pm path "$pkg")" ]] || { echo "Existing fixture package; refusing to replace it"; exit 2; }
./gradlew --offline :bridge:dexBridgeJar
fixture=bridge/device-test/phone-preview
src=bridge/device-test/io/github/lengsukq/opaldesk/daemon/sink
temp=$(mktemp -d "$root/bridge/build/phone-preview-test.XXXXXXXX")
remote=$("${adb[@]}" shell mktemp -d /data/local/tmp/opaldesk-phone-preview.XXXXXX | tr -d '\r')
[[ "$remote" =~ ^/data/local/tmp/opaldesk-phone-preview\.[A-Za-z0-9]+$ ]] || exit 2
installed=0
cleanup() {
    if [[ $installed == 1 ]]; then "${adb[@]}" uninstall "$pkg" >/dev/null || true; fi
    "${adb[@]}" shell rm -f "$remote/bridge.jar" "$remote/runner.jar" >/dev/null || true
    "${adb[@]}" shell rmdir "$remote" >/dev/null || true
    rm -rf -- "$temp"
}
trap cleanup EXIT
mkdir -p "$temp"/{app,smoke,dex}
javac --release 11 -cp "$platform" -d "$temp/app" "$fixture/PatternActivity.java"
jar cf "$temp/app.jar" -C "$temp/app" .
"$tools/d8" --min-api 30 --lib "$platform" --output "$temp/dex" "$temp/app.jar"
"$tools/aapt2" link -I "$platform" --manifest "$fixture/AndroidManifest.xml" -o "$temp/unsigned.apk"
(cd "$temp/dex" && zip -q "$temp/unsigned.apk" classes.dex)
keytool -genkeypair -alias fixture -keyalg RSA -keysize 2048 -validity 2 -dname "CN=Local Emulator Fixture" \
  -storetype PKCS12 -keystore "$temp/test-only.p12" -storepass localfixture -keypass localfixture
"$tools/apksigner" sign --ks "$temp/test-only.p12" --ks-pass pass:localfixture --out "$temp/fixture.apk" "$temp/unsigned.apk"
javac --release 11 -cp "$platform:bridge/build/classes/java/main" -d "$temp/smoke" "$src"/*.java
jar cf "$temp/smoke.jar" -C "$temp/smoke" .
"$tools/d8" --min-api 30 --lib "$platform" --output "$temp/runner.jar" "$temp/smoke.jar"
"${adb[@]}" install -t "$temp/fixture.apk"
installed=1
"${adb[@]}" push bridge/build/libs/opaldesk.jar "$remote/bridge.jar"
"${adb[@]}" push "$temp/runner.jar" "$remote/runner.jar"
"${adb[@]}" shell "CLASSPATH=$remote/bridge.jar:$remote/runner.jar app_process /system/bin io.github.lengsukq.opaldesk.daemon.sink.PhonePreviewFramesSmoke"
