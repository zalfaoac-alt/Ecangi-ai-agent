# D2-AUD-05 — failed web receipts cannot become verified steps

Baseline `d15849ec81b1b36189438a697ac43ac39b4a2001`. Scope: task search and page-read receipts, not document or ProjectStore producers.

RED: focused Kotlin/JVM suite 89 cases, two failures. A search receipt with explicit `ok=false` and residual hits was rejected by the direct conversation receipt parser but the same payload (transport had returned normally) became a persisted VERIFIED/COMPLETED task in the actual runner. A failed page receipt with source ID and partial text was also verified. Only a local synthetic transport was used; this is a demonstrated consumer defect, not a claim that a real provider currently sends such contradictory payloads.

Cause: ExecutionTools reports successful transport immediately when a tool returns, but the StepVerifier web-specific predicates previously bypassed the existing affirmative receipt guard. Change: share ReturnedToolResult's existing parser and contract; use it for the two web steps before seeking operation-specific proof (nonempty results for search; typed source ID for page read). Do not make an empty valid search result affirmative plan proof. Preserve transport vs verification, raw diagnostic output, and retry classification. Do not alter all other tools or provider behavior.

GREEN: 89/89 in the focused local JVM suite; includes two new D2WebReceiptStatusTest cases and existing stop/recovery/goal/receipt regression. Exact GitHub JUnit separately available. Other result envelopes, broad retry taxonomy, Codex C6 document producers, Android or live-provider tests remain outside this checkpoint. No merge, APK publication, signing, or D2 closure.
