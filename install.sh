#!/bin/bash
# 把构建好的插件装进 WebStorm 2024.3 的插件目录（本地安装，不走 Marketplace）。
set -e

PROJECT_DIR="$(cd "$(dirname "$0")" && pwd)"
JAR="$PROJECT_DIR/build/ark-commit.jar"
PLUGINS="$HOME/Library/Application Support/JetBrains/WebStorm2024.3/plugins"
TARGET="$PLUGINS/CommitSpark/lib"

[ -f "$JAR" ] || { echo "先运行 ./build.sh 生成 $JAR"; exit 1; }

# 旧目录名清理，避免同一个插件 id 被加载两份
rm -rf "$PLUGINS/ArkCommit"
mkdir -p "$TARGET"
rm -f "$TARGET"/*.jar
cp "$JAR" "$TARGET/"

echo "已安装到：$TARGET"
echo "重启 WebStorm 后生效。"