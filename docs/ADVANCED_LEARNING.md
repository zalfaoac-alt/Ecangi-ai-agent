# Advanced Learning (phase 14)

Base: `eagle-final-premerge` at `e44bab10`. Independent branch; not merged, no APK published.

Phase 12 taught Eagle from the owner's corrections and from repeated failures. This branch adds learning from
experience: what worked, what failed, what the owner declined, and when he works.

1. **Observe** (`ExperienceObserver`): after each chat request he typed, one outcome per tool (how it ended) and one
   count for the part of the day. Counts only, sealed with the phone's key; no question, answer, name or address. Not
   counted: scheduled tasks (they run through `ChatTurn` too), temporary chats, self-audit, Stop, module off, restore in
   progress. Only a proven technical fault counts as a failure (`ToolFailureHistory.Code`); wrong input, a missing item,
   a lost network, a missing sign-in or a website that refuses robots does not. Only a refused action (call, delete, share, send) counts as declined, never a refused
   search, page or save.
2. **Suggest** (`LearningAnalyst`, `LearningStats`): deterministic, no model call. A pattern is suggested only when a
   99% Wilson interval supports it over several separate days. Working time counts days, not messages. The trend line
   compares the same tools in both fortnights (Mantel-Haenszel). `LearningSimulationTest` measures false alarms over a
   simulated year of daily looks.
3. **Decide** (`LearningReview`, `learningScreen`): only the owner's tap makes a rule. The class is not a tool, so the
   model cannot call it. The rule is an ordinary lesson in the existing memory. His order is
   written before the rule and closed after it, so an app that dies in between finishes the order the next time.
4. **Correct itself**: when evidence after the approval contradicts a rule, Eagle suggests dropping it.

Limits kept: approvals, red lines, Stop, permissions and code are never read from or changed by learning. Eagle never
suggests acting without approval; earned autonomy is a separate owner decision. Records travel in the encrypted backup;
on restore, what is already on the phone wins.

Known limits: a request he ends with "Deny and stop" is cancelled before it is observed, so that refusal is not counted.
A tool that weakens only for one website is judged as a whole tool. Working time is the phone's local time.

Retention and failures (owner order and audit AL-MEM-02, AL-MEM-04, 2026-12-23): every day and ruling is kept; the
analyst still looks only at its own recent window. An observation that cannot be counted (storage failure, a running
restore) waits sealed in `learning_inbox.json`, is counted exactly once later, and the failure is shown on the memory
screen. See `MEMORY_RECOVERY.md`.

Authorization (audits AL-01 and AL-01-R1, 2026-12-23): `LearningPermit` is taken in `ChatTurn` before any tool runs and
belongs to that request. A Stop or a switch-off ends it for good; resuming or switching on again does not revive it.
Sealing and storing the new bytes happen first; then `CommitGate` asks the permit and runs the one step that makes them
current (a rename, or the end of a vault transaction) as one. A save that has not reached that step when he stops can
never take effect, however long storage hangs, and Stop does not wait for it. A save already in that step was allowed
before he stopped: Stop waits at most 250 ms, then returns and shows that it is not complete until that very step has
ended (`LastStep`: another writer can never speak for it), in the chat and in the notice over other apps;
the switch reports that it did not end cleanly. What was stored with a valid permit is kept; what was never stored ends
with its permit. Clearing the counts also clears what waits.

Copies (AL-01-R2): a backup carries the counts with everything in the inbox already counted, without writing to either
file. If something authorized is in no storage yet, or the inbox or counts cannot be read, no copy is made, the last good
one stays and the memory screen says so. An observation is known to Eagle from the moment it ends, before it waits for
anything. A copy is called saved only in one closing step, during which no observation can arrive, and only if every
authorized one is in storage then; otherwise it is recorded as not complete and the earlier date of the last good copy
stays. A copy is good as of its own moment: one that was stored while it was being made belongs to the next copy.

Counted once (AL-01-R3): observations are numbered from 1 in each run of the app, and `CountedIds` remembers every one ever
counted as number ranges per run, for good. The backup carries this too, so a restore on any phone, repeated or not, and
an observation offered again later, never count one twice. It also remembers
what each of them said (day, part of the day, how each tool ended; no text), so two phones are joined observation by
observation and the counts are made again from that: both phones' work adds up, in any order and however
often the same copy is restored. Limit: counts saved before this rule have no names; of those the higher count is kept.
