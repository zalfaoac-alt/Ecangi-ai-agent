# Independent host PDFium corpus regression — test only

Use an isolated Linux CI job, JDK 17+ and Python 3. No Android or production dependencies. From `docs/overnight-dec14`:

```sh
python3 -m venv .oracle-venv
.oracle-venv/bin/python -m pip install --only-binary=:all: pypdfium2==5.8.0
java oracle/PdfiumCorpusCheck.java .oracle-venv/bin/python > pdfium-report.json
```

CI should retain stdout JSON and the process exit code; no workflow changes are included. Pin the actual wheel hash and dependency notices before adopting in CI. The check asserts the 12 fixture hashes, page counts, known diagnostic edit counts, empty scan and exact engine versions; recipe-only 13/14 are excluded explicitly. A failing comparison is not automatically a defect in Android: investigate version/method drift. Diagnostic NFC + whitespace normalization is NOT the production acceptance oracle. Preserve raw text; exact logical text remains required for Eagle. The JVM launcher uses a Python binding in a subprocess rather than a JVM-native binding. This avoids a Java 25 upgrade. JPDFium (MIT; PDFium BSD-style; Java 25) is a separate alternative requiring licence/dependency checks. pypdfium2 is Apache-2.0 OR BSD-3-Clause; PDFium BSD-style, with additional bundled third-party notices. No binaries redistributed here. Sources: https://pypdfium2.readthedocs.io/en/stable/readme.html ; https://pdfium.googlesource.com/pdfium/+/refs/heads/main/LICENSE ; https://pypi.org/project/pypdfium2/5.8.0/ ; https://github.com/Stirling-Tools/JPDFium/blob/main/NOTICE .

Local reproduction on 2026-12-14: JDK 21.0.12.1, pypdfium2 5.8.0, PDFium 149.0.7825.0. See report for actual results. Host check not Android acceptance and not yet executed by GitHub Actions.
