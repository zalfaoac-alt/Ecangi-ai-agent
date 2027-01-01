"""Synthetic XML only: ensure the receipt rejects missing, non-green and invalid runtime evidence."""
import json
import os
import pathlib
import shutil
import subprocess
import sys
import tempfile
import unittest
import xml.etree.ElementTree as ET

SCRIPTS = pathlib.Path(__file__).resolve().parent
RECEIPT = pathlib.Path(os.environ.get("EAGLE_RECEIPT_SCRIPT", str(SCRIPTS / "runtime_cognition_receipt.py")))
ENTRY = {
    "org.ecangi.agent.iaaa.cognitionruntime.CognitionModuleTest#actualOrchestratorRoutesTheOwnerQuestionThroughP15WithoutTools",
    "org.ecangi.agent.iaaa.cognitionruntime.CognitionModuleTest#currentP15DecisiveRefutationReachesP16WithoutReadingOtherProjects",
    "org.ecangi.agent.cleanv2.SessionToolApprovalTest#cognitionApprovalShowsOnlyTheOwnersActualQuestionAndLabCanBeDenied",
}
PLAN = json.loads((SCRIPTS / "runtime-cognition-audit100.json").read_text())
EXACT = {a["selector"] for a in PLAN if a["method"] == "EXACT_JUNIT"}


class RuntimeReceiptGateTest(unittest.TestCase):
    def fixture(self, missing=None, skipped=None):
        with tempfile.TemporaryDirectory() as tmp:
            root = pathlib.Path(tmp)
            subprocess.run(["git", "init", "-q", tmp], check=True)
            subprocess.run(["git", "-C", tmp, "-c", "user.name=Fixture", "-c", "user.email=fixture@example.invalid",
                            "commit", "-q", "--allow-empty", "-m", "Synthetic receipt fixture"], check=True)
            sha = subprocess.check_output(["git", "-C", tmp, "rev-parse", "HEAD"], text=True).strip()
            path = root / ".github/scripts"
            path.mkdir(parents=True)
            shutil.copyfile(SCRIPTS / "runtime-cognition-audit100.json", path / "runtime-cognition-audit100.json")
            quality = root / ".github/quality"
            quality.mkdir()
            for name in ("ratchet-baseline.json", "ratchet-baseline.sha256"):
                shutil.copyfile(SCRIPTS.parent / "quality" / name, quality / name)
            rows = ET.Element("testsuite")
            for key in sorted(ENTRY | EXACT):
                if key == missing:
                    continue
                classname, name = key.split("#", 1)
                case = ET.SubElement(rows, "testcase", classname=classname, name=name)
                if key == skipped:
                    ET.SubElement(case, "skipped")
            # Enough unrelated passing tests to demonstrate that a high aggregate count is NOT sufficient.
            for i in range(5857):
                ET.SubElement(rows, "testcase", classname="synthetic.Filler", name=f"test{i}")
            result = root / "app/build/test-results/testDebugUnitTest"
            result.mkdir(parents=True)
            ET.ElementTree(rows).write(result / "TEST-synthetic.xml")
            return subprocess.run([sys.executable, str(RECEIPT)], cwd=root, env={**os.environ, "GITHUB_SHA": sha},
                                  capture_output=True, text=True)

    def test_all_exact_pass(self):
        result = self.fixture()
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertIn("RUNTIME_ENTRY_TESTS_PASS True", result.stdout)
        lines = [line for line in result.stdout.splitlines() if line.startswith("RUNTIME_AUDIT_EVIDENCE ")]
        self.assertEqual(88, len(lines))
        self.assertTrue(all(json.loads(line.split(" ", 1)[1])["state"] == "passed" for line in lines))

    def test_missing_exact_selector_fails_even_with_large_count(self):
        result = self.fixture(missing=next(iter(sorted(EXACT - ENTRY))))
        self.assertNotEqual(0, result.returncode, "missing selector was silently accepted")
        self.assertIn("RUNTIME_EXACT_JUNIT_GATE FAIL", result.stdout)

    def test_skipped_exact_selector_fails(self):
        result = self.fixture(skipped=next(iter(sorted(EXACT - ENTRY))))
        self.assertNotEqual(0, result.returncode, "skipped selector was silently accepted")
        self.assertIn("RUNTIME_EXACT_JUNIT_GATE FAIL", result.stdout)

    def test_missing_entry_fails(self):
        result = self.fixture(missing=next(iter(sorted(ENTRY))))
        self.assertNotEqual(0, result.returncode, "entry gate was silently accepted")
        self.assertIn("RUNTIME_ENTRY_TESTS_PASS False", result.stdout)
        self.assertIn("RUNTIME_EXACT_JUNIT_GATE FAIL", result.stdout)


if __name__ == "__main__":
    unittest.main()
