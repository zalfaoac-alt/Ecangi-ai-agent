# Engineering rationale: memory recovery and Advanced Learning merged into the integration line

Owner order of 2026-12-24: finish this phase and prepare it for the merge. Base: eagle-final-premerge c40b11ac.
Merged: fd65edfc (memory recovery MR-01 with AL-01 R1 to R3) and, on top of it, the correction of 2026-12-24 for a lost
learning or reminder file (e9a091d5, 6a38e1cb, aaa8431e).

No threshold lowered, no rule disabled, no exclusion, suppression or ignored test added. Measured by the official gate,
run 51563145885 on 4699d04d82053f2b7ba30b7277170a18dca4f43f, which stopped only because the denominators were
still those of the base. Artifact quality-ratchet-evidence id 17757798712.
detekt.xml a9033ef1f9f58215b50246b928dfa91396ccf2b94e080c63726f9117acb3f9d6
reportDebug.xml 66ea296dae805027909f108dae846c0cb828c42e272898acaea3e9ca6df6fab5

| Measure | Base c40b11ac | New floor |
| --- | --- | --- |
| Kover :app LINE | 21254/30381 (69.9582%) | 22264/31455 (70.7805%) |
| Kover :app BRANCH | 20093/32443 (61.9332%) | 20883/33375 (62.5708%) |
| Detekt total | 6703 | 6671 (no rule higher) |

Integer check new_covered x old_total >= old_covered x new_total: LINE 676402584 >= 668544570; BRANCH 677507169 >= 670603875.

Conflicts resolved:
- EagleOverlay.kt: the chat button of the integration line and the state-driven Stop notice of AL-01-R1 are both kept.
- MemoryBackupSlotsMoreTest (integration line) calls the same rotation through its current signature; every assertion is kept.
- Quality baseline and audit record: the base's version, then measured again.

A first candidate, c92b7e75, was withdrawn by its author before delivery: it did not contain c40b11ac, although its commit
message said so. It is replaced by this one, where the ancestry was checked.

Second round, 2026-12-24, after GPT's two proof tests (audit/gpt-11011d8d-20261224-proof, 645e0ada), merged unchanged:
- A loss after his decision could be hidden when the clock had been set back. Corrected where the time is given, for lost
  files and for vault records, and in the other direction (a decision after a loss that carries a later time).
- Two cloud slots could be one file. Refused when chosen, when opened, and when both read back alike.
Also merged: eagle-final-premerge 819d867d (direct mailbox account rules).

Measured by the official gate, run 51574763875 on 987be2008fded5366df2b16ae9bf487ccdc00287, which stopped only at the denominators.
Artifact quality-ratchet-evidence id 17763970951.
detekt.xml eaa2c291acbb492a49aaba1ee1b6e71c3a987b62f2f69149adcbf0ae9b9c48d1
reportDebug.xml 847f2a300fea35df1e0ad71427bf8830f2180530a90eaa4cd62cc3d306ac6d8f

| Measure | Floor before | New floor |
| --- | --- | --- |
| Kover :app LINE | 22264/31455 (70.7805%) | 22274/31466 (70.7875%) |
| Kover :app BRANCH | 20883/33375 (62.5708%) | 20930/33437 (62.5953%) |
| Detekt total | 6671 | 6671 (no rule higher) |

Integer check: LINE 700628670 >= 700559024; BRANCH 698538750 >= 698264871. No threshold lowered.

Third part, 2026-12-24: claude/direct-dispatch-recheck adee7850 merged (an account excluded after the review is not called;
three tests). The intermittent LearningAcceptanceTest at line 93 on 819d867d is the defect diagnosed in run 51430335587
(7 of 260 repetitions: the result was written from a worker thread and never shown). 819d867d still has the old screen;
the correction 3477ce8d is in this candidate.

Measured again by the official gate, run 51579917895 on 7c8a4e50ccbef5e9837300c3daf00a491242896a, artifact 17764653947:
detekt.xml eaa2c291acbb492a49aaba1ee1b6e71c3a987b62f2f69149adcbf0ae9b9c48d1
reportDebug.xml d752c8ce0afef2a8ec8c83b3a5f23d4142a41978acb930209bdfef46dcf2b7ca
LINE 22274/31466 -> 22277/31469 (70.7903%), BRANCH 20930/33437 unchanged, Detekt 6671 unchanged. No threshold lowered.

Run 51580926498 on 8a6bbb63 failed on API 35 only, PromiseActionsAcceptanceTest line 102. The test waited for the saved link
and then required the confirmation at once, but PromisesReminder.register saves the link before the screen receives the
notice. The test now waits for the confirmation, as it already did for the second attempt; the assertion is unchanged.
No production code changed.

