"""Check original Detekt and Kover XML against the reviewed Eagle floor."""
import datetime
import hashlib
import json
import re
import subprocess
import sys
import xml.etree.ElementTree as ET
from collections import Counter
from pathlib import Path

BASELINE = Path(".github/quality/ratchet-baseline.json")
BASELINE_PIN = BASELINE.with_suffix(".sha256")
REVIEW = BASELINE.with_name("claude-audit.json")
REFERENCE = "fc9f8786558e992f42368983c20d414a69e7bd2c"
DETEKT = Path("app/build/reports/detekt/detekt.xml")
DETEKT_INPUTS = DETEKT.with_name("detekt-inputs.json")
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


def require_pinned_baseline(raw, pin=None):
    # Amend the pin only in an explicit engineering review by Claude; record the
    # approved reason in a separate committed file, not inside these measurements.
    expected = (Path(__file__).resolve().parents[2] / BASELINE_PIN).read_text().strip() if pin is None else pin
    if not re.fullmatch(r"[a-f0-9]{64}", expected) or hashlib.sha256(raw).hexdigest() != expected:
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


def coverage_pair(element, metric, required=False):
    rows = element.findall(f"./counter[@type='{metric}']")
    if not rows and not required:
        return (0, 0)
    if len(rows) != 1:
        raise ValueError(f"Missing or duplicate Kover {metric} coverage evidence")
    raw = [rows[0].get(key, "") for key in ("covered", "missed")]
    if not all(value.isascii() and value.isdecimal() for value in raw):
        raise ValueError(f"Invalid Kover {metric} coverage counts")
    return tuple(map(int, raw))


def sum_pairs(elements, metric):
    pairs = [coverage_pair(element, metric) for element in elements]
    return tuple(sum(pair[i] for pair in pairs) for i in (0, 1))


def unique_report_names(elements, label):
    names = [element.get("name") for element in elements]
    if any(name is None for name in names) or len(names) != len(set(names)):
        raise ValueError(f"Missing or duplicate Kover {label} identity")


def reconcile_coverage(coverage, metric):
    """The report total must be the sum of its actual package and class counters."""
    packages = coverage.findall("./package")
    unique_report_names(packages, "package")
    unique_report_names(coverage.findall("./package/class"), "class")
    total = coverage_pair(coverage, metric, required=True)
    if sum_pairs(packages, metric) != total:
        raise ValueError(f"Kover {metric} report/package counters disagree")
    for package in packages:
        declared = coverage_pair(package, metric)
        classes = package.findall("./class")
        sources = package.findall("./sourcefile")
        unique_report_names(sources, "sourcefile")
        if sum_pairs(classes, metric) != declared:
            raise ValueError(f"Kover {metric} package/class counters disagree")
        if sources and sum_pairs(sources, metric) != declared:
            raise ValueError(f"Kover {metric} package/sourcefile counters disagree")
    return total


def validate_detekt_provenance(root, report, manifest, source_sha, expected_sources):
    """Check the Gradle task input receipt, not a list of files with findings only."""
    if not manifest.is_file() or not report.is_file():
        raise ValueError("Missing Detekt source-input or report evidence")
    try:
        data = json.loads(manifest.read_text(encoding="utf-8"))
        if type(data["schema"]) is not int or data["schema"] != 1 or data["source_sha"] != source_sha:
            raise ValueError("Detekt input evidence does not name the current source SHA")
        if data["report_sha256"] != hashlib.sha256(report.read_bytes()).hexdigest():
            raise ValueError("Detekt report digest differs from source-input evidence")
        rows = data["sources"]
        if not isinstance(rows, list) or not rows:
            raise ValueError("Detekt input evidence is empty")
        seen = set()
        for row in rows:
            path, digest = row["path"], row["sha256"]
            if path in seen or path not in expected_sources:
                raise ValueError("Detekt input evidence has duplicate or unexpected source")
            seen.add(path)
            source = root / path
            if not source.is_file() or hashlib.sha256(source.read_bytes()).hexdigest() != digest:
                raise ValueError(f"Detekt input digest differs: {path}")
        if seen != expected_sources:
            raise ValueError(f"Detekt source input set incomplete: {len(expected_sources - seen)} missing")
    except (KeyError, TypeError, OSError, json.JSONDecodeError) as error:
        raise ValueError("Invalid Detekt source-input evidence") from error


