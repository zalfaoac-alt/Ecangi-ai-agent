# Advanced Learning (phase 14)

Base: `eagle-final-premerge` at `e44bab10`. Independent branch; not merged, no APK published.

Phase 12 taught Eagle from the owner's corrections and from repeated failures. This branch adds learning from
experience: what worked, what failed, what the owner declined, and when he works.

1. **Observe** (`ExperienceObserver`): after each chat request, one outcome per tool and one count for the part of the
   day. Counts only, sealed with the phone's key; no question, answer, name or address. Off while the module is off,
   Stop is on, memory is being restored, or the chat is temporary. Background and scheduled runs are not counted.
2. **Suggest** (`LearningAnalyst`): deterministic, no model call and no cost. A pattern is suggested only when a 95%
   Wilson interval supports it over several separate days.
3. **Decide** (`LearningReview`, `learningScreen`): only the owner's tap makes a rule. The class is not a tool, so the
   model cannot call it. The rule is an ordinary lesson in the existing memory.
4. **Correct itself**: when evidence after the approval contradicts a rule, Eagle suggests dropping it.

Limits kept: approvals, red lines, Stop, permissions and code are never read from or changed by learning. Eagle never
suggests acting without approval; earned autonomy is a separate owner decision. Records travel in the encrypted backup;
on restore, what is already on the phone wins.
