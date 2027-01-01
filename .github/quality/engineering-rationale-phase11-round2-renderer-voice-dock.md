# Engineering rationale: Phase 11 round 2 (voice, bottom panel, renderer) Kover re-measure

Owner authorization: owner message of 2026-12-23 01:21, given for exactly this baseline update ("you may make this change as
long as it does not affect the app's quality or endanger its build"). Conditions kept: no Detekt rule disabled or weakened,
no coverage floor lowered, no test deleted, weakened or skipped, `source_sha` unchanged, no future increase of any limit.

Code: branch phase11-round2-fixes, reviewed code e5fbe78d226dfd735c11fa31c2ce7c19d3bc26a0.
Measured on CI run 51194671217 (Minimal Core), head 79c21414bdb3e737bc4782f32968e3cca7f2e355, an audit-only child of
that code. The run compiled and passed every unit test; it failed only at the ratchet denominator check.
detekt.xml 67df3426df0e703cf1ad9fe505967c2bc0bfd126b316ba21fc5542981a30c086
reportDebug.xml 28368e7094068c6e2e473be5c112384f681c6acc8f5ff5556d613b18b716e8c7

| Measure | Previous floor | New floor |
| --- | --- | --- |
| Kover :app LINE | 19201/27545 (69.7078%) | 19764/28337 (69.7463%) |
| Kover :app BRANCH | 17989/29983 (59.9973%) | 18634/30582 (60.9313%) |
| Detekt ComplexCondition | 92 | 91 (tightened) |
| Detekt CyclomaticComplexMethod | 171 | 170 (tightened) |
| Detekt FunctionNaming | 56 | 55 (tightened) |
| Detekt MaxLineLength | 4176 | 4175 (tightened) |
| Detekt ReturnCount | 229 | 228 (tightened) |
| Detekt total | 6708 | 6703 |

Integer check new_covered x old_total >= old_covered x new_total: LINE 19764x27545 >= 19201x28337; BRANCH 18634x29983 >= 17989x30582.
Why the denominator moved: this round adds the voice package, the bottom panel, the Markdown renderer extensions and their tests.
The first measurement of that code lowered both ratios (LINE 69.14%, BRANCH 59.73%) because Android-only screens cannot run in
JVM tests, so before re-measuring, new test files for pure logic elsewhere in the app were added until both ratios were above the
previous floor. No test was removed or weakened; one existing test (MarkdownLiteTest fencedCodeIsKeptVerbatim) was made
stricter to pin the new code-language field.
