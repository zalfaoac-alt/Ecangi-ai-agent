# Engineering rationale: provider flexibility merged into the collecting branch

Dot's branch provider-free-first bf99d6cd on phase 3, 608de4fa. The same rules as before: no threshold lowered, no assertion
weakened, no wait extended, no test skipped, no gate script changed; the workflow files only list both sides' branch names.

Seven files conflicted and keep both sides: the backup carries learning and provider settings. One test, on a server outage,
gets the owner's question from the request context as its neighbours do, because Gemini sees only that question since phase 1.

Claude's audit of bf99d6cd (audit/claude-bf99d6cd-20261225, 2f336aba, run 51724736475: five tests failed), corrected here:
- PV-01: a streamed answer was thrown away when the service closed with an accounting chunk that repeats the ending, as
  OpenRouter documents. After the end an empty chunk is accepted; text, calls, another ending, refusals and errors are not.
- PV-02: a streamed tool call that ends with "stop", or comes whole without a number, was lost, as with Gemini. Whole and distinct
  calls are kept. A cut turn, an unfinished call, a repeated id or a mix of numbered and unnumbered calls never runs.
- PV-03: a free service that answered with a server error ended the turn although another free one was ready. It is held for a
  minute and the next free one is asked, never a paid one, also when his paid primary answered earlier in the run. An error inside
  a successful reply, a lost connection, a refusal and any paid service still end the turn.
- PV-04: provider storage that cannot be opened stopped the restore of all other memory. It is noted before the restore, left
  untouched, and named to him in the result; everything else is restored and verified. A storage that opens again before the
  check is asked for its entries, so nothing is reported as restored that is not there.

The merge lowered the measured ratios (run 51735872622: LINE 25634/36265, BRANCH 24327/38339), because Dot's branch had met an older,
lower floor. The floor was not lowered. The provider runtime, the key storage and the actions behind the provider screens had no JVM
test; they have now, over real requests to a local server. For that the five places that built the same connection share
ProviderWire, and two hooks for tests exist beside the existing model override: ProviderWire.detour and GroqKeyStore.testStorage.
Both are internal, restricted to tests by annotation, null in the app, and change nothing when null.

Measured by the official gate at 827c32c4591ffeb9b7f20591fec029d5039c2803 (run 51738268184), which stopped only at the denominators: LINE 26059/36266,
BRANCH 24634/38343, both ratios above phase 3; Detekt 6662 against 6667, no rule raised.

## The change from one provider to another, 25 December 2026

Owner order of 09:33: concentrate on it, because it had failed before. The path was read again on candidate 1ec51476 and tested on
branch audit/claude-switching-20261225. Corrected:
- SW-01: without a network on the phone every free service was counted as failed and rested, for up to two hours in a row. Now none
  is held, the request is repeated as DeepSeek's is, and the message speaks of the connection.
- SW-02: a task running on the paid primary was pulled back to a free service in the middle and lost its tools for changes. A
  service that works now finishes the task. If the paid one really fails, a free one that is ready takes over.
- SW-03: a free service that timed out or broke off ended the turn and was asked first again. It now rests and the next free one is
  asked. This replaces the narrower rule of PV-03; a paid service is still left only when it refused the request itself.
- SW-04: a request too long for one model ended the turn. Nothing was sent, so another model is asked. The size is estimated in
  tokens (three Latin letters or one other letter each) and no longer in bytes, which had kept roomy models out.
- SW-05: calls without an id, or with an id used before, stopped the task. They get an id of their own.
- SW-06: DeepSeek's deep thinking gets the reasoning field on every earlier answer when tools are sent, as it documents.
- SW-07: a task that only read so far has nothing that could be repeated, so the next service gets all its tools. Once something
  was changed the fence stays as it was.
- SW-08: one free account that reported a charge ended every following turn. It stands aside for the month.

Measured by the official gate at 9a7f6683d16ae16c3bcb6ce2c240ebe6a67e94d8 (run 51751687476), which stopped only at the denominators: LINE 26106/36310,
BRANCH 24711/38415, both ratios above the candidate before; Detekt 6661 against 6662, no rule raised. The run before it counted one
branch more with the same production code; the lower count is recorded.

Owner's decision, 25 December 2026, 10:29, to the question whether the paid DeepSeek he allowed in the settings may answer when all
free providers are down: yes. The paid primary now answers when the free ones are down or silent, not only when they are used up. His
switch, the budget and the fence after a change stay; a limit that passes within the minute still opens nothing, and paid providers of
the registry keep their own rule. The label of the switch says it in the three languages.
Measured by the official gate at 683bce0eac025c82712dfe5c5a5e2a92a264c4cd (run 51755726865), which stopped only at the denominators: {':app': {'LINE': [26123, 36327], 'BRANCH': [24744, 38449]}} 6661 6661. Both ratios rose; no Detekt rule rose.

Dot's audit of 64e36266 (Drive, 10:34), both findings correct and both corrected:
- SWT-01: after a paid service of the registry answered with an outage, another paid one was asked although the first may have been
  charged. Now only a free one may follow for the rest of the run, not even the paid primary. A refusal before the request ran
  (the codes the cost meter already counts as free) still leads on. "Refused" has one definition for the meter and the route.
- SWT-02: a missing proof of a free price counted as "not sent" and opened the paid registry. Now it leads to another free service,
  or to the paid primary with the owner's switch, never to another paid service.
- Added by reading on: when the paid primary failed, no paid registry service follows for the rest of that run.
SwitchTrustAuditTest is Dot's; only an import and three long lines were laid out anew, no assertion was touched. The test that had
expected the opposite of SWT-01 was Claude's own and is corrected.
Measured by the official gate at 801fb30ec8daa024cf96d51dfd3ee21705a4c920 (run 51757359090), which stopped only at the denominators: {':app': {'LINE': [26130, 36334], 'BRANCH': [24770, 38479]}} 6661 6661.
