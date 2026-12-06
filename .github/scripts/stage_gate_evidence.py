"""Bind mandatory evidence to a checked-out Git tree and an exact Actions attempt."""
import argparse
from fnmatch import fnmatchcase
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess

SHA = re.compile(r"[0-9a-f]{40}")
DIGEST = re.compile(r"[0-9a-f]{64}")
POSITIVE = re.compile(r"[1-9][0-9]*")
ROLES = {"unit", "android-34", "android-35", "trial", "quality"}
NATIVE_XML = "app/build/outputs/androidTest-results/connected/**/TEST-*.xml"
RULES = {
    "unit": ("app/build/test-results/testDebugUnitTest/**/TEST-*.xml",
             "app/build/reports/lint-results-debug.xml", "app/build/outputs/apk/debug/app-debug.apk"),
    "android-34": (NATIVE_XML, "ui-evidence/ignacio-ui-screenshots/*.png"),
    "android-35": (NATIVE_XML, "ui-evidence/ignacio-ui-screenshots/*.png"),
    "trial": (NATIVE_XML, "trial-output/Eagle-Trial.apk", "trial-output/package.txt",
              "trial-output/signature.txt", "trial-output/SHA256.txt", "trial-output/coexistence.txt"),
    "quality": ("stage-gate/quality-tests.txt",),
}


def git(root, *args):
    return subprocess.check_output(["git", "-C", str(root), *args], text=True).strip()


def checkout(root, expected):
    if not SHA.fullmatch(expected) or git(root, "rev-parse", "HEAD") != expected:
        raise ValueError("checkout does not match the full event SHA")
    if git(root, "status", "--porcelain", "--untracked-files=no"):
        raise ValueError("tracked source differs from the event checkout")
    return git(root, "rev-parse", "HEAD^{tree}")


def digest(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def collect(root, role, env):
    tree = checkout(root, env.get("GITHUB_SHA", ""))
    run = env.get("GITHUB_RUN_ID", "")
    attempt = env.get("GITHUB_RUN_ATTEMPT", "")
    if not POSITIVE.fullmatch(run) or not POSITIVE.fullmatch(attempt):
        raise ValueError("missing GitHub run or attempt number")
    files = {}
    for pattern in RULES[role]:
        matches = sorted(p for p in root.glob(pattern) if p.is_file())
        if not matches:
            raise ValueError(f"missing required evidence: {pattern}")
        for p in matches:
            if p.resolve() != p.absolute() or p.stat().st_size == 0:
                raise ValueError(f"evidence is empty or resolves via a link: {p.name}")
            files[p.relative_to(root).as_posix()] = {"sha256": digest(p), "bytes": p.stat().st_size}
    return {"schema": 1, "role": role, "sha": env["GITHUB_SHA"], "tree": tree,
            "run": run, "attempt": attempt, "files": files}


def verify(expected, tree, manifests):
    if not SHA.fullmatch(expected) or not SHA.fullmatch(tree):
        raise ValueError("expected full Git SHA and tree are required")
    seen = set()
    run_slots = set()
    for m in manifests:
        role = m.get("role")
        if m.get("schema") != 1 or role not in ROLES or role in seen:
            raise ValueError("invalid or duplicate gate role")
        if m.get("sha") != expected or m.get("tree") != tree:
            raise ValueError(f"{role}: evidence is from a different Git revision")
        run, attempt = m.get("run"), m.get("attempt")
        if not all(isinstance(v, str) and POSITIVE.fullmatch(v) for v in (run, attempt)):
            raise ValueError(f"{role}: invalid run or attempt metadata")
        if role.startswith("android-"):
            run_slots.add((run, attempt))
        files = m.get("files")
        if not isinstance(files, dict) or not files:
            raise ValueError(f"{role}: empty evidence list")
        for path, item in files.items():
            if (Path(path).is_absolute() or ".." in Path(path).parts or
                    not isinstance(item, dict) or type(item.get("bytes")) is not int or item["bytes"] <= 0 or
                    not isinstance(item.get("sha256"), str) or not DIGEST.fullmatch(item["sha256"])):
                raise ValueError(f"{role}: invalid file digest or path")
        if any(not any(fnmatchcase(path, pattern) or fnmatchcase(path, pattern.replace("/**/", "/"))
                       for path in files) for pattern in RULES[role]):
            raise ValueError(f"{role}: mandatory evidence paths missing")
        seen.add(role)
    if seen != ROLES:
        raise ValueError(f"missing gate roles: {', '.join(sorted(ROLES - seen))}")
    if len(run_slots) != 1:
        raise ValueError("Android API 34 and 35 must be evidenced by one matrix attempt")


def main():
    parser = argparse.ArgumentParser()
    sub = parser.add_subparsers(dest="action", required=True)
    check = sub.add_parser("checkout")
    check.add_argument("sha")
    emit = sub.add_parser("collect")
    emit.add_argument("role", choices=sorted(ROLES))
    emit.add_argument("manifest", type=Path)
    read = sub.add_parser("verify")
    read.add_argument("sha")
    read.add_argument("tree")
    read.add_argument("manifests", type=Path, nargs="+")
    args = parser.parse_args()
    try:
        if args.action == "checkout":
            print(f"Exact source tree: {checkout(Path.cwd(), args.sha)}")
        elif args.action == "collect":
            record = collect(Path.cwd(), args.role, os.environ)
            args.manifest.parent.mkdir(parents=True, exist_ok=True)
            args.manifest.write_text(json.dumps(record, indent=2, sort_keys=True) + "\n")
        else:
            verify(args.sha, args.tree, [json.loads(p.read_text()) for p in args.manifests])
            print("Gate metadata matches; audit original Actions outcomes and file digests before acceptance.")
    except (ValueError, OSError, subprocess.CalledProcessError) as err:
        parser.exit(1, f"Evidence rejected: {err}\n")


if __name__ == "__main__":
    main()
