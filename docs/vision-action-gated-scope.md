# Vision-action isolated protocol — NOT enabled

This branch adds only a fail-closed, in-memory approval state machine and unit tests. It does not capture screens, call vision models, enable accessibility gestures, execute Android actions, or retain screenshots. No production code invokes this protocol.

Before integration: implement explicit foreground user-initiated capture using Android consent APIs; enforce package and exact target allowlists; bind one-use approval to action and fresh screenshot digest; block payments, messages, deletes, credential entry, and sensitive system changes; execute via constrained Android accessibility only after user consent; verify fresh post-action screenshot; bound image memory and clean temporary files; run instrumented phone tests and privacy/security reviews. Existing Approval Gate, memory, and Plugin Hub remain unchanged.

Passing CI is not evidence of runtime vision-action behavior or a zero-OOM guarantee.
