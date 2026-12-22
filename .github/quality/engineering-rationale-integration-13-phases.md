# Engineering rationale: one-time re-measure of the floor for the integrated 13-phase candidate

Owner authorization (2026-12-22 19:44, Asia/Beirut): one-time re-measure of the Detekt and Kover reference limits
for this integration merge only, with a waiver of the "no Detekt change" condition for this single merge. Conditions:
every per-rule increase documented, no rule disabled, no test deleted or weakened, coverage floors not lowered,
the new limits fixed with no future increase allowed and lowered as findings are fixed, original evidence kept.

Measured on code commit 45c94f9d809e0ace883bc189b9dde601cd5ceb60 (CI run 51122821283 on head d9203b8f, which adds only
claude-audit.json; artifact quality-ratchet-evidence, id 17574287490). Original XML sha256:
detekt.xml cf39ed88dc793822eb8708cc7cc5115ce5835f83eed1c612c39af5d1a41722da,
reportDebug.xml c41d62746ea48358f940874f30c647ec7f15c5cb6d2c1deb6696c4a68faeaf3d.
All numbers below are computed from that artifact and from the previous floor file; none is typed by hand.

Why: the previous floor (51b67ae2 lineage) predates the merge of phases 1-13 into eagle-final-premerge. The merged code adds
about 4,900 measured lines, so the Kover denominator differs ("denominator differs from the reviewed module"), and
per-rule Detekt counts rose with the merged phases (not with the F17/F6/F8/F9 fixes: those moved Detekt 6716 -> 6709).

| Measure | Previous floor | New floor |
| --- | --- | --- |
| Kover :app LINE | 15122/22054 (68.5681%) | 18584/26946 (68.9676%) |
| Kover :app BRANCH | 14404/24461 (58.8856%) | 17344/29331 (59.1320%) |
| Detekt total | 6298 | 6709 (+411) |

Coverage ratios both rose, so the owner's condition that coverage floors are not lowered holds
(integer check: new_covered x old_total >= old_covered x new_total, LINE 409851536 >= 407477412,
BRANCH 424251584 >= 422483724).

Detekt findings by rule that changed (every changed rule):

| Rule | Before | After | Change |
| --- | --- | --- | --- |
| ComplexCondition | 91 | 92 | +1 |
| CyclomaticComplexMethod | 162 | 171 | +9 |
| EmptyDefaultConstructor | 0 | 1 | +1 |
| ExplicitItLambdaParameter | 2 | 3 | +1 |
| FunctionNaming | 55 | 56 | +1 |
| LongMethod | 31 | 33 | +2 |
| LongParameterList | 60 | 71 | +11 |
| LoopWithTooManyJumpStatements | 33 | 35 | +2 |
| MagicNumber | 1179 | 1236 | +57 |
| MaxLineLength | 3871 | 4176 | +305 |
| NestedBlockDepth | 34 | 33 | -1 |
| RethrowCaughtException | 1 | 0 | -1 |
| ReturnCount | 216 | 229 | +13 |
| SwallowedException | 18 | 16 | -2 |
| ThrowsCount | 24 | 25 | +1 |
| TooManyFunctions | 40 | 43 | +3 |
| UnusedParameter | 9 | 11 | +2 |
| UseCheckOrError | 8 | 15 | +7 |
| WildcardImport | 314 | 313 | -1 |

Security and data-safety review of the increases: every changed rule is a style, size or complexity rule
(line length, magic numbers, parameter count, return count, nesting, function count, naming). None of them is a
security, data-leak, crash or null-safety rule, and no rule that guards secrets, exceptions swallowing into data
loss or red lines rose (SwallowedException fell 18 -> 16). The only rule new to the floor is EmptyDefaultConstructor (1).

From now on: the floor is exactly these counts. quality_ratchet.compare rejects any rule above them and any
coverage ratio below them. No rule was disabled, no suppression or Detekt baseline file was added, no test was removed.
Limitation: written by Claude, who also wrote part of the code; GPT accepted the frozen candidate independently.
