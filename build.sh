#!/bin/sh
# Builds stardive.apk without Gradle: javac + dx + aapt + apksigner.
# Needs: a JDK, the Android SDK platform jar (ANDROID_JAR), aapt, dalvik-exchange (dx), zipalign, apksigner.
set -e
cd "$(dirname "$0")"
ANDROID_JAR=${ANDROID_JAR:-/home/claude/sdk/android-34.jar}
KEYSTORE=${KEYSTORE:-build/debug.keystore}
rm -rf build/classes build/stage && mkdir -p build/classes build/stage
mkdir -p build/gen
aapt package -f -m -J build/gen -M app/src/main/AndroidManifest.xml -S app/src/main/res -I "$ANDROID_JAR" -F build/stage/res.apk
javac -nowarn -source 8 -target 8 -encoding UTF-8 -bootclasspath "$ANDROID_JAR" -d build/classes \
  $(find app/src/main/java build/gen -name '*.java') 2>&1 | grep -v "^Note:\|bootstrap class path\|source value 8\|target value 8\|To suppress\|warning" || true
dalvik-exchange --dex --min-sdk-version=30 --output=build/stage/classes.dex build/classes 2>&1 | grep -v Picked || true
cp build/stage/res.apk build/stage/unsigned.apk
(cd build/stage && aapt add -f unsigned.apk classes.dex >/dev/null)
zipalign -f 4 build/stage/unsigned.apk build/stage/aligned.apk
if [ ! -f "$KEYSTORE" ]; then
  keytool -genkeypair -keystore "$KEYSTORE" -storepass android -keypass android -alias debug -keyalg RSA -keysize 2048 \
    -validity 10000 -dname "CN=Stardive Debug" 2>/dev/null
fi
apksigner sign --ks "$KEYSTORE" --ks-pass pass:android --key-pass pass:android --out stardive.apk build/stage/aligned.apk
apksigner verify stardive.apk && echo "built stardive.apk"
