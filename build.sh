#!/usr/bin/env bash
# 本机构建 ShelfMax（LSPosed 模块）——不需要 Gradle / Android SDK，只要有 JDK + aapt2 + d8。
set -euo pipefail

ROOT="$(cd "$(dirname "$0")" && pwd)"
TOOLS=/root/workspace/tools
SRC="$ROOT/app/src/main"
OUT="$ROOT/build"
FW=/usr/share/android-framework-res/framework-res.apk
APK_NAME="ShelfMax-3.6.apk"
PATH=/usr/lib/android-sdk/build-tools/debian:$PATH
export PATH

rm -rf "$OUT"
mkdir -p "$OUT/classes" "$OUT/dex" "$OUT/gen"

echo "== 1/6 aapt2 compile（资源 + 布局 + 图标）"
aapt2 compile --dir "$SRC/res" -o "$OUT/res.zip"

echo "== 2/6 aapt2 link（生成 R.java 与二进制清单）"
aapt2 link -o "$OUT/base.apk" \
  -I "$FW" \
  --manifest "$SRC/AndroidManifest.xml" \
  -A "$SRC/assets" \
  --java "$OUT/gen" \
  --min-sdk-version 29 --target-sdk-version 29 \
  --version-code 22 --version-name 3.6 \
  "$OUT/res.zip"

echo "== 3/6 javac"
find "$SRC/java" "$OUT/gen" -name '*.java' > "$OUT/srcs.txt"
javac --release 8 -nowarn -encoding UTF-8 \
  -cp "$TOOLS/android-stub.jar:$TOOLS/xposed-api.jar" \
  -d "$OUT/classes" @"$OUT/srcs.txt"

echo "== 4/6 d8"
find "$OUT/classes" -name '*.class' > "$OUT/classes.txt"
java -cp "$TOOLS/r8.jar" com.android.tools.r8.D8 \
  --min-api 29 --release --lib "$TOOLS/android-stub.jar" \
  --output "$OUT/dex" @"$OUT/classes.txt"

echo "== 5/6 打包"
python3 - "$OUT/base.apk" "$OUT/dex/classes.dex" "$OUT/$APK_NAME" <<'PY'
import sys, zipfile
apk, dex, out = sys.argv[1:4]
with zipfile.ZipFile(apk) as zin, zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED) as z:
    for it in zin.infolist():
        z.writestr(it, zin.read(it.filename))
    z.write(dex, "classes.dex", compress_type=zipfile.ZIP_DEFLATED)
print("packed", out)
PY

echo "== 6/6 签名 (v2)"
KS="$ROOT/keystore.p12"
if [ ! -f "$KS" ]; then
  keytool -genkeypair -keystore "$KS" -storetype PKCS12 -alias shelfmax \
    -keyalg RSA -keysize 2048 -validity 10000 \
    -storepass shelfmax -keypass shelfmax \
    -dname "CN=ShelfMax, O=YG, C=CN" >/dev/null 2>&1
fi
if [ ! -f "$OUT/SignMain.class" ]; then
  javac --release 8 -nowarn -cp "$TOOLS/apksig.jar" -d "$OUT" "$ROOT/tools/SignMain.java"
fi
java -cp "$OUT:$TOOLS/apksig.jar" SignMain \
  "$OUT/$APK_NAME" "$OUT/signed-$APK_NAME" "$KS" shelfmax shelfmax

rm -f "$OUT/$APK_NAME"
mv "$OUT/signed-$APK_NAME" "$OUT/$APK_NAME"
echo
echo "产物: $OUT/$APK_NAME"
ls -la "$OUT/$APK_NAME"
