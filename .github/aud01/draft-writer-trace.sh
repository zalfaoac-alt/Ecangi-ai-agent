#!/usr/bin/env bash
set -euo pipefail
adb logcat -c
trap 'adb logcat -d -v threadtime -s EagleDraftWriter:I TestRunner:I > d2-android-evidence/draft-writer.log || true' EXIT
bash .github/scripts/run-remediation-emulator.sh
