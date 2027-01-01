"""Predeclared critical mutants, ephemeral isolated CI only. Never commit mutated bytes."""
from pathlib import Path
import hashlib
import json
import os
import subprocess
import time
import xml.etree.ElementTree as ET

MANIFEST = Path(".github/scripts/dot-final-exam-mutants.json")
ROOT = Path("app/build/test-results/testDebugUnitTest")
assert os.environ.get("GITHUB_ACTIONS") == "true"
assert os.environ.get("GITHUB_REF") == "refs/heads/dot/final-operational-exam-reviewed-20261230"
assert subprocess.check_output(["git", "rev-parse", "HEAD"], text=True).strip() == os.environ["GITHUB_SHA"]
assert not subprocess.check_output(["git", "status", "--porcelain", "--untracked-files=no"])
entries = json.loads(MANIFEST.read_text())
assert [m["id"] for m in entries] == ["M01", "M02", "M03", "M04", "M05"]
for m in entries:
    file = Path(m["path"])
    original = file.read_bytes()
    assert hashlib.sha256(original).hexdigest() == m["source_sha256"] and original.count(m["before"].encode()) == 1

def execute(ms, mutated=False):
    # Every execution must create fresh XML from the exact named methods, never old or duplicate receipts.
    files = {ROOT / f"TEST-{m['test_class']}.xml" for m in ms}
    for xml in files:
        if xml.exists():
            xml.unlink()
    started = time.time()
    cmd = ["gradle", "--no-daemon", "--max-workers=2", ":app:testDebugUnitTest"]
    for m in ms:
        cmd += ["--tests", f"{m['test_class']}.{m['test_method']}"]
    run = subprocess.run(cmd, check=False)
    assert (run.returncode != 0) == mutated, ("wrong Gradle outcome", run.returncode, mutated)
    for m in ms:
        xml = ROOT / f"TEST-{m['test_class']}.xml"
        if not xml.is_file() or xml.stat().st_mtime < started - 1:
            raise RuntimeError(f"{m['id']}: no fresh XML, NOT killed")
        raw = xml.read_bytes()
        matches = [t for t in ET.fromstring(raw).iter("testcase")
                   if t.get("classname") == m["test_class"] and t.get("name") == m["test_method"]]
        assert len(matches) == 1, (m["id"], "missing or duplicate exact witness")
        t = matches[0]
        assert t.find("error") is None and t.find("skipped") is None, (m["id"], "error/skip is not kill")
        failed = t.find("failure")
        if mutated:
            assert failed is not None, (m["id"], "survived")
            details = " ".join([failed.get("type", ""), failed.get("message", ""), failed.text or ""])
            assert "AssertionError" in details, (m["id"], "NOT behavioral assertion failure")
            print("FINAL_MUTANT_KILLED", m["id"], m["test_class"], m["test_method"],
                  hashlib.sha256(raw).hexdigest(), failed.get("message"), flush=True)
        else:
            assert failed is None
            print("FINAL_MUTANT_CONTROL_PASS", m["id"], m["test_class"], m["test_method"],
                  hashlib.sha256(raw).hexdigest(), flush=True)

execute(entries)
for m in entries:
    p = Path(m["path"])
    original = p.read_bytes()
    before, after = m["before"].encode(), m["after"].encode()
    assert original.count(before) == 1 and hashlib.sha256(original).hexdigest() == m["source_sha256"]
    try:
        p.write_bytes(original.replace(before, after, 1))
        execute([m], mutated=True)
    finally:
        p.write_bytes(original)
        assert p.read_bytes() == original
        subprocess.run(["git", "diff", "--exit-code", "--", str(p)], check=True)
        print("FINAL_MUTANT_RESTORED", m["id"], hashlib.sha256(original).hexdigest(), flush=True)
execute(entries)
assert not subprocess.check_output(["git", "status", "--porcelain", "--untracked-files=no"])
print("FINAL_CRITICAL_MUTANTS_KILLED", len(entries), "OF", len(entries))
