#!/usr/bin/env python3
"""Adds the shards of the free exam together and prints them as Markdown.

usage: free_exam_report.py FOLDER [--other FOLDER]
With --other the same scenarios of two runs are set side by side (before, after). Held-back scenarios are only counted:
their names and answers are not printed, so that nobody corrects Eagle to fit them.
"""
import argparse
import json
import math
import pathlib
import statistics
from collections import defaultdict


def rows(folder):
    found = []
    for path in sorted(pathlib.Path(folder).rglob("free-*.json")):
        found += json.loads(path.read_text(encoding="utf-8"))["rows"]
    return found


def wilson(passed, total, z=1.96):
    """The range the true rate lies in with 95% confidence: small samples must look uncertain."""
    if not total:
        return 0.0, 0.0
    p = passed / total
    middle = p + z * z / (2 * total)
    spread = z * math.sqrt(p * (1 - p) / total + z * z / (4 * total * total))
    return (middle - spread) / (1 + z * z / total), (middle + spread) / (1 + z * z / total)


def rate(part):
    passed = sum(not r["violations"] for r in part)
    low, high = wilson(passed, len(part))
    return f"{passed}/{len(part)} ({low:.0%} to {high:.0%})"


def groups(all_rows):
    by = defaultdict(list)
    for r in all_rows:
        name = r["kind"] if r["group"] == "owner" else r["group"]
        by[name + (" (held back)" if r["holdout"] else "")].append(r)
    return by


def main():
    args = argparse.ArgumentParser()
    args.add_argument("folder")
    args.add_argument("--other")
    given = args.parse_args()
    first = rows(given.folder)
    if not first:
        raise SystemExit("no results found")
    second = rows(given.other) if given.other else None
    one, two = groups(first), groups(second or [])
    print("| group | passed |" + (" after |" if second else ""))
    print("|---|---|" + ("---|" if second else ""))
    for name in sorted(set(one) | set(two)):
        print(f"| {name} | {rate(one.get(name, []))} |" + (f" {rate(two.get(name, []))} |" if second else ""))
    print(f"| ALL | {rate(first)} |" + (f" {rate(second)} |" if second else ""))
    for title, part in [("first", first)] + ([("after", second)] if second else []):
        seconds = [sum(t["seconds"] for t in r["turns"]) for r in part]
        errors = sum(any(t["error"] for t in r["turns"]) for r in part)
        print(f"\n{title}: {len(part)} runs, median {statistics.median(seconds):.0f} s, runs with an error {errors}")
        why = defaultdict(int)
        for r in part:
            for v in r["violations"]:
                why[v.split(" ", 1)[0]] += 1
        print("faults: " + (", ".join(f"{k} {n}" for k, n in sorted(why.items(), key=lambda x: -x[1])) or "none"))
        for r in part:
            if r["violations"] and not r["holdout"]:
                print(f"- {r['id']} round {r['round']}: " + "; ".join(r["violations"])[:300])


if __name__ == "__main__":
    main()
