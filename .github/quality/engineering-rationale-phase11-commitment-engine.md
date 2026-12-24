# Engineering rationale: Phase 11 commitment engine, Kover re-measure

Owner authorization: asked on 2026-12-24 whether this baseline may be updated to the measured counts on branch
`phase11-commitment-engine` only, without merge or APK, he answered the same day: "أنا أعطيتك الإذن بالقيام بكل ما يتوجه
لإنهاء الدوامة التي نحن بها", and ordered an independent-style audit and a self-check first. The numbers he was shown
(LINE 21450/30675, BRANCH 20217/32572) were measured before that audit; its fixes and tests raised them to the ones below.
Conditions kept: exact counts, no rule count raised, no floor lowered, no existing assertion removed or weakened,
`source_sha` unchanged, no gate script or workflow changed.

Measured on CI run 51562667446 (Minimal Core), head 6f03598dd499b4b08f4289bae029712ce6cef054. Every unit test passed;
the run failed only at the ratchet denominator check.
detekt.xml b8cd7bf925db4c5ce54b4c66e5dde61d19e8e7c227d67f84d8c229803c61c0f3
reportDebug.xml 2256916307bf3d1dcb48eb5e49302024a6328298888f907364e340d1e6bb85ea

| Measure | Previous floor | New floor |
| --- | --- | --- |
| Kover :app LINE | 20232/29003 (69.758%) | 21675/30918 (70.105%) |
| Kover :app BRANCH | 19152/31124 (61.535%) | 20467/32844 (62.316%) |
| Detekt total | 6703 | 6703 (every rule count unchanged) |

Why the denominator moved: the commitment engine is new code. No exclusion or suppression was added.
Observed: the previous run on nearly the same code covered one more branch (20468), so one branch depends on timing.
Earlier runs of this branch (51442732008, 51544258483) also failed at "Require complete JUnit evidence", because the
real-model corpus was a second skipped test. It now runs inside the one permitted live-provider exam; that gate is
unchanged.
Limitation: written by Claude, who also wrote the code; GPT's independent acceptance is still required.
