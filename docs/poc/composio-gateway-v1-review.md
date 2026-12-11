# Composio Gateway v1 — bounded review candidate

- Base: `d7866aad80731c021658b75f43bd640fc0a36630` (`phase-c6-p2` when checked).
- Implementation: `f313905389a8c23c3b2d6db61fdf64918e84ab1b` on `phase-dot-composio`.
- Contract: [PoC shapes](https://github.com/zalfaoac-alt/Ecangi-ai-agent/blob/863ccfa0/docs/poc/composio_contract.json). The supplied PoC records session creation, typed schema discovery, catalog status and link creation. The execute transport/parser was implemented against the [published v3.1 specification](https://docs.composio.dev/reference/api-reference/tool-router/postToolRouterSessionBySessionIdExecute) and exercised on fixtures, not a live provider.

## Verified locally

- Gradle 8.9 / Kotlin 2.0.21: 11 targeted JVM cases, no skips or failures. Fake HTTP only; no key, paid service, account modification or external execution used.
- Discovery requires a phrase from the current owner message, excludes session meta tools and non-catalog entries, and does not run unattended or from a persistent plan. Discovery/link results are outside data under RunPolicy.
- The HTTPS link is kept in memory and opened only by the owner's explicit click in Settings. The URL is not sent to the model or saved in history. Session identifiers use encrypted, per-credential storage. Connection and execute requests are one-shot; safe reads may replace a missing session once.
- No change to ChatTurn.kt, CleanChatScreen.kt, dependencies, or main. The branch runs JVM and Quality, not the APK workflow.

## Not approved or enabled

No execution tool is advertised, because the PoC does not substantiate toolkit financial classification, account selection at dispatch, and a machine-verifiable no-charge contract. Even a present published price is not a cost cap; a missing price is not free. No per-slug permanent grant, approval preview for external execution, operation receipt/UI integration, or download from a tool-generated URL is included. Do not promote this as complete Gateway v1.
