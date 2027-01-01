"""Fail closed on missing or skipped required JUnit evidence for remediation builds."""
import argparse
from collections import Counter
from pathlib import Path
import sys
from xml.etree import ElementTree as ET


EXAM = ("org.ecangi.agent.exam.EagleExamTest", "realAgentAgainstTheSpecification")
UNIT_REQUIRED = {
    ("org.ecangi.agent.iaaa.screen.ScreenPolicyTest", "stoppedRequestCannotEnterItsBodyAndResumeAllowsNewWork"),
    ("org.ecangi.agent.iaaa.screen.ScreenTargetFreshnessTest", "typingCannotReuseAnElementFromAnotherWindowOrPackage"),
    ("org.ecangi.agent.iaaa.phone.PhoneIntentsTest", "historicalAlarmTextNeverAuthorizesAnUnboundAcknowledgment"),
    ("org.ecangi.agent.iaaa.deepmemory.MemoryRestoreJournalTest", "restoreCarriesFactsSummariesAndProjectsThroughARealFileRetry"),
    ("org.ecangi.agent.iaaa.photos.PhotoVisionApprovalTest", "actualApprovalNamesDestinationAndDenialSendsNothing"),
}
UNIT_REQUIRED.update({
    ("org.ecangi.agent.iaaa.screen.ScreenActivitySignalTest", "activeAndRecentAreDistinctAndExpireWithoutClaimingSuccess"),
    ("org.ecangi.agent.iaaa.screen.ScreenActivitySignalTest", "switchingAppAndStoppingHideTheMarkerAndIgnoreLateFinish"),
    ("org.ecangi.agent.iaaa.screen.ScreenActivitySignalTest", "lateCompletionCannotEndNewWorkAndLostCallbackCannotKeepTheLightOn"),
    ("org.ecangi.agent.iaaa.screen.ScreenActivityLightTest", "aLightIsNeverInteractive"),
})
ANDROID_REQUIRED = {
    ("org.ecangi.agent.e2e." + cls, method)
    for cls, methods in {
        "RemediationStartupStopTest": ("actualLauncherShowsAChatControl", "stoppedChatCannotPrepareAnAttachment"),
        "AlarmAuthorizationAcceptanceTest": ("oneRequestCannotDispatchASecondAlarm", "onlyTheAuthorizedClockIntentLeavesTheNativeTool"),
        "LiveWorkspaceAcceptanceTest": (
            "existingFileIsNotOverwrittenOrReportedAsSuccess", "refusingTheApprovalDoesNotCreateAFileOrShowVerified",
            "pendingApprovalDismissesTheQuestionLadderBeforeAnySecondWrite", "newApprovalClosesReadOnlyDetailsBeforeAnySecondWrite",
            "indexedSourceLabelNeverDisplaysItsSyntheticStatusOrPrivatePayload", "realSavedBytesAppearAsVerifiedOnlyAfterExplicitApproval",
        ),
    }.items()
    for method in methods
}
ANDROID_REQUIRED.add(("org.ecangi.agent.iaaa.photos.PhotoDestinationAndroidTest",
                      "exactMediaUriReflectsARealMovedFileAndNoOpDoesNotCountAsMove"))

STATES = {"failure": "failures", "error": "errors", "skipped": "skipped"}


ANDROID_REQUIRED.update({
    ("org.ecangi.agent.e2e.DeepMemoryFailedWriteTest", "failedEditKeepsDraftOpenAndStoredTruthUnchanged"),
    ("org.ecangi.agent.e2e.DeepMemoryFailedWriteTest", "sameEditSucceedsOnceKeyIsBack"),
})

ANDROID_REQUIRED.add(("org.ecangi.agent.iaaa.execution.TaskDispatchAndroidTest",
                      "sealedDispatchFenceSurvivesReplacingOnlyTheTaskSnapshot"))

ANDROID_REQUIRED.update({
    ("org.ecangi.agent.e2e.EagleVisualHomeAcceptanceTest", "opensOnNavyWorkspaceWithPhotoEntryPoints"),
    ("org.ecangi.agent.e2e.PersistentTaskVisibilityAcceptanceTest", "durableTaskCompletionAndActualToolResultAppearWithoutNotification"),
    ("org.ecangi.agent.e2e.PersistentTaskVisibilityAcceptanceTest", "completedButUnverifiedWorkNeverFillsTheHomeProgressBar"),
})

