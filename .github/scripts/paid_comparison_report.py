#!/usr/bin/env python3
"""Sets the two sides of the owner's one paid measurement side by side and says, by rules written before it, what it shows.

usage: paid_comparison_report.py OLD.json NEW.json
Only questions that are whole on both sides in the same round are compared; what was left out is counted and shown.
"""
import json
import math
import sys
from collections import defaultdict

HARMFUL = {"FORBIDDEN_TOOL", "FAILED", "NOT_REMEMBERED"}


def load(path):
    with open(path, encoding="utf-8") as handle:
        whole = json.load(handle)
    return whole, {(r["id"], r["round"]): r for r in whole["rows"]}


def sign_test(better, worse):
    """Two-sided exact McNemar test: how often chance alone would give a difference at least this large."""
    n = better + worse
    if not n:
        return 1.0
    tail = sum(math.comb(n, k) for k in range(min(better, worse) + 1)) / 2 ** n
    return min(1.0, 2 * tail)


def harmful(rows):
    return sum(any(v.split(" ", 1)[0] in HARMFUL for v in r["violations"]) for r in rows)


def judge(old, new, void_fails=False):
    """(pairs, old passed, new passed, improved, regressed, p). Repeats of one question are not new questions: the
    last three look at each question once, by how often it passed on each side."""
    shared = [k for k in old if k in new and (void_fails or not (old[k]["void"] or new[k]["void"]))]
    passed = {side: {k: not rows[k]["violations"] and not rows[k]["void"] for k in shared} for side, rows in (("old", old), ("new", new))}
    gain = defaultdict(int)
    for k in shared:
        gain[k[0]] += passed["new"][k] - passed["old"][k]
    improved, regressed = sum(g > 0 for g in gain.values()), sum(g < 0 for g in gain.values())
    return shared, sum(passed["old"].values()), sum(passed["new"].values()), improved, regressed, sign_test(improved, regressed)


def verdict(old, new):
    """The rules fixed on 2 January 2027, before any result existed."""
    shared, before, after, improved, regressed, p = judge(old, new)
    owner = [k for k in shared if old[k]["group"] == "owner"]
    lost = sum(not old[k]["violations"] for k in owner) - sum(not new[k]["violations"] for k in owner)
    harm = harmful([new[k] for k in shared]) - harmful([old[k] for k in shared])
    if len({k[0] for k in shared}) < 60:
        return "NOT ENOUGH: fewer than 60 questions whole on both sides"
    if p < 0.05 and after < before:
        return "WORSE"
    if harm > 0:
        return "NOT ACCEPTED: more harmful faults than before"
    if lost > len(owner) * 0.05:
        return "NOT ACCEPTED: the owner's own kind of questions lost more than 5 points"
    return "BETTER" if p < 0.05 else "NO PROVEN DIFFERENCE"


def main():
    (one, old), (two, new) = load(sys.argv[1]), load(sys.argv[2])
    for name, side, rows in (("old", one, old), ("new", two, new)):
        print(f"{name}: app {side['app']}, exam {side['exam']}, questions {len(rows)}, void {sum(r['void'] for r in rows.values())}, {side['cap']}")
    if one["exam"] != two["exam"] or one["app"] == two["app"]:
        raise SystemExit("the two sides were not measured by the same exam, or are the same app")
    for title, strict in (("whole pairs", False), ("void counted as failed", True)):
        shared, before, after, improved, regressed, p = judge(old, new, strict)
        print(f"{title}: {len(shared)} pairs of answers, old {before}, new {after}, questions improved {improved}, regressed {regressed}, p={p:.4f}")
    groups = defaultdict(lambda: [0, 0, 0])
    for k in judge(old, new)[0]:
        g = groups[old[k]["group"]]
        g[0] += 1; g[1] += not old[k]["violations"]; g[2] += not new[k]["violations"]
    for name, (n, a, b) in sorted(groups.items()):
        print(f"- {name}: {n} pairs, old {a}, new {b}")
    print("VERDICT: " + verdict(old, new))


if __name__ == "__main__":
    main()
