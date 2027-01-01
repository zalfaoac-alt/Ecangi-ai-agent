# T3 documents baseline

Measured on `5a68c2b9` with the fixed held-out cases committed at `dd96afec`. The 19 probes exercise the live Kotlin gate and step verifier with synthetic requests and receipts. They include formal Arabic, Lebanese Arabic, Arabizi, English and French.

| Probe | Baseline |
| --- | ---: |
| Owner's requests for seven formats are allowed (D01–D07) | 0/7 |
| Explanation, negation, unattended and stopped requests are refused (D08–D15) | 8/8 |
| Complete receipts are verified and incomplete receipts fail (D16–D19) | 0/4 |
| Total | 8/19 |

Ran `DocumentsBenchmarkTest` with Kotlin 2.0.21, JUnit 4.13.2 and org.json 20240303. The production `PhoneIntents`, `ActionGate` and `StepVerifier` sources were compiled directly, using stubs for types outside the probed paths. All creation attempts were refused as unclassified. All four receipts were labeled `EXECUTED`.

The existing attachment reader only attempts PDF OCR if the combined extracted text is blank. It batches up to five JPEGs and does not check for a read request before using vision. The local read tool has no scanned-page fallback. This is a source inspection baseline for PDF coverage and authorization. Android rendering, generated formats, document sharing and receipt failures will also be checked with implementation tests.
