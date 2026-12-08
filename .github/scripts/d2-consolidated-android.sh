#!/usr/bin/env bash
set -euo pipefail
out=d2-android-evidence
xml=app/build/outputs/androidTest-results/connected
run_case() {
  local name="$1" script="$2" reports="${3:-}" status=0
  if [[ -n "$reports" ]]; then rm -rf -- "$xml"; fi
  bash "$script" || status=$?
  if [[ -n "$reports" && -d "$xml" ]]; then
    mkdir -p "$out/$reports"
    cp -a "$xml/." "$out/$reports/" || status=1
  fi
  printf '%s=%d\n' "$name" "$status" | tee -a "$out/step-exit-status.txt"
}
run_case native .github/scripts/run-remediation-emulator.sh native-junit
run_case goal .github/scripts/d2-original-goal-android.sh goal-junit
run_case schedule .github/scripts/d2-schedule-android.sh schedule-junit
run_case reboot .github/scripts/d2-schedule-reboot.sh
run_case timezone .github/scripts/d2-schedule-timezone.sh
run_case permission .github/scripts/d2-schedule-permission.sh
test "$(wc -l < "$out/step-exit-status.txt")" -eq 6
if grep -Ev '^[a-z]+\=0$' "$out/step-exit-status.txt"; then exit 1; fi
python3 - <<'PY'
from pathlib import Path
from xml.etree import ElementTree as ET
root = Path("d2-android-evidence/goal-junit")
cases = [c for p in root.rglob("TEST-*.xml") for c in ET.parse(p).iter("testcase")]
assert len(cases) == 1
(c,) = cases
assert c.get("classname") == "org.ecangi.agent.e2e.D2OriginalGoalOperationAcceptanceTest"
assert c.get("name") == "matchingGoalTitlesStillShowTheActualExecutedOperationAndResult"
assert not {x.tag for x in c} & {"error", "failure", "skipped"}
PY
