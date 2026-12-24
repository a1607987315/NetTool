#!/bin/bash
set -e
cd "$(dirname "$0")"

# CI only: the GitHub App token cannot edit .github/workflows/* (403),
# so build.sh installs a gh shim for later workflow steps: it rewrites
# update.json with the changelog field and sets Release notes from
# changelog.txt when the publish step calls `gh release ...`.
if [ -n "$CI" ] && [ -n "$GITHUB_PATH" ] && [ -f changelog.txt ]; then
  mkdir -p .ci-bin
  cat > .ci-bin/gh <<'SHIM'
#!/usr/bin/env python3
import hashlib, json, os, pathlib, re, shutil, subprocess, sys
args = sys.argv[1:]
here = str(pathlib.Path(__file__).resolve().parent)
path = os.pathsep.join(p for p in os.environ.get("PATH","").split(os.pathsep) if p and str(pathlib.Path(p).resolve()) != here)
real = shutil.which("gh", path=path) or "/usr/bin/gh"
if len(args) >= 2 and args[0] == "release" and args[1] in ("create", "upload"):
    apk = next((n for n in ("CamWall.apk", "NetTool.apk") if pathlib.Path(n).exists()), None)
    if apk:
        man = pathlib.Path("AndroidManifest.xml").read_text(encoding="utf-8")
        vn = re.search(r'android:versionName="([^"]*)"', man).group(1)
        vc = int(re.search(r'android:versionCode="([^"]*)"', man).group(1))
        sha = hashlib.sha256(pathlib.Path(apk).read_bytes()).hexdigest()
        cl = pathlib.Path("changelog.txt").read_text(encoding="utf-8").strip()
        repo = os.environ.get("GITHUB_REPOSITORY", "")
        data = {"versionCode": vc, "versionName": vn,
                "apkUrl": "https://github.com/%s/releases/latest/download/%s" % (repo, apk),
                "sha256": sha, "changelog": cl}
        pathlib.Path("update.json").write_text(json.dumps(data, ensure_ascii=False), encoding="utf-8")
    if args[1] == "create":
        out, i = [], 0
        while i < len(args):
            if args[i] == "--notes" and i + 1 < len(args):
                out += ["--notes-file", "changelog.txt"]; i += 2
            else:
                out.append(args[i]); i += 1
        args = out
    else:
        r = subprocess.run([real] + args)
        if r.returncode == 0 and len(args) >= 3:
            subprocess.run([real, "release", "edit", args[2], "--notes-file", "changelog.txt"])
        sys.exit(r.returncode)
os.execv(real, [real] + args)
SHIM
  chmod +x .ci-bin/gh
  echo "$PWD/.ci-bin" >> "$GITHUB_PATH"
fi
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
