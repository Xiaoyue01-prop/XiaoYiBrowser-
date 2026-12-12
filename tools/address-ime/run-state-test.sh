#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../.."
jar=$(mktemp --suffix=.jar)
trap 'rm -f "$jar"' EXIT
kotlinc app/src/main/java/com/example/webedge/AddressImeMotion.kt tools/address-ime/StateTest.kt -include-runtime -d "$jar"
java -jar "$jar"
