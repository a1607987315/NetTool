#!/bin/bash
set -e
cd "$(dirname "$0")"
# Local defaults; CI overrides via env (JAVA_HOME, ANDROID_SDK_ROOT, KEYSTORE, KS_PASS, OUT_APK)
TOOLS="${TOOLS:-$HOME/workspace/tools}"
if [ -z "$JAVA_HOME" ] && [ -d "$TOOLS/jdk" ]; then export JAVA_HOME="$TOOLS/jdk"; fi
export PATH="$JAVA_HOME/bin:$PATH"
SDK="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-$TOOLS/android-sdk}}"
BT="${BUILD_TOOLS:-$SDK/build-tools/34.0.0}"
ANDROID_JAR="${ANDROID_JAR:-$SDK/platforms/android-28/android.jar}"
[ -f "$ANDROID_JAR" ] || ANDROID_JAR="$SDK/platforms/android-34/android.jar"
KEYSTORE="${KEYSTORE:-debug.keystore}"
KS_PASS="${KS_PASS:-android}"
OUT_APK="${OUT_APK:-../your_files/NetTool.apk}"
OUT=build; rm -rf "$OUT"; mkdir -p "$OUT/gen" "$OUT/classes" "$OUT/dex" "$(dirname "$OUT_APK")"
"$BT/aapt2" compile --dir res -o "$OUT/res.zip"
"$BT/aapt2" link -o "$OUT/app-unsigned.apk" -I "$ANDROID_JAR" --manifest AndroidManifest.xml --java "$OUT/gen" "$OUT/res.zip"
"$JAVA_HOME/bin/javac" -encoding UTF-8 -source 8 -target 8 -bootclasspath "$ANDROID_JAR" -d "$OUT/classes" $(find src "$OUT/gen" -name '*.java')
"$BT/d8" --min-api 26 --lib "$ANDROID_JAR" --output "$OUT/dex" $(find "$OUT/classes" -name '*.class')
cd "$OUT"; cp app-unsigned.apk app-with-dex.apk; zip -q app-with-dex.apk -j dex/classes.dex; cd ..
"$BT/zipalign" -f 4 "$OUT/app-with-dex.apk" "$OUT/app-aligned.apk"
if [ ! -f "$KEYSTORE" ]; then
  if [ -n "$CI" ]; then echo "ERROR: keystore missing, set KEYSTORE_BASE64 secret" >&2; exit 1; fi
  "$JAVA_HOME/bin/keytool" -genkeypair -keystore "$KEYSTORE" -alias nettool -keyalg RSA -keysize 2048 -validity 10000 -storepass "$KS_PASS" -keypass "$KS_PASS" -dname "CN=NetTool,O=Nolan,C=CN"
fi
"$BT/apksigner" sign --ks "$KEYSTORE" --ks-pass "pass:$KS_PASS" --key-pass "pass:$KS_PASS" --out "$OUT_APK" "$OUT/app-aligned.apk"
"$BT/apksigner" verify --verbose "$OUT_APK"
"$BT/aapt2" dump badging "$OUT_APK" | head -5
ls -lh "$OUT_APK"
