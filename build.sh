#!/bin/bash
# Build APK Robot HP Emon v0.4 tanpa Gradle. Mesin YouTube Java murni
# bawaan aplikasi; yang diunduh otomatis cuma libTeamTalk5-jni.so
# sesuai arsitektur HP dari GitHub Emon (lihat bahan.json).
set -e
cd "$(dirname "$0")"
export JAVA_HOME="$HOME/workspace/jdk17/jdk-17.0.21.1+2"
export PATH="$JAVA_HOME/bin:$PATH"
SDK="$HOME/workspace/android-sdk"
BT="$SDK/build-tools/33.0.2"
AJAR="$SDK/platforms/android-33/android.jar"
OUT="$HOME/workspace/your_files/robot-hp-emon"
mkdir -p app/src/main/assets
rm -rf build && mkdir -p build/gen build/obj build/dex "$OUT"
"$BT/aapt2" compile --dir app/src/main/res -o build/compiled.zip
"$BT/aapt2" link -o build/app-unsigned.apk \
  --manifest app/src/main/AndroidManifest.xml \
  -I "$AJAR" -R build/compiled.zip \
  --auto-add-overlay --java build/gen
find app/src/main/java build/gen -name "*.java" > build/sources.txt
javac -encoding UTF-8 -source 8 -target 8 -cp "$AJAR" -d build/obj @build/sources.txt
"$BT/d8" --min-api 23 --output build/dex $(find build/obj -name "*.class")
cd build/dex && zip -q ../app-unsigned.apk classes*.dex && cd ../..
"$BT/zipalign" -f 4 build/app-unsigned.apk build/app-aligned.apk
if [ ! -f debug.keystore ]; then
  keytool -genkeypair -keystore debug.keystore -alias androiddebugkey \
    -storepass android -keypass android \
    -dname "CN=Android Debug,O=Android,C=US" -validity 10000 -keyalg RSA -keysize 2048
fi
"$BT/apksigner" sign --ks debug.keystore --ks-pass pass:android --key-pass pass:android \
  --out "$OUT/RobotHpEmon.apk" build/app-aligned.apk
"$BT/apksigner" verify --verbose "$OUT/RobotHpEmon.apk"
"$BT/aapt" dump badging "$OUT/RobotHpEmon.apk" | head -8
ls -lh "$OUT/RobotHpEmon.apk"
echo "BUILD OK"
