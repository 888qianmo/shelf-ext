#!/usr/bin/env bash
# 纯 JVM 单测：用假的 XposedBridge 验证 hook 规则，不依赖真机 / Xposed。
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
ROOT="$(dirname "$HERE")"
TOOLS=/root/workspace/tools
rm -rf "$HERE/out"; mkdir -p "$HERE/out"
javac --release 8 -nowarn -encoding UTF-8 -d "$HERE/out" \
  -cp "$TOOLS/android-stub.jar:$TOOLS/xposed-api.jar" \
  $(find "$HERE/stub" "$HERE/cases" -name '*.java') "$HERE/HookLogicTest.java" \
  "$ROOT/app/src/main/java/com/yg/shelfmax/MainHook.java"
java -cp "$HERE/out:$TOOLS/android-stub.jar" com.yg.shelfmax.HookLogicTest
