#!/usr/bin/env bash
# Build the editor and compatibility changes on top of Console Commands 4.0.9.
set -euo pipefail
cd "$(dirname "$0")"
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
base=$(realpath "${CONSOLE_BASE_JAR:-jars/lw_Console.jar}")
pkg=org/lazywizard/console
core=${STARSECTOR_CORE:-../../starsector-core}
shopt -s nullglob
libs=("$core"/*.jar ../*LazyLib*/jars/{internal/,}*.jar
      ../*GraphicsLib*/jars/Graphics.jar ../*LunaLib*/jars/LunaLib.jar)
cp_libs=$(IFS=:; echo "${libs[*]}")
javac --release 17 -proc:none -d "$work" build-tools/ApiIndex.java
java -cp "$work:$base:$cp_libs" ApiIndex "$core/starfarer.api.jar" "$work/editor_api.tsv"
javac --release 17 -proc:none -cp "$base:$cp_libs" -d "$work/classes" \
    src/"$pkg"/{compat/ClipboardRunCodeFix,commands/RunCode}.java
compiler=(kotlinc)
if [[ -n ${KOTLIN_COMPILER_CP:-} ]]; then
    compiler=(java -cp "$KOTLIN_COMPILER_CP" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler)
fi
"${compiler[@]}" -language-version 2.1 -no-stdlib -no-reflect -Xjdk-release=17 \
    -module-name console-commands -Xfriend-paths="$base" -cp "$work/classes:$base:$cp_libs" \
    -d "$work/classes" src/"$pkg"/overlay/v2/panels/*.kt \
    src/"$pkg"/overlay/{legacy/LegacyConsoleOverlay,v2/elements/BaseConsoleElement,v2/settings/ConsoleV2Settings}.kt editor-tests/*.kt
javac --release 17 -proc:none -cp "$work/classes:$base:$cp_libs" -d "$work/classes" \
    src/"$pkg"/{Console,ConsoleModPlugin,commands/History}.java
cp "$base" "$work/editor.jar"
zip -qd "$work/editor.jar" "$pkg/overlay/v2/panels/*.class" "$pkg/compat/ClipboardRunCodeFix*.class"
(
    cd "$work/classes"
    jar uf "$work/editor.jar" "$pkg"/Console*.class "$pkg"/commands/{RunCode,History}*.class "$pkg"/compat/*.class \
        "$pkg"/overlay/legacy/*.class "$pkg"/overlay/v2/{elements,settings}/*.class \
        "$pkg"/overlay/v2/panels/{ConsoleOverlayPanel,CommandEditor,CommandLayout,CompletionMemory,CompletionProviders,CompletionListener,CompletionSearch,Entity,EditorKey,EditorFiles,EditorStorage,StorageLimits,RunCodeIndex}*.class
)
java -Deditor.api="$work/editor_api.tsv" -Xverify:all -cp "$work/editor.jar:$work/classes:$cp_libs" \
    org.lazywizard.console.overlay.v2.panels.EditorTestKt
mv "$work/editor_api.tsv" data/console/editor_api.tsv
mv "$work/editor.jar" jars/lw_Console.jar
