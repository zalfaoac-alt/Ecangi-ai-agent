"""What the phone itself wrote just before each failed test, short, for whoever can read only the log of the run."""
import re
import sys
from pathlib import Path

BEFORE = 40
MOST = 25
WIDTH = 220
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


def main():
    lines = Path(sys.argv[1]).read_text(encoding="utf-8", errors="replace").splitlines()
    for count, (name, before) in enumerate(excerpts(lines)):
        if count == MOST:
            print("more failed tests; the rest is in the uploaded logcat")
            break
        print(f"::group::phone log before {name}")
        print("\n".join(before))
        print("::endgroup::")


if __name__ == "__main__":
    main()
