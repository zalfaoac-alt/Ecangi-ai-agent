"""Two controlled mutants only in this ephemeral CI checkout; never committed, never external network.
A mutant is killed only by a fresh exact named JUnit AssertionError on the changed behavior, not compile failure.
"""
from pathlib import Path
import hashlib
import os
import subprocess
import time
import xml.etree.ElementTree as ET

BASE = Path("app/src/main/java/org/ecangi/agent/iaaa")
CLS = "org.ecangi.agent.iaaa.IndependentStateOracleTest"
MUTANTS = [
    ("pending_hidden", BASE/"UsageLedger.kt",
     "day.copy(partial = day.partial || pending.isNotEmpty())", "day.copy(partial = day.partial)",
     "allOrderingsOfMeasuredRefusedLostAndBudgetEventsPreserveExactUsageState"),
    ("uncertain_cancel_clears", BASE/"execution/TaskMachine.kt",
     "put(State.OUTCOME_UNKNOWN to Event.CANCEL, State.OUTCOME_UNKNOWN)",
     "put(State.OUTCOME_UNKNOWN to Event.CANCEL, State.CANCELLED)",
     "everyTaskStateAndEventRespectsTerminalApprovalAndUncertainEffectInvariants"),
]
for name, file, before, after, method in MUTANTS:
    original = file.read_bytes()
    old = before.encode()
    if original.count(old) != 1:
        raise RuntimeError(f"missing or ambiguous mutation point: {name}")
    start = time.time()
    xml = Path("app/build/test-results/testDebugUnitTest")/f"TEST-{CLS}.xml"
    # Never use stale XML from baseline or the other mutation.
    if xml.exists(): xml.unlink()
    try:
        file.write_bytes(original.replace(old, after.encode()))
        run = subprocess.run(["gradle","--no-daemon","--max-workers=2",":app:testDebugUnitTest","--tests",f"{CLS}.{method}"], check=False)
        if not xml.is_file() or xml.stat().st_mtime < start-1:
            raise RuntimeError(f"{name}: no fresh test XML; compile/infrastructure failure, NOT killed")
        data = xml.read_bytes()
        cases = [t for t in ET.fromstring(data).iter("testcase") if t.get("classname")==CLS and t.get("name")==method]
        if len(cases)!=1: raise RuntimeError(f"{name}: absent/ambiguous witness")
        failure = cases[0].find("failure")
        if run.returncode == 0 or failure is None or "AssertionError" not in (failure.get("type","") + failure.get("message","") + (failure.text or "")):
            raise RuntimeError(f"{name}: SURVIVED or no behavioral assertion failure")
        print("A5_MUTANT_KILLED",name,CLS+"#"+method,"xml_sha256="+hashlib.sha256(data).hexdigest(),failure.get("message"),flush=True)
    finally:
        file.write_bytes(original)
        if file.read_bytes()!=original: raise RuntimeError("restoration failed")
        print("A5_RESTORED",name,hashlib.sha256(original).hexdigest(),flush=True)
    subprocess.run(["git","diff","--exit-code","--",str(file)],check=True)
