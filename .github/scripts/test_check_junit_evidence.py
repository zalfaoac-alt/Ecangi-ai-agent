from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
from xml.etree import ElementTree as ET

from check_junit_evidence import assess, EXAM


class EvidenceGateTest(unittest.TestCase):
    TARGET = ("fixture.WorkspaceTest", "denialDoesNotWrite")

    def setUp(self):
        temp = TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)

    def report(self, items, tests=None):
        suite = ET.Element("testsuite", {
            "tests": str(len(items) if tests is None else tests),
            "skipped": str(sum(mark == "skipped" for _, mark in items)),
            "failures": str(sum(mark == "failure" for _, mark in items)),
            "errors": "0",
        })
        for (cls, name), mark in items:
            case = ET.SubElement(suite, "testcase", classname=cls, name=name)
            if mark:
                ET.SubElement(case, mark)
        ET.ElementTree(suite).write(self.root / "TEST-fixture.xml")

    def test_required_pass_and_exact_optional_live_skip(self):
        self.report([(self.TARGET, None), (EXAM, "skipped")])
        counts, problems = assess(self.root, {self.TARGET}, {EXAM})
        self.assertEqual([], problems)
        self.assertEqual((1, 1), (counts["passed"], counts["skipped"]))

    def test_required_skip_never_counts_as_pass(self):
        self.report([(self.TARGET, "skipped")])
        self.assertTrue(assess(self.root, {self.TARGET})[1])

    def test_no_results_or_missing_required_result_is_rejected(self):
        self.assertTrue(assess(self.root, {self.TARGET})[1])
        self.report([(EXAM, "skipped")])
        self.assertTrue(assess(self.root, {self.TARGET}, {EXAM})[1])

    def test_count_mismatch_or_failed_case_is_rejected(self):
        self.report([(self.TARGET, None)], tests=2)
        self.assertTrue(assess(self.root, {self.TARGET})[1])
        self.report([(self.TARGET, "failure")])
        self.assertTrue(assess(self.root, {self.TARGET})[1])

    def test_duplicate_ids_and_impostor_live_skip_are_rejected(self):
        self.report([(self.TARGET, None), (self.TARGET, None)])
        self.assertTrue(assess(self.root, {self.TARGET})[1])
        self.report([(self.TARGET, None), (("other.Class", EXAM[1]), "skipped")])
        self.assertTrue(assess(self.root, {self.TARGET}, {EXAM})[1])


if __name__ == "__main__":
    unittest.main()
