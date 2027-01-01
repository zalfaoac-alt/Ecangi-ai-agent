#!/usr/bin/env bash
# Only the dedicated GitHub-hosted fresh Android emulator. No customer installation.
set -euo pipefail
app=org.ignacio.aiagent
[[ "${GITHUB_ACTIONS:-}" == true && "${RUNNER_ENVIRONMENT:-}" == github-hosted ]]
[[ "$(adb shell getprop ro.kernel.qemu | tr -d '\r')" == 1 ]]
api="$(adb shell getprop ro.build.version.sdk | tr -d '\r')"
[[ "$api" == 34 || "$api" == 35 ]]
# Refuse if app or test app already exists; this proof is not applicable on an existing installation.
if adb shell pm list packages | tr -d '\r' | grep -Eq '^package:org\.ignacio\.aiagent(\.test)?$'; then
  echo "Dedicated G02 requires a fresh emulator without either installed package." >&2
  exit 1
fi
# Only extract account counts, NEVER account details.
counts="$(adb shell dumpsys account | tr -d '\r' | sed -nE 's/^[[:space:]]*Accounts: ([0-9]+)[[:space:]]*$/\1/p')"
[[ -n "$counts" ]]
if grep -qv '^0$' <<<"$counts"; then echo "G02 denied: emulator has accounts." >&2; exit 1; fi
echo "G02_FRESH_EMPTY_ACCOUNTS_VERIFIED API=$api"
echo "sdk.dir=$ANDROID_HOME" > local.properties
# Emulator test packages only. No APK delivered/published/uploaded.
gradle --no-daemon --max-workers=2 :app:installDebug :app:installDebugAndroidTest --stacktrace
# Rooted emulator firewall, not phone. No global outbound permission or production credential changes.
adb root
adb wait-for-device
[[ "$(adb shell id -u | tr -d '\r')" == 0 ]]
[[ "$(adb shell getprop ro.kernel.qemu | tr -d '\r')" == 1 ]]
test_pkg="$(adb shell pm list instrumentation | tr -d '\r' | sed -nE 's/^instrumentation:([^/]+)\/androidx\.test\.runner\.AndroidJUnitRunner \(target=org\.ignacio\.aiagent\)$/\1/p')"
[[ "$test_pkg" == "$app.test" ]]
package_uid() {
  adb shell cmd package list packages -U | tr -d '\r' | awk -v p="package:$1" '$1==p {sub(/^uid:/,"",$2);print $2}'
}
target_uid="$(package_uid "$app")"; test_uid="$(package_uid "$test_pkg")"
[[ "$target_uid" =~ ^[0-9]+$ && "$test_uid" =~ ^[0-9]+$ ]]
[[ "$target_uid" -ge 10000 && "$test_uid" -ge 10000 ]]
for uid in $(printf '%s\n' "$target_uid" "$test_uid" | sort -u); do
  for family in iptables ip6tables; do
    adb shell "$family" -w 5 -I OUTPUT 1 -m owner --uid-owner "$uid" -j REJECT
    adb shell "$family" -w 5 -C OUTPUT -m owner --uid-owner "$uid" -j REJECT
    echo "G02_EGRESS_BLOCKED $family uid=$uid"
  done
done
# Both UID-specific reject rules MUST be present before the test creates its fake provider/key.
# A subsequent reinstall with different UID is detected by the test's actual Process.myUid / test application uid.
trap 'adb logcat -d -v threadtime > g02-logcat.txt || true' EXIT
adb logcat -c
gradle --no-daemon --max-workers=2 :app:connectedDebugAndroidTest \
  -Pandroid.injected.androidTest.leaveApksInstalledAfterRun=true \
  -Pandroid.testInstrumentationRunnerArguments.class=org.ecangi.agent.e2e.OperationalHarmonyJourneyDeviceTest \
  -Pandroid.testInstrumentationRunnerArguments.eagleG02Firewall=verified-before-instrumentation \
  "-Pandroid.testInstrumentationRunnerArguments.eagleG02TargetUid=$target_uid" \
  "-Pandroid.testInstrumentationRunnerArguments.eagleG02TestUid=$test_uid" --stacktrace
adb logcat -d -v threadtime > g02-logcat.txt
# Fail closed if any rule is missing after instrumentation, not just before.
for uid in $(printf '%s\n' "$target_uid" "$test_uid" | sort -u); do
  for family in iptables ip6tables; do
    adb shell "$family" -w 5 -C OUTPUT -m owner --uid-owner "$uid" -j REJECT
    echo "G02_EGRESS_STILL_BLOCKED $family uid=$uid"
  done
done
python3 - <<'PYCODE'
import hashlib,pathlib,xml.etree.ElementTree as ET
rows=[]
for file in pathlib.Path('app/build/outputs/androidTest-results/connected').rglob('TEST-*.xml'):
    for test in ET.parse(file).getroot().iter('testcase'):
        rows.append((test.get('classname'),test.get('name'),next((x for x in ('failure','error','skipped') if test.find(x) is not None),'passed')))
        print('G02_CASE',rows[-1],hashlib.sha256(file.read_bytes()).hexdigest())
assert rows==[('org.ecangi.agent.e2e.OperationalHarmonyJourneyDeviceTest','ownerJourneyPreservesProofFromChatThroughLearningCommitmentPredictionAndStop','passed')],rows
log=pathlib.Path('g02-logcat.txt').read_text(errors='replace')
ordered=['P15_P16_P17_EXECUTED','LEARNED_CONTEXT_AND_CHAT_PERSISTED','COMMITMENT_REAL_WORKER_AND_PRIVATE_NOTIFICATION','PREDICTION_SAME_SOURCE_AND_STOP_FENCE','JOURNEY_COMPLETE','CLEANUP_VERIFIED']
last=-1
for mark in ordered:
    lines=[line for line in log.splitlines() if 'I EAGLE_G02: '+mark in line]
    assert len(lines)==1,(mark,len(lines))
    at=log.index(lines[0])
    assert at>last,mark
    last=at
    print('G02_OBSERVED',lines[0])
print('G02_EXACT_JOURNEY_PASS',hashlib.sha256(log.encode()).hexdigest())
PYCODE
