#!/usr/bin/env bash
set -euo pipefail
kind="$1"
root="$PWD"
out="$root/evidence"
mkdir -p "$out"
cd candidate
python3 .github/scripts/stage_gate_evidence.py checkout "$CANDIDATE_SHA"
test "$(git rev-parse HEAD^{tree})" = "$CANDIDATE_TREE"
printf '%s\n' "$CANDIDATE_SHA" "$CANDIDATE_TREE" "$GITHUB_SHA" "$GITHUB_RUN_ID" "$GITHUB_RUN_ATTEMPT" "$kind" > "$out/identity.txt"
echo "sdk.dir=$ANDROID_HOME" > local.properties
init_dir="${GRADLE_USER_HOME:-$HOME/.gradle}/init.d"
mkdir -p "$init_dir"
install -m 0644 "$root/.github/aud01/mirror.init.gradle" "$init_dir/aud01-mirror.gradle"
sha256sum "$root/.github/aud01/mirror.init.gradle" > "$out/mirror.sha256"
if [[ "$kind" == jvm ]]; then
  result=0
  gradle --no-daemon --max-workers=2 '-Dorg.gradle.jvmargs=-Xmx4096m -Dfile.encoding=UTF-8' :app:testDebugUnitTest :app:lintDebug --stacktrace || result=$?
  if [[ -d app/build/test-results/testDebugUnitTest ]]; then cp -a app/build/test-results/testDebugUnitTest "$out/"; fi
  find app/build/reports -maxdepth 1 -type f -name 'lint-results-debug.*' -exec cp {} "$out/" \; || true
  python3 .github/scripts/stage_gate_evidence.py checkout "$CANDIDATE_SHA"
  if (( result != 0 )); then exit "$result"; fi
  python3 .github/scripts/check_junit_evidence.py unit app/build/test-results/testDebugUnitTest
  python3 -c 'import sys,xml.etree.ElementTree as E; assert not [x for x in E.parse(sys.argv[1]).iter("issue") if x.get("severity") in ("Error","Fatal")]' "$out/lint-results-debug.xml"
  exit 0
fi
api="$(adb shell getprop ro.build.version.sdk | tr -d '\r\n')"
printf '%s\n' "$api" > "$out/android-api.txt"
if [[ "$kind" == ime ]]; then
  test "$api" = 35
  adb shell settings put secure show_ime_with_hard_keyboard 1
  adb shell settings get secure default_input_method > "$out/default-ime.txt"
fi
xml=app/build/outputs/androidTest-results/connected
native=0
bash .github/scripts/run-remediation-emulator.sh || native=$?
if [[ -d "$xml" ]]; then cp -a "$xml" "$out/native"; fi
if [[ -d ui-evidence ]]; then cp -a ui-evidence "$out/"; fi
native_gate=0
python3 .github/scripts/check_junit_evidence.py android "$xml" || native_gate=$?
python3 - <<'PY' || native_gate=1
from pathlib import Path
import struct
base=Path("ui-evidence/ignacio-ui-screenshots")
names=("actualLauncherShowsAChatControl_remediation_launcher_ready.png",
       "opensOnNavyWorkspaceWithRealVoiceAndPhotoEntryPoints_eagle_navy_home_and_actions.png",
       "referenceDockShowsTheFiveNativeControlsAndFocussesTheComposer_reference_action_dock.png",
       "realSavedBytesAppearAsVerifiedOnlyAfterExplicitApproval_workspace_verified_real_text.png",
       "durableTaskCompletionAndActualToolResultAppearWithoutNotification_home_task_verified_progress.png",
       "durableTaskCompletionAndActualToolResultAppearWithoutNotification_persistent_task_real_receipt.png")
for name in names:
    raw=(base/name).read_bytes()
    assert len(raw)>=45 and raw[:8]==b"\x89PNG\r\n\x1a\n" and raw[8:16]==b"\x00\x00\x00\x0dIHDR" and all(struct.unpack(">II",raw[16:24])) and raw[-12:]==b"\x00\x00\x00\x00IEND\xae\x42\x60\x82",name
PY
native_app=app/build/outputs/apk/debug/app-debug.apk
test -f "$native_app"
apk_sha="$(sha256sum "$native_app" | cut -d' ' -f1)"
printf '%s\n' "$apk_sha" > "$out/candidate-apk.sha256"
testfile=app/src/androidTest/java/org/ecangi/agent/e2e
for fixture in D2OriginalGoalOperationAcceptanceTest D2Audit01PlannerRedTest D2Audit01RealImeTest; do
  test ! -e "$testfile/$fixture.kt"
  cp "$root/.github/aud01/$fixture.kt" "$testfile/$fixture.kt"
done
sha256sum "$testfile"/D2Audit01*.kt "$testfile"/D2OriginalGoalOperationAcceptanceTest.kt > "$out/test-overlay.sha256"
python3 .github/scripts/stage_gate_evidence.py checkout "$CANDIDATE_SHA"
probe() {
  local label="$1" class="$2" status=0
  rm -rf -- "$xml"
  gradle --no-daemon :app:connectedDebugAndroidTest \
    -Pandroid.injected.androidTest.leaveApksInstalledAfterRun=true \
    -Pandroid.testInstrumentationRunnerArguments.class="org.ecangi.agent.e2e.$class" \
    --stacktrace || status=$?
  if [[ -d "$xml" ]]; then cp -a "$xml" "$out/$label"; fi
  printf '%s=%s\n' "$label" "$status" >> "$out/results.txt"
  return "$status"
}
printf 'native=%s\nnative_evidence=%s\n' "$native" "$native_gate" > "$out/results.txt"
extra=0
probe operation-ui D2OriginalGoalOperationAcceptanceTest || extra=1
if [[ "$kind" == ime ]]; then
  probe ime D2Audit01RealImeTest || extra=1
  adb logcat -d -v threadtime -s D2Audit01Ime:I > "$out/ime.log"
  grep -q 'software_ime_visible=true' "$out/ime.log" || extra=1
fi
# Planner admission RED is a separate historical diagnostic, outside this presentation-only acceptance.
adb pull /sdcard/Android/data/org.ignacio.aiagent/files/ignacio-ui-screenshots/. "$out/operation-screenshots" || true
adb logcat -d -b crash -v threadtime > "$out/crash.log" || true
test "$apk_sha" = "$(sha256sum "$native_app" | cut -d' ' -f1)"
rm "$testfile"/D2Audit01{PlannerRed,RealIme}Test.kt "$testfile/D2OriginalGoalOperationAcceptanceTest.kt"
python3 .github/scripts/stage_gate_evidence.py checkout "$CANDIDATE_SHA"
if (( native != 0 || native_gate != 0 || extra != 0 )); then exit 1; fi
