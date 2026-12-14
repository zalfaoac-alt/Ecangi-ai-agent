"""Check original Detekt and Kover XML against the reviewed Eagle floor."""
import hashlib
import json
import re
import subprocess
import sys
import xml.etree.ElementTree as ET
from collections import Counter
from pathlib import Path

BASELINE = Path(".github/quality/ratchet-baseline.json")
BASELINE_SHA256 = "2428cbb3688a8e207075c7b176733dfd3bdee559de8f8e2cb8b4f918ebb9d839"
REFERENCE = "fc9f8786558e992f42368983c20d414a69e7bd2c"
DETEKT = Path("app/build/reports/detekt/detekt.xml")
KOVER = Path("app/build/reports/kover/reportDebug.xml")
# No Kover filters/exclusions. Only pinned Detekt defaults; no Detekt baseline or config.
TOOL_SETTINGS = {
    "build.gradle.kts": ['id("io.gitlab.arturbosch.detekt") version "1.23.8" apply false',
                         'id("org.jetbrains.kotlinx.kover") version "0.9.11" apply false'],
    "app/build.gradle.kts": ['id("io.gitlab.arturbosch.detekt")', 'id("org.jetbrains.kotlinx.kover")',
                             'detekt { ignoreFailures = true basePath = rootDir.path }'],
}
TOOL_WORD = re.compile(r"detekt|kover|jacoco", re.I)
SUPPRESS = re.compile(r'\bSuppress(?:Warnings)?\b|noinspection', re.I)


def require_pinned_baseline(raw):
    # Amend the pin only in an explicit engineering review by Claude; record the
    # approved reason in a separate committed file, not inside these measurements.
    if hashlib.sha256(raw).hexdigest() != BASELINE_SHA256:
        raise ValueError("Baseline digest changed: explicit engineering review by Claude is required")
    data = json.loads(raw)
    if data["source_sha"] != REFERENCE or set(data["coverage"]) != {":app"}:
        raise ValueError("Unexpected baseline provenance or module set")
    return data


def xml(path, tag):
    if not path.is_file():
        raise ValueError(f"Missing evidence: {path}")
    try:
        root = ET.parse(path).getroot()
    except ET.ParseError as error:
        raise ValueError(f"Invalid XML evidence: {path}") from error
    if root.tag != tag or not root.get("version" if tag == "checkstyle" else "name"):
        raise ValueError(f"Wrong evidence format: {path}")
    return root


def read_reports(detekt_path, coverage_path):
    detekt = xml(detekt_path, "checkstyle")
    finding_sources = [entry.get("source", "") for entry in detekt.findall("./file/error")]
    if not all(re.fullmatch(r"detekt\.[\w.]+", source) for source in finding_sources):
        raise ValueError("Detekt evidence has an unidentified rule")
    coverage = xml(coverage_path, "report")
    measured = {}
    for metric in ("LINE", "BRANCH"):
        rows = coverage.findall(f"./counter[@type='{metric}']")
        if len(rows) != 1:
            raise ValueError(f"Missing or duplicate :app {metric} coverage evidence")
        raw = [rows[0].get(key, "") for key in ("covered", "missed")]
        if not all(value.isdecimal() for value in raw):
            raise ValueError(f"Invalid :app {metric} coverage counts")
        covered, missed = map(int, raw)
        if covered + missed == 0:
            raise ValueError(f"Empty :app {metric} coverage denominator")
        measured[metric] = [covered, covered + missed]
    return {"detekt": dict(sorted(Counter(finding_sources).items())), "coverage": {":app": measured}}


def compare(before, after):
    failures = []
    for rule, count in after["detekt"].items():
        floor = before["detekt"].get(rule, 0)
        if count > floor:
            failures.append(f"Detekt {rule}: {count} findings > {floor}")
    if before["coverage"].keys() != after["coverage"].keys():
        return failures + ["Coverage module set changed: review and measure every module"]
    for module, metrics in before["coverage"].items():
        for metric, (covered, total) in metrics.items():
            c, t = after["coverage"][module][metric]
            if c * total < covered * t:  # Compare integers, never rounded percentages.
                failures.append(f"Kover {module} {metric}: {c}/{t} < {covered}/{total}")
    return failures


def git(root, *args):
    return subprocess.check_output(["git", "-C", str(root), *args], text=True)


def guard_configuration(root, files, prior_paths):
    for path, content in files.items():
        if re.search(r"(?:^|/)[^/]*(?:detekt|kover|jacoco)[^/]*\.(?:yaml|yml|xml|properties|toml)$", path, re.I):
            raise ValueError(f"Unapproved analysis configuration: {path}")
        if path.endswith((".gradle", ".gradle.kts", ".toml", ".properties")):
            statements = []
            # Capture tool declarations and their full DSL block, not just the
            # line containing the name. Kover must have no report/filter block.
            for block in re.findall(r"(?m)^\s*(?:detekt|kover)\s*\{[^\n]*(?:\n[^{}]*)*\}", content):
                statements.append(" ".join(block.split()))
                content = content.replace(block, "", 1)
            statements = [line.strip() for line in content.splitlines()
                          if not line.lstrip().startswith("//") and TOOL_WORD.search(line)] + statements
            if statements != TOOL_SETTINGS.get(path, []):
                raise ValueError(f"Measurement policy changed: {path}")
        if path.endswith((".kt", ".java", ".kts")) and SUPPRESS.search(content):
            old = git(root, "show", f"{REFERENCE}:{path}") if path in prior_paths else ""
            # Allow the exact, pre-existing compiler annotations, not additions
            # or altered values. Diff complete lines to catch relocated scope.
            annotated = lambda source: Counter(line.strip() for line in source.splitlines()
                                                if SUPPRESS.search(line))
            if annotated(content) - annotated(old):
                raise ValueError(f"New or modified suppression: {path}")
    for path in TOOL_SETTINGS:
        if path not in files:
            raise ValueError(f"Missing pinned measurement configuration: {path}")


def reference_paths(root):
    return set(git(root, "ls-tree", "-r", "--name-only", REFERENCE).splitlines())


def check():
    root = Path(git(Path.cwd(), "rev-parse", "--show-toplevel").strip())
    files = {}
    for path in git(root, "ls-files", "-z").split("\0"):
        if path.endswith((".kt", ".java", ".kts", ".gradle", ".toml", ".properties", ".yaml", ".yml", ".xml")):
            files[path] = (root / path).read_text(encoding="utf-8")
    baseline = root / BASELINE
    if not baseline.is_file():
        raise ValueError(f"Missing reviewed baseline: {BASELINE}")
    before = require_pinned_baseline(baseline.read_bytes())
    if set(re.findall(r'include\(\s*"(:[^"]+)"\s*\)', files["settings.gradle.kts"])) != {":app"}:
        raise ValueError("Coverage module set changed: review and measure every module")
    guard_configuration(root, files, reference_paths(root))
    after = read_reports(root / DETEKT, root / KOVER)
    for module, metrics in after["coverage"].items():
        print(module, ", ".join(f"{metric} {100 * c / t:.6f}% ({c}/{t})"
                                for metric, (c, t) in metrics.items()))
    print(f"Detekt total: {sum(after['detekt'].values())}")
    failures = compare(before, after)
    if failures:
        raise ValueError("\n".join(failures))
    print("Quality ratchet: no regression")


if __name__ == "__main__":
    try:
        check()
    except (ValueError, OSError, subprocess.CalledProcessError) as error:
        sys.exit(f"Quality ratchet failed: {error}")
