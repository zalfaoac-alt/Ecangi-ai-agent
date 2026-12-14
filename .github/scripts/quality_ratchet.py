"""Check original Detekt and Kover XML against the reviewed Eagle floor."""
import hashlib
import json
import re
import subprocess
import sys
import tempfile
import xml.etree.ElementTree as ET
from collections import Counter
from pathlib import Path

BASELINE = Path(".github/quality/ratchet-baseline.json")
PINS = Path(".github/quality/ratchet-pins.json")
REFERENCE = "fc9f8786558e992f42368983c20d414a69e7bd2c"
DETEKT = Path("app/build/reports/detekt/detekt.xml")
KOVER = Path("app/build/reports/kover/reportDebug.xml")
REPORT_NAME = "Kover Gradle Plugin XML report for :app"
TOOL_SETTINGS = {
    "build.gradle.kts": ['id("io.gitlab.arturbosch.detekt") version "1.23.8" apply false',
                         'id("org.jetbrains.kotlinx.kover") version "0.9.11" apply false'],
    "app/build.gradle.kts": ['id("io.gitlab.arturbosch.detekt")', 'id("org.jetbrains.kotlinx.kover")',
                             'detekt { ignoreFailures = true basePath = rootDir.path }'],
}
TOOL_WORD = re.compile(r"detekt|kover|jacoco", re.I)
SUPPRESS = re.compile(r'\bSuppress(?:Warnings)?\b|noinspection', re.I)
MARKER = "EAGLE_EFFECTIVE_QUALITY="
# Kover 0.9.11 task properties, evaluated after project configuration.
# A dry run configures the same task graph but does not execute tests or generate reports.
GRADLE_PROBE = r'''
import groovy.json.JsonOutput
gradle.taskGraph.whenReady { graph ->
    def root = gradle.rootProject
    def app = root.project(':app')
    def task = app.tasks.getByName('koverXmlReportDebug')
    def extension = app.extensions.getByName('kover')
    def f = task.filters.get()
    def s = extension.currentProject.sources
    def i = extension.currentProject.instrumentation
    def relative = { file -> root.projectDir.toPath().relativize(file.toPath()).toString() }
    def evidence = [modules: root.subprojects.collect { it.path }.sort(),
        project: task.project.path, variant: task.variantName, enabled: task.enabled,
        title: task.title.get(), report: task.outputs.files.files.collect { relative(it) }.sort(),
        useJacoco: extension.useJacoco.get(),
        filters: [f.includesClasses, f.includesAnnotations, f.includeInheritedFrom, f.includeProjects,
                  f.excludesClasses, f.excludesAnnotations, f.excludeInheritedFrom, f.excludeProjects].collect { it.toList() },
        sources: [s.excludeJava.get(), s.excludedSourceSets.get().toList(), s.includedSourceSets.get().toList()],
        instrumentation: [i.disabledForAll.get(), i.disabledForTestTasks.get().toList(),
                          i.excludedClasses.get().toList(), i.includedClasses.get().toList()],
        additionalReports: task.additionalBinaryReports.get().collect { relative(it) },
        requiredTasks: [':app:testDebugUnitTest', ':app:koverXmlReportDebug', ':app:detekt'].collect { graph.hasTask(it) }]
    println('EAGLE_EFFECTIVE_QUALITY=' + JsonOutput.toJson(evidence))
}
'''
EXPECTED_EFFECTIVE = {"modules": [":app"], "project": ":app", "variant": "debug", "enabled": True,
                      "title": REPORT_NAME, "report": [KOVER.as_posix()], "useJacoco": False,
                      "filters": [[] for _ in range(8)], "sources": [False, [], []],
                      "instrumentation": [False, [], [], []], "additionalReports": [],
                      "requiredTasks": [True, True, True]}


def digest(raw):
    return hashlib.sha256(raw).hexdigest()


def load_pins(root):
    data = json.loads((root / PINS).read_bytes())
    if set(data) != {"baseline_sha256", "checker_sha256", "gradle_inputs"}:
        raise ValueError("Invalid reviewed pin manifest")
    return data


def require_pinned_baseline(raw, pins=None):
    pins = pins if pins is not None else load_pins(Path(__file__).resolve().parents[2])
    if digest(raw) != pins["baseline_sha256"]:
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


