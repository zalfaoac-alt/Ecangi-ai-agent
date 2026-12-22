# Eagle Phase 10 Overnight — master acceptance record

Status: ACCEPTED FOR PROGRESSION (independent verdict by GPT, received 2026-12-22). Not a final application acceptance.
Owner closure order: 2026-12-22 19:51 (Asia/Beirut). Phase 10 development and independent progression review are concluded.

## Frozen candidate (preserved, not modified)
- Branch phase10-overnight, head bcfa885538ac7dbc1e07431eb5e9810d903198da (code d16ef6cb1fb480cbde921c19855436d0fed16c32).
- Evidence: branch phase10-evidence-package, commit cc2b0fa13ea50e83b52404aa6b8e8ad927d61f89, folder phase10-evidence/.
- Gates on bcfa8855: Minimal Core 50776502795 SUCCESS; Quality Gate 50776502821 SUCCESS; Emulator UI Tests 50776502337 API 34 SUCCESS, API 35 SUCCESS on attempt 2.
- JUnit 2471 tests, 0 failures, 0 errors, 1 skipped; Phase 10: 48/48 PASSED. Kover LINE 15345/22363, BRANCH 14572/24683. Detekt 6300 (canonical hash d8487d4e...).

## Verification limitations stated by the auditor
- Full binary SHA-256 recomputation of the artifacts was not performed by GPT.
- Exhaustive raw JUnit verification was not performed by GPT.
(Claude recomputed every package hash after a fresh clone of the evidence branch: all matched.)

## Disclosed residuals (carried forward, not fixed)
1. Chinese public holidays are not modelled in SpendMeter (cost may be overstated, never understated).
2. deepseek-v4-flash (legacy name, billed at Flash price by DeepSeek) is recorded as unknown cost.
3. deepseek-chat / deepseek-reasoner are mapped to the Flash price in SpendMeter.kt:43, but are not listed on the official page: NOT VERIFIED.
4. ScheduleDeliveryAndroidTest (Doze) failed once on API 35 and passed on rerun; outside Phase 10; root cause NOT VERIFIED.
5. DeviceChatContractsTest.emptyProviderResponse... timed out once on intermediate head 6c46d7bd; root cause NOT VERIFIED.
6. About 10 duplicated research lines in OvernightWorker left as the owner ordered.
7. The morning brief cost is an estimate from token counts, never a billing figure.

## PHONE-TEST requirements (still open; must pass on the owner's phone)
- A real night run while charging on Wi-Fi inside the 12:00 AM to 7:00 AM window, with the morning brief delivered and readable.
- Stop on the phone during a running night step: work ends at once, nothing resumes after re-enable, including after a restart.
- Switching the Overnight module off cancels its queued tasks; they never resume by themselves (owner decision 2026-12-21).
- The brief shows the cost as an estimate, or as unknown when price data is missing.
- Peak-price waiting behaves as described on a weekday.

## Transfer to consolidated integration
- Phase 10 is already carried by the existing integration branch eagle-final-premerge (head d1cdb1d3 on 2026-12-22, 'integrated 13-phase candidate'); bcfa8855 is its ancestor (behind 0). No competing integration branch was created.
- Notice for the integration audit: after acceptance, the integration changed 8 Phase 10 files (commits 97fbec88 'INT-01 through INT-07' and fc0a90b1) and added OvernightAuthorization, OvernightReauthorization and 3 new test classes. The GPT verdict covers bcfa8855 only; these changes belong to the integration audit.
- Behaviour change to confirm with the owner: on the integration branch, overnight work is refused unless an explicit known monthly budget is set for the provider (UNKNOWN_BUDGET), and new or resumed night work needs a foreground approval of the plan. The owner's earlier rule (2026-12-11) was: no budget means no limit, only the meter is shown. The Stop listener remains synchronous there.

## Rules that still hold
No merge to main, no release, no APK publication without explicit owner authorization. No baseline weakening. No scope expansion.

Google Drive upload to EAGLE MASTER: pending until Drive access is restored.

## Integration correction — ACCEPTED, CLOSED (GPT verdict received 2026-12-22 20:47 Asia/Beirut)
- Branch eagle-final-premerge, frozen candidate f9ed81bf45f2add452346681ae3f972ba987c949.
- Owner policy applied: no set budget = no cap with metering; a set budget is enforced; unknown spend under a set budget refuses;
  new night work runs under standing authorization (no repeated foreground plan approval); provider reauthorization still needs
  explicit owner approval; Stop / module-off cancel queued and running tasks with no automatic resumption.
- Commits: 33580eab, 07c5ed45 (principal correction), d65c18ac (tests), df309009 + e2332801 (floor by measured denominator only).
- CI on f9ed81bf, all SUCCESS: Minimal Core 51136125231 (JUnit 2966 passed, 0 failed, 1 skipped; Kover LINE 18582/26942,
  BRANCH 17350/29325; Detekt 6709; no regression); Quality Gate 51136125151; Emulator 51136125187 (API 34 and API 35:
  164 passed, 0 failed, 1 skipped each). Phase 10: 66 overnight tests passed, including all 48 originally accepted.
- Verification limitations stated by the auditor: GPT confirmed the official CI job conclusions and reviewed the principal
  corrective commit 07c5ed45; it did not examine all raw test files or the full diff up to the frozen head
  (GPT audit text, received 2026-12-23 00:25 Asia/Beirut).
- Residuals and PHONE-TEST requirements above remain open and are carried into the final application acceptance.
- Phase 10 is closed. No merge to main, release or APK publication without explicit owner authorization.
