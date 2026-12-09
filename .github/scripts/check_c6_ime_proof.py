#!/usr/bin/env python3
"""Fail-closed proof for one unchanged API35 denial test. Never infer a click from JUnit success."""
import argparse
import json
import re
from pathlib import Path

TEST = "refusingTheApprovalDoesNotCreateAFileOrShowVerified(org.ecangi.agent.e2e.LiveWorkspaceAcceptanceTest)"
APP = "org.ignacio.aiagent.trial"
LINE = re.compile(r"^(\d\d-\d\d \d\d:\d\d:\d\d\.\d+)\s+(\d+)\s+(\d+)\s+[VDIWEF]\s+([^:]+):\s*(.*)$")
TRACKER = re.compile(re.escape(APP) + r":([a-fA-F0-9]+): (.*)$")


def examine(raw):
    rows = []
    for number, line in enumerate(raw.splitlines(), 1):
        m = LINE.match(line)
        if m:
            stamp, pid, tid, tag, msg = m.groups()
            rows.append(dict(line=number, time=stamp, pid=pid, tid=tid, tag=tag.strip(), message=msg))
    result = {"test": TEST, "verdict": "REJECTED", "reason": None}

    def fail(reason):
        result["reason"] = reason
        return result

    start = [r for r in rows if r["tag"] == "TestRunner" and r["message"] == "started: " + TEST]
    end = [r for r in rows if r["tag"] == "TestRunner" and r["message"] == "finished: " + TEST]
    if len(start) != 1 or len(end) != 1 or start[0]["line"] >= end[0]["line"]:
        return fail("MISSING_UNIQUE_TEST_INTERVAL")
    result["test_start"], result["test_end"] = start[0], end[0]
    pid = start[0]["pid"]
    in_test = [r for r in rows if start[0]["line"] < r["line"] < end[0]["line"]]
    events = []
    for r in in_test:
        if r["tag"] != "ImeTracker" or r["pid"] != pid:
            continue
        m = TRACKER.fullmatch(r["message"])
        if m:
            events.append(dict(r, token=m[1], event=m[2]))
    shows = [r for r in events if r["event"].startswith("onRequestShow at ORIGIN_CLIENT ")]
    shown = [r for r in events if r["event"] == "onShown"]
    result["show_requests"], result["shown_events"] = shows, shown
    result["show_failures"] = [r for r in events if r["event"].startswith("onFailed")]
    if not shown:
        return fail("NO_ON_SHOWN")
    if not shows:
        return fail("NO_APP_SHOW_REQUEST")
    hides = [r for r in events if r["line"] > shows[0]["line"] and r["event"].startswith("onRequestHide at ORIGIN_CLIENT ")]
    result["first_client_hide"] = hides[0] if hides else None
    if not hides:
        return fail("NO_SEND_HIDE_BOUNDARY")
    valid = [r for r in shown if r["line"] < hides[0]["line"] and any(
        q["token"] == r["token"] and q["line"] < r["line"] for q in shows)]
    if not valid:
        return fail("NO_ON_SHOWN_BEFORE_FIRST_CLIENT_HIDE")
    marker = [r for r in rows if r["tag"] == "C6ImeProof" and r["pid"] == pid]
    result["observer"] = marker
    begin = [r for r in marker if r["message"] == "BEGIN"]
    finish = [r for r in marker if r["message"] == "END"]
    attached = [r for r in marker if r["message"] == "ATTACHED"]
    touches = [r for r in in_test if r["tag"] == "C6ImeProof" and r["pid"] == pid and r["message"].startswith("CHAT_TOUCH_DOWN ")]
    if len(begin) != 1 or len(finish) != 1 or not attached or not touches:
        return fail("MISSING_TOUCH_OBSERVER")
    first = touches[0]
    result["first_chat_touch"] = first
    if not begin[0]["line"] < attached[0]["line"] < first["line"] < finish[0]["line"]:
        return fail("INVALID_OBSERVER_INTERVAL")
    if not re.fullmatch(r"CHAT_TOUCH_DOWN imeVisible=true eventUptimeMs=\d+", first["message"]):
        return fail("IME_NOT_VISIBLE_AT_FIRST_CHAT_TOUCH")
    proven = [r for r in valid if r["tid"] == first["tid"] and r["line"] < first["line"] < hides[0]["line"]]
    if not proven:
        return fail("NO_ON_SHOWN_BEFORE_FIRST_CHAT_TOUCH")
    chosen = proven[-1]
    if any(r["event"] == "onHidden" and chosen["line"] < r["line"] < first["line"] for r in events):
        return fail("IME_HIDDEN_BEFORE_FIRST_CHAT_TOUCH")
    result["proven_show"] = chosen
    result["verdict"], result["reason"] = "PASS", "ON_SHOWN_BEFORE_TOUCH_WITH_VISIBLE_IME"
    return result


def main():
    p = argparse.ArgumentParser()
    p.add_argument("log", type=Path)
    p.add_argument("report", type=Path)
    p.add_argument("--expect-rejected", help="exact expected reason, for immutable historical RED evidence only")
    a = p.parse_args()
    result = examine(a.log.read_text(encoding="utf-8", errors="strict"))
    a.report.parent.mkdir(parents=True, exist_ok=True)
    a.report.write_text(json.dumps(result, indent=2) + "\n", encoding="utf-8")
    print(json.dumps(result, indent=2))
    if a.expect_rejected:
        if result["verdict"] != "REJECTED" or result["reason"] != a.expect_rejected:
            raise SystemExit("Historical RED did not fail for the expected reason")
        print("Expected RED reproduced on original emulator log: " + result["reason"])
    elif result["verdict"] != "PASS":
        raise SystemExit("IME proof rejected: " + str(result["reason"]))


if __name__ == "__main__":
    main()
