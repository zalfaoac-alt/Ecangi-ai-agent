# Engineering rationale: Provider Independence integration (Kover denominator only)

Owner order 2026-12-23 "OWNER INTEGRATION AUTHORIZATION", steps 1 to 3 and 5. Only the measured denominator moves; both
ratios rise. No Detekt limit was raised, no rule disabled, no test deleted or weakened.

Accepted candidate: 4f6293045b50c72115e12c6e1122b82c0c2bb082 (PIN-01 to PIN-09 closed, accepted for integration by GPT).
Merge commit: fd573af8cb5d21ea41cfa73cdd00ca0ee27fb2a0, base 6c4671bb. Its tree is identical to the accepted candidate.

First measurement, run 51198101655: LINE 19784/28394 (69.6767%), just below the floor of 69.7078%. The floor was not
lowered. Four tests were added in 73bee50ae4dfa97b2a4b88543b037ed3006cc3d1 for code of this phase that no test reached:
opening a mail, a conversation and an attachment over Gmail's own server, and a reply that is certainly not sent.
No production file changed after the accepted candidate.

Second measurement, run 51199488668 (Minimal Core, branch integration-staging-independence), head
8f3397d1b8e2733631790b422d059e933f8415c3, an audit-only child of 73bee50a. It failed only at the ratchet denominator check.
detekt.xml 71bc0e28f9f0be7a0d10022baaffde949b04d8cb20399dca9a7d1358858546e3
reportDebug.xml 1fe01e1c863b7791562e09c3ec5ed1c531fa97b03c4e8e0ee25b9392229a9a54
JUnit on that run: 3195 cases, 0 failed, 0 errors, 1 skipped.

| Measure | Previous floor | New floor |
| --- | --- | --- |
| Kover :app LINE | 19201/27545 (69.7078%) | 19805/28394 (69.7507%) |
| Kover :app BRANCH | 17989/29983 (59.9973%) | 18611/30916 (60.1986%) |
| Detekt MaxLineLength | 4176 | 4173 (tightened) |
| Detekt total | 6708 | 6705 |

Integer check new_covered x old_total >= old_covered x new_total: LINE 545528725 >= 545193194; BRANCH 558013613 >= 556147924.
Why the denominator moved: the phase adds new production files with their own tests.

## One branch that depended on timing

Run 51200386501 on f02b9466 measured BRANCH 18610/30916, one below the floor, with the same code. The only difference
between the reports is InsightPorts.kt:119 (Guard.tryUse, the retry when two callers reserve a call at the same instant),
which existed before this phase and was reached only by chance. The floor was not lowered. A test now makes eight callers
compete and requires the exact budget (InsightPortsTest.theBudgetIsExactWhenManyCallersCompete).

## One test that depended on the clock

Run 51203068630 on 97366ac5 failed MemoryBackupTest.secretsTypedInAChatAreMaskedInTheBackup, which passed on the same
code in run 51203068618. Not a leak: the test searches the whole backup for "4111", and its export time was the second
1797984111 (2026-12-23T00:01:51Z, the timestamp in that JUnit file). The export time is now fixed in the test. Its
assertions are kept and one was added. Production code is unchanged.
