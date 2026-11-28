#!/usr/bin/env bash
# 下载构建依赖到 tools/（仓库里不放二进制）。
# 默认走 Maven 镜像；如你的网络能直连 Google Maven，把 BASE 换掉即可。
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
BASE="${BASE:-https://maven.aliyun.com/repository/google}"
PUBLIC="${PUBLIC:-https://maven.aliyun.com/repository/public}"
R8_VER="${R8_VER:-9.5.34}"
APKSIG_VER="${APKSIG_VER:-9.5.3}"

fetch() {  # url dest
  echo "→ $2"
  if command -v curl >/dev/null 2>&1; then curl -L --fail -o "$2" "$1"
  elif command -v wget >/dev/null 2>&1; then wget -qO "$2" "$1"
  else python3 -c "import sys,urllib.request;urllib.request.urlretrieve(sys.argv[1],sys.argv[2])" "$1" "$2"
  fi
}

fetch "$BASE/com/android/tools/r8/$R8_VER/r8-$R8_VER.jar"                       "$HERE/r8.jar"
fetch "$BASE/com/android/tools/build/apksig/$APKSIG_VER/apksig-$APKSIG_VER.jar"  "$HERE/apksig.jar"
fetch "https://api.xposed.info/de/robv/android/xposed/api/82/api-82.jar"          "$HERE/xposed-api.jar"
fetch "$PUBLIC/com/google/android/android/4.1.1.4/android-4.1.1.4.jar"           "$HERE/android-stub.jar"
echo "done → $HERE"
