"""Independent test-only PDFium baseline. Never an Eagle acceptance oracle."""
import hashlib
import json
from pathlib import Path
import unicodedata
import pypdfium2 as pdfium

ROOT = Path(__file__).resolve().parents[1] / 'arabic-pdf'
EXPECTED = {
    '01': (0, 38), '02': (0, 69), '03': (6, 47), '04': (2, 65),
    '05': (31, 115), '06': (4, 45), '07': (0, 54), '08': (0, 68),
    '09': (45, 45), '10': (26, 60), '11': (0, 84), '12': (24, 61),
}


def require(ok, message):
    if not ok:
        raise AssertionError(message)


def distance(a, b):
    row = list(range(len(b) + 1))
    for i, x in enumerate(a, 1):
        nxt = [i]
        for j, y in enumerate(b, 1):
            nxt.append(min(nxt[-1] + 1, row[j] + 1, row[j - 1] + (x != y)))
        row = nxt
    return row[-1]


def diagnostic(s):
    return ' '.join(unicodedata.normalize('NFC', s).split())


def extract(path):
    with pdfium.PdfDocument(path) as doc:
        parts = []
        for i in range(len(doc)):
            page = doc[i]
            try:
                textpage = page.get_textpage()
                try:
                    parts.append(textpage.get_text_range())
                finally:
                    textpage.close()
            finally:
                page.close()
        return '\n'.join(parts), len(doc)


def main():
    versions = [str(pdfium.PYPDFIUM_INFO), str(pdfium.PDFIUM_INFO)]
    require(versions == ['5.8.0', '149.0.7825.0'], f'Unpinned engine: {versions}')
    manifest = json.loads((ROOT / 'manifest.json').read_text(encoding='utf-8'))
    rows, seen, absent, errors = [], set(), [], []
    for f in manifest['fixtures']:
        path = ROOT / f['file']
        if f['sha256'] is None:
            require(not path.exists(), f'Unpinned recipe fixture: {path.name}')
            absent.append(path.name)
            continue
        case = path.name[:2]
        require(case not in seen and case in EXPECTED, f'Unexpected fixture: {path.name}')
        seen.add(case)
        data = path.read_bytes()
        require(hashlib.sha256(data).hexdigest() == f['sha256'], f'Hash mismatch: {path.name}')
        require(len(data) == f['bytes'], f'Size mismatch: {path.name}')
        raw, pages = extract(path)
        require(pages == f['pages'], f'Page count mismatch: {path.name}')
        ref = f['expected_text']
        a, b = diagnostic(ref), diagnostic(raw)
        d = distance(a, b)
        raw_d = distance(ref, raw)
        if (d, len(a)) != EXPECTED[case]:
            errors.append(f'{case}: diagnostic baseline changed: {d}/{len(a)}')
        if case == '09' and raw:
            errors.append('09: image-only text not empty')
        rows.append(dict(file=path.name, raw_text=raw, raw_edits=raw_d,
                         raw_reference_length=len(ref), raw_cer=raw_d / len(ref),
                         raw_exact=raw == ref, diagnostic_edits=d,
                         diagnostic_reference_length=len(a), diagnostic_cer=d / len(a),
                         diagnostic_exact=a == b, image_only=f['image_only']))
    require(seen == set(EXPECTED), 'Missing corpus cases')
    require(len(absent) == 2, 'Recipe-only case count changed')
    print(json.dumps(dict(engine=versions, method='get_text_range; NFC + split/join diagnostic only',
                          rows=rows, recipe_only=absent, errors=errors,
                          host_regression='PASS' if not errors else 'FAIL',
                          eagle_acceptance='NOT_TESTED'), ensure_ascii=False, indent=2))
    return int(bool(errors))


if __name__ == '__main__':
    raise SystemExit(main())