def counter(element, metric, required=True):
    rows = element.findall(f"./counter[@type='{metric}']")
    if not rows and not required:
        return 0, 0
    if len(rows) != 1:
        raise ValueError(f"Missing or duplicate :app {metric} coverage evidence")
    raw = [rows[0].get(key, "") for key in ("covered", "missed")]
    if not all(value.isdecimal() for value in raw):
        raise ValueError(f"Invalid :app {metric} coverage counts")
    return tuple(map(int, raw))


def read_reports(detekt_path, coverage_path, expected=None):
    detekt = xml(detekt_path, "checkstyle")
    files = detekt.findall("./file")
    names = [entry.get("name", "") for entry in files]
    if not names or any(not name.strip() for name in names) or len(names) != len(set(names)):
        raise ValueError("Detekt evidence has no checked files or invalid file identities")
    finding_sources = [entry.get("source", "") for entry in detekt.findall("./file/error")]
    if not all(re.fullmatch(r"detekt\.[\w.]+", source) for source in finding_sources):
        raise ValueError("Detekt evidence has an unidentified rule")
    coverage = xml(coverage_path, "report")
    packages = coverage.findall("./package")
    package_names = [p.get("name", "") for p in packages]
    if coverage.get("name") != REPORT_NAME or not packages or len(package_names) != len(set(package_names)) or any(
            not (name == "org/ecangi/agent" or name.startswith("org/ecangi/agent/")) for name in package_names):
        raise ValueError("Unrelated or empty :app Kover evidence")
    for package in packages:
        for tag in ("class", "sourcefile"):
            names = [node.get("name", "") for node in package.findall(tag)]
            if not names or any(not n for n in names) or len(names) != len(set(names)):
                raise ValueError("Missing :app Kover class or source evidence")
            if tag == "class" and any(not n.startswith(package.get("name") + "/") for n in names):
                raise ValueError("Unrelated :app Kover class evidence")
    measured = {}
    for metric in ("LINE", "BRANCH"):
        covered, missed = counter(coverage, metric)
        if covered + missed == 0:
            raise ValueError(f"Empty :app {metric} coverage denominator")
        for scope in ("./package", "./package/class", "./package/sourcefile"):
            rows = [counter(node, metric, required=False) for node in coverage.findall(scope)]
            if (sum(c for c, _ in rows), sum(m for _, m in rows)) != (covered, missed):
                raise ValueError(f"Inconsistent :app {metric} totals at {scope}")
        measured[metric] = [covered, covered + missed]
        if expected is not None and measured[metric][1] != expected[metric][1]:
            raise ValueError(f"Unexpected :app {metric} denominator for unchanged source")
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
            if c * total < covered * t:
                failures.append(f"Kover {module} {metric}: {c}/{t} < {covered}/{total}")
    return failures


def git(root, *args):
    return subprocess.check_output(["git", "-C", str(root), *args], text=True)


def guard_build_inputs(root, paths, reviewed):
    # Freeze executable build inputs pending engineering review. This also rejects
    # new included scripts and indirect changes before evaluating their code.
    actual = {p: digest((root / p).read_bytes()) for p in paths
              if p.endswith((".gradle", ".gradle.kts", ".toml", ".properties"))
              or p.startswith(("buildSrc/", "build-logic/", "gradle/"))}
    if actual != reviewed:
        raise ValueError("Unreviewed Gradle measurement inputs (including applied scripts)")


def validate_effective_configuration(evidence):
    if evidence != EXPECTED_EFFECTIVE:
        raise ValueError("Effective Gradle measurement configuration changed or incomplete")


def verify_effective_configuration(root):
    with tempfile.TemporaryDirectory() as directory:
        script = Path(directory) / "quality.init.gradle"
        script.write_text(GRADLE_PROBE, encoding="utf-8")
        result = subprocess.run(["gradle", "--offline", "--no-daemon", "--no-configuration-cache",
                                 "--console=plain", "--init-script", str(script), "--dry-run", ":app:testDebugUnitTest",
                                 ":app:koverXmlReportDebug", ":app:detekt"], cwd=root,
                                capture_output=True, text=True, check=False)
    records = [line[len(MARKER):] for line in result.stdout.splitlines() if line.startswith(MARKER)]
    if result.returncode or len(records) != 1:
        raise ValueError("Effective Gradle measurement evidence unavailable")
    validate_effective_configuration(json.loads(records[0]))
    print("Effective Gradle measurement configuration: verified")


