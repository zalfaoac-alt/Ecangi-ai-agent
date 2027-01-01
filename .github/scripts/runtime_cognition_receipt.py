"""Evidence and strict exact-JUnit subgate for the frozen run; not independent or all-100 acceptance."""
import collections
import hashlib
import json
import os
import pathlib
import subprocess
import xml.etree.ElementTree as ET

root = pathlib.Path("app/build/test-results/testDebugUnitTest")
rows = {}
counts = collections.Counter()
for file in sorted(root.glob("TEST-*.xml")):
    xml_hash = hashlib.sha256(file.read_bytes()).hexdigest()
    for test in ET.parse(file).getroot().findall("testcase"):
        status = next((s for s in ("failure", "error", "skipped") if test.find(s) is not None), "passed")
        key = test.get("classname", "") + "#" + test.get("name", "").removesuffix("()")
        if key in rows:
            raise ValueError("Duplicate test identity: " + key)
        rows[key] = (status, xml_hash, test.get("time"))
        counts[status] += 1
sha = subprocess.check_output(["git", "rev-parse", "HEAD"], text=True).strip()
assert sha == os.environ["GITHUB_SHA"]
print("RUNTIME_EXACT_SHA", sha)
print("RUNTIME_JUNIT_COUNTS", json.dumps(counts, sort_keys=True))
# No result text or test stdout: identity/status hashes permit exact baseline comparison.
digests = sorted(hashlib.sha256((key + "#" + evidence[0]).encode()).hexdigest() for key, evidence in rows.items())
for start in range(0, len(digests), 24):
    print("RUNTIME_IDENTITY_HASHES", " ".join(digests[start:start+24]))
# Only verified runtime wiring permits the structured audit to start. Other tests remain separate evidence.
entry = [
 "org.ecangi.agent.iaaa.cognitionruntime.CognitionModuleTest#actualOrchestratorRoutesTheOwnerQuestionThroughP15WithoutTools",
 "org.ecangi.agent.iaaa.cognitionruntime.CognitionModuleTest#currentP15DecisiveRefutationReachesP16WithoutReadingOtherProjects",
 "org.ecangi.agent.cleanv2.SessionToolApprovalTest#cognitionApprovalShowsOnlyTheOwnersActualQuestionAndLabCanBeDenied",
]
entry_pass = counts["passed"] > 5856 and counts["failure"] == counts["error"] == 0 and \
    all(rows.get(k, ("missing",))[0] == "passed" for k in entry)
print("RUNTIME_ENTRY_TESTS_PASS", entry_pass)
plan = json.loads(pathlib.Path(".github/scripts/runtime-cognition-audit100.json").read_text())
exact = [audit for audit in plan if audit["method"] == "EXACT_JUNIT"]
assert len(exact) == 88 and len({a["id"] for a in exact}) == 88 and len({a["selector"] for a in exact}) == 88
audit_failures = []
for audit in exact:
    key = audit["selector"]
    evidence = rows.get(key, ("missing", None, None))
    state = evidence[0] if entry_pass else "NOT_RUN_ENTRY_GATE"
    if state != "passed": audit_failures.append((audit["id"], state))
    print("RUNTIME_AUDIT_EVIDENCE", json.dumps({
        "id": audit["id"], "state": state, "test": key,
        "xml_sha256": evidence[1], "seconds": evidence[2]
    }, ensure_ascii=False))
# Measurements are separate from the official review-bound ratchet. Never re-pin a baseline here.
quality = pathlib.Path(".github/quality/ratchet-baseline.json")
baseline_pin = quality.with_suffix(".sha256").read_text().strip()
assert hashlib.sha256(quality.read_bytes()).hexdigest() == baseline_pin
before = json.loads(quality.read_text())
detekt = pathlib.Path("app/build/reports/detekt/detekt.xml")
if detekt.is_file():
    xml = ET.parse(detekt).getroot()
    detekt_counts = collections.Counter(e.get("source") for f in xml.findall("file") for e in f.findall("error"))
    print("RUNTIME_DETEKT_COUNTS", json.dumps(detekt_counts, sort_keys=True))
    print("RUNTIME_DETEKT_RULE_EXCESS", json.dumps({k: [v, before["detekt"].get(k, 0)]
        for k,v in detekt_counts.items() if v > before["detekt"].get(k, 0)}, sort_keys=True))
kover = pathlib.Path("app/build/reports/kover/reportDebug.xml")
if kover.is_file():
    print("RUNTIME_KOVER", json.dumps({e.get("type"): [e.get("covered"), e.get("missed")]
        for e in ET.parse(kover).getroot().findall("counter")}, sort_keys=True))
lint = pathlib.Path("app/build/reports/lint-results-debug.xml")
if lint.is_file():
    print("RUNTIME_LINT", json.dumps(collections.Counter(e.get("severity") for e in ET.parse(lint).getroot().findall("issue"))))

# The 12 source/external gates are not claimed here. A missing exact selector or failed entry MUST be a red subgate.
print("RUNTIME_EXACT_JUNIT_GATE", "PASS" if entry_pass and not audit_failures else "FAIL",
      "exact", len(exact), "non_green", len(audit_failures), "external_or_source", len(plan) - len(exact))
if not entry_pass or audit_failures:
    raise SystemExit("Runtime exact JUnit subgate failed: " + json.dumps(audit_failures))
