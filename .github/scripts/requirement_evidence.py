"""Each test the 462 requirements rest on must really have run and passed: a name in a register proves nothing by itself."""
import argparse
from pathlib import Path
import re
import sys

from check_junit_evidence import EXAM, read_result

REGISTER = Path("docs/standards/requirement-evidence.tsv")
SOURCES = {"unit": Path("app/src/test"), "android": Path("app/src/androidTest")}
# Each has its own gate and is listed as open where a requirement needs it.
ALLOWED_SKIPS = {
    "unit": {EXAM},
    "android": {("org.ecangi.agent.iaaa.deepmemory.MemoryTransferDeviceTest", "encryptedTransferAcrossReinstall")},
}
PACKAGE = re.compile(r"(?m)^package ([\w.]+)")
CLASS = re.compile(r"(?m)^(?:@.*\s)?(?:(?:internal|abstract|open|public)\s+)*class (\w+)")


def classes(source):
    """Simple class name to its full names."""
    found = {}
    for path in sorted(source.rglob("*.kt")):
        text = path.read_text(encoding="utf-8")
        package = PACKAGE.search(text)
        for name in CLASS.findall(text):
            found.setdefault(name, set()).add(f"{package[1]}.{name}" if package else name)
    return found


def named(register):
    """Each test with the requirements that rest on it."""
    tests = {}
    for row in register.read_text(encoding="utf-8").splitlines():
        if row.strip() and not row.startswith("#"):
            requirement, _, names, _ = row.split("\t")
            for name in names.split():
                tests.setdefault(name, []).append(requirement)
    return tests


def problems(tests, here, elsewhere, cases, allowed):
    """What is wrong, and how many of the named tests belong to this kind of run."""
    wrong, checked = [], 0
    for name, requirements in sorted(tests.items()):
        simple, _, method = name.partition(".")
        if simple not in here:
            if simple not in elsewhere:
                wrong.append(f"{name}: no such test class ({', '.join(requirements)})")
            continue
        checked += 1
        for full in sorted(here[simple]):
            ran = {key: outcome for key, outcome in cases.items()
                   if key[0] == full and (not method or key[1].split("[")[0] == method)}
            bad = [f"{key[1]} {outcome}" for key, outcome in sorted(ran.items())
                   if outcome != "passed" and not (outcome == "skipped" and not method and key in allowed)]
            if "passed" not in ran.values():
                bad.append("did not run and pass")
            wrong += [f"{name}: {one} ({', '.join(requirements)})" for one in bad]
    return wrong, checked


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("kind", choices=sorted(SOURCES))
    parser.add_argument("reports", type=Path)
    args = parser.parse_args()
    cases, _ = read_result(args.reports)
    other = "android" if args.kind == "unit" else "unit"
    wrong, checked = problems(named(REGISTER), classes(SOURCES[args.kind]), classes(SOURCES[other]), cases,
                              ALLOWED_SKIPS[args.kind])
    if not checked:
        wrong.append("the register names no test of this kind")
    for line in wrong:
        print(line, file=sys.stderr)
    print(f"Requirement evidence, {args.kind}: {checked} named tests and test classes; "
          f"{len(wrong)} did not run and pass. {len(cases)} tests executed in this run.")
    return int(bool(wrong))


if __name__ == "__main__":
    sys.exit(main())
