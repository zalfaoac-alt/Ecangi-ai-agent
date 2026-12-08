#!/usr/bin/env bash
set -euo pipefail
result=0
gradle --no-daemon :app:connectedDebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=org.ecangi.agent.e2e.D2ScheduleNotificationAcceptanceTest \
  --stacktrace || result=$?
adb logcat -d -b crash -v threadtime > d2-android-evidence/crash.log || true
if [[ "$result" -ne 0 ]]; then exit "$result"; fi
python3 - <<'CHECK'
from pathlib import Path
from xml.etree import ElementTree as E
found = [t for p in Path('app/build/outputs/androidTest-results/connected').rglob('TEST-*.xml')
         for t in E.parse(p).iter('testcase')
         if t.attrib.get('classname') == 'org.ecangi.agent.e2e.D2ScheduleNotificationAcceptanceTest']
assert len(found) == 1 and found[0].attrib.get('name') == 'receiverPostsRealNotificationAndPersistsCompletionButNotForCancelledEntry'
assert not {'failure', 'error', 'skipped'}.intersection(k.tag for k in found[0])
CHECK
