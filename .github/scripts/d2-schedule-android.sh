#!/usr/bin/env bash
set -euo pipefail
result=0
gradle --no-daemon :app:connectedDebugAndroidTest \
  -Pandroid.injected.androidTest.leaveApksInstalledAfterRun=true \
  -Pandroid.testInstrumentationRunnerArguments.class=org.ecangi.agent.e2e.D2ScheduleNotificationAcceptanceTest \
  --stacktrace || result=$?
adb logcat -d -b crash -v threadtime > d2-android-evidence/crash.log || true
adb logcat -d -v threadtime -s D2ScheduleClock:I > d2-android-evidence/clock.log || true
adb shell dumpsys alarm | grep -F "org.ignacio.aiagent" > d2-android-evidence/alarm-registry.log || true
if [[ "$result" -ne 0 ]]; then exit "$result"; fi
python3 - <<'CHECK'
from pathlib import Path
from xml.etree import ElementTree as E
found = [t for p in Path('app/build/outputs/androidTest-results/connected').rglob('TEST-*.xml')
         for t in E.parse(p).iter('testcase')
         if t.attrib.get('classname') == 'org.ecangi.agent.e2e.D2ScheduleNotificationAcceptanceTest']
assert len(found) == 2 and {t.attrib.get('name') for t in found} == {
    'receiverPostsRealNotificationAndPersistsCompletionButNotForCancelledEntry',
    'systemAlarmPostsAtOrAfterTheRequestedMinuteAndSkipsCancelledAlarm',
}
assert all(not {'failure', 'error', 'skipped'}.intersection(k.tag for k in t) for t in found)
CHECK
