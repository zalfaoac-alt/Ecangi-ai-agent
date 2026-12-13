"""Keep per-run Stop evidence and a machine-readable observation without changing CI verdicts."""
import json
import os
from pathlib import Path
import re
import sys
import xml.etree.ElementTree as ET

TEST = "stopDuringPendingModelRequestNeverShowsLaterAnswer"
CLASS = "org.ecangi.agent.e2e.ChatEndToEndTest"
MARK = re.compile(r"\bEagleStopEvidence\s*:\s*(BEGIN|FAIL|END) ([0-9a-f-]{36})\b")


def collect(raw, junit, out):
    observations = []
    for xml in sorted(junit.rglob("*.xml")):
        try:
            tests = ET.parse(xml).iter("testcase")
            for case in tests:
                if case.get("classname") != CLASS or case.get("name") != TEST:
                    continue
                failure = case.find("failure")
                if failure is None:
                    failure = case.find("error")
                status = "FAIL" if failure is not None else ("NOT_TESTED" if case.find("skipped") is not None else "PASS")
                observations.append((status, failure.text if failure is not None else None))
        except ET.ParseError:
            continue  # Gradle's XML remains authoritative; a missing observation is not PASS.
    buffered = {}
    active = {}
    failed = set()
    ended = set()
    if raw.is_file():
        with raw.open(encoding="utf-8", errors="replace") as stream:
            for line in stream:
                mark = MARK.search(line)
                if mark and mark[1] == "BEGIN":
                    active[mark[2]] = []
                    buffered[mark[2]] = active[mark[2]]
                for rows in active.values():
                    rows.append(line)
                if mark and mark[1] == "FAIL":
                    failed.add(mark[2])
                if mark and mark[1] == "END":
                    ended.add(mark[2])
                    active.pop(mark[2], None)
    status, stack = observations[0] if len(observations) == 1 else ("NOT_TESTED", None)
    if status == "FAIL" and not failed:
        failed.update(buffered)
    out.mkdir(parents=True, exist_ok=True)
    gaps = []
    if failed and failed <= buffered.keys():
        for case_id in sorted(failed):
            (out / f"{case_id}-logcat.txt").write_text("".join(buffered[case_id]), encoding="utf-8")
            if case_id not in ended:
                gaps.append("LOGCAT_END_MISSING")
    elif status == "FAIL" or failed:
        gaps.append("LOGCAT_START_MISSING")
    if status == "FAIL" and stack:
        (out / "junit-exception.txt").write_text(stack, encoding="utf-8")
    elif status == "FAIL":
        gaps.append("JUNIT_STACK_MISSING")
    if len(observations) != 1:
        gaps.append("JUNIT_OBSERVATION_MISSING_OR_AMBIGUOUS")
    (out / "regression-observation.json").write_text(json.dumps({
        "regression": "android.stop-late-answer", "status": status,
        "commit": os.environ.get("GITHUB_SHA"), "run": os.environ.get("GITHUB_RUN_ID"),
        "job": os.environ.get("GITHUB_JOB"), "attempt": os.environ.get("GITHUB_RUN_ATTEMPT"),
        "api": os.environ.get("EAGLE_TEST_API"), "evidence_gaps": sorted(set(gaps)),
    }, indent=2) + "\n", encoding="utf-8")


if __name__ == "__main__":
    collect(*(Path(item) for item in sys.argv[1:4]))
