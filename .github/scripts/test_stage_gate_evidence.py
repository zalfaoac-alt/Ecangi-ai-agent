from copy import deepcopy
from pathlib import Path
import subprocess
from tempfile import TemporaryDirectory
import unittest

from stage_gate_evidence import RULES, checkout, collect, digest, git, verify


class StageGateEvidenceTest(unittest.TestCase):
    def setUp(self):
        tmp = TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        subprocess.run(["git", "init", "-q", str(self.root)], check=True)
        (self.root / "tracked").write_text("control")
        self.run_git("add", "tracked")
        self.run_git("-c", "user.name=Fixture", "-c", "user.email=fixture@example.invalid", "commit", "-qm", "fixture")
        self.sha = git(self.root, "rev-parse", "HEAD")
        self.tree = git(self.root, "rev-parse", "HEAD^{tree}")
        self.env = {"GITHUB_SHA": self.sha, "GITHUB_RUN_ID": "12", "GITHUB_RUN_ATTEMPT": "1"}

    def run_git(self, *args):
        subprocess.run(["git", "-C", str(self.root), *args], check=True)

    def create(self, name, data="synthetic"):
        dest = self.root / name
        dest.parent.mkdir(parents=True, exist_ok=True)
        dest.write_text(data)
        return dest

    def records(self):
        for patterns in RULES.values():
            for pattern in patterns:
                self.create(pattern.replace("/**/", "/nested/").replace("*", "fixture"))
        return [collect(self.root, role, self.env) for role in RULES]

    def test_checkout_rejects_a_wrong_event_or_tracked_mutation(self):
        self.assertEqual(self.tree, checkout(self.root, self.sha))
        with self.assertRaisesRegex(ValueError, "event SHA"):
            checkout(self.root, "0" * 40)
        (self.root / "tracked").write_text("different")
        with self.assertRaisesRegex(ValueError, "tracked source"):
            checkout(self.root, self.sha)

    def test_missing_or_empty_outputs_do_not_create_a_pass_manifest(self):
        with self.assertRaisesRegex(ValueError, "missing"):
            collect(self.root, "quality", self.env)
        self.create("stage-gate/quality-tests.txt", "")
        with self.assertRaisesRegex(ValueError, "empty"):
            collect(self.root, "quality", self.env)

    def test_collect_hashes_real_bytes_and_refuses_symlinks(self):
        p = self.create("stage-gate/quality-tests.txt", "before")
        manifest = collect(self.root, "quality", self.env)
        self.assertEqual(digest(p), manifest["files"]["stage-gate/quality-tests.txt"]["sha256"])
        p.write_text("after")
        self.assertNotEqual(digest(p), manifest["files"]["stage-gate/quality-tests.txt"]["sha256"])
        p.unlink()
        p.symlink_to(self.root / "tracked")
        with self.assertRaisesRegex(ValueError, "link"):
            collect(self.root, "quality", self.env)

    def test_only_complete_exact_source_and_attempt_set_is_eligible_for_review(self):
        records = self.records()
        verify(self.sha, self.tree, records)
        for bad_field, value in [("sha", "0" * 40), ("tree", "0" * 40), ("attempt", "2"), ("attempt", "0")]:
            broken = deepcopy(records)
            next(m for m in broken if m["role"] == "android-35")[bad_field] = value
            with self.subTest(field=bad_field, value=value), self.assertRaises(ValueError):
                verify(self.sha, self.tree, broken)
        with self.assertRaisesRegex(ValueError, "missing gate roles"):
            verify(self.sha, self.tree, records[:-1])
        with self.assertRaisesRegex(ValueError, "duplicate"):
            verify(self.sha, self.tree, [*records, records[0]])

    def test_bad_digest_or_unrelated_file_does_not_satisfy_required_evidence(self):
        records = self.records()
        unit = next(m for m in records if m["role"] == "unit")
        key = next(iter(unit["files"]))
        unit["files"][key]["sha256"] = "bogus"
        with self.assertRaisesRegex(ValueError, "invalid file digest"):
            verify(self.sha, self.tree, records)
        unit["files"] = {"irrelevant": {"sha256": "a" * 64, "bytes": 1}}
        with self.assertRaisesRegex(ValueError, "mandatory"):
            verify(self.sha, self.tree, records)


if __name__ == "__main__":
    unittest.main()
