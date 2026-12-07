"""Offline D6 byte-verification regressions; no APK or live service required."""
from copy import deepcopy
from pathlib import Path
import json
import subprocess
import sys
from tempfile import TemporaryDirectory
import unittest

from stage_gate_evidence import RULES, digest, verify
from d6_audit_evidence import verify_bundle


class D6AuditEvidenceTest(unittest.TestCase):
    def setUp(self):
        temp = TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name).resolve()
        self.sha, self.tree = 'a' * 40, 'b' * 40
        self.manifests, self.roots = [], {}
        for role, patterns in RULES.items():
            root = self.root / role
            self.roots[role] = root
            files = {}
            for pattern in patterns:
                name = pattern.replace('/**/', '/nested/').replace('*', 'fixture')
                path = root / name
                path.parent.mkdir(parents=True, exist_ok=True)
                path.write_bytes(role.encode() + b': original')
                files[name] = {'bytes': path.stat().st_size, 'sha256': digest(path)}
            self.manifests.append({'schema': 1, 'role': role, 'sha': self.sha,
                                   'tree': self.tree, 'run': '12', 'attempt': '1', 'files': files})

    def check(self):
        verify_bundle(self.sha, self.tree, self.manifests, self.roots)

    def quality_file(self):
        return self.roots['quality'] / 'stage-gate/quality-tests.txt'

    def test_complete_matching_bundle(self):
        self.check()

    def test_changed_bytes_same_size_rejected(self):
        path = self.quality_file()
        data = path.read_bytes()
        path.write_bytes(b'x' + data[1:])
        verify(self.sha, self.tree, self.manifests)  # original metadata-only gate still succeeds
        with self.assertRaisesRegex(ValueError, 'digest mismatch'):
            self.check()

    def test_missing_file_rejected(self):
        self.quality_file().unlink()
        with self.assertRaisesRegex(ValueError, 'missing'):
            self.check()

    def test_wrong_size_rejected(self):
        self.quality_file().write_bytes(b'')
        with self.assertRaisesRegex(ValueError, 'size mismatch'):
            self.check()

    def test_symlink_rejected_even_with_matching_bytes(self):
        path = self.quality_file()
        external = self.root / 'outside.txt'
        external.write_bytes(path.read_bytes())
        path.unlink()
        path.symlink_to(external)
        with self.assertRaisesRegex(ValueError, 'link'):
            self.check()

    def test_swapped_android_roots_rejected(self):
        self.roots['android-34'], self.roots['android-35'] = self.roots['android-35'], self.roots['android-34']
        with self.assertRaisesRegex(ValueError, 'digest mismatch'):
            self.check()

    def test_duplicate_root_rejected(self):
        self.roots['android-35'] = self.roots['android-34']
        with self.assertRaisesRegex(ValueError, 'distinct'):
            self.check()

    def test_mixed_sha_and_attempt_remain_rejected(self):
        original = deepcopy(self.manifests)
        for field, value in [('sha', 'c' * 40), ('attempt', '2')]:
            self.manifests = deepcopy(original)
            next(m for m in self.manifests if m['role'] == 'android-35')[field] = value
            with self.subTest(field=field), self.assertRaises(ValueError):
                self.check()

    def test_missing_role_root_rejected(self):
        del self.roots['quality']
        with self.assertRaisesRegex(ValueError, 'role roots'):
            self.check()


    def cli(self):
        return subprocess.run([sys.executable, str(Path(__file__).with_name('d6_audit_evidence.py')),
                               self.sha, self.tree, str(self.root)], capture_output=True, text=True)

    def write_manifests(self):
        for manifest in self.manifests:
            (self.roots[manifest['role']] / 'manifest.json').write_text(json.dumps(manifest))

    def test_cli_matching_and_tampered_bundle(self):
        self.write_manifests()
        result = self.cli()
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertIn('review still required', result.stdout)
        self.quality_file().write_bytes(b'changed')
        result = self.cli()
        self.assertEqual(1, result.returncode)
        self.assertIn('D6 audit rejected', result.stderr)

    def test_cli_rejects_manifest_symlink(self):
        self.write_manifests()
        path = self.roots['quality'] / 'manifest.json'
        external = self.root / 'outside.json'
        path.rename(external)
        path.symlink_to(external)
        result = self.cli()
        self.assertEqual(1, result.returncode)
        self.assertIn('link', result.stderr)

if __name__ == '__main__':
    unittest.main()
