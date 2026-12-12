#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../.."
jar=$(mktemp --suffix=.jar)
trap 'rm -f "$jar"' EXIT
kotlinc tools/adaptive-viewport/host/*.kt app/src/main/java/com/example/webedge/AdaptiveViewport{Policy,Controller}.kt -include-runtime -d "$jar"
java -jar "$jar"
