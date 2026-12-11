#!/bin/bash
# OLD hand-rolled build (no Gradle), kept as a fallback until the Gradle build has proven itself.
# It cannot build the Google Home APIs code. Usage: ./build-plain.sh [device-serial]
set -e
cd "$(dirname "$0")"
SDK=~/Library/Android/sdk
BT=$SDK/build-tools/36.0.0
JAR=$SDK/platforms/android-36/android.jar
export JAVA_HOME=/Library/Java/JavaVirtualMachines/temurin-17.jdk/Contents/Home
export PATH="$JAVA_HOME/bin:$PATH"

rm -rf build
mkdir -p build/res build/gen build/classes build/dex build/lib/arm64-v8a

$BT/aapt2 compile --dir res -o build/res/
# The manifest no longer carries package/version/sdk (Gradle sets those), so add them back here.
sed -e 's|<manifest xmlns:android="http://schemas.android.com/apk/res/android"|<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="com.deepseek.assist" android:versionCode="1" android:versionName="0.1.0"|' -e 's|<application|<application android:extractNativeLibs="true"|' AndroidManifest.xml > build/AndroidManifest.xml
$BT/aapt2 link -I "$JAR" --manifest build/AndroidManifest.xml --min-sdk-version 26 --target-sdk-version 36 -0 onnx -A assets -o build/base.apk --java build/gen build/res/*.flat

javac -nowarn -Xlint:none -source 17 -target 17 -cp "$JAR:libs/vosk.jar:libs/jna.jar:libs/shizuku-api.jar:libs/shizuku-provider.jar:libs/shizuku-aidl.jar:libs/sherpa-onnx.jar:libs/kotlin-stdlib.jar" \
  -d build/classes $(find src build/gen -name '*.java')

$BT/d8 --lib "$JAR" --min-api 26 --output build/dex \
  $(find build/classes -name '*.class') libs/vosk.jar libs/jna.jar libs/shizuku-api.jar libs/shizuku-provider.jar libs/shizuku-aidl.jar libs/sherpa-onnx.jar libs/kotlin-stdlib.jar

cp jni/arm64-v8a/*.so build/lib/arm64-v8a/
(cd build && zip -q base.apk lib/arm64-v8a/*.so)
(cd build/dex && zip -q ../base.apk classes.dex)

$BT/zipalign -f -p 4 build/base.apk build/aligned.apk
$BT/apksigner sign --ks ~/.android/debug.keystore --ks-pass pass:android \
  --key-pass pass:android --out build/DeepSeekAssist.apk build/aligned.apk

echo "Built: $(pwd)/build/DeepSeekAssist.apk"

if [ -n "$1" ]; then
  adb -s "$1" install -r --no-incremental build/DeepSeekAssist.apk | tail -1
fi
