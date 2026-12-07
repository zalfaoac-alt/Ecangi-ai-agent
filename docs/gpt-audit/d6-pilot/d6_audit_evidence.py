"""Supplemental offline D6 audit of already extracted, trusted artifact directories.

Reuse the existing gate's metadata rules, then independently hash every declared
file. A match is not approval: Actions provenance, original ZIPs and actual
JUnit/Lint outcomes still require review. This does not change release gates.
"""
import argparse
import json
from pathlib import Path

from stage_gate_evidence import ROLES, digest, verify


def verify_bundle(expected, tree, manifests, roots):
    manifests = list(manifests)
    verify(expected, tree, manifests)
    if set(roots) != ROLES:
        raise ValueError('all five role roots are required')
    resolved = {}
    for role, root in roots.items():
        root = Path(root).absolute()
        if not root.is_dir():
            raise ValueError(f'{role}: missing artifact directory')
        if root.resolve(strict=True) != root:
            raise ValueError(f'{role}: artifact directory resolves via a link')
        resolved[role] = root
    if len(set(resolved.values())) != len(ROLES):
        raise ValueError('artifact role roots must be distinct')
    for manifest in manifests:
        role = manifest['role']
        root = resolved[role]
        for name, declared in manifest['files'].items():
            path = root / name
            if not path.is_file():
                raise ValueError(f'{role}: missing regular file: {name}')
            actual = path.resolve(strict=True)
            if actual != path or not actual.is_relative_to(root):
                raise ValueError(f'{role}: evidence resolves via a link: {name}')
            if path.stat().st_size != declared['bytes']:
                raise ValueError(f'{role}: size mismatch: {name}')
            if digest(path) != declared['sha256']:
                raise ValueError(f'{role}: digest mismatch: {name}')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('sha')
    parser.add_argument('tree')
    parser.add_argument('bundle', type=Path,
                        help='directory with one subdirectory per gate role, each containing manifest.json and the declared files')
    args = parser.parse_args()
    roots = {role: args.bundle / role for role in ROLES}
    try:
        manifests = []
        for role, root in roots.items():
            manifest_path = (root / 'manifest.json').absolute()
            if not manifest_path.is_file():
                raise ValueError(f'{role}: missing manifest')
            if manifest_path.resolve(strict=True) != manifest_path:
                raise ValueError(f'{role}: manifest resolves via a link')
            manifest = json.loads(manifest_path.read_text())
            if manifest.get('role') != role:
                raise ValueError(f'{role}: manifest role differs from directory')
            manifests.append(manifest)
        verify_bundle(args.sha, args.tree, manifests, roots)
    except (ValueError, OSError, RuntimeError, TypeError, AttributeError) as error:
        parser.exit(1, f'D6 audit rejected: {error}\n')
    print('D6 artifact bytes match declared manifests. Independent provenance and test-outcome review still required.')


if __name__ == '__main__':
    main()
