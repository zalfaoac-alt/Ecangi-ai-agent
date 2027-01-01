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
# Strings and comments are no code; a name in backticks is.
TOKEN = re.compile(r'"""[\s\S]*?"{3,}|"(?:\\.|[^"\\\n])*"|\'(?:\\[^\']*|[^\'\\])\'|(`[^`\n]*`)|//[^\n]*|/\*[\s\S]*?\*/')
NOTES = r"((?:@[\w.:]+(?:\((?:[^()]|\([^()]*\))*\))?\s*)*)"
WORDS = r"(?:(?:private|internal|public|protected|abstract|open|final|override|suspend|data|sealed)\s+)*"
CLASS = re.compile("(?m)^" + NOTES + WORDS + r"class (\w+)")
FUNCTION = re.compile(NOTES + WORDS + r"fun\s+(`[^`\n]*`|\w+)\s*\(")
TEST = re.compile(r"@(?:[\w.]+\.)?Test\b")
SDK_SUPPRESS = re.compile(r"@(?:[\w.]+\.)?SdkSuppress\(([^)]*)\)")
LIMIT = re.compile(r"\b(min|max)SdkVersion\s*=\s*(\d+)")


def applies(notes, api):
    """Whether Android runs it on this version; a test only for older or newer phones is not missing here."""
    return api is None or all(api >= int(at) if side == "min" else api <= int(at)
                              for annotation in SDK_SUPPRESS.findall(notes) for side, at in LIMIT.findall(annotation))


def tests_in(source, api=None):
    """Full class name to the tests it must run, those switched off included: they are missing evidence, not absent."""
    code = TOKEN.sub(lambda found: found[1] or ('""' if found[0][0] == '"' else " "), source)
    package = PACKAGE.search(code)
    heads = list(CLASS.finditer(code))
    found = {}
    for at, head in enumerate(heads):
        body = code[head.end():heads[at + 1].start() if at + 1 < len(heads) else len(code)]
        full = f"{package[1]}.{head[2]}" if package else head[2]
        found[full] = {one[2].strip("`") for one in FUNCTION.finditer(body)
                       if TEST.search(one[1]) and applies(head[1], api) and applies(one[1], api)}
    return found


def classes(source, api=None):
    """Simple class name to its full names, each with the tests it must run."""
    found = {}
    for path in sorted(source.rglob("*.kt")):
        for full, tests in tests_in(path.read_text(encoding="utf-8"), api).items():
            found.setdefault(full.rsplit(".", 1)[-1], {})[full] = tests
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
        for full, expected in sorted(here[simple].items()):
            if method and method not in expected:
                wrong.append(f"{full}.{method}: not an applicable test in the current source ({', '.join(requirements)})")
                continue
            ran = {}
            for (owner, test), outcome in cases.items():
                if owner == full and (not method or test.split("[")[0] == method):
                    ran.setdefault(test.split("[")[0], []).append(outcome)
            # No old report entry can stand in for a test no longer in this source class.
            # Whole-class references must name actual applicable methods, including for a class now empty.
            if not method:
                for test in sorted(set(ran) - expected):
                    wrong.append(f"{full}.{test}: report method is not in the current applicable source ({name})")
            # A class stands for every test in it: one that was left out of the run is as open as one that failed.
            for test in sorted(set(ran) | ({method} if method else expected)):
                if (full, test) in allowed and not method and set(ran.get(test, [])) == {"skipped"}:
                    continue
                if set(ran.get(test, [])) != {"passed"}:
                    bad = ", ".join(sorted(set(ran.get(test, ["did not run"]))))
                    wrong.append(f"{full}.{test}: {bad} ({name}: {', '.join(requirements)})")
            if not method and not expected:
                wrong.append(f"{name}: no test of it ran ({', '.join(requirements)})")
    return wrong, checked


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("kind", choices=sorted(SOURCES))
    parser.add_argument("reports", type=Path)
    parser.add_argument("--api", type=int, help="the Android version of the phone")
    args = parser.parse_args()
    cases, unreadable = read_result(args.reports)
    other = "android" if args.kind == "unit" else "unit"
    wrong, checked = problems(named(REGISTER), classes(SOURCES[args.kind], args.api), classes(SOURCES[other]), cases,
                              ALLOWED_SKIPS[args.kind])
    wrong += unreadable
    if not checked:
        wrong.append("the register names no test of this kind")
    for line in wrong:
        print(line, file=sys.stderr)
    print(f"Requirement evidence, {args.kind}: {checked} named tests and test classes; "
          f"{len(wrong)} did not run and pass. {len(cases)} tests executed in this run.")
    return int(bool(wrong))


if __name__ == "__main__":
    sys.exit(main())
