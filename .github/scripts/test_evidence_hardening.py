"""New counterexamples from AUDIT40 B21–B25; never use live or owner data."""
import hashlib
import json
import tempfile
import unittest
from pathlib import Path
from xml.etree import ElementTree as ET

from check_junit_evidence import assess
from requirement_evidence import problems
import quality_ratchet as quality


class EvidenceHardeningTest(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.root = Path(folder.name)
        self.target = ('fixture.WorkspaceTest', 'actual')

    def junit(self, marker):
        top = ET.Element('testsuite', tests='1', failures='0', errors='0', skipped='0')
        case = ET.SubElement(top, 'testcase', classname=self.target[0], name=self.target[1])
        if marker:
            case.append(ET.fromstring(marker))
        ET.ElementTree(top).write(self.root / 'TEST-fixture.xml')
        return assess(self.root, {self.target})

    def test_unknown_case_outcome_never_looks_like_pass(self):
        self.assertTrue(self.junit('<unexpected/>')[1])
        self.assertEqual([], self.junit('<system-out>fixture output</system-out>')[1])

    def test_nested_failure_never_looks_like_pass(self):
        self.assertTrue(self.junit('<wrapper><failure/></wrapper>')[1])
        self.assertTrue(self.junit('<system-out><failure/></system-out>')[1])

    def test_old_report_cannot_prove_empty_source_class(self):
        found, _ = problems({'DraftTest': ['QA-01']}, {'DraftTest': {'a.DraftTest': set()}}, {},
                            {('a.DraftTest', 'removed'): 'passed'}, set())
        self.assertTrue(found)

    def test_old_report_extra_method_cannot_pass_class_reference(self):
        found, _ = problems({'DraftTest': ['QA-01']}, {'DraftTest': {'a.DraftTest': {'kept'}}}, {},
                            {('a.DraftTest', 'kept'): 'passed', ('a.DraftTest', 'removed'): 'passed'}, set())
        self.assertTrue(found)
        self.assertEqual([], problems({'DraftTest': ['QA-01']}, {'DraftTest': {'a.DraftTest': {'kept'}}}, {},
                                     {('a.DraftTest', 'kept[1]'): 'passed'}, set())[0])

    @staticmethod
    def counters(covered, missed):
        return ''.join(f'<counter type="{m}" covered="{covered}" missed="{missed}"/>' for m in ('LINE', 'BRANCH'))

    def reports(self, root_counter, package_counter, class_counter, source_counter=None):
        report = self.root / 'kover.xml'
        detekt = self.root / 'detekt.xml'
        detekt.write_text('<checkstyle version="8"><file name="A.kt"><error source="detekt.X"/></file></checkstyle>')
        source = f'<sourcefile name="A.kt">{source_counter}</sourcefile>' if source_counter is not None else ''
        report.write_text('<report name="Kover Gradle Plugin XML report for :app"><package name="fixture">'
                          f'<class name="fixture/A">{class_counter}</class>{source}{package_counter}</package>{root_counter}</report>')
        return detekt, report

    def test_kover_root_must_equal_packages_and_classes(self):
        good = self.counters(10, 10)
        for parts in ((good, good, self.counters(0, 20)), (good, self.counters(0, 20), self.counters(0, 20))):
            with self.subTest(parts=parts), self.assertRaisesRegex(ValueError, 'Kover'):
                quality.read_reports(*self.reports(*parts))
        self.assertEqual([10, 20], quality.read_reports(*self.reports(good, good, good))['coverage'][':app']['LINE'])

    def test_kover_sourcefile_counters_cannot_contradict_package(self):
        good = self.counters(10, 10)
        with self.assertRaisesRegex(ValueError, 'Kover'):
            quality.read_reports(*self.reports(good, good, good, self.counters(0, 20)))
        self.assertEqual([10, 20], quality.read_reports(*self.reports(good, good, good, good))['coverage'][':app']['LINE'])

    def test_kover_duplicate_class_identity_cannot_inflate_totals(self):
        one = self.counters(10, 10)
        total = self.counters(20, 20)
        detekt, report = self.reports(total, total, one)
        text = report.read_text().replace('</class>', '</class><class name="fixture/A">' + one + '</class>', 1)
        report.write_text(text)
        with self.assertRaisesRegex(ValueError, 'Kover'):
            quality.read_reports(detekt, report)

    def test_detekt_receipt_is_bound_to_report_and_candidate_sha(self):
        report = self.root / 'detekt.xml'
        report.write_text('<checkstyle version="8"><file name="A.kt"/></checkstyle>')
        source = self.root / 'A.kt'
        source.write_text('synthetic')
        manifest = self.root / 'detekt-inputs.json'
        def sha(p): return hashlib.sha256(p.read_bytes()).hexdigest()
        current = {'schema': 1, 'source_sha': 'a'*40, 'report_sha256': sha(report),
                   'sources': [{'path': 'A.kt', 'sha256': sha(source)}]}
        for changed in ({**current, 'source_sha': 'b'*40}, {**current, 'report_sha256': 'c'*64},
                        {**current, 'sources': current['sources']*2}):
            manifest.write_text(json.dumps(changed))
            with self.assertRaisesRegex(ValueError, 'Detekt'):
                quality.validate_detekt_provenance(self.root, report, manifest, 'a'*40, {'A.kt'})

    def test_detekt_subset_receipt_does_not_prove_complete_input(self):
        report = self.root / 'detekt.xml'
        report.write_text('<checkstyle version="8"><file name="A.kt"><error source="detekt.X"/></file></checkstyle>')
        for name in ('A.kt', 'B.kt'):
            (self.root / name).write_text(name)
        def sha(p): return hashlib.sha256(p.read_bytes()).hexdigest()
        manifest = self.root / 'detekt-inputs.json'
        record = {'schema': 1, 'source_sha': 'a'*40, 'report_sha256': sha(report),
                  'sources': [{'path': 'A.kt', 'sha256': sha(self.root / 'A.kt')}]}
        manifest.write_text(json.dumps(record))
        with self.assertRaisesRegex(ValueError, 'Detekt'):
            quality.validate_detekt_provenance(self.root, report, manifest, 'a'*40, {'A.kt', 'B.kt'})
        record['sources'].append({'path': 'B.kt', 'sha256': sha(self.root / 'B.kt')})
        manifest.write_text(json.dumps(record))
        quality.validate_detekt_provenance(self.root, report, manifest, 'a'*40, {'A.kt', 'B.kt'})
        (self.root / 'B.kt').write_text('changed')
        with self.assertRaisesRegex(ValueError, 'Detekt'):
            quality.validate_detekt_provenance(self.root, report, manifest, 'a'*40, {'A.kt', 'B.kt'})


if __name__ == '__main__':
    unittest.main()
