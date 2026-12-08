#!/bin/bash
# 用本机 WebStorm 自带的平台 jar 直接编译打包，不需要 Gradle、不需要联网。
set -e

PROJECT_DIR="$(cd "$(dirname "$0")" && pwd)"
WS="${WS_HOME:-/Applications/WebStorm.app/Contents}"
OUT="$PROJECT_DIR/build"

if [ ! -d "$WS/lib" ]; then
  echo "找不到 WebStorm 安装目录：$WS（可用 WS_HOME 环境变量指定）"
  exit 1
fi

CP="$WS/lib/*:$WS/lib/modules/*:$WS/plugins/vcs-git/lib/*"

rm -rf "$OUT"
mkdir -p "$OUT/classes"

echo "编译 Java 源码…"
find "$PROJECT_DIR/src/main/java" -name "*.java" > "$OUT/sources.txt"
javac --release 17 -encoding UTF-8 -nowarn -cp "$CP" -d "$OUT/classes" @"$OUT/sources.txt"

echo "打包资源…"
cp -R "$PROJECT_DIR/src/main/resources/." "$OUT/classes/"

echo "生成 jar…"
jar --create --file "$OUT/ark-commit.jar" -C "$OUT/classes" .

echo "完成：$OUT/ark-commit.jar"