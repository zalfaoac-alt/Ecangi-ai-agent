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

Authorization (audit AL-01, 2026-12-23): `LearningPermit` is taken in `ChatTurn` before any tool runs and belongs to that
request. A Stop or a switch-off ends it for good; resuming or switching on again does not revive it. It is asked again
right before the counts or the inbox change, and Stop and the switch return only after a write already under way has
ended (at most 2 seconds, so storage that hangs cannot hold Stop). What was stored with a valid permit is kept and
counted once; what was never stored ends with its permit. Clearing the counts also clears what waits.
