# Engineering rationale: memory recovery and Advanced Learning merged into the integration line

Owner order of 2026-12-24: finish this phase and prepare it for the merge. Base: eagle-final-premerge c40b11ac.
Merged: fd65edfc (memory recovery MR-01 with AL-01 R1 to R3) and, on top of it, the correction of 2026-12-24 for a lost
learning or reminder file (e9a091d5, 6a38e1cb, aaa8431e).

No threshold lowered, no rule disabled, no exclusion, suppression or ignored test added. Measured by the official gate,
run 51558769857 on 8c21e7e511223edf31d188fe2297a323d8d50626, which stopped only because the denominators were
still those of the base. Artifact quality-ratchet-evidence id 17757945198.
detekt.xml 03a6b814976663d649256d9bc2ba35c2a8816f46f4ff9820c74560a1b0d90a0d
reportDebug.xml 732a176fb4bc4a01c955774897ec3c013604eeec01f793f9cc57acc85abb6b04

| Measure | Base c40b11ac | New floor |
| --- | --- | --- |
| Kover :app LINE | 21254/30381 (69.9582%) | 22259/31450 (70.7758%) |
| Kover :app BRANCH | 20093/32443 (61.9332%) | 20879/33370 (62.5682%) |
| Detekt total | 6703 | 6672 (no rule higher) |

Integer check new_covered x old_total >= old_covered x new_total: LINE 676250679 >= 668438300; BRANCH 677377397 >= 670503410.

Conflicts resolved:
- EagleOverlay.kt: the chat button of the integration line and the state-driven Stop notice of AL-01-R1 are both kept.
- MemoryBackupSlotsMoreTest (integration line) calls the same rotation through its current signature; every assertion is kept.
- Quality baseline and audit record: the base's version, then measured again.
