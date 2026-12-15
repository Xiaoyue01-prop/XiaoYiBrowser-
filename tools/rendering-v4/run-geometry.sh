#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../.."
tmp=$(mktemp -d); trap 'rm -rf "$tmp"' EXIT
kotlinc app/src/main/java/com/example/webedge/LiquidGeometry.kt tools/rendering-v4/V3LiquidGeometry.kt tools/rendering-v4/GeometryParity.kt -include-runtime -d "$tmp/geometry.jar"
java "$@" -jar "$tmp/geometry.jar"
