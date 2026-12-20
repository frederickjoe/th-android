#!/bin/bash
# 编译 app 引擎类与 tools/nn Java 工具，并向 stdout 打印可供 nn.* 工具使用的 classpath。
# 不再依赖机器专有的 /tmp/thbench/cp.txt；只需设置 JAVA_HOME 与 GRADLE（Gradle 8.9）。
# 用法: CP="$(tools/nn/build_cp.sh)"
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
GRADLE="${GRADLE:-gradle}"
JAVAC="${JAVAC:-${JAVA_HOME:+$JAVA_HOME/bin/javac}}"; JAVAC="${JAVAC:-javac}"

"$GRADLE" -p "$ROOT" :app:compileDebugKotlin :app:processDebugResources --console=plain >&2

KOTLIN_CLASSES="$ROOT/app/build/tmp/kotlin-classes/debug"
R_JAR="$ROOT/app/build/intermediates/compile_and_runtime_not_namespaced_r_class_jar/debug/processDebugResources/R.jar"
GRADLE_CACHE="${GRADLE_USER_HOME:-$HOME/.gradle}/caches/modules-2/files-2.1"
KOTLIN_STDLIB="$(find "$GRADLE_CACHE/org.jetbrains.kotlin/kotlin-stdlib" -name 'kotlin-stdlib-2.0.21.jar' 2>/dev/null | head -1 || true)"
if [ -z "$KOTLIN_STDLIB" ]; then
  KOTLIN_STDLIB="$(find "$GRADLE_CACHE/org.jetbrains.kotlin/kotlin-stdlib" -name 'kotlin-stdlib-*.jar' 2>/dev/null | sort | tail -1)"
fi
ANNOTATION_JAR="$(find "$GRADLE_CACHE/androidx.annotation" -name '*.jar' 2>/dev/null | head -1 || true)"
[ -f "$KOTLIN_STDLIB" ] || { echo "找不到 kotlin-stdlib jar（需要先让 Gradle 解析依赖）" >&2; exit 1; }
[ -f "$R_JAR" ] || { echo "找不到 $R_JAR" >&2; exit 1; }

COMPILE_CP="$KOTLIN_CLASSES:$R_JAR:$KOTLIN_STDLIB${ANNOTATION_JAR:+:$ANNOTATION_JAR}"
mkdir -p "$ROOT/tools/nn/build"
"$JAVAC" -cp "$COMPILE_CP" -d "$ROOT/tools/nn/build" \
  "$ROOT/tools/nn/src/android/util/Log.java" "$ROOT"/tools/nn/src/nn/*.java >&2

echo "$ROOT/tools/nn/build:$KOTLIN_CLASSES:$R_JAR:$KOTLIN_STDLIB"
