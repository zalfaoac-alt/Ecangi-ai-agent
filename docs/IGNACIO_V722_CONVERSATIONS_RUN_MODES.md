# Ignacio 7.2.2 — Owner-facing work modes and conversations

Baseline 7.2.1. Conversation history continues to use encrypted Room.
No database schema change.

## Simple UI
- Top menu: New conversation / All conversations / Rename.
- First message auto-titles a new chat, unless manually renamed.
- Every conversation uses its own chat ID and only its own chat lines.
- Task ledger already has chatId and forChat; task status now belongs to the selected chat.
- Persist selected conversation on device.

## Mode selector
- Reply here: same durable task engine, result in current chat. No task-completion
  alert, except when a consequential operation requires owner approval.
- Background task: same WorkManager task queue, result in the originating chat,
  plus a non-sensitive completion/approval notification if Android notifications
  are allowed. No need to keep the chat screen open.
- Mode is saved with each task in encrypted Room; toggling after submission
  does not alter the submitted task.
- Android OS constraints still control when queued background work executes.
  No guarantee of indefinite uninterrupted execution.

## Acceptance tests
- New chat creation and automatic/manual titles.
- Conversation A context never appears as direct chat history in B.
- Switching chat while task A runs does not move results to B.
- Reply here uses same model/approval path and stays visible in chat.
- Background task gets an independently persisted task mode and private alert.
- Pending approval is shown without executing unapproved action.
- Notifications denied: result still saved in Room chat.
