#!/bin/bash
set -e
cd "$(dirname "$0")"
TOOLS="$HOME/workspace/tools"
export JAVA_HOME="$TOOLS/jdk"; export PATH="$JAVA_HOME/bin:$PATH"
BT="$TOOLS/android-sdk/build-tools/34.0.0"
ANDROID_JAR="$TOOLS/android-sdk/platforms/android-28/android.jar"
OUT=build; rm -rf "$OUT"; mkdir -p "$OUT/gen" "$OUT/classes" "$OUT/dex" ../your_files
"$BT/aapt2" compile --dir res -o "$OUT/res.zip"
"$BT/aapt2" link -o "$OUT/app-unsigned.apk" -I "$ANDROID_JAR" --manifest AndroidManifest.xml --java "$OUT/gen" "$OUT/res.zip"
"$JAVA_HOME/bin/javac" -encoding UTF-8 -source 8 -target 8 -bootclasspath "$ANDROID_JAR" -d "$OUT/classes" $(find src "$OUT/gen" -name '*.java')
"$BT/d8" --min-api 26 --lib "$ANDROID_JAR" --output "$OUT/dex" $(find "$OUT/classes" -name '*.class')
cd "$OUT"; cp app-unsigned.apk app-with-dex.apk; zip -q app-with-dex.apk -j dex/classes.dex; cd ..
"$BT/zipalign" -f 4 "$OUT/app-with-dex.apk" "$OUT/app-aligned.apk"
if [ ! -f debug.keystore ]; then
  "$JAVA_HOME/bin/keytool" -genkeypair -keystore debug.keystore -alias nettool -keyalg RSA -keysize 2048 -validity 10000 -storepass android -keypass android -dname "CN=NetTool,O=Nolan,C=CN"
fi
"$BT/apksigner" sign --ks debug.keystore --ks-pass pass:android --key-pass pass:android --out ../your_files/NetTool.apk "$OUT/app-aligned.apk"
"$BT/apksigner" verify --verbose ../your_files/NetTool.apk
"$BT/aapt2" dump badging ../your_files/NetTool.apk | head -5
ls -lh ../your_files/NetTool.apk
