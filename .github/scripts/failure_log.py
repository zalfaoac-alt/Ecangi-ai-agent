"""What the phone itself wrote just before each failed test, short, for whoever can read only the log of the run."""
import re
import sys
from pathlib import Path
from xml.etree import ElementTree as ET

BEFORE = 40
MOST = 25
WIDTH = 220
OWN = 8
CRASH = 70
CRASHED = re.compile(r" F DEBUG +: | F libc +: | E AndroidRuntime: ")
FAILED = re.compile(r"TestRunner: failed: (\S+)")
TELLING = re.compile(r" [EWF] |EAGLE|TestRunner|ActivityTaskManager|WindowManager")
NOISE = re.compile(r"chatty|gralloc|OpenGLRenderer|EGL|goldfish|hwcomposer|netd|adbd|wifi|Bluetooth|audit", re.IGNORECASE)


def excerpts(lines):
    kept = []
    for line in lines:
        if FAILED.search(line):
            yield FAILED.search(line)[1], kept[-BEFORE:]
        if TELLING.search(line) and not NOISE.search(line):
            kept.append(line[:WIDTH])
            del kept[:-BEFORE]


def crashes(lines):
    """A test that ended the whole program leaves no failure behind, only the phone's own account of the crash."""
    return [line[:WIDTH] for line in lines if CRASHED.search(line)][:CRASH]


def places(reports):
    """Where in Eagle's own code or tests each failure stands; the log of the build prints only the first line of it."""
    for path in sorted(reports.rglob("TEST-*.xml")):
        for case in ET.parse(path).iter("testcase"):
            for failure in case.findall("failure"):
                lines = (failure.text or "").splitlines()
                own = [line.strip() for line in lines if "org.ecangi" in line or line.startswith("Caused by")]
                yield f"{case.get('classname')}.{case.get('name')}", [lines[0][:WIDTH] if lines else "no message", *own[:OWN]]


def main():
    for name, frames in places(Path(sys.argv[2])):
        print(f"failed: {name}\n  " + "\n  ".join(frames))
    lines = Path(sys.argv[1]).read_text(encoding="utf-8", errors="replace").splitlines()
    if crashes(lines):
        print("::group::the phone's account of a crash")
        print("\n".join(crashes(lines)))
        print("::endgroup::")
    for count, (name, before) in enumerate(excerpts(lines)):
        if count == MOST:
            print("more failed tests; the rest is in the uploaded logcat")
            break
        print(f"::group::phone log before {name}")
        print("\n".join(before))
        print("::endgroup::")


if __name__ == "__main__":
    main()
