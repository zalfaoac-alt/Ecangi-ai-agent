# IGNACIO-SOVEREIGN-FEATURES-CHARTER-002
Version: 0.1 — RECEIVED / AUDIT PENDING
Owner-provided target feature inventory, 2026-11-10.
Authority: owner product vision; technical acceptance subject to engineering audit under IGNACIO-ENGINEERING-CHARTER-001.

## The 32 requested capabilities
1. Broad content research without unnecessary app-side filters (subject to provider and safety limitations).
2. Five providers: Groq, Gemini, DeepSeek, OpenRouter, Cloudflare; automatic SmartRouter.
3. Sequential researcher → analyst → writer pipeline swarm.
4. Independent verifier loop to reduce unsupported claims.
5. Long-horizon research tasks.
6. Room-backed per-step checkpoints.
7. Context awareness: notifications, clipboard, battery and location with platform permissions.
8. Multi-step planning and execution.
9. Deep RAG with durable, exportable, deletable personal memory.
10. Knowledge graph for related projects, entities and evidence.
11. SearXNG search (no guarantee of CAPTCHA-free access).
12. Deep research comparing 5–10 accessible sources.
13. Gemini image analysis and separate large-PDF ingestion path.
14. SMS and calls with explicit owner approval.
15. Fuzzy contact search and disambiguation.
16. Notification reading and summaries with permission.
17. Clipboard assistance within Android platform constraints and explicit user interaction.
18. Local clock, calculator, notes, alarms, tasks.
19. App launcher and supported deep links.
20. Foreground service within Android background-execution restrictions.
21. Event-driven proactive assistance with permission and bounded triggers.
22. Network/process interruption recovery with durable state.
23. Sovereign approval gate for consequential actions.
24. SHA-256 action fingerprint plus durable reservation, state transition and outcome reconciliation; hash alone is insufficient.
25. Android Keystore credential protection (requires reconciliation with prior owner decision to store keys manually).
26. Sideloaded APK (does not grant elevated Android permissions).
27. Living Glass UI with performance/accessibility fallback.
28. Arabic, English, French localization.
29. Simple navigation, copy and interactive controls.
30. Modern Standard Arabic output when Arabic is selected; reconcile with English-default UI.
31. Free-first providers and infrastructure with realistic quotas.
32. Optional paid provider, reliability measured against defined SLO; 99% is a target, not a guarantee.

## Mandatory audit gates
For each feature: requirement and acceptance criteria; current source evidence; dependencies; Android/API restrictions; privacy/security threat model; test coverage; owner approval if changing prior decisions; IMPLEMENTED / BUILT / TESTED / VERIFIED state.

## Immediate conflicts requiring explicit reconciliation
- Keystore mandate vs prior manual-key storage decision.
- Arabic-always mandate vs English-default and multilingual communication policy.
- Absolute content freedom vs provider policies and legal/safety boundaries.
- Always-on background behavior vs Android restrictions and power budget.
- Sideloading vs Android permission model.
- Unqualified 99% reliability claim vs measurable SLO.

No implementation, CI success or production readiness is asserted by this charter.