Fourth part, 2026-12-24: hostile review of aca3409e by its author, following the clock class GPT found.
- A failure or a warning recorded while the clock was ahead silenced the warning about failing copies until that time came.
- A copy dated in the future counted as fresh, in readiness and in the hourly pause of the cloud copy.
- Seven dated copies from a clock that was ahead pushed out every new daily copy.
- The exclusion of the direct mailbox is read once more at the last step before a mail leaves.
- Setting a file aside refuses a name already in use instead of replacing it.
Seven added tests; no existing assertion changed.

Measured again by the official gate, run 51592864362 on 51bd21920c9339320f6f15261b1a2f17886aa7f0, which stopped only at the denominators.
detekt.xml eaa2c291acbb492a49aaba1ee1b6e71c3a987b62f2f69149adcbf0ae9b9c48d1
reportDebug.xml b873ccbf56a82ccb1c5259381ce8f6584618bdd32764ad7310d6e235b07411e7
LINE 22277/31469 -> 22282/31474 (70.7949%), BRANCH 20930/33437 -> 20936/33439 (62.6095%), Detekt 6671 unchanged. No threshold lowered.

Run 51594057187 on c04d9f19 failed on API 34 only, HealthReportAcceptanceTest line 88: "multithreaded access to
SnapshotStateObserver". HealthDialog.load fills three states one after the other from storage. The test went on after the
first, so the test thread read the screen while the main thread was still composing the later two. It now waits for the last
one (awaitLoaded) in the two tests that waited only for the first. No assertion and no production code changed. The cause is
read from the stack trace and the code; it was not reproduced separately.

Fifth part, 2026-12-24: GPT finding on 11c43c7a (AccountRules), reproduced by reading and corrected.
- Account choices that could not be read were taken for "no choices" and written over, so an excluded account became usable
  and a work account no longer asked. Now a second copy in a file of its own is used; without a readable copy every account is
  excluded and needs approval until he allows it again, the damaged text is kept and he is told.
- A choice to exclude an account or to call it work is on disk before the switch returns.
- Retiring an old memory file refuses a name already in use, like moveAside.
The test brokenStoredTextIsIgnored required the defect (unreadable text gives no rules, an unknown kind is personal). It is
replaced by two tests that require the opposite. Four further tests in AccountRulesDamageTest.

Measured again by the official gate, run 51611467310 on a929ca0b7afd004bc9c37c3cdf00a0c17d77bfc3, which stopped only at the denominators.
detekt.xml a3cdf91a2e7dc3da5238f7d55ff19338ee826cae733be41904b15a52a9303e9f
reportDebug.xml dc7d21b9f7fb5bbd5021dc39b8bcb37ecfd0ad7cc0c35a7bd16c0f3a0c3906ed
LINE 22282/31474 -> 22308/31498 (70.8235%), BRANCH 20936/33439 -> 20969/33473 (62.6445%), Detekt 6671 unchanged. No threshold lowered.

Sixth part, 2026-12-24: Dot's independent audit of e1b1adaa, branch audit/dot-e1b1adaa-20261224 (521da239), merged unchanged.
- Two readable copies of the account choices that differ: the stricter choice holds for each account, both texts are kept and
  he is told. A choice that did not reach the disk is said in the accounts screen.
- His choice is asked again right before every Composio request and before its retry (exclusion, and work accounts without
  his approval). An exclusion is no failure of Composio, so it never moves the request to the direct route.
- A good dated copy is never written again on the same day; a broken one is replaced.
- A run that began before he chose another place never reports success for it, and its dated mark is not given to it.
- Every place that sets a file aside uses a name that is still free (StorageRecovery.freeTime): chat, notes, tasks, usage,
  facts, archive, archive key and the memory database. A chat file that cannot be set aside is not written over.

