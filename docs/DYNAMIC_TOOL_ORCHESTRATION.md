# Dynamic tool orchestration

Branch `dynamic-tool-orchestration`, base `eagle-final-premerge @ e44bab10`. Isolated: not merged, no APK published.
It is added to Eagle only after the main merge is finished and this branch has passed an independent audit.

## What was missing

Eagle had separate roads to outside tools (`composio_*`, `mcp_*`) and ranked MCP tools by trust only
(`basis: trust_only_not_task_fit`). Nothing compared all sources for one need, planned several steps, remembered what
worked, or named a replacement after a failure.

## What it does

| Part | File (`iaaa/orchestra/` unless named) |
|---|---|
| Reads the steps of a task, strictly; the approval card uses the same reading | `ToolRequest` |
| Looks in Eagle's own module tools, connected apps, known MCP servers, then the public registry | `ToolScout`, `ToolSources`, `LivePorts` |
| What one search may still do, and its open connections | `SearchScope`, `composio/ComposioDiscovery` |
| How well each source was searched for each step | `Coverage` |
| Fit to the task: weighted word cover, and whether the action itself is covered | `TaskFit` |
| Order: fits, readable by a dependent step, usable now, free first, reliability, speed | `ToolPicker` |
| Numbers only: worked / failed / speed per outside tool, bounded, sealed file | `ToolExperience` |
| "This call changed nothing", written only from what Eagle did itself | `mcp/EffectProof`, `composio/ComposioDispatchProof` |
| What a finished call means, and the state of every step | `ToolOutcome`, `OrchestraPlan`, `OrchestraTurn` |
| Which tool results can hold private material | `governance/ResultPrivacy` |
| Two model tools: `tool_find`, `tool_details` | `OrchestraModule`, `OrchestraViews` |

## Corrective cycle for the audit of 3bf0ed5e

| Finding | Closed by | Proven by |
|---|---|---|
| DTO-01 | `McpFailure.sent`, `McpClient`, `McpLedger.send`: after an ACTION may have left, every failure (3xx, 4xx, JSON-RPC error) is OUTCOME_UNKNOWN and stays in the ledger. Reads keep their own rule. A replacement needs `effect_proof`. | `EffectProofTest`, `McpHubTest` |
| DTO-02 | `ComposioDispatchProof` follows preflight, staged upload, sent, charged, unresolved. A provider's "blocked" is not proof. | `ComposioDispatchProofTest` (real tool, scripted HTTP) |
| DTO-03 | `OrchestraPlan`: state per step; bound to key, contract and the ref opened with `tool_details`; success, refusal, unknown and unrecognised endings close the step, also across a new search. A key shared by two steps is never guessed. | `OrchestraPlanTest` |
| DTO-04 | The exception is removed: after `tool_find` every `mcp_read` and `mcp_discover` shows the exact input first. A Composio read that carries words found outside, and not written by the owner, shows its card too. | `OrchestraModuleTest`, `ComposioDispatchProofTest` |
| DTO-05 | `ResultPrivacy`: one list of tools known NOT to return private material; everything else, unknown tools included, is private. Found on the way: every screen action returns the new screen text and was not covered. | `ResultPrivacyTest` |
| DTO-06 | A search is tied to the module generation and the owner's Stop at its start; checked before every request, including session creation and repeats; its connection is cancelled; late answers are dropped. Registry requests are re-checked after they become cancellable. | `LiveRevocationTest` (real client, fence and module registry), `ComposioDiscoveryTest`, `McpRegistrySourceTest` |
| DTO-07 | `Coverage`: NO_MATCH_IN_SEARCHED_SOURCES only when every source was searched to the end for that step; otherwise SEARCH_INCOMPLETE with the reason. Lost app list, further registry pages and a missing topic are reported. | `CoverageTest`, `ToolScoutTest`, `OrchestraViewsTest` |
| DTO-08 | A provider's order is only a hint. FITS needs the action and enough of the need; other hits are UNCONFIRMED; registry leads are name-only. An unconfirmed hit does not end the search. A replacement that is not confirmed is named `unconfirmed_option`. | `TaskFitTest`, `ToolPickerTest`, `OrchestraPlanTest` |
| DTO-09 | Fit and readable output come before availability, cost and experience; only suitable tools are diversified; an option that breaks the chain is marked and never named as replacement. Time spent on a card is not counted as speed. | `ToolPickerTest`, `OrchestraTurnTest` |
| DTO-10 | A failed read carries its native `error_code`. | `EffectProofTest` (renderer to judgement) |
| DTO-11 | `ComposioOffers` is the one eligibility rule for both roads. Without the app list a tool is UNVERIFIED; a connected one is CONNECTED, approval decided when called. | `ComposioOffersTest`, `ToolSourcesTest` |
| Rule 3 note | `McpRefusal` checks RED before a changed contract. | `McpRefusalTest` |

One earlier assertion was tightened because it encoded DTO-01: in `McpHubTest`, an action answered with HTTP 429 is now
OUTCOME_UNKNOWN, not RATE_LIMITED. No test was removed from the base and no threshold was changed.

## Rules that must hold

1. **It never runs a tool.** Execution stays in `composio_execute`, `mcp_read`, `mcp_act` and the phone tools.
2. **No repeat of an action that may have happened.** No `effect_proof`, no replacement.
3. **No way around the owner.** Refusal, Stop, budget, financial and red-tool endings close the step.
4. **Nothing unseen leaves** after private or outside content, a tool search included. Unattended: refused.
5. **Experience orders, never permits.**
6. **Stop and switch-off** end a search in flight for good.
7. **An incomplete search is never "nothing exists".**

## Known limits

- An action refused by its server (for example a missing sign-in) is now "unknown" and that exact call waits until the
  owner clears it. This is the price of rule 2.
- Results of `composio_execute` do not reach the model (existing rule), so a dependent step cannot read them.
- The word that marks the action is the first word of the need; a tool that uses another verb is UNCONFIRMED.
- Values that are only listed as choices in a tool's schema are not treated as found text.
- `web_search` and `read_web_page` after `tool_find` keep the existing base rules.
- Composio prices are UNKNOWN before the call. The registry is asked by topic, first page only.
- Background tasks, schedules and night work cannot use it.
- NOT_TESTED: a real model with real accounts, and the owner's phone.