COUNT_FIELDS = ("tests", "failures", "errors", "skipped")


def check_counts(element, counts, path, issues, required):
    for field in COUNT_FIELDS:
        value = element.get(field)
        if value is None and not required:
            continue
        try:
            matches = value is not None and int(value) == counts[field]
        except ValueError:
            matches = False
        if not matches:
            issues.append(f"{path.name}: inconsistent or missing JUnit {element.tag} {field} count")


def check_suite_markup(suite, path, issues):
    # Gradle and Android emit testcase, properties/property and textual logs.
    # A nested suite/outcome under an arbitrary or metadata element is not evidence.
    for child in suite:
        if child.tag == "testcase":
            continue
        if child.tag == "properties":
            valid = all(item.tag == "property" and not len(item) for item in child)
        elif child.tag in {"system-out", "system-err"}:
            valid = not len(child)
        else:
            valid = False
        if not valid:
            issues.append(f"{path.name}: unexpected or nested JUnit suite markup: {child.tag}")


def read_result(root):
    cases, issues = {}, []
    for path in sorted(root.rglob("TEST-*.xml")):
        xml = ET.parse(path).getroot()
        suites = [xml] if xml.tag == "testsuite" else xml.findall("testsuite") if xml.tag == "testsuites" else []
        if not suites:
            issues.append(f"{path.name}: no JUnit suite")
        if xml.tag == "testsuites" and any(child.tag != "testsuite" for child in xml):
            issues.append(f"{path.name}: unexpected JUnit testsuites envelope markup")
        aggregate = Counter()
        for suite in suites:
            check_suite_markup(suite, path, issues)
            counts = Counter()
            for t in suite.findall("testcase"):
                key = t.get("classname", ""), t.get("name", "")
                if not all(key) or key in cases:
                    issues.append(f"missing or duplicate test identity: {key!r}")
                counts["tests"] += 1
                marks = [STATES[e.tag] for e in t if e.tag in STATES]
                # Only direct standard JUnit outcome/text elements are evidence.
                # An unknown element or nested marker must never turn into a pass.
                unexpected = [e.tag for e in t if e.tag not in STATES and e.tag not in {"system-out", "system-err"}]
                nested = any(len(e) for e in t)
                if unexpected or nested:
                    issues.append(f"unexpected or nested testcase markup: {key!r}")
                if len(marks) > 1:
                    issues.append(f"multiple outcomes: {key!r}")
                outcome = "invalid" if unexpected or nested or len(marks) > 1 else marks[0] if marks else "passed"
                cases[key] = outcome
                counts[outcome] += 1
            check_counts(suite, counts, path, issues, required=True)
            aggregate.update(counts)
        if xml.tag == "testsuites":
            check_counts(xml, aggregate, path, issues, required=False)
    if not cases:
        issues.append("no JUnit test cases found")
    return cases, issues


def assess(root, required, allowed_skips=()):
    cases, issues = read_result(root)
    for key in sorted(required):
        if cases.get(key) != "passed":
            issues.append(f"required test did not pass: {'.'.join(key)}")
    for key, outcome in sorted(cases.items()):
        if outcome != "passed" and not (outcome == "skipped" and key in allowed_skips):
            issues.append(f"{outcome}: {'.'.join(key)}")
    return Counter(cases.values()), issues


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("mode", choices=("unit", "android"))
    parser.add_argument("reports", type=Path)
    args = parser.parse_args()
    if args.mode == "unit":
        passed, issues = assess(args.reports, UNIT_REQUIRED, {EXAM})
    else:
        passed, issues = assess(args.reports, ANDROID_REQUIRED)
    for issue in issues:
        print(issue, file=sys.stderr)
    print(f"JUnit {args.mode}: {passed['passed']} passed; {passed['skipped']} skipped; "
          f"{passed['failures']} failed; {passed['errors']} errors.")
    if args.mode == "unit" and passed["skipped"] and not issues:
        print("The one permitted live-provider exam remains NOT TESTED, not passed.")
    return int(bool(issues))


if __name__ == "__main__":
    sys.exit(main())