Dot's two later findings (18:38 and 18:39), same batch:
- K1: a replacement on a new phone kept the old backup key until the other credentials had been typed. The key now changes at
  once; a credential not known there waits, still opens everything from before, and joins when typed once. The test
  aReplacementOnANewPhoneChangesTheKeyAsSoonAsTheOtherCredentialsAreKnown required the old behaviour ("the second code still
  opens new copies") and is replaced by three stricter ones.
- A2, second part: notes, tasks, overnight plan, improvement log and decisions refuse to write when a damaged file could not
  be moved aside; screens still show none. SetAsideCallersTest makes the move fail at each of them.

Measured again by the official gate, run 51628373007 on 2d8b934d8c2ce6328840b3e6d1066fee99cb1c11, which stopped only at the denominators.
detekt.xml 4643d69e94df738094c3fa0a7a8770ffea64479f6a4d5a28765663d024e9e255
reportDebug.xml 78093c9077858a0383d61990d71399a7da68fa095c578077d6cece0812560edc
LINE 22308/31498 -> 22386/31577 (70.8934%), BRANCH 20969/33473 -> 21059/33575 (62.7223%), Detekt 6671 -> 6670 (MaxLineLength 4151 -> 4150).
No threshold lowered.

Seventh part, 2026-12-24: Dot's audit of 320f44cc, branch audit/dot-320f44cc-20261224 (f3fd9d42), merged; its file only got
explicit imports and line breaks.
- K1-B: with one cloud document held for a waiting credential, the last good new copy was overwritten in place. Now the cloud
  refuses and is reported as failing instead.
- A4-B: a place left and chosen again during a run counted as the same choice. A choice has a number now, and the run writes
  to the place it began with.
- Cross-route: Composio gives no address, so a limit on one Gmail route holds on the other too; he lifts it for each.
- An account that became a work account after a silent review is refused at dispatch (Reviewed.silent).
- HealthDialog wrote its results from a worker thread in the test environment, like the learning screen before (3477ce8d).
  Diagnosis runs on diagnosis/health-dialog-semantics: 51633564152 (3360 reads without load, no failure) and the run under
  load, which ended on both API levels with a corrupted composition (SlotTable index -391). It now changes state on the main
  thread only. The screen test also waits until nothing is left to draw; its assertions are unchanged.
  Load run before the change, 51636416323: both API levels crashed (after 31 and 64 rounds). After
  it, run 51638646874: 220 rounds twice on API 34 and 208 logged twice on API 35, no failure and no crash.

Measured again by the official gate, run 51642053405 on fb98d24294488fcc15dc6947982f20561dda8c38, which stopped only at the denominators.
detekt.xml a5085a511f4ee4aec6a975cc5f98008f9266e3b093c75f38c2ea6cba2e9642f0
reportDebug.xml c7f43e9e44bb0123a79ed14d5ec63acb7074a667643d21ea15f5b064dbf34694
LINE 22386/31577 -> 22410/31605 (70.9065%), BRANCH 21059/33575 -> 21102/33623 (62.7606%), Detekt 6670 -> 6669 (MaxLineLength 4150 -> 4149).
No threshold lowered.

Eighth part, 2026-12-24: Dot's E10-C on 28089291, branch audit/dot-28089291-20261224 (0beb2b03), merged; its file only got an
explicit import, line breaks and a clean-up after each test: without it five PromiseGmailGatewayTest cases, which run later on
the same shared rules, failed on his branch too (JVM 51646474057, and 51646722181 here).
Choices saved before the two Gmail routes were taken for one are joined when they are read: each route takes over the other's
limits. An account he allowed again himself is marked (Rule.lifted) and stays so after a restart, until he adds a new limit on
either route. The old text is kept and he is told once.

Measured again by the official gate, run 51648772108 on 055d278fd51d79047ac149b4bdfb024c54c2c161, which stopped only at the denominators.
detekt.xml 89daf847030aad327bc03370fc845ecb884e5f22e44e8f4954454a533fc91889
reportDebug.xml 3da7f72cd8d181c791fc95e5f157ec0004a830f220ce6905a82ff04d853f6c45
LINE 22410/31605 -> 22420/31615 (70.9157%), BRANCH 21102/33623 -> 21127/33649 (62.7864%), Detekt 6669 unchanged in every rule.
No threshold lowered.

Ninth part, 2026-12-24: Dot's E10-D on 6277f40b (audit/dot-6277f40b-20261224, d48e7959), corrected on fix/e10d-lift-mirror
(560c53ba) and merged from there; his test file only got explicit imports and line breaks. A limit he lifted counts as lifted
only when both saved copies say so. Changed at the merge: a separate notice was dropped, because it also said that a limit was
back for an account that has none; the notice about the two Gmail routes already covers every account that is closed.

Measured again by the official gate, run 51661779988 on 6c866016580d24018f82d537f450947abefd01e7, which stopped only at the denominators.
detekt.xml cca3f2ef76b83c7a6f5e62249607e2b87c6055fb253d8d795d51fd0065ead2e7
reportDebug.xml b282016b5ca8a865b72982ac897bfdd5121702a96ffd9e32133227c234cbe7a2
LINE 22420/31615 -> 22423/31618 (70.9185%), BRANCH 21127/33649 -> 21136/33657 (62.7982%), Detekt 6669 unchanged in every rule.
No threshold lowered.
