# Dynamic tool orchestration

Branch `dynamic-tool-orchestration`, base `eagle-final-premerge @ e44bab10`. Isolated: not merged, no APK published.
It is added to Eagle only after the main merge is finished and this branch has passed an independent audit.

## What was missing

Eagle had separate roads to outside tools (`composio_*`, `mcp_*`) and ranked MCP tools by trust only
(`basis: trust_only_not_task_fit`). Nothing compared all sources for one need, planned several steps, remembered what
worked, or named a replacement after a failure.

## What it does

| Part | File (`iaaa/orchestra/`) |
|---|---|
| Reads the steps of a task, strictly; the approval card uses the same reading | `ToolRequest` |
| Looks in Eagle's own module tools, connected apps, known MCP servers, then the public registry | `ToolScout`, `ToolSources`, `LivePorts` |
| Fit to the task: weighted word cover plus the provider's own semantic order; no topic or phrase list | `TaskFit` |
| Order: does the job, usable now, free first, reliability, speed; replacement from another origin | `ToolPicker` |
| Numbers only: worked / failed / speed per outside tool, bounded, sealed file | `ToolExperience` |
| Reads a finished call's receipt; decides if a replacement is safe | `ToolOutcome`, `OrchestraTurn` |
| Two model tools: `tool_find`, `tool_details` | `OrchestraModule`, `OrchestraViews` |

## Rules that must hold (audit these first)

1. **It never runs a tool.** Execution stays in `composio_execute`, `mcp_read`, `mcp_act` and the phone tools, with
   their checks, budget, account choice and approvals unchanged.
2. **No repeat of an action that may have happened.** `next_option` appears only when the receipt proves nothing was
   done (`result_type=blocked`, `NOT_SENT_OR_REFUSED`) or the tool is a proven read. Unknown outcome: nothing offered.
3. **No way around the owner.** His refusal, Stop, budget, financial and red-tool refusals never yield a replacement
   and never count against a tool.
4. **Leaving the phone.** `need` and `topic` go to Composio, `topic` to the MCP registry. After private or outside
   content the owner approves the exact text (`RunPolicy.lookup`). `on_phone_only` sends nothing. Unattended: refused.
   `composio_search` keeps its stricter refusal.
5. **Experience orders, never permits.** It cannot change a colour, a tier or an approval.
6. **Stop and switch-off** cancel a search in flight; each source is checked again before each step.
7. **A failed source is reported,** never shown as "nothing exists" (`SOURCES_UNAVAILABLE`).

## Decisions for the auditor to challenge

- `tool_find` output counts as outside content (guarded actions ask afterwards) but, like `mcp_tools`, does not by
  itself make a proven MCP read ask.
- `tool_find` asks after outside content where `composio_search` refuses: the owner sees the exact text.
- Track record is excluded from backup: it describes this phone and rebuilds itself.

## Known limits

- Results of `composio_execute` do not reach the model (`ReturnedToolResult.modelOutput`, existing rule). A later step
  cannot read them, so such a chain is flagged (`chain_warning`) and a readable tool is preferred.
- Composio prices are shown as UNKNOWN; its own review and budget apply at execution.
- The public registry matches names, so it is asked only for the topic word, first page only.
- Background tasks (`task_start`), schedules and night work cannot use it.
- NOT_TESTED: a real model with real accounts, and the owner's phone.