# Lexical declaration anchors are deliberately conservative: unknown scope cannot
# be treated as unchanged. Preserve position, full declaration context, and text.
DECLARATION = re.compile(r"\b(?:class|interface|object|fun|record|enum)\s+[^\s{(]+|"
                         r"^\s*(?:(?:public|private|protected|static|final|abstract)\s+)*"
                         r"[\w.$<>\[\],?]+\s+[\w$]+\s*\([^;]*\)\s*(?:\{|throws\b)")
LEXICAL = re.compile(r'"""[\s\S]*?"""|/\*[\s\S]*?\*/|//[^\n]*|"(?:\\.|[^"\\])*"|\'(?:\\.|[^\'\\])*\'')


def suppression_sites(source):
    masked = LEXICAL.sub(lambda m: re.sub(r"[^\n]", " ", m.group()), source)
    raw, clean = source.splitlines(), masked.splitlines()
    declarations = [(i + 1, line.strip()) for i, line in enumerate(clean) if DECLARATION.search(line)]
    sites = Counter()
    for match in SUPPRESS.finditer(source):
        i = source.count("\n", 0, match.start()) + 1
        column = match.start() - source.rfind("\n", 0, match.start())
        # Prefix anchors include enclosing declarations; the next anchor also
        # identifies the target of annotations that precede a declaration.
        prefix = tuple(d for d in declarations if d[0] <= i)
        following = next((d for d in declarations if d[0] > i), None)
        braces = []
        for brace in re.finditer(r"[{}]", masked[:match.start()]):
            if brace.group() == "{":
                braces.append(brace.start())
            elif braces:
                braces.pop()
        args = ""
        if SUPPRESS.match(masked, match.start()):
            opening = re.match(r"\s*\(", masked[match.end():])
            if opening:
                start = match.end() + opening.end() - 1
                depth, end = 0, len(source)
                for token in re.finditer(r"[()]", masked[start:]):
                    depth += 1 if token.group() == "(" else -1
                    if depth == 0:
                        end = start + token.end()
                        break
                args = source[start:end]
        sites[(i, column, raw[i - 1].strip(), prefix, following, tuple(braces), args)] += 1
    return sites


def guard_configuration(root, files, prior_paths):
    for path, content in files.items():
        if re.search(r"(?:^|/)[^/]*(?:detekt|kover|jacoco)[^/]*\.(?:yaml|yml|xml|properties|toml)$", path, re.I):
            raise ValueError(f"Unapproved analysis configuration: {path}")
        if path.endswith((".gradle", ".gradle.kts", ".toml", ".properties")):
            statements = []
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
                raise ValueError(f"New or modified suppression or declaration scope: {path}")
    for path in TOOL_SETTINGS:
        if path not in files:
            raise ValueError(f"Missing pinned measurement configuration: {path}")


def reference_paths(root):
    return set(git(root, "ls-tree", "-r", "--name-only", REFERENCE).splitlines())


def check():
    root = Path(git(Path.cwd(), "rev-parse", "--show-toplevel").strip())
    paths = git(root, "ls-files", "-z").split("\0")
    files = {path: (root / path).read_text(encoding="utf-8") for path in paths
             if path.endswith((".kt", ".java", ".kts", ".gradle", ".toml", ".properties", ".yaml", ".yml", ".xml"))}
    pins = load_pins(root)
    if digest(Path(__file__).read_bytes()) != pins["checker_sha256"]:
        raise ValueError("Checker digest changed: explicit engineering review by Claude is required")
    baseline = root / BASELINE
    if not baseline.is_file():
        raise ValueError(f"Missing reviewed baseline: {BASELINE}")
    before = require_pinned_baseline(baseline.read_bytes(), pins)
    guard_build_inputs(root, paths, pins["gradle_inputs"])
    guard_configuration(root, files, reference_paths(root))
    verify_effective_configuration(root)
    unchanged_sources = not git(root, "diff", "--name-only", REFERENCE, "--", "app/src/").strip()
    after = read_reports(root / DETEKT, root / KOVER, before["coverage"][":app"] if unchanged_sources else None)
    for module, metrics in after["coverage"].items():
        print(module, ", ".join(f"{metric} {100 * c / t:.6f}% ({c}/{t})" for metric, (c, t) in metrics.items()))
    print(f"Detekt total: {sum(after['detekt'].values())}")
    failures = compare(before, after)
    if failures:
        raise ValueError("\n".join(failures))
    print("Quality ratchet: no regression")


if __name__ == "__main__":
    try:
        check()
    except (ValueError, OSError, KeyError, TypeError, subprocess.CalledProcessError) as error:
        sys.exit(f"Quality ratchet failed: {error}")
