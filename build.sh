#!/bin/bash
# Build APK Robot HP Emon tanpa Gradle. Mesin robot bawaan aplikasi;
# bahan besar (SDK TeamTalk, yt-dlp, Python) diunduh otomatis saat dibuka.
set -e
cd "$(dirname "$0")"
export JAVA_HOME="$HOME/workspace/jdk17/jdk-17.0.21.1+2"
export PATH="$JAVA_HOME/bin:$PATH"
SDK="$HOME/workspace/android-sdk"
BT="$SDK/build-tools/33.0.2"
AJAR="$SDK/platforms/android-33/android.jar"
OUT="$HOME/workspace/your_files/robot-hp-emon"
# Jar pembongkar 7z (Apache Commons Compress + XZ, lisensi Apache)
mkdir -p libs
[ -f libs/commons-compress-1.21.jar ] || curl -sL -o libs/commons-compress-1.21.jar https://repo1.maven.org/maven2/org/apache/commons/commons-compress/1.21/commons-compress-1.21.jar
[ -f libs/xz-1.9.jar ] || curl -sL -o libs/xz-1.9.jar https://repo1.maven.org/maven2/org/tukaani/xz/1.9/xz-1.9.jar
rm -rf build && mkdir -p build/gen build/obj build/dex "$OUT"
"$BT/aapt2" compile --dir app/src/main/res -o build/compiled.zip
"$BT/aapt2" link -o build/app-unsigned.apk \
  --manifest app/src/main/AndroidManifest.xml \
  -I "$AJAR" -R build/compiled.zip \
  --auto-add-overlay --java build/gen
find app/src/main/java build/gen -name "*.java" > build/sources.txt
javac -encoding UTF-8 -source 8 -target 8 -cp "$AJAR:libs/commons-compress-1.21.jar:libs/xz-1.9.jar" -d build/obj @build/sources.txt
"$BT/d8" --min-api 23 --output build/dex $(find build/obj -name "*.class") libs/commons-compress-1.21.jar libs/xz-1.9.jar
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
