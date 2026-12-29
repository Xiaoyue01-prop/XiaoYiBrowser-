#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
python3 security-eval/RecoveryPolicyTest.py
python3 security-eval/RecoveryMenuPlacementTest.py
