# Ignacio 7.2.1 — Simple manual free provider, deep thinking

Baseline: 7.2.0 commit 12b1552bca2498d1943a88744c96a8a8544a2888.

Owner workflow: Settings -> Cloud provider -> OPENROUTER_FREE ->
enter a personal OpenRouter API key -> Save settings. The router remains
selected until the owner manually changes it. No automatic paid fallback.

DeepSeek: its deprecated saved model IDs are interpreted as deepseek-flash,
the new default. Non-required tool rounds use thinking enabled with
reasoning_effort=high; the API's documented restriction on tool_choice=required
requires non-thinking mode for that specific mandatory tool call. The next
reasoning round returns to high-effort thinking.

Free route: openrouter/free only; fixed model ID, locally limited to 50
attempts per UTC day on the free account, including failed attempts. External
account quotas may be stricter. Provider catalog preflight is read-only and
does not prove inference/tool compatibility. No API credentials are embedded.

Scope exclusions: No user-data upload to any alternate provider without the
owner manually selecting it. No quota bypass. No arbitrary paid Free alias.
No direct billing/account-tier verification for the user's OpenRouter key.

Acceptance: 
- Legacy deepseek-chat selection resolves to deepseek-flash.
- Free router saved as owner choice; returns as owner choice after restart.
- 401/429/404 provide provider diagnostic without substituting paid routes.
- Free route is fixed to openrouter/free despite altered saved model ID.
- DeepSeek thinking requests with required tool calls do not send the prohibited
  combination thinking=enabled and tool_choice=required.
- Unit tests and APK assembly pass GitHub CI; live API calls and Android phone
  permission/installation tests are still separate.
