#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../.."
tmp=$(mktemp -d); trap 'rm -rf "$tmp"' EXIT
kotlinc app/src/main/java/com/example/webedge/TabBackdropBoxBlur.kt tools/rendering-v4/BackdropParity.kt -include-runtime -d "$tmp/backdrop.jar"
java "$@" -jar "$tmp/backdrop.jar"