DETEKT_CHILDREN = {"checkstyle": {"file"}, "file": {"error"}, "error": set()}
KOVER_CHILDREN = {
    "report": {"sessioninfo", "package", "counter"},
    "package": {"class", "sourcefile", "counter"},
    "class": {"method", "counter"},
    "method": {"counter"},
    "sourcefile": {"line", "counter"},
    "line": set(), "counter": set(), "sessioninfo": set(),
}


def require_report_structure(root, grammar, label):
    """Reject hidden evidence instead of silently ignoring unsupported nested elements."""
    for element in root.iter():
        expected = grammar.get(element.tag)
        if expected is None or any(child.tag not in expected for child in element):
            raise ValueError(f"{label} evidence has unexpected nested markup: {element.tag}")



def read_reports(detekt_path, coverage_path, reviewed_coverage=None, checked_sources=None):
    detekt = xml(detekt_path, "checkstyle")
    require_report_structure(detekt, DETEKT_CHILDREN, "Detekt")
    files = detekt.findall("./file")
    names = {(entry.get("name") or "").strip() for entry in files}
    if len(names) != len(files):
        raise ValueError("Detekt evidence has duplicate source identity")
    if not names or "" in names or (checked_sources is not None and not names <= checked_sources):
        raise ValueError("Detekt evidence has no checked file")
    finding_sources = [entry.get("source", "") for entry in detekt.findall("./file/error")]
    if not all(re.fullmatch(r"detekt\.[\w.]+", source) for source in finding_sources):
        raise ValueError("Detekt evidence has an unidentified rule")
    coverage = xml(coverage_path, "report")
    require_report_structure(coverage, KOVER_CHILDREN, "Kover")
    if coverage.get("name") != "Kover Gradle Plugin XML report for :app" or not coverage.findall("./package/class"):
        raise ValueError("Kover evidence is not a report for :app")
    measured = {}
    for metric in ("LINE", "BRANCH"):
        covered, missed = reconcile_coverage(coverage, metric)
        if covered + missed == 0:
            raise ValueError(f"Empty :app {metric} coverage denominator")
        if reviewed_coverage is not None and covered + missed != reviewed_coverage[":app"][metric][1]:
            raise ValueError(f"Kover :app {metric} denominator differs from the reviewed module")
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


# Keep layout when masking comments/literals, so source positions remain exact.
NON_CODE = re.compile(r'"""[\s\S]*?"""|"(?:\\.|[^"\\\n])*"|'
                      r"'(?:\\.|[^'\\\n])*'|/\*[\s\S]*?\*/|//[^\n]*")
DECL = re.compile(r'\b(?:class|interface|object|fun|val|var|record)\s+'
                  r'(?:<[^>\n]+>\s*)?(?:[\w.$?<>]+\.)?([\w$]+)|[{}]')


def suppression_sites(source):
    masked = NON_CODE.sub(lambda m: re.sub(r'[^\n]', ' ', m.group()), source)
    sites = Counter()
    scope = []
    pending = None
    active = None
    lines = source.splitlines()
    masked_lines = masked.splitlines()
    offsets = [0]
    for line in source.splitlines(keepends=True):
        offsets.append(offsets[-1] + len(line))
    for index, (line, code) in enumerate(zip(lines, masked_lines)):
        # A preceding-line annotation belongs to the declaration it annotates,
        # not the declaration above it. Inline/parameter sites also record where
        # they occur within a declaration or implementation.
        match = SUPPRESS.search(code) or (SUPPRESS.search(line) if "noinspection" in line else None)
        if match:
            attached = active
            if not code[:match.start()].strip() or code.lstrip().startswith("@"):
                for following in masked_lines[index:index + 12]:
                    candidate = DECL.search(following)
                    if candidate and candidate.group(1):
                        attached = candidate.group(0)
                        break
                    if candidate:
                        break
            annotation = line.strip()
            after = offsets[index] + match.end()
            arguments = re.match(r"\s*\(", masked[after:])
            if arguments:
                depth = 1
                start = after + arguments.end()
                for delimiter in re.finditer(r"[()]", masked[start:]):
                    depth += 1 if delimiter.group() == "(" else -1
                    if depth == 0:
                        annotation += source[after:start + delimiter.end()]
                        break
            sites[(index + 1, match.start() + 1, tuple(scope), attached, annotation)] += 1
        for token in DECL.finditer(code):
            if token.group(1):
                active = token.group(0)
                if not active.startswith(("val ", "var ")):
                    pending = active
            elif token.group() == "{":
                scope.append(pending)
                pending = None
            elif scope:
                scope.pop()
                pending = None
                active = next((name for name in reversed(scope) if name), None)
    return sites


