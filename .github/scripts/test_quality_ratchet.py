import copy
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

from quality_ratchet import (TOOL_SETTINGS, EXPECTED_EFFECTIVE, REPORT_NAME, compare, read_reports,
                             require_pinned_baseline, guard_configuration, digest, guard_build_inputs,
                             validate_effective_configuration, suppression_sites)


def fixture_coverage():
    counters = ('<counter type="LINE" covered="10" missed="10"/>'
                '<counter type="BRANCH" covered="2" missed="6"/>')
    return (f'<report name="{REPORT_NAME}"><package name="org/ecangi/agent">'
            f'<class name="org/ecangi/agent/A" sourcefilename="A.kt">{counters}</class>'
            f'<sourcefile name="A.kt">{counters}</sourcefile>{counters}</package>{counters}</report>')


class QualityRatchetTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.root = Path(self.tmp.name)
        self.detekt = self.root / "detekt.xml"
        self.kover = self.root / "coverage.xml"
        self.detekt.write_text(
            '<checkstyle version="8.0"><file name="A.kt">'
            '<error line="1" source="detekt.MagicNumber"/></file></checkstyle>'
        )
        self.kover.write_text(fixture_coverage())

    def test_new_rule_fails_even_if_total_is_unchanged(self):
        before = read_reports(self.detekt, self.kover)
        self.detekt.write_text(self.detekt.read_text().replace("MagicNumber", "LongMethod"))
        self.assertIn("LongMethod", " ".join(compare(before, read_reports(self.detekt, self.kover))))

    def test_equal_fractions_pass_and_unrounded_decreases_fail(self):
        before = read_reports(self.detekt, self.kover)
        self.assertEqual([], compare(before, before))
        after = {**before, "coverage": {":app": {"LINE": [49999, 100000], "BRANCH": [1, 4]}}}
        self.assertEqual(1, len(compare(before, after)))

    def test_missing_detekt_and_missing_coverage_are_not_zero(self):
        for path in [self.detekt, self.kover]:
            original = path.read_text()
            path.unlink()
            with self.assertRaises(ValueError):
                read_reports(self.detekt, self.kover)
            path.write_text(original)
        self.kover.write_text(f'<report name="{REPORT_NAME}"><counter type="LINE" covered="1" missed="1"/></report>')
        with self.assertRaises(ValueError):
            read_reports(self.detekt, self.kover)

    def test_baseline_cannot_be_rewritten_without_changing_trusted_pin(self):
        with self.assertRaisesRegex(ValueError, "engineering review"):
            require_pinned_baseline(b'{"new": "baseline"}')

    def test_filter_and_suppression_are_rejected_independently_of_totals(self):
        pinned = self.pinned_scripts()
        guard_configuration(self.root, pinned, set())
        for path, line, reason in [
            ("app/build.gradle.kts", 'kover { reports { filters { excludes { classes("A") } } } }',
             "Measurement policy changed"),
            ("app/src/main/java/A.kt", '@kotlin.Suppress("detekt.MagicNumber")',
             "New or modified suppression"),
            ("app/config/detekt.yml", 'MagicNumber: { active: false }', "Unapproved analysis configuration"),
        ]:
            files = {**pinned, path: pinned.get(path, "") + "\n" + line}
            with self.subTest(path=path), self.assertRaisesRegex(ValueError, reason):
                guard_configuration(self.root, files, set())

    @staticmethod
    def pinned_scripts():
        return {
            "build.gradle.kts": "\n".join(TOOL_SETTINGS["build.gradle.kts"]),
            "app/build.gradle.kts": '\n'.join(TOOL_SETTINGS["app/build.gradle.kts"][:2])
                + '\ndetekt {\n    ignoreFailures = true\n    basePath = rootDir.path\n}\n',
        }

    def test_effective_kover_report_filters_rejected(self):
        validate_effective_configuration(copy.deepcopy(EXPECTED_EFFECTIVE))
        for index in range(8):
            evidence = copy.deepcopy(EXPECTED_EFFECTIVE)
            evidence["filters"][index] = ["*Excluded*"]
            with self.subTest(index=index), self.assertRaisesRegex(ValueError, "Effective Gradle"):
                validate_effective_configuration(evidence)

    def test_effective_kover_instrumentation_exclusions_rejected(self):
        for value in ([True, [], [], []], [False, ["testDebugUnitTest"], [], []],
                      [False, [], ["*Excluded*"], []], [False, [], [], ["*Included*"]]):
            evidence = copy.deepcopy(EXPECTED_EFFECTIVE)
            evidence["instrumentation"] = value
            with self.subTest(value=value), self.assertRaisesRegex(ValueError, "Effective Gradle"):
                validate_effective_configuration(evidence)

    def test_effective_kover_report_restrictions_rejected(self):
        for field, value in [("sources", [True, [], []]), ("sources", [False, ["main"], []]),
                             ("sources", [False, [], ["debug"]]), ("variant", "partial"),
                             ("modules", [":other"]), ("additionalReports", ["other.ic"]),
                             ("requiredTasks", [False, True, True]), ("report", "other.xml"),
                             ("enabled", False), ("useJacoco", True)]:
            evidence = copy.deepcopy(EXPECTED_EFFECTIVE)
            evidence[field] = value
            with self.subTest(field=field, value=value), self.assertRaisesRegex(ValueError, "Effective Gradle"):
                validate_effective_configuration(evidence)

    def test_indirect_gradle_applied_script_is_not_reviewed(self):
        path = self.root / "build.gradle.kts"
        path.write_text('plugins {}\n')
        reviewed = {path.name: digest(path.read_bytes())}
        guard_build_inputs(self.root, [path.name], reviewed)
        path.write_text('plugins {}\napply(from = "policy.gradle")\n')
        indirect = self.root / "policy.gradle"
        indirect.write_text('extensions.getByName("kover").reports.filters { excludes { classes("A") } }')
        with self.assertRaisesRegex(ValueError, "Unreviewed Gradle"):
            guard_build_inputs(self.root, [path.name, indirect.name], reviewed)

    def test_relocated_identical_suppression_rejected(self):
        path = "app/src/main/java/A.kt"
        before = 'class A {\n @Suppress("MagicNumber")\n fun first() = 1\n fun second() = 2\n}\n'
        after = 'class A {\n fun first() = 1\n @Suppress("MagicNumber")\n fun second() = 2\n}\n'
        files = {**self.pinned_scripts(), path: before}
        with patch("quality_ratchet.git", return_value=before):
            guard_configuration(self.root, files, {path})
            with self.assertRaisesRegex(ValueError, "suppression or declaration scope"):
                guard_configuration(self.root, {**files, path: after}, {path})
        # Same line and identical annotation, but its target declaration changes.
        self.assertTrue(suppression_sites(before.replace("first()", "other()")) - suppression_sites(before))

    def test_multiline_suppression_argument_change_rejected(self):
        before = 'class A {\n @Suppress(\n "MagicNumber"\n )\n fun first() = 1\n}\n'
        after = before.replace('"MagicNumber"', '"LongMethod"')
        self.assertTrue(suppression_sites(after) - suppression_sites(before))

    def test_missing_detekt_file_rejected(self):
        self.detekt.unlink()
        with self.assertRaisesRegex(ValueError, "Missing evidence"):
            read_reports(self.detekt, self.kover)

    def test_empty_checkstyle_root_rejected(self):
        self.detekt.write_text('<checkstyle version="4.3"/>')
        with self.assertRaisesRegex(ValueError, "no checked files"):
            read_reports(self.detekt, self.kover)
        self.detekt.write_text('<checkstyle version="4.3"><file name="A.kt"/></checkstyle>')
        self.assertEqual({}, read_reports(self.detekt, self.kover)["detekt"])

    def test_unrelated_kover_report_rejected(self):
        good = fixture_coverage()
        for report in (good.replace(REPORT_NAME, "Unrelated"),
                       good.replace("org/ecangi/agent", "other/package"),
                       f'<report name="{REPORT_NAME}"><counter type="LINE" covered="20" missed="0"/>'
                       '<counter type="BRANCH" covered="8" missed="0"/></report>'):
            self.kover.write_text(report)
            with self.assertRaisesRegex(ValueError, "Unrelated or empty"):
                read_reports(self.detekt, self.kover)
        self.kover.write_text(good)
        with self.assertRaisesRegex(ValueError, "denominator"):
            read_reports(self.detekt, self.kover, {"LINE": [10, 21], "BRANCH": [2, 8]})
        self.kover.write_text(good.replace('covered="10"', 'covered="11"', 1))
        with self.assertRaisesRegex(ValueError, "Inconsistent"):
            read_reports(self.detekt, self.kover)


if __name__ == "__main__":
    unittest.main()
