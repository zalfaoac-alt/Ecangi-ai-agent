"""Execute exact original five quality gate commands, pinned before the exam."""
from pathlib import Path
import hashlib
import json
import subprocess

plan = json.loads(Path(".github/scripts/dot-final-exam-quality.json").read_text())
raw = Path(".github/workflows/quality-gate.yml").read_bytes()
assert hashlib.sha256(raw).hexdigest() == plan["original_workflow_sha256"]
assert len(plan["checks"]) == 5
for i, check in enumerate(plan["checks"], 1):
    assert check["name"].startswith(f"Check {i}")
    assert hashlib.sha256(check["command"].encode()).hexdigest() == check["sha256"]
    print(f"FINAL_ORIGINAL_CHECK{i}_SHA256", check["sha256"], flush=True)
    subprocess.run(["bash", "-c", check["command"]], check=True)
    print(f"FINAL_ORIGINAL_CHECK{i}_PASS", flush=True)
