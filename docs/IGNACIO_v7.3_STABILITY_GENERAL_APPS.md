# Ignacio AI Agent v7.3 — stability, general app access

Baseline: v7.2.2 success, GitHub CI 44581516422 (commit 084db66d).
No WorkManager implementation change. No Room entity, schema or migration change.

## Owner workflow
- One instruction for any discoverable, launchable Android app, including Photos,
  Gmail, browser, Settings and user-installed apps.
- No separate Photos/duplicate-photos menu and no special media routing for
  natural-language user commands.
- The generic loop remains: resolve_installed_app -> navigate_device ->
  read_active_screen_tree -> accessibility_one_action -> check result.
- Android device permission: Menu -> Phone access — all apps -> Android
  Accessibility settings. Enable the Ignacio screen-reader and approved-tap
  services, return and Check connection. Activation is done by the user.
- Sensitive operations (financial commitments, external communication) still
  require explicit review; Android app-specific confirmations remain required.
- Unsupported Android/protected screens are reported rather than falsely
  claiming execution.

## Reliability and dialog
- Local historical daily call counter is informational; it does not block
  DeepSeek, Gemini or OpenAI completions at 5/10/20/50 calls. Provider
  429 responses and account-side quotas determine actual API rate limits.
- API authorization and saved key checks remain mandatory. Provider budgets
  and billing can still apply; no new API subscription is purchased.
- Supported tool actions not covered by a precise owner command now persist a
  visible Approve/Deny prompt instead of returning false without explanation.
- Consequential actions retain two-step review.
- Routine response instructions prioritize direct execution and concise
  status, but substantive analysis still requires evidence.
- Smaller native Markdown text and narrower horizontally scrollable tables.

## Acceptance checks
1. The test sends 'افتح تطبيق الصور' or 'open Photos': routes through model
   and app-resolver rather than a hard-coded photo scanner.
2. Tool call 'navigate_device' with ambiguous owner wording persists WAITING
   approval, visible in the chat; explicit 'افتح تطبيق الصور' is authorized.
3. 'Phone access' opens Android accessibility settings. Both service statuses
   reflect actual connections when Check connection is tapped.
4. Test the general interaction flow in two different apps (e.g. Gallery and
   browser). Verify active package after launch and UI result after each step.
5. On DeepSeek, >5 successful calls in one day are not blocked by a local
   daily-call counter; vendor 429 still maps to an error.
6. Run testDebugUnitTest and assembleDebug. Install on the user's Android 15
   device, grant Accessibility, and repeat tests. Build success alone does
   not constitute on-device verification.

## Technical limits
Android and third-party apps may restrict background activity launches,
accessibility nodes, secure surfaces, and interactions. The agent cannot grant
itself Android permissions. Read or edit of app-private sandbox databases
is not implied by Accessibility access.
