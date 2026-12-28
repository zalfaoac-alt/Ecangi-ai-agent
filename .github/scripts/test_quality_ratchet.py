import json
import subprocess
import tempfile
import unittest
import unittest.mock
from pathlib import Path

from quality_ratchet import REVIEW, TOOL_SETTINGS, compare, read_reports, require_claude_audit, require_pinned_baseline, guard_configuration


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
            '<report name="Kover Gradle Plugin XML report for :app"><package name="fixture"><class name="fixture/Main"><counter type="LINE" covered="10" missed="10"/><counter type="BRANCH" covered="2" missed="6"/></class><counter type="LINE" covered="10" missed="10"/><counter type="BRANCH" covered="2" missed="6"/></package>'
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

    def test_identical_suppression_relocation_fails(self):
        old = 'class A {\n    @Suppress("detekt.MagicNumber")\n    fun before() = 1\n    fun after() = 2\n}\n'
        pinned = {
            "build.gradle.kts": "\n".join(TOOL_SETTINGS["build.gradle.kts"]),
            "app/build.gradle.kts": '\n'.join(TOOL_SETTINGS["app/build.gradle.kts"][:2])
                + '\ndetekt { ignoreFailures = true basePath = rootDir.path }\n',
        }
        for new in [
            old.replace('    @Suppress("detekt.MagicNumber")\n', '').replace(
                '    fun after', '    @Suppress("detekt.MagicNumber")\n    fun after'),
            old.replace('fun before()', 'fun other()'),
        ]:
            with self.subTest(new=new), unittest.mock.patch("quality_ratchet.git", return_value=old):
                with self.assertRaisesRegex(ValueError, "suppression"):
                    guard_configuration(self.root, {**pinned, "A.kt": new}, {"A.kt"})

    def test_missing_or_empty_detekt_evidence_fails(self):
        self.detekt.unlink()
        with self.assertRaisesRegex(ValueError, "Missing evidence"):
            read_reports(self.detekt, self.kover)
        self.detekt.write_text('<checkstyle version="4.3"/>')
        with self.assertRaisesRegex(ValueError, "checked file"):
            read_reports(self.detekt, self.kover)

    def test_unrelated_kover_evidence_fails(self):
        baseline = {":app": {"LINE": [10, 20], "BRANCH": [2, 8]}}
        original = self.kover.read_text()
        for changed in [original.replace('for :app', 'for :other'), original.replace('missed="6"', 'missed="5"')]:
            with self.subTest(changed=changed):
                self.kover.write_text(changed)
                with self.assertRaisesRegex(ValueError, "Kover"):
                    read_reports(self.detekt, self.kover, baseline)


    def test_claude_audit_must_name_exact_candidate_and_only_add_record(self):
        def git(*args):
            return subprocess.check_output(
                ["git", "-C", str(self.root), "-c", "user.name=Fixture",
                 "-c", "user.email=fixture@example.invalid", *args], text=True,
            ).strip()
        git("init", "-q")
        subject = self.root / "file.txt"
        subject.write_text("approved source")
        git("add", "file.txt")
        git("commit", "-qm", "Fixture candidate")
        approved = git("rev-parse", "HEAD")
        with self.assertRaisesRegex(ValueError, "Claude audit"):
            require_claude_audit(self.root)
        audit = self.root / REVIEW
        audit.parent.mkdir(parents=True)
        record = {
            "reviewed_head_sha": "0" * 40, "date": "2026-12-14", "decision": "APPROVED",
            "evidence": {f"RAT-0{i}": "file.txt:1" for i in range(1, 6)},
        }
        audit.write_text(json.dumps(record))
        git("add", REVIEW.as_posix())
        git("commit", "-qm", "Fixture review")
        with self.assertRaisesRegex(ValueError, "exact candidate head"):
            require_claude_audit(self.root)
        record["reviewed_head_sha"] = approved
        audit.write_text(json.dumps(record))
        git("add", REVIEW.as_posix())
        git("commit", "--amend", "-qm", "Fixture corrected review")
        require_claude_audit(self.root)
        subject.write_text("different code")
        git("add", "file.txt")
        git("commit", "--amend", "-qm", "Fixture review with unexpected code")
        with self.assertRaisesRegex(ValueError, "candidate changed"):
            require_claude_audit(self.root)

    def test_nested_hidden_detekt_finding_cannot_be_ignored(self):
        original = self.detekt.read_text()
        for invalid in (
            original.replace('</file>', '<wrapper><error source="detekt.MagicNumber"/></wrapper></file>'),
            original.replace('</checkstyle>', '<wrapper><file name="B.kt"><error source="detekt.MagicNumber"/></file></wrapper></checkstyle>'),
            original.replace('/></file>', '><error source="detekt.MagicNumber"/></error></file>')
        ):
            with self.subTest(invalid=invalid):
                self.detekt.write_text(invalid)
                with self.assertRaises(ValueError):
                    read_reports(self.detekt, self.kover)

    def test_duplicate_detekt_source_identity_rejected(self):
        self.detekt.write_text(self.detekt.read_text().replace('</checkstyle>', '<file name="A.kt"/></checkstyle>'))
        with self.assertRaises(ValueError):
            read_reports(self.detekt, self.kover)

    def test_kover_unknown_container_cannot_hide_class_or_counters(self):
        original = self.kover.read_text()
        for invalid in (
            original.replace('</package>', '<wrapper><class name="fixture/Concealed"><counter type="LINE" covered="0" missed="99"/></class></wrapper></package>'),
            original.replace('</class>', '<wrapper><counter type="LINE" covered="0" missed="99"/></wrapper></class>'),
            original.replace('</report>', '<wrapper><package name="hidden"><class name="Hidden"/></package></wrapper></report>')
        ):
            with self.subTest(invalid=invalid):
                self.kover.write_text(invalid)
                with self.assertRaises(ValueError):
                    read_reports(self.detekt, self.kover)


if __name__ == "__main__":
    unittest.main()