def guard_configuration(root, files, prior_paths):
    for path, content in files.items():
        if path == ".github/scripts/quality-ratchet.init.gradle":
            continue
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
            if suppression_sites(content) - suppression_sites(old):
                raise ValueError(f"New or modified suppression: {path}")
    for path in TOOL_SETTINGS:
        if path not in files:
            raise ValueError(f"Missing pinned measurement configuration: {path}")



def require_claude_audit(root):
    """The reviewed source head is the parent of a single audit-only commit."""
    head, *parents = git(root, "rev-list", "--parents", "-n", "1", "HEAD").split()
    if len(parents) != 1:
        raise ValueError("Claude audit requires a single reviewed parent")
    approved = parents[0]
    changed = git(root, "diff", "--name-only", approved, head).splitlines()
    if changed != [REVIEW.as_posix()]:
        raise ValueError("Missing committed Claude audit, or candidate changed after review")
    if git(root, "ls-tree", head, "--", REVIEW.as_posix()).split()[:2] != ["100644", "blob"]:
        raise ValueError("Missing committed Claude audit file")
    record = json.loads(git(root, "show", f"{head}:{REVIEW.as_posix()}"))
    if record.get("decision") != "APPROVED" or record.get("reviewed_head_sha") != approved:
        raise ValueError("Claude audit decision does not approve the exact candidate head")
    datetime.date.fromisoformat(record["date"])
    evidence = record.get("evidence")
    if not isinstance(evidence, dict) or evidence.keys() != {f"RAT-0{i}" for i in range(1, 6)}:
        raise ValueError("Claude audit requires file:line evidence for RAT-01 through RAT-05")
    for location in evidence.values():
        match = re.fullmatch(r"([.\w/\-]+):([1-9][0-9]*)(?:-([1-9][0-9]*))?", location)
        if not match or ".." in Path(match.group(1)).parts:
            raise ValueError("Invalid Claude audit file:line evidence")
        path, first, last = match.groups()
        source = git(root, "show", f"{approved}:{path}")
        if not int(first) <= int(last or first) <= len(source.splitlines()):
            raise ValueError("Claude audit evidence is out of range")


def reference_paths(root):
    return set(git(root, "ls-tree", "-r", "--name-only", REFERENCE).splitlines())


def check():
    root = Path(git(Path.cwd(), "rev-parse", "--show-toplevel").strip())
    require_claude_audit(root)
    files = {}
    for path in git(root, "ls-files", "-z").split("\0"):
        if path.endswith((".kt", ".java", ".kts", ".gradle", ".toml", ".properties", ".yaml", ".yml", ".xml")):
            files[path] = (root / path).read_text(encoding="utf-8")
    baseline = root / BASELINE
    if not baseline.is_file():
        raise ValueError(f"Missing reviewed baseline: {BASELINE}")
    before = require_pinned_baseline(baseline.read_bytes(), (root / BASELINE_PIN).read_text().strip())
    if set(re.findall(r'include\(\s*"(:[^"]+)"\s*\)', files["settings.gradle.kts"])) != {":app"}:
        raise ValueError("Coverage module set changed: review and measure every module")
    guard_configuration(root, files, reference_paths(root))
    # Detekt 1.23.8's existing :app:detekt SourceTask scans main + JVM test. Keep that
    # reviewed measurement universe exact; Android instrumented tests are separate evidence.
    sources = {path for path in files if path.startswith(("app/src/main/", "app/src/test/"))
               and path.endswith((".kt", ".kts"))}
    if git(root, "diff", "--name-only", "HEAD", "--", "app/src").strip():
        raise ValueError("Detekt evidence cannot name a modified tracked source tree")
    validate_detekt_provenance(root, root / DETEKT, root / DETEKT_INPUTS, git(root, "rev-parse", "HEAD").strip(), sources)
    after = read_reports(root / DETEKT, root / KOVER, before["coverage"], sources)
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
        if sys.argv[1:] == ["--review-only"]:
            require_claude_audit(Path(git(Path.cwd(), "rev-parse", "--show-toplevel").strip()))
        elif sys.argv[1:]:
            raise ValueError("Unknown quality ratchet command")
        else:
            check()
    except (ValueError, OSError, KeyError, TypeError, subprocess.CalledProcessError) as error:
        sys.exit(f"Quality ratchet failed: {error}")
