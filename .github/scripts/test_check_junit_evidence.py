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

    def raw(self, body):
        (self.root / "TEST-fixture.xml").write_text(body, encoding="utf-8")
        return assess(self.root, {self.TARGET})

    def passing_suite(self):
        return ('<testsuite tests="1" failures="0" errors="0" skipped="0">'
                f'<testcase classname="{self.TARGET[0]}" name="{self.TARGET[1]}"/>'
                '</testsuite>')

    def test_hidden_failed_suite_and_root_counts_cannot_look_green(self):
        failing = ('<testsuite tests="1" failures="1" errors="0" skipped="0">'
                   '<testcase classname="fixture.Hidden" name="hidden"><failure>failed</failure>'
                   '</testcase></testsuite>')
        self.assertTrue(self.raw('<testsuites tests="2" failures="1" errors="0" skipped="0">'
                                 + self.passing_suite() + '<wrapper>' + failing
                                 + '</wrapper></testsuites>')[1])

    def test_wrapper_aggregate_counts_are_optional_but_must_agree_when_present(self):
        for attrs in ('tests="2"', 'failures="1"', 'errors="1"', 'skipped="1"', 'tests="bogus"'):
            with self.subTest(attrs=attrs):
                self.assertTrue(self.raw(f'<testsuites {attrs}>' + self.passing_suite()
                                         + '</testsuites>')[1])
        for attrs in ('', ' tests="1" failures="0" errors="0" skipped="0"'):
            with self.subTest(attrs=attrs):
                counts, problems = self.raw(f'<testsuites{attrs}>' + self.passing_suite()
                                            + '</testsuites>')
                self.assertEqual([], problems)
                self.assertEqual(1, counts['passed'])

    def test_suite_metadata_cannot_conceal_nested_test_outcomes(self):
        for markup in ('<wrapper><testcase classname="fixture.Hidden" name="secret">'
                       '<failure/></testcase></wrapper>',
                       '<system-out><failure/></system-out>',
                       '<properties><property name="x"><error/></property></properties>',
                       '<properties><wrapper><failure/></wrapper></properties>',
                       '<testsuite tests="0" failures="0" errors="0" skipped="0"/>'):
            with self.subTest(markup=markup):
                self.assertTrue(self.raw(self.passing_suite().replace('</testsuite>',
                                                                      markup + '</testsuite>'))[1])

    def test_normal_gradle_android_metadata_and_multiple_suites_are_accepted(self):
        first = self.passing_suite().replace('</testsuite>',
            '<properties><property name="device" value="fixture"/></properties>'
            '<system-out>escaped &lt;failure&gt; is text</system-out><system-err/>'
            '</testsuite>')
        second = ('<testsuite tests="1" failures="0" errors="0" skipped="0">'
                  '<testcase classname="fixture.Other" name="another"/></testsuite>')
        counts, problems = self.raw('<testsuites tests="2">' + first + second + '</testsuites>')
        self.assertEqual([], problems)
        self.assertEqual(2, counts['passed'])


if __name__ == "__main__":
    unittest.main()
