# D2-AUD-05 — scoped web receipt handoff

**D2 OPEN; RELEASE NO-GO.** Documentation-only handoff. Production candidate `9f91b3ab167d3a3e597a1859df4d26d744970af4`, Git tree `566b6cfb9e1914c325d5a16308bd64fcf569c882`, baseline `d15849ec81b1b36189438a697ac43ac39b4a2001`. [Exact diff](https://github.com/zalfaoac-alt/Ecangi-ai-agent/compare/d15849ec81b1b36189438a697ac43ac39b4a2001...9f91b3ab167d3a3e597a1859df4d26d744970af4).

## Defect, RED, GREEN
- On the baseline 2 of 89 targeted JVM cases failed: actual TaskRunner persisted a failed search carrying partial hits as verified, and the verifier accepted a failed page read receipt. No live service was used.
- Root cause: web branches in StepVerifier used evidence payloads without first applying the receipt status check already enforced in ReturnedToolResult. A tool returning normally is not evidence of success.
- The fix reuses ReturnedToolResult.acceptedReceipt for both web verifiers and retains the requirement for nonempty search proof and typed page identity. Raw failures remain available for diagnosis and the existing retry path. No C6 producer changes. Local GREEN: 89/89.
- New tests: D2WebReceiptStatusTest.failedSearchWithPartialHitsCannotBecomeADurablyVerifiedStep and D2WebReceiptStatusTest.explicitPageFailureOrIncompleteEnvelopeCannotBeVerified.

## Original hosted evidence
[GitHub Actions run 48122505270, attempt 1](https://github.com/zalfaoac-alt/Ecangi-ai-agent/actions/runs/48122505270), [job 147676613898](https://github.com/zalfaoac-alt/Ecangi-ai-agent/actions/runs/48122505270/job/147676613898), [artifact 16196770614](https://github.com/zalfaoac-alt/Ecangi-ai-agent/actions/runs/48122505270/artifacts/16196770614). Original archive SHA-256: `ab5e1717efc4f02bee85ddf5c115cd1270c75589ef04b5d561ea07e280599313`. Downloaded and checked SHA-256 and ZIP CRC. Embedded candidate, tree, run and attempt match. 271 JUnit XML files: 1,463 pass, 0 failures/errors, 1 declared live-provider skip; both targeted cases pass. Android/device and real-provider behavior were not tested for this candidate. This is not acceptance of all receipt/status contracts.

## Independent review request
Verify archive and identity directly, inspect the failing receipts and persistence assertions in the diff, confirm negative cases cannot become verified and valid web evidence is preserved, and return a scope-limited verdict (accepted, changes required, or insufficient evidence). Do not integrate frozen branches, sign, publish or release.
