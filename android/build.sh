#!/usr/bin/env bash
# Build NetStatus Android APK without Gradle.
# Needs: JDK 17 (JAVA_HOME), Android SDK platform 34 + build-tools 34 (ANDROID_HOME).
set -euo pipefail
cd "$(dirname "$0")"
: "${JAVA_HOME:?set JAVA_HOME to a JDK 17}"
: "${ANDROID_HOME:?set ANDROID_HOME to the Android SDK}"
export PATH="$JAVA_HOME/bin:$PATH"

# Vazirmatn (OFL) — download static weights if not present locally.
mkdir -p assets/fonts
for w in Regular Bold; do
  if [ ! -f "assets/fonts/Vazirmatn-$w.ttf" ]; then
    curl -L --fail -o "assets/fonts/Vazirmatn-$w.ttf" \
      "https://github.com/rastikerdar/vazirmatn/raw/master/fonts/ttf/Vazirmatn-$w.ttf"
  fi
done

BT="$(ls -d "$ANDROID_HOME"/build-tools/* | sort -V | tail -1)"
PLATFORM="$(ls -d "$ANDROID_HOME"/platforms/android-* | sort -V | tail -1)"
echo "build-tools: $BT"
echo "platform: $PLATFORM"

rm -rf build && mkdir -p build/classes build/dex
"$BT/aapt2" compile --dir res -o build/res.zip
"$BT/aapt2" link -o build/unsigned.apk \
  -I "$PLATFORM/android.jar" \
  --manifest AndroidManifest.xml \
  -A assets \
  --min-sdk-version 26 --target-sdk-version 34 \
  build/res.zip
find src -name '*.java' > build/sources.txt
javac -encoding UTF-8 -source 17 -target 17 \
  -cp "$PLATFORM/android.jar" -d build/classes @build/sources.txt
"$BT/d8" --lib "$PLATFORM/android.jar" --min-api 26 \
  --output build/dex $(find build/classes -name '*.class')
cd build/dex && zip -q ../unsigned.apk classes.dex && cd ../..
"$BT/zipalign" -f 4 build/unsigned.apk build/aligned.apk

if [ ! -f build/debug.keystore ]; then
  keytool -genkeypair -keystore build/debug.keystore -storepass android \
    -keypass android -alias androiddebugkey -keyalg RSA -keysize 2048 \
    -validity 10000 -dname "CN=NetStatus Debug,O=Rick Sanchez,C=IR" >/dev/null 2>&1
fi
"$BT/apksigner" sign --ks build/debug.keystore --ks-pass pass:android \
  --key-pass pass:android --out NetStatus.apk build/aligned.apk
"$BT/apksigner" verify --verbose NetStatus.apk | head -3
ls -lh NetStatus.apk
