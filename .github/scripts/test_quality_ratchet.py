import tempfile
import unittest
from pathlib import Path

from quality_ratchet import TOOL_SETTINGS, compare, read_reports, require_pinned_baseline, guard_configuration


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
        self.kover.write_text(
            '<report name="app"><package name="fixture"/>'
            '<counter type="LINE" covered="10" missed="10"/>'
            '<counter type="BRANCH" covered="2" missed="6"/></report>'
        )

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
        self.kover.write_text('<report name="app"><counter type="LINE" covered="1" missed="1"/></report>')
        with self.assertRaises(ValueError):
            read_reports(self.detekt, self.kover)

    def test_baseline_cannot_be_rewritten_without_changing_trusted_pin(self):
        with self.assertRaisesRegex(ValueError, "engineering review"):
            require_pinned_baseline(b'{"new": "baseline"}')

    def test_filter_and_suppression_are_rejected_independently_of_totals(self):
        pinned = {
            "build.gradle.kts": "\n".join(TOOL_SETTINGS["build.gradle.kts"]),
            "app/build.gradle.kts": '\n'.join(TOOL_SETTINGS["app/build.gradle.kts"][:2])
                + '\ndetekt {\n    ignoreFailures = true\n    basePath = rootDir.path\n}\n',
        }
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



if __name__ == "__main__":
    unittest.main()
