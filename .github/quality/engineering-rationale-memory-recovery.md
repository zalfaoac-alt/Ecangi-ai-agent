# Engineering rationale: automatic memory and recovery (measured Kover denominator, Detekt only tightened)

Owner order of 2026-12-23 and GPT findings AL-MEM-01 to AL-MEM-06 on e0bf221d. Design and evidence: docs/MEMORY_RECOVERY.md.
No threshold lowered, no rule disabled, no exclusion, suppression or ignored test added for this floor.

Measured by the official gate, run 51324830224 on b7399ddcda4f141b0c6d840fcb95fa1edfe5bd98, which stopped only because the
denominators were still those of the previous floor. Artifact quality-ratchet-evidence id 17658749623, sha256:15ef70ba9df0c1dda6d77523a49b1009cbef3c73ec9c87635e5d7663a5a59e07.
detekt.xml 0af86fd57e38c9f9422064c1cbd63e142678deabe08064b9e7d4c7ad777f6c05
reportDebug.xml 6f07c941b1608e0f67de8ea97119f89c26f7ec911772719a2f100cc873192cf8

| Measure | Previous floor | New floor |
| --- | --- | --- |
| Kover :app LINE | 20227/28918 (69.9461%) | 20757/29592 (70.1440%) |
| Kover :app BRANCH | 18937/31297 (60.5074%) | 19289/31827 (60.6058%) |
| Detekt total | 6704 | 6684 (no rule higher; MaxLineLength 4172 to 4158) |

Integer check new_covered x old_total >= old_covered x new_total:
LINE 600250926 >= 598557384; BRANCH 603687833 >= 602707899.
Why the denominator moved: the recovery credentials, places, schedule, reporting and their screen are new code.

Test changes that were not additions:
- ExperienceStoreTest.oldDaysAreDroppedOnTheNextRequestAndRulingsStay asserted the 120-day deletion that AL-MEM-04 orders
  removed. It is replaced by noDayIsEverDropped, which asserts the opposite over three years.
- MemoryBackupSlotsTest calls the same rotation through its new signature; every assertion is kept.
- LearningScreenTest expects the serialized change call instead of the one that refused concurrent work (AL-MEM-05).
