# D2-AUD-06 — arithmetic precision boundary / independent review

**D2 OPEN. Release NO-GO.** This branch adds documentation only. Tested source: `d2a7a9867ed723d1ed1a13b96934a52289aea555`; Git tree `9f91d241e34571ff5a460e73569953f9796b757b`; baseline `9f91b3ab167d3a3e597a1859df4d26d744970af4`. [Exact diff](https://github.com/zalfaoac-alt/Ecangi-ai-agent/compare/9f91b3ab167d3a3e597a1859df4d26d744970af4...d2a7a9867ed723d1ed1a13b96934a52289aea555) and [implementation notes](https://github.com/zalfaoac-alt/Ecangi-ai-agent/blob/d2a7a9867ed723d1ed1a13b96934a52289aea555/docs/gpt-audit/D2-AUD-06-ARITHMETIC-BOUNDARY.md).

## Evidence before and after
On the baseline, 2 of 93 focused tests failed: the real tool emitted 9007199254740992 for both 9007199254740993 + 0 (operand rounding at conversion) and 9007199254740991 + 2 (unsafe result magnitude). The receipt verifier could agree with the rounded value because it reused Double arithmetic. The fix keeps the same engine, checks finite operands and finite output within ±(2^53−1), and rejects unsupported cases instead of issuing a success receipt. This is a conservative safe-magnitude policy, not decimal exactness or general arbitrary-precision arithmetic. It deliberately excludes some larger representable values. No C5 integration or receipt producer change on C5. Local GREEN 93/93.

## Original GitHub Actions evidence
[Run 48123449283](https://github.com/zalfaoac-alt/Ecangi-ai-agent/actions/runs/48123449283) attempt 1, [Job 147679984861](https://github.com/zalfaoac-alt/Ecangi-ai-agent/actions/runs/48123449283/job/147679984861), [artifact 16197675049](https://github.com/zalfaoac-alt/Ecangi-ai-agent/actions/runs/48123449283/artifacts/16197675049). Verified original archive SHA-256 `58afb85c960dc03f76e8760ad0ac2329b5f1bd7f69c78fea949c99a7eefd0768`, ZIP CRC, and embedded candidate SHA/tree/run/attempt. 272 JUnit XML reports: **1,467 passed, zero failures/errors, one declared live-provider skip** (`EagleExamTest.realAgentAgainstTheSpecification`). All four `D2ArithmeticPrecisionBoundaryTest` cases passed:
- `exactBoundaryAndOrdinaryNegativeFractionRemainVerified`
- `anIntegerThatRoundsDuringConversionCannotProduceAVerifiedReceipt`
- `nonFiniteOverflowAndMalformedRequestsDoNotReturnAReceipt`
- `safeOperandsMustNotProduceAnUnsafeIntegerResult`

Earlier arithmetic receipt cases 3/3 and web status cases 2/2 also passed on this candidate. Android/device acceptance and live-provider behavior were not tested on this candidate.

## Independent review requested
Verify the archive directly and inspect both operand and output checks as well as the actual native producer and independent receipt verifier. Preserve C5's explicit operation/operand identity at authorized integration; do not merge the branches here. Record a scoped verdict (accepted, changes required, or insufficient evidence), not D2 closure. No signing, publication or release.
