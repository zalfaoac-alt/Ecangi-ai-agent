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

## Refreshed on Predictive and the closed phase 1, 2026-12-25

8e60f500 merged onto cf399af8. Beside the quality metadata, CleanChatScreen.kt and one test comment conflicted; both sides are
kept. Reviewed against the defect classes of phase 1; corrected, each with a test:
- Choices that were damaged switched the engine off for one read only. The damaged file is set aside while it is read, so the
  next read took the phone for a new one and switched every source on again. It stays off until he chooses again.
- Gmail linked both ways: the engine was written before the direct route existed. It read both entries, reported one as failed
  in every round, and after a Composio outage saved the same commitment twice, because rows are kept apart by account. The
  direct route is a stand-by now; Gmail's own conversation numbers show what was read already; and a conversation stays with the
  route that saved it first (PromiseStore.twins). Two mailboxes of one route stay apart as before.
- Predictive and the engine both announced a commitment. While the engine is on, only the engine does; Predictive still shows it
  and still announces opportunities and overlaps (PredictiveEvidence.commitmentsFollowed).
- Predictive named every source "gmail"; it names the channel the commitment came from.
- The promises screen changes its state on the main thread only, like HealthDialog.
- The race of PI-FENCE-01 existed here too: a commitment he finished, or his Stop, between the reading and the notification still
  led to a reminder. Every notice of the engine goes out inside the publication lock and EvidenceOrder now, and only when the
  register is unchanged since it was read; otherwise it is read again, at most three times in a round.
- A search written with the phone's clock ahead was cut to "now" once the clock was right, so what had arrived since that search
  was never read. The last week is searched again then; known commitments are not added twice.
  CommitmentHealthTest.aClockThatWasAheadIsPutRight expected the old cut to "now" for the chats; it expects the week now.

Measured by the official gate, run 51696087738 on f10d404afb1f38e8dfffe20ac7e43133ed6b31b1, which stopped only at the denominators.
detekt.xml 20b13ebf3ddfb89158839a6bfb98af52375fefd55bebb578327004ef894114d0
reportDebug.xml 338e5b349e54da0d18d65c1c235de8047b706987d98c80cecaadd8950df46620
LINE 22942/32313, BRANCH 21591/34227 -> LINE 24420/34266 (71.2660%), BRANCH 22951/36011 (63.7333%), Detekt 6667 unchanged in every rule.
No threshold lowered.

## Dot's audit of 03117cb4, 2026-12-25

Branch audit/dot-03117cb4-20261225 (18d062f2), merged; his file only got explicit imports and line breaks. All five were real:
- CM-01: a source he switched off during a round was still read, asked about and kept. Each source is read under a grant now
  (CommitmentConsent). It ends with any change of that permission, also off and on again; it is asked before each file, each
  question and each answer, and again as a row, its progress or a notice is published, under the lock his settings are changed
  with. Mail asks it before every request of the scan. Other sources go on. A question already sent cannot be called back.
- CM-02: a folder inside a blocked one was read when it was picked by itself. Phone storage is compared by path; another view of
  the same storage cannot be compared and is not read; other providers are walked through. In doubt nothing is read.
- CM-03: a file that failed once counted as read. It is tried again after 1, 2, 4, 8 and 16 hours, keeps what was read of it, and
  is then counted as given up.
- CM-04: the end of a long note was dropped, and so were notes of one same moment. Each note keeps its place now.
- CM-05: a question closed a commitment. Only a statement of the waiting side in its own words does; anything else asks him. The
  same rule now decides whether a new commitment is clear or only proposed.
Measured by the official gate at ce169fc803b81baedf573ca58882bce100da2140 (run 51710764783): LINE 24553/34405, BRANCH 23089/36163, both ratios higher than before; Detekt 6667, unchanged for every rule.

Run 51711664014 on dd125fcc measured three branches less with the same code. CommitmentTellingTest named its rows after the clock;
by chance such a number passes for a card number, the register refuses the row, and the test passed without testing. The names are
fixed now and the test also counts the three tries. That count showed a second weakness: the fake phone counted checks from the
start of the round, so "at the last moment" in three tests came too early. It counts from the look at the calendar now.
