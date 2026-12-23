#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../.."
archive=${1:?Pass the original Summit V2.4.1 source ZIP}
src=app/src/main/java/com/example/webedge
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
files=()
for name in Entry SyncData EchoHistorySearch EchoResultText; do
    unzip -p "$archive" "Summit/$src/$name.kt" | sed 's/^package com.example.webedge/package baseline/' > "$work/$name.kt"
    files+=("$src/$name.kt" "$work/$name.kt")
done
kotlinc "${files[@]}" tools/performance/Compare.kt -include-runtime -d "$work/compare.jar"
java -Xms512m -Xmx512m -jar "$work/compare.jar"
